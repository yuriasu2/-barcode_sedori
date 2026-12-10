# Android版 段階3: 課金・広告・計測 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Android 版に、Pro の購入と復元(Google Play の定期購入 + サーバー検証)、バナー広告とリワード広告、行動計測(PostHog)、レビュー依頼を足し、無料利用者と Pro 利用者の両方が iOS 版と同じ体験になるところまで作る。

**Architecture:** 段階1と同じく、判定・状態遷移・通信は Android の API に触れない Kotlin のクラスに置いて JVM の単体テストで固め、SDK(Play Billing / Mobile Ads / PostHog / In-App Review)に触れるコードは、それぞれ1〜2ファイルの薄い層に閉じ込めてインターフェース越しに使う。Pro かどうかは「サーバーが最後に返した資格」だけで決め、`BillingClient`(資格の保存と API 用ヘッダー)→ `EntitlementStore`(画面が読む `isPro`)の一方向に流す。課金の通信は `ApiClient` と別の小さなクライアント(`BillingApi`)に分け、設計書 8.1 の相互依存を作らない。

**Tech Stack:** 段階1までのもの(Kotlin、Compose + Material 3、OkHttp、kotlinx.serialization、DataStore、Coil、Custom Tabs)に、Play Billing Library 9、Google Mobile Ads の次世代 SDK(`ads-mobile-sdk`)、PostHog Android、Play In-App Review を足す。

**Spec:** `docs/superpowers/specs/2026-12-09-android-version-design.md`(5.3、5.6〜5.9、6.1、6.2、6.5、7章、8章の段階3、8.1、8.2、8.3)

> **実装中の変更(2026-12-10 追記):** 実装とレビューの途中で、この計画の本文から変えた点があります(ペイウォールの並び、リリースビルドの AdMob アプリ ID、リワード広告の判定など)。一覧は設計書の 8.4 にあります。本文と 8.4 が食い違うときは 8.4 が正しいです。

**略記:** `P` = `android/app/src/main/kotlin/jp/sellira/sellerlens`、`T` = `android/app/src/test/kotlin/jp/sellira/sellerlens`、`IOS` = `ios/BarcodeSedori/Sources`、`FS` = `android/scripts/fake_server.py`。

## Global Constraints

- iOS 版のソース(`IOS/`)が仕様書。文言・既定値・判定は iOS の該当ファイルを読んで同じにする。iOS に無い挙動を発明しない。この計画が iOS と違う値・文言を明記している箇所だけは計画に従う(理由は「iOS と変える点」の表)。
- `ios/` と `server/` 以下のファイルを変更しない。`IOS/API/APIClient.swift` は冒頭 4〜60 行(エラー定義)以外を開かない・引用しない(開発用の秘密値が書かれている)。`IOS/Store/Analytics.swift` に書かれた PostHog のキーの値を、コード・テスト・報告・コミットメッセージのどこにも写さない。
- 追加してよい依存は次の4種だけ。バージョンは下の値(2026-12-10 に公式の配布元で確認)を `android/gradle/libs.versions.toml` に書く。着手時により新しい安定版が出ていたら、その版にしてよい(メジャーが上がっていたら実装せず報告)。
  - `com.android.billingclient:billing-ktx` **9.2.1**
  - `com.google.android.libraries.ads.mobile.sdk:ads-mobile-sdk` **1.7.0**(次世代 SDK。従来の `com.google.android.gms:play-services-ads` は入れない。両方を同時に入れると重複で壊れる)
  - `com.posthog:posthog-android` **4.3.3**
  - `com.google.android.play:review-ktx` **2.0.2**
  - これ以外(UMP を自分で呼ぶコード、Firebase、RevenueCat、`lifecycle-process` の直接利用、Robolectric、Mockito、Hilt など)を足したくなったら、実装せずに報告する。
- SDK の API は版によって形が違う。古い記事や記憶で書かず、各タスクに書いた形(AAR の実物で確認済み)を使う。コンパイルが通らないときは、公式の一次情報で確かめてから直し、報告に書く。
- **Pro かどうかは、サーバーが返した `pro` だけで決める。** 端末側の購入情報(Play Billing の `Purchase`)だけで Pro 表示にしない。購入直後も、サーバーが `pro: true` を返すまでは Pro にしない。
- アプリから購入の承認(`acknowledgePurchase`)を呼ばない(サーバーが行う)。`consume` も呼ばない。
- 価格・無料体験の期間を、コードにも文言リソースにも書かない(Play Billing の商品情報から読む)。
- 行動計測へ渡してよいのは `AnalyticsEvent` の値だけ。`com.posthog` の import は `P/analytics/Analytics.kt` の1ファイルだけ。コード・ASIN・タイトル・価格・出品者 ID・端末識別子・purchaseToken・エラーの文言を、イベントにもログにも入れない。
- purchaseToken・session・accessToken・refreshToken・管理トークンを、ログ・画面・例外の文言・報告に出さない。保存先は `SecureStore`(バックアップ対象外)だけ。
- 本番の広告ユニット ID をコードに書かない。コードと偽サーバーに書いてよいのは、Google が公開しているテスト用 ID だけ(アプリ ID `ca-app-pub-3940256099942544~3347511713`、アダプティブバナー `ca-app-pub-3940256099942544/9214589741`、リワード `ca-app-pub-3940256099942544/5224354917`)。テスト広告でも、表示確認に必要な回数を超えてタップしない。
- 本番サーバー(`https://api.sellira.jp`)を呼ばない。画面の確認は偽サーバー(`FS`、127.0.0.1:8787、エミュレータからは `http://10.0.2.2:8787`)に向けて行う。エミュレータで `adb shell pm clear`・アンインストールを行うとサーバー URL が本番に戻るので、その後の起動を含め、**すべての起動に `--es debugServerUrl http://10.0.2.2:8787` を付ける**。リリース版は機内モードでしか起動しない。
- エミュレータ(AVD `sellerlens_api36`)は設計者が起動しておく。実装者は起動・停止・削除をしない。終わったら画面サイズ・密度・文字の大きさ・機内モードを元に戻す。偽サーバーは自分で起動した分だけ自分で止める。
- デバッグ専用の機能(偽の課金、Pro 強制、無料枠リセット、計測の送り先の差し替え、ログ出力)は `BuildConfig.DEBUG` で囲み、リリースビルドで動かないようにする。
- 秘密値をコミットしない。`android/local.properties` は git 管理外のまま。この計画が読む項目は `posthog.apiKey`、`admob.appId`、`debug.adminToken` の3つで、どれも無くてもビルドが通ること。
- 画面に「App Store」「Apple ID」「iPhone」「StoreKit」を書かない。
- 数値の区切りと日付の書式は `Locale.JAPAN` 固定。時計・日付・待ち時間は引数で差し替えられる形にして、テストでは実時間を待たない。
- 画面の状態は `ViewModel` + `StateFlow`。システムの戻る操作で、ペイウォール・ダイアログが1段ずつ閉じること。
- コマンドはすべて `android/` で `source scripts/env.sh` を実行したシェルで行う。単体テストは `./gradlew testDebugUnitTest`。各タスクの最後に `./gradlew testDebugUnitTest assembleDebug lint -q` が通り、lint の指摘が既存の `MissingApplicationIcon` 1件だけであること。待ち合わせに `pgrep -f` のループを書かない。
- コミットは main ブランチへ、パスを指定して行う(`git add <パス…>`)。`git add -A` や `git add .` を使わない。作業ツリーの `design/appstore-screenshots/phone_alert.png` の削除には触らない。コミットのたびに `git push origin main`。コミットメッセージは日本語、末尾に `Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>`。
- 画面に見える機能を足したタスク(Task 2、6、7、8、9)は、同じコミットで `README.md` の「## 実装履歴」の先頭に日付付きの1行を足す。
- 設計書やこの計画と矛盾する変更が必要になったら、実装せずに報告する。

### iOS と変える点(この計画が決めたこと)

| 項目 | iOS | Android(この計画) | 理由 |
|---|---|---|---|
| Pro の判定 | 端末の購入情報で決める。サーバー確認に失敗しても Pro 表示 | サーバーが返した `pro` だけ。確認できるまでは直前の状態を保つ | 設計書 5.6。Pro 表示なのに無料枠が減る食い違いを作らない |
| 価格が読めないとき | 「¥1,980 / 月」を表示 | 価格を出さず、購入ボタンを無効にする | 設計書 5.6(価格を埋め込まない) |
| 復元 | 期限切れの購入もサーバーへ送る | Play が返す有効な購入だけ送る | Play は期限切れの購入を返さない |
| 利用規約のリンク | Apple 標準の規約 | 出さない(プライバシーポリシーだけ) | Android 用の規約ページがまだ無い(`https://sellira.jp/terms/` は 404) |
| 定期購入の管理 | アプリ内に導線なし | 設定のプラン区画に「定期購入を管理」(Pro のときだけ) | Google の公式ガイドが設定画面への設置を求めている |
| 検索タブの広告とキーボード | 特別な処理なし | キーボード表示中は `search_ad` を出さない | 狭い画面で入力欄が潰れるのを避ける |
| デバッグビルドの計測 | 本番へ送る | 送らない(ログに名前だけ出す) | 開発中のデータを本番の集計に混ぜない |
| 計測のキーの置き場 | ソースに直書き | `local.properties` → `BuildConfig`(リリースビルドだけ) | 設計書 5.9。空なら初期化も送信もしない |
| レビュー依頼の「ATT 表示から5分」 | あり | なし | Android に ATT が無い(設計書 5.3) |
| API 利用時の購入の再確認 | 資格が無いと毎回端末の購入を調べる | 起動・前面復帰・購入・復元・購入の通知のときだけ調べる | 無料利用者の検索のたびに Play へ問い合わせない |

## Review Focus

仕様が暗に求めているが、放っておくとテストされない入力・状況。各行のテストは担当タスクに入れてある。

1. **Play ストアが無い・Google アカウント未ログイン・課金サービスに繋がらない端末** → 落ちない。検索は無料利用者として普通に動く。ペイウォールは「商品情報を読み込めませんでした」を出し、購入ボタンは押せない。(Task 4、Task 5)
2. **購入直後にサーバーが 429・503・通信断** → 同じ purchaseToken で間を置いてやり直す。確認できるまで Pro にせず、「再購入は不要」と案内する。次の起動・前面復帰で自動的に回復する。(Task 4)
3. **広告設定が空(`slots: {}`)・枠が null・未知の `type`・画像 URL が不正・取得失敗** → 広告枠は高さ 0 で、画面が崩れない。リリースビルドでは「動画を見て…」のボタンが出ない。(Task 7、Task 9)
4. **リワード広告を連打する・途中で閉じる・読み込めない・視聴後の反映が遅い** → 二重に表示しない。処理中の表示のまま固まらない。途中で閉じたときは何も出さない。12秒待っても増えなければ案内を出す。(Task 9)
5. **端末の時計がずれている** → 進んでいても、API を呼ぶたびに資格を取り直して 429 にならない(このプロセスで取った資格は60秒は使う)。遅れていて期限切れの資格を送っても、GET は取り直して1回だけ再送される。(Task 3)

## ファイル構成

| 置き場所 | 役割 | タスク |
|---|---|---|
| `P/analytics/Analytics.kt` | イベントの閉じた型、送信口、PostHog への橋渡し(SDK の import はここだけ) | 1 |
| `P/store/ReviewPromptPolicy.kt`、`ReviewPromptController.kt`、`P/ui/common/InAppReview.kt` | レビュー依頼の判定(純粋)、記録、表示 | 2 |
| `P/billing/BillingApi.kt`、`BillingClient.kt` | 課金の通信3本、資格の保存、API 用ヘッダー(`BillingAuthorizer` の本物) | 3 |
| `P/billing/PlayBillingGateway.kt`、`PurchaseCoordinator.kt`、`BillingMessages.kt`、`TrialPeriodText.kt`、`P/store/EntitlementStore.kt` | Play Billing の継ぎ目、購入・復元・再確認の流れ、文言、`isPro` | 4 |
| `P/billing/GooglePlayBillingGateway.kt`、`OfferSelection.kt`、`DebugFakeBillingGateway.kt` | Play Billing の実装、特典の選び方、偽の課金(デバッグ) | 5 |
| `P/store/PaywallController.kt`、`P/ui/paywall/PaywallScreen.kt`、`PaywallCopy.kt`、`P/ui/settings/PlanSection.kt` | ペイウォールの出し方・画面・文言、設定のプラン区画 | 6 |
| `P/ads/AdsConfigStore.kt`、`P/ui/ads/AdSlotView.kt`、`CustomAdBanner.kt` | 広告設定の取得と保持、枠の出し分け、自社広告 | 7 |
| `P/ads/AdsRuntime.kt`、`AdaptiveBannerLayout.kt`、`P/ui/ads/AdMobBanner.kt` | 広告 SDK の初期化、バナーの幅、AdMob バナー | 8 |
| `P/ads/RewardedAds.kt`、`GoogleRewardedAds.kt`、`AdGrantWaiter.kt` | リワード広告の継ぎ目と実装、付与待ち | 9 |
| `P/ui/settings/SettingsTab.kt`、`SettingsViewModel.kt` ほか | デバッグ機能(Pro 強制、無料枠リセット) | 10 |

`AppContainer` の生成順(Task 5 で完成): `settings` → `analytics` → `review` → `billingApi` → `billingGateway` → `billing` → `entitlements` → `purchases` → `quota` → `apiClient`(`authorizer = billing`)→ `paywall` → `adsConfig` → `adsRuntime` → `rewardedAds` → 既存のもの。

---

### Task 1: 行動計測

**Files:**
- Create: `P/analytics/Analytics.kt`、`T/analytics/AnalyticsTest.kt`、`T/analytics/AnalyticsImportRuleTest.kt`、`T/fakes/RecordingSink.kt`
- Modify: `android/gradle/libs.versions.toml`、`android/app/build.gradle.kts`、`P/AppContainer.kt`、`P/MainActivity.kt`、`P/ui/search/SearchViewModel.kt`、`P/ui/search/SearchTab.kt`、`T/ui/search/SearchViewModelTest.kt`、`FS`
- 読む: `IOS/Store/Analytics.swift`(型と設定。キーの値は写さない)、`IOS/Views/SearchTabView.swift` 139〜143 行と 185〜213 行

**Interfaces:**
- Consumes: `SearchViewModel`(既存)、`ApiError`(既存)、`ui.search.SearchSource`(既存の enum: `BARCODE` / `OCR` / `MANUAL`)
- Produces(パッケージ `jp.sellira.sellerlens.analytics`):

```kotlin
sealed interface AnalyticsEvent {
    enum class SearchOrigin(internal val wire: String) { BARCODE("barcode"), OCR("ocr"), MANUAL("manual") }
    enum class SearchFailureReason(internal val wire: String) {
        QUOTA_EXCEEDED("quota_exceeded"), KEEPA_BUSY("keepa_busy"), NETWORK("network"), OTHER("other")
    }
    enum class PaywallTrigger(internal val wire: String) {
        SETTINGS_UPGRADE_BUTTON("settings_upgrade_button"), PROFIT_ALERT_LOCK("profit_alert_lock"),
        KEEPA_LINK_LOCK("keepa_link_lock"), LISTING_LOCK("listing_lock"), OCR_LIMIT_ALERT("ocr_limit_alert"),
        SCAN_QUOTA_OVERLAY("scan_quota_overlay"), SEARCH_QUOTA_GUARD("search_quota_guard"),
        GRAPH_QUOTA_EXHAUSTED("graph_quota_exhausted"), PURCHASE_LIST_LOCK("purchase_list_lock"),
        BULK_ADD_TO_PURCHASE_LIST_LOCK("bulk_add_to_purchase_list_lock"),
    }
    data object AppLaunched : AnalyticsEvent                                   // app_launched
    data class SearchSucceeded(val source: SearchOrigin) : AnalyticsEvent       // search_succeeded { source }
    data class SearchFailed(val reason: SearchFailureReason) : AnalyticsEvent   // search_failed { reason }
    data object PurchaseListAdded : AnalyticsEvent                             // purchase_list_added
    data class BulkListingSucceeded(val count: Int) : AnalyticsEvent           // bulk_listing_succeeded { count }
    data class PaywallShown(val trigger: PaywallTrigger) : AnalyticsEvent      // paywall_shown { trigger }
    data object ProPurchased : AnalyticsEvent                                  // pro_purchased
    data object AmazonLinkCompleted : AnalyticsEvent                           // amazon_link_completed
    data object RewardedAdWatched : AnalyticsEvent                             // rewarded_ad_watched
    data object QuotaExhausted : AnalyticsEvent                                // quota_exhausted
}
internal val AnalyticsEvent.wireName: String
internal val AnalyticsEvent.wireProperties: Map<String, Any>     // プロパティが無いイベントは空
internal fun interface AnalyticsSink { fun send(name: String, properties: Map<String, Any>) }

class Analytics internal constructor(private val sink: AnalyticsSink?) {
    val isEnabled: Boolean                       // sink != null
    fun capture(event: AnalyticsEvent)           // 公開している送信口はこれと下の1つだけ
    fun captureAppLaunchedOnce()                 // 1プロセスで1回だけ AppLaunched を送る
    companion object {
        fun create(app: Application, apiKey: String, debugHost: String, isDebug: Boolean): Analytics
        internal fun chooseSink(apiKey: String, debugHost: String, isDebug: Boolean,
                                postHog: (key: String, host: String) -> AnalyticsSink,
                                logcat: () -> AnalyticsSink): AnalyticsSink?
    }
}
```

- `T/fakes/RecordingSink.kt`: `class RecordingSink : AnalyticsSink { val events: MutableList<Pair<String, Map<String, Any>>> }`(以後のタスクのテストが使う)。
- `AppContainer.analytics: Analytics`。`SearchViewModel` のコンストラクタに `analytics: Analytics` を足す。

**送り先の選び方(`chooseSink`)**

| `isDebug` | `apiKey` | `debugHost` | 結果 |
|---|---|---|---|
| false | 空白以外 | (見ない) | `postHog(apiKey.trim(), "https://us.i.posthog.com")` |
| false | 空・空白 | (見ない) | `null`(初期化も送信もしない) |
| true | (見ない) | 空白以外 | `postHog("phc_local_debug", debugHost)`(偽サーバーでの確認用) |
| true | (見ない) | 空 | `logcat()`(タグ `Analytics`、イベント名とプロパティだけ出す) |

**PostHog の設定(4.3.3 の形)**: `PostHogAndroidConfig(projectToken, host)` を作り、`captureApplicationLifecycleEvents = true`、`captureDeepLinks = false`、`captureScreenViews = false`、`sessionReplay = false`、`surveys = false`、`preloadFeatureFlags = false`、`sendFeatureFlagEvent = false`、`capturePushNotificationSubscriptions = false`、`capturePushNotificationOpened = false` にして `PostHogAndroid.setup(app, config)`。`identify`・`alias`・`group` を呼ばない。`capture` に `distinctId` を渡さない。iOS と Android の見分けは SDK が自動で付ける `$lib`(`posthog-android`)と `$os_name`(`Android`)で行い、独自の `platform` は足さない(設計書 8.3)。

**ビルド設定**: `build.gradle.kts` で `rootProject.file("local.properties")` を(あれば)`java.util.Properties` で読む小さな関数 `localProp(name: String): String` を作る(無ければ空文字)。`buildConfigField("String", "POSTHOG_API_KEY", …)` は release だけ `localProp("posthog.apiKey")`、debug は `""`。`POSTHOG_DEBUG_HOST` は debug だけ Gradle プロパティ `-PposthogDebugHost=…` の値、release は `""`。値に `"` や `\` が入っても壊れないようにエスケープする。

**検索の失敗の分類(iOS と同じ。`network` は 429 の旧形式にだけ使う)**

| `ApiError` | `reason` |
|---|---|
| `KeepaBusy` | `KEEPA_BUSY` |
| `QuotaExceeded` | `QUOTA_EXCEEDED` |
| `Http` で `status == 429` | `NETWORK` |
| それ以外すべて(通信断・タイムアウトを含む) | `OTHER` |

- [ ] **Step 1: 失敗するテストを書く**(`T/analytics/AnalyticsTest.kt`)
  - `wireNamesAndProperties` — 10 種類それぞれの `wireName` と `wireProperties` が上の表記どおり。例: `SearchSucceeded(OCR)` → `"search_succeeded"` と `mapOf("source" to "ocr")`、`BulkListingSucceeded(3)` → `mapOf("count" to 3)`、`AppLaunched` → 空の Map。
  - `paywallTriggerWireValues` — `PaywallTrigger.entries.map { it.wire }` が上の 10 個とこの順で一致。
  - `captureSendsToSink` / `captureWithoutSinkDoesNothing` — `Analytics(RecordingSink())` は1件記録、`Analytics(null)` は例外なし・`isEnabled == false`。
  - `appLaunchedIsSentOncePerInstance` — `captureAppLaunchedOnce()` を2回 → 記録は1件。
  - `chooseSinkTable` — 上の表の4行。release で `" phc_x "` → `postHog` が `"phc_x"` と `"https://us.i.posthog.com"` で呼ばれる。release で空白だけ → `null` で、`postHog` も `logcat` も呼ばれない。
- [ ] **Step 2: 失敗するテストを書く**(`T/analytics/AnalyticsImportRuleTest.kt`)
  - `onlyAnalyticsFileImportsPostHog` — `src/main/kotlin` 以下の `.kt` を全部読み、`com.posthog` を含むファイルが `analytics/Analytics.kt` だけであること(単体テストの作業フォルダは `android/app`)。
- [ ] **Step 3: 失敗するテストを足す**(`T/ui/search/SearchViewModelTest.kt`。既存の組み立てに `Analytics(RecordingSink())` を渡す)
  - `successSendsSearchSucceededWithOrigin` — 手入力・バーコード・OCR の成功で `search_succeeded` が1件ずつ、`source` が `manual` / `barcode` / `ocr`。
  - `failureReasonsFollowIosTable` — `keepa_busy` の 429 → `keepa_busy`、`quota_exceeded` の 429 → `quota_exceeded`、本文が別形式の 429 → `network`、502 の HTML → `other`、接続不能 → `other`。
  - `eventsCarryOnlyClosedValues` — 上の全ケースで、記録された値が `barcode|ocr|manual|quota_exceeded|keepa_busy|network|other` のどれかだけ(検索したコードが含まれない)。
- [ ] **Step 4: テストが失敗することを確かめる** — `./gradlew testDebugUnitTest --tests '*Analytics*' --tests '*SearchViewModelTest*'` → コンパイルエラーまたは FAIL。
- [ ] **Step 5: 実装する** — 依存とビルド設定、`Analytics.kt`、`AppContainer.analytics = Analytics.create(app, BuildConfig.POSTHOG_API_KEY, BuildConfig.POSTHOG_DEBUG_HOST, BuildConfig.DEBUG)`、`MainActivity.onCreate` で `captureAppLaunchedOnce()`、`SearchViewModel` の成功・失敗の分岐で `capture`。
- [ ] **Step 6: テストが通ることを確かめる** — `./gradlew testDebugUnitTest assembleDebug lint -q`。
- [ ] **Step 7: 偽サーバーに POST の受け口を足す**(`FS`) — `do_POST` を作り、`/batch` と `/batch/` は本文(`Content-Encoding: gzip` なら展開)の各イベントについて「イベント名」と「プロパティのキーを並べ替えた一覧」と `$lib`・`$os_name` の値だけを標準出力に出して `{"status": 1}` を返す。ほかの POST は 404 の JSON。プロパティの値(上の2つ以外)は出力しない。
- [ ] **Step 8: 依存の組み合わせを確かめる** — `./gradlew :app:dependencies --configuration debugRuntimeClasspath` の出力で、`okhttp` が 5.5.1 の1つに解決されていること、`androidx.lifecycle` の各部品が同じ版に揃っていることを報告に書く(揃っていなければ、実装せずに報告)。
- [ ] **Step 9: エミュレータで確かめる** — `./gradlew installDebug -PposthogDebugHost=http://10.0.2.2:8787` → 起動(`--es debugServerUrl …`)→ 手入力で1回検索 → アプリを背面に回す。偽サーバーの出力に `app_launched` と `search_succeeded` と `Application Opened` があり、`$lib` が `posthog-android`、`$os_name` が `Android`、`Deep Link Opened` と `$screen` が無く、プロパティのキーに検索コード由来のものが無いこと。logcat に `FATAL` が無いこと。確認後、`-PposthogDebugHost` 無しで入れ直す。
- [ ] **Step 10: コミット** — `git add` は上の Files と `android/gradle/libs.versions.toml`。メッセージ「Android: 行動計測(PostHog)を追加」。

---

### Task 2: レビュー依頼

**Files:**
- Create: `P/store/ReviewPromptPolicy.kt`、`P/store/ReviewPromptController.kt`、`P/ui/common/InAppReview.kt`、`T/store/ReviewPromptPolicyTest.kt`、`T/store/ReviewPromptControllerTest.kt`
- Modify: `libs.versions.toml`、`build.gradle.kts`、`P/AppContainer.kt`、`P/ui/RootScreen.kt`、`P/store/NoticeStore.kt`、`P/ui/search/SearchViewModel.kt`、`P/ui/search/SearchTab.kt`、`P/ui/settings/SettingsTab.kt`、`P/ui/settings/SupportLinks.kt`、`res/values/strings.xml`、`T/ui/search/SearchViewModelTest.kt`、`T/store/NoticeStoreTest.kt`、`README.md`
- 読む: `REVIEW-PROMPT.md`、`IOS/Store/ReviewPromptController.swift`、`ios/tests/ReviewPromptPolicyTests.swift`、`IOS/Views/SearchTabView.swift` 438〜464 行、`IOS/Store/NoticeStore.swift` 44〜56 行

**Interfaces:**
- Consumes: `KeyValueStore`(既存。String / Boolean / Int)、`Analytics`(Task 1)
- Produces:

```kotlin
object ReviewPromptPolicy {
    const val MIN_SEARCH_COUNT = 10
    const val MIN_ACTIVE_DAY_COUNT = 2
    const val NEGATIVE_EVENT_COOLDOWN_MS = 5 * 60 * 1000L
    const val REQUEST_COOLDOWN_MS = 120L * 24 * 60 * 60 * 1000
    const val MAX_REQUESTS_PER_YEAR = 2
    const val YEAR_WINDOW_MS = 365L * 24 * 60 * 60 * 1000
    data class Snapshot(val searchCount: Int, val activeDayCount: Int, val lastNegativeEventAtMs: Long?,
                        val requestHistoryMs: List<Long>, val lastRequestedVersion: String?)
    fun isEligible(s: Snapshot, currentVersion: String, nowMs: Long): Boolean
}
class ReviewPromptController(
    private val prefs: KeyValueStore, private val currentVersion: String,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val today: () -> String = { java.time.LocalDate.now().toString() },
) {
    fun recordLaunch()               // 日付が変わっていたら activeDayCount + 1(同じ日は何度呼んでも増えない)
    fun recordSearchSucceeded()
    fun recordPurchaseListAdd()      // 段階4が呼ぶ。数えるだけ
    fun recordBulkListingSuccess()   // 段階4が呼ぶ。数えるだけ
    fun recordNegativeEvent()        // メモリにだけ持つ(再起動で消える)
    fun shouldCheckLaunchTrigger(): Boolean   // 1プロセスで最初の1回だけ true
    fun consumeEligibility(): Boolean         // 対象なら履歴と版を記録して true
}
suspend fun launchInAppReview(activity: Activity)   // P/ui/common/InAppReview.kt。失敗は握りつぶす
```

- 保存キー(iOS と同じ名前): `review.searchCount`(Int)、`review.activeDayCount`(Int)、`review.lastActiveDay`(String、`yyyy-MM-dd`)、`review.requestHistory`(String。エポックミリ秒をカンマ区切り)、`review.lastRequestedVersion`(String)、`review.purchaseAddCount`(Int)、`review.bulkListingSuccessCount`(Int)。
- `isEligible` の条件(すべて満たす): `searchCount >= 10`、`activeDayCount >= 2`、`lastNegativeEventAtMs` が null か `nowMs - それ >= 5分`、履歴が空か `nowMs - 履歴の最大 >= 120日`、`nowMs - 365日` 以降の履歴が 2 件未満、`lastRequestedVersion != currentVersion`。
- `consumeEligibility` が true のとき: 履歴に `nowMs` を足し、365日より古いものを捨てて保存、`lastRequestedVersion = currentVersion`。
- `SearchViewModel` に `review: ReviewPromptController` を足し、`suspend fun shouldRequestLaunchReview(delayMs: Long = 2_500): Boolean` を公開する: `review.shouldCheckLaunchTrigger()` が false なら false → `delay(delayMs)` → 検索中か `latestResult != null` なら false → 無料枠切れ表示中なら false(このとき `consumeEligibility` を呼ばない)→ `review.consumeEligibility()`。
- `NoticeStore` のコンストラクタに `onNoticeFetched: () -> Unit = {}` を足し、表示対象の告知を取得できた時点(表示待ちの前)で1回呼ぶ。`AppContainer` で `review::recordNegativeEvent` を渡す。
- `AppContainer.review = ReviewPromptController(prefs, BuildConfig.VERSION_NAME)`。

**呼び出しの配線**

| 場面 | 呼ぶもの |
|---|---|
| `RootScreen` が表示されたとき(`LaunchedEffect(Unit)`) | `review.recordLaunch()` |
| 検索の成功 | `review.recordSearchSucceeded()`(`search_succeeded` と同じ場所) |
| 検索の失敗(種類を問わず、分類の前) | `review.recordNegativeEvent()` |
| 告知を取得できたとき | `review.recordNegativeEvent()` |
| 検索タブの表示(`LaunchedEffect(Unit)`) | `if (viewModel.shouldRequestLaunchReview()) launchInAppReview(activity)` |

ペイウォール・無料枠切れ・リワード広告の `recordNegativeEvent` は Task 6 と Task 9 が足す。

**In-App Review(2.0.2)**: `ReviewManagerFactory.create(activity)` → `requestReview()`(ktx の suspend)→ `launchReview(activity, info)`。例外はすべて捕まえて何もしない。ボタンからは呼ばない。

**設定の「レビューを書く」**: サポート区画の「お知らせ」の直後に行を足す。押すと `Intent(ACTION_VIEW, "https://play.google.com/store/apps/details?id=jp.sellira.sellerlens")` に `setPackage("com.android.vending")` を付けて開き、`ActivityNotFoundException` なら `setPackage` を外して開き直す(それも失敗したら何もしない)。URL は `SupportLinks.STORE_PAGE_URL`。

- [ ] **Step 1: 失敗するテストを書く**(`ReviewPromptPolicyTest`。`now = 1_800_000_000_000L`、版は `"1.0.0"`、`D = 86_400_000L`)
  - `eligibleAtTenSearchesAndTwoDays` — (10, 2, null, [], null) → true。
  - `nineSearchesIsNotEligible` / `oneDayIsNotEligible` — (9, 2) → false、(10, 1) → false。
  - `negativeEventBlocksForFiveMinutes` — `now - 299_999` → false、`now - 300_000` → true。
  - `cooldownIs120Days` — 履歴 `[now - 120*D + 1]`・前回の版 `"0.9.0"` → false、`[now - 120*D]` → true。
  - `atMostTwoRequestsPerYear` — `[now - 260*D, now - 130*D]`・版 `"0.9.0"` → false、`[now - 366*D, now - 130*D]` → true。
  - `sameVersionIsNotAskedAgain` — 履歴 `[now - 200*D]` で前回の版 `"1.0.0"` → false、`"0.9.0"` → true。
- [ ] **Step 2: 失敗するテストを書く**(`ReviewPromptControllerTest`。`InMemoryKeyValueStore`、時計と日付は変数)
  - `consumeRecordsHistoryAndVersion` — 検索10回・起動2日ぶん記録 → 1回目 true、直後の2回目 false、`review.lastRequestedVersion == "1.0.0"`、履歴1件。
  - `oldHistoryIsPruned` — 履歴に `now - 400*D` を仕込み、対象になる状態で `consumeEligibility()` → 保存された履歴は今回の1件だけ。
  - `recordLaunchCountsCalendarDays` — 同じ日に3回 → 1、日付を変えて1回 → 2。
  - `launchTriggerIsCheckedOncePerProcess` — 1回目 true、2回目 false。
  - `negativeEventIsNotPersisted` — `recordNegativeEvent()` の直後は対象外。同じ `prefs` で作り直すと対象。
  - `corruptHistoryIsTreatedAsEmpty` — `review.requestHistory` が `"abc,,12x"` でも例外なし・対象。
- [ ] **Step 3: 失敗するテストを足す**(`SearchViewModelTest`、`NoticeStoreTest`)
  - `launchReviewIsRequestedWhenEligible` — 対象の状態で `shouldRequestLaunchReview(delayMs = 0)` → true。
  - `launchReviewIsSkippedWhileResultIsShown` — 先に検索を成功させておく → false。
  - `launchReviewDoesNotConsumeWhenQuotaExhausted` — 無料枠 0 → false。同じ `prefs` で作り直した `ReviewPromptController` はまだ対象。
  - `searchFailureRecordsNegativeEvent` — 失敗直後に `consumeEligibility()` が false。
  - `noticeFetchCallsBack`(`NoticeStoreTest`)— 新しい告知の取得で `onNoticeFetched` が1回、取得失敗・既読の id では 0 回。
- [ ] **Step 4: テストが失敗することを確かめる** — `./gradlew testDebugUnitTest --tests '*ReviewPrompt*' --tests '*SearchViewModelTest*' --tests '*NoticeStoreTest*'`。
- [ ] **Step 5: 実装する** — 上の Interfaces と配線、依存 `review-ktx`、設定の行(文言 `レビューを書く`)。
- [ ] **Step 6: テストが通ることを確かめる** — `./gradlew testDebugUnitTest assembleDebug lint -q`。
- [ ] **Step 7: エミュレータで確かめる** — 設定タブに「レビューを書く」が「お知らせ」の下にあること(スクリーンショット)。押して落ちないこと(Play ストアが無い AVD ではブラウザが開く、または何も起きない。どちらだったかを報告に書く)。起動から3秒待っても落ちないこと。
- [ ] **Step 8: コミット** — README の実装履歴に1行。メッセージ「Android: レビュー依頼を追加」。

---

### Task 3: 課金の通信と利用資格

**Files:**
- Create: `P/billing/BillingApi.kt`、`P/billing/BillingClient.kt`、`P/billing/BillingMessages.kt`(このタスクでは `PENDING_SYNC` だけ)、`T/billing/BillingApiTest.kt`、`T/billing/BillingClientTest.kt`
- Modify: `T/fakes/InMemorySecureStore.kt`(書き込み失敗を再現する `var failWrites = false` を足す。真のとき `set` は保存せず false を返す)
- 読む: `IOS/API/BillingClient.swift`、`ios/tests/BillingClientTests.swift`、設計書 6.1 と 6.5

**Interfaces:**
- Consumes: `BillingAuthorizer`(既存: `suspend fun authorization(force: Boolean): Map<String, String>`)、`SecureStore`(既存)、`ApiClient.defaultHttpClient()`(既存)、`apiJson`(既存)
- Produces(パッケージ `jp.sellira.sellerlens.billing`):

```kotlin
@Serializable data class SessionReply(val session: String, val appAccountToken: String)
@Serializable data class GrantReply(val pro: Boolean, val provisional: Boolean = false, val expiresAt: Long = 0,
                                    val accessToken: String? = null, val refreshToken: String)
sealed class BillingApiError : Exception() {
    data class Network(val kind: String) : BillingApiError()               // kind は例外のクラス名だけ
    data class Http(val path: String, val status: Int, val code: String?) : BillingApiError()
}
class BillingApi(private val baseUrl: () -> String, http: OkHttpClient = ApiClient.defaultHttpClient()) {
    suspend fun createSession(): SessionReply                                    // POST /api/billing/session  本文 {"platform":"android"}
    suspend fun verifyGoogle(session: String, purchaseToken: String): GrantReply // POST /api/billing/google/verify  本文 {"purchaseToken": …}
    suspend fun refresh(session: String, refreshToken: String): GrantReply       // POST /api/billing/refresh  本文 {"refreshToken": …}
}

sealed interface PurchaseLookup {
    data class Found(val purchaseToken: String) : PurchaseLookup
    data object PendingOnly : PurchaseLookup     // 承認待ちの購入だけがある
    data object None : PurchaseLookup            // 問い合わせは成功し、購入が無い
    data object Unavailable : PurchaseLookup     // Play に問い合わせられなかった
}
class BillingPending(val diagnostic: String?) : Exception() {
    fun userMessage(isDebug: Boolean): String    // BillingMessages.PENDING_SYNC。isDebug のときだけ "\n検証情報: " + diagnostic を付ける
}
interface ProVerifier {
    suspend fun appAccountToken(): String                    // 失敗は BillingPending
    suspend fun synchronize(purchaseToken: String): Boolean  // サーバーが返した pro。やり直せる失敗は BillingPending
    suspend fun markNotPro()                                 // 有効な購入が無いと分かったとき
}
class BillingClient(
    private val api: BillingApi, private val secure: SecureStore, private val serverUrl: () -> String,
    private val purchases: suspend () -> PurchaseLookup,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val elapsedMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : BillingAuthorizer, ProVerifier {
    val pro: StateFlow<Boolean>          // サーバーが最後に返した pro。起動時は保存してあった値
}
```

- `BillingApi`: ヘッダーは `Content-Type: application/json` と `Accept: application/json`、verify と refresh には `X-Billing-Session`。端末識別子・Amazon 連携・Keepa のヘッダーを付けない。読み取りのタイムアウトは 30 秒(サーバーが Google へ問い合わせるため)。200 以外は `Http(path, status, code)`。`code` は本文の `error` が `invalid_purchase` / `purchase_not_found` / `invalid_environment` / `billing_unavailable` / `billing_unauthorized` / `billing_rate_limited` のどれかのときだけ入れ、それ以外は null。本文の `message` は読まない。JSON として読めない 200 も `Http(path, 200, null)`。
- 保存: キー `billing.credentials.v1.` + `serverUrl()`、値は JSON `{session, appAccountToken, accessToken?, refreshToken?, expiresAt, pro}`。読めない値は「保存なし」と同じに扱う。書き込みが false を返したら `BillingPending("保存エラー")` にして、`pro` を変えない。
- 診断文(`diagnostic`): 通信失敗は `"通信エラー " + kind`、HTTP は `"<path> HTTP <status>"` に、`code` があれば `" / <code>"`。
- 資格を触る処理(下の4つ)は1つの `Mutex` で直列にする。ディスクと Keystore は `io` で使う。例外は生成時の1回だけ: コンストラクタで保存値を同期で読み、`pro` の最初の値にする(起動直後から Pro の表示にするため。既存の `SettingsStore` も生成時に同じ読み方をしている)。

**`appAccountToken()`**: 保存済みならその値。無ければ `createSession()` を呼んで保存して返す。失敗は `BillingPending`。

**`synchronize(token)`**: セッションを用意 → `verifyGoogle`。
- 200: `accessToken` / `refreshToken` / `expiresAt` / `pro` を保存 → `pro` を更新 → `reply.pro` を返す。応答に `accessToken` が無いとき(非Pro)は `refreshToken` も保存しない(`markNotPro` と同じ形にして `pro = reply.pro`)。残すと、失効した利用者が API を呼ぶたびに refresh を送り、429・503 で無料の検索まで失敗する(実装時のレビューで判明、2026-12-10)。
- `Http` 400 で `code` が `invalid_purchase` か `purchase_not_found`: 資格のトークンを消して `pro = false`、false を返す(やり直さない)。
- `Http` 401: 保存を丸ごと消し(セッションも)、`pro = false` にして `BillingPending`。次の呼び出しは新しいセッションから始まる(保存が空なのに Pro 表示だけ残る食い違いを作らない)。
- それ以外(通信失敗、429、503、その他): 保存も `pro` も変えずに `BillingPending`。

**`markNotPro()`**: `accessToken` / `refreshToken` / `expiresAt` を消し、`pro = false`。`session` と `appAccountToken` は残す。この書き込みに失敗したときだけは、保存を丸ごと消して `pro = false` のままにする(古いトークンを残して次の起動で Pro に戻るより、非Pro 側へ倒す。例外は投げない)。

**`authorization(force)`**(上から順に)
1. 保存が無い、または `accessToken` も `refreshToken` も無い → 空の Map。通信もしない。`purchases` も呼ばない。
2. `!force` で `accessToken` があり、「`expiresAt > nowMs() + 30_000`」または「このプロセスで資格を受け取ってから `elapsedMs()` で 60 秒未満」→ `Authorization: Bearer <accessToken>` と `X-Billing-Session: <session>` の2つを返す。
3. `refreshToken` があれば `refresh`。
   - 200: 保存して `pro` を更新。`accessToken` があれば2つのヘッダー、無ければ空の Map(このとき `refreshToken` も保存しない。以後の呼び出しは手順 1 で通信せずに戻り、回復は起動・前面復帰・復元の Play 照会に任せる)。
   - `Http` 400 `purchase_not_found`: `markNotPro` と同じ処理をして 4 へ。
   - `Http` 401: 保存を丸ごと消し、`pro = false` にして 4 へ。
   - それ以外: 保存も `pro` も変えずに `BillingPending`。
4. `purchases()` を呼ぶ。`Found(token)` なら `synchronize(token)` と同じ処理を1回だけ行い、`accessToken` を得たら2つのヘッダー、得られなければ空の Map(ここでの失敗は投げずに空の Map)。それ以外は空の Map。

- [ ] **Step 1: 失敗するテストを書く**(`BillingApiTest`、MockWebServer)
  - `sessionPostsAndroidPlatform` — パス `/api/billing/session`、メソッド POST、本文 `{"platform":"android"}`、`X-Device-Id`・`Authorization`・`X-Billing-Session` が無い。
  - `verifySendsSessionHeaderAndToken` — パス `/api/billing/google/verify`、`X-Billing-Session: s1`、本文 `{"purchaseToken":"tok"}`。`expiresAt` が `1765300000000` の応答を `Long` で読める。`accessToken: null` を読める。
  - `refreshSendsRefreshToken` — パス `/api/billing/refresh`、本文 `{"refreshToken":"r1"}`。
  - `errorCodeIsAllowListed` — 429 `{"error":"billing_rate_limited","message":"X"}` → `Http("/api/billing/refresh", 429, "billing_rate_limited")`。503 `{"error":"something_else"}` → `code == null`。502 の HTML → `Http(…, 502, null)`。
  - `connectionFailureIsNetwork` — サーバーを止めて呼ぶ → `Network`。
- [ ] **Step 2: 失敗するテストを書く**(`BillingClientTest`。`nowMs`・`elapsedMs` は変数、`io = Dispatchers.Unconfined`、`purchases` は呼ばれた回数を数える関数)
  - `sessionCreationIsCoalesced` — `appAccountToken()` を同時に2回 → `/api/billing/session` は1回、2つの戻り値が同じ。
  - `synchronizeStoresGrantAndTurnsPro` — verify 200(`pro: true`)→ true、`pro.value == true`、要求は session と verify の2回。
  - `initialProComesFromStore` — 上の後、同じ `SecureStore` で作り直す → 通信なしで `pro.value == true`。
  - `freshAccessDoesNotFetch` — `expiresAt = now + 60_000` → `authorization(false)` は通信 0 回、Map は `Authorization` が `Bearer acc1`、`X-Billing-Session` が `s1` の2項目だけ。
  - `accessExpiringWithin30sIsRefreshed` — `expiresAt = now + 29_999`、資格を受け取ってから 61 秒経過 → refresh 1回。応答の `refreshToken` が保存され、次の refresh はその新しい値を送る。
  - `clockAheadDoesNotRefreshEveryCall` — 資格を受け取った直後に `nowMs` を1時間進め、`elapsedMs` は 10 秒 → 通信 0 回。`elapsedMs` を 61 秒にする → refresh 1回。(Review Focus 5)
  - `outageKeepsCredentialsAndPro` — `force = true` で 503 → `BillingPending`。保存は残り、`pro.value` は true のまま。429 でも同じ。
  - `revocationRemovesApiAccess` — refresh が `pro: false, accessToken: null, expiresAt: 0` → 空の Map、`pro.value == false`、refresh は1回。続けて `authorization(false)` を2回呼んでも通信は増えず、`purchases` も呼ばれない。
  - `unauthorizedRefreshStartsOver` — refresh 401 → 保存が消える → `purchases` が `Found("tok")` → session → verify 200 → 2つのヘッダー。
  - `purchaseNotFoundRequeriesPlayOnce` — refresh 400 `purchase_not_found` → `purchases` 1回 → verify も 400 `purchase_not_found` → 空の Map、`pro.value == false`、verify は1回だけ(繰り返さない)。
  - `purchaseNotFoundWithoutPlayPurchase` — refresh 400 `purchase_not_found`、`purchases` が `None` → 空の Map、verify 0 回。
  - `noCredentialsMeansNoNetworkAndNoPlayQuery` — 新品の状態で `authorization(false)` → 空の Map、要求 0 回、`purchases` 0 回。
  - `invalidPurchaseIsNotRetried` — verify 400 `invalid_purchase` → `synchronize` は false(例外でない)、`pro.value == false`。
  - `saveFailureIsPending` — `failWrites = true` で verify 200 → `BillingPending`、`pro.value == false`。
  - `errorsDoNotLeakSecrets` — verify 503 `{"error":"billing_unavailable","message":"SECRET-PURCHASE-DATA"}` を `synchronize("private-proof")` → `BillingPending`。`userMessage(true)` は `HTTP 503` と `billing_unavailable` を含み、`SECRET-PURCHASE-DATA` と `private-proof` を含まない。`userMessage(false)` は `HTTP` を含まない。
  - `markNotProKeepsSession` — `markNotPro()` の後、`appAccountToken()` は通信なしで同じ値、`authorization(false)` は空の Map。
  - `credentialsAreKeyedByServerUrl` — `serverUrl` を別の値に変える → 保存なしの扱い(空の Map、通信 0 回)。
  - `corruptStoreIsTreatedAsEmpty` — 保存値が `"{"` → 例外なし、`pro.value == false`。
- [ ] **Step 3: テストが失敗することを確かめる** — `./gradlew testDebugUnitTest --tests '*Billing*'`。
- [ ] **Step 4: 実装する** — 上の Interfaces と規則のとおり。`BillingMessages.PENDING_SYNC` はこのタスクで `P/billing/BillingMessages.kt` に置く(値は Task 4 の表)。
- [ ] **Step 5: テストが通ることを確かめる** — `./gradlew testDebugUnitTest assembleDebug lint -q`。
- [ ] **Step 6: コミット** — メッセージ「Android: 課金の通信と利用資格の保存を追加」。

---

### Task 4: 購入・復元・再確認の流れ

**Files:**
- Create: `P/billing/PlayBillingGateway.kt`、`P/billing/PurchaseCoordinator.kt`、`P/billing/TrialPeriodText.kt`、`T/billing/PurchaseCoordinatorTest.kt`、`T/billing/TrialPeriodTextTest.kt`、`T/store/EntitlementStoreTest.kt`、`T/fakes/FakeBillingGateway.kt`、`T/fakes/FakeProVerifier.kt`
- Modify: `P/billing/BillingMessages.kt`、`P/store/EntitlementStore.kt`、`T/ui/search/SearchViewModelTest.kt`(`unlimitedDoesNotCallQuotaEndpoint` のリフレクションを `EntitlementStore(initialServerPro = true)` に置き換える)
- 読む: `IOS/Store/EntitlementStore.swift`、`ios/tests/EntitlementRestoreTests.swift`

**Interfaces:**
- Consumes: `ProVerifier`・`BillingPending`・`PurchaseLookup`(Task 3)、`Analytics`(Task 1)、`KeyValueStore`(既存)
- Produces:

```kotlin
// P/billing/PlayBillingGateway.kt
data class ProProduct(val formattedPrice: String, val billingPeriodIso: String, val trialPeriodIso: String?,
                      internal val handle: Any? = null)       // handle は実装が持ち回る中身(Task 5)
sealed interface ProductLoad { data class Loaded(val product: ProProduct) : ProductLoad
                               data object NotFound : ProductLoad; data object Failed : ProductLoad }
sealed interface PurchaseOutcome { data class Purchased(val purchaseToken: String) : PurchaseOutcome
                                   data object Pending : PurchaseOutcome; data object Canceled : PurchaseOutcome
                                   data object AlreadyOwned : PurchaseOutcome; data object Failed : PurchaseOutcome }
fun interface PurchaseHost { fun activity(): Activity }
interface PlayBillingGateway {
    suspend fun loadProduct(): ProductLoad
    suspend fun queryPurchase(): PurchaseLookup
    suspend fun purchase(host: PurchaseHost, product: ProProduct, obfuscatedAccountId: String): PurchaseOutcome
    val purchaseUpdates: Flow<String>    // purchase() の外で届いた、購入済みの purchaseToken(承認待ちが完了したときなど)
}

// P/billing/PurchaseCoordinator.kt
class PurchaseCoordinator(
    private val verifier: ProVerifier, private val gateway: PlayBillingGateway, private val analytics: Analytics,
    private val scope: CoroutineScope, private val isDebug: Boolean,
    private val purchaseRetryDelaysMs: List<Long> = listOf(2_000, 5_000, 10_000),
    private val refreshRetryDelaysMs: List<Long> = listOf(3_000),
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    data class UiState(val product: ProProduct? = null, val isLoadingProduct: Boolean = false,
                       val purchaseInProgress: Boolean = false, val isPurchaseSyncPending: Boolean = false,
                       val restoreInProgress: Boolean = false, val restoreStatusMessage: String? = null,
                       val lastActionErrorMessage: String? = null)
    val uiState: StateFlow<UiState>
    fun start()                      // 1回だけ: purchaseUpdates の購読を始め、refresh() と loadProduct() を順に行う
    fun onForeground()               // scope で refresh() を呼ぶ
    suspend fun refresh()
    suspend fun loadProduct()
    suspend fun purchase(host: PurchaseHost): Boolean
    suspend fun restore(): Boolean
    fun clearActionError()
}

// P/store/EntitlementStore.kt(作り直す)
class EntitlementStore(initialServerPro: Boolean = false, private val prefs: KeyValueStore? = null,
                       private val isDebug: Boolean = false) {
    val isPro: StateFlow<Boolean>            // serverPro || (isDebug && debugForcePro)
    val debugForcePro: StateFlow<Boolean>
    fun setServerPro(value: Boolean)
    fun setDebugForcePro(value: Boolean)     // isDebug のときだけ効く。キー settings.debugForcePro に保存
}

fun trialPeriodText(iso: String?): String?   // P/billing/TrialPeriodText.kt
```

**文言(`BillingMessages`。iOS の文言で、ストア名だけ Google Play に直したもの)**

| 定数 | 文言 |
|---|---|
| `PENDING_SYNC` | `購入状態を確認しています。再購入は不要です。通信環境をご確認のうえ、しばらくしてから再度お試しください。` |
| `PENDING_NOTE` | `購入状態を確認しています。再購入は不要です。「購入を復元」から再確認できます。` |
| `PURCHASE_FAILED` | `購入を完了できませんでした。通信環境をご確認のうえ再度お試しください。` |
| `PURCHASE_AWAITING` | `購入は承認待ちです。完了後に自動で反映されます。` |
| `RESTORE_FAILED` | `復元を完了できませんでした。通信環境をご確認のうえ再度お試しください。` |
| `RESTORED` | `購入を復元しました。` |
| `RESTORE_NOT_ACTIVE` | `購入履歴を確認しましたが、現在有効なPro契約はありません。` |
| `RESTORE_NOT_FOUND` | `このGoogle Playアカウントに復元できる購入が見つかりませんでした。` |

**`trialPeriodText`**: `P{n}D` → `{n}日間`、`P{n}W` → `{n×7}日間`、`P{n}M` → `{n}か月間`、`P{n}Y` → `{n}年間`。それ以外・null・空は null。

**サーバー確認(内部の共通処理)** `verify(token, delays)`: `verifier.synchronize(token)` を呼び、`BillingPending` なら `delays` の各値だけ `pause` してやり直す(合計 `delays.size + 1` 回)。最後まで失敗したら最後の `BillingPending` を投げる。

**`refresh()`** — 進行中の `refresh` / `purchase` / `restore` があれば何もせず戻る。
- `Found(token)`: `verify(token, refreshRetryDelaysMs)`。成功 → `isPurchaseSyncPending = false`。`BillingPending` → `isPurchaseSyncPending = true`(Pro かどうかは変えない)。
- `None` / `PendingOnly`: `verifier.markNotPro()`、`isPurchaseSyncPending = false`。
- `Unavailable`: 何もしない。

**`purchase(host)`**
1. `product == null` なら false(何も呼ばない)。`purchaseInProgress = true`、メッセージ類を消す。終わりに必ず false へ戻す。
2. `verifier.appAccountToken()`。失敗 → `lastActionErrorMessage = PURCHASE_FAILED`、false(`gateway.purchase` を呼ばない)。
3. `gateway.purchase(host, product, token)` の結果:
   - `Purchased(t)`: `verify(t, purchaseRetryDelaysMs)`。true → `isPurchaseSyncPending = false`、`analytics.capture(ProPurchased)`、true。false → `isPurchaseSyncPending = true`、`lastActionErrorMessage = PENDING_SYNC`、false。`BillingPending` → `isPurchaseSyncPending = true`、`lastActionErrorMessage = e.userMessage(isDebug)`、false。
   - `Pending`: `lastActionErrorMessage = PURCHASE_AWAITING`、false。
   - `Canceled`: 何も出さず false。
   - `AlreadyOwned`: 下の `restore` の 2 以降と同じ処理をして、その結果を返す。
   - `Failed`: `lastActionErrorMessage = PURCHASE_FAILED`、false。

**`restore()`**
1. `restoreInProgress` が真なら即 false。真にして、メッセージ類を消す。終わりに必ず false へ戻す。
2. `gateway.queryPurchase()`:
   - `Unavailable`: `lastActionErrorMessage = RESTORE_FAILED`、false。
   - `None` / `PendingOnly`: `verifier.markNotPro()`、`restoreStatusMessage = RESTORE_NOT_FOUND`、false。
   - `Found(t)`: `verify(t, refreshRetryDelaysMs)`。true → `isPurchaseSyncPending = false`、`restoreStatusMessage = RESTORED`、true。false → `isPurchaseSyncPending = false`、`restoreStatusMessage = RESTORE_NOT_ACTIVE`、false。`BillingPending` → `isPurchaseSyncPending = true`、`lastActionErrorMessage = e.userMessage(isDebug)`、false。

**`purchaseUpdates`**: 届いた token を `verify(token, purchaseRetryDelaysMs)` にかけ、結果に応じて `isPurchaseSyncPending` を更新する。`ProPurchased` は送らない。

**`loadProduct()`**: `isLoadingProduct` を立てて `gateway.loadProduct()`。`Loaded` → `product` に入れる。`NotFound` / `Failed` → `product = null`。

- [ ] **Step 1: 失敗するテストを書く**(`PurchaseCoordinatorTest`。`FakeBillingGateway` は各メソッドの戻り値を差し替えられ、呼ばれた回数と渡された `obfuscatedAccountId` を覚える。`FakeProVerifier` は `synchronize` の結果を順番に返せる。`pause` は待たずに回数だけ数える)
  - `refreshVerifiesActivePurchase` — `Found("t")`、synchronize true → `isPurchaseSyncPending == false`、synchronize 1回、`markNotPro` 0 回。
  - `refreshRetriesOnceThenStaysPending` — `BillingPending` が続く → synchronize 2回、`isPurchaseSyncPending == true`、`markNotPro` 0 回。
  - `refreshWithoutPurchaseDropsPro` — `None` → `markNotPro` 1回。`PendingOnly` でも1回。
  - `refreshWhenPlayUnavailableChangesNothing` — `Unavailable` → synchronize 0 回、`markNotPro` 0 回。(Review Focus 1)
  - `purchaseWithoutProductDoesNothing` — false、`appAccountToken` 0 回。
  - `purchaseSuccessTurnsProAndReportsOnce` — `Purchased("t")`、true → true、`pro_purchased` が1件、`gateway.purchase` に渡った `obfuscatedAccountId` が `appAccountToken()` の値。
  - `purchaseRetriesSameTokenThenSucceeds` — `BillingPending` 2回の後 true → true、synchronize は3回ともに `"t"`、`pause` は `2000`、`5000` の順。(Review Focus 2)
  - `purchaseStaysPendingAfterAllRetries` — `BillingPending` が続く → synchronize 4回、false、`isPurchaseSyncPending == true`、`lastActionErrorMessage` が `PENDING_SYNC` で始まる、`pro_purchased` 0 件。(Review Focus 2)
  - `purchaseServerSaysNotPro` — synchronize false → false、`isPurchaseSyncPending == true`、`lastActionErrorMessage == PENDING_SYNC`。
  - `purchaseCanceledShowsNothing` — false、`lastActionErrorMessage == null`。
  - `purchaseAwaitingApproval` — `Pending` → `PURCHASE_AWAITING`、synchronize 0 回。
  - `purchaseFailsWhenSessionCannotBeCreated` — `appAccountToken` が `BillingPending` → `PURCHASE_FAILED`、`gateway.purchase` 0 回。
  - `alreadyOwnedRunsRestore` — `AlreadyOwned`、`queryPurchase` が `Found("t")`、true → true、`restoreStatusMessage == RESTORED`。
  - `restoreNotFound` — `None` → false、`RESTORE_NOT_FOUND`、synchronize 0 回、`restoreInProgress == false`。
  - `restorePlayUnavailable` — `Unavailable` → false、`lastActionErrorMessage == RESTORE_FAILED`、`markNotPro` 0 回。
  - `restoreServerOutageKeepsPending` — `Found`、`BillingPending` が続く → false、`isPurchaseSyncPending == true`、`lastActionErrorMessage != null`。
  - `restoreExpired` — `Found`、false → false、`RESTORE_NOT_ACTIVE`、`isPurchaseSyncPending == false`。
  - `restoreActive` — `Found`、true → true、`RESTORED`。
  - `restoreIsNotReentrant` — 1回目を途中で止めたまま2回目を呼ぶ → 2回目は即 false、`queryPurchase` は1回。
  - `purchaseUpdateIsVerifiedWithoutAnalytics` — `purchaseUpdates` に `"t2"` → synchronize `"t2"`、`pro_purchased` 0 件。
  - `loadProductStates` — `Loaded(p)` → `product == p`。`Failed` → null、`isLoadingProduct == false`。
- [ ] **Step 2: 失敗するテストを書く**(`TrialPeriodTextTest`、`EntitlementStoreTest`)
  - `trialPeriods` — `P7D` → `7日間`、`P1W` → `7日間`、`P2W` → `14日間`、`P3D` → `3日間`、`P1M` → `1か月間`、`P1Y` → `1年間`、`PT5M`・`""`・`null`・`P1W2D` → null。
  - `proFollowsServer` — 既定 false。`setServerPro(true)` → true。`EntitlementStore(initialServerPro = true)` は最初から true。
  - `debugForceProOnlyInDebug` — `isDebug = true` で `setDebugForcePro(true)` → `isPro == true`、`prefs` に保存され、作り直しても true。`isDebug = false` では `prefs` に true が入っていても false、`setDebugForcePro(true)` も効かない。
- [ ] **Step 3: テストが失敗することを確かめる** — `./gradlew testDebugUnitTest --tests '*PurchaseCoordinator*' --tests '*TrialPeriod*' --tests '*EntitlementStore*'`。
- [ ] **Step 4: 実装する** — 上の Interfaces と規則のとおり。`AppContainer` はまだ触らない(`EntitlementStore()` の呼び出しは既定の引数でそのまま通る)。
- [ ] **Step 5: テストが通ることを確かめる** — `./gradlew testDebugUnitTest assembleDebug lint -q`(既存の `SearchViewModelTest` も通ること)。
- [ ] **Step 6: コミット** — メッセージ「Android: 購入・復元・購入状態の再確認の流れを追加」。

---

### Task 5: Play Billing の実装と配線、偽の課金

**Files:**
- Create: `P/billing/GooglePlayBillingGateway.kt`、`P/billing/OfferSelection.kt`、`P/billing/DebugFakeBillingGateway.kt`、`T/billing/OfferSelectionTest.kt`、`T/billing/DebugFakeBillingGatewayTest.kt`
- Modify: `libs.versions.toml`、`build.gradle.kts`、`P/AppContainer.kt`、`P/MainActivity.kt`、`P/ui/RootScreen.kt`、`FS`

**Interfaces:**
- Consumes: Task 3・4 の型すべて、`isLocalDebugServer`(既存)
- Produces:

```kotlin
// P/billing/OfferSelection.kt(SDK の型を使わない)
data class PhaseSnapshot(val formattedPrice: String, val priceAmountMicros: Long, val billingPeriod: String)
data class OfferSnapshot(val offerToken: String, val offerId: String?, val phases: List<PhaseSnapshot>)
data class SelectedOffer(val offerToken: String, val formattedPrice: String, val billingPeriodIso: String,
                         val trialPeriodIso: String?)
fun selectOffer(offers: List<OfferSnapshot>): SelectedOffer?

class GooglePlayBillingGateway(context: Context, private val productId: String = PRO_PRODUCT_ID) : PlayBillingGateway
const val PRO_PRODUCT_ID = "jp.sellira.sellerlens.pro.monthly"

enum class FakeBillingMode { TRIAL, NO_TRIAL, UNAVAILABLE, PENDING, CANCEL }
class DebugFakeBillingGateway(private val mode: FakeBillingMode) : PlayBillingGateway
```

- `AppContainer` に `billingApi`、`billingGateway`、`billing`(`purchases = billingGateway::queryPurchase`)、`entitlements`(`EntitlementStore(initialServerPro = billing.pro.value, prefs, BuildConfig.DEBUG)`)、`purchases`(`PurchaseCoordinator`)を足し、`ApiClient` に `authorizer = billing` を渡す。`appScope` で `billing.pro` を集めて `entitlements.setServerPro(it)` を呼ぶ。`purchases.start()` は `RootScreen` の `LaunchedEffect(Unit)` から。`MainActivity.onStart()` で `container.purchases.onForeground()`。

**`selectOffer`**: 価格のある段階(`priceAmountMicros > 0`)を1つも持たない特典は除く。残りのうち、無料の段階(`priceAmountMicros == 0`)を持つ特典があればその最初のもの、無ければ `offerId == null`(基本プラン)、それも無ければ最初のもの。`formattedPrice` と `billingPeriodIso` は「価格のある最後の段階」から、`trialPeriodIso` は「無料の最初の段階」の `billingPeriod`(無ければ null)。一覧が空なら null。

**`GooglePlayBillingGateway`(Billing 9.2.1 の形)**
- `BillingClient.newBuilder(context).setListener(listener).enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()).enableAutoServiceReconnection().build()`。1つだけ作って使い回す。`onBillingServiceDisconnected` から `startConnection` を呼ばない。
- 各操作の前に接続を確かめる(未接続なら `startConnection` して結果を待つ)。接続できない・応答コードが OK 以外 → `loadProduct` は `Failed`、`queryPurchase` は `Unavailable`、`purchase` は `Failed`。例外もすべて同じ扱いにして、外へ投げない。
- `loadProduct`: `ProductType.SUBS` で `queryProductDetails`(ktx)。一覧が空 → `NotFound`。`subscriptionOfferDetails` を `OfferSnapshot` に写して `selectOffer`。null → `NotFound`。`ProProduct.handle` に `ProductDetails` と `offerToken` の組を入れる。
- `queryPurchase`: `QueryPurchasesParams`(`SUBS`)で `queryPurchasesAsync`(ktx)。商品 ID が `productId` の購入のうち、`purchaseState == PURCHASED` があれば `Found(purchaseToken)`、無くて `PENDING` があれば `PendingOnly`、どちらも無ければ `None`。商品 ID は `getProductsList()` から読む。
- `purchase`: `BillingFlowParams` に `setProductDetailsParamsList`(`setProductDetails` + `setOfferToken`)と `setObfuscatedAccountId` を入れ、メインスレッドで `launchBillingFlow(host.activity(), params)`。`handle` が自分の型でなければ `Failed`。戻りの応答コードが `ITEM_ALREADY_OWNED` → `AlreadyOwned`、`USER_CANCELED` → `Canceled`、OK 以外 → `Failed`。OK なら `PurchasesUpdatedListener` の結果を待つ: OK で `PURCHASED` → `Purchased(token)`、OK で `PENDING` → `Pending`、`USER_CANCELED` → `Canceled`、`ITEM_ALREADY_OWNED` → `AlreadyOwned`、ほか → `Failed`。
- `purchase` が待っていないときに `PurchasesUpdatedListener` へ届いた `PURCHASED` は `purchaseUpdates` に流す。
- `acknowledgePurchase` を呼ばない。purchaseToken をログに出さない。

**`DebugFakeBillingGateway`**(偽サーバー相手の画面確認用。`BuildConfig.DEBUG` でしか作られない)

| モード | `loadProduct` | `purchase` | `queryPurchase` |
|---|---|---|---|
| `TRIAL` | `¥1,980` / `P1M` / 体験 `P1W` | `Purchased("fake-token-1")`。以後は「購入あり」 | 購入前 `None`、購入後 `Found("fake-token-1")` |
| `NO_TRIAL` | `¥1,980` / `P1M` / 体験なし | 同上 | 同上 |
| `UNAVAILABLE` | `Failed` | `Failed` | `Unavailable` |
| `PENDING` | `TRIAL` と同じ | `Pending` | `PendingOnly` |
| `CANCEL` | `TRIAL` と同じ | `Canceled` | `None` |

「購入あり」はプロセスのメモリにだけ持つ(再起動すると購入前に戻る)。ここに書いた `¥1,980` は偽物の表示用で、本物の価格の埋め込みではない。

**どの実装を使うか(`AppContainer`)**: `BuildConfig.DEBUG` で、保存されたサーバー URL が `isLocalDebugServer` を満たし、デバッグ用の設定 `debug.fakeBilling`(`prefs` の String)が `FakeBillingMode` の名前のどれかなら `DebugFakeBillingGateway`。それ以外は `GooglePlayBillingGateway`。`MainActivity` のデバッグ用の処理に2つ足す: 起動 extra `debugFakeBilling`(`trial` / `notrial` / `unavailable` / `pending` / `cancel` / `off`)を `debug.fakeBilling` に保存する(`prefs` は `AppContainer` の中にしか無いので、`AppContainer` に保存用の関数を1つ足す。次の起動から効く)、`debugForcePro`(boolean)を `entitlements.setDebugForcePro` に渡す。

**偽サーバー(`FS`)に足すもの**
- `POST /api/billing/session` → `{"session":"fake-session","appAccountToken":"00000000-0000-4000-8000-000000000001"}`。
- `POST /api/billing/google/verify` と `POST /api/billing/refresh` → 状態 `billing` に従う。`ok`: `{"pro":true,"pending":false,"provisional":false,"expiresAt":<今+15分のミリ秒>,"accessToken":"fake-access-<連番>","refreshToken":"fake-refresh-<連番>"}`。`expired`: `{"pro":false,…,"expiresAt":0,"accessToken":null,"refreshToken":"fake-refresh-<連番>"}`。`429` / `503` / `401` / `notfound`: 設計書 6.5 の状態コードと `error`(`billing_rate_limited` / `billing_unavailable` / `billing_unauthorized` / `purchase_not_found`)。`X-Billing-Session` が無ければ 401。
- `GET /debug/billing?mode=ok|expired|429|503|401|notfound`、`GET /debug/billing?fail_next=N`(次の N 回だけ 503)。
- 課金以外の経路: `Authorization` が付いていて、最後に発行した `accessToken` と違えば 401 `billing_unauthorized`(本物のサーバーと同じ)。一致すれば Pro として扱い、`/api/search` と `/api/graph-data` は `quota` を付けず、`/api/quota` は `{"unlimited":true,"reason":"pro"}`。
- 受けた要求は、メソッドとパスと「`Authorization` の有無」だけを出力する(値は出さない)。

- [ ] **Step 1: 失敗するテストを書く**(`OfferSelectionTest`、`DebugFakeBillingGatewayTest`)
  - `prefersOfferWithFreePhase` — 基本プラン `[¥1,980/P1M]` と特典 `[¥0/P1W, ¥1,980/P1M]` → 特典の `offerToken`、価格 `¥1,980`、周期 `P1M`、体験 `P1W`。
  - `fallsBackToBasePlan` — 基本プランだけ → 体験 null。割引だけの特典(無料の段階なし)と基本プラン → 基本プラン。
  - `emptyOffersIsNull` / `offerWithoutPaidPhaseIsIgnored` — 空 → null。無料の段階しか無い特典だけ → null。
  - `fakeModes` — 上の表の5行(`TRIAL` は購入前後の `queryPurchase` の変化も)。
- [ ] **Step 2: テストが失敗することを確かめる** — `./gradlew testDebugUnitTest --tests '*OfferSelection*' --tests '*DebugFakeBilling*'`。
- [ ] **Step 3: 実装する** — 依存 `billing-ktx`、3ファイル、`AppContainer` と `MainActivity` と `RootScreen` の配線、偽サーバー。
- [ ] **Step 4: テストが通ることを確かめる** — `./gradlew testDebugUnitTest assembleDebug lint -q`。
- [ ] **Step 5: 偽サーバーを curl で確かめる** — session → verify → refresh が 200、`/debug/billing?mode=429` の後の refresh が 429 で `error` が `billing_rate_limited`、でたらめな `Authorization` を付けた `GET /api/quota` が 401、正しい値なら `unlimited`。結果を報告に書く。
- [ ] **Step 6: エミュレータで確かめる** — (a) `debugFakeBilling` を付けずに起動(`debugServerUrl` は付ける): 落ちない。偽サーバーに `/api/billing/` への要求が来ない(Play が無い・購入が無い端末は通信しない)。手入力の検索が今までどおり成功し、要求に `Authorization` が付いていない。(b) `--es debugFakeBilling trial` で起動 → もう一度起動: 落ちない、検索が成功する。logcat に `FATAL` が無いこと。マージ後のマニフェスト(`app/build/intermediates/merged_manifests/debug/…/AndroidManifest.xml`)に `com.android.vending.BILLING` があること。
- [ ] **Step 7: コミット** — メッセージ「Android: Play Billing の実装とアプリへの組み込み、偽の課金(デバッグ)を追加」。

---

### Task 6: ペイウォール、設定のプラン区画、Pro への導線

**Files:**
- Create: `P/store/PaywallController.kt`、`P/ui/paywall/PaywallScreen.kt`、`P/ui/paywall/PaywallCopy.kt`、`P/ui/settings/PlanSection.kt`、`T/store/PaywallControllerTest.kt`、`T/ui/paywall/PaywallCopyTest.kt`
- Modify: `P/AppContainer.kt`、`P/ui/RootScreen.kt`、`P/ui/search/SearchViewModel.kt`、`P/ui/search/SearchTab.kt`、`P/ui/search/QuotaExhaustedOverlay.kt`(呼び出し側だけ)、`P/ui/settings/SettingsTab.kt`、`P/ui/settings/SupportLinks.kt`、`res/values/strings.xml`、`T/ui/search/SearchViewModelTest.kt`、`README.md`
- 読む: `IOS/Views/PaywallView.swift`、`IOS/Views/QuotaPaywallOverlay.swift`、`IOS/Views/SettingsView.swift` 268〜308 行、`IOS/Views/SearchTabView.swift` 366〜376 行と 579〜594 行と 648〜660 行

**Interfaces:**
- Consumes: `PurchaseCoordinator`・`ProProduct`・`trialPeriodText`・`BillingMessages`(Task 4)、`EntitlementStore`、`Analytics`・`PaywallTrigger`(Task 1)、`ReviewPromptController`(Task 2)、`QuotaAction`(既存)、`ScanQuotaStore.State.baseDailyUnitsToday`(既存)
- Produces:

```kotlin
class PaywallController(private val analytics: Analytics, private val review: ReviewPromptController) {
    val trigger: StateFlow<AnalyticsEvent.PaywallTrigger?>
    fun show(trigger: AnalyticsEvent.PaywallTrigger)   // review.recordNegativeEvent() → analytics.capture(PaywallShown(trigger)) → 表示
    fun dismiss()
}
object PaywallCopy {
    fun benefits(baseDailyUnits: Int): List<String>
    fun periodUnit(billingPeriodIso: String): String?          // P1M → 月、P1Y → 年、P1W → 週、ほかは null
    fun priceText(product: ProProduct): String                  // 「¥1,980 / 月」。単位が null なら価格だけ
    fun purchaseButtonTitle(product: ProProduct?): String       // 「Proを始める　¥1,980 / 月」。null なら「Proを始める」
    fun trialLine(product: ProProduct?): String?                // 「7日間無料でご利用できます。」
    fun trialNote(product: ProProduct?): String?
    fun renewalNote(product: ProProduct?): String
}
```

- `AppContainer.paywall = PaywallController(analytics, review)`。`SearchViewModel` のコンストラクタに `paywall: PaywallController` を足す。

**文言(`PaywallCopy` と `strings.xml`)**

| 場所 | 文言 |
|---|---|
| 上部のバー | 題 `Pro`、左のボタン `閉じる` |
| 見出し | `セラーレンズ Pro` / `すべての機能を制限なく、広告なしで。` |
| 特典(8行、この順) | `スキャン・検索が無制限(無料は1日{baseDailyUnits}回まで)` / `OCR(ISBN/JAN文字認識)スキャンが無制限` / `Keepa価格推移グラフが無制限` / `オファー一覧(送料込・最安順)をフル表示` / `Amazon出品制限警告の表示(Amazon連携時)` / `アプリから出品登録(Amazon連携時)` / `広告なし` / `仕入れリスト・利益アラートが使い放題` |
| 購入ボタン1行目 | `Proを始める　{価格} / {単位}`(「始める」の後ろは全角の空白) |
| 購入ボタン2行目(体験があるとき) | `{体験の期間}無料でご利用できます。` |
| 体験の注記(体験があるとき) | `{体験の期間}の無料体験中はいつでもキャンセルでき、料金は発生しません。無料体験が終わると {価格} / {単位} が自動で請求されます。` |
| 確認待ちの注記 | `BillingMessages.PENDING_NOTE` |
| 復元 | `購入を復元` |
| 自動更新の注記(商品あり) | `サブスクリプションは、解約するまで {価格} / {単位} で自動的に更新されます。解約は Google Play の「お支払いと定期購入」→「定期購入」からいつでも行えます。` |
| 自動更新の注記(商品なし) | `サブスクリプションは、解約するまで自動的に更新されます。解約は Google Play の「お支払いと定期購入」→「定期購入」からいつでも行えます。` |
| リンク | `プライバシーポリシー` → `https://sellira.jp/privacy/`(`openInBrowser`) |
| 商品が読めないとき | `※ 商品情報を読み込めませんでした。ネットワーク接続と Google Play の状態をご確認ください。` / 読み込み中 `読み込み中…` / ボタン `再読み込み` |
| エラーのダイアログ | 題 `エラー`、本文は `lastActionErrorMessage`、ボタン `OK`(押したら `clearActionError()`) |

**ペイウォールの画面**: `RootScreen` が `paywall.trigger` を見て、null でなければ画面全体を覆う `Dialog`(`usePlatformDefaultWidth = false`、戻る操作で閉じる)として出す。中身は縦スクロール。上から、見出し → 特典の枠 → 購入ボタン → 体験の注記 → 確認待ちの注記 → 復元 → 自動更新の注記 → リンク → 商品が読めないときの区画。請求額(購入ボタン1行目)をいちばん目立たせ、無料体験はそれより小さく書く。購入ボタンは `purchaseInProgress`(このときは進行表示だけ)・`product == null`・`isPurchaseSyncPending` のどれかで無効。購入か復元が true を返したら閉じる。表示のたび、`product == null` で読み込み中でなければ `loadProduct()`。幅 320dp・文字の大きさ 1.3 倍でも、購入ボタンの1行目が切れない(縮めるか折り返す)。

**導線**

| 場面 | 動き |
|---|---|
| 無料枠切れの表示(`QuotaExhaustedOverlay`) | `actions` の先頭に、題 `Proにアップグレード`・副題 `スキャン・OCR・グラフすべて無制限`・星のアイコン・強調あり のボタン。押すと `paywall.show(SCAN_QUOTA_OVERLAY)` |
| OCR 上限のダイアログ | 確認ボタン `アップグレード` → ダイアログを閉じて `paywall.show(OCR_LIMIT_ALERT)`。取り消しボタン `閉じる` |
| 無料枠が切れた状態での検索(`attemptSearch`) | 既存の取り直し(`refreshQuotaIfExhausted`)に加えて、`review.recordNegativeEvent()` → `analytics.capture(QuotaExhausted)` → `paywall.show(SEARCH_QUOTA_GUARD)` |
| 設定の「Proにアップグレード」 | `paywall.show(SETTINGS_UPGRADE_BUTTON)` |
| ペイウォール表示中 | 検索タブのカメラを止める(スキャナーを動かす条件に `paywall.trigger == null` を足す) |

**設定のプラン区画**(`PlanSection`。設定画面のいちばん上。区画の題 `プラン`)

| 順 | 行 | 条件 | 動き |
|---|---|---|---|
| 1 | `現在のプラン` — 右に `Pro`(緑、チェックの印)または `無料` | 常に | なし |
| 2 | `Proにアップグレード` | 非Pro | ペイウォール |
| 3 | `BillingMessages.PENDING_NOTE`(小さい字) | `isPurchaseSyncPending` | なし |
| 4 | `購入を復元`(復元中は `購入を確認中…` と進行表示、押せない) | 常に | `purchases.restore()` |
| 5 | `restoreStatusMessage`(小さい字) | null でない | なし |
| 6 | `lastActionErrorMessage`(小さい字) | null でない | なし |
| 7 | `定期購入を管理` | Pro | `SupportLinks.MANAGE_SUBSCRIPTION_URL` を `Intent(ACTION_VIEW)` で開く(開けなければ何もしない) |

`MANAGE_SUBSCRIPTION_URL` = `https://play.google.com/store/account/subscriptions?sku=jp.sellira.sellerlens.pro.monthly&package=jp.sellira.sellerlens`。

- [ ] **Step 1: 失敗するテストを書く**(`PaywallCopyTest`。`p = ProProduct("¥1,980", "P1M", "P1W")`、`q = ProProduct("¥1,980", "P1M", null)`)
  - `benefitsUseServerLimit` — `benefits(5)` は8行で、1行目が `スキャン・検索が無制限(無料は1日5回まで)`、7行目が `広告なし`。
  - `buttonTitle` — `p` → `Proを始める　¥1,980 / 月`、null → `Proを始める`、周期 `P3M` → `Proを始める　¥1,980`。
  - `trialTexts` — `trialLine(p) == "7日間無料でご利用できます。"`、`trialNote(p)` が上の表の文に `7日間` と `¥1,980 / 月` を入れたものと一致、`trialLine(q)` と `trialNote(q)` と `trialLine(null)` は null。
  - `renewalNotes` — `p` と null それぞれ、上の表の文と一致。
  - `noAppleWords` — `PaywallCopy` と `BillingMessages` が返す文字列のどれにも `App Store`・`Apple`・`StoreKit`・`iPhone` が無い。
- [ ] **Step 2: 失敗するテストを書く**(`PaywallControllerTest`、`SearchViewModelTest`)
  - `showRecordsNegativeEventAndAnalytics` — `show(OCR_LIMIT_ALERT)` → `trigger.value == OCR_LIMIT_ALERT`、`paywall_shown` が1件で `trigger` が `ocr_limit_alert`、直後の `review.consumeEligibility()` が false(対象になる状態を仕込んでおく)。`dismiss()` → null。
  - `searchWhileExhaustedOpensPaywall` — 無料枠 0 で手入力の検索 → 記録が `quota_exhausted`、`paywall_shown`(`search_quota_guard`)の順、`paywall.trigger.value == SEARCH_QUOTA_GUARD`、`/api/search` への要求は 0 回。
  - `proNeverSeesQuotaPaywall` — `EntitlementStore(initialServerPro = true)` で無料枠 0 → 検索が行われ、`paywall_shown` 0 件。
- [ ] **Step 3: テストが失敗することを確かめる** — `./gradlew testDebugUnitTest --tests '*Paywall*' --tests '*SearchViewModelTest*'`。
- [ ] **Step 4: 実装する** — 上の表のとおり。
- [ ] **Step 5: テストが通ることを確かめる** — `./gradlew testDebugUnitTest assembleDebug lint -q`。
- [ ] **Step 6: エミュレータで確かめる**(偽サーバー + 偽の課金。スクリーンショットを報告用フォルダに保存し、報告に一覧を書く)
  1. `debugFakeBilling trial`: 設定 →「Proにアップグレード」→ ペイウォール(価格・体験の2行・注記・リンク)。
  2. 購入 → ペイウォールが閉じ、プラン区画が `Pro`、「定期購入を管理」が出る。偽サーバーに session と verify が1回ずつ。続く検索の要求に `Authorization` が付く。
  3. アプリを終了して起動し直す → 起動直後から `Pro`(保存した資格)。偽の課金は購入前に戻るので、前面復帰の再確認で `無料` に戻ることも確かめる。
  4. `notrial`: 体験の行と注記が無い。`unavailable`: 「商品情報を読み込めませんでした」と「再読み込み」、購入ボタンは無効。`cancel`: 何も出ない。`pending`: エラーのダイアログに `購入は承認待ちです。…`。
  5. `/debug/billing?mode=503` にして購入 → エラーのダイアログ(`購入状態を確認しています。…`)、確認待ちの注記、購入ボタン無効、プランは `無料` のまま。`mode=ok` に戻して「購入を復元」→ `Pro`、`購入を復元しました。`。
  6. 無料枠を 0 にして(`9990000000001` を検索)カメラ上の「Proにアップグレード」→ ペイウォール。OCR を6回目に使って「アップグレード」→ ペイウォール。
  7. 幅 320dp(`wm size 720x1600`、`wm density 360`)と文字 1.3 倍で、ペイウォールとプラン区画の文字が切れない。戻る操作でペイウォールが閉じる。確認後、画面と文字を元に戻す。
- [ ] **Step 7: コミット** — README の実装履歴に1行。メッセージ「Android: ペイウォールと設定のプラン区画、Pro への導線を追加」。

---

### Task 7: 広告設定、自社広告、枠の配置

**Files:**
- Create: `P/ads/AdsConfigStore.kt`、`P/ui/ads/AdSlotView.kt`、`P/ui/ads/CustomAdBanner.kt`、`T/ads/AdsConfigStoreTest.kt`
- Modify: `P/AppContainer.kt`、`P/ui/RootScreen.kt`、`P/ui/search/SearchTab.kt`、`P/ui/products/ProductsTab.kt`、`P/ui/purchase/PurchaseTab.kt`、`P/ui/settings/SettingsTab.kt`、`FS`、`README.md`
- 読む: `IOS/Store/AdsConfigStore.swift`、`IOS/Views/AdSlotView.swift`、`IOS/Models/AdModels.swift`、`IOS/Views/RootTabView.swift` 18〜40 行

**Interfaces:**
- Consumes: `ApiClient.fetchAds()`・`sendAdEvent(slot, adId, kind)`・`AdsResponse`・`AdSlot`・`CustomAdSlot`(既存)、`apiJson`、`KeyValueStore`、`EntitlementStore.isPro`、`openInBrowser`
- Produces:

```kotlin
class AdsConfigStore(private val fetch: suspend () -> AdsResponse,
                     private val sendEvent: suspend (slot: String, adId: String, kind: String) -> Unit,
                     private val prefs: KeyValueStore, private val scope: CoroutineScope) {
    val slots: StateFlow<Map<String, AdSlot>>          // null の枠を除いたもの
    val affiliates: StateFlow<Map<String, String>>
    fun start()                                        // 1回だけ: 保存してある設定を即反映 → 裏で取得
    suspend fun refresh()
    fun reportImpression(slotId: String, adId: String) // 同じ adId は1プロセスで1回だけ送る
    fun reportClick(slotId: String, adId: String)      // 毎回送る
    companion object {
        const val ENABLED = true                       // 全広告の元栓(iOS の AdsConfig.enabled)
        fun visibleSlot(slots: Map<String, AdSlot>, slotId: String, isPro: Boolean): AdSlot?
        fun isRenderable(custom: CustomAdSlot): Boolean   // imageUrl が http か https の絶対 URL
    }
}
@Composable fun AdSlotView(slotId: String, container: AppContainer, modifier: Modifier = Modifier, fixedHeight: Dp? = null)
```

- 保存キー `ads.configCache`(`AdsResponse` を JSON にした文字列)。取得に成功したら置き換えて保存。失敗(通信、未知の `type` を含む読み取り失敗)なら、反映済みの内容をそのまま保つ(保存が無ければ空)。
- `visibleSlot`: `ENABLED` で、`slots[slotId]` があり、`!isPro` のときだけその枠。サーバーの `audience` は見ない。
- イベントの送信は投げっぱなし(失敗は無視、再送なし)。AdMob の枠では送らない。
- `AdSlotView`: `visibleSlot` が null なら何も置かない(高さ 0)。`Custom` で `isRenderable` なら `CustomAdBanner`、そうでなければ何も置かない。`AdMob` はこのタスクでは何も置かない(Task 8 が足す)。
- `CustomAdBanner`: Coil の画像。高さは `fixedHeight ?: custom.height.dp`。幅は `fit == NATIVE` なら `custom.width.dp` で中央寄せ、`FILL` なら幅いっぱい。画像は縦横比を保って収める。読み込み中・失敗時は透明のまま高さを保つ。表示されたら `reportImpression`、押したら `reportClick` の後、`linkUrl` が http / https の URL なら `openInBrowser`。
- `AppContainer.adsConfig = AdsConfigStore(apiClient::fetchAds, apiClient::sendAdEvent, prefs, appScope)`。`RootScreen` の `LaunchedEffect(Unit)` で `adsConfig.start()`。

**枠の配置**

| 枠 | 置き場所 | `fixedHeight` |
|---|---|---|
| `search_ad` | 検索タブ。縦スクロールの外、画面のいちばん下(タブバーの上)。キーボード表示中(`WindowInsets.ime` の下端が 0 より大きい)は置かない | なし |
| `products_bottom` | 履歴タブのいちばん下(一覧・商品詳細・複数選択のどれでも) | 50dp |
| `purchase_bottom` | 仕入れタブのいちばん下(中身は今の仮の表示のまま、縦に並べる) | 50dp |
| `settings_bottom` | 設定タブの**いちばん上**(題とプラン区画より上、スクロールの外)。下位画面(リンクボタン設定)では出さない | 50dp |

**偽サーバー(`FS`)**: `GET /api/ads`(`platform=android` のときだけ下の内容、それ以外は空の設定)。状態 `ads`: `custom`(既定。4枠とも `{"type":"custom","id":"fake-<枠名>","imageUrl":"http://10.0.2.2:8787/img/test.png","linkUrl":"https://sellira.jp/","width":320,"height":50,"fit":"fill","audience":"all"}`、`rewarded_scan` は null)、`empty`(`slots: {}`)、`unknown`(1枠の `type` が `video`)、`badimage`(`imageUrl` が `not a url`)。`GET /debug/ads?mode=…` で切り替え。`POST /api/ads/event` は本文の `slot`・`adId`・`kind` を出力して `{}`。

- [ ] **Step 1: 失敗するテストを書く**(`AdsConfigStoreTest`。`fetch` と `sendEvent` は記録する関数、`InMemoryKeyValueStore`)
  - `cacheIsAppliedBeforeNetwork` — 保存済みの設定がある状態で `start()` → `fetch` が終わる前に `slots` に反映されている。
  - `refreshReplacesAndSaves` — 取得成功 → `slots` が置き換わり、`ads.configCache` が更新され、作り直した Store が通信なしで同じ内容を持つ。
  - `fetchFailureKeepsCache` — `fetch` が例外 → 反映済みの内容のまま。保存が無いときは空。(Review Focus 3)
  - `nullSlotsAreDropped` — `{"search_ad": null, "products_bottom": {…custom…}}` → `slots` のキーは `products_bottom` だけ。
  - `emptySlotsMeansNoAds` — `slots: {}` → `visibleSlot(…, "search_ad", false) == null`。(Review Focus 3)
  - `proSeesNoSlot` — 枠があっても `isPro = true` なら null。`audience` が `all` でも同じ。
  - `impressionIsSentOncePerAdId` — 同じ `adId` で3回 → 送信1回。別の `adId` → もう1回。`reportClick` 3回 → 3回。
  - `eventFailureIsIgnored` — `sendEvent` が例外でも、呼び出し側に例外が出ない。
  - `renderableCustomAd` — `https://a/b.png` と `http://10.0.2.2:8787/img/test.png` は true、`not a url`・空・`ftp://a/b` は false。(Review Focus 3)
  - `corruptCacheIsIgnored` — `ads.configCache` が `"{"` → 例外なし、空。
- [ ] **Step 2: テストが失敗することを確かめる** — `./gradlew testDebugUnitTest --tests '*AdsConfigStore*'`。
- [ ] **Step 3: 実装する** — Store、Composable、4画面への配置、偽サーバー。
- [ ] **Step 4: テストが通ることを確かめる** — `./gradlew testDebugUnitTest assembleDebug lint -q`。
- [ ] **Step 5: エミュレータで確かめる**(スクリーンショット) — 4タブそれぞれに自社広告が表の位置に出る。検索欄を押してキーボードを出すと `search_ad` が消え、閉じると戻る。広告を押すとアプリ内ブラウザが開き、偽サーバーに `impression`(枠ごとに1回)と `click` が出る。タブを行き来しても `impression` が増えない。`--ez debugForcePro true` で起動すると全タブで広告が無い。`/debug/ads?mode=empty`・`unknown`・`badimage` それぞれで、アプリのデータを消してから起動し(起動には `debugServerUrl` を付ける)、広告が出ず、画面に隙間も崩れも無い。幅 320dp で検索タブのカメラと結果カードが広告に押し潰されていない。
- [ ] **Step 6: コミット** — README の実装履歴に1行。メッセージ「Android: 広告設定の取得と自社広告の枠を追加」。

---

### Task 8: AdMob バナー

**Files:**
- Create: `P/ads/AdsRuntime.kt`、`P/ads/AdaptiveBannerLayout.kt`、`P/ui/ads/AdMobBanner.kt`、`T/ads/AdaptiveBannerLayoutTest.kt`
- Modify: `libs.versions.toml`、`build.gradle.kts`、`P/AppContainer.kt`、`P/ui/RootScreen.kt`、`P/ui/ads/AdSlotView.kt`、`FS`、`README.md`
- 読む: `IOS/Ads/AdaptiveBannerLayout.swift`、`IOS/Ads/BannerAdView.swift`、`ios/tests/AdaptiveBannerLayoutTests.swift`

**Interfaces:**
- Consumes: `AdSlotView`・`AdsConfigStore`(Task 7)、`AdMobSlot`(既存)、`EntitlementStore.isPro`
- Produces:

```kotlin
object AdaptiveBannerLayout { fun widthDp(availableWidthDp: Float): Int }   // 有限でない・1 未満 → 1、ほかは小数を切り捨て
class AdsRuntime(private val appContext: Context, private val appId: String, private val scope: CoroutineScope) {
    fun ensureInitialized()          // 何度呼んでも初期化は1回。バックグラウンドのスレッドで行う
    suspend fun awaitInitialized()   // 初期化が終わるまで待つ(まだなら始める)
}
@Composable fun AdMobBanner(unitId: String, runtime: AdsRuntime, modifier: Modifier = Modifier)
```

- ビルド設定: `buildConfigField("String", "ADMOB_APP_ID", …)` = `localProp("admob.appId")`、空なら Google のテスト用アプリ ID `ca-app-pub-3940256099942544~3347511713`。マニフェストに AdMob の `meta-data` は書かない(次世代 SDK はアプリ ID をコードで渡す。設計書 8.3)。
- `AppContainer.adsRuntime = AdsRuntime(appContext, BuildConfig.ADMOB_APP_ID, appScope)`。`RootScreen` の `LaunchedEffect(Unit)` で、`!entitlements.isPro.value` のときだけ `adsRuntime.ensureInitialized()`(Pro の利用者では広告 SDK を動かさない。Pro でなくなった後は、広告を読み込む側の `awaitInitialized()` が初期化する)。

**次世代 SDK(1.7.0)の形**(パッケージ `com.google.android.libraries.ads.mobile.sdk`)
- 初期化: `MobileAds.initialize(context, InitializationConfig.Builder(appId).build()) { … }`。必ずメインスレッド以外(`Dispatchers.IO`)で呼ぶ。
- バナー(`…sdk.banner` の `AdView`、`AdSize`、`BannerAdRequest`、`BannerAd`): `AdView(context)` → `AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, widthDp)` → `adView.loadAd(BannerAdRequest.Builder(unitId, adSize).build(), object : AdLoadCallback<BannerAd> { … })`。破棄は `adView.destroy()`。`pause` / `resume` は無い。
- この大きさの関数に非推奨の印が付いていたら `@Suppress("DEPRECATION")` を付けて使い、報告に書く(新しい `getLargeAnchoredAdaptiveBannerAdSize` は高さが最大 150dp になり、検索タブのカメラを押し潰すので使わない)。

**`AdMobBanner`**: `BoxWithConstraints` で枠の幅(dp)を取り、`AdaptiveBannerLayout.widthDp` に通して大きさを決め、読み込む前からその高さを確保して中央に置く。`AndroidView` で `AdView` を載せ、`unitId` か幅が変わったら作り直す(`key`)。読み込みは `runtime.awaitInitialized()` の後に1回。画面から外れたら `destroy()`。`LocalInspectionMode` では読み込まない。読み込み失敗時は何も出さず、確保した高さはそのまま。`AdSlotView` の `AdMob` の分岐からこれを呼ぶ(`size` の指定は使わず、常にアダプティブ。`fixedHeight` は AdMob には効かせない)。

**偽サーバー**: `/debug/ads?mode=admob` を足す(`search_ad` だけ `{"type":"admob","unitId":"ca-app-pub-3940256099942544/9214589741","size":"adaptive","audience":"all"}`、ほかの3枠は `custom` のまま)。

- [ ] **Step 1: 失敗するテストを書く**(`AdaptiveBannerLayoutTest`) — `320f → 320`、`414f → 414`、`411.4f → 411`、`0f → 1`、`-5f → 1`、`0.5f → 1`、`Float.NaN → 1`、`Float.POSITIVE_INFINITY → 1`、`Float.NEGATIVE_INFINITY → 1`。
- [ ] **Step 2: テストが失敗することを確かめる** — `./gradlew testDebugUnitTest --tests '*AdaptiveBannerLayout*'`。
- [ ] **Step 3: 実装する** — 依存 `ads-mobile-sdk`、3ファイル、`AdSlotView` の分岐、偽サーバー。
- [ ] **Step 4: テストが通ることを確かめる** — `./gradlew testDebugUnitTest assembleDebug lint -q`。ビルドが依存の重複や版の食い違いで失敗したら、内容を報告する(勝手に除外設定を足さない)。
- [ ] **Step 5: エミュレータで確かめる**(エミュレータは自動でテスト端末になる。エミュレータの機内モードは切っておく。偽サーバーは `mode=admob`)
  - 検索タブの下に「Test Ad」の印が付いたバナーが出る(スクリーンショット)。読み込み前後で検索タブの中身が上下に跳ねない。
  - `--ez debugForcePro true` で起動 → バナーが無く、logcat に広告の読み込みの記録が無い。
  - 機内モードで起動 → 落ちない。バナーの場所は空のまま。
  - 起動時に画面が固まらない(logcat に `ANR` や `Skipped … frames` の大量発生が無い)。
  - マージ後のマニフェストに入った権限の一覧を報告に書く(`AD_ID` など。段階5のストア申告で使う)。
  - バナーはタップしない。
- [ ] **Step 6: コミット** — README の実装履歴に1行。メッセージ「Android: AdMob のアダプティブバナーを追加」。

---

### Task 9: リワード広告

**Files:**
- Create: `P/ads/RewardedAds.kt`、`P/ads/GoogleRewardedAds.kt`、`P/ads/AdGrantWaiter.kt`、`T/ads/RewardedUnitIdTest.kt`、`T/ads/AdGrantWaiterTest.kt`、`T/fakes/FakeRewardedAds.kt`
- Modify: `P/AppContainer.kt`、`P/ui/search/SearchViewModel.kt`、`P/ui/search/SearchTab.kt`、`res/values/strings.xml`、`T/ui/search/SearchViewModelTest.kt`、`FS`、`README.md`
- 読む: `IOS/Ads/RewardedAdManager.swift`、`IOS/Views/SearchTabView.swift` 385〜401 行と 534〜536 行と 677〜714 行、`IOS/Store/ScanQuotaStore.swift` 148〜160 行

**Interfaces:**
- Consumes: `AdsConfigStore.slots`(Task 7)、`AdsRuntime`(Task 8)、`DeviceIdentifier.current`、`ApiClient.quota()`、`ScanQuotaStore.apply` / `state`、`PurchaseHost`(Task 4)、`Analytics`、`ReviewPromptController`、`QuotaAction`
- Produces:

```kotlin
// P/ads/RewardedAds.kt
data class RewardedResult(val earnedReward: Boolean, val didPresent: Boolean)
interface RewardedAds {
    val isEnabled: Boolean
    fun preload()
    suspend fun show(host: PurchaseHost): RewardedResult
}
const val REWARDED_SLOT_ID = "rewarded_scan"
const val REWARDED_TEST_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"
fun rewardedUnitId(slots: Map<String, AdSlot>, isDebug: Boolean): String?
// 枠が AdMob ならその unitId。無い・自社広告の枠のときは、デバッグならテスト用 ID、リリースなら null

// P/ads/AdGrantWaiter.kt
suspend fun waitForAdGrant(before: Int, fetchQuota: suspend () -> QuotaInfo, apply: (QuotaInfo) -> Unit,
                           unitsRemaining: () -> Int, timeoutMs: Long = 12_000, intervalMs: Long = 1_000,
                           nowMs: () -> Long = System::currentTimeMillis,
                           pause: suspend (Long) -> Unit = { delay(it) }): Boolean
```

- `waitForAdGrant`: 期限(開始 + `timeoutMs`)まで、「`intervalMs` 待つ → `fetchQuota()`(失敗は無視して次へ)→ `apply` → `unitsRemaining() > before` なら true」を繰り返す。期限を過ぎたら false。
- `GoogleRewardedAds(runtime: AdsRuntime, slots: () -> Map<String, AdSlot>, deviceId: String, isDebug: Boolean, scope: CoroutineScope) : RewardedAds`。`isEnabled` は `AdsConfigStore.ENABLED`。`AppContainer.rewardedAds: RewardedAds`。
- `SearchViewModel` に `rewardedAds: RewardedAds` を足し、次を公開する: `val showsRewardedAdOption: StateFlow<Boolean>`(`rewardedAds.isEnabled && quota.adAvailable && !quota.capReached && rewardedUnitId が null でない`。最後の条件は `rewardedUnitAvailable: () -> Boolean` として渡す)、`SearchUiState.isProcessingRewardedAd: Boolean`、`SearchUiState.rewardedAdAlert: RewardedAdAlert?`(`NOT_READY` / `GRANT_DELAYED`)、`fun startRewardedAdFlow(host: PurchaseHost)`、`fun dismissRewardedAdAlert()`。

**次世代 SDK(1.7.0)の形**(`…sdk.rewarded` と `…sdk.common`)
- 読み込み: `RewardedAd.load(AdRequest.Builder(unitId).build(), object : AdLoadCallback<RewardedAd> { onAdLoaded / onAdFailedToLoad })`。`Context` は渡さない。`runtime.awaitInitialized()` の後に呼ぶ。
- 表示前: `ad.setServerSideVerificationOptions(ServerSideVerificationOptions(deviceId, deviceId))`(第1引数 `userId`、第2引数 `customData`。サーバーが読むのは `custom_data` だけで、`X-Device-Id` と同じ値でなければ付与されない)。`ad.adEventCallback = object : RewardedAdEventCallback { onAdDismissedFullScreenContent / onAdFailedToShowFullScreenContent … }`。
- 表示: `ad.show(activity, object : OnUserEarnedRewardListener { override fun onUserEarnedReward(rewardItem: RewardItem) { … } })`。メインスレッドで呼ぶ。

**`GoogleRewardedAds` の規則**(iOS と同じ)
- 保持する広告は1つ。`preload()` は、有効で・読み込み中でも表示中でもなく・保持していないときだけ、裏で読み込む。失敗しても何も知らせない。読み込み中に `show` が呼ばれたら、二重に読み込まず同じ読み込みの完了を待つ。
- `show`: 無効・表示中なら即 `RewardedResult(false, false)`。広告を得られなければ `(false, false)`。得られたら保持を空にして(1つの広告は1回しか出せない)SSV の値を設定して表示。「報酬を得た」は覚えておくだけにして、**広告が閉じたとき**に `(earned, true)` を返す。表示に失敗したら `(false, false)`。結果を返すのは必ず1回(閉じた通知と失敗の通知が両方来ても2回返さない)。返した後、次の広告を `preload()`。

**`startRewardedAdFlow(host)`**(iOS と同じ順)
1. `isProcessingRewardedAd` が真なら何もしない。
2. `review.recordNegativeEvent()` → `analytics.capture(RewardedAdWatched)`(表示の前に送る。iOS と同じ)→ `isProcessingRewardedAd = true`。
3. `rewardedAds.show(host)`。
4. 報酬なし: `isProcessingRewardedAd = false`。`didPresent == false` のときだけ `rewardedAdAlert = NOT_READY`。表示まで行って途中で閉じたときは何も出さない。
5. 報酬あり: `waitForAdGrant(before = 今の unitsRemaining, fetchQuota = api::quota, apply = quota::apply, …)` → `isProcessingRewardedAd = false`。false なら `rewardedAdAlert = GRANT_DELAYED`。true なら何も出さない(残量が増えて、無料枠切れの表示が自動で消える)。

**先読み**: 非Pro で `unitsRemaining <= 1` になり、`showsRewardedAdOption` が真のとき `rewardedAds.preload()`。

**画面**
- 無料枠切れの表示の2つ目のボタン(`showsRewardedAdOption` のときだけ。Pro のボタンの下): 題 `動画を見てスキャンを続ける`・副題なし・再生のアイコン・強調なし。処理中は題 `反映中…`・副題 `枠の反映を待っています`・押せない。
- ダイアログ `NOT_READY`: 題 `広告を準備できませんでした`、本文 `しばらくしてからお試しください。`、ボタン `OK`。
- ダイアログ `GRANT_DELAYED`: 題 `反映に時間がかかっています`、本文 `しばらくしてからお試しください。付与はサーバーに届き次第、自動的に反映されます。`、ボタン `OK`。

**偽サーバー**: `/debug/ads?mode=…` に `rewarded=test`(`rewarded_scan` に `{"type":"admob","unitId":"ca-app-pub-3940256099942544/5224354917","size":"adaptive","audience":"all"}`)と `rewarded=none`(null)を足す。`GET /debug/grant` は残量を +5 する(上限 100。`adAvailable` / `capReached` も計算し直す)。`GET /debug/grant?after=N` は、次の N 回目の `/api/quota` で +5 する。

- [ ] **Step 1: 失敗するテストを書く**(`RewardedUnitIdTest`、`AdGrantWaiterTest`)
  - `unitIdFromServerSlot` — AdMob の枠 → その `unitId`(デバッグでもリリースでも)。
  - `debugFallsBackToTestUnit` / `releaseWithoutSlotIsNull` — 枠なし・自社広告の枠: デバッグ → `REWARDED_TEST_UNIT_ID`、リリース → null。(Review Focus 3)
  - `grantArrivesOnThirdPoll` — 3回目の `fetchQuota` で残量が `0 → 5` → true、`pause(1000)` が3回、`apply` が3回。
  - `noGrantTimesOut` — 増えない(`nowMs` は `pause` のたびに 1000 進める)→ false、`fetchQuota` は12回以下。(Review Focus 4)
  - `fetchFailuresAreSkipped` — 1・2回目が例外、3回目で増える → true。
  - `increaseOfOneIsEnough` — `3 → 4` → true。
- [ ] **Step 2: 失敗するテストを足す**(`SearchViewModelTest`。`FakeRewardedAds` は `show` の結果を差し替えられ、`show` を途中で止めておけて、`preload` と `show` の回数を覚える)
  - `rewardedOptionFollowsQuotaFlags` — `adAvailable = true`・`capReached = false`・ユニットあり → true。`capReached = true` → false。`rewardedUnitAvailable = { false }` → false。`isEnabled = false` → false。
  - `notPresentedShowsNotReadyAlert` — `(false, false)` → `rewardedAdAlert == NOT_READY`、処理中が false に戻る。(Review Focus 4)
  - `dismissedEarlyShowsNothing` — `(false, true)` → アラートなし、`/api/quota` への要求 0 回。(Review Focus 4)
  - `earnedAndGrantedClearsExhaustion` — `(true, true)`、`/api/quota` が残量 5 を返す → アラートなし、`isQuotaExhausted` が false。
  - `earnedButNotGrantedShowsDelayAlert` — `/api/quota` が 0 のまま(待ち時間と期限は差し替えて実時間を待たない)→ `GRANT_DELAYED`。(Review Focus 4)
  - `doubleTapStartsOneFlow` — `show` を止めたまま2回呼ぶ → `show` は1回、`rewarded_ad_watched` は1件。(Review Focus 4)
  - `flowRecordsNegativeEventAndAnalyticsBeforeShow` — `show` が始まった時点で `rewarded_ad_watched` が記録済み、`review.consumeEligibility()` が false。
  - `preloadsWhenOneUnitLeft` — 残量が `2 → 1` → `preload` 1回。Pro では 0 回。
- [ ] **Step 3: テストが失敗することを確かめる** — `./gradlew testDebugUnitTest --tests '*Rewarded*' --tests '*AdGrantWaiter*' --tests '*SearchViewModelTest*'`。
- [ ] **Step 4: 実装する** — 上の規則のとおり。
- [ ] **Step 5: テストが通ることを確かめる** — `./gradlew testDebugUnitTest assembleDebug lint -q`。
- [ ] **Step 6: エミュレータで確かめる**(偽サーバー `rewarded=test`。テスト広告だけ)
  1. 無料枠を 0 にする → カメラ上にボタンが2つ(Pro、動画)。スクリーンショット。
  2. 「動画を見て…」→ テスト用のリワード広告が出る。最後まで見て閉じる直前に `curl 'http://127.0.0.1:8787/debug/grant'` → 閉じると数秒で無料枠切れの表示が消え、検索できる。
  3. もう一度 0 にして、広告を途中で閉じる → 何も出ない。ボタンは押せる状態に戻る。
  4. 最後まで見て、付与しない → 12 秒ほど `反映中…` の後、「反映に時間がかかっています」。
  5. 機内モードで押す → 「広告を準備できませんでした」。処理中のまま固まらない。
  6. `rewarded=none` でも、デバッグ版はボタンが出る(テスト用 ID)。リリース版で出ないことは単体テストで確かめてある旨を報告に書く。
  7. 偽サーバーの出力に、`/api/quota` の問い合わせが1秒おきに出ている。
- [ ] **Step 7: コミット** — README の実装履歴に1行。メッセージ「Android: リワード広告(動画を見てスキャンを続ける)を追加」。

---

### Task 10: デバッグ機能(Pro 強制、無料枠リセット)

**Files:**
- Modify: `build.gradle.kts`、`P/ui/settings/SettingsTab.kt`、`P/ui/settings/SettingsViewModel.kt`、`res/values/strings.xml`、`T/ui/settings/SettingsViewModelTest.kt`、`FS`
- 読む: `IOS/Views/SettingsView.swift` 215〜222 行と 381〜386 行と 421〜433 行

**Interfaces:**
- Consumes: `EntitlementStore.debugForcePro` / `setDebugForcePro`(Task 4)、`ApiClient.resetQuota(adminToken)`(既存)、`ScanQuotaStore.apply`
- Produces: `BuildConfig.DEBUG_ADMIN_TOKEN`(debug は `localProp("debug.adminToken")`、release は常に `""`)。`SettingsViewModel` に `adminToken: String` を渡し、`val quotaResetResultText: StateFlow<String?>`、`val canResetQuota: Boolean`(`adminToken` が空白でない)、`fun resetQuota()` を足す。

**画面**(デバッグビルドだけ。既存のデバッグ用の区画に足す)
- スイッチ `【開発用】Proとして扱う` → `entitlements.setDebugForcePro`。下に小さい字で `画面だけ Pro になります。サーバーは無料利用者として扱います。`
- ボタン `無料枠クォータをリセット`(赤)。`canResetQuota` が偽のときは押せず、下に `android/local.properties に debug.adminToken を設定すると使えます。` と出す。結果は下に小さい字: 成功 `リセットしました(残り{n}回)`、失敗 `失敗しました`(エラーの中身は出さない)。
- 管理トークンを、画面・ログ・エラー文に出さない。

**偽サーバー**: `POST /api/admin/quota-reset` — `X-Admin-Token` が `fake-admin` なら残量を 5 に戻して `{"ok":true,"quota":{…}}`、違えば 403 `{"error":"forbidden"}`。

- [ ] **Step 1: 失敗するテストを足す**(`SettingsViewModelTest`)
  - `resetQuotaAppliesServerQuota` — 200 → `ScanQuotaStore` の残量が 5、`quotaResetResultText == "リセットしました(残り5回)"`、要求に `X-Admin-Token` が付く。
  - `resetQuotaFailureShowsGenericText` — 403 → `"失敗しました"`。文言にトークンの値が含まれない。
  - `blankTokenDisablesReset` — `adminToken = "  "` → `canResetQuota == false`、`resetQuota()` を呼んでも要求 0 回。
- [ ] **Step 2: テストが失敗することを確かめる** — `./gradlew testDebugUnitTest --tests '*SettingsViewModelTest*'`。
- [ ] **Step 3: 実装する。**
- [ ] **Step 4: テストが通ることを確かめる** — `./gradlew testDebugUnitTest assembleDebug lint -q`。
- [ ] **Step 5: エミュレータで確かめる** — スイッチを入れると、プランが `Pro`、広告が消える、無料枠切れの表示が消える。切ると戻る。`local.properties` に `debug.adminToken=fake-admin` を一時的に書いて入れ直し、無料枠を 0 にしてからリセット → 検索できる。確認後、その行を消す(`local.properties` はコミットしない)。`./gradlew assembleRelease` の後、`app/build/generated/**/release/**/BuildConfig.java` の `DEBUG_ADMIN_TOKEN` と `POSTHOG_DEBUG_HOST` が空文字であること。
- [ ] **Step 6: コミット** — メッセージ「Android: デバッグ機能(Pro 強制、無料枠リセット)を追加」。

---

### Task 11: 仕上げ(縮小ビルド、リリースビルド、文書)

**Files:**
- Modify: `android/app/proguard-rules.pro`(必要なときだけ)、`README.md`、`docs/infra.drawio`、`docs/BILLING-OPERATIONS.md`(Android アプリ側の動きの追記だけ)

- [ ] **Step 1: 縮小したデバッグ版で全体を通す** — `./gradlew installDebug -PminifyDebug -PposthogDebugHost=http://10.0.2.2:8787`。偽サーバー相手に、検索 → ペイウォール(偽の課金 `trial`)→ 購入 → Pro → 起動し直し → 復元、自社広告、AdMob のテストバナー、リワード(付与まで)、設定の全行、を一通り行う。落ちたら原因(足りない keep、JSON の読み取り失敗など)を突き止め、`proguard-rules.pro` に必要最小の規則と理由のコメントを足す。偽サーバーの計測の出力に `pro_purchased`・`paywall_shown`・`rewarded_ad_watched`・`quota_exhausted` が出て、プロパティのキーに想定外のものが無いこと。
- [ ] **Step 2: リリースビルド** — `./gradlew assembleRelease lint -q`。APK の大きさ(段階1は 66,737,155 バイト)との差を報告に書く。`mapping.txt` で `GrantReply` と `SessionReply` の `$$serializer` が残っていること。機内モードで起動して落ちないこと(起動時の初期化だけの確認。通信はしない)。
- [ ] **Step 3: ネイティブライブラリの整列** — APK 内の `.so` の一覧を段階1の報告と比べ、増えたものがあれば 64bit のものが 16384 で整列されていることを確かめる。増えていなければその旨を報告に書く。
- [ ] **Step 4: 権限と部品の一覧** — リリースのマージ後マニフェストの `uses-permission` と、追加された `activity` / `provider` / `receiver` / `service` を報告に書く(段階5の Data safety 申告の材料)。`RECEIVE_BOOT_COMPLETED` が入っていないこと。
- [ ] **Step 5: 文言の点検** — `grep -rn "App Store\|Apple ID\|iPhone\|StoreKit" android/app/src/main` が 0 件。`grep -rn "1,980\|1980" android/app/src/main` が `DebugFakeBillingGateway.kt` だけ。`grep -rn "com.posthog" android/app/src/main` が `Analytics.kt` だけ。`grep -rn "acknowledgePurchase\|consumeAsync\|consumePurchase" android/app/src/main` が 0 件。
- [ ] **Step 6: README を書き直す** — 「## 実装履歴」に段階3完了の1行。Android の節に、機能一覧(Pro、広告、計測、レビュー依頼)、アーキテクチャ(`BillingApi` / `BillingClient` / `PurchaseCoordinator` / `EntitlementStore` の関係、広告の3ファイル、`Analytics`)、セットアップ(`local.properties` の3項目と、無いときの動き。Gradle の `-PminifyDebug` と `-PposthogDebugHost`)、デバッグ用の起動 extra(`debugFakeBilling`、`debugForcePro`)、偽サーバーの `/debug/…` の一覧。
- [ ] **Step 7: 構成図を直す** — `docs/infra.drawio` の XML を直接編集し、Android アプリから「Google Play Billing(購入)」「AdMob(広告。SSV は Google → サーバー)」「PostHog(行動の事実だけ)」への線と、サーバーの `/api/billing/google/verify` への線を足す。Android の箱の「計画」「段階4で実装予定」の表記のうち、段階3で実装済みになったものを直す。draw.io で開ける XML のままであること(`python3 -c "import xml.dom.minidom,sys; xml.dom.minidom.parse('docs/infra.drawio')"` が通る)。
- [ ] **Step 8: 運用メモ** — `docs/BILLING-OPERATIONS.md` の Google Play の節に、Android アプリ側の動きを3〜6行で足す(いつ purchaseToken を送るか、確認待ちの扱い、承認はサーバーだけ、資格の保存先)。
- [ ] **Step 9: 最終確認** — `./gradlew testDebugUnitTest assembleDebug assembleRelease lint -q`、`git diff --stat <段階3の開始コミット> HEAD -- ios server` が空。エミュレータの画面サイズ・密度・文字の大きさ・機内モードが元に戻っていること、偽サーバーが止まっていること。
- [ ] **Step 10: コミット** — メッセージ「Android: 段階3の仕上げ(縮小ビルドの確認、README、構成図)」。

---

## この計画の外(段階3では作らない)

- Amazon 連携・仕入れリスト・利益アラート・出品に属する導線(無料枠切れ表示の3つ目のボタン、`purchase_list_lock` などのペイウォール、グラフ枠切れの Pro 案内、`amazon_link_completed` / `purchase_list_added` / `bulk_listing_succeeded` の送信、レビュー依頼の主トリガー): 段階4。型と記録用の関数はこの段階で用意してある。
- Pro + 自前の Keepa キーのときの待ち時間 1 秒(`SearchViewModel` の `consumesSharedKeepaToken(isPro, false, false)`): Keepa キーの設定画面ができる段階4で直す。
- 同意管理(UMP)の画面、利用規約のリンク: 作らない(非ゴール / ページが無い)。
- 実機・本番での確認(依頼者の作業と、段階5): 実際の購入と承認、無料体験の表示条件、解約・支払い失敗後の動き、本番の広告と SSV の付与、PostHog への実際の到達と `$os_name`、レビュー依頼の表示、Play ストアのページへのリンク。
