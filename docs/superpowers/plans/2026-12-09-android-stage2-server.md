# Android版 段階2: サーバー追加分 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 既存の Cloudflare Workers API に、Android 版が必要とする3つの追加(Google Play の購入検証、広告設定のプラットフォーム分け、Amazon 連携の戻りの暗号化)を、iOS 向けの挙動を変えずに足す。

**Architecture:** 購入検証は既存の `BillingStore`(Durable Object)と署名付き利用資格をそのまま使い、照会先だけを `provider` で切り替える。Google への認証と照会は新しい2ファイルに閉じ込め、Apple 用のファイル(`apple.js`、`state.js`)は変更しない。広告設定と OAuth は、リクエストに `platform=android` があるときだけ新しい分岐へ入る。

**Tech Stack:** Node.js 18+(CommonJS)、Cloudflare Workers(`nodejs_compat`)、WebCrypto(`crypto.subtle`)、`node:test`。新しい npm 依存は入れない。

**Spec:** `docs/superpowers/specs/2026-12-09-android-version-design.md`(6章)

## Global Constraints

- 追加のみ。既存の iOS 向け経路・応答の形・Durable Object の保存データの形を変えない。`server/src/billing/apple.js` と `server/src/billing/state.js` は編集しない。
- 各タスクの最後に `cd server && npm test` を実行し、既存テストを含む全件が成功すること(着手時点で439件)。
- 新しい npm 依存を入れない。暗号は WebCrypto と `node:crypto` の標準機能だけを使う。
- `provider` を持たない利用資格は Apple として扱う(発行済みの iOS 向け資格は最長90日有効)。
- Apple 向けに発行する資格の中身は今と同じ(`provider` キーを足さない)。
- 秘密値をコミットしない。テスト用の鍵はテストの中で生成するか、テスト専用と明記したフィクスチャに置く。
- パッケージ名は `jp.sellira.sellerlens`、商品 ID は `jp.sellira.sellerlens.pro.monthly`(`state.js` の `PRODUCT` を参照する)。
- デプロイしない。`wrangler deploy` と `wrangler secret put` はこの計画の範囲外(依頼者の確認後に別途行う)。
- コミットは main ブランチへ。コミットのたびに `git push origin main`。コミットメッセージは日本語。
- 機能が完成するタスク(Task 4・5・6)は、同じコミットで `README.md` の「## 実装履歴」の先頭に日付付きで1〜2行を足し、該当する節(エンドポイント一覧、Secrets の表、広告設定)も更新する。
- 設計書と矛盾する変更、iOS 向けの挙動に触れる変更が必要になったら、実装せずに報告する。

## Review Focus

仕様が暗に求めているが、放っておくとテストされない入力・状況。各行のテストは担当タスクに入れてある。

1. **発行済みの iOS 資格で更新が来る**(`provider` キーが無い refresh token)→ 今までどおり Apple へ照会され、Google の照会は呼ばれない。(Task 4)
2. **再インストール後の復元**: 同じ `purchaseToken` を、別の匿名セッションが検証する → 拒否せず Pro を返す。(Task 4)
3. **Google の障害中**: 24時間以内に検証済みの購読は暫定で有効のまま、未検証の購入には資格を出さない。(Task 3)
4. **壊れた `purchaseToken`**(空文字、文字列以外、2,000文字超)→ 400 `invalid_purchase` を返し、Google を呼ばない。(Task 4)
5. **細工した OAuth の開始リクエスト**(`platform=android` で `pk` が無い・長さ違い・曲線上に無い点)→ 400 を返し、Amazon へリダイレクトしない。Android 用の state で戻ってきたときは、応答に平文の refresh token を含めない。(Task 6)

---

### Task 1: Google サービスアカウントの認証

**Files:**
- Create: `server/src/billing/googleAuth.js`
- Test: `server/test/billing-google-auth.test.js`

**Interfaces:**
- Consumes: なし
- Produces:
  - `async function accessToken(env, deps = {}) -> string`。`deps` は `{ fetchImpl = fetch, now = Date.now }`。
  - `function _resetCache()`(テスト用)
  - 失敗時に投げる `Error.message`: 設定不足は `'billing_not_configured'`、Google 側の失敗・通信失敗・タイムアウトは `'google_unavailable'`。

仕様(実装者が決められない値):
- 環境変数: `GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL`、`GOOGLE_PLAY_SERVICE_ACCOUNT_KEY`(PKCS#8 の PEM。改行が `\n` という2文字で入っている場合も受け付ける)。
- JWT: ヘッダー `{ alg: 'RS256', typ: 'JWT' }`。クレーム `iss` = メールアドレス、`scope` = `https://www.googleapis.com/auth/androidpublisher`、`aud` = `https://oauth2.googleapis.com/token`、`iat` = 現在の秒、`exp` = `iat + 3600`。
- 署名は `crypto.subtle`(`RSASSA-PKCS1-v1_5` / `SHA-256`)。`node:crypto` の `createSign` は使わない(Workers での動作差を避ける)。
- 送信: `POST https://oauth2.googleapis.com/token`、`Content-Type: application/x-www-form-urlencoded`、本文 `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=<JWT>`、タイムアウト15秒。
- キャッシュ: モジュール内に1件。応答の `expires_in` 秒から60秒引いた時刻まで再利用する。メールアドレスが変わったら捨てる。

- [ ] **Step 1: 失敗するテストを書く**

`server/test/billing-google-auth.test.js`。RSA 鍵はテスト内で `crypto.generateKeyPairSync('rsa', { modulusLength: 2048 })` から作る。`fetchImpl` は呼び出しを記録する偽物にする。

```js
test('JWTは指定のクレームで署名され、トークンエンドポイントへ送られる', async () => {
  // 偽fetchが受け取ったbodyから assertion を取り出し、公開鍵で署名を検証する
  assert.equal(calls[0].url, 'https://oauth2.googleapis.com/token');
  assert.equal(claims.iss, 'svc@example.iam.gserviceaccount.com');
  assert.equal(claims.scope, 'https://www.googleapis.com/auth/androidpublisher');
  assert.equal(claims.aud, 'https://oauth2.googleapis.com/token');
  assert.equal(claims.exp - claims.iat, 3600);
  assert.equal(signatureIsValid, true);
  assert.equal(token, 'ya29.test');
});
test('有効期限内は再取得しない。期限の60秒前を過ぎたら再取得する', async () => {
  // expires_in: 3600。now を +3539秒 → 呼び出し1回のまま、+3541秒 → 2回
});
test('鍵やメールが未設定なら billing_not_configured', async () => {});
test('改行が \\n の2文字で入った鍵も受け付ける', async () => {});
test('トークンエンドポイントが500、または通信が失敗したら google_unavailable', async () => {});
test('応答に access_token が無ければ google_unavailable', async () => {});
```

- [ ] **Step 2: 失敗を確認する**

Run: `cd server && node --test test/billing-google-auth.test.js`
Expected: FAIL(`Cannot find module '../src/billing/googleAuth'`)

- [ ] **Step 3: `googleAuth.js` を実装する**

- [ ] **Step 4: 成功を確認する**

Run: `cd server && node --test test/billing-google-auth.test.js && npm test`
Expected: 新しい6件を含め全件 PASS

- [ ] **Step 5: コミット**

```bash
git add server/src/billing/googleAuth.js server/test/billing-google-auth.test.js
git commit -m "Google Playサービスアカウントの認証を追加(Android版の購入検証の準備)"
git push origin main
```

---

### Task 2: Google の購読状態の評価と照会

**Files:**
- Create: `server/src/billing/google.js`
- Test: `server/test/billing-google.test.js`

**Interfaces:**
- Consumes: `googleAuth.accessToken(env, deps)`(Task 1)、`require('./state').PRODUCT`、`require('./diagnostics').report`
- Produces:
  - `const PACKAGE = 'jp.sellira.sellerlens'`
  - `function tokenHash(purchaseToken: string) -> string`(SHA-256 の16進小文字64文字)
  - `function evaluateGoogle(purchase: object, hash: string, now = Date.now()) -> State`
  - `async function latest(input: { purchaseToken: string }, env, deps = {}) -> State`。`deps` は `{ fetchImpl = fetch, now = Date.now, getAccessToken = googleAuth.accessToken }`。
  - 投げる `Error.message`: `'invalid_purchase'` / `'purchase_not_found'` / `'billing_not_configured'` / `'google_unavailable'`

`State` は既存の `BillingStore` と `mergeState` がそのまま扱える形にする(キー名は Apple と同じ):

```js
{
  provider: 'google',
  environment,                 // purchase.testPurchase があれば 'Sandbox'、無ければ 'Production'
  originalTransactionId: hash, // purchaseToken のハッシュ
  transactionId: purchase.latestOrderId || '',
  productId,                   // state.PRODUCT と一致する lineItem の productId
  status: purchase.subscriptionState,
  expiresDate,                 // その lineItem の expiryTime(RFC 3339)をミリ秒にした値
  gracePeriodExpiresDate: null,
  revocationDate: null,
  appAccountToken: purchase.externalAccountIdentifiers?.obfuscatedExternalAccountId || null,
  signedDate: now,             // Google には署名時刻が無い。照会時刻を使い、新しい照会が勝つようにする
  validUntil,                  // 下の表
  observedAt: now,
}
```

`validUntil` の決め方(設計書 6.1):

| `subscriptionState` | `validUntil` |
|---|---|
| `SUBSCRIPTION_STATE_ACTIVE` / `SUBSCRIPTION_STATE_IN_GRACE_PERIOD` / `SUBSCRIPTION_STATE_CANCELED` | `expiresDate > now` なら `expiresDate`、そうでなければ `0` |
| それ以外(`ON_HOLD` / `PAUSED` / `EXPIRED` / `PENDING` / `PENDING_PURCHASE_CANCELED` / 未知の値) | `0` |

`evaluateGoogle` が `invalid_purchase` を投げる条件: `purchase` がオブジェクトでない、`lineItems` に `PRODUCT` と一致する `productId` が無い、その `expiryTime` が日時として読めない。

`latest` の仕様:
- 照会: `GET https://androidpublisher.googleapis.com/androidpublisher/v3/applications/jp.sellira.sellerlens/purchases/subscriptionsv2/tokens/<encodeURIComponent(purchaseToken)>`、`Authorization: Bearer <token>`、タイムアウト15秒。
- 応答コードの扱い: 200 → 評価。400 → `invalid_purchase`。404 / 410 → `purchase_not_found`。401 / 403 → `billing_not_configured`(サービスアカウントの権限不足)。それ以外と通信失敗 → `google_unavailable`。失敗は `report('google_subscription_api', error, environment)` に記録する(トークンは記録しない)。
- 承認: 評価結果の `validUntil > 0` かつ `purchase.acknowledgementState === 'ACKNOWLEDGEMENT_STATE_PENDING'` のとき、`POST .../applications/jp.sellira.sellerlens/purchases/subscriptions/<encodeURIComponent(productId)>/tokens/<encodeURIComponent(purchaseToken)>:acknowledge`(本文 `{}`)を呼ぶ。承認が失敗しても例外にせず状態を返し、`report('google_acknowledge', error, environment)` に記録する(次の照会で再試行される)。
- 公式ドキュメントで、上の URL と `subscriptionState` / `acknowledgementState` の値を実装前に確認する。食い違いがあれば実装せずに報告する。

- [ ] **Step 1: 失敗するテストを書く**

```js
const now = 1800000000000;
const base = { subscriptionState: 'SUBSCRIPTION_STATE_ACTIVE', latestOrderId: 'GPA.1',
  acknowledgementState: 'ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED',
  lineItems: [{ productId: 'jp.sellira.sellerlens.pro.monthly', expiryTime: new Date(now + 60000).toISOString() }] };

test('有効・猶予期間・解約済み(期限前)は期限まで有効', () => {
  for (const s of ['ACTIVE', 'IN_GRACE_PERIOD', 'CANCELED'])
    assert.equal(evaluateGoogle({ ...base, subscriptionState: 'SUBSCRIPTION_STATE_' + s }, 'h', now).validUntil, now + 60000);
});
test('保留・一時停止・期限切れ・未払い・未知の状態は無効', () => {
  for (const s of ['ON_HOLD', 'PAUSED', 'EXPIRED', 'PENDING', 'PENDING_PURCHASE_CANCELED', 'SOMETHING_NEW'])
    assert.equal(evaluateGoogle({ ...base, subscriptionState: 'SUBSCRIPTION_STATE_' + s }, 'h', now).validUntil, 0);
});
test('期限が過去なら有効な状態でも無効', () => {});
test('テスト購入は Sandbox、通常購入は Production', () => {});
test('別の商品・lineItems無し・期限が読めない購入は invalid_purchase', () => {});
test('状態のキーは既存の mergeState で扱える(新しい照会が古い照会に勝つ)', () => {
  const older = evaluateGoogle(base, 'h', now);
  const refunded = evaluateGoogle({ ...base, subscriptionState: 'SUBSCRIPTION_STATE_EXPIRED' }, 'h', now + 1);
  assert.equal(mergeState(older, refunded).validUntil, 0);
  assert.equal(mergeState(refunded, older).validUntil, 0);
});
test('tokenHash は64文字の16進で、同じ入力に同じ値を返す', () => {});
test('latest: パッケージ名とエンコード済みトークンを含むURLへ Bearer 付きで照会する', async () => {});
test('latest: 未承認かつ有効なら acknowledge を呼ぶ。承認済み・無効なら呼ばない', async () => {});
test('latest: acknowledge が失敗しても状態を返す', async () => {});
test('latest: 404/410 は purchase_not_found、400 は invalid_purchase、401/403 は billing_not_configured、500 と通信失敗は google_unavailable', async () => {});
```

- [ ] **Step 2: 失敗を確認する**

Run: `cd server && node --test test/billing-google.test.js`
Expected: FAIL(モジュールが無い)

- [ ] **Step 3: `google.js` を実装する**

- [ ] **Step 4: 成功を確認する**

Run: `cd server && node --test test/billing-google.test.js && npm test`
Expected: 全件 PASS

- [ ] **Step 5: コミット**

```bash
git add server/src/billing/google.js server/test/billing-google.test.js
git commit -m "Google Playの購読状態の評価と照会を追加"
git push origin main
```

---

### Task 3: BillingStore を provider 対応にする

**Files:**
- Modify: `server/src/billing/durable.js`
- Modify: `server/src/billingDurableObject.js`(エラーの許可リストに `'google_unavailable'` を足す1行)
- Test: `server/test/billing-google-store.test.js`

**Interfaces:**
- Consumes: `google.latest(input, env)`(Task 2)
- Produces:
  - `new BillingStore(storage, env, fetchLatest = apple.latest, now = Date.now, fetchGoogle = google.latest)`。第5引数を足すだけで、既存の呼び出しはそのまま動く。
  - `store.run(input)` の入力に Google 用の形を足す: `{ provider: 'google', purchaseToken?: string, force: boolean }`。戻り値の形は今と同じ `{ state, provisional, stored }`。

仕様:
- `input.provider === 'google'` のとき:
  - `input.purchaseToken` があれば `record.purchaseToken` に保存する(保存は Google への照会より前に行い、照会が失敗しても次の更新で使えるようにする)。
  - 照会には `record.purchaseToken` を使う。どちらにも無ければ `'purchase_not_found'` を投げる。
  - 照会は `this.fetchGoogle({ purchaseToken }, this.env)`。
- 再照会の条件(`stale` の判定)、`mergeState` での合成、アラームの設定は Apple と同じ処理を通す。
- 障害時の暫定利用: 今は `e.message !== 'apple_unavailable'` で判定している箇所を、`'apple_unavailable'` と `'google_unavailable'` の両方で同じ扱いにする。それ以外の条件は変えない。
- `input.provider` が無い入力の挙動は1行も変えない。

- [ ] **Step 1: 失敗するテストを書く**

`server/test/billing.test.js` の `storage()` と同じ形の偽ストレージを使う。

```js
test('Google: 検証で purchaseToken を保存し、更新はトークン無しで同じ購読を再照会する', async () => {
  // verify: run({ provider:'google', purchaseToken:'tok', force:true }) → fetchGoogle が { purchaseToken:'tok' } で呼ばれる
  // 16分進めて refresh: run({ provider:'google', force:false }) → 再び { purchaseToken:'tok' } で呼ばれる
});
test('Google: 一度も検証していないDOへの更新は purchase_not_found', async () => {});
test('Google: 障害中は24時間以内の検証済み状態を暫定で返し、未検証の購入には何も返さない', async () => {
  // Review Focus 3。fetchGoogle が google_unavailable を投げる
  // 検証済み → { provisional: true }、validUntil は checkedAt + 24時間 を超えない
  // 未検証 → google_unavailable がそのまま投げられる
});
test('Google: 照会が失敗しても purchaseToken は保存されている', async () => {});
test('Apple: provider 無しの入力は fetchLatest だけを呼び、fetchGoogle を呼ばない', async () => {});
```

- [ ] **Step 2: 失敗を確認する**

Run: `cd server && node --test test/billing-google-store.test.js`
Expected: FAIL

- [ ] **Step 3: `durable.js` と `billingDurableObject.js` を変更する**

- [ ] **Step 4: 成功を確認する**

Run: `cd server && npm test`
Expected: 全件 PASS(既存の `billing.test.js` を1行も変えずに通ること)

- [ ] **Step 5: コミット**

```bash
git add server/src/billing/durable.js server/src/billingDurableObject.js server/test/billing-google-store.test.js
git commit -m "購読の保存処理をGoogle Playにも対応(Apple向けの挙動は不変)"
git push origin main
```

---

### Task 4: 購入検証のルート

**Files:**
- Modify: `server/src/billing/service.js`
- Modify: `README.md`(エンドポイント一覧、Secrets の表、料金体系の購入検証の説明、実装履歴)
- Modify: `docs/BILLING-OPERATIONS.md`(「Google Play」の節を追加: 必要な Secrets、サービスアカウントの権限、鍵の更新、撤退手順)
- Modify: `docs/infra.drawio`(「Pro 購入検証」の図に、Android アプリと Google Play Developer API を追加。draw.io の CLI が無ければ XML を直接編集する)
- Test: `server/test/billing-google-routes.test.js`

**Interfaces:**
- Consumes: `google.tokenHash`(Task 2)、`BillingStore` の Google 入力(Task 3)
- Produces(Android アプリが使う HTTP の契約):
  - `POST /api/billing/session` 本文 `{ "platform": "android" }` → `{ session, appAccountToken }`(今と同じ形)
  - `POST /api/billing/google/verify` ヘッダー `X-Billing-Session`、本文 `{ "purchaseToken": "<string>" }` → `{ pro, pending, provisional, expiresAt, accessToken, refreshToken }`(`/api/billing/verify` と同じ形)
  - `POST /api/billing/refresh` は今と同じ(Android も同じ経路を使う)

仕様:
- `/api/billing/session`: `req.body?.platform === 'android'` のときは `GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL` と `GOOGLE_PLAY_SERVICE_ACCOUNT_KEY` の有無を確認する。それ以外は今の Apple の確認のまま。
- `/api/billing/google/verify`:
  1. `session(req.headers)` と `limit('session:' + sid, 10)`(既存の verify と同じ)。
  2. `purchaseToken` が文字列で、長さ1〜2,000であること。違えば `invalid_purchase`(Google を呼ばない)。
  3. Durable Object 名 `subscription:google:<tokenHash>` に `{ provider: 'google', purchaseToken, force: true }` を送る。
  4. 資格のクレームは `{ sid, provider: 'google', environment: <状態の environment>, originalTransactionId: <tokenHash> }`。有効期限の計算(最長15分、`validUntil` まで)と refresh token の90日は Apple と同じ。
  5. セッションの sid と購入の `obfuscatedExternalAccountId` の一致は**要求しない**(再インストール後の復元では sid が変わるため。Apple 側も同じ扱い)。
- `/api/billing/refresh`: refresh token の `provider === 'google'` のとき、Durable Object 名 `subscription:google:<originalTransactionId>` に `{ provider: 'google', force: false }` を送る。それ以外は今の処理のまま。
- Apple 向けの資格のクレームは今と同じ3項目(`sid` / `environment` / `originalTransactionId`)のままにする。
- `sendError`: `google_unavailable` と `billing_not_configured` は今の既定どおり 503 `billing_unavailable` になる。変更不要であることをテストで確かめる。
- `authorize` と `claims` は変更しない(`/api/billing/` で始まる経路は既に検証対象外、`environment` は2値のまま)。

- [ ] **Step 1: 失敗するテストを書く**

`server/test/billing.test.js` の「verify/restore and refresh require a server session」と同じ方法で組む(`globalThis.__billingDO` を偽物に差し替え、`new MiniRouter(service.authorize)` に `service.register(router)`)。偽の DO は `BillingStore` を偽ストレージと偽の `fetchGoogle` で動かす。

```js
test('Android: セッション→検証→更新で Pro の資格が出て、その資格で isPro が true になる', async () => {});
test('Android: セッション作成は Google の設定が無ければ 503、Apple の鍵の有無は見ない', async () => {});
test('iOS: platform 無しのセッション作成は Apple の鍵を見る(今までどおり)', async () => {});
test('Review Focus 1: provider の無い refresh token は Apple へ照会し、Google を呼ばない', async () => {});
test('Review Focus 2: 同じ purchaseToken を別のセッションが検証しても Pro が返る', async () => {});
test('Review Focus 4: 空・文字列以外・2001文字の purchaseToken は 400 invalid_purchase で、DO も Google も呼ばれない', async () => {});
test('Android: セッション無しの検証は 401', async () => {});
test('Android: 別セッションの refresh token は 401', async () => {});
test('Android: 期限切れの購読は pro:false、accessToken:null、refreshToken は返る', async () => {});
test('Android: Google 障害で未検証なら 503 billing_unavailable', async () => {});
test('Apple 向けに発行する資格のクレームに provider が入らない', async () => {});
```

- [ ] **Step 2: 失敗を確認する**

Run: `cd server && node --test test/billing-google-routes.test.js`
Expected: FAIL(404 または未定義)

- [ ] **Step 3: `service.js` を変更する**

- [ ] **Step 4: 成功を確認する**

Run: `cd server && npm test`
Expected: 全件 PASS

- [ ] **Step 5: ドキュメントを更新する**

`README.md`、`docs/BILLING-OPERATIONS.md`、`docs/infra.drawio` を上の Files のとおり更新する。README の実装履歴は「未デプロイ」と明記する。

- [ ] **Step 6: コミット**

```bash
git add server/src/billing/service.js server/test/billing-google-routes.test.js README.md docs/BILLING-OPERATIONS.md docs/infra.drawio
git commit -m "Google Playの購入検証ルートを追加(Android版向け、未デプロイ)"
git push origin main
```

---

### Task 5: 広告設定のプラットフォーム分け

**Files:**
- Modify: `server/src/routes.js`(`adsConfigCache`、`loadAdsConfig`、`GET /api/ads`。1750〜1820行付近)
- Modify: `README.md`(「広告設定(AdMob)」の節に `config-android` を追記、実装履歴)
- Test: `server/test/ads.test.js`(追記)

**Interfaces:**
- Produces(HTTP の契約): `GET /api/ads?platform=android` → KV の `config-android` キーの内容。キーが無い・壊れているときは `{ version: 0, slots: {}, affiliates: {} }`。`platform` が無い、または `android` 以外の値のときは今までどおり `config` キーの内容。
- `loadAdsConfig(platform)`: 引数無しの呼び出しは今と同じ結果を返す。

仕様:
- KV のキー: Android は `config-android`。キャッシュのキーも別にし、`adsConfigCache` の `maxSize` を 1 から 2 に上げる(1のままだと iOS と Android の設定が互いを追い出し、KV の読み取りが増える)。
- Android 用のキーが無いとき、iOS 用の `config` を読みに行かない(iOS 用の広告ユニット ID を Android に配らないため)。

- [ ] **Step 1: 失敗するテストを書く**

既存の `createMockKv` と `freshRoutes` を使う。

```js
test('GET /api/ads?platform=android は config-android を返す', async () => {});
test('config-android が無いとき、空の設定を返し config を読まない', async () => {
  assert.deepEqual(res.body, { version: 0, slots: {}, affiliates: {} });
  assert.deepEqual(kv.getCalls, ['config-android']);
});
test('platform 無しは今までどおり config を返す', async () => {});
test('platform が android 以外の値でも config を返す', async () => {});
test('iOS と Android の設定は別々にキャッシュされ、交互に呼んでも KV を各1回しか読まない', async () => {});
```

- [ ] **Step 2: 失敗を確認する**

Run: `cd server && node --test test/ads.test.js`
Expected: 新しいテストが FAIL

- [ ] **Step 3: `routes.js` を変更する**

- [ ] **Step 4: 成功を確認する**

Run: `cd server && npm test`
Expected: 全件 PASS

- [ ] **Step 5: README を更新してコミット**

```bash
git add server/src/routes.js server/test/ads.test.js README.md
git commit -m "広告設定をプラットフォーム別に取得できるようにする(Android版向け、未デプロイ)"
git push origin main
```

---

### Task 6: Amazon 連携の戻りを Android 向けに暗号化する

**Files:**
- Modify: `server/src/oauth.js`
- Create: `server/test/fixtures/spapi-auth-v2-vector.json`(テスト専用の既知の入出力。Android 側の単体テストも同じファイルを読む)
- Modify: `README.md`(バックエンドの要点の「OAuth」の行、実装履歴)
- Test: `server/test/oauth.test.js`(追記)

**Interfaces:**
- Produces(Android アプリが使う契約):
  - 開始: `GET /oauth/login?platform=android&pk=<アプリの公開鍵>`
  - 戻り: `barcodesedori://spapi-auth?v=2&epk=<…>&iv=<…>&ct=<…>`
- Produces(コード):
  - `_createState(nowOverride, extra)`。`extra` が無ければ今と同じ3要素の state を返す。
  - `async function _readState(state) -> { valid: boolean, platform: 'ios' | 'android', publicKey: Uint8Array | null }`
  - `_verifyAndConsumeState(state) -> boolean` は残し、`_readState(state).valid` を返す(既存テストを変えない)。
  - `async function _encryptForApp(appPublicKey: Uint8Array, payload: object) -> { epk: string, iv: string, ct: string }`(3つとも base64url、パディング無し)

**暗号の方式(サーバーと Android で一致させる。変えない)**

- 公開鍵の表現: P-256 の非圧縮点(65バイト、先頭 `0x04`)を base64url(パディング無し)にしたもの。`pk` も `epk` もこの形式。
- 手順:
  1. サーバーが使い捨ての P-256 鍵ペアを作る(`epk` がその公開鍵)。
  2. `shared` = ECDH(サーバーの秘密鍵, アプリの公開鍵)の X 座標32バイト。
  3. `key` = HKDF-SHA256(ikm = `shared`、salt = 32バイトのゼロ、info = `UTF-8("sellerlens-spapi-auth-v2")` ‖ `epk`(65バイト) ‖ アプリの公開鍵(65バイト)、出力32バイト)。
  4. `iv` = 乱数12バイト。
  5. `ct` = AES-256-GCM(key, iv, 平文, 追加認証データ = `UTF-8("sellerlens-spapi-auth-v2")`)の暗号文に、16バイトのタグを続けたもの。
  6. 平文 = `UTF-8(JSON.stringify({ refresh_token, selling_partner_id }))`。

**state の形式**

- iOS(今のまま): `<issuedAtMs>.<nonce>.<署名の16進>`。署名対象は `<issuedAtMs>.<nonce>`。
- Android(新設): `<issuedAtMs>.<nonce>.<payload>.<署名の16進>`。`payload` は `base64url(JSON.stringify({ p: 'android', pk: '<公開鍵の base64url>' }))`。署名対象は `<issuedAtMs>.<nonce>.<payload>`。
- 有効期限(`STATE_TTL_MS` = 10分)と署名鍵(`OAUTH_STATE_SECRET`)は共通。

**ルートの変更**

- `/oauth/login`: `req.query.platform === 'android'` のとき、`pk` を検証する(base64url として復号でき、65バイトで、先頭が `0x04` で、P-256 の公開鍵として `crypto.subtle.importKey` できる)。不正なら 400 のエラー HTML を返し、Amazon へリダイレクトしない。正しければ Android 用の state で今と同じ認可 URL へリダイレクトする。`platform` が無ければ今の処理のまま。
- `/oauth/callback`: `_readState` の結果が `platform === 'android'` のとき、`_encryptForApp` の結果で `barcodesedori://spapi-auth?v=2&epk=…&iv=…&ct=…` を作り、今と同じ HTML(自動で戻る・戻らなければリンクをタップ)で返す。応答のどこにも平文の refresh token と出品者 ID を含めない。iOS の state のときは今の処理のまま。

- [ ] **Step 1: 失敗するテストを書く**

既存の `withEnv`、`createMockRes`、`global.fetch` の差し替え方をそのまま使う。

```js
test('_createState: extra 無しは今までどおり3要素', async () => {});
test('_readState: Android 用 state は valid で platform と公開鍵を返す', async () => {});
test('_readState: payload を書き換えた state は無効', async () => {});
test('_readState: 既存の3要素 state は valid で platform は ios', async () => {});
test('_readState: 期限切れ・別の秘密鍵・要素数違いは無効', async () => {});
test('_encryptForApp: アプリの秘密鍵で復号すると元の JSON に戻る', async () => {
  // テスト側は ECDH deriveBits → HKDF → AES-GCM を自前で組んで復号する(実装の関数を使わない)
});
test('_encryptForApp: 呼ぶたびに epk と iv が変わる', async () => {});
test('既知の入出力: fixtures/spapi-auth-v2-vector.json の暗号文を、記載の秘密鍵で復号すると記載の平文になる', async () => {});
test('Review Focus 5: platform=android で pk 無し・長さ違い・先頭が0x04でない・曲線上に無い点は 400 で、リダイレクトしない', async () => {});
test('handleOAuthLogin: platform=android で正しい pk なら4要素の state でリダイレクトする', async () => {});
test('handleOAuthLogin: platform 無しは3要素の state(今までどおり)', async () => {});
test('Review Focus 5: Android の state で戻ると v=2 のリンクを返し、応答本文に refresh token と出品者 ID の平文が無い', async () => {});
test('handleOAuthCallback: iOS の state では今までどおり refresh_token= を含むリンクを返す', async () => {});
```

- [ ] **Step 2: 失敗を確認する**

Run: `cd server && node --test test/oauth.test.js`
Expected: 新しいテストが FAIL

- [ ] **Step 3: `oauth.js` を実装する**

`crypto.subtle` の `ECDH`(`deriveBits`、256ビット)、`HKDF`、`AES-GCM` を使う。

- [ ] **Step 4: 既知の入出力のフィクスチャを作る**

実装した `_encryptForApp` を1回動かして `server/test/fixtures/spapi-auth-v2-vector.json` を作る。内容: `{ "note": "テスト専用。本物の鍵やトークンではない", "appPrivateKeyPkcs8": "<base64>", "appPublicKey": "<base64url>", "epk": "…", "iv": "…", "ct": "…", "plaintext": { "refresh_token": "Atzr|test-refresh-token", "selling_partner_id": "A1TESTSELLER" } }`。

- [ ] **Step 5: 成功を確認する**

Run: `cd server && npm test`
Expected: 全件 PASS

- [ ] **Step 6: README を更新してコミット**

```bash
git add server/src/oauth.js server/test/oauth.test.js server/test/fixtures/spapi-auth-v2-vector.json README.md
git commit -m "Amazon連携の戻りをAndroid向けに公開鍵で暗号化(iOS向けは不変、未デプロイ)"
git push origin main
```

---

## 完了の確認

- [ ] `cd server && npm test` が全件成功する(既存439件 + 追加分)。
- [ ] `git diff a4cad23 -- server/src/billing/apple.js server/src/billing/state.js` が空である。
- [ ] `README.md` の実装履歴に Task 4・5・6 の項目があり、どれも「未デプロイ」と書いてある。
- [ ] デプロイはしていない。依頼者へ「デプロイ前に必要な作業」(Secrets 2つの登録、KV `config-android` の作成、ステージングでの確認)を報告する。
