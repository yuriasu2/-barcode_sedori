# 審査用コード 実装計画

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Android 版で、運営が渡したコードを入れると購入なしで Pro が使えるようにする。

**Architecture:** サーバーに API を1つ足し、秘密の設定のコードと照合して、既存の `grant()` で購入者と同じ形の利用証を出す。Android は既存の `BillingClient` に「コードで得た Pro」の印を足し、購入の確認がそれを消さないようにする。画面は設定の「プラン」欄に行とダイアログを足す。

**Tech Stack:** Cloudflare Workers(Node 互換、`node --test`)、Kotlin + Compose、JUnit 4、MockWebServer。新しい依存は足さない。

**Spec:** `docs/superpowers/specs/2026-12-23-review-access-code-design.md`(承認済み)

## Global Constraints

- `main` で直接作業する。タスクは直列。コミットしたら `git push origin main`。拒否されたら pull・rebase せず止まって報告する。
- 同じフォルダで別のセッションが作業している。`git add <パス>` と `git commit -m "…" -- <同じパス>` だけを使う。`git add -A`・`git add .`・`git commit -a`・`git stash`・ブランチの切り替えは禁止。
- `design/appstore-screenshots/phone_alert.png`(削除済みの表示)、`.wrangler/`、`CLAUDE.md`、`.claude/` に触れない。`ios/` は読まない・変えない。
- `server/` で変えてよいのは、各タスクの Files にあるファイルだけ。**デプロイ、`wrangler secret`、KV の書き込みはしない。**
- 始めるときに `android/local.properties` があれば、何も変えずに止まって報告する。鍵を作らない。
- 本物のコードを作らない。テストと偽サーバーでは `TEST-CODE-2345-6789` だけを使う。
- コード・session・accessToken・refreshToken を、ログ・例外の文言・`toString`・PostHog・報告に出さない。コードで Pro になっても `ProPurchased` を送らない。
- エミュレータは毎回 `--es debugServerUrl http://10.0.2.2:8787` を付けて起動する。本番の URL を渡さない。
- サブエージェントは、さらにサブエージェントを起動しない。設計を変える必要があれば、実装せずに報告する。
- コミットの末尾は `Co-Authored-By: <自分の実際のモデル名> <noreply@anthropic.com>`。
- 文言は設計書の4章のとおり、一字一句変えない。

## Review Focus

1. 貼り付けたコードに改行・全角・長い横線が混じる → 正しいコードとして通る(タスク1)。
2. `REVIEW_ACCESS_CODE` が空、または `-` だけ → 空の入力でも Pro にならない(タスク1)。
3. コードで Pro のあと、復帰して Google Play に購入が無い → Pro のまま(タスク2)。
4. コードで Pro の人が本当に購入し、その後に解約する → 購入の Pro に替わり、解約で終わる(タスク2)。
5. 通信が切れた状態でコードを入れる → 失敗の文言が出て、入力は残り、押し直せる(タスク3)。

---

### Task 1: サーバーの API

**Files:**
- Modify: `server/src/billing/service.js`、`server/src/billing/diagnostics.js`
- Create: `server/src/billing/reviewCode.js`、`server/test/billing-harness.js`、`server/test/billing-review-code.test.js`
- Modify: `server/test/billing-google-routes.test.js`(道具の移動だけ)
- Modify: `docs/BILLING-OPERATIONS.md`、`README.md`

**Interfaces:**
- Produces: `POST /api/billing/code/redeem`。ヘッダー `X-Billing-Session`、本文 `{"code": string}`。200 は `/api/billing/google/verify` と同じ形。違うコードは 400 `{"error":"invalid_code"}`、制限は 429 `billing_rate_limited`、セッション不正は 401 `billing_unauthorized`。
- Produces: `POST /api/billing/refresh` は、無効になったコードの利用証に 400 `purchase_not_found` を返す。
- `reviewCode.js`: `currentId(env = process.env): string | null`(設定のコードの SHA-256。未設定・16文字未満は null)、`matches(input, env = process.env): string | null`(一致すればその SHA-256)。

- [ ] **Step 1: テストの道具を移す。** `billing-google-routes.test.js` の `storage`・`harness`・`GOOGLE_ENV`・`ENV_KEYS` を `billing-harness.js` へ移して export し、元のファイルは読み込むだけにする。`ENV_KEYS` に `REVIEW_ACCESS_CODE` を足す。`cd server && npm test` が、移す前と同じ件数で通ることを確かめる。

- [ ] **Step 2: 失敗するテストを書く**(`billing-review-code.test.js`)。環境は `{ ...GOOGLE_ENV, REVIEW_ACCESS_CODE: 'TEST-CODE-2345-6789' }`。`redeem(h, session, code)` は `/api/billing/code/redeem` へ送る小さな関数。

```js
test('正しいコードで Pro の資格が出て、isPro が true になる', …
  assert.equal(v.pro, true); assert.equal(v.provisional, false);
  assert.ok(v.expiresAt > Date.now() && v.expiresAt <= Date.now() + 15 * 60000);
  assert.equal(access.provider, 'review'); assert.equal(access.environment, 'Production');
  assert.equal(access.originalTransactionId, currentId());
  assert.equal(service.isPro(headers), true);
  assert.equal(h.doCalls, 0); assert.equal(h.googleCalls.length, 0); assert.equal(h.appleCalls, 0);
test('書き方の揺れを許す', … // どれも 200
  ['test-code-2345-6789', 'TESTCODE23456789', ' TEST CODE 2345 6789\n', 'TEST–CODE—2345-6789', 'TEST-CODE-2345-6789']
test('違うコード・不正な入力は 400 invalid_code', … // 上限50回を消費しないことも見る
  ['TEST-CODE-2345-6780', '', '   ', '-', 'A'.repeat(65), 12345, null, undefined, ['TEST-CODE-2345-6789']]
test('未設定・空・短い設定では、どの入力も 400 invalid_code', …
  for (const env of [undefined, '', '----', 'SHORT-CODE-1234']) // 入力は '' と設定値そのものの両方
test('セッションが無い・壊れていると 401', …
test('セッションごと・IP ごと・全体の上限で 429', … // h.refuse を使う。全体は daily: true
test('更新で Pro が続き、コードの交換後と削除後は 400 purchase_not_found', …
  assert.equal(r.pro, true);
  process.env.REVIEW_ACCESS_CODE = 'OTHER-CODE-2345-6789'; // → 400 purchase_not_found
  delete process.env.REVIEW_ACCESS_CODE;                    // → 400 purchase_not_found
test('別のセッションの refresh token は 401', …
test('失敗の応答とログに入力したコードが出ない', … // console.warn を差し替えて見る
```

- [ ] **Step 3: 落ちることを確かめる。** `cd server && node --test test/billing-review-code.test.js` → 新しいテストが FAIL。

- [ ] **Step 4: `reviewCode.js` を書く。** 整え方は、文字列だけを受け、`normalize('NFKC')` → 大文字 → `A-Z0-9` 以外を取り除く。入力は元の長さが1〜64文字。整えた設定が16文字未満なら null。照合は両方の SHA-256 を `timingSafeEqual` で比べる。

- [ ] **Step 5: `service.js` に組み込む。**
  - `sendError` の 400 の一覧と、`diagnostics.js` の許可リストに `invalid_code` を足す。
  - 定数 `REVIEW_CODE_GLOBAL_PER_DAY = 50` と、理由のコメント1行。
  - `reviewEntitlement(s, codeId)`: `grant({ state: { validUntil: Infinity }, provisional: false }, { sid: s.sid, provider: 'review', environment: 'Production', originalTransactionId: codeId })`。
  - `/api/billing/code/redeem` の順番: `session` → `limit(\`session:${s.sid}\`, 10)` → `matches`(null なら `invalid_code`)→ `limit('review-code-global:day', 50, true)` → `reviewEntitlement`。
  - `/api/billing/refresh`: `r.provider === 'review'` のとき、`currentId()` が null か `r.originalTransactionId` と違えば `purchase_not_found`。同じなら `reviewEntitlement`。既存の分岐は変えない。

- [ ] **Step 6: 通ることを確かめる。** `cd server && npm test` → 全件 PASS。件数を控える。

- [ ] **Step 7: 文書。** `docs/BILLING-OPERATIONS.md` に「審査用コード(Android)」の節を足す: API、`REVIEW_ACCESS_CODE`(名前だけ)、形(英大文字と数字16文字以上、`0 O 1 I L` を除く、乱数)、交換の手順(設計書7章)、やめ方、**未デプロイ**。`README.md` は、エンドポイントの表・Secrets の表(未登録と書く)・サーバーのテスト件数・実装履歴の先頭を直す。

- [ ] **Step 8: コミットして push。** 変えたファイルだけ。

---

### Task 2: Android の課金クライアント

**Files:**
- Modify: `android/app/src/main/kotlin/jp/sellira/sellerlens/billing/BillingApi.kt`、`BillingClient.kt`
- Test: `android/app/src/test/kotlin/jp/sellira/sellerlens/billing/BillingApiTest.kt`、`BillingClientTest.kt`

**Interfaces:**
- Consumes: Task 1 の API と応答。
- Produces: `suspend fun BillingApi.redeemCode(session: String, code: String): GrantReply`
- Produces: `enum class RedeemResult { SUCCESS, INVALID, BUSY, FAILED }`(`BillingClient.kt`)
- Produces: `suspend fun BillingClient.redeemCode(code: String): RedeemResult`(キャンセルのほかは例外を投げない)
- Produces: `val BillingClient.viaCode: StateFlow<Boolean>`(起動時は保存値)
- `ProVerifier` は変えない。

- [ ] **Step 1: 失敗するテストを書く。** 既存の `session()`・`grant()`・`error()`・`requests()` を使う。`codeClient()` は、コードで Pro にしたクライアントを返す補助関数。

```kotlin
// BillingApiTest
redeemCodeSendsSessionAndCode()      // path、X-Billing-Session、本文 {"code":"c1"}、端末IDなどのヘッダーが無い
redeemCodeKeepsInvalidCode()         // 400 invalid_code → Http.code == "invalid_code"

// BillingClientTest
redeemStoresGrantAndTurnsPro()       // SUCCESS、pro と viaCode が true、作り直した client でも両方 true
redeemInvalidStaysFree()             // INVALID、pro と viaCode が false
redeemRateLimitedIsBusy()            // 429 → BUSY
redeemNetworkAndServerErrorsFail()   // 503 と接続不可 → FAILED
redeemSaveFailureStaysFree()         // 保存できない → FAILED、pro は false
redeem401RetriesOnceWithNewSession() // 401 → session → 200 で SUCCESS。401 が2回なら FAILED
redeemRequestsRecreation()           // 保存で鍵の作り直しを許す
markNotProKeepsCodeGrant()           // markNotPro のあとも pro、次の authorization が Bearer を返す
rejectedPurchaseKeepsCodeGrant()     // synchronize が 400 invalid_purchase → 戻りは false、pro は true のまま
inactivePurchaseKeepsCodeGrant()     // verify が pro:false → 戻りは false、pro は true のまま
activePurchaseReplacesCodeGrant()    // verify が pro:true → viaCode が false。その後 markNotPro で pro が false
codeRefreshKeepsViaCode()            // 更新の成功後も viaCode が true
revokedCodeEndsPro()                 // 更新が 400 purchase_not_found、購入なし → pro と viaCode が false
codeRefresh401EndsPro()              // 更新が 401、購入なし → pro と viaCode が false
oldCredentialsWithoutViaCodeLoad()   // viaCode の無い保存内容 → pro は true、viaCode は false
codeDoesNotLeak()                    // 入力したコードが toString・例外の文言に出ない
```

- [ ] **Step 2: 落ちることを確かめる。** `cd android && ./gradlew testDebugUnitTest --tests '*BillingClientTest' --tests '*BillingApiTest'` → コンパイルエラーか FAIL。

- [ ] **Step 3: 実装する。**
  - `ALLOWED_CODES` に `invalid_code`。`Credentials` に `val viaCode: Boolean = false`。
  - `_viaCode` は `_pro` と同じ場所で必ず一緒に更新する(`storeGrant`・`dropGrant`・`markLostPro`)。`dropGrant` は保存内容の `viaCode` も false にする。
  - `markNotPro()`: 保存内容が `viaCode` なら何もしない。
  - `synchronizeLocked`: 保存内容が `viaCode` のとき、サーバーの答えが `pro: false` か購入の拒否なら、保存も Pro も変えずに false を返す。`pro: true` なら `viaCode = false` で保存する。
  - `redeemCode`: `mutex` の中で `ensureSession(recreateOnDeadKey = true)` → `api.redeemCode` → `withGrant(...).copy(viaCode = true)` を `storeGrant(recreateOnDeadKey = true)`。応答が `pro: false` なら保存せず `FAILED`。
  - `authorization` の流れは変えない。

- [ ] **Step 4: 通ることを確かめる。** `cd android && ./gradlew testDebugUnitTest` → 全件 PASS。既存のテストの期待値を変えない。

- [ ] **Step 5: コミットして push。** README は Task 3 でまとめて直す。

---

### Task 3: 設定画面・偽サーバー・通しの確認

**Files:**
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/ui/settings/RedeemCodeDialog.kt`
- Modify: `android/app/src/main/kotlin/jp/sellira/sellerlens/ui/settings/PlanSection.kt`、`android/app/src/main/res/values/strings.xml`、`android/scripts/fake_server.py`
- Modify: `README.md`、`docs/play-console-answers.md`、`docs/android-release-guide.md`

**Interfaces:**
- Consumes: `container.billing.redeemCode(code)`、`container.billing.viaCode`、`RedeemResult`。
- Produces: `@Composable internal fun RedeemCodeDialog(onRedeem: suspend (String) -> RedeemResult, onDismiss: () -> Unit)`

- [ ] **Step 1: 文字列を足す。**

| 名前 | 値 |
|---|---|
| `settings_plan_code` | コードをお持ちの方 (Access code) |
| `settings_plan_via_code` | コードで利用中です。料金はかかりません。 |
| `redeem_code_title` | コードを入力 (Access code) |
| `redeem_code_message` | 運営からご案内したコードを入力すると、Proの機能を使えます。 |
| `redeem_code_submit` | 使う |
| `redeem_code_close` | 閉じる |
| `redeem_code_invalid` | コードを確認できませんでした。入力内容をご確認ください。 |
| `redeem_code_busy` | 確認が集中しています。しばらくしてから再度お試しください。 |
| `redeem_code_failed` | 確認できませんでした。通信環境をご確認のうえ再度お試しください。 |

- [ ] **Step 2: ダイアログを書く。** `AlertDialog` に、説明・1行の `OutlinedTextField`(`KeyboardType.Ascii`、自動修正なし、`KeyboardCapitalization.Characters`、64文字で切る)・失敗の文言(`colorScheme.error`)。空白だけの入力と確認中は「使う」を押せない。確認中は `CircularProgressIndicator`。`SUCCESS` で `onDismiss`、ほかは文言を出して入力を残す。文字を変えたら文言を消す。入力は `remember` だけに持つ(`rememberSaveable` は使わない)。

- [ ] **Step 3: `PlanSection` に組み込む。**
  - 無料のとき: 「購入を復元」とその結果の文言の下に `settings_plan_code` の行(右に矢印)。
  - `isPro && viaCode` のとき: 「現在のプラン」の下に `settings_plan_via_code` を `PlanNote` で出し、「定期購入を管理」を出さない。
  - ほかの行と並びは変えない。

- [ ] **Step 4: 偽サーバー。** `/api/billing/code/redeem` を足し、`TEST-CODE-2345-6789` だけを通す(整え方は Task 1 と同じ)。更新用のトークンは購入と区別できる名前にする。`GET /debug/billing?code=on|off` を足し、`off` は発行済みの accessToken を無効にして、コードの更新に 400 `purchase_not_found`、入力に 400 `invalid_code` を返す。既存の `mode`・`fail_next` は、この API にも効かせる。冒頭のコメントに書く。

- [ ] **Step 5: ビルドと静的な確認。** `cd android && ./gradlew testDebugUnitTest assembleDebug assembleRelease lint -q` → 成功。

- [ ] **Step 6: エミュレータで通す。** 接続先は偽サーバー、`--es debugFakeBilling trial`(購入なしの状態。反映は2回目の起動から)。各段の画面を撮り、報告に添える。
  1. 無料の「プラン」欄に行があり、押すとダイアログが開く。
  2. 違うコード → 失敗の文言が出て、入力が残る。`mode=429` と `mode=503` で、それぞれの文言。
  3. 小文字・`-` なしの正しいコード → Pro、「コードで利用中です。…」、管理の行なし、広告なし。
  4. ホームに戻って復帰、アプリを終了して再起動 → どちらも Pro のまま。
  5. 「購入を復元」→ 購入が見つからない文言が出て、Pro のまま。
  6. Pro の機能(グラフ・仕入れリスト)が使える。偽サーバーの記録で、利用証が付いている。
  7. `/debug/billing?code=off` → 検索を1回 → 無料に戻り、入力の行がまた出る。
  8. `code=on` に戻し、`-PminifyDebug` の版でも 3 を通す。
  9. 文字サイズ最大と暗い画面で、ダイアログの文字とボタンが切れない。

  終わったら、自分が起動した偽サーバーとエミュレータだけを止める。

- [ ] **Step 7: 文書。** `README.md`: Android の機能の説明・偽サーバーの説明・単体テストの件数・実装履歴の先頭(サーバーは未デプロイ、コードは未登録と書く)。`docs/play-console-answers.md` 5章: 2 の英文を設計書8章の英文に替え、`[CODE]` は持ち主が直接入れると書く。「実装は未着手」を直す。**必須のチェックが事実にならないという注意は残す。** `docs/android-release-guide.md` 6.2: 審査用コードに決めたこと、`REVIEW_ACCESS_CODE` の登録が要ることを書く。

- [ ] **Step 8: コミットして push。**

---

## 完了のあと(この計画では行わない)

持ち主の指示を受けてから進める: サーバーを本番へ反映 → Google の鍵2つと `REVIEW_ACCESS_CODE` を登録 → 内部テスト版で本物のコードを確かめる → 設計書2章の判断 → 「ログインの詳細」に入力。
