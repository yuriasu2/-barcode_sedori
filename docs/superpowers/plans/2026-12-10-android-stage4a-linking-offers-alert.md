# Android版 段階4a: Amazon 連携・Keepa キー・オファー一覧・利益アラート Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Android 版で Amazon 連携(SP-API の認可)と自前の Keepa キーを使えるようにし、連携・キーの有無で検索の無料枠・待ち時間・グラフが iOS 版と同じに変わり、オファー一覧と利益アラートが動くところまで作る。

**Architecture:** 連携の戻りは、連携のたびに作る使い捨ての P-256 鍵で復号できた `v=2` の URL だけを受け付ける。暗号と URL の解析は Android の API に触れない Kotlin(`link/`)に置き、サーバーのテストと同じ既知の入力で JVM 単体テストを書く。連携の進行状態(秘密鍵)は `AppContainer` が持つ `AmazonLinkCoordinator` のメモリだけに置き、ディスクにも `savedInstanceState` にも書かない。秘密値の保存は `SettingsStore` の `suspend` 関数に一本化し、保存できなかったら「完了」と見せない。判定(無制限・待ち時間・グラフ・オファーの並び・利益アラート)は純粋関数にして表でテストする。

**Tech Stack:** 段階3までのものだけ(Kotlin、Compose + Material 3、OkHttp、kotlinx.serialization、DataStore、Custom Tabs、JCA の標準暗号)。**依存の追加は無い。** 権限を1つ足す(`android.permission.VIBRATE`。利益アラートの長い振動のため)。

**Spec:** `docs/superpowers/specs/2026-12-09-android-version-design.md`(2章、5.1〜5.5、6.3、6.5、7章、8章の段階4、8.1 の段階4の6項目、8.2、8.3、8.4、8.5)

**段階4の分け方:** 段階4は 4a(この計画)と 4b(仕入れリスト・仕入れフォーム・SKU・送料・説明文テンプレート・CSV・手数料・出品制限・一括出品)に分ける。4b の計画は 4a の実装が終わってから書く(4b は 4a が作る `SettingsStore` の連携状態・設定画面の作りの上に乗るため)。4b へ送る事項はこの文書の末尾にある。

**略記:** `P` = `android/app/src/main/kotlin/jp/sellira/sellerlens`、`T` = `android/app/src/test/kotlin/jp/sellira/sellerlens`、`IOS` = `ios/BarcodeSedori/Sources`、`FS` = `android/scripts/fake_server.py`、`RES` = `android/app/src/main/res`。

**調査メモ(git 管理外。実装者が担当箇所を読む補助資料):** `.superpowers/sdd/stage4-digests/` の `stage4-digest-linking.md`(連携・Keepa・サーバーの OAuth)、`stage4-digest-alert-offers.md`(利益アラート・オファー・検索まわり)、`stage4-digest-android-current.md`(Android の現状)。メモと iOS のソースが食い違うときはソースが正しい。

## Global Constraints

- iOS 版のソース(`IOS/`)が仕様書。文言・既定値・判定は iOS の該当ファイルを読んで同じにする。iOS に無い挙動を発明しない。この計画が iOS と違う値・文言を明記している箇所だけは計画に従う(下の「iOS と変える点」)。
- `ios/` と `server/` 以下のファイルを変更しない(読むのはよい)。`IOS/API/APIClient.swift` は冒頭 4〜60 行以外を開かない・引用しない。`IOS/Store/Analytics.swift` は開かない。
- **依存を足さない。** 足したくなったら(暗号ライブラリ、Navigation Compose、Robolectric、Mockito、`security-crypto` など)実装せずに報告する。暗号は JCA の標準部品(`KeyPairGenerator("EC")`、`KeyAgreement("ECDH")`、`Mac("HmacSHA256")`、`Cipher("AES/GCM/NoPadding")`)だけで組む。独自の暗号方式を作らない。
- **Amazon の refresh token・出品者 ID・Keepa キー・連携用の秘密鍵・戻り URL(`epk`/`iv`/`ct`)を、ログ・画面・例外の文言・計測・報告・コミットメッセージに出さない。** 保存先は `SecureStore` だけ。秘密鍵は保存しない。URL のクエリに秘密値を載せない(`pk` は公開鍵なので可)。
- 行動計測へ渡してよいのは `AnalyticsEvent` の値だけ。ASIN・価格・出品者 ID・オファーの中身を、イベントにもログにも入れない。この計画で新しいイベントは足さない(`AmazonLinkCompleted` と既存の `PaywallShown` のトリガーを使うだけ)。
- **Pro かどうかはサーバーが返した `pro` だけ**(`EntitlementStore.isPro`)。連携しているかどうかは `SettingsStore.spApiLinkUsable` だけ。画面でこの2つを別の値から推測しない。
- 本番サーバー(`https://api.sellira.jp`)を呼ばない。本物の Amazon の認可画面を開かない。画面の確認は偽サーバー(`FS`、127.0.0.1:8787、エミュレータからは `http://10.0.2.2:8787`)に向けて行う。エミュレータで `adb shell pm clear`・アンインストール・`connectedDebugAndroidTest` を行うとサーバー URL が本番に戻るので、**すべての起動に `--es debugServerUrl http://10.0.2.2:8787` を付ける**。リリース版は機内モードでしか起動しない。
- エミュレータ(AVD `sellerlens_api36`)は設計者が起動しておく。実装者は起動・停止・削除をしない。終わったら画面サイズ・密度・文字の大きさ・機内モードを元に戻す。偽サーバーは自分で起動した分だけ自分で止める。エミュレータの Chrome が初回画面(規約への同意)を出したら、**同意せず**、Task 4 に書いた代わりの手順で確認する。
- 本番の広告をタップしない。テスト広告でも表示確認に必要な回数を超えてタップしない。
- デバッグ専用の機能は `BuildConfig.DEBUG` で囲む。秘密値をコミットしない。`android/local.properties` に項目を足さない。
- 画面に「App Store」「Apple ID」「iPhone」「Keychain」を書かない。
- 数値の区切りと日付の書式は `Locale.JAPAN` 固定。時計・待ち時間は引数で差し替えられる形にして、テストでは実時間を待たない。
- 画面の状態は `ViewModel` + `StateFlow`。システムの戻る操作で、ダイアログ・下位の画面・商品詳細が1段ずつ閉じること。
- 文言は、画面の見出し・ボタン・注記を `RES/values/strings.xml` に、判定に近い文言(結果メッセージなど)を Kotlin の `object` に置く(既存の流儀)。
- コマンドはすべて `android/` で `source scripts/env.sh` を実行したシェルで行う。各タスクの最後に `./gradlew testDebugUnitTest assembleDebug lint -q` が通り、lint の指摘が既存の `MissingApplicationIcon` 1件だけであること。単体テストの件数は `app/build/test-results/testDebugUnitTest/*.xml` の合計で報告する(着手時 515 件)。待ち合わせに `pgrep -f` のループを書かない。
- **同じフォルダで別のセッション(iOS・サーバー側)が同時に作業している。** コミットの前に `git status --short` を見て、自分が変更していないファイルをコミットに入れない。`README.md` と `docs/infra.drawio` は相手も編集するので、`git diff -- README.md` が自分の追記だけであることを確かめてから add する(相手の未コミットの変更が混ざっていたら、コミットせずに報告する)。push が拒否されたら `git pull --rebase origin main` してから push する(force push しない)。 ステージ(index)も相手と共有なので、各タスクのコミットは `git commit -m "…" -- <add したのと同じパス…>` の形にして、相手が add しただけの変更を巻き込まない(各タスク末尾のコマンド例にも、この `-- <パス…>` を付けて実行する)。ブランチを切り替えない。
- コミットは main ブランチへ、パスを指定して行う(`git add <パス…>`)。`git add -A` や `git add .` を使わない。作業ツリーの `design/appstore-screenshots/phone_alert.png` の削除には触らない。コミットのたびに `git push origin main`。コミットメッセージは日本語、末尾に `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`。
- 画面に見える機能を足したタスク(Task 4〜9)は、同じコミットで `README.md` の「## 実装履歴」の先頭に日付付きの1行を足す。
- 設計書やこの計画と矛盾する変更が必要になったら、実装せずに報告する。

### iOS と変える点(この計画が決めたこと)

| 項目 | iOS | Android(この計画) | 理由 |
|---|---|---|---|
| 連携の戻り | 平文の `refresh_token=`(v1) | 暗号化した `v=2&epk=&iv=&ct=` だけ。平文は拒否 | 設計書 6.3・6.5。Android では他のアプリが同じ URL スキームを名乗れる |
| 戻りの受け取り | `ASWebAuthenticationSession` | Custom Tabs + 戻り専用の表示なしの Activity(`LinkCallbackActivity`)。受け取ったら `MainActivity` を `CLEAR_TOP` で前へ出して自分は終わる | Android に同等の仕組みが無い。`MainActivity` の起動方式(`launchMode`)は変えない(`singleTask` にすると、Amazon のログイン中にホームへ出てアイコンから戻ったときログイン画面が閉じる) |
| キャンセルの検知 | あり(処理中はボタン無効) | 無し。ボタンは常に押せ、押すたびに鍵を作り直す | Custom Tabs は閉じたことをアプリへ知らせない |
| 進行中の流れの期限 | 無し | 開始から10分(サーバーの state の期限と同じ) | 古い鍵をメモリに残さない |
| 開始 URL の条件 | https のみ | https。デバッグ版で接続先がローカルの偽サーバーのときだけ http も可 | エミュレータで流れを確認するため |
| 連携の解除 | トークンだけ消す(有効フラグは true のまま) | トークンを消し、有効フラグも false にする。出品者 ID は残す(iOS と同じ) | 下の「再連携の案内」の条件と両立させるため |
| 再連携の案内が出る条件 | トークンあり・出品者 ID 空 | それに加えて「有効フラグ true・トークン空」(バックアップ復元、保存用の鍵の作り直し) | 設計書 8.1。Android は再インストールで秘密値が消える |
| 再連携の注記の文言 | 「アプリの再インストールなどにより、出品に必要な情報が失われています。…」 | 「機種変更やアプリの再インストールなどにより、連携の情報が失われています。お手数ですが、もう一度ログインしてください。」 | 失われるのが出品者 ID だけではない |
| 秘密値の保存に失敗したとき | 見ない | 連携・キーを「完了」と見せず、案内を出す。メモリにも残さない | 設計書 8.1(再起動で未連携に戻るのを黙って起こさない) |
| Keepa キーの保存 | 入力のたびに保存、検証なし、欄を空にして削除 | 「保存」ボタンで確定、前後の空白を除き使えない文字を弾く、「キーを削除」ボタン | 設計書 8.1。保存の失敗を伝える場所が要る |
| グラフ取得前の5秒待ち | 連携済み かつ キー未設定(Pro を見ない) | 連携済み かつ「Pro でキーあり」でない | キーを実際に送るのは Pro のときだけ。iOS は無料・連携済み・キーありで待たずに共有の枠を使う(食い違い) |
| Amazon 連携画面の出し方 | シート | 画面全体を覆うダイアログ(ペイウォールと同じ作り) | どのタブからでも開いて元の場所へ戻れるようにする |
| 検索タブからの商品詳細 | NavigationLink | 検索タブの上に重ねて表示(戻るで閉じる) | Navigation Compose を使っていない(設計書 8.2) |
| ロック中のオファーのぼかし | `blur(4)` | Android 12 以上は `blur(4.dp)`、それ未満は不透明度 0.25 | 古い Android に標準のぼかしが無い |
| アラート設定の数値欄 | 空欄・巨大値の扱いが未定義 | 数字だけ・9桁まで。空欄のまま離れたら直前の値に戻す | 0 と空欄で意味が変わる(出品者数の 0 は「判定しない」) |
| 利益アラートの振動 | システムの長い振動を 0.7 秒間隔で2回 | 0.5 秒・0.2 秒空け・0.5 秒の波形を1回再生 | 同じ体感を Android の API で出す |

## Review Focus

仕様が暗に求めているが、放っておくとテストされない入力・状況。各行のテストは担当タスクに入れてある。

1. **自分が始めていない・期限切れ・別の鍵・改ざん・平文(`refresh_token=`)・項目が重複した戻り URL** → 何も保存しない。落ちない。「確認できませんでした」の案内だけ出る。別のアプリが URL を投げ込んでも連携が書き換わらない。(Task 2、Task 3)
2. **保存用の鍵が使えなくなった端末・保存に失敗する端末** → 連携・Keepa キーを「完了」と見せない。課金の資格の保存も同じ作り直しの対象になる。一時的な失敗では、保存済みの秘密値を消さない。(Task 1、Task 3、Task 5)
3. **バックアップから復元して「連携オン」だけが戻った端末** → 連携済みとして扱わない(検索は無料枠あり・7秒)。連携画面に「再連携が必要です」が出る。(Task 1、Task 4)
4. **連携済みの無料利用者** → 検索は無制限・1秒だが、グラフだけ枠切れになりうる。そのとき案内が出る。連携を解除したら、その場で無料枠あり・7秒に戻る。(Task 6、Task 7)
5. **オファーが 0 件・送料込み価格が無い・同じ内容が2件・6件以上・Keepa 経路(オファー無し)・オファーを保存していない古い履歴** → 落ちない。並びが安定している。ロックか「オファーがありません」になる。(Task 8)
6. **利益アラートの設定が空欄・0・巨大値、`profitInputs` が無い応答、Pro でない利用者、Pro が外れた利用者** → 発火しない。落ちない。設定は残る。(Task 9)

---

## ファイル構成

**新しく作るファイル**

| ファイル | 役割 |
|---|---|
| `P/link/SpApiAuthCrypto.kt` | 連携用の鍵ペアの生成、ECDH → HKDF → AES-GCM の復号、base64url |
| `P/link/SpApiAuthCallback.kt` | 戻り URL の解析と、復号した本文からの取り出し |
| `P/link/AmazonLinkCoordinator.kt` | 連携の開始(URL を作る)、戻りの処理、保存、結果メッセージ |
| `P/link/LinkCallbackActivity.kt` | 連携の戻り(`barcodesedori://spapi-auth`)を受ける表示なしの Activity |
| `P/ui/link/AmazonLinkScreen.kt`、`AmazonLinkViewModel.kt` | Amazon 連携画面(ログイン、状態、解除、接続テスト、説明) |
| `P/ui/settings/KeepaLinkScreen.kt`、`KeepaLinkViewModel.kt` | Keepa 連携画面 |
| `P/ui/settings/ProfitAlertSettingsScreen.kt` | アラート設定画面 |
| `P/models/ProfitAlert.kt` | 利益アラートの設定の型と判定 |
| `P/ui/offers/OffersPanels.kt` | 新品・中古のオファー一覧パネル |
| `P/ui/common/AlertVibrator.kt` | 利益アラートの振動 |
| `android/scripts/fake_oauth_encrypt.js` | 偽サーバーが連携の戻りを暗号化するための補助(Node)|
| `RES/drawable-nodpi/login_with_amazon.png` | Login with Amazon のボタン画像(iOS と同じ公式素材の写し) |

**変更する主なファイル**: `P/store/SecureStore.kt`、`P/store/SettingsStore.kt`、`P/store/SearchPolicy.kt`、`P/store/GraphRepository.kt`、`P/store/AppNavigation.kt`、`P/api/ApiClient.kt`、`P/AppContainer.kt`、`android/app/src/main/AndroidManifest.xml`、`P/ui/RootScreen.kt`、`P/ui/search/*`、`P/ui/products/ProductDetailScreen.kt`、`P/ui/products/HistoryRow.kt`、`P/ui/settings/SettingsTab.kt`、`P/models/OffersModels.kt`、`P/models/ScanHistoryItem.kt`、`RES/values/strings.xml`、`FS`、`README.md`、`docs/infra.drawio`。

---

### Task 1: 秘密値の保存を堅くする(鍵の作り直し、保存の成否、連携状態の公開)

設計書 8.1 の段階4の項目(鍵の作り直しと再試行、保存失敗を伝える経路、入力値の検証、メインスレッドを避ける、テスト用に別名を差し替え、復元後の再連携の判定)と、8.4 の「課金の資格も対象」をここで片付ける。

**Files:**
- Modify: `P/store/SecureStore.kt`、`P/store/SettingsStore.kt`
- Modify: `T/fakes/InMemorySecureStore.kt`(書き込み失敗を再現する `var failWrites: Boolean = false` を足す。true の間 `set` は false を返し何も変えない)
- Modify: `android/app/src/androidTest/kotlin/jp/sellira/sellerlens/store/KeystoreSecureStoreTest.kt`(場所が違えば実物に合わせる)
- Test: `T/store/KeystoreSecureStoreRecoveryTest.kt`(新規)、`T/store/SettingsStoreTest.kt`
- 既存の setter を使っているテスト(`T/api/ApiClientTest.kt` ほか)を新しい関数へ書き換える

**Interfaces:**
- Consumes: `SecureCodec`、`KeyValueStore`、`InMemoryKeyValueStore`(既存)
- Produces:

```kotlin
// P/store/SecureStore.kt
internal interface SecureBacking {
    fun read(key: String): String?                 // 文字列以外が入っていたら、その項目を消して null
    fun write(key: String, value: String): Boolean // 同期で書く。書けたら true
    fun remove(key: String)
    fun clear(): Boolean
}
class KeystoreSecureStore internal constructor(
    private val backing: SecureBacking,
    private val loadKey: () -> SecretKey,
    private val recreateKey: () -> SecretKey,      // 鍵を消して作り直し、新しい鍵を返す
) : SecureStore {
    constructor(context: Context, keyAlias: String = DEFAULT_KEY_ALIAS, prefsName: String = DEFAULT_PREFS_NAME)
    companion object {
        const val DEFAULT_KEY_ALIAS = "sellerlens.secure.v1"
        const val DEFAULT_PREFS_NAME = "secure_store"
    }
}

// P/store/SettingsStore.kt
enum class SecretSaveResult { SAVED, INVALID_CHARACTERS, STORAGE_FAILED }
object SecretValue { fun normalize(raw: String): String? }   // 前後の空白と改行を除く。残りが空、または 0x21〜0x7E 以外を含めば null
class SettingsStore(prefs: KeyValueStore, secure: SecureStore, isDebug: Boolean, io: CoroutineDispatcher = Dispatchers.IO) {
    val spApiLinkUsable: StateFlow<Boolean>     // spapiLinkEnabled && refreshToken が空白でない
    val keepaKeyUsable: StateFlow<Boolean>      // keepaApiKey が空白でない(Pro は見ない)
    val needsSpApiRelink: StateFlow<Boolean>    // (spapiLinkEnabled && トークン空) || (トークンあり && 出品者 ID 空)
    suspend fun saveSpapiLink(refreshToken: String, sellerId: String): SecretSaveResult
    suspend fun clearSpapiLink()                // トークンを消し、spapiLinkEnabled = false。出品者 ID は残す
    suspend fun saveKeepaApiKey(value: String): SecretSaveResult
    suspend fun clearKeepaApiKey()
}
```

既存の `spapiLinkEnabled` / `spapiRefreshToken` / `spapiSellerId` / `keepaApiKey`(`StateFlow`)と、その時点の値を返す `isSpApiLinkUsable` / `isKeepaKeyUsable` は残す。**`setSpapiLinkEnabled` / `setSpapiRefreshToken` / `setSpapiSellerId` / `setKeepaApiKey` は削除する。**

- [ ] **Step 1: `KeystoreSecureStoreRecoveryTest` を書く**(JVM。`SecureBacking` はテスト内のメモリ実装、鍵は `SecretKeySpec`)

「使えない鍵」は長さ5バイトの `SecretKeySpec(ByteArray(5), "AES")`(`cipher.init` が `InvalidKeyException` を投げる)、「使える鍵」は32バイト。

| テスト名 | 準備 | 確認 |
|---|---|---|
| `setRecreatesKeyOnceWhenKeyIsInvalid` | `loadKey` = 使えない鍵、`recreateKey` = 使える鍵(呼ばれた回数を数え、以後 `loadKey` も使える鍵を返す)。`backing` に別の項目 `"old"` を入れておく | `set("a","v")` が true。作り直しは1回。`backing.read("old")` は null(保存を空にしてから作り直す)。`get("a") == "v"` |
| `setReturnsFalseWhenRecreatedKeyAlsoFails` | `loadKey` も `recreateKey` も使えない鍵 | `set` が false。作り直しは1回だけ(繰り返さない) |
| `setDoesNotRecreateOnTransientFailure` | `loadKey` が `java.security.ProviderException` を投げる。`backing` に `"old"` | `set` が false。作り直し 0 回。`"old"` が残っている |
| `setDoesNotRecreateWhenWriteFails` | 鍵は使える。`backing.write` が false | `set` が false。作り直し 0 回 |
| `recreateFailureReturnsFalse` | `loadKey` = 使えない鍵、`recreateKey` が例外 | `set` が false。例外が外へ出ない |
| `getRemovesCorruptedEntryOnly` | 鍵は使える。`backing` に `"x"` = `"not-base64!!"`、`"y"` = 正しく暗号化した値 | `get("x")` が null で項目が消える。`get("y")` は読める |

- [ ] **Step 2: テストが失敗することを確認**(`./gradlew testDebugUnitTest --tests '*KeystoreSecureStoreRecoveryTest'` → コンパイルエラー)

- [ ] **Step 3: `KeystoreSecureStore` を上の形に直す**

`set` の手順: 鍵を取って暗号化 → 書く。暗号化(鍵の取得を含む)が `java.security.InvalidKeyException`(`KeyPermanentlyInvalidatedException` はその子)か `java.security.UnrecoverableKeyException` で失敗したときだけ、`backing.clear()` → `recreateKey()` → もう一度暗号化して書く、を**1回だけ**行う。それ以外の例外・書き込みの失敗では作り直さない(一時的な不調で連携を消さないため)。`get` と `delete` の挙動は今のまま。公開コンストラクタは、SharedPreferences を包む `SecureBacking` と、`keyAlias` の鍵を読む/作る/消して作り直す関数を渡す。`AppContainer` の `KeystoreSecureStore(appContext)` は変えない。

- [ ] **Step 4: `SettingsStoreTest` に追記する**(`runTest`、`io = UnconfinedTestDispatcher(testScheduler)`)

| テスト名 | 操作 | 確認 |
|---|---|---|
| `saveSpapiLinkStoresBothAndEnables` | `saveSpapiLink(" tok ", "SELLER")` | `SAVED`。`spapiRefreshToken.value == "tok"`、`spapiSellerId.value == "SELLER"`、`spapiLinkEnabled.value`、`spApiLinkUsable.value`、`!needsSpApiRelink.value`。`secure.get("spapi.refreshToken") == "tok"` |
| `saveSpapiLinkRejectsIllegalCharacters` | `saveSpapiLink("to\nken", "S")`、`("tok", "セラー")`、`("", "S")`、`("tok", " ")` | どれも `INVALID_CHARACTERS`。保存も状態も変わらない |
| `saveSpapiLinkStorageFailureLeavesUnlinked` | `secure.failWrites = true` で `saveSpapiLink("tok","S")` | `STORAGE_FAILED`。`spapiRefreshToken.value == ""`、`!spApiLinkUsable.value`、`!spapiLinkEnabled.value` |
| `saveSpapiLinkRollsBackTokenWhenSellerIdFails` | トークンの書き込みだけ成功し、出品者 ID の書き込みが失敗する `SecureStore` | `STORAGE_FAILED`。`secure.get("spapi.refreshToken") == null` |
| `clearSpapiLinkKeepsSellerId` | 保存後に `clearSpapiLink()` | `spapiRefreshToken.value == ""`、`!spapiLinkEnabled.value`、`spapiSellerId.value == "SELLER"`、`!needsSpApiRelink.value`、`secure.get("spapi.refreshToken") == null` |
| `needsRelinkWhenOnlyFlagWasRestored` | `prefs` に `settings.spapiLinkEnabled = true`、`secure` は空で生成 | `needsSpApiRelink.value`、`!spApiLinkUsable.value`、`!isSpApiLinkUsable` |
| `needsRelinkWhenSellerIdIsMissing` | `prefs` のフラグ true、`secure` にトークンだけ | `needsSpApiRelink.value`、`spApiLinkUsable.value` |
| `saveKeepaApiKeyValidatesAndStores` | `saveKeepaApiKey("  abc123 \n")` → `saveKeepaApiKey("a b")` → `saveKeepaApiKey("キー")` | 順に `SAVED`(値は `"abc123"`、`keepaKeyUsable.value`)、`INVALID_CHARACTERS`、`INVALID_CHARACTERS`(値は `"abc123"` のまま) |
| `saveKeepaApiKeyStorageFailure` | `failWrites = true` | `STORAGE_FAILED`。`keepaApiKey.value == ""` |
| `clearKeepaApiKeyRemoves` | 保存後に `clearKeepaApiKey()` | `keepaApiKey.value == ""`、`!keepaKeyUsable.value`、`secure.get("keepa.apiKey") == null` |

- [ ] **Step 5: `SettingsStore` を実装する**

保存は `withContext(io)` の中で行い、**保存できたときだけ**メモリの値を更新する。`saveSpapiLink` の順は トークン → 出品者 ID → 有効フラグ。出品者 ID が書けなかったらトークンを消して `STORAGE_FAILED`。派生の3つの `StateFlow` は、値を変える関数の最後に計算し直す(`stateIn` 用のスコープを足さない)。削除した setter を呼んでいた箇所(テストだけのはず)を新しい関数へ直す。

- [ ] **Step 6: エミュレータ用のテストを、本物の鍵と保存から切り離す**

`KeystoreSecureStoreTest` は `KeystoreSecureStore(context, keyAlias = "sellerlens.secure.test", prefsName = "secure_store_test")` を使い、`@After` でその別名の鍵と保存を消す。作り直しの確認を1件足す: 値を保存 → `AndroidKeyStore` から別名の鍵を消す → 別の値を `set` して true、`get` で読める(消えた鍵は作り直される)。

- [ ] **Step 7: 確認とコミット**

`./gradlew testDebugUnitTest assembleDebug lint -q` が通る。エミュレータで `./gradlew connectedDebugAndroidTest` を流し、結果 XML(`app/build/outputs/androidTest-results/connected/**/*.xml`)の件数が 0 でなく失敗 0 であることを報告に書く。**課金の資格は同じ `SecureStore.set` を通るので `BillingClient` は変えない**(変えたくなったら報告)。

```bash
git add android/app/src && git commit -m "Android: 秘密値の保存を堅くする(鍵の作り直しと再試行、保存の成否、復元後の再連携の判定)" && git push origin main
```

---

### Task 2: 連携の暗号と戻り URL の解析

**Files:**
- Create: `P/link/SpApiAuthCrypto.kt`、`P/link/SpApiAuthCallback.kt`
- Test: `T/link/SpApiAuthCryptoTest.kt`、`T/link/SpApiAuthCallbackTest.kt`

**Interfaces:**
- Consumes: Task 1 の `SecretValue.normalize`(サーバー側の仕様は `server/src/oauth.js` の `_encryptForApp` と、調査メモ `stage4-digest-linking.md` の 3.3)
- Produces:

```kotlin
object SpApiAuthCrypto {
    const val LABEL = "sellerlens-spapi-auth-v2"
    class AppKeyPair(val privateKey: java.security.PrivateKey, val publicKeyRaw: ByteArray)  // publicKeyRaw = 0x04 ‖ X(32) ‖ Y(32)
    fun generateKeyPair(): AppKeyPair
    /** 復号できなければ null(例外を外へ出さない)。 */
    fun decrypt(keyPair: AppKeyPair, epk: ByteArray, iv: ByteArray, ct: ByteArray): ByteArray?
    fun base64UrlEncode(bytes: ByteArray): String          // パディング無し
    fun base64UrlDecode(text: String): ByteArray?          // [A-Za-z0-9_-] 以外・長さ不正は null
    internal fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray
    internal fun isOnCurve(raw: ByteArray): Boolean        // 65 バイト・先頭 0x04・P-256 の式を満たす
}
data class SpApiCredentials(val refreshToken: String, val sellerId: String)
sealed interface SpApiAuthCallback {
    data object NotOurs : SpApiAuthCallback                 // スキームかホストが違う
    data object Rejected : SpApiAuthCallback                // 自分宛てだが受け付けない形
    class Encrypted(val epk: ByteArray, val iv: ByteArray, val ct: ByteArray) : SpApiAuthCallback
    companion object {
        fun parse(url: String): SpApiAuthCallback
        fun credentials(plaintext: ByteArray): SpApiCredentials?
    }
}
```

固定の仕様(サーバーと一致させる。変えない): 曲線 P-256。ECDH の共有値は X 座標 32 バイトそのまま。HKDF-SHA256、salt はゼロ 32 バイト、info は `UTF8(LABEL) ‖ epk(65) ‖ アプリの公開鍵(65)`、出力 32 バイト。AES-256-GCM、nonce は `iv`(12 バイト)、AAD は `UTF8(LABEL)`、`ct` は 暗号文 ‖ タグ(16 バイト)。平文は UTF-8 の JSON `{"refresh_token": …, "selling_partner_id": …}`。`epk`・`iv`・`ct` と `pk` は base64url・パディング無し。受け付ける長さは `epk` 65 バイト(先頭 `0x04`)、`iv` 12 バイト、`ct` 17〜4096 バイト。

- [ ] **Step 1: `SpApiAuthCryptoTest` を書く**

| テスト名 | 内容 |
|---|---|
| `decryptsServerVector` | `File("../../server/test/fixtures/spapi-auth-v2-vector.json")`(Gradle の単体テストの作業フォルダは `android/app`)を読む。`appPrivateKeyPkcs8`(標準 base64 の PKCS#8)と `appPublicKey` から `AppKeyPair` を組み、`epk`・`iv`・`ct` を復号。`SpApiAuthCallback.credentials(…)` の結果が、同じファイルの `plaintext.refresh_token` / `plaintext.selling_partner_id` と一致。ファイルが無ければ、パスを含む文言で失敗させる |
| `hkdfMatchesRfc5869Case1` | IKM = `0x0b` を22個、salt = `000102…0c`(13バイト)、info = `f0f1…f9`(10バイト)、長さ 42 → `3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865` |
| `generatedPublicKeyIsUncompressedPoint` | `generateKeyPair().publicKeyRaw` が 65 バイト・先頭 `0x04`・`isOnCurve` が true。2回作ると違う値 |
| `roundTripWithFreshKeys` | テスト側でサーバー役(使い捨て鍵で ECDH → HKDF → AES-GCM の暗号化)を JCA で書き、`decrypt` が元の本文を返す |
| `rejectsTamperedCiphertext` | `ct` の1ビットを変える / `iv` を変える / 別の `AppKeyPair` で復号 → どれも null |
| `rejectsPointNotOnCurve` | `epk` の Y の1ビットを変える / 64 バイト / 先頭 `0x02` → null(例外にならない) |
| `base64UrlRejectsPaddingAndForeignCharacters` | `"AQID"` → `[1,2,3]`。`"AQID="`、`"AQ+D"`、`"AQ/D"`、`""`、`"A"` → null |

- [ ] **Step 2: `SpApiAuthCallbackTest` を書く**(下の表の1行が1テスト。`E`・`I`・`C` は、それぞれ 65 バイト(先頭 `0x04`)・12 バイト・40 バイトを base64url にした文字列)

| 入力 | 期待 |
|---|---|
| `barcodesedori://spapi-auth?v=2&epk=E&iv=I&ct=C` | `Encrypted`(3つのバイト列が一致) |
| `BARCODESEDORI://spapi-auth?v=2&epk=E&iv=I&ct=C` | `Encrypted`(スキームは大文字小文字を区別しない) |
| `https://spapi-auth?v=2&epk=E&iv=I&ct=C` | `NotOurs` |
| `barcodesedori://other?v=2&epk=E&iv=I&ct=C` | `NotOurs` |
| `barcodesedori://spapi-auth?refresh_token=tok&selling_partner_id=S`(iOS の形) | `Rejected` |
| `…?v=2&epk=E&iv=I&ct=C&refresh_token=tok` | `Rejected`(平文の項目が混ざっていたら拒否) |
| `…?v=1&epk=E&iv=I&ct=C`、`…?epk=E&iv=I&ct=C`(v 無し) | `Rejected` |
| `…?v=2&epk=E&iv=I`(ct 無し)、`…?v=2&epk=E&epk=E&iv=I&ct=C`(重複) | `Rejected` |
| `epk` が 64 バイト / 先頭 `0x02` / `iv` が 11 バイト / `ct` が 16 バイト(タグだけ)/ `ct` が 4097 バイト | `Rejected` |
| `epk` に `+` や `=` を含む | `Rejected` |
| `not a url`、空文字 | `NotOurs`(例外にならない) |

`credentials` のテスト: `{"refresh_token":"Atzr|x","selling_partner_id":"A1"}` → 値が取れる。知らない項目が増えていても取れる。`selling_partner_id` が `""`・項目が無い・`refresh_token` に改行や非 ASCII・JSON でない・配列 → null。

- [ ] **Step 3: 失敗を確認**(コンパイルエラー)

- [ ] **Step 4: 実装する**

URL の解析は `java.net.URI`(`android.net.Uri` を使わない。JVM で試すため)。受け取った `epk` は、鍵として読み込む前に `isOnCurve` で確かめる(曲線の外の点を計算に入れない)。`credentials` は値を `SecretValue.normalize` に通し、null なら全体を null にする。秘密値を `toString()` に出さない(`SpApiCredentials` は `toString` を上書きして値を伏せる)。

- [ ] **Step 5: 成功を確認してコミット**

```bash
git add android/app/src && git commit -m "Android: Amazon 連携の戻りの復号と URL の解析(サーバーの既知の入力で確認)" && git push origin main
```

---

### Task 3: 連携の流れ(開始・戻り・保存)と接続テストの API

**Files:**
- Create: `P/link/AmazonLinkCoordinator.kt`
- Modify: `P/api/ApiClient.kt`、`P/AppContainer.kt`
- Test: `T/link/AmazonLinkCoordinatorTest.kt`、`T/api/ApiClientTest.kt`

**Interfaces:**
- Consumes: Task 1 の `SettingsStore.saveSpapiLink`、Task 2 の `SpApiAuthCrypto` / `SpApiAuthCallback`、既存の `Analytics`、`AnalyticsEvent.AmazonLinkCompleted`、`isLocalDebugServer`(`P/store/DebugServerGuard.kt`。ローカルの偽サーバーの判定)、`SpApiTestResult` / `KeepaTestResult`(`P/models/SearchModels.kt` に定義済み)
- Produces:

```kotlin
object AmazonLinkMessages {
    const val TITLE = "Amazon連携"
    const val START_FAILED = "Amazon連携を開始できませんでした。もう一度お試しください。"
    const val RESULT_INVALID = "Amazonからの認可結果を確認できませんでした。もう一度お試しください。"
    const val SAVE_FAILED = "連携の情報をこの端末に保存できませんでした。もう一度お試しください。"
    const val COMPLETED = "SP-API連携が完了しました。"
}
class AmazonLinkCoordinator(
    private val settings: SettingsStore,
    private val analytics: Analytics,
    private val serverUrl: () -> String,
    private val isDebug: Boolean,
    private val elapsedMs: () -> Long,
    private val newKeyPair: () -> SpApiAuthCrypto.AppKeyPair = SpApiAuthCrypto::generateKeyPair,
) {
    val message: StateFlow<String?>          // 結果ダイアログに出す1件
    fun consumeMessage()
    /** 開く URL を返す。始められなければ null を返し、message に START_FAILED を入れる。前の流れの鍵は捨てる。 */
    fun begin(): String?
    /** 自分宛ての URL なら true。進行中の鍵は、成否にかかわらずここで捨てる。 */
    suspend fun handleCallback(url: String): Boolean
    fun cancel()                              // 進行中の鍵を捨てる
    fun failStart()                           // ブラウザを開けなかったとき: 鍵を捨て、message に START_FAILED を入れる
    companion object { const val FLOW_TTL_MS = 600_000L }
}
// ApiClient
suspend fun spapiTest(): SpApiTestResult      // GET /api/spapi/test
suspend fun keepaTest(): KeepaTestResult      // GET /api/keepa-test
// AppContainer
val amazonLink: AmazonLinkCoordinator
```

- [ ] **Step 1: `AmazonLinkCoordinatorTest` を書く**(`newKeyPair` は固定の鍵ペアを返す。戻り URL はテスト側でサーバー役の暗号化をして作る)

| テスト名 | 操作 | 確認 |
|---|---|---|
| `beginBuildsLoginUrlWithPublicKey` | サーバー URL `https://api.example.test`、`begin()` | `https://api.example.test/oauth/login?platform=android&pk=<publicKeyRaw の base64url>` |
| `beginRejectsNonHttps` | `http://api.example.test`(`isDebug = true` でも) | null、`message == START_FAILED` |
| `beginAllowsLocalDebugServerOnlyInDebug` | `http://10.0.2.2:8787`、`isDebug = true` → URL が返る。`isDebug = false` → null | |
| `completesAndSaves` | `begin()` → 正しい戻り | `handleCallback` が true。`spApiLinkUsable.value`、値が保存されている。`message == COMPLETED`。計測に `AmazonLinkCompleted` が1件 |
| `rejectsCallbackWithoutFlow` | `begin()` せずに正しい形の戻り | true。保存されない。`message == RESULT_INVALID`。計測 0 件 |
| `rejectsSecondUseOfSameCallback` | 完了後、`clearSpapiLink()` して同じ URL をもう一度 | 保存されない。`RESULT_INVALID` |
| `rejectsCallbackForOlderFlow` | `begin()`(鍵 A)→ `begin()`(鍵 B)→ 鍵 A 向けの戻り | 保存されない。`RESULT_INVALID` |
| `rejectsExpiredFlow` | `begin()` → 時計を `FLOW_TTL_MS + 1` 進める → 正しい戻り | 保存されない。`RESULT_INVALID` |
| `rejectsPlaintextCallback` | `begin()` → `barcodesedori://spapi-auth?refresh_token=tok&selling_partner_id=S` | true。保存されない。`RESULT_INVALID` |
| `rejectsEmptySellerId` | 本文の `selling_partner_id` が `""` | 保存されない。`RESULT_INVALID` |
| `reportsStorageFailure` | `secure.failWrites = true` で正しい戻り | `message == SAVE_FAILED`。`!spApiLinkUsable.value`。計測 0 件 |
| `ignoresForeignUrl` | `https://example.com/`、`barcodesedori://other` | false。`message` は null のまま。進行中の鍵は残る(続けて正しい戻りを渡すと完了する) |
| `cancelDropsPendingKey` | `begin()` → `cancel()` → 正しい戻り | 保存されない。`RESULT_INVALID` |
| `failStartDropsKeyAndReports` | `begin()` → `failStart()` | `message == START_FAILED`。続けて正しい戻りを渡しても保存されない |
| `messageNeverContainsSecrets` | 上の各ケースの `message` | トークン・出品者 ID の文字列を含まない |

- [ ] **Step 2: `ApiClientTest` に追記**: `spapiTest()` が `GET /api/spapi/test` を呼び `{"ok":false,"message":"x"}` を読める。`keepaTest()` が `GET /api/keepa-test` を呼び `{"ok":true,"tokensLeft":300}` を読める。400 は `ApiError.Http`。

- [ ] **Step 3: 失敗を確認 → 実装 → 成功を確認**

`handleCallback` の順: 解析 → `NotOurs` なら false → 進行中の鍵を取り出して捨てる → 鍵が無い・期限切れ・`Rejected`・復号失敗・本文が不正なら `RESULT_INVALID` → `saveSpapiLink` → `SAVED` なら計測と `COMPLETED`、それ以外は `SAVE_FAILED`。`AppContainer` に `amazonLink = AmazonLinkCoordinator(settings, analytics, serverUrl = { settings.serverURLString.value }, isDebug = BuildConfig.DEBUG, elapsedMs = SystemClock::elapsedRealtime)` を足す。

- [ ] **Step 4: コミット**

```bash
git add android/app/src && git commit -m "Android: Amazon 連携の流れ(開始・戻りの検証・保存)と接続テストの API" && git push origin main
```

---

### Task 4: Amazon 連携の画面と、戻りの受け口

**Files:**
- Create: `P/link/LinkCallbackActivity.kt`、`P/ui/link/AmazonLinkScreen.kt`、`P/ui/link/AmazonLinkViewModel.kt`、`RES/drawable-nodpi/login_with_amazon.png`、`android/scripts/fake_oauth_encrypt.js`
- Modify: `android/app/src/main/AndroidManifest.xml`、`P/ui/RootScreen.kt`、`P/ui/search/SearchTab.kt`(連携画面が開いている間はカメラを止める)、`P/ui/settings/SettingsTab.kt`、`P/ui/common/Browser.kt`、`RES/values/strings.xml`、`FS`、`README.md`
- Test: `T/ui/link/AmazonLinkViewModelTest.kt`

**Interfaces:**
- Consumes: Task 3 の `AmazonLinkCoordinator`・`ApiClient.spapiTest()`、Task 1 の `spApiLinkUsable`・`needsSpApiRelink`・`clearSpapiLink()`、既存の `AppNavigation.opensAmazonLink` / `setOpensAmazonLink`、`SearchErrorText.message`
- Produces:

```kotlin
enum class AmazonLinkStatus { RELINK_NEEDED, LINKED, UNLINKED; companion object { fun of(needsRelink: Boolean, usable: Boolean): AmazonLinkStatus } }
data class ConnectionTestResult(val title: String, val message: String)
class AmazonLinkViewModel(settings: SettingsStore, api: ApiClient, link: AmazonLinkCoordinator) : ViewModel() {
    val status: StateFlow<AmazonLinkStatus>
    val isTesting: StateFlow<Boolean>
    val testResult: StateFlow<ConnectionTestResult?>
    fun loginUrl(): String?          // link.begin()
    fun onBrowserFailed()            // 開けなかったとき: link.failStart()
    fun unlink()
    fun testConnection()
    fun dismissTestResult()
}
@Composable fun AmazonLinkScreen(container: AppContainer, onClose: () -> Unit)
// Browser.kt: 開けたら true を返すように変える
fun openInBrowser(context: Context, url: String): Boolean
```

- [ ] **Step 1: `AmazonLinkViewModelTest` を書く**

- `AmazonLinkStatus.of(true, true) == RELINK_NEEDED`、`of(true, false) == RELINK_NEEDED`、`of(false, true) == LINKED`、`of(false, false) == UNLINKED`。
- 接続テスト: `{"ok":true}` → タイトル「接続成功」・本文「SP-APIに接続できました。」。`{"ok":false,"message":"m"}` → 「接続失敗」・`m`。`{"ok":false}` → 「接続失敗」・「SP-APIへの接続に失敗しました。」。通信の例外 → 「接続失敗」・`SearchErrorText.message(e)`。テスト中は `isTesting` が true で、2回目の呼び出しは無視。
- `unlink()` の後 `status == UNLINKED`。

- [ ] **Step 2: 失敗を確認 → `AmazonLinkViewModel` を実装 → 成功を確認**

- [ ] **Step 3: 戻りの受け口を作る**

`AndroidManifest.xml` に、戻り専用の Activity を足す。`MainActivity` の宣言(`launchMode` を含む)は変えない。

```xml
<activity
    android:name=".link.LinkCallbackActivity"
    android:exported="true"
    android:theme="@android:style/Theme.NoDisplay">
    <intent-filter>
        <action android:name="android.intent.action.VIEW" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="barcodesedori" android:host="spapi-auth" />
    </intent-filter>
</activity>
```

`LinkCallbackActivity.onCreate` は、画面を作らずに次の3つだけを行う: (1) `intent.dataString` があれば `container.appScope.launch { container.amazonLink.handleCallback(url) }`、(2) `MainActivity` を `FLAG_ACTIVITY_CLEAR_TOP or FLAG_ACTIVITY_SINGLE_TOP` で起動する(同じタスクにある `MainActivity` が前へ出て、その上の Custom Tabs が閉じる)、(3) `finish()`。URL をログに出さない。`MainActivity` は変更しない(戻りの URL を `MainActivity` へ渡さない)。

- [ ] **Step 4: 画面を作る**

`RootScreen`: `navigation.opensAmazonLink` が true の間、`AmazonLinkScreen` を出す(`PaywallScreen` と同じ `Dialog` の設定で画面全体を覆う。`onClose` で `amazonLink.cancel()` と `setOpensAmazonLink(false)`。システムの戻るでも閉じる)。`amazonLink.message` が非 null の間、`AlertDialog`(タイトル `AmazonLinkMessages.TITLE`、本文は message、ボタン「OK」→ `consumeMessage()`)を出す。連携画面が開いていなくても出す(アプリが終了させられた後の戻りでも結果が見えるように)。

`AmazonLinkScreen` の中身は `IOS/Views/AmazonLinkSettingsView.swift` と同じ順・同じ文言(調査メモ `stage4-digest-linking.md` 2.2):

1. 上端: タイトル「Amazon連携」と「閉じる」。
2. 注記「Amazon大口契約のセラーアカウントでログインしてアクセス許可をすると、連携完了になります。」
3. ログインボタン(`login_with_amazon.png`、高さ 44dp、`contentDescription`「Amazonでログイン」)と状態(`RELINK_NEEDED`「再連携が必要です」橙、`LINKED`「連携済み」青(`colorScheme.primary`)、`UNLINKED`「未連携」`onSurfaceVariant`)。押すと `loginUrl()` を `openInBrowser` で開き、false なら `onBrowserFailed()`。
4. `RELINK_NEEDED` のときだけ、橙の注記(上の「iOS と変える点」の文言)。
5. `settings.spApiLinkUsable` が true のときだけ「連携を解除」(`colorScheme.error`。確認なしで `unlink()`。iOS と同じ)。
6. 「接続テスト」(テスト中は進行表示・無効)。結果は `AlertDialog`(ボタン「OK」)。
7. 説明の2ブロック(見出し・説明・チェック付きの3行)。iOS の文言のまま。「特典」という語を使わない。

`login_with_amazon.png` は `ios/BarcodeSedori/Assets.xcassets/LoginWithAmazon.imageset/login-with-amazon.png` を写す(`ios/` は変更しない。Amazon の公式素材なので、色・形を加工しない、似せたボタンを自作しない)。

設定タブ: 「プラン」と「検索」の間にセクション「連携」を足し、行「Amazon連携」(誰でも押せる)→ `navigation.setOpensAmazonLink(true)`。検索タブ: 連携画面が開いている間はカメラを止める(ペイウォールと同じ条件に足す)。

- [ ] **Step 5: 偽サーバーに連携の経路を足す**

- `GET /oauth/login?platform=android&pk=…`: `pk` が base64url の 65 バイト(先頭 `0x04`)でなければ 400 の HTML。正しければ `node android/scripts/fake_oauth_encrypt.js <pk>` を呼んで戻りの URL を作り、本物と同じ形の HTML(`<meta http-equiv="refresh">`、`location.href`、リンク「アプリに戻る」)を返す。
- `fake_oauth_encrypt.js`: `server/src/oauth.js` が公開している `_encryptForApp` を `require` して使う(本物と同じ暗号化で確かめるため。`server/` は変更しない)。読み込めない場合だけ、同じ手順を Node の `crypto.webcrypto` で書く。どちらにしたかを報告に書く。平文は `{"refresh_token":"fake-refresh-token","selling_partner_id":"FAKESELLER"}`。
- `GET /debug/oauth?mode=ok|tamper|plain|empty_seller`: `tamper` は `ct` の1文字を変える、`plain` は `barcodesedori://spapi-auth?refresh_token=…&selling_partner_id=…` を返す、`empty_seller` は出品者 ID を空にする。
- `GET /api/spapi/test`: `X-Spapi-Refresh-Token: fake-refresh-token` なら `{"ok":true}`、ヘッダーが無ければ `{"ok":false,"message":"SP-API連携またはサーバーのKeepa設定が必要です"}`、他の値は `{"ok":false,"message":"LWA token request failed: 400"}`。
- `GET /api/search`: `X-Spapi-Refresh-Token` が `fake-refresh-token` なら `search-spapi.json` を返し、`quota` を付けず、残量も減らさない。他の値なら 502 `{"error":"search_failed","message":"LWA token request failed: 400"}`。ヘッダーが無ければ今までどおり。
- 受信記録にヘッダーの値・`pk`・戻りの URL を出さない(有無だけ出す)。

- [ ] **Step 6: エミュレータで確認する**(偽サーバー。スクリーンショットは SDD の作業フォルダの `screens/task4-*.png`)

1. 設定 →「連携」→「Amazon連携」で画面が開き、「未連携」。戻るで閉じる。
2. ログインボタン → Custom Tabs が偽サーバーのページを開く → 「アプリに戻る」(自動で戻ればそのまま)→ アプリへ戻り、Custom Tabs が閉じ、「SP-API連携が完了しました。」→ OK →「連携済み」。**ページから自動で戻ったか、リンクを押す必要があったかを報告に書く。**
   - Chrome が初回画面を出して進めないときは同意せず、次の手順で代える: `adb shell dumpsys activity activities` から Custom Tabs に渡った URL(`/oauth/login?…pk=…`)を読む → 手元で `curl` して戻りの URL を取り出す → `adb shell am start -a android.intent.action.VIEW -d '<戻りの URL>'`。報告にこの手順を使ったと書く。
3. 「接続テスト」→「接続成功」。
4. アプリを終了して起動し直しても「連携済み」。
5. 「連携を解除」→「未連携」。
6. `/debug/oauth?mode=plain`、`tamper`、`empty_seller` のそれぞれで「Amazonからの認可結果を確認できませんでした。…」が出て「未連携」のまま。
7. 連携を始めていない状態で、手順2で使った戻りの URL を `adb shell am start …` で送る → 同じ案内が出て、連携されない。
8. ログインボタンで Custom Tabs を開いたままホームへ出て、アプリのアイコンから戻る → Custom Tabs のページが残っている(閉じていない)。戻るボタンでアプリの連携画面へ戻れ、もう一度ログインボタンを押せる。
9. `adb logcat` に、トークン・出品者 ID・戻りの URL が出ていない(`grep -c "fake-refresh-token\|FAKESELLER\|epk="` が 0)。

- [ ] **Step 7: README とコミット**

`README.md` の「## 実装履歴」の先頭に1行(例: `- 2026-12-10: Android 版に Amazon 連携(暗号化した戻りだけを受け付ける)と連携画面を追加`)。

```bash
git add android README.md && git commit -m "Android: Amazon 連携の画面と戻りの受け口を追加" && git push origin main
```

---

### Task 5: Keepa 連携の画面

**Files:**
- Create: `P/ui/settings/KeepaLinkScreen.kt`、`P/ui/settings/KeepaLinkViewModel.kt`
- Modify: `P/ui/settings/SettingsTab.kt`、`RES/values/strings.xml`、`FS`、`README.md`
- Test: `T/ui/settings/KeepaLinkViewModelTest.kt`

**Interfaces:**
- Consumes: Task 1 の `saveKeepaApiKey` / `clearKeepaApiKey` / `keepaApiKey`、Task 3 の `ApiClient.keepaTest()`、Task 4 の `ConnectionTestResult`、既存の `PaywallController.show(PaywallTrigger.KEEPA_LINK_LOCK)`、`EntitlementStore.isPro`
- Produces:

```kotlin
enum class SettingsRoute { LINK_BUTTONS, KEEPA_LINK }      // 設定タブの下位の画面。Task 9 が PROFIT_ALERT を足す
@Composable internal fun LockedSettingsRow(title: String, onClick: () -> Unit)   // 鍵のアイコン + 文言 + 右向きの矢印
class KeepaLinkViewModel(settings: SettingsStore, api: ApiClient) : ViewModel() {
    data class UiState(
        val input: String, val hasSavedKey: Boolean, val isDirty: Boolean,
        val errorText: String? = null, val savedNotice: Boolean = false,
        val isTesting: Boolean = false, val testResult: ConnectionTestResult? = null,
    )
    val uiState: StateFlow<UiState>
    fun onInputChange(text: String)
    fun save()
    fun delete()
    fun testConnection()
    fun dismissTestResult()
}
```

- [ ] **Step 1: `KeepaLinkViewModelTest` を書く**

| テスト名 | 確認 |
|---|---|
| `startsWithSavedKey` | 保存済みなら `input` が保存値、`hasSavedKey`、`!isDirty` |
| `saveStoresTrimmedKey` | `onInputChange(" k1 ")` → `save()` → `settings.keepaApiKey.value == "k1"`、`input == "k1"`、`savedNotice`、`errorText == null` |
| `saveRejectsIllegalCharacters` | `"キー"` → `errorText == "APIキーに使えない文字が含まれています。"`。保存されない |
| `saveReportsStorageFailure` | `failWrites = true` → `errorText == "APIキーをこの端末に保存できませんでした。もう一度お試しください。"` |
| `saveWithEmptyInputDeletes` | 保存済みで入力を空にして `save()` → キーが消える |
| `deleteClearsKeyAndInput` | `delete()` → `keepaApiKey.value == ""`、`input == ""`、`!hasSavedKey` |
| `editingClearsErrorAndNotice` | エラー表示中に `onInputChange` → `errorText == null`、`!savedNotice` |
| `testConnectionMessages` | `{"ok":true,"tokensLeft":300}` →「接続成功」「残トークン数: 300」。`{"ok":true}` →「接続成功」「Keepaに接続できました。」。`{"ok":false,"message":"m"}` →「接続失敗」`m`。`{"ok":false}` →「接続失敗」「Keepaへの接続に失敗しました。」。例外 →「接続失敗」`SearchErrorText.message(e)` |

- [ ] **Step 2: 失敗を確認 → 実装 → 成功を確認**

- [ ] **Step 3: 画面と設定タブをつなぐ**

設定タブの下位画面の切り替えを、Boolean 1つから `rememberSaveable` の `SettingsRoute?` に替える(null が設定の一覧。`BackHandler(enabled = route != null)` で一覧へ戻る)。「連携」セクションの2行目: Pro なら行「Keepa連携」→ `KEEPA_LINK`、Pro でなければ `LockedSettingsRow("Keepa連携はProで")` → `paywall.show(KEEPA_LINK_LOCK)`。

`KeepaLinkScreen`(タイトル「Keepa連携」、戻る): 入力欄(ラベル「Keepa APIキー」、常に伏せ字、1行、自動修正なし、自動大文字なし)、エラー文(赤)または「保存しました」、注記「自分のKeepaApiキーを設定するとグラフの取得が自分の枠で行われます。グラフの表示待ち時間がなく表示が早くなります。」(iOS の表記のまま)、ボタン「保存」(`isDirty` のときだけ有効)、「キーを削除」(`hasSavedKey` のときだけ表示。`colorScheme.error`)、「接続テスト」(`hasSavedKey && !isDirty && !isTesting` のときだけ有効)。結果は `AlertDialog`(「OK」)。

- [ ] **Step 4: 偽サーバーと確認**

`FS` に `GET /api/keepa-test` を足す: `X-Keepa-Key: fake-keepa-key` → `{"ok":true,"tokensLeft":300}`、他の値 → `{"ok":false,"message":"invalid key"}`、ヘッダー無し → 400 `{"error":"keepa_api_key_missing","message":"Keepa APIキーが未設定です"}`。受信記録にキーの値を出さない。

エミュレータ(`screens/task5-*.png`): 無料の状態で鍵の行 → ペイウォールが開く。Pro(偽の課金で購入)で「Keepa連携」→ `fake-keepa-key` を保存 → 接続テスト「残トークン数: 300」→ 再起動後も保存されている → 別の値を保存して接続テスト「接続失敗」→「キーを削除」。戻るで設定の一覧へ戻る。

- [ ] **Step 5: README とコミット**

```bash
git add android README.md && git commit -m "Android: Keepa 連携の画面を追加" && git push origin main
```

---

### Task 6: 連携・Keepa キーの有無を検索に反映する

設計書 8.2「利用者を Amazon 未連携として扱っている継ぎ目に中身を入れる」「無料枠切れ表示の3つ目のボタン」と、8.3 の「Pro + 自前の Keepa キーのときの待ち時間 1 秒」。

**Files:**
- Modify: `P/store/SearchPolicy.kt`、`P/ui/search/SearchViewModel.kt`、`P/ui/search/SearchTab.kt`、`P/ui/search/KeepaBusyCard.kt`、`RES/values/strings.xml`、`README.md`
- Test: `T/store/SearchPolicyTest.kt`、`T/ui/search/SearchViewModelTest.kt`

**Interfaces:**
- Consumes: Task 1 の `settings.spApiLinkUsable` / `keepaKeyUsable`、既存の `SearchPolicy`、`AppNavigation.setOpensAmazonLink` / `selectTab`
- Produces:

```kotlin
// SearchPolicy
enum class BusyGuidance { AMAZON_LINK, KEEPA_KEY, NONE }
fun busyGuidance(isPro: Boolean, spApiLinkUsable: Boolean, keepaKeyUsable: Boolean): BusyGuidance
// SearchViewModel
val showsAmazonLinkOption: StateFlow<Boolean>   // 無料枠切れ表示の3つ目のボタンを出すか(= 連携していない)
val showsCooldownHint: StateFlow<Boolean>       // 待ち時間の注記を出すか(= 共有の Keepa の枠を使う検索)
val busyGuidance: StateFlow<BusyGuidance>
```

- [ ] **Step 1: テストを書く**

`SearchPolicyTest`: `busyGuidance(isPro, linked, key)` — 連携なしなら Pro・キーに関係なく `AMAZON_LINK`。連携あり・Pro・キーなし → `KEEPA_KEY`。連携あり・Pro・キーあり → `NONE`。連携あり・無料 → `NONE`。

`SearchViewModelTest`(`SettingsStore` は本物を `InMemory…` で作り、`saveSpapiLink` / `saveKeepaApiKey` で状態を作る):

| テスト名 | 確認 |
|---|---|
| `linkedFreeUserIsNeverQuotaExhausted` | 残量 0・無料・連携済み → `isQuotaExhausted.value == false`。検索が通る |
| `linkedSearchDoesNotSpendLocalQuota` | 連携済みで検索成功(応答に `quota` 無し)→ 端末の残量が変わらない |
| `unlinkingBringsQuotaGateBack` | 残量 0・連携済みで `clearSpapiLink()` → `isQuotaExhausted.value == true` |
| `cooldownIsOneSecondWhenLinked` | 連携済み(無料)で検索直後の残り時間が 1 秒 |
| `cooldownIsOneSecondForProWithKeepaKey` | Pro・キーあり・未連携 → 1 秒 |
| `cooldownStaysSevenForFreeWithKeepaKey` | 無料・キーあり・未連携 → 7 秒 |
| `cooldownHintOnlyWhenSharedTokenIsUsed` | 上の3つで `showsCooldownHint` が false / false / true |
| `amazonLinkOptionHiddenWhenLinked` | `showsAmazonLinkOption` が 未連携 true → 連携後 false |
| `linkedSearchRateLimitedShowsServerMessage` | 連携済みで検索が 429 `{"error":"rate_limited","message":"m"}`(サーバーは連携済みの検索を IP ごとに1分60回までに制限する)→ `searchErrorMessage == "m"`。`keepaBusyMessage == null`、`lastSearchQuotaExceeded == false`、端末の残量は変わらない、`isQuotaExhausted.value == false` |

既存のテストで期待が変わるものは無いはず(今までは常に未連携の扱い)。変わるものが出たら、理由を報告に書く。

- [ ] **Step 2: 失敗を確認 → 実装 → 成功を確認**

`SearchViewModel` で `false` を固定で渡している4か所を実際の値に替える(`combine` には `settings.spApiLinkUsable` と `settings.keepaKeyUsable` を足し、その場の判定には `settings.isSpApiLinkUsable` / `isKeepaKeyUsable` を使う)。古い KDoc(「常に false として扱う」)を直す。OCR の回数制限など、ここに書いていない判定は iOS(`IOS/Views/SearchTabView.swift`)と同じにする。

- [ ] **Step 3: 画面に出す**

- 無料枠切れの表示: `showsAmazonLinkOption` のとき3つ目の `QuotaAction`(タイトル「Amazon連携でスキャン無制限」、副題「検索がご自身のAmazon枠になり、待ち時間も1秒になります。」、アイコン `Icons.Filled.Link`、強調なし)→ `navigation.setOpensAmazonLink(true)`。ボタンが3つになっても、幅 320dp・文字 1.3 倍で全部見えること(段階3で入れた「必要な高さまでカメラ領域を伸ばす」処理が効くこと)を確かめる。
- 待ち時間の表示: `showsCooldownHint` のとき `CooldownPill` の `hint` に「Amazon連携で待ち時間が1秒になります」。
- 混雑カード: `KeepaBusyCard(message, onRetry, guidance: String? = null, onGuidance: () -> Unit = {})`。`AMAZON_LINK` →「Amazon連携なら自分の枠で待たずに検索できます →」(連携画面を開く)、`KEEPA_KEY` →「Keepa APIキーを設定するとグラフも自分の枠で取得できます →」(`navigation.selectTab(3)`。iOS と同じく設定タブへ移るだけ)。

- [ ] **Step 4: エミュレータで確認**(`screens/task6-*.png`)

無料・残量 0(`/debug/quota?units=0`)で3つのボタンが見える(通常の幅と、幅 320dp・文字 1.3 倍)→ 3つ目から連携 → 表示が消え、検索できる(偽サーバーの受信記録で、検索に `X-Spapi-Refresh-Token` が付いている)→ 続けて検索すると待ち時間が 1 秒 → 連携を解除すると、残量 0 の表示に戻る。未連携で続けて検索すると注記が出る。

- [ ] **Step 5: README とコミット**

```bash
git add android README.md && git commit -m "Android: Amazon 連携と Keepa キーの有無を、検索の無料枠・待ち時間・案内に反映" && git push origin main
```

---

### Task 7: 連携済みのときのグラフ(取得前の5秒待ち、枠切れの案内)

**Files:**
- Modify: `P/store/SearchPolicy.kt`、`P/store/GraphRepository.kt`、`P/AppContainer.kt`、`P/ui/search/SearchViewModel.kt`、`P/ui/search/SearchTab.kt`、`RES/values/strings.xml`、`README.md`
- Test: `T/store/SearchPolicyTest.kt`、`T/store/GraphRepositoryTest.kt`、`T/ui/search/SearchViewModelTest.kt`

**Interfaces:**
- Consumes: Task 1・6 の連携状態、既存の `GraphRepository.hasLocal`、`ScanQuotaStore`(`canScanToday`、1日の基本回数)、`PaywallTrigger.GRAPH_QUOTA_EXHAUSTED`
- Produces:

```kotlin
// SearchPolicy
const val LINKED_GRAPH_FETCH_DELAY_MS = 5_000L
fun graphFetchDelayMs(isPro: Boolean, spApiLinkUsable: Boolean, keepaKeyUsable: Boolean): Long
fun showsGraph(isPro: Boolean, quotaExceeded: Boolean, hasLocalGraph: Boolean, spApiLinkUsable: Boolean, canScanToday: Boolean): Boolean
fun showsGraphQuotaGuidance(showsGraph: Boolean, isPro: Boolean, spApiLinkUsable: Boolean): Boolean
// GraphRepository のコンストラクタに足す(既定値つき)
fetchDelayMs: () -> Long = { 0L },
pause: suspend (Long) -> Unit = { delay(it) },
// SearchUiState に足す
val hasLocalGraph: Boolean = false   // 検索結果の商品のグラフが端末にあるか(検索成功の直後に調べる)
// SearchViewModel
val showsGraphQuotaGuidance: StateFlow<Boolean>
fun onGraphQuotaGuidanceTap()      // paywall.show(GRAPH_QUOTA_EXHAUSTED)
```

`SearchViewModel` には、検索結果の ASIN のグラフが端末にあるかを調べる引数 `hasLocalGraph: suspend (String) -> Boolean = { false }` を足し、`SearchTab` で `container.graphs::hasLocal` を渡す。

- [ ] **Step 1: テストを書く**

`SearchPolicyTest`:

| 関数 | 入力 | 期待 |
|---|---|---|
| `graphFetchDelayMs` | 連携済み・無料・キーなし / 連携済み・無料・キーあり / 連携済み・Pro・キーなし | 5000 |
| | 連携済み・Pro・キーあり / 未連携(どの組み合わせでも) | 0 |
| `showsGraph` | Pro(他は何でも) | true |
| | 無料・`quotaExceeded = true`(端末にあっても) | false |
| | 無料・端末にグラフあり | true |
| | 無料・連携済み・端末になし・`canScanToday = false` | false |
| | 無料・連携済み・端末になし・`canScanToday = true` | true |
| | 無料・未連携・端末になし(残量 0 でも) | true |
| `showsGraphQuotaGuidance` | `showsGraph = false` で 連携済み → true、未連携の無料 → false。`showsGraph = true` → false | |

`GraphRepositoryTest`: `fetchDelayMs = { 5000 }` のとき、通信の前に `pause(5000)` が1回呼ばれる。メモリか保存ファイルにあるときは呼ばれない。`fetchDelayMs = { 0 }` では呼ばれない。待っている間に取り消すと通信しない(`api.graphData` が呼ばれない)。

`SearchViewModelTest`: 連携済み・無料・残量 0 で検索成功 → `showsGraph.value == false`、`showsGraphQuotaGuidance.value == true`。`onGraphQuotaGuidanceTap()` で `paywall.trigger.value == GRAPH_QUOTA_EXHAUSTED`。同じ条件で `hasLocalGraph` が true を返すなら `showsGraph.value == true`。

- [ ] **Step 2: 失敗を確認 → 実装 → 成功を確認**

`AppContainer` は `GraphRepository` に `fetchDelayMs = { SearchPolicy.graphFetchDelayMs(entitlements.isPro.value, settings.isSpApiLinkUsable, settings.isKeepaKeyUsable) }` を渡す。待つのは通信の直前だけ。`GraphRepository` の KDoc の「段階で足す」の記述を直す。

- [ ] **Step 3: 案内を出す**

`showsGraphQuotaGuidance` のとき、グラフの場所に全幅のボタン: 鍵のアイコン + 「グラフの表示は1日%1$d回まで。Proなら無制限」(回数は `ScanQuotaStore` の状態の `baseDailyUnitsToday`)+ 右向きの矢印 → `onGraphQuotaGuidanceTap()`。

- [ ] **Step 4: エミュレータで確認**(`screens/task7-*.png`)

連携済み・無料で検索 → グラフが約5秒後に出る(5秒の間に別のコードを検索すると、前の商品の `/api/graph-data` が偽サーバーの受信記録に出ない)。`/debug/quota?units=0` で新しい商品を検索 → 案内のボタン → 押すとペイウォール。未連携ではグラフがすぐ出る(今までどおり)。

- [ ] **Step 5: README とコミット**

```bash
git add android README.md && git commit -m "Android: 連携済みのときのグラフ取得(5秒待ち)と、グラフ枠切れの Pro 案内" && git push origin main
```

---

### Task 8: オファー一覧(検索結果と商品詳細)

**Files:**
- Create: `P/ui/offers/OffersPanels.kt`
- Modify: `P/models/OffersModels.kt`、`P/models/ScanHistoryItem.kt`、`P/ui/search/SearchViewModel.kt`、`P/ui/search/SearchTab.kt`、`P/ui/products/ProductDetailScreen.kt`、`RES/values/strings.xml`、`README.md`
- Test: `T/models/OfferDisplayTest.kt`、`T/models/ScanHistoryItemTest.kt`(無ければ作る)、`T/ui/search/SearchViewModelTest.kt`

**Interfaces:**
- Consumes: 既存の `Offer` / `OffersResult` / `SearchResult` / `ConditionCounts`、`ProductDetailScreen(item, container, onBack)`、`AppNavigation.setOpensAmazonLink`
- Produces:

```kotlin
// P/models/OffersModels.kt
object OfferDisplay {
    fun conditionLabel(condition: String?): String
    fun panelConditionLabel(offer: Offer): String
    fun panelPriceLabel(offer: Offer, shippingKnown: Boolean): String
    fun sorted(offers: List<Offer>): List<Offer>
    fun sellerCount(reported: Int?, offers: List<Offer>?, fallback: Int?): Int?
    fun panelTitle(base: String, count: Int?): String
    fun isLocked(offers: OffersResult?, asin: String?): Boolean
}
// ScanHistoryItem.from: offersResult に result.offers を入れる(引数は変えない)
// SearchUiState に足す
val detailItem: ScanHistoryItem? = null
// SearchViewModel
fun onOffersTap()        // ロック中は連携画面を開く。SP-API の結果なら商品詳細を開く
fun closeDetail()
// P/ui/offers/OffersPanels.kt
@Composable fun OffersPanels(
    offers: OffersResult?, locked: Boolean, simpleNew: Int?, simpleUsed: Int?,
    fallbackCounts: ConditionCounts?, onTap: () -> Unit, modifier: Modifier = Modifier,
)
```

- [ ] **Step 1: `OfferDisplayTest` を書く**(仕様は `IOS/Models/OffersModels.swift` と調査メモ `stage4-digest-alert-offers.md` の 6章)

| 関数 | 入力 → 期待 |
|---|---|
| `conditionLabel` | `"new"`→「新品」、`"like_new"`→「ほぼ新」、`"very_good"`→「非良い」、`"good"`→「良い」、`"acceptable"`→「可」、`"used"`→「中古」、null→`""`、`"x"`→`"x"`(狭いパネル用の略称。iOS と同じ) |
| `panelConditionLabel` | `isAmazon = true` の新品 →「新品(Ama)」。それ以外はコンディション名だけ |
| `panelPriceLabel` | `landed = null` →「-」。`landed = 1200, shipping = null` →「¥1200」。`shipping = 257` →「¥1200(送257)」。`shipping = 0`・`shippingKnown = true` →「¥1200(送無料)」。`shipping = 0`・`shippingKnown = false` →「¥1200」(桁区切りなし) |
| `sorted` | `landed` の昇順。`landed` が null なら `price` で比べる。どちらも null は末尾。同じ値は元の順を保つ(`landed` 500 が2件あるとき入力順のまま) |
| `sellerCount` | `(3, [a,b], 9)` → 3。`(null, [a,b], 9)` → 2。`(null, null, 9)` → 9。全部 null → null |
| `panelTitle` | `("新品", 3)` →「新品(出品者数3人)」。`("中古", null)` →「中古」 |
| `isLocked` | `(null, "B0…")` → true。`(null, null)` → false。`(OffersResult(), "B0…")` → false |

`ScanHistoryItemTest`: `search-spapi.json` から `from` で作ると `offersResult` が入る。`search-keepa.json` では null。オファーを含む項目を保存用の JSON にして読み戻すと一致する。`offersResult` の無い古い JSON も読める。

`SearchViewModelTest`: SP-API の結果で `onOffersTap()` → `uiState.detailItem` が、その検索で履歴に入れた項目(同じ `id`)。`closeDetail()` で null。Keepa 経路の結果(ロック)で `onOffersTap()` → `navigation.opensAmazonLink.value == true`、`detailItem` は null。未解決の結果では何も起きない。

- [ ] **Step 2: 失敗を確認 → 実装 → 成功を確認**

- [ ] **Step 3: パネルを作る**(見た目は `IOS/Views/OffersPanelView.swift`。調査メモ 6.2・6.3)

2枚を横に並べる(左が新品 `#3B82F6`、右が中古 `#F97316`。同じ色から少し暗い色への斜めのグラデーション、角丸 14dp、文字は白)。状態の優先順:

1. `locked`: 簡易価格の行(あれば「新品 ¥1500」の形。桁区切りなし)+ 見本の3行(「新品 ¥1,480」「非常に良い ¥1,280」「良い ¥980」。実データではない。Android 12 以上は `Modifier.blur(4.dp)`、それ未満は不透明度 0.25。読み上げの対象から外す)+ 案内文「価格一覧はAmazon連携で表示」。**鍵のアイコンは置かない**(iOS が 2026-12-10 のコミット 4294c50 で外した。鍵は有料機能と誤解されやすいため。調査メモの記述より iOS の今のソースを優先する)。
2. オファーがある: `sorted` の順に全件。高さは最大5行分で、6件以上はパネルの中でスクロールし、下端の中央に小さな「▼」。行のキーは位置を含める(同じ内容のオファーが2件あっても落ちない)。
3. 0 件: 簡易価格があればその行だけ、無ければ「オファーがありません」。

`shippingKnown` は `offers?.source == "spapi"`。

- [ ] **Step 4: 画面に置く**

- 検索タブ: 結果があるとき、結果カードの下・グラフの上に `OffersPanels`(`locked = OfferDisplay.isLocked(result.offers, result.asin)`、簡易価格は `result.prices`、`fallbackCounts` は `result.profitInputs?.sellerCounts`、`onTap = viewModel::onOffersTap`)。`detailItem` が非 null の間は `ProductDetailScreen(detailItem, container, onBack = viewModel::closeDetail)` を検索タブの中身の代わりに出し、`BackHandler` で閉じる。その間カメラは止める。
- 商品詳細: ヘッダーとリンクボタンの間に `OffersPanels`(`locked = item.offersResult == null`、簡易価格は `item.prices`、`fallbackCounts` は `item.sellerCounts`。ロック中に押すと連携画面を開く。ロックでなければ何もしない)。KDoc の「オファーの一覧は段階4」を直す。
- 履歴へ保存するとき `offersResult` が入るようになるので、履歴の読み書きの既存テストが通ることを確かめる。

- [ ] **Step 5: エミュレータで確認**(`screens/task8-*.png`)

未連携で検索 → ロックのパネル(簡易価格つき)→ 押すと連携画面。連携して検索 → オファーが並ぶ(偽サーバーの `search-spapi.json`。6件以上のときの「▼」とスクロールを見るため、fixture のオファーが5件以下なら、`FS` に `/debug/offers?many=1`(新品を8件にする)を足す)→ パネルを押すと商品詳細 → 戻るで検索へ。履歴タブから同じ商品を開くとオファーが出る。連携前に検索した履歴はロックのパネル。幅 320dp・文字 1.3 倍で2枚が重ならない。

- [ ] **Step 6: README とコミット**

```bash
git add android README.md && git commit -m "Android: オファー一覧(検索結果と商品詳細)を追加" && git push origin main
```

---

### Task 9: 利益アラート

**Files:**
- Create: `P/models/ProfitAlert.kt`、`P/ui/settings/ProfitAlertSettingsScreen.kt`、`P/ui/common/AlertVibrator.kt`
- Modify: `P/store/SettingsStore.kt`、`P/models/ScanHistoryItem.kt`、`P/ui/search/SearchViewModel.kt`、`P/ui/search/SearchTab.kt`、`P/ui/search/LatestResultCard.kt`、`P/ui/products/HistoryRow.kt`、`P/ui/settings/SettingsTab.kt`、`P/ui/theme/`(緑の色を1か所に)、`android/app/src/main/AndroidManifest.xml`、`RES/values/strings.xml`、`README.md`
- Test: `T/models/ProfitAlertEvaluatorTest.kt`、`T/store/SettingsStoreTest.kt`、`T/ui/search/SearchViewModelTest.kt`

**Interfaces:**
- Consumes: 既存の `SearchResult.profitInputs` / `salesRank` / `prices`、`EntitlementStore.isPro`、Task 5 の `SettingsRoute` / `LockedSettingsRow`、`PaywallTrigger.PROFIT_ALERT_LOCK`
- Produces:

```kotlin
// P/models/ProfitAlert.kt
enum class ProfitAlertTarget(val wire: String) { NEW("new"), USED("used"), BOTH("both") }
data class ProfitAlertSettings(
    val enabled: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val marginEnabled: Boolean = false,
    val marginThreshold: Int = 300,
    val purchaseCost: Int = 0,
    val targetCondition: ProfitAlertTarget = ProfitAlertTarget.BOTH,
    val rankEnabled: Boolean = false,
    val rankThreshold: Int = 100_000,
    val sellerCountEnabled: Boolean = false,
    val sellerCountNewThreshold: Int = 10,
    val sellerCountUsedThreshold: Int = 10,
    val listPriceEnabled: Boolean = false,
)
data class ProfitAlertVerdict(val isTriggered: Boolean, val grossMargin: Double?)
object ProfitAlertEvaluator { fun evaluate(settings: ProfitAlertSettings, result: SearchResult): ProfitAlertVerdict }
object ProfitAlertInput {
    const val MAX_DIGITS = 9
    fun sanitize(text: String): String              // 数字以外を除き、先頭から 9 桁まで
    fun commit(text: String, previous: Int): Int    // 空なら previous
}
// SettingsStore
val profitAlert: StateFlow<ProfitAlertSettings>
fun updateProfitAlert(transform: (ProfitAlertSettings) -> ProfitAlertSettings)
// ScanHistoryItem.from に足す引数(既定値つき)
profitAlertTriggered: Boolean? = null
// SearchUiState に足す
val profitAlertTriggered: Boolean = false
// SearchViewModel
val alertHapticEvents: SharedFlow<Unit>
// P/ui/common/AlertVibrator.kt
fun vibrateProfitAlert(context: Context)
// SettingsRoute に PROFIT_ALERT を足す
```

保存キー(iOS と同じ名前。`prefs`): `settings.profitAlert.enabled`、`.hapticsEnabled`、`.marginEnabled`、`.marginThreshold`、`.purchaseCost`、`.targetCondition`(`new`/`used`/`both`。読めない値は `both`)、`.rankEnabled`、`.rankThreshold`、`.sellerCountEnabled`、`.sellerCountThreshold`(新品用。iOS がこの名前)、`.sellerCountUsedThreshold`、`.listPriceEnabled`。

- [ ] **Step 1: `ProfitAlertEvaluatorTest` を書く**(判定は `IOS/Models/ProfitAlertEvaluator.swift`。iOS に単体テストが無いので、下の表が期待値)

共通の前提: 仕入れ額 1000、粗利の基準 300、対象 `BOTH`、順位の基準 100000、出品者数の基準 新品 10・中古 10。表の「設定」に書いた条件だけを有効にする。`enabled` は #1 以外 true。

| # | 設定 | 結果の入力 | 期待 |
|---|---|---|---|
| 1 | `enabled = false`(他の条件はすべて有効) | 条件をすべて満たす結果 | 発火しない、`grossMargin == null` |
| 2 | 条件をどれも有効にしない | `breakEven.new = 2000` | 発火しない、`grossMargin == 1000.0` |
| 3 | 粗利 | `breakEven.new = 1300` | 発火(300 以上。境界) |
| 4 | 粗利 | `breakEven.new = 1299.99` | 発火しない |
| 5 | 粗利 | `new = 1100`、`used = 1400` | 発火(大きい方 1400 を使う) |
| 6 | 粗利 | `new = 1400`、`used = null` | 発火 |
| 7 | 粗利、対象 `NEW` | `new = null`、`used = 2000` | 発火しない |
| 8 | 粗利 | `profitInputs = null` | 発火しない、`grossMargin == null` |
| 9 | 順位 | `salesRank = 100000` | 発火(以下。境界) |
| 10 | 順位 | `salesRank = null` | 発火しない |
| 11 | 出品者数、基準 新品 10・中古 0 | 出品者数 新品 10・中古 999 | 発火(0 の側は判定しない) |
| 12 | 出品者数、基準 10・10 | 新品 5・中古 11 | 発火しない(両方を満たす必要) |
| 13 | 出品者数、基準 0・0 | 何でも | 発火しない(判定する条件が 0 件) |
| 14 | 出品者数、基準 10・0 | 新品 null | 発火しない |
| 15 | 定価 | `listPrice = null`、`prices.new = 9999` | 発火しない(判定する条件が 0 件) |
| 16 | 定価 | `listPrice = 1500`、`prices.new = 1500` | 発火(等しくても成立) |
| 17 | 定価 | `listPrice = 1500`、`prices.new = 1400`、`prices.used = 1600` | 発火(大きい方) |
| 18 | 粗利 + 定価 | `listPrice = null`、粗利は成立 | 発火(定価は数えない) |
| 19 | 粗利 + 順位 | 粗利は成立、`salesRank = null` | 発火しない(すべて満たす必要) |
| 20 | 定価 | `listPrice = 1500`、`prices.new = 1000`、`breakEven.new = 5000` | 発火しない(定価の条件は `prices` を使い、`breakEven` を使わない) |
| 21 | 出品者数、基準 -1・10 | 新品 0・中古 5 | 発火(1 未満の基準は判定しない) |

`ProfitAlertInput`: `sanitize("1a2,3")=="123"`、`sanitize("12345678901")=="123456789"`、`sanitize("")==""`。`commit("", 300)==300`、`commit("0", 300)==0`、`commit("050", 1)==50`。

`SettingsStoreTest`: 何も保存していなければ既定値。`updateProfitAlert { it.copy(enabled = true, rankThreshold = 5000, targetCondition = USED) }` の後、同じ `prefs` で作り直した `SettingsStore` が同じ値を読む。`settings.profitAlert.targetCondition` に `"x"` が入っていれば `BOTH`。

`SearchViewModelTest`(`search-keepa.json` は `breakEven.new = 1210.5`。粗利の条件を有効、仕入れ額 0、基準 300 にすると発火する):

| テスト名 | 確認 |
|---|---|
| `proUserGetsAlert` | Pro で検索成功 → `uiState.profitAlertTriggered`、`alertHapticEvents` に1件、履歴の項目の `profitAlertTriggered == true` |
| `alertWithoutHapticsWhenDisabled` | `hapticsEnabled = false` → 発火するが `alertHapticEvents` は 0 件 |
| `freeUserNeverGetsAlert` | 無料(設定は同じ)→ 発火しない、振動 0 件、履歴の `profitAlertTriggered == null` |
| `proUserNotTriggeredIsRecordedAsFalse` | Pro・基準を 99999 に → 発火しない、履歴の値は `false` |
| `alertClearsOnNextSearch` | 発火した後、次の検索を始めると `profitAlertTriggered == false` |

- [ ] **Step 2: 失敗を確認 → 実装 → 成功を確認**

判定は検索成功の直後に1回だけ。Pro でなければ判定しない。設定は判定の時点の `settings.profitAlert.value`。

- [ ] **Step 3: 見た目と振動**

- 緑の枠: 色は `#34C759`(`PlanSection.kt` の `ProGreen` と同じ値。`P/ui/theme/` に `AlertGreen` として置き、両方からそれを使う)。検索の結果カードを、発火しているとき角丸 10dp・太さ 3dp で囲む。履歴の行も `item.profitAlertTriggered == true` のとき同じ枠。文言やアイコンは出さない(iOS と同じ)。振動の設定が切でも枠は出る。
- 振動: `AndroidManifest.xml` に `<uses-permission android:name="android.permission.VIBRATE" />`。`vibrateProfitAlert` は `VibrationEffect.createWaveform(longArrayOf(0, 500, 200, 500), -1)` を1回再生する(Android 12 以上は `VibratorManager`、それ未満は `Vibrator`。振動機能が無い端末・例外は黙って何もしない)。`SearchTab` が `alertHapticEvents` を受けて呼ぶ。スキャン成功の短い振動(既存)とは別のまま。

- [ ] **Step 4: 設定画面**

設定タブの「検索」セクション、「リンクボタン設定」の次の行: Pro なら「アラート設定」→ `PROFIT_ALERT`、Pro でなければ `LockedSettingsRow("利益アラートはProで")` → `paywall.show(PROFIT_ALERT_LOCK)`。

`ProfitAlertSettingsScreen`(タイトル「アラート設定」。並びと文言は `IOS/Views/ProfitAlertSettingsView.swift`、調査メモ 5.2): 「アラートを有効にする」「バイブレーションを有効にする」/「ランキング」(「ランキングを必要条件」、「順位」…「位以内」)/「粗利益」(「粗利益を必要条件」、「仕入れ額(円)」、「粗利額」…「円以上」)/「出品者数」(「出品者数を必要条件」、「新品」…「人以下」、「中古」…「人以下」、注記「0を指定した側は判定しない」)/「対象コンディション」(「新品」「中古」「両方」、注記「粗利益、プレミアム価格の対象コンディションを選べます」)/「プレミアム価格」(「定価超えを必要条件」)。「アラートを有効にする」が切のとき、ほかの行は無効の見た目にする(隠さない。値は残す)。数値の欄は数字のキーボード、入力のたびに `sanitize`、フォーカスが外れたときとキーボードの「完了」で `commit` して保存する。

- [ ] **Step 5: エミュレータで確認**(`screens/task9-*.png`)

無料で鍵の行 → ペイウォール(`profit_alert_lock`)。Pro でアラート設定を開き、有効・粗利を必要条件・仕入れ額 0 にして検索 → 結果カードに緑の枠、振動は `adb shell dumpsys vibrator_manager`(無ければ `vibrator`)の履歴に波形が1件増えることで確かめる(エミュレータに振動機能が無く記録が増えない場合は、未確認と報告に書く。実機での確認は段階5)。履歴タブの同じ行にも緑の枠。粗利額を 99999 にして別のコードを検索 → 枠なし。数値の欄を空にして戻ると直前の値に戻っている。アプリを再起動しても設定が残る。幅 320dp・文字 1.3 倍で設定画面の行が崩れない。

- [ ] **Step 6: README とコミット**

```bash
git add android README.md && git commit -m "Android: 利益アラート(設定・判定・緑の枠・振動)を追加" && git push origin main
```

---

### Task 10: 仕上げ(縮小ビルド、文書、構成図)

**Files:**
- Modify(必要なときだけ): `android/app/proguard-rules.pro`
- Modify: `README.md`、`docs/infra.drawio`

- [ ] **Step 1: 縮小したデバッグ版で通しの確認**

`./gradlew assembleDebug -PminifyDebug` を入れ、偽サーバーに向けて次が通ること: Amazon 連携(Task 4 の手順2)→ 連携済みの検索でオファーが出る → 商品詳細 → Pro(偽の課金)で Keepa キーの保存と接続テスト → アラート設定を有効にして緑の枠。落ちる・読めない項目がある場合だけ `proguard-rules.pro` に規則を足し、何を足したかを報告に書く(暗号の部品と新しい `@Serializable` が対象になりうる)。

- [ ] **Step 2: リリース版の確認**

`./gradlew assembleRelease` が通る。`aapt2 dump badging`(または `apkanalyzer manifest permissions`)で権限の一覧を出し、段階3の9件に `android.permission.VIBRATE` だけが増えていることを報告に書く。`apkanalyzer manifest print` で、`LinkCallbackActivity` に `barcodesedori` の intent-filter があり、`MainActivity` に `launchMode` の指定が無いこと。機内モードで起動して4つのタブと、設定の「連携」が開くこと(機内モードなので連携は始めない)。リリースの `BuildConfig` の秘密の項目が空のままであること。

- [ ] **Step 3: README を書き直す**

「### Android 版の機能」の見出しと本文を「段階4a まで」に直し、Amazon 連携(暗号化した戻り、保存先、解除、再連携の案内)、Keepa 連携、連携で変わる検索(無制限・1秒・グラフの5秒待ち)、オファー一覧、利益アラートを書く。「アーキテクチャ」の Android の節に `link/` の役割を1〜2行。「開発環境のセットアップ」の Android の節に、偽サーバーの連携の確認に Node が要ること。「## 実装履歴」に「段階4a 完了」の1行。iOS 向けの記述は変えない。

- [ ] **Step 4: 構成図**

`docs/infra.drawio` に、Android アプリ →(Custom Tabs)→ サーバーの `/oauth/login` → Amazon Seller Central → サーバーの `/oauth/callback` →(暗号化した `barcodesedori://`)→ Android アプリ、の線を足す(iOS 用の箱と線があればそれに並べる)。XML として読めること(`python3 -c "import xml.dom.minidom,sys; xml.dom.minidom.parse('docs/infra.drawio')"`)。

- [ ] **Step 5: 最終確認とコミット**

`./gradlew testDebugUnitTest assembleDebug assembleRelease lint -q`。単体テストの件数、lint の指摘(既存の1件だけ)、`git diff --stat <この計画の開始コミット>..HEAD -- ios server` が 0 行であることを報告に書く。

```bash
git add android README.md docs/infra.drawio && git commit -m "Android: 段階4a の仕上げ(縮小ビルドの確認、README、構成図)" && git push origin main
```

- [ ] **Step 6(設計者が行う): Android 8 での保存の確認**

設計書 8.1。設計者が Android 8(API 26)のエミュレータを用意し(`sdkmanager --list` で arm64 のシステムイメージがあるか確かめる。無ければ、いちばん古い arm64 のイメージで代え、その旨を記録する)、`connectedDebugAndroidTest` の `KeystoreSecureStoreTest` を流して結果 XML の件数を確かめる。終わったらそのエミュレータを止める。

---

## 4b へ送る事項(この計画では作らない)

- `ApiClient` の手数料見積り・出品制限・出品(JSON 本文の POST に課金の認証と連携のヘッダーを付ける経路、出品だけ長いタイムアウト、403・502・503 の画面向けの文言)。
- 検索結果カードの出品制限の表示、`isListingReady`(連携済み かつ 出品者 ID あり)。
- 仕入れリスト(保存、SKU の採番)、仕入れフォーム、リンクボタン「仕」(鍵の表示、追加済みの表示)、履歴からの一括追加、説明文テンプレート、SKU フォーマット、送料設定、仕入先、CSV の書き出しと共有(`FileProvider`)。
- 一括出品、レビュー依頼の主トリガー、`purchase_list_added` / `bulk_listing_succeeded` の送信、`PURCHASE_LIST_LOCK` / `BULK_ADD_TO_PURCHASE_LIST_LOCK` / `LISTING_LOCK` の導線。
- 4b の計画で先に決めること: iOS の今のソースには「単品出品」の画面が無い(出品は仕入れタブの一括出品だけ。1件だけ選んでも出品できる)。設計書の「単品出品と一括出品」をどう扱うか。履歴・商品詳細から仕入れリストへ足すとき、手数料率と送料込み最安値が引き継がれない点(履歴に保存していない)。一覧の選択が検索を変えても残る点。出品の通信が時間切れになったときの見せ方。
