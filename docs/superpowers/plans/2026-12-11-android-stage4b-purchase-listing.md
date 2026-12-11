# Android版 段階4b: 仕入れリスト・仕入れフォーム・出品設定・CSV・出品制限・一括出品 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Android 版で、検索結果・商品詳細・履歴から仕入れリストへ商品を足し、仕入れフォームで出品内容と利益を確かめ、CSV に書き出し、Amazon へ一括出品できるところまで作る(iOS 版の Pro 機能の残り全部)。

**Architecture:** 計算と書式(SKU、最安値の自動入力、手数料の概算、粗利益、CSV)は Android の API に触れない Kotlin(`models/`)に置き、iOS のテストと同じ入力で JVM 単体テストを書く。仕入れリストは 1 ファイルの JSON を一時ファイル経由で置き換える `PurchaseListStore`、出品まわりの設定は `ListingSettingsStore`(DataStore)に分ける。仕入れフォームと一括出品の進行表示は `RootScreen` の末尾に置く全画面(4a の連携画面と同じ方式)で、開く・閉じるは `AppNavigation` と `BulkListingCoordinator` の状態だけで決まる。

**Tech Stack:** 段階4a までのものだけ(Kotlin、Compose + Material 3、OkHttp、kotlinx.serialization、DataStore、Coil)。**新しいライブラリは無い。** `FileProvider` を使うため、すでに間接的に入っている `androidx.core:core` を明示の依存として1行足す(Task 8)。権限は足さない(CSV はアプリのキャッシュに書いて共有するので、ストレージの権限は要らない)。

**Spec:** `docs/superpowers/specs/2026-12-09-android-version-design.md`(2章、5.1〜5.3、5.9、7章、8章の段階4、8.1〜8.6)

**略記:** `P` = `android/app/src/main/kotlin/jp/sellira/sellerlens`、`T` = `android/app/src/test/kotlin/jp/sellira/sellerlens`、`IOS` = `ios/BarcodeSedori/Sources`、`FS` = `android/scripts/fake_server.py`、`RES` = `android/app/src/main/res`。

**調査メモ(git 管理外。実装者が担当箇所を読む補助資料):** `.superpowers/sdd/stage4-digests/` の `stage4-digest-purchase.md`(仕入れリスト・フォーム・SKU・CSV・設定。以下「メモP」)、`stage4-digest-listing.md`(出品・サーバーの API。以下「メモL」)、`stage4b-digest-android-current.md`(Android の現状。以下「メモA」)。文言・既定値・画面の並びはメモに一字一句で載っている。メモと iOS のソースが食い違うときはソースが正しい。

## Global Constraints

- iOS 版のソース(`IOS/`)が仕様書。文言・既定値・判定は iOS の該当ファイルを読んで同じにする。iOS に無い挙動を発明しない。この計画が iOS と違う挙動を明記している箇所だけは計画に従う(下の「iOS と変える点」)。
- `ios/` と `server/` 以下のファイルを変更しない(読むのはよい)。`IOS/API/APIClient.swift` は冒頭 4〜60 行以外を開かない・引用しない。`IOS/Store/Analytics.swift` は開かない。API の形は `server/src/routes.js` とメモL の 6 章から読む。
- **依存を足さない。** 例外は Task 8 の `androidx.core:core` の明示だけ。足したくなったら(Navigation Compose、並べ替えのライブラリ、CSV のライブラリ、Robolectric、Mockito など)実装せずに報告する。
- **Amazon 由来のデータと利用者の仕入れデータ(ASIN、商品名、価格、SKU、仕入れ価格、仕入先、メモ、出品制限の理由文、Amazon のエラー本文、手数料)を、ログ・計測・例外の文言・報告・コミットメッセージに出さない。** 画面に出してよいのは、この計画が画面に出すと決めた箇所だけ。連携のトークン・出品者 ID・課金のトークンは 4a と同じく一切出さない。
- 行動計測へ渡してよいのは `AnalyticsEvent` の値だけ。この計画で新しいイベントは足さない(定義済みの `PurchaseListAdded`、`BulkListingSucceeded(count)`、`PaywallShown(PURCHASE_LIST_LOCK / BULK_ADD_TO_PURCHASE_LIST_LOCK / LISTING_LOCK)` を使うだけ)。
- **Pro かどうかは `EntitlementStore.isPro` だけ(`isPro: () -> Boolean` を受け取る部品には、`AppContainer` で `{ entitlements.isPro.value }` を渡す)、連携しているかは `SettingsStore.spApiLinkUsable` だけ、出品できる状態かは Task 2 で足す `SettingsStore.listingReady`(連携済み かつ 出品者 ID あり)だけ**を見る。画面や ViewModel で同じ事実を別の値から組み立てない。
- 本番サーバー(`https://api.sellira.jp`)を呼ばない。本物の Amazon へ出品しない。画面の確認は偽サーバー(`FS`、127.0.0.1:8787、エミュレータからは `http://10.0.2.2:8787`)に向けて行う。エミュレータで `adb shell pm clear`・アンインストール・`connectedDebugAndroidTest` を行うとサーバー URL が本番に戻るので、**すべての起動に `--es debugServerUrl http://10.0.2.2:8787` を付ける**。リリース版は機内モードでしか起動しない。
- エミュレータ(AVD `sellerlens_api36`)は設計者が起動しておく。実装者は起動・停止・削除をしない。終わったら画面サイズ・密度・文字の大きさ・機内モードを元に戻す。偽サーバーは自分で起動した分だけ自分で止める。エミュレータの Chrome が初回画面(規約への同意)を出したら**同意せず**、4a の Task 4 の報告(`.superpowers/sdd/2026-12-10-android-stage4a-linking-offers-alert/task-4-report.md`)にある代わりの手順で連携する。
- 偽サーバーで Pro にするには、起動引数 `debugFakeBilling` の偽の購入を通す(`debugForcePro` はアプリ内の表示だけで、偽サーバーは Pro と見なさない)。本番の広告をタップしない。
- デバッグ専用の機能は `BuildConfig.DEBUG` で囲む。秘密値をコミットしない。`android/local.properties` に項目を足さない。
- 単体テストは実時間を待たない(待ちは仮想時間か、上限つきの通知待ち)。`Dispatchers.setMain` を使うテストの後片付けは `http.shutdownForTest()` → サーバー停止 → `resetMainForTest()` の順(`T/testutil/HttpTestSupport.kt`)。全体の実行で "Dispatchers.Main is used concurrently with setting it" が出たら、テスト名とスタックを報告に残す(設計書 8.6)。
- 画面の固定文言は `RES/values/strings.xml`、ViewModel・純粋な関数が返す文言は Kotlin に直書き(既存の流儀)。
- 確認コマンド: `cd android && source scripts/env.sh && ./gradlew testDebugUnitTest assembleDebug lint -q`。着手時の単体テストは 705 件・失敗 0、lint の既存の指摘は `MissingApplicationIcon` 1 件。件数は結果 XML の合計で数える。
- 新しい機能を入れたコミットには `README.md` の「## 実装履歴」先頭への 1〜2 行を含める。コミットは `git add <パス…> && git commit -m "…" -- <同じパス…>`(同じフォルダで別のセッションが作業しているため)、そのつど `git push origin main`。`design/appstore-screenshots/phone_alert.png` の削除(未コミット)には触らない。

## iOS と変える点(設計者が決めたこと)

| # | iOS | Android | 理由 |
|---|---|---|---|
| 1 | 単品の出品画面は無い(設計書 8 章の表には「単品出品」とある) | 作らない。出品は仕入れタブの一括出品だけ(1 件でも出品できる) | iOS の今のソースに単品出品が無い。全機能を揃えるという目的は一括出品で満たせる |
| 2 | 検索で絞り込んでも選択が残り、見えていない項目まで削除・出品される | 検索語・タブが変わったら、見えなくなった項目を選択から外す。一括操作の対象は常に「見えていて選択中」のものだけ | 見えていない商品を Amazon に出品する事故を防ぐ |
| 3 | 一括出品は、通信断や認証エラーでも全件を試し続ける。処理順は不定 | 画面の並び順に処理する。通信の失敗・401・403・503 が出たらそこで止め、残りは実行しない | Android は出品の応答を 60 秒待つので、圏外で何十分も止まるのを避ける。Pro 失効・連携切れで全件に同じ失敗が並ぶのも避ける |
| 4 | 仕入れリストのファイルが読めないと空で始まり、次の保存で上書きされる。保存の失敗は握りつぶす | 読めないファイルは別名に退避してから空で始める。保存に失敗したらメモリも変えず、画面に伝える | 仕入れ価格やメモが黙って消えるのを防ぐ |
| 5 | SKU フォーマットの部品はドラッグで並べ替える | 行ごとの「上へ」「下へ」「削除」ボタン | Compose にはドラッグ並べ替えの標準部品が無く、ライブラリを足さないため |
| 6 | 出品のエラーは「サーバーエラー(403): {JSON}」のような生の文言(推測) | サーバーの `message`(日本語)を出す。Amazon 由来の本文は先頭 200 文字まで | Android は 5xx の本文を出さない作りなので、何も分からなくなるのを避ける |
| 7 | 仕入れフォームの SKU は形式を確かめない(出品時にサーバーが 400 で弾く) | 形式が合わないとき、欄の下に注意を出す(保存は止めない) | 出品して初めて分かるのを避ける |

iOS と同じにした既知の弱点(直さない。段階5で依頼者と相談): コンディションを変えると手入力の説明文がテンプレートで上書きされる / 履歴・商品詳細から足した項目は手数料率と送料込み最安値を引き継がない(15% + 80 円の概算になる)/ スワイプの削除は確認なし / CSV に数式として解釈される文字の対策が無い / 出品済みの項目を再出品する方法が無い / 全件スキップでも「成功0件・失敗0件」が出る。

## Review Focus

仕様が黙っているが、使う人が当たりそうなもの。各行のテストは担当タスクに入れてある。

1. **仕入れリストのファイルが壊れている・書けない**(容量不足、途中で電源が落ちた)→ 一覧が空になっても元のファイルは残り、保存の失敗は画面に出る(Task 2)。
2. **出品の通信が時間切れ・結果不明** → その商品は未出品のまま残り、同じ SKU で出し直せ、利用者には「出品できたか確認できていない」と伝わる(Task 3、Task 10)。
3. **絞り込み中の一括操作** → 見えていない項目が削除・出品・コンディション変更されない(Task 7)。
4. **一括出品の途中で状況が変わる**(Pro の失効、連携の解除、出品中に別の画面で項目を削除、アプリの終了)→ 受理された分だけが出品済みになり、やり直しても二重に出ない(Task 10)。
5. **入力の境界**: 出品価格が空・0・9 桁、SKU が空・41 文字・使えない文字、説明文やメモに改行・カンマ・引用符、日付が変わる瞬間の SKU の枝番、数量 1 と 99(Task 1、Task 5)。

## File Structure

| ファイル | 役割 | タスク |
|---|---|---|
| `P/models/ListingModels.kt`(追記) | `ListingConditionType`、出品 API の型、`ListingMath`(自動入力・概算・粗利益) | 1 |
| `P/models/PurchaseListItem.kt` | 仕入れリスト 1 件 | 1 |
| `P/models/SkuGenerator.kt` | `SkuComponent`、SKU の組み立て | 1 |
| `P/models/ShippingPreset.kt` | 送料プリセットと入力の検証 | 1 |
| `P/models/PurchaseListCsv.kt` | CSV の本文とファイル名 | 1 |
| `P/store/ListingSettingsStore.kt` | 出品まわりの設定(DataStore) | 2 |
| `P/store/PurchaseListStore.kt` | 仕入れリストの保存と SKU の枝番 | 2 |
| `P/api/ApiClient.kt`(追記)、`P/api/ListingErrorText.kt` | 手数料見積り・出品制限・出品、エラーの文言 | 3 |
| `P/ui/settings/` の 4 画面、`P/ui/common/CompactNumberField.kt` | 説明文テンプレート、SKU フォーマット、送料設定、仕入先 | 4 |
| `P/ui/purchase/PurchaseFormViewModel.kt` | 仕入れフォームの状態と計算 | 5 |
| `P/ui/purchase/PurchaseFormScreen.kt`、`P/store/PurchaseEntry.kt` | フォームの画面、「仕」ボタンからの入口 | 6 |
| `P/ui/purchase/PurchaseTab.kt`(書き直し)、`PurchaseViewModel.kt`、`PurchaseListRow.kt` | 仕入れタブ | 7 |
| `P/ui/purchase/CsvExport.kt`、`RES/xml/file_paths.xml` | CSV の書き出しと共有 | 8 |
| `P/ui/search/`(追記) | 検索結果カードの出品制限バッジ | 9 |
| `P/store/BulkListingCoordinator.kt`、`P/ui/purchase/BulkListingViews.kt` | 一括出品 | 10 |

---

### Task 1: 型と計算(仕入れ項目、SKU、最安値の自動入力、手数料の概算、粗利益、CSV)

**Files:**
- Modify: `P/models/ListingModels.kt`
- Create: `P/models/PurchaseListItem.kt`、`P/models/SkuGenerator.kt`、`P/models/ShippingPreset.kt`、`P/models/PurchaseListCsv.kt`
- Test: `T/models/ListingMathTest.kt`、`T/models/ListingModelsTest.kt`、`T/models/PurchaseListItemTest.kt`、`T/models/SkuGeneratorTest.kt`、`T/models/ShippingPresetTest.kt`、`T/models/PurchaseListCsvTest.kt`
- 参照: `IOS/Models/ListingModels.swift`、`PurchaseListItem.swift`、`SkuGenerator.swift`、`ShippingPreset.swift`、`PurchaseListCsv.swift`、`ios/tests/ListingAutoFillFallbackTests.swift`、メモP 1・3・4.3・4.4・6 章、メモL 3.3・3.4

**Interfaces:**
- Consumes: 既存の `FeeInfo`、`LandedPrices`、`OffersResult`、`Offer`、`SearchResult`、`ScanHistoryItem`、`apiJson`。
- Produces(すべて `jp.sellira.sellerlens.models`):

```kotlin
@Serializable enum class ListingConditionType(val wire: String, val displayName: String, val offerConditionCode: String) {
    @SerialName("new_new") NEW_NEW("new_new", "新品", "new"),
    @SerialName("used_like_new") USED_LIKE_NEW("used_like_new", "ほぼ新品", "like_new"),
    @SerialName("used_very_good") USED_VERY_GOOD("used_very_good", "非常に良い", "very_good"),
    @SerialName("used_good") USED_GOOD("used_good", "良い", "good"),
    @SerialName("used_acceptable") USED_ACCEPTABLE("used_acceptable", "可", "acceptable");
    val isNew: Boolean                                   // NEW_NEW だけ true
    companion object { fun fromWire(wire: String?): ListingConditionType? }
}

@Serializable data class ListingRestrictionsResult(val restricted: Boolean, val message: String? = null, val approvalUrl: String? = null)
@Serializable data class ListingSubmissionRequest(
    val asin: String, val sku: String, val conditionType: String, val price: Int, val quantity: Int,
    val conditionNote: String, val fulfillmentChannel: String,          // "DEFAULT" | "AMAZON_JP"
) { override fun toString() = "ListingSubmissionRequest(redacted)" }
@Serializable data class ListingIssue(val code: String? = null, val message: String? = null, val severity: String? = null, val attributeNames: List<String>? = null)
@Serializable data class ListingSubmissionResult(val status: String? = null, val submissionId: String? = null, val issues: List<ListingIssue>? = null) {
    val isAccepted: Boolean                              // status を大文字にして "ACCEPTED"
    val issuesText: String                               // issues の message(null 以外)を改行で連結。1つも無ければ「出品が受理されませんでした(status: <status か 不明>)」
}
@Serializable data class FeeLine(val type: String, val label: String, val amount: Int)
@Serializable data class FeesEstimateResult(val total: Int, val breakdown: List<FeeLine> = emptyList())

object ListingMath {
    data class FeeEstimate(val referral: Int, val closing: Int, val tax: Int) { val total: Int }
    fun bucketLowestPrice(offers: OffersResult?, condition: ListingConditionType): Int?
    fun fallbackLowestPrice(landed: LandedPrices?, plain: LandedPrices?, condition: ListingConditionType): Int?
    fun autoFillListingPrice(offers: OffersResult?, condition: ListingConditionType, shippingIncome: Int, subtractShipping: Boolean, landed: LandedPrices?, plain: LandedPrices?): Int?
    fun estimateFees(price: Int, shipping: Int, feeInfo: FeeInfo?): FeeEstimate
    fun estimateBreakdown(estimate: FeeEstimate, feeInfo: FeeInfo?): List<FeeLine>   // 「販売手数料」か「販売手数料(10%)」、「カテゴリ成約料」(0 円なら行なし)、「消費税」
    fun grossProfit(price: Int?, shippingIncome: Int?, purchasePrice: Int?, feeTotal: Int?, shippingCost: Int?, quantity: Int): Int?
}

@Serializable data class PurchaseListItem(
    val id: String, val addedAt: Long, val asin: String,
    val title: String? = null, val imageUrl: String? = null, val scannedCode: String? = null, val isbn13: String? = null,
    val salesRank: Int? = null, val listPrice: Int? = null, val releaseDate: String? = null, val offersResult: OffersResult? = null,
    val isListed: Boolean = false, val listedSku: String? = null, val listedAt: Long? = null,
    val skuSequence: Int? = null, val skuSequenceDate: String? = null,
    val condition: ListingConditionType? = null, val price: Int? = null, val quantity: Int? = null,
    val conditionNote: String? = null, val sku: String? = null, val useFba: Boolean? = null,
    val purchasePrice: Int? = null, val shippingCost: Int? = null, val shippingIncome: Int? = null,
    val purchaseDate: Long? = null, val supplier: String? = null, val memo: String? = null,
    val feeInfo: FeeInfo? = null, val landedPrices: LandedPrices? = null, val plainPrices: LandedPrices? = null,
) {
    val janText: String?                                 // isbn13 ?: scannedCode
    val effectivePurchaseDate: Long                      // purchaseDate ?: addedAt
    companion object {
        /** ASIN が無い・空なら null。検索結果から作る下書き(手数料率・送料込み最安値・prices も引き継ぐ)。 */
        fun draft(result: SearchResult, scannedCode: String, offers: OffersResult?, id: String, nowMs: Long): PurchaseListItem?
        /** 履歴から作る下書き(手数料率などは履歴に無いので入らない)。scannedCode は履歴の scannedCode。 */
        fun draft(history: ScanHistoryItem, id: String, nowMs: Long): PurchaseListItem?
    }
}

@Serializable sealed interface SkuComponent {
    val displayName: String
    @Serializable @SerialName("year4") data object Year4 : SkuComponent        // 「年(4桁)」
    @Serializable @SerialName("year2") data object Year2 : SkuComponent        // 「年(2桁)」
    @Serializable @SerialName("month") data object Month : SkuComponent        // 「月」
    @Serializable @SerialName("day") data object Day : SkuComponent            // 「日」
    @Serializable @SerialName("productCode") data object ProductCode : SkuComponent // 「商品コード」
    @Serializable @SerialName("text") data class Text(val value: String) : SkuComponent // 「自由文字」
    @Serializable @SerialName("sequence") data object Sequence : SkuComponent  // 「枝番」
    @Serializable @SerialName("quantity") data object Quantity : SkuComponent  // 「数量」
}
object SkuGenerator {
    val DEFAULT_FORMAT: List<SkuComponent>               // Text("AMLZ-"), Year4, Month, Day, Sequence
    const val MAX_LENGTH = 40
    const val TEXT_MAX_LENGTH = 10
    fun dateString(epochMs: Long, zone: ZoneId): String  // yyyyMMdd
    fun nextSequence(lastDate: String?, lastSequence: Int, today: String): Int   // 同じ日なら +1、違えば 1
    fun build(format: List<SkuComponent>, addedAtMs: Long, zone: ZoneId, asin: String?, jan: String?, sequence: Int, quantity: Int): String
    /** 項目の sku(前後の空白を除いて空でない)があればそれ。無ければ build(format, item.addedAt, zone, item.asin, item.scannedCode, item.skuSequence ?: 1, item.quantity ?: 1)。 */
    fun forItem(format: List<SkuComponent>, item: PurchaseListItem, zone: ZoneId): String
    fun sanitizeText(input: String): String              // ASCII の英数字と . _ - だけ残し、先頭 10 文字
    fun isValidForListing(sku: String): Boolean          // ^[A-Za-z0-9._-]{1,40}$
    fun encode(format: List<SkuComponent>): String       // JSON 文字列
    fun decode(json: String?): List<SkuComponent>        // null・壊れた値は DEFAULT_FORMAT。空の配列はそのまま空
}

@Serializable data class ShippingPreset(val id: String, val name: String, val amount: Int)
data class ShippingPresetList(val presets: List<ShippingPreset>, val selectedId: String?) {
    val selectedAmount: Int                              // 選択中の金額。未選択・選択中が無い場合は 0
}
object ShippingPresetInput {
    data class Errors(val name: String?, val amount: String?)
    /** 名前は前後の空白を除く。空→「名前が入力されていません」、同じ名前あり→「同じ名前が既に登録されています」。金額が 0 以上の整数でない(空・小数・負の数を含む)→「金額が入力されていません」。0 円は可。 */
    fun validate(name: String, amountText: String, existingNames: List<String>): Errors
}

object PurchaseListCsv {
    const val BOM = "﻿"
    fun makeCsv(items: List<PurchaseListItem>, zone: ZoneId): String       // BOM なし、CRLF、末尾に改行なし
    fun fileName(nowMs: Long): String                                       // 仕入れリスト_yyyyMMdd_HHmm.csv(Asia/Tokyo 固定)
}
```

- [ ] **Step 1: 失敗するテストを書く。** 期待値は下のとおり(iOS のテストと同じ値)。

`ListingMathTest`(`landed = LandedPrices(1600, 700)`、`plain = LandedPrices(1500, 600)`):

| テスト | 入力 | 期待 |
|---|---|---|
| `autoFillUsesLandedWhenNoOffers` | offers=null、新品、送料 0、引かない | 1600。コンディション「良い」なら 700 |
| `autoFillFallsBackToPlain` | landed=(null,null)、「良い」→ 600。landed=null、新品 → 1500 |
| `autoFillReturnsNullWithoutAnyPrice` | すべて null | null |
| `autoFillSubtractsShipping` | 「良い」、送料 300、引く → 400。送料 900 → 1(下限 1 円)。送料 0 で引く → 700 |
| `autoFillPrefersOffersBucketMinimum` | offers.used の landed が [900, 650, null]、landed.used=700 | 650(中古 4 種のどれでも同じ)。offers.new は新品のときだけ使う |
| `estimateFeesDefaults` | `(1000, 0, null)` | referral 150、closing 80、tax 23、total 253 |
| `estimateFeesWithCategoryRate` | `(2000, 0, FeeInfo(10.0, false))` → 200 / 0 / 20 / 220。`(2000, 0, FeeInfo(15.0, true))` → closing 80、total 418。`(2000, 100, FeeInfo(8.0, null))` → referral 168、closing 80。`(1000, 0, FeeInfo(null, false))` → referral 150、closing 0 |
| `estimateBreakdownLabels` | FeeInfo(10.0, false) → [「販売手数料(10%)」, 「消費税」]。FeeInfo(8.5, true) → 「販売手数料(8.5%)」「カテゴリ成約料」「消費税」。feeInfo=null → 「販売手数料」「カテゴリ成約料」「消費税」。type は referral / closing / tax |
| `grossProfitMultipliesByQuantity` | price 2000、送料収入 300、仕入れ 800、手数料 253、発送費用 200、数量 3 | 3141(= 3 × 1047)。price・仕入れ・手数料のどれかが null → null。送料 2 つは null を 0 と扱う。負の結果もそのまま返す |

`ListingModelsTest`: `fromWire` が 5 種を返し、未知・null は null / `entries` の順が 新品・ほぼ新品・非常に良い・良い・可 / `isAccepted` は "accepted"(小文字)でも true、"INVALID"・null は false / `issuesText` は message を改行で連結(null の message は飛ばす)、issues が無い・全部 null のとき「出品が受理されませんでした(status: INVALID)」、status も null のとき「出品が受理されませんでした(status: 不明)」/ `ListingSubmissionRequest` を `apiJson` で JSON にしたキーが `asin, sku, conditionType, price, quantity, conditionNote, fulfillmentChannel` で、`toString()` が値を含まない。

`PurchaseListItemTest`: 検索結果からの下書きが asin・title・imageUrl・scannedCode・isbn13・salesRank・listPrice(`profitInputs.listPrice`)・releaseDate・offersResult・feeInfo・landedPrices・plainPrices(`prices.new` / `prices.used` を整数にしたもの)を引き継ぐ / ASIN が null・空白だけなら null / 履歴からの下書きは feeInfo・landedPrices・plainPrices が null で、offersResult は履歴の値 / 既定値だけの項目を `apiJson` で書いて読むと同じ値に戻る / 未知のコンディション文字列(`"condition":"mint"`)を含む JSON を読むと condition が null になり、ほかの項目は読める / 未知のキーがあっても読める。

`SkuGeneratorTest`(zone は `Asia/Tokyo`、追加日は 2026-08-07 の昼): 既定の書式・枝番 1 → `AMLZ-20260807001` / Year2・Month・Day は 2 桁の 0 埋め / 枝番 1000 → 4 桁 / ProductCode は ASIN、ASIN が null・空なら JAN、どちらも無ければ空文字 / Quantity は 0 埋めなし / 空の書式 → 空文字 / 40 文字を超えても切らない / `nextSequence("20260807", 4, "20260807")` = 5、日付が違えば 1、lastDate が null なら 1 / `dateString` は zone で日付が変わる(UTC の 15:30 は東京では翌日)/ `sanitizeText("ab c-12_あ.XYZ9876")` = `abc-12_.XY`(使えない文字を除いてから 10 文字)/ `forItem`: `sku` がある項目はその値(前後の空白を除く)、無い項目は 追加日・ASIN・`scannedCode`・`skuSequence`(無ければ 1)・数量(無ければ 1)から組み立てた値/ `isValidForListing`: 空・41 文字・空白入り・全角入りは false、40 文字ちょうどと `A-b_1.2` は true / `encode` → `decode` で元に戻る(Text の値を含む)/ `decode(null)`・`decode("壊れた文字列")` は既定、`decode("[]")` は空。

`ShippingPresetTest`: `selectedAmount` は選択中の金額、未選択・選択中の ID が一覧に無いときは 0 / `validate`: 名前が空白だけ → 名前のエラー(このとき重複は調べない)/ 既存と同じ名前 → 重複のエラー / 金額が空・`"abc"`・`"1.5"`・`"-5"` → 金額のエラー / `"0"` は可 / 両方悪ければ両方返る / 正しければ両方 null。

`PurchaseListCsvTest`(zone は `Asia/Tokyo`): 見出しが `仕入れ日,商品名,ASIN,JAN/ISBN,コンディション,出品価格,数量,SKU,配送方法,仕入れ価格,配送料,発送費用,仕入先,メモ,出品状況,出品日` の 16 列 / 全項目が入った 1 件の行が期待の文字列と一致(仕入れ日は `yyyy/MM/dd`、配送方法は FBA・自己発送、配送料は `shippingIncome`、発送費用は `shippingCost`、出品状況は 出品済み・未出品、出品日は `listedAt`)/ 値が無い項目は空(コンディション null は空、数量 null は空、`useFba` null は空、SKU は `sku` だけで `listedSku` は使わない)/ 仕入れ日は `purchaseDate` が無ければ `addedAt` / カンマ・引用符・改行(`\n` と `\r`)を含む値は全体を `"` で囲み、`"` は `""` にする / 行の区切りは `\r\n` で、末尾に改行が無い / 0 件なら見出しだけ / `fileName` は東京の時刻で `仕入れリスト_20261210_1530.csv` の形(UTC 06:30 を渡して確かめる)/ `BOM` は U+FEFF の 1 文字。

- [ ] **Step 2: テストを流し、型が無くてコンパイルできないことを確かめる。** Run: `./gradlew testDebugUnitTest --tests '*.models.*' -q` — Expected: コンパイルエラー。
- [ ] **Step 3: 上の Interfaces のとおりに実装する。** 丸めは `Math.round`(正の値で Swift の `.rounded()` と一致)。`estimateFees`: `rate = feeInfo?.referralFeePercent ?: 15.0`、`referral = round((price + shipping) × rate / 100)`、`closing = if (feeInfo?.hasClosingFee == false) 0 else 80`、`tax = round((referral + closing) × 0.10)`。料率の表記は、整数なら小数点なし(`10`)、小数ならそのまま(`8.5`)。`bucketLowestPrice` は、新品なら `offers.new`、中古 4 種なら `offers.used` の `landed` の最小(null は除く)。`SkuComponent` の JSON は kotlinx.serialization の sealed の既定(判別キー `type`)で、`apiJson` を使う。日付の整形は `java.time`(`Locale.JAPAN`)。
- [ ] **Step 4: テストが通ることを確かめる。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` — Expected: 失敗 0、lint は既存の 1 件だけ。
- [ ] **Step 5: コミット。** `README.md` への追記はこのタスクでは不要(画面に出る機能がまだ無い)。

---

### Task 2: 保存(出品まわりの設定、仕入れリスト、SKU の枝番、出品できる状態)

**Files:**
- Create: `P/store/ListingSettingsStore.kt`、`P/store/PurchaseListStore.kt`
- Modify: `P/store/SettingsStore.kt`(`listingReady` だけ)、`P/AppContainer.kt`
- Test: `T/store/ListingSettingsStoreTest.kt`、`T/store/PurchaseListStoreTest.kt`、`T/store/SettingsStoreTest.kt`(追記)
- 参照: `IOS/Store/PurchaseListStore.swift`、`IOS/Store/SettingsStore.swift`(仕入れ・出品のキーと既定値)、メモP 2・7.2 章、メモA 3 章

**Interfaces:**
- Consumes: Task 1 の型、`KeyValueStore`、`Analytics`、`ReviewPromptController`、`apiJson`。
- Produces:

```kotlin
// SettingsStore に足す。連携が有効 かつ トークンが空でない かつ 出品者 ID(前後の空白を除く)が空でない。refreshDerived() で更新する。
val listingReady: StateFlow<Boolean>
val isListingReady: Boolean

enum class ShippingKind { INCOME, COST }                 // 配送料(購入者が払う)/ 発送費用(自分が払う)

class ListingSettingsStore(private val prefs: KeyValueStore, private val newId: () -> String = { UUID.randomUUID().toString() }) {
    val templates: StateFlow<Map<ListingConditionType, String>>        // 5 種すべてに値がある(未設定は既定文)
    fun template(condition: ListingConditionType): String
    fun setTemplate(condition: ListingConditionType, text: String)
    val skuFormat: StateFlow<List<SkuComponent>>
    fun setSkuFormat(format: List<SkuComponent>)
    val preventDuplicateSku: StateFlow<Boolean>                         // 既定 true
    fun setPreventDuplicateSku(value: Boolean)
    val lastCondition: StateFlow<ListingConditionType?>                 // 既定 null
    fun setLastCondition(condition: ListingConditionType)
    val useFbaDefault: StateFlow<Boolean>                               // 既定 false
    fun setUseFbaDefault(value: Boolean)
    val subtractShippingFromLowest: StateFlow<Boolean>                  // 既定 false
    fun setSubtractShippingFromLowest(value: Boolean)
    fun presets(kind: ShippingKind): StateFlow<ShippingPresetList>
    /** 検証は ShippingPresetInput.validate。通れば足す。その種類が未選択なら足したものを選択する。 */
    fun addPreset(kind: ShippingKind, name: String, amountText: String): ShippingPresetInput.Errors
    fun removePreset(kind: ShippingKind, id: String)                    // 選択中を消したら未選択に戻す(別のものを選ばない)
    fun selectPreset(kind: ShippingKind, id: String)
    fun setPresetAmount(kind: ShippingKind, id: String, amount: Int)
    val suppliers: StateFlow<List<String>>                              // 追加順
    fun addSupplier(name: String): Boolean                              // 前後の空白を除いて空でなく、完全一致の重複が無ければ足す
    fun removeSupplier(name: String)
    val lastSupplier: String?
    fun setLastSupplier(name: String)
    val lastPurchasePrice: Int?
    fun setLastPurchasePrice(price: Int?)                               // null なら消す
}

class PurchaseListStore(
    private val directory: File, private val prefs: KeyValueStore,
    private val analytics: Analytics, private val review: ReviewPromptController,
    private val io: CoroutineDispatcher = Dispatchers.IO, private val zone: ZoneId = ZoneId.systemDefault(),
) {
    val items: StateFlow<List<PurchaseListItem>>                        // 新しく足したものが先頭
    val isLoaded: StateFlow<Boolean>
    suspend fun load()
    /** 枝番を付けて先頭に入れ、保存する。保存できたときだけメモリに反映し、計測とレビュー用の回数を記録して、入れた項目を返す。失敗は null。 */
    suspend fun add(draft: PurchaseListItem): PurchaseListItem?
    /** 渡した順に先頭へ入れる(最後に渡したものがいちばん上ではなく、渡した順が上から並ぶ)。1 回の書き込みで保存し、入った件数を返す。失敗は 0。 */
    suspend fun addAll(drafts: List<PurchaseListItem>): Int
    fun peekNextSequence(addedAtMs: Long): Int                          // 番号を進めずに「次の番号」を返す
    suspend fun update(id: String, transform: (PurchaseListItem) -> PurchaseListItem): Boolean
    suspend fun updateCondition(ids: Set<String>, condition: ListingConditionType): Boolean
    suspend fun remove(ids: Set<String>): Boolean
    suspend fun markListed(id: String, sku: String, nowMs: Long): Boolean
    fun contains(asin: String): Boolean                                 // 出品済みかどうかは区別しない
}
```

- `AppContainer` に `val listingSettings = ListingSettingsStore(prefs)` と `val purchaseList = PurchaseListStore(File(filesDir, "purchase_list"), prefs, analytics, review)` を足し、`init` で `appScope.launch { purchaseList.load() }` を呼ぶ(`history.load()` の隣)。
- 設定のキーは iOS と同じ名前にする(メモP 7.2 の表)。SKU の書式は `SkuGenerator.encode/decode`、プリセットは `apiJson` の `List<ShippingPreset>` を 1 キーに、仕入先は JSON の文字列配列を 1 キーに入れる。旧形式からの移行(`purchase.shippingDefault` など)は作らない。
- 保存ファイルは `directory/items.json`(`List<PurchaseListItem>` を `apiJson` で)。書き込みは一時ファイルに書いてから置き換える(`HistoryChunkStorage` の `write` と同じやり方)。すべての変更を 1 つの `Mutex` で直列にし、ファイルの読み書きは `io` で行う。
- **読めないファイルの扱い(iOS と変える点 4):** `load()` で JSON として読めなかったら、`items.json` を `items.corrupt-<epochMs>.json` に名前を変えてから空で始める(元のファイルを上書きしない)。名前を変えられなかったら、そのまま空で始めず、以後の保存をすべて失敗にする(壊れたファイルを上書きしないため)。
- **保存に失敗したとき:** メモリ(`items`)と枝番のカウンタを変えず、失敗を返す。
- 枝番(メモP 2.1): `today = SkuGenerator.dateString(draft.addedAt, zone)`、`effectiveLast = max(カウンタの日付が today ならカウンタの番号・違えば 0, items のうち skuSequenceDate == today の skuSequence の最大)`、次の番号は `effectiveLast + 1`。カウンタのキーは `purchaseList.skuSeqLastDate` / `purchaseList.skuSeqLastSequence`。採番と保存は同じ `Mutex` の中で行う。削除しても番号は詰めない。
- バックアップの規則は変えない(仕入れリストは利用者のデータなので、履歴と同じくバックアップに含める)。

- [ ] **Step 1: 失敗するテストを書く。**

`ListingSettingsStoreTest`(`InMemoryKeyValueStore`): 既定値(テンプレート 5 本の既定文は メモP 7.2 のとおり一字一句、SKU は `DEFAULT_FORMAT`、重複防止 true、FBA false、配送料を引く false、プリセットと仕入先は空、`lastCondition`・`lastSupplier`・`lastPurchasePrice` は null)/ 設定した値が、同じ `prefs` で作り直した store でも読める(全項目)/ `addPreset` は検証エラーのとき足さない・通ると足す・最初の 1 件は自動で選択・2 件目は選択を変えない・INCOME と COST は別々(同じ名前を両方に足せる)/ `removePreset` で選択中を消すと未選択(`selectedAmount == 0`)、選択中でないものを消しても選択は変わらない / `setPresetAmount` が金額だけ変える / `addSupplier("  A店 ")` は `"A店"` で入り、同じ名前の 2 回目と空白だけは false / `removeSupplier` / `setLastPurchasePrice(null)` でキーが消え、0 は 0 として残る / 壊れた JSON(プリセット・仕入先・SKU)は既定に戻る / 空にした SKU の書式は空のまま読める。

`SettingsStoreTest`(追記): `listingReady` は 連携あり・トークンあり・出品者 ID あり のときだけ true。出品者 ID が空白だけなら false。`clearSpapiLink()` で false。トークンだけ消えた状態(`needsSpApiRelink`)は false。

`PurchaseListStoreTest`(`TemporaryFolder`、`UnconfinedTestDispatcher`、zone `Asia/Tokyo`、`RecordingSink`):

| テスト | 期待 |
|---|---|
| `addInsertsAtTopAndPersists` | 2 件足すと後のものが先頭。作り直した store で `load()` すると同じ並びで読める |
| `addAssignsDailySequence` | 同じ日の 3 件に 1・2・3、`skuSequenceDate` が yyyyMMdd。翌日の追加日は 1 から |
| `sequenceSurvivesCounterLoss` | カウンタのキーを消しても、同じ日の次の番号は実データの最大 + 1 |
| `sequenceDoesNotReuseAfterRemove` | 3 を消したあとの次は 4 |
| `peekDoesNotAdvance` | `peekNextSequence` を何度呼んでも同じ値で、次の `add` がその値になる |
| `addRecordsAnalyticsAndReviewOncePerItem` | `add` 1 回で `purchase_list_added` が 1 件・`review.purchaseAddCount` が +1。`addAll` 3 件で 3 件ずつ |
| `addAllKeepsGivenOrderOnTop` | `[a, b, c]` を渡すと上から a, b, c、その下に既存。枝番は a=1, b=2, c=3 |
| `updateAndRemoveAndMarkListed` | `update` が 1 件だけ変える・無い ID は false / `updateCondition` / `remove` / `markListed` が `isListed`・`listedSku`・`listedAt` を入れる |
| `containsIgnoresListedState` | 出品済みの項目の ASIN でも true |
| `saveFailureLeavesMemoryUntouched` | 保存先のディレクトリを書き込めなくして(ファイルを同名で置くなど)`add` → null、`items` は変わらず、枝番も進まず、計測も出ない |
| `corruptFileIsMovedAsideNotOverwritten` | `items.json` に壊れた内容を置いて `load()` → `items` は空、`items.corrupt-*.json` が 1 つあり中身は元のまま。続けて `add` すると新しい `items.json` ができる |
| `concurrentAddsGetDistinctSequences` | `StandardTestDispatcher` で 2 つの `add` を同時に始めても、枝番が重ならず 2 件とも保存される |
| `loadIsIdempotent` | `load()` を 2 回呼んでも件数が増えない |

- [ ] **Step 2: テストが失敗することを確かめる。** Run: `./gradlew testDebugUnitTest --tests '*.store.ListingSettingsStoreTest' --tests '*.store.PurchaseListStoreTest' -q` — Expected: コンパイルエラー。
- [ ] **Step 3: 実装する。** `SettingsStore` に足すのは `listingReady` と `isListingReady` だけ(ほかの設定は `ListingSettingsStore`)。
- [ ] **Step 4: 全体を流す。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` — Expected: 失敗 0。
- [ ] **Step 5: コミット。** `README.md` への追記は不要。

---

### Task 3: API(手数料見積り・出品制限・出品)とエラーの文言、偽サーバー

**Files:**
- Modify: `P/api/ApiClient.kt`、`FS`
- Create: `P/api/ListingErrorText.kt`
- Test: `T/api/ApiClientListingTest.kt`、`T/api/ListingErrorTextTest.kt`
- 参照: `server/src/routes.js`(`requireProByoCredentials`、`/api/fees-estimate`、`/api/listings/restrictions`、`/api/listings`)、`server/test/listings-routes.test.js`(要求と応答の見本)、メモL 6 章、メモA 4 章

**Interfaces:**
- Consumes: Task 1 の `ListingConditionType`、`ListingRestrictionsResult`、`ListingSubmissionRequest`、`ListingSubmissionResult`、`FeesEstimateResult`。
- Produces:

```kotlin
// ApiClient
suspend fun feesEstimate(asin: String, price: Int, shipping: Int, fba: Boolean): FeesEstimateResult   // GET /api/fees-estimate?asin=&price=&shipping=&fba=1|0
suspend fun listingRestrictions(asin: String, condition: ListingConditionType): ListingRestrictionsResult // GET /api/listings/restrictions?asin=&condition=<wire>
suspend fun submitListing(request: ListingSubmissionRequest): ListingSubmissionResult                 // POST /api/listings(JSON 本文)

object ListingErrorText {
    const val RESULT_UNKNOWN = "通信がタイムアウトしました。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。"
    /** 画面に出す文言。秘密値・応答の全文は含めない。 */
    fun message(error: Throwable, isSubmission: Boolean): String
    /** 一括出品を止めるべき失敗か(その商品に固有でない失敗)。 */
    fun abortsRun(error: Throwable): Boolean
}
```

- 3 本とも課金の認証ヘッダーを付ける(`useAuthorizer = true`)。連携のヘッダー(トークンと出品者 ID)は既存の `buildRequest` が付ける。
- `submitListing` だけ、読み取りの待ちを 60 秒にした派生クライアント(`http.newBuilder().readTimeout(60, SECONDS)`。接続と書き込みは 10 秒のまま)で送る。**POST は 401 でも送り直さない**(既存の規則のまま。出品が Amazon に届いている可能性があるため)。
- 既存の `mapError` はそのまま使う(502 `fees_estimate_unavailable` は `ApiError.FeesEstimateUnavailable`、ほかは `ApiError.Http(status, body)`)。
- `ListingErrorText.message` の規則(上から順に当てはめる):

| 失敗 | 文言 |
|---|---|
| `ApiError.Underlying` で原因が時間切れ(`SocketTimeoutException`、`InterruptedIOException`)、かつ `isSubmission` | `RESULT_UNKNOWN` |
| `ApiError.Underlying`(それ以外) | `SearchErrorText.message(error)`(「インターネット接続がオフラインのようです。」など既存の文言) |
| `ApiError.FeesEstimateUnavailable` | `serverMessage`、無ければ「この商品の手数料情報を取得できませんでした。」 |
| `ApiError.Http` で status が 400・401・403・503、本文が JSON で `message` が空でない | その `message`(サーバーが書いた日本語。先頭 200 文字まで) |
| `ApiError.Http` で status が 502、本文が JSON で `message` が空でない | 「Amazonでの処理に失敗しました(」+ `message` の先頭 200 文字 + 「)」 |
| `ApiError.Http`(上に当てはまらない) | 「サーバーエラーが発生しました(<status>)。時間を空けてお試しください。」 |
| `ApiError.Decoding` | 「応答の解析に失敗しました。」 |
| そのほか | 「通信に失敗しました。時間を空けてお試しください。」 |

- `abortsRun` が true: `ApiError.Underlying`(通信の失敗・時間切れ)、`ApiError.InvalidBaseUrl`、`ApiError.Http` の 401・403・503。false: 400、502、`FeesEstimateUnavailable`、`Decoding`、そのほかの status。`CancellationException` はどちらの関数にも渡さない(呼び出し側がそのまま投げ直す)。
- 偽サーバー(`FS`)に足すもの。ゲートは本物と同じ順(GET 2 本は「入力の検証 → ゲート」、POST は「ゲート → 入力の検証」)。ゲート: Pro でない → 403 `plan_required`、連携のトークン無し → 403 `spapi_link_required`、出品者 ID 無し → 403 `seller_id_required`(`message` は メモL 6.1 の表のとおり)。

| パス | 既定の応答 | `/debug/listing?…` で切り替え |
|---|---|---|
| GET `/api/fees-estimate` | `{total, breakdown}`(販売手数料 15%・カテゴリ成約料 80・消費税 10%。`fba=1` なら `{"type":"fba","label":"FBA手数料","amount":434}` を足す) | `fees=unavailable`(502 `fees_estimate_unavailable`)、`fees=fail`(502 `fees_estimate_failed`)、`fees=ok` |
| GET `/api/listings/restrictions` | `{"restricted":false,"message":null,"approvalUrl":null}` | `restricted=1`(`message` と `approvalUrl` つき)、`restricted=0`、`restrictions=fail`(502 `restrictions_failed`)、`restrictions=ok` |
| POST `/api/listings` | 入力を本物と同じ規則で検証(400 `invalid_request`)し、`{"status":"ACCEPTED","submissionId":"fake-1","issues":[]}` | `submit=invalid`(200 で `status":"INVALID"` と issues 2 件)、`submit=fail`(502 `listing_failed`)、`submit=401`、`submit=ok`、`delay=N`(N 秒待ってから返す)、`invalid_asin=<ASIN>`(その ASIN だけ INVALID)|

偽サーバーの受信の表示には、パスと status だけを出す(ASIN・SKU・価格を出さない)。`FS` の冒頭のコメントに使い方を足す。

- [ ] **Step 1: 失敗するテストを書く。**

`ApiClientListingTest`(MockWebServer。後片付けは Global Constraints の順):

| テスト | 期待 |
|---|---|
| `feesEstimateSendsQueryAndParses` | パスとクエリが `/api/fees-estimate?asin=B00TEST&price=1500&shipping=300&fba=1`(fba=false なら `0`)。応答を `FeesEstimateResult` に読む |
| `restrictionsSendsWireCondition` | `condition=used_very_good`。`restricted`・`message`・`approvalUrl` を読む。`message` が null でも読める |
| `submitListingPostsJsonBody` | メソッド POST、`Content-Type` が JSON、本文のキーと値が要求と一致。応答の `status`・`issues` を読む |
| `listingCallsCarryBillingAndLinkHeaders` | 3 本とも `Authorization`・`X-Billing-Session`・`X-Spapi-Refresh-Token`・`X-Spapi-Seller-Id` が付く(連携済み・資格ありのとき)。未連携なら連携の 2 つは付かない |
| `getRetriesOnceOn401ButPostDoesNot` | `feesEstimate` は 401 のあと取り直して 1 回送り直す(要求 2 回)。`submitListing` は 401 で `ApiError.Http(401, …)` を投げ、要求は 1 回だけ |
| `submitListingUsesLongReadTimeout` | 読み取り 10 秒の `OkHttpClient` を渡しても、`submitListing` の呼び出しは 60 秒の設定で送られる(派生クライアントの `readTimeoutMillis` を、テスト用に公開した内部の値か、`Interceptor` で `chain.readTimeoutMillis()` を記録して確かめる)。`feesEstimate` は 10 秒のまま |
| `feesUnavailableMapsToDedicatedError` | 502 `{"error":"fees_estimate_unavailable","message":"…"}` → `ApiError.FeesEstimateUnavailable`。502 `fees_estimate_failed` → `ApiError.Http(502, …)` |
| `errorsNeverCarrySecretsInMessage` | 403 の失敗の `message`・`toString()` に、テストで使ったトークン・出品者 ID が含まれない |

`ListingErrorTextTest`: 上の表の各行を 1 件ずつ(403 `plan_required` → 「この機能はProプランでご利用いただけます。」、400 → サーバーの `message`、502 `listing_failed` で長い `message` → 「Amazonでの処理に失敗しました(」で始まり、括弧の中が 200 文字、502 で本文が HTML → 「サーバーエラーが発生しました(502)。…」、時間切れ かつ `isSubmission = true` → `RESULT_UNKNOWN`、時間切れ かつ false → 「要求がタイムアウトになりました。」、`UnknownHostException` → オフラインの文言)/ `abortsRun`: 通信の失敗・401・403・503 は true、400・502・`FeesEstimateUnavailable`・`Decoding` は false。

- [ ] **Step 2: テストが失敗することを確かめる。** Run: `./gradlew testDebugUnitTest --tests '*.api.ApiClientListingTest' --tests '*.api.ListingErrorTextTest' -q` — Expected: コンパイルエラー。
- [ ] **Step 3: 実装する。** JSON 本文つき・認証つきの POST は、既存の `exchange` に本文を渡す形で足す(`perform` の POST が本文を空に固定している箇所を、本文を受け取れるようにする。`resetQuota` の挙動は変えない)。
- [ ] **Step 4: 偽サーバーを足し、手で 3 本を確かめる。** `python3 android/scripts/fake_server.py` を起動し、`curl` で 3 本の既定の応答と、`/debug/listing` の切り替え(制限あり、INVALID、502、401)、ゲートの 403(認証なしの要求)を確かめる。終わったら自分の PID で止める。
- [ ] **Step 5: 全体を流してコミット。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` — Expected: 失敗 0。`README.md` への追記は不要。

---

### Task 4: 設定タブの「出品」節と 4 つの下位画面

**Files:**
- Modify: `P/ui/settings/SettingsTab.kt`、`RES/values/strings.xml`
- Create: `P/ui/settings/ListingTemplateSettingsScreen.kt`、`SkuFormatSettingsScreen.kt`、`ShippingPresetSettingsScreen.kt`、`SupplierSettingsScreen.kt`、`P/ui/settings/SkuFormatEdit.kt`、`P/ui/common/CompactNumberField.kt`
- Test: `T/ui/settings/SkuFormatEditTest.kt`、`T/ui/settings/SettingsRouteTest.kt`
- 参照: `IOS/Views/SettingsView.swift` の「出品」節、`ListingTemplateSettingsView.swift`、`SkuFormatSettingsView.swift`、`ShippingSettingsView.swift`、`PurchaseSettingsView.swift`(名前が違えば `IOS/Views/` で探す)、メモP 3.3・7.1・7.3〜7.5(文言は一字一句ここにある)

**Interfaces:**
- Consumes: Task 2 の `ListingSettingsStore`、`ShippingKind`。Task 1 の `SkuGenerator`、`SkuComponent`、`ShippingPresetInput`。既存の `SettingsRow`、`LockedSettingsRow`、`SettingsSwitchRow`、`SectionTitle`、`ProfitAlertInput.sanitize/commit`。
- Produces:

```kotlin
enum class SettingsRoute { LINK_BUTTONS, KEEPA_LINK, PROFIT_ALERT, LISTING_TEMPLATES, SKU_FORMAT, SHIPPING_PRESETS, SUPPLIERS;
    val requiresPro: Boolean }                           // LINK_BUTTONS 以外は true
object SkuFormatEdit {
    fun moveUp(format: List<SkuComponent>, index: Int): List<SkuComponent>      // 先頭・範囲外はそのまま
    fun moveDown(format: List<SkuComponent>, index: Int): List<SkuComponent>    // 末尾・範囲外はそのまま
    fun removeAt(format: List<SkuComponent>, index: Int): List<SkuComponent>
    fun replaceText(format: List<SkuComponent>, index: Int, value: String): List<SkuComponent>  // その位置が Text のときだけ。値は sanitizeText を通す
    fun preview(format: List<SkuComponent>, nowMs: Long, zone: ZoneId): String  // ASIN=B00EXAMPLE、JAN なし、枝番 1、数量 3
}
@Composable fun CompactNumberField(value: Int, onCommit: (Int) -> Unit, modifier: Modifier = Modifier, placeholder: String = "")
```

- 「出品」節は「検索」節と「サポート」節の間に置く。Pro: 「出品説明文テンプレート」「SKUフォーマット」(下位画面へ)、スイッチ「FBAを利用」、スイッチ「配送料を引いた最安値自動入力」と注記、「送料設定」「仕入先」(下位画面へ)。Pro でない: `LockedSettingsRow("アプリ内出品はProで")` → `container.paywall.show(PaywallTrigger.LISTING_LOCK)`。
- Pro でなくなったら下位画面を閉じる既存の `LaunchedEffect(isPro)` は、`route?.requiresPro == true` で判定する形に直す。
- 4 画面とも ViewModel を作らず、`ProfitAlertSettingsScreen` と同じく store を直接読む・書く(引数は `(store: ListingSettingsStore, onBack: () -> Unit, modifier: Modifier)`)。**文字の入力欄は、画面の中に持った文字列(`rememberSaveable`)を表示に使い、変更のたびに store へ書く**(store の値を入力欄に直結しない。日本語の変換中に文字が飛ぶのを避ける)。
- 説明文テンプレート: 見出し 5 つ(新品〜可)と複数行の入力欄(最小の高さ 80dp)、最後に注記。
- SKU フォーマット: プレビュー(等幅。40 文字を超えたら赤い注意)、部品の一覧(各行に「上へ」「下へ」「削除」のアイコンボタン。先頭の「上へ」と末尾の「下へ」は無効。自由文字の行は押すと編集のダイアログ、空なら「(未入力)」。枝番の行には注記)、「部品を追加」のメニュー(8 種)、「SKU重複時の出品を防ぐ」のスイッチと注記。自由文字の編集は、見出し「自由文字を編集」、説明「自由文字(A-Za-z0-9._-のみ、10文字まで)」、入力のたびに `SkuGenerator.sanitizeText`、ボタンは「完了」「キャンセル」。アイコンボタンには読み上げ用の名前(「上へ移動」「下へ移動」「削除」)を付ける。
- 送料設定: 注意文、「配送料」と「発送費用」の 2 節。各行は 選択の丸 + 名前 + `CompactNumberField` + 「円」 + 削除ボタン(行を押すと選択。削除は確認なし)。「追加」でダイアログ(見出し「配送料を追加」/「発送費用を追加」、名前と金額、「キャンセル」「OK」。OK で `addPreset` を呼び、エラーが返ったら閉じずに該当の欄の下へ赤字で出す。欄を直したらその欄のエラーを消す。外側を押しても閉じない)。
- 仕入先: 登録済みの一覧(各行に削除ボタン)、末尾に入力欄(「仕入先を追加」、キーボードの確定で追加)と追加ボタン。足せたら入力欄を空にする。
- `CompactNumberField` は数字だけ・9 桁までの小さい入力欄で、フォーカスが外れたとき・キーボードの「完了」・画面を離れるときに確定する(空なら直前の値に戻す)。`ProfitAlertSettingsScreen` の `NumberRow` と同じ確定の規則だが、既存の `NumberRow` は動かさない。

- [ ] **Step 1: 失敗するテストを書く。** `SkuFormatEditTest`: `moveUp`/`moveDown` が隣と入れ替える・端と範囲外では同じ内容を返す / `removeAt` / `replaceText` は Text の位置だけ置き換え、値は 10 文字・使える文字だけになる。Text でない位置は変えない / `preview(DEFAULT_FORMAT, 2026-08-07 の昼, 東京)` = `AMLZ-20260807001`、`[ProductCode, Quantity]` = `B00EXAMPLE3`。`SettingsRouteTest`: `requiresPro` が LINK_BUTTONS だけ false。
- [ ] **Step 2: テストが失敗することを確かめる。** Run: `./gradlew testDebugUnitTest --tests '*.ui.settings.SkuFormatEditTest' --tests '*.ui.settings.SettingsRouteTest' -q` — Expected: コンパイルエラー。
- [ ] **Step 3: 実装する。** 文言は メモP のとおり `strings.xml` に置く。
- [ ] **Step 4: 全体を流す。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` — Expected: 失敗 0。
- [ ] **Step 5: エミュレータで確かめる。** 偽サーバーに向けて起動し、偽の購入で Pro にして、設定タブで次を確かめて画面を保存する(作業フォルダの `screens/t4-*.png`): 「出品」節の 6 行 / テンプレートを書き換えてアプリを再起動しても残る(日本語の変換入力で文字が飛ばない)/ SKU の部品を足す・上下に動かす・消すとプレビューが変わる、41 文字以上で赤い注意 / 送料の追加(空の名前・重複・空の金額でエラー、0 円は通る、1 件目は自動で選択、選択中を消すと未選択)/ 仕入先の追加と削除 / Pro でない状態では鍵つきの 1 行だけで、押すとペイウォール / 文字の大きさを最大にして行が切れない。
- [ ] **Step 6: コミット。** `README.md` の「## 実装履歴」先頭に 1 行(Android: 設定に「出品」節)を足して同じコミットに入れる。

---

### Task 5: 仕入れフォームの ViewModel

**Files:**
- Create: `P/store/PurchaseFormRequest.kt`、`P/ui/purchase/PurchaseFormViewModel.kt`
- Test: `T/ui/purchase/PurchaseFormViewModelTest.kt`
- 参照: `IOS/Views/PurchaseFormView.swift`(ViewModel の部分)、メモP 3.4・4.3〜4.7

**Interfaces:**
- Consumes: Task 1 の `ListingMath`、`SkuGenerator`、`PurchaseListItem`。Task 2 の `PurchaseListStore`、`ListingSettingsStore`、`SettingsStore.listingReady`。Task 3 の `ApiClient.feesEstimate` / `listingRestrictions`、`ListingErrorText`。既存の `EntitlementStore.isPro`、`ProfitAlertInput.sanitize`。
- Produces:

```kotlin
sealed interface PurchaseFormRequest {                   // P/store
    val key: String
    data class New(val draft: PurchaseListItem) : PurchaseFormRequest { override val key get() = "new:" + draft.id }
    data class Edit(val itemId: String) : PurchaseFormRequest { override val key get() = "edit:$itemId" }
}

class PurchaseFormViewModel(
    request: PurchaseFormRequest, purchaseList: PurchaseListStore, listingSettings: ListingSettingsStore,
    settings: SettingsStore, entitlements: EntitlementStore, api: ApiClient,
    zone: ZoneId = ZoneId.systemDefault(), feeDebounceMs: Long = 500,
) : ViewModel() {
    sealed interface FeesState {
        data object Idle : FeesState
        data object Loading : FeesState
        data class Loaded(val total: Int, val breakdown: List<FeeLine>, val isEstimate: Boolean, val fbaNeedsLink: Boolean) : FeesState
        data class Unavailable(val message: String) : FeesState
    }
    sealed interface RestrictionState {
        data object Hidden : RestrictionState
        data object Checking : RestrictionState
        data object Allowed : RestrictionState
        data class Restricted(val approvalUrl: String?) : RestrictionState
        data object Failed : RestrictionState
    }
    data class UiState(
        val isNew: Boolean, val item: PurchaseListItem?,                 // 見出しの表示用。編集で項目が見つからなければ null
        val priceText: String, val purchasePriceText: String, val shippingIncome: Int, val shippingCost: Int,
        val condition: ListingConditionType, val conditionNote: String, val sku: String, val quantity: Int, val useFba: Boolean,
        val purchaseDate: Long, val supplier: String?, val supplierOptions: List<String>, val memo: String,
        val fees: FeesState, val grossProfit: Int?, val restriction: RestrictionState,
        val skuWarning: String?, val canSave: Boolean, val isSaving: Boolean, val saveFailed: Boolean, val isDone: Boolean,
    )
    val uiState: StateFlow<UiState>
    fun onShown()                                        // 最初の 1 回だけ、出品制限の確認と手数料の取得を始める
    fun setPriceText(text: String); fun setPurchasePriceText(text: String)
    fun setCondition(condition: ListingConditionType); fun setConditionNote(text: String)
    fun setSku(text: String); fun setQuantity(quantity: Int)             // 1〜99 に丸める
    fun setUseFba(value: Boolean); fun setPurchaseDate(epochMs: Long)
    fun setSupplier(name: String?); fun setMemo(text: String)
    fun retryRestriction(); fun save(); fun dismissSaveError()
    fun onClosed()                                       // 進行中の通信と待ちを取り消す
}
```

- 初期値・コンディション変更・FBA の切り替え・保存の規則は メモP 4.3・4.6 の表のとおり(新規のコンディションの既定は「非常に良い」、編集で値が無いときは「良い」。価格の自動入力は新規だけ。コンディションを変えると説明文は常にテンプレートで上書き)。
- 価格の欄は文字列で持ち、`ProfitAlertInput.sanitize`(数字だけ・9 桁)を通す。空は「未入力」、`"0"` は 0。
- SKU: 新規の初期値は `SkuGenerator.build(書式, draft.addedAt, zone, asin, jan = draft.scannedCode, sequence = purchaseList.peekNextSequence(draft.addedAt), quantity = 1)`。編集は保存済みの `sku`、無ければ `SkuGenerator.forItem`。数量を変えたとき、いまの SKU が「直近に自動で作った値」と同じ文字列のときだけ作り直す(手で直したら以後は作り直さない。同じ文字列に戻せばまた自動になる)。編集での「直近に自動で作った値」の初期値は `SkuGenerator.forItem(書式, item.copy(sku = null), zone)`。
- `skuWarning`: 前後の空白を除いた SKU が空でなく `SkuGenerator.isValidForListing` が false のとき「SKUは半角の英数字と . _ - で、40文字以内にしてください(このままでは出品できません)」。保存は止めない。
- 手数料(メモP 4.4): 価格が未入力 → `Idle`。Pro かつ `listingReady` でない → 通信せず概算(`Loaded(isEstimate = true, fbaNeedsLink = useFba)`)。そうでなければ `Loading` → `api.feesEstimate(asin, price, shippingIncome, useFba)` → `Loaded(isEstimate = false)`。`ApiError.FeesEstimateUnavailable` → `Unavailable(ListingErrorText.message(e, false))`(概算に逃がさない)。そのほかの失敗 → 概算。価格を変えたときは `feeDebounceMs` 待って最後の 1 回だけ、FBA の切り替えと `onShown` はすぐ取得する。古い応答が新しい結果を上書きしないよう、世代番号で捨てる。
- 粗利益は `ListingMath.grossProfit`(手数料が `Loaded` のときだけ値が出る)。
- 出品制限(メモP 4.7): Pro かつ `listingReady` のときだけ確かめ、そうでなければ `Hidden`。`onShown` とコンディション変更のたびに `Checking` → 結果。失敗は `Failed`(保存は止めない)。古い応答は世代番号で捨てる。
- 保存: `canSave` = SKU(前後の空白を除く)が空でない かつ 保存中でない。新規は `purchaseList.add(下書きに入力を詰めたもの)`、編集は `purchaseList.update`。**保存できたときだけ** `setLastCondition`・`setLastSupplier`(仕入先があるとき)・`setLastPurchasePrice`(未入力なら消す)を行い、`isDone = true`。失敗したら `saveFailed = true` で画面を閉じない。SKU は前後の空白を除き、メモは前後の空白と改行を除いて空なら null、説明文はそのまま。
- 編集で項目が見つからない(別の操作で消えた)ときは `item = null`・`isDone = true`。

- [ ] **Step 1: 失敗するテストを書く。** `PurchaseFormViewModelTest`(`StandardTestDispatcher`、MockWebServer はパス別に返す `Dispatcher`、保存先は `TemporaryFolder`。Pro と連携の作り方は `SearchViewModelTest` に合わせる):

| テスト | 期待 |
|---|---|
| `newFormInitialValues` | コンディション「非常に良い」、説明文はそのテンプレート、数量 1、SKU は `AMLZ-<追加日>001`、配送料・発送費用は選択中のプリセットの額、仕入れ価格は前回の値、仕入先は前回の値(一覧に無ければ未選択)、仕入れ日は下書きの追加日 |
| `newFormUsesLastConditionAndFbaDefault` | `lastCondition` が「良い」ならそれ。FBA の既定が入 → 配送料・発送費用は 0 |
| `newFormAutoFillsPrice` | offers の中古の最安(送料込み)が入る。「配送料を引く」が入で配送料 300 → 300 引いた額。FBA 入なら引かない |
| `editFormKeepsSavedValuesAndDoesNotAutoFill` | 保存値がそのまま出る。価格が無い項目は空のまま。コンディションが無い項目は「良い」 |
| `conditionChangeOverwritesNoteAndRecalculatesPriceOnlyWhenNew` | 説明文は新規・編集とも上書き。価格は新規だけ再計算 |
| `fbaToggleUpdatesShipping` | 新規: 入で 0、切でプリセットの額。編集: 切で「開いた時点の値」に戻る。「配送料を引く」が入の新規で、再計算の結果が無いときは手入力の価格を消さない |
| `skuRegeneratesOnlyWhileUntouched` | 数量 1→3 で、数量の部品を含む書式なら SKU が変わる。手で直したあとは変わらない。元の文字列に戻すとまた変わる |
| `skuWarningForInvalidSku` | 41 文字・全角入りで注意が出て、`canSave` は true のまま。空なら注意なしで `canSave` が false |
| `feesUseEstimateWhenNotListingReady` | Pro でない・未連携・出品者 ID なしのそれぞれで、通信せず概算(要求 0 本)。FBA 入なら `fbaNeedsLink` |
| `feesCallApiWhenListingReady` | 要求のクエリが価格・配送料・fba と一致し、`Loaded(isEstimate = false)` |
| `feesUnavailableIsShownNotEstimated` | 502 `fees_estimate_unavailable` → `Unavailable`。502 `fees_estimate_failed`・通信の失敗 → 概算 |
| `feesAreDebouncedAndStaleResultsDropped` | 価格を続けて 3 回変えると、500ms 後に要求は 1 本。遅い応答が、あとから始めた取得の結果を上書きしない |
| `grossProfitFollowsInputs` | 価格・仕入れ価格・手数料がそろうと値が出て、数量 2 で 2 倍。価格を消すと null |
| `restrictionStates` | Pro でない・出品できる状態でない → `Hidden`(要求 0 本)。制限なし → `Allowed`。制限あり → `Restricted(approvalUrl)`。502 → `Failed`、`retryRestriction` でやり直す。コンディションを変えると、その `wire` で確かめ直す |
| `saveNewAddsItemAndRemembersChoices` | 一覧の先頭に入り、入力した値が入っている。`lastCondition`・`lastSupplier`・`lastPurchasePrice` が更新され、`isDone` |
| `saveEditUpdatesOnlyEditableFields` | ASIN・商品名・追加日・枝番は変わらない |
| `saveTrimsSkuAndMemo` | SKU の前後の空白が取れ、空白だけのメモは null |
| `saveClearsLastPurchasePriceWhenEmpty` | 仕入れ価格を空で保存すると前回の値が消える |
| `doubleSaveAddsOnce` | `save()` を続けて 2 回呼んでも 1 件だけ入る |
| `saveFailureKeepsFormOpen` | 保存先を書けなくすると `saveFailed`、`isDone` は false、`lastCondition` などは変わらない |
| `editOfMissingItemClosesImmediately` | 無い ID で `isDone` |
| `onClosedCancelsPendingWork` | 待ち中の手数料の取得が、`onClosed` のあと要求を出さない |

- [ ] **Step 2: テストが失敗することを確かめる。** Run: `./gradlew testDebugUnitTest --tests '*.ui.purchase.PurchaseFormViewModelTest' -q` — Expected: コンパイルエラー。
- [ ] **Step 3: 実装する。**
- [ ] **Step 4: 全体を流してコミット。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` — Expected: 失敗 0。`README.md` への追記は不要。

---

### Task 6: 仕入れフォームの画面と「仕」ボタンからの入口

**Files:**
- Create: `P/ui/purchase/PurchaseFormScreen.kt`、`P/store/PurchaseEntry.kt`
- Modify: `P/store/AppNavigation.kt`、`P/AppContainer.kt`、`P/ui/RootScreen.kt`、`P/ui/links/LinkButtonsRow.kt`、`P/ui/links/LinkUrlBuilder.kt`(必要なら)、`P/ui/search/LatestResultCard.kt`、`P/ui/search/SearchTab.kt`、`P/ui/products/ProductDetailScreen.kt`、`RES/values/strings.xml`
- Test: `T/store/PurchaseEntryTest.kt`、`T/store/AppNavigationTest.kt`(追記。無ければ作る)、`T/ui/search/LinksFitBesideTest.kt`(見直し)
- 参照: `IOS/Views/PurchaseFormView.swift`(画面の部分)、`IOS/Views/SearchTabView.swift` 957〜977 行、`IOS/Views/ResultCardActionButtons.swift`(「仕」の鍵と追加済みの見た目)、メモP 4.1・4.2・4.4・4.7・8 章

**Interfaces:**
- Consumes: Task 5 の `PurchaseFormViewModel`、`PurchaseFormRequest`。Task 1 の `PurchaseListItem.draft`。Task 2 の `PurchaseListStore`。既存の `ProductSummaryHeader`、`PaywallController`、`openInBrowser`。
- Produces:

```kotlin
// AppNavigation
val purchaseForm: StateFlow<PurchaseFormRequest?>
fun openPurchaseForm(request: PurchaseFormRequest)       // すでに開いていれば無視
fun closePurchaseForm()

enum class PurchaseButtonState { HIDDEN, LOCKED, AVAILABLE, ADDED }
class PurchaseEntry(
    private val purchaseList: PurchaseListStore, private val navigation: AppNavigation, private val paywall: PaywallController,
    private val isPro: () -> Boolean, private val newId: () -> String = { UUID.randomUUID().toString() }, private val nowMs: () -> Long = System::currentTimeMillis,
) {
    fun buttonState(asin: String?, isPro: Boolean, items: List<PurchaseListItem>): PurchaseButtonState
    fun onTap(result: SearchResult, scannedCode: String)                 // 検索結果カードから
    fun onTap(history: ScanHistoryItem)                                  // 商品詳細から
}
// LinkButtonsRow: 引数 onPurchaseTap: (() -> Unit)? を、purchaseState: PurchaseButtonState = HIDDEN と onPurchaseTap: () -> Unit = {} に置き換える
// AppContainer: val purchaseEntry: PurchaseEntry
```

- `buttonState`: ASIN が無い → `HIDDEN`、Pro でない → `LOCKED`、一覧に同じ ASIN がある → `ADDED`、それ以外 → `AVAILABLE`。
- `onTap`: Pro でない → `paywall.show(PaywallTrigger.PURCHASE_LIST_LOCK)`。Pro で追加済み → 何もしない。Pro で未追加 → 下書きを作って `navigation.openPurchaseForm(New(draft))`(下書きが null なら何もしない)。検索結果からの下書きの `offers` は `result.offers`。
- 「仕」ボタンの見た目: `LOCKED` は右上に小さい鍵、読み上げは「仕入れリストへ追加(Proで利用できます)」。`ADDED` は灰色のチェックで押せない、読み上げは「仕入れリストに追加済み」。`LatestResultCard` のボタン数の計算と `LinkUrlBuilder.isVisible` に「仕」が出る場合(`purchaseState != HIDDEN`)を反映する。
- フォームは `RootScreen` の末尾に、連携画面(`AmazonLinkScreen`)と同じ設定の全画面 `Dialog` で出す(`purchaseForm` が非 null のとき)。ViewModel は `viewModel(key = request.key, factory = …)` で作り、閉じるときに `onClosed()` を呼ぶ。`uiState.isDone` になったら `navigation.closePurchaseForm()`。
- 検索タブのカメラを動かす条件(`SearchTab.kt` の `ScannerView(isActive = …)`)に「`purchaseForm` が null」を足す。
- 画面の並びは メモP 4.2 のとおり。上の帯: 題「仕入れ内容」、左は新規なら「キャンセル」・編集なら戻る矢印、右は緑のチェック(読み上げ「保存」、`canSave` が false なら無効)。戻るボタンは保存せずに閉じる(確認なし。iOS と同じ)。
  - 商品の見出しは `ProductSummaryHeader`(右下のラベルは「仕入れ日」、日付は編集中の仕入れ日)。その下に出品制限の行(メモP 4.7 の 4 状態。`Hidden` なら行ごと出さない。「許可を申請」は `openInBrowser`、「再確認」は `retryRestriction`)。
  - 「出品内容」: 出品価格(数字のキーボード、「円」)、配送料(読み取り専用)、仕入れ価格、粗利益(押すと明細が開く。明細と手数料の行は メモP 4.4 のとおり。費用は赤、概算には「(概算)」、`fbaNeedsLink` なら「FBA手数料」に「連携が必要」)、コンディション(メニュー)、コンディション説明(複数行)、SKU(下に `skuWarning`)、数量(「−」「+」のボタン。読み上げ「数量を減らす」「数量を増やす」)、「FBAを利用」。
  - 「仕入れ情報」: 仕入れ日(押すと Material 3 の日付の選択 → 時刻の選択の順に出す)、仕入先(メニュー。先頭は「未選択」)、メモ(複数行)。
  - 文字の入力欄は Task 4 と同じく、画面の中の文字列を表示に使い、変更のたびに ViewModel へ渡す。全体は縦スクロールで、キーボードに隠れない(`imePadding`)。
  - `saveFailed` のとき: ダイアログ「保存できませんでした。端末の空き容量を確認して、もう一度お試しください。」「閉じる」。

- [ ] **Step 1: 失敗するテストを書く。** `PurchaseEntryTest`: `buttonState` の 4 通り(ASIN が空文字も `HIDDEN`、出品済みの項目と同じ ASIN も `ADDED`)/ Pro でない `onTap` → ペイウォールが `PURCHASE_LIST_LOCK` で開き(`RecordingSink` に `paywall_shown`)、フォームは開かない / Pro で未追加 → `purchaseForm` が `New` で、下書きに ASIN・手数料率・送料込み最安値が入っている / Pro で追加済み → 何も起きない / ASIN の無い結果 → 何も起きない / 履歴からの `onTap` も同じ規則。`AppNavigationTest`: 開いている間の 2 回目の `openPurchaseForm` は無視、`closePurchaseForm` で null。`LinksFitBesideTest`: 「仕」が出るとき(既定の 4 つ = 仕・a・m・R)のボタン数が 4 で数えられる。
- [ ] **Step 2: テストが失敗することを確かめる。** Run: `./gradlew testDebugUnitTest --tests '*.store.PurchaseEntryTest' --tests '*.store.AppNavigationTest' --tests '*.ui.search.LinksFitBesideTest' -q` — Expected: コンパイルエラー。
- [ ] **Step 3: 実装する。**
- [ ] **Step 4: 全体を流す。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` — Expected: 失敗 0。
- [ ] **Step 5: エミュレータで確かめる。** 画面を `screens/t6-*.png` に保存する: Pro でない状態で検索 → 「仕」に鍵、押すとペイウォール / 偽の購入で Pro → 「仕」を押すとフォームが開き、裏でカメラが止まっている / 未連携では手数料が「(概算)」、出品制限の行は出ない / 連携して開き直すと「✅出品可能です」と見積りの手数料。`/debug/listing?restricted=1` で「⚠️出品制限により出品不可」と「許可を申請」、`restrictions=fail` で「再確認」、`fees=unavailable` でサーバーの文言 / 価格・数量・FBA を変えると粗利益が変わる / 日付と時刻を選べる / 保存すると閉じ、同じ商品の「仕」が灰色のチェックになる / 商品詳細の「仕」からも同じ / キーボードを出しても入力中の欄が隠れない、文字の大きさ最大と小さい画面(`wm size 720x1280`)で切れない / TalkBack 用の名前(`uiautomator dump` で、保存・数量の 2 つのボタン・「仕」の 3 状態)。
- [ ] **Step 6: コミット。** `README.md` の「## 実装履歴」先頭に 1〜2 行(Android: 仕入れフォームと「仕」ボタン)を足して同じコミットに入れる。

---

### Task 7: 仕入れタブ(一覧・検索・選択・削除・コンディション変更)と、履歴からの一括追加

**Files:**
- Modify: `P/ui/purchase/PurchaseTab.kt`(書き直し)、`P/ui/products/ProductsViewModel.kt`、`P/ui/products/ProductsTab.kt`、`RES/values/strings.xml`
- Create: `P/ui/purchase/PurchaseViewModel.kt`、`P/ui/purchase/PurchaseListFilter.kt`、`P/ui/purchase/PurchaseListRow.kt`
- Test: `T/ui/purchase/PurchaseListFilterTest.kt`、`T/ui/purchase/PurchaseRowTextTest.kt`、`T/ui/purchase/PurchaseViewModelTest.kt`、`T/ui/products/ProductsViewModelTest.kt`(追記)
- 参照: `IOS/Views/PurchaseTabView.swift`、`IOS/Views/ProductsTabView.swift` 255〜380 行、メモP 5.1〜5.3・5.5、既存の `ProductsTab.kt`(選択モードと `SelectionBar` の作り)

**Interfaces:**
- Consumes: Task 2 の `PurchaseListStore`、`SettingsStore.spApiLinkUsable` / `listingReady`。Task 6 の `AppNavigation.openPurchaseForm`。Task 1 の `PurchaseListItem.draft(history, …)`。
- Produces:

```kotlin
enum class PurchaseSegment { UNLISTED, LISTED }
object PurchaseListFilter {
    /** 先にタブで分け、次に検索語(前後の空白を除く。空なら全件)で絞る。商品名と JAN は小文字にして部分一致、日付は仕入れ日を M/d にした文字列の部分一致。 */
    fun apply(items: List<PurchaseListItem>, segment: PurchaseSegment, query: String, zone: ZoneId): List<PurchaseListItem>
}
object PurchaseRowText {
    fun title(item: PurchaseListItem): String            // 無ければ「(タイトル不明)」
    fun jan(item: PurchaseListItem): String              // 無ければ「-」
    fun rank(item: PurchaseListItem): String?            // 「1234位」(桁区切りなし)
    fun condition(item: PurchaseListItem): String        // 無ければ「良い」
    fun price(item: PurchaseListItem): String?           // 「出品価格:¥1500」(桁区切りなし)
    fun quantity(item: PurchaseListItem): String         // 「数量:1」
    fun sku(item: PurchaseListItem): String?             // sku ?: listedSku があれば「SKU:…」
    fun purchaseDate(item: PurchaseListItem, zone: ZoneId): String       // 「仕入れ日:8/7 14:05」
}
enum class LinkNotice { NEEDS_LINK, NEEDS_RELINK }
class PurchaseViewModel(purchaseList: PurchaseListStore, settings: SettingsStore, entitlements: EntitlementStore, navigation: AppNavigation, zone: ZoneId = ZoneId.systemDefault()) : ViewModel() {
    data class UiState(
        val isLoaded: Boolean, val isListEmpty: Boolean, val segment: PurchaseSegment, val query: String,
        val visible: List<PurchaseListItem>, val isSelecting: Boolean, val selectedIds: Set<String>,
        val showsDeleteConfirm: Boolean, val linkNotice: LinkNotice?, val canBulkList: Boolean, val storageFailed: Boolean,
    ) { val selectedVisible: List<PurchaseListItem> }                    // visible の順で、選択中のものだけ
    val uiState: StateFlow<UiState>
    fun setQuery(query: String); fun setSegment(segment: PurchaseSegment)
    fun enterSelection(); fun exitSelection(); fun toggle(id: String); fun toggleSelectAll()
    fun requestDelete(); fun cancelDelete(); fun confirmDelete()
    fun changeCondition(condition: ListingConditionType)
    fun removeOne(id: String); fun onRowTap(item: PurchaseListItem)
    fun clearSelection(); fun dismissStorageError(); fun onBack(): Boolean
}
// ProductsViewModel に足す(コンストラクタに purchaseList、entitlements、paywall、newId、nowMs を足す)
data class BulkAddResult(val added: Int, val skipped: Int, val failed: Boolean)
fun addSelectedToPurchaseList()                          // UiState.bulkAddResult に結果を入れる
fun dismissBulkAddResult()
```

- **選択の規則(iOS と変える点 2):** `selectedIds` は常に `visible` の ID の部分集合に保つ。検索語が変わったとき・一覧が変わったとき(削除、出品済みへの移動)は、見えなくなった ID を選択から外す。タブを切り替えたら選択を空にする(選択モードは続ける)。「すべて選択」は `visible` の全部、全部選択中なら「全解除」。
- 削除は確認(「選択した{n}件を削除しますか?」「削除」「キャンセル」)のあと `remove`、終わったら選択モードを抜ける。コンディション変更はメニューで選んだ瞬間に `updateCondition`(確認なし。説明文は変えない)。行の横スワイプ(Material 3 の `SwipeToDismissBox`、右から左)は確認なしで 1 件削除、選択モード中は無効。保存に失敗したら `storageFailed`(ダイアログ「保存できませんでした。端末の空き容量を確認して、もう一度お試しください。」)。
- 行を押す: 選択モードなら選択の切り替え、そうでなければ `navigation.openPurchaseForm(Edit(item.id))`(Pro でなくても、出品済みでも開ける)。
- `linkNotice`: Pro かつ 未連携 → `NEEDS_LINK`(「出品するには設定タブでAmazon連携(SP-API)が必要です。」)。Pro かつ 連携済み かつ 出品できる状態でない → `NEEDS_RELINK`(「出品にはAmazon連携のやり直しが必要です(設定タブ→Amazon連携)」)。Pro でなければ null。`canBulkList` = Pro かつ `listingReady`。
- 画面: 一覧が空(全体で 0 件)なら空の表示だけ(「仕入れリストは空です」「検索タブのスキャン結果カードから追加できます(Pro)」)。そうでなければ 上の行(検索欄「タイトル、月/日、JANで検索」と「選択」。選択モードでは 戻る・「すべて選択/全解除」・削除・コンディション変更)→ 「未出品 / 出品済み」の切り替え → 案内 → 一覧(絞り込み後が空なら「未出品の商品はありません」/「出品済みの商品はありません」)→ 下の広告枠(今のまま)。読み込みが終わるまでは空の表示を出さない。戻るボタンは `onBack()`(削除の確認 → 選択モードの順に 1 段)。CSV と出品のボタンは Task 8・Task 10 で足す。
- 履歴からの一括追加: 履歴の選択バーの削除の隣に、カートに足すアイコンのボタン(読み上げ「仕入れリストへ追加」)。Pro でない → 鍵つきで常に押せ、`paywall.show(PaywallTrigger.BULK_ADD_TO_PURCHASE_LIST_LOCK)`。Pro → 選択 0 件なら無効。処理: 選択中の履歴を表示順に見て、ASIN が無いもの・すでに一覧にある ASIN・この選択の中で 2 回目以降の同じ ASIN を飛ばし、残りを下書きにして `purchaseList.addAll`。結果のダイアログ: 題「追加が完了しました」、本文「{n}件を仕入れリストへ追加しました」、飛ばしたものがあれば改行して「({m}件は追加済み/ASINなしのためスキップ)」。足すものがあったのに保存できなかったとき: 「仕入れリストへ保存できませんでした。」。追加後に選択を残すかどうかは iOS に合わせる。

- [ ] **Step 1: 失敗するテストを書く。**

`PurchaseListFilterTest`: タブで分かれる / 商品名は大文字小文字を区別しない / JAN は `isbn13` 優先で部分一致 / 日付は `8/7` で当たり `08/07` では当たらない、仕入れ日が無ければ追加日 / 前後の空白は無視、空白だけなら全件 / 並びは元のまま。`PurchaseRowTextTest`: 上の各関数の文言(値が無い場合を含む)。

`PurchaseViewModelTest`:

| テスト | 期待 |
|---|---|
| `emptyAndLoadedFlags` | 読み込み前は `isLoaded` false、0 件で `isListEmpty` |
| `segmentSwitchClearsSelection` | タブを変えると選択が空になり、選択モードは続く |
| `queryChangeDropsHiddenSelection` | 3 件選択 → 1 件だけ当たる検索語 → `selectedIds` はその 1 件。検索語を消しても戻らない |
| `selectAllCoversOnlyVisible` | 絞り込み中の「すべて選択」は見えている分だけ。もう一度で全解除 |
| `deleteRemovesOnlySelectedVisibleAndExitsSelection` | 絞り込み前に選んだ見えない項目は残る。終わると選択モードを抜ける |
| `changeConditionAffectsOnlySelectedVisible` | 説明文は変わらない |
| `listedItemsLeaveSelection` | 選択中の項目を `markListed` すると、未出品タブの `visible` と `selectedIds` から消える |
| `rowTapOpensEditOnlyWhenNotSelecting` | 通常は `purchaseForm` が `Edit(id)`、選択モードでは選択の切り替えだけ |
| `linkNoticeAndCanBulkList` | Pro でない → null / false。Pro・未連携 → `NEEDS_LINK`。Pro・出品者 ID なし → `NEEDS_RELINK`。Pro・出品できる → null / true |
| `storageFailureIsSurfaced` | 保存先を書けなくして削除 → `storageFailed`、一覧は変わらない |
| `onBackOrder` | 削除の確認 → 選択モード → false |

`ProductsViewModelTest`(追記): Pro でない → ペイウォールが `BULK_ADD_TO_PURCHASE_LIST_LOCK` で開き、何も足されない / Pro: 4 件(ASIN なし 1、追加済み 1、同じ ASIN が 2)を選ぶ → 1 件だけ入り `BulkAddResult(1, 3, false)` / 足された項目は表示順のまま上に並び、コンディション・価格・SKU は null / `purchase_list_added` が足した件数だけ出る / 保存の失敗 → `failed = true`。

- [ ] **Step 2: テストが失敗することを確かめる。** Run: `./gradlew testDebugUnitTest --tests '*.ui.purchase.*' --tests '*.ui.products.ProductsViewModelTest' -q` — Expected: コンパイルエラー。
- [ ] **Step 3: 実装する。**
- [ ] **Step 4: 全体を流す。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` — Expected: 失敗 0。
- [ ] **Step 5: エミュレータで確かめる。** 画面を `screens/t7-*.png` に保存する: 空の表示 / 3 件足して一覧の行(4 段の文言)/ 検索(商品名・`M/d`・JAN)/ 選択モードで絞り込むと件数が減る / 削除の確認と削除 / コンディション変更 / 横スワイプの削除 / 行を押して編集し、保存すると行が変わる / Pro・未連携の案内 / 履歴の一括追加(Pro でない → ペイウォール、Pro → 結果のダイアログ、仕入れタブに並ぶ)/ アプリを再起動しても一覧が残る / 文字の大きさ最大と小さい画面。
- [ ] **Step 6: コミット。** `README.md` の「## 実装履歴」先頭に 1〜2 行(Android: 仕入れタブ、履歴からの一括追加)を足して同じコミットに入れる。

---

### Task 8: CSV の書き出しと共有

**Files:**
- Create: `P/ui/purchase/CsvExport.kt`、`RES/xml/file_paths.xml`
- Modify: `android/app/src/main/AndroidManifest.xml`、`android/gradle/libs.versions.toml`、`android/app/build.gradle.kts`、`P/ui/purchase/PurchaseTab.kt`、`RES/values/strings.xml`
- Test: `T/ui/purchase/CsvExportTest.kt`
- 参照: メモP 5.4・6 章、`IOS/Views/PurchaseTabView.swift` の `exportCsv`

**Interfaces:**
- Consumes: Task 1 の `PurchaseListCsv`。Task 7 の `UiState.selectedVisible`。
- Produces:

```kotlin
object CsvExport {
    const val AUTHORITY_SUFFIX = ".fileprovider"
    /** cacheDir/exports/ の中の古いファイルを消してから、BOM つき UTF-8 で書く。失敗は null(例外を投げない)。 */
    suspend fun write(cacheDir: File, items: List<PurchaseListItem>, nowMs: Long, zone: ZoneId, io: CoroutineDispatcher = Dispatchers.IO): File?
    /** ACTION_SEND(text/csv)。FileProvider の URI を EXTRA_STREAM と ClipData に入れ、読み取りの許可を付けた chooser を返す。 */
    fun shareIntent(context: Context, file: File): Intent
}
```

- `androidx.core:core` を明示の依存に足す。版は、いま間接的に解決されている版と同じにする(`./gradlew :app:dependencies --configuration debugRuntimeClasspath` で確かめる。版が上がるなら実装せずに報告)。
- Manifest に `androidx.core.content.FileProvider`(`authorities="${applicationId}.fileprovider"`、`exported="false"`、`grantUriPermissions="true"`)を足し、`file_paths.xml` は `<cache-path name="exports" path="exports/" />` だけにする(ほかの場所を共有の対象にしない)。権限は足さない。
- 仕入れタブの選択バーに CSV のボタン(読み上げ「CSVに書き出す」)を足す。選択 0 件なら無効。**Pro でなくても使える。** 押すと確認(題「CSVファイルの作成」、本文「選択した{count}件をCSVファイルに書き出します。\nExcelなどの表計算ソフトで開けます。」、「作成する」「キャンセル」)。対象は `selectedVisible`(表示順)。
- 失敗: 書けなかった → 「CSVファイルの作成に失敗しました。」「閉じる」(例外の文言やパスは出さない)。共有先が無い(`ActivityNotFoundException`)→ 「共有できるアプリが見つかりませんでした。」。

- [ ] **Step 1: 失敗するテストを書く。** `CsvExportTest`(`TemporaryFolder`): ファイルの先頭 3 バイトが EF BB BF で、続きが `PurchaseListCsv.makeCsv` と一致 / ファイル名が `PurchaseListCsv.fileName(nowMs)` / `exports/` にあった古いファイルが消える / `exports` と同じ名前のファイルがあって書けないとき null(例外なし)/ 0 件でも見出しだけのファイルができる。
- [ ] **Step 2: テストが失敗することを確かめる。** Run: `./gradlew testDebugUnitTest --tests '*.ui.purchase.CsvExportTest' -q` — Expected: コンパイルエラー。
- [ ] **Step 3: 実装する。**
- [ ] **Step 4: 全体を流す。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` — Expected: 失敗 0(lint が FileProvider の設定を指摘したら直す)。
- [ ] **Step 5: エミュレータで確かめる。** 2 件(1 件は商品名にカンマと引用符、メモに改行)を選んで書き出し、共有の一覧が出ることを確かめる(`screens/t8-*.png`)。`adb shell run-as <アプリの ID> ls cache/exports` でファイルが 1 つだけあること、`adb shell run-as … cat` を `xxd | head -1` に通して先頭が `efbb bf` であることを確かめる。もう一度書き出して古いファイルが残らないこと、絞り込み中は見えている分だけが入ることを確かめる。共有先のアプリは開くだけで、送信はしない。
- [ ] **Step 6: コミット。** `README.md` の「## 実装履歴」先頭に 1 行(Android: 仕入れリストの CSV 書き出し)を足して同じコミットに入れる。

---

### Task 9: 検索結果カードの「出品制限」バッジ

**Files:**
- Modify: `P/ui/search/SearchViewModel.kt`、`P/ui/search/SearchTab.kt`、`P/ui/search/LatestResultCard.kt`、`RES/values/strings.xml`
- Test: `T/ui/search/SearchViewModelTest.kt`(追記)
- 参照: `IOS/Views/SearchTabView.swift` 150〜165 行・224〜248 行・1148〜1170 行、メモ `stage4-digest-alert-offers.md` の 7.1

**Interfaces:**
- Consumes: Task 3 の `ApiClient.listingRestrictions`。Task 2 の `ListingSettingsStore.lastCondition`、`SettingsStore.isListingReady`。
- Produces: `SearchViewModel` のコンストラクタに `listingSettings: ListingSettingsStore` を足す。画面の状態に `isListingRestricted: Boolean`(既定 false)。`LatestResultCard(…, isListingRestricted: Boolean = false)`。

- 検索が成功し、ASIN があり、Pro かつ `isListingReady` のときだけ、`api.listingRestrictions(asin, listingSettings.lastCondition.value ?: ListingConditionType.NEW_NEW)` を**検索の表示とは別に**始める(結果の表示・履歴への追加・利益アラートを待たせない)。`restricted == true` のときだけ `isListingRestricted = true`。失敗は false のまま(やり直さない・文言も出さない)。次の検索を始めたら false に戻し、前の検索の応答が遅れて届いても反映しない(世代番号)。履歴から開いた商品詳細では確かめない。
- バッジ: 商品名の右に、警告の三角(18dp)の下に「出品制限」(10sp・太字)、色はオレンジ。商品名に押し出されない(幅を固定)。読み上げは子をまとめて「出品制限あり。出品許可申請が必要です」。
- 確認済みで変更不要: iOS のコミット 4294c50(未連携のオファー一覧から鍵アイコンを外す)に当たる鍵アイコンは、Android の `OffersPanels.kt` に元から無い。

- [ ] **Step 1: 失敗するテストを書く。** `SearchViewModelTest` に足す(MockWebServer はパス別に返す `Dispatcher`): `restrictedBadgeShownWhenRestricted` / `restrictionNotCheckedWhenFree`・`…WhenNotLinked`・`…WhenSellerIdMissing`・`…WhenUnresolved`(いずれも `/api/listings/restrictions` への要求が 0 本)/ `restrictionUsesLastConditionOrNew`(クエリの `condition` が `lastCondition` の `wire`、無ければ `new_new`)/ `restrictionFailureKeepsBadgeHidden`(502 と通信の失敗)/ `restrictionDoesNotDelaySearchResult`(制限の応答を止めたままでも、検索結果と履歴への追加が済んでいる)/ `staleRestrictionResultIsDropped`(1 回目の制限の応答を止めたまま 2 回目の検索を終え、1 回目の「制限あり」を流しても false のまま)。**既存のテストのうち、Pro かつ連携済み(出品者 ID あり)の設定のものは要求が 1 本増える。** 応答を並べた順に頼っているテストは、パス別に返す形へ直す(期待値は変えない)。
- [ ] **Step 2: テストが失敗することを確かめる。** Run: `./gradlew testDebugUnitTest --tests '*.ui.search.SearchViewModelTest' -q` — Expected: コンパイルエラー。
- [ ] **Step 3: 実装する。**
- [ ] **Step 4: 全体を流す。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` — Expected: 失敗 0。全体を 2 回流し、不安定な失敗が無いことを確かめる。
- [ ] **Step 5: エミュレータで確かめる。** Pro・連携済みで `/debug/listing?restricted=1` にして検索 → バッジが出る(`screens/t9-*.png`。長い商品名でもバッジが欠けない、文字の大きさ最大)。`restricted=0` と `restrictions=fail` では出ない。Pro でない・未連携では偽サーバーに `/api/listings/restrictions` の受信が出ない。
- [ ] **Step 6: コミット。** `README.md` の「## 実装履歴」先頭に 1 行(Android: 検索結果の出品制限バッジ)を足して同じコミットに入れる。

---

### Task 10: 一括出品

**Files:**
- Create: `P/store/BulkListingCoordinator.kt`、`P/ui/purchase/BulkListingViews.kt`
- Modify: `P/AppContainer.kt`、`P/ui/RootScreen.kt`、`P/ui/purchase/PurchaseTab.kt`、`P/ui/purchase/PurchaseViewModel.kt`、`RES/values/strings.xml`
- Test: `T/store/BulkListingCoordinatorTest.kt`、`T/ui/purchase/PurchaseViewModelTest.kt`(追記)
- 参照: `IOS/ViewModels/BulkListingViewModel.swift`、`IOS/Views/PurchaseTabView.swift` 186〜207 行・363〜380 行、`IOS/Views/ListingConfirmDialog.swift`、メモL 4〜5 章・7 章・9 章

**Interfaces:**
- Consumes: Task 1 の `SkuGenerator.forItem` / `isValidForListing`、`ListingSubmissionRequest`、`ListingSubmissionResult`。Task 2 の `PurchaseListStore`、`ListingSettingsStore`、`SettingsStore.isListingReady`。Task 3 の `ApiClient.listingRestrictions` / `submitListing`、`ListingErrorText`。Task 7 の `UiState.selectedVisible` / `canBulkList`、`clearSelection()`。既存の `ReviewPromptController.recordBulkListingSuccess()` / `consumeEligibility()`、`launchInAppReview(activity)`、`AnalyticsEvent.BulkListingSucceeded`。
- Produces:

```kotlin
class BulkListingCoordinator(
    private val scope: CoroutineScope, private val purchaseList: PurchaseListStore, private val listingSettings: ListingSettingsStore,
    private val settings: SettingsStore, private val isPro: () -> Boolean, private val api: ApiClient,
    private val analytics: Analytics, private val review: ReviewPromptController,
    private val nowMs: () -> Long = System::currentTimeMillis, private val zone: ZoneId = ZoneId.systemDefault(),
) {
    data class Progress(val current: Int, val total: Int)
    data class Failure(val title: String, val reason: String)
    data class Result(val successCount: Int, val failures: List<Failure>, val notRunCount: Int, val aborted: Boolean) {
        val isFullSuccess: Boolean                       // 失敗 0 かつ 中断でない かつ 成功 1 以上
        val title: String                                // 「出品が完了しました」、中断したら「出品を中断しました」
        val summaryText: String
    }
    val progress: StateFlow<Progress?>                   // 実行中だけ非 null
    val result: StateFlow<Result?>                       // 終わってから利用者が閉じるまで非 null
    val canStart: Boolean                                // Pro かつ 出品できる状態 かつ 実行中でない かつ 結果を表示中でない
    fun start(itemIds: List<String>): Boolean            // 渡した順に処理する。始められなければ false
    /** 結果を閉じる。全件成功なら回数の記録と計測を行い、true を返す(呼び出し側が 0.8 秒後にレビュー依頼を試す)。 */
    fun acknowledgeResult(): Boolean
}
// AppContainer: val bulkListing = BulkListingCoordinator(appScope, …)
```

- 1 件ずつ順に処理し、各件の先頭で `Progress.current` を 1 進める。件ごとの手順(上から。メモL 4.2 の表が元):

| 段 | 判定 | 結果 |
|---|---|---|
| 0 | 一覧に ID が無い、または出品済み | 黙って飛ばす(成功にも失敗にも数えない) |
| 1 | 題 = 商品名、無ければ ASIN。コンディション = 保存値、無ければ「良い」 | |
| 2 | `listingRestrictions` が失敗 | `ListingErrorText.abortsRun` なら**中断**(この件の理由は `ListingErrorText.message(e, false)`)。そうでなければ失敗「出品制限チェックに失敗しました: 」+ 同じ文言、次へ |
| 3 | `restricted == true` | 失敗: サーバーの `message`、無ければ「出品制限があります。」、次へ |
| 4 | 価格が無い・0 以下 | 失敗「価格が未設定です。商品をタップして仕入れフォームで設定してください。」、次へ |
| 5 | SKU = `SkuGenerator.forItem(書式, item, zone)`。空 → 失敗「SKUが未設定です。商品をタップして仕入れフォームで設定してください。」。`isValidForListing` が false → 失敗「SKUに使えない文字があるか、40文字を超えています。商品をタップして仕入れフォームで直してください。」 | 次へ |
| 6 | `preventDuplicateSku` が入のとき: この実行ですでに送った SKU と同じ → 失敗「SKUが重複しています(同時に出品する他の商品と同じSKU)」。ほかの出品済みの項目の `listedSku` と同じ → 失敗「SKUが重複しています(出品済みの商品と同じSKU)」 | 次へ |
| 7 | 項目の `sku` が無ければ、この SKU を項目に保存する(書式を変えたあとにやり直しても同じ SKU で送るため)。この実行で送った SKU に加える | |
| 8 | `submitListing`(数量 = 保存値か 1、説明文 = 保存値かテンプレート、`fulfillmentChannel` = FBA(保存値、無ければ設定の既定)なら `AMAZON_JP`、そうでなければ `DEFAULT`)が失敗 | `abortsRun` なら**中断**(理由は `ListingErrorText.message(e, true)`。時間切れは「出品できたか確認できていません…」になる)。そうでなければ失敗(同じ文言)、次へ |
| 9 | 応答が受理(`isAccepted`) | `markListed(id, sku, now)`。保存できたら成功に数える。保存できなかったら失敗「出品は受理されましたが、端末への保存に失敗しました。」 |
| 10 | 応答が受理でない | 失敗: `issuesText`、次へ |

- **中断:** その件を失敗に数え、残りは実行せず件数を `notRunCount` に入れ、`aborted = true` で終わる(最後の 1 件で中断したときは `notRunCount` が 0 で `aborted` は true)。
- `summaryText`: 1 行目「成功X件・失敗Y件」。`aborted` かつ `notRunCount` が 1 以上なら、次の行に「通信または認証のエラーのため、残りN件は実行していません。」。失敗があれば空行を挟み、1 件 1 行で「題: 理由」。
- 実行は `scope`(アプリ全体のスコープ)で行い、タブの切り替えや画面の作り直しで止まらない。`start` は実行中・結果の表示中は false。始める時点で Pro でない・出品できる状態でないときも false。
- `acknowledgeResult`: `isFullSuccess` のときだけ `review.recordBulkListingSuccess()` と `analytics.capture(BulkListingSucceeded(successCount))` を行って true。どの場合も `result` を null に戻す。
- 画面:
  - 仕入れタブの選択バーに出品のボタン(読み上げ「Amazonへ出品」)。`canBulkList` が false → 右上に鍵、押すとダイアログ「Amazon連携されていない、またはProプランでないためご利用できません。」「閉じる」。true → 選択 0 件なら無効、押すと確認(題「出品の確認」、本文「選択した{count}件を出品します。\n各商品の仕入れフォームで保存した価格・数量で出品します。」、「出品する」「キャンセル」)→ `start(selectedVisible の ID)`。
  - 進行の表示と結果は `RootScreen` の末尾に置く(どのタブにいても出る)。進行中: 閉じられない全画面の重ね(戻るボタンでも外側を押しても閉じない)に、回る印と「出品中 i/N」。結果: ダイアログ(題は `Result.title`、本文は `summaryText` を縦スクロールできる形で、ボタン「OK」)。OK で `acknowledgeResult()`、true なら 800ms 待って `review.consumeEligibility()` が true のとき `launchInAppReview(activity)`。
  - `PurchaseViewModel` は `result` が出たら選択を空にする(選択モードは続ける)。

- [ ] **Step 1: 失敗するテストを書く。** `BulkListingCoordinatorTest`(MockWebServer はパス別・ASIN 別に返す `Dispatcher`、`StandardTestDispatcher`、`RecordingSink`):

| テスト | 期待 |
|---|---|
| `listsInGivenOrderAndMarksAccepted` | 3 件が渡した順に 制限 → 出品 の順で送られ、3 件とも出品済み(`listedSku`・`listedAt`)。`Result(3, [], 0, aborted = false)`、`progress` は 1/3 → 2/3 → 3/3 → null |
| `requestBodyComesFromSavedItem` | 価格・数量・説明文・SKU・`conditionType`・`fulfillmentChannel`(FBA 入 → `AMAZON_JP`)が保存値どおり。値が無い項目は 数量 1・テンプレート・「良い」・設定の FBA 既定 |
| `skipsMissingAndAlreadyListedSilently` | 成功にも失敗にも数えず、要求も出ない |
| `restrictedItemFailsWithServerMessage` | `message` があればそれ、無ければ「出品制限があります。」。出品の要求は出ない。次の件は処理される |
| `priceMissingOrZeroFails` | 制限の確認のあと、出品の要求は出ない |
| `emptyOrInvalidSkuFails` | 書式が空で SKU が空になる項目、41 文字の SKU |
| `duplicateSkuWithinRunAndAgainstListed` | 2 つの文言。`preventDuplicateSku` が切なら両方とも送られる |
| `generatedSkuIsPersistedBeforeSubmit` | `sku` が無い項目は、出品の要求が出る前に `sku` が保存されている。出品が 502 でも残る |
| `invalidResponseFailsWithIssuesText` | 200 で `INVALID` → 未出品のまま、理由は issues の文言 |
| `itemErrorContinues` | 1 件目が 502 `listing_failed`、400 → 2 件目は処理される。理由は `ListingErrorText` の文言 |
| `networkErrorAborts` | 2 件目の出品で接続が切れる → 3 件目は要求が出ず `notRunCount = 1`・`aborted = true`、題「出品を中断しました」。最後の 1 件で切れたときは `notRunCount = 0` で題は同じ、「残り…」の行は出ない、本文に「残り1件は実行していません。」 |
| `authErrorsAbort` | 制限の確認が 403 `plan_required` → 1 件目で中断、理由はサーバーの `message`。出品の 401 も同じ(送り直さない) |
| `timeoutOnSubmitReportsUnknownAndKeepsUnlisted` | 応答を返さない → 理由が `ListingErrorText.RESULT_UNKNOWN`、項目は未出品のまま、同じ SKU が残っている |
| `rerunAfterAbortDoesNotDuplicate` | 中断のあと同じ ID で `start` → 出品済みの件は飛ばされ、残りは前回と同じ SKU で送られる |
| `itemDeletedDuringRunIsSkipped` | 1 件目の処理中に 2 件目を `remove` → 2 件目は飛ばされる |
| `markListedFailureIsReported` | 受理のあと保存先を書けなくする → その件は失敗で、理由は保存の文言 |
| `startGuards` | 実行中の 2 回目・結果の表示中・Pro でない・出品できる状態でない → false で要求 0 本。空のリストも false |
| `acknowledgeRecordsOnlyFullSuccess` | 全件成功 → `bulk_listing_succeeded`(`count` = 成功数)が 1 件・`review.bulkListingSuccessCount` が +1・true。失敗あり・中断・全件飛ばし → 記録なし・false。どの場合も `result` は null に戻る |
| `analyticsCarryOnlyCount` | 送られたイベントのプロパティに、ASIN・SKU・商品名・価格が含まれない |
| `summaryTextFormat` | 成功だけ →「成功2件・失敗0件」の 1 行。失敗あり → 空行のあと「題: 理由」が件数分 |

`PurchaseViewModelTest`(追記): 結果が出ると選択が空になり、選択モードは続く。

- [ ] **Step 2: テストが失敗することを確かめる。** Run: `./gradlew testDebugUnitTest --tests '*.store.BulkListingCoordinatorTest' -q` — Expected: コンパイルエラー。
- [ ] **Step 3: 実装する。**
- [ ] **Step 4: 全体を流す。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` — Expected: 失敗 0。
- [ ] **Step 5: エミュレータで確かめる(偽サーバーだけ。本物の出品はしない)。** 画面を `screens/t10-*.png` に保存する: Pro でない・未連携で鍵と案内 / 3 件を選んで確認 → 「出品中 i/N」(`/debug/listing?delay=2` で見えるようにする)→ 結果 → 3 件が「出品済み」タブへ / `invalid_asin` で 1 件だけ失敗し、理由が出て未出品に残る / `restricted=1` / 価格の無い項目(履歴から一括で足したもの)/ `submit=401` で中断し「残りN件は実行していません。」/ 出品中に偽サーバーを止めて中断 / 進行中に戻るボタンとタブの切り替えが効かない / 進行中にアプリを終了して開き直すと、受理された分だけ出品済みで、残りをやり直せる / 失敗 20 件の結果がスクロールできる / 偽サーバーの受信の表示に ASIN・SKU・価格が出ていない。レビュー依頼は、表示の条件を満たしていれば呼ばれることをログではなくテストで確かめる(エミュレータでは出ないことがある)。
- [ ] **Step 6: コミット。** `README.md` の「## 実装履歴」先頭に 1〜2 行(Android: Amazon への一括出品)を足し、Android の機能の節に出品を足して、同じコミットに入れる。

---

### Task 11: 仕上げ(難読化したビルド、文言の読み合わせ、通しの確認、文書)

**Files:**
- Modify: `android/app/proguard-rules.pro`(必要なときだけ)、`README.md`、`docs/infra.drawio`(必要なときだけ)、`P/ui/paywall/PaywallCopy.kt`(食い違いがあるときだけ)
- Test: 追加なし(足りないテストが見つかったら、そのタスクのテストファイルに足す)

**Interfaces:**
- Consumes: Task 1〜10 のすべて。
- Produces: なし。

- [ ] **Step 1: 難読化したデバッグ版で保存と読み込みを確かめる。** `./gradlew assembleDebug -PminifyDebug`(段階3・4a と同じ切り替え。`proguard-rules.pro` の末尾に過去の確認の記録がある)を偽サーバーに向けて入れ、次を確かめる: 仕入れリストに足す → アプリを終了して開き直しても読める / SKU の書式(自由文字を含む)・送料のプリセット・仕入先が残る / 手数料見積り・出品制限・出品(偽サーバー)が動く / CSV が書ける。読めないものがあれば、その型に必要な最小の keep を足し、理由をコメントに書く。終わったら通常のデバッグ版に戻す。
- [ ] **Step 2: ペイウォールの文言を読み合わせる。** `PaywallCopy.benefits` の「アプリから出品登録(Amazon連携時)」「Amazon出品制限警告の表示(Amazon連携時)」「仕入れリスト・利益アラートが使い放題」が、実装した機能と iOS の今の文言の両方に合っていることを確かめる。食い違えば iOS に合わせる。
- [ ] **Step 3: 通しで確かめる(偽サーバー)。** 新しく入れた状態から: 検索 → 「仕」に鍵 → 偽の購入 → 連携 → 検索(出品制限バッジ)→ 仕入れフォーム → 保存 → 履歴から一括追加 → 仕入れタブで編集 → CSV → 一括出品 → 出品済みタブ。画面を `screens/t11-*.png` に残す。続けて: 連携を解除すると仕入れタブの案内と鍵が変わる / 偽サーバーの `/debug/billing?mode=expired` で Pro でなくなると、設定の「出品」節が鍵の 1 行になり、開いていた下位画面が閉じ、「仕」が鍵に戻る(仕入れリストの中身は残り、編集と CSV は使える)/ 暗い画面 / 文字の大きさ最大 / 小さい画面。
- [ ] **Step 4: 全体のテストを 3 回流す。** Run: `./gradlew testDebugUnitTest assembleDebug lint -q` を 3 回 — Expected: 3 回とも失敗 0。結果 XML の件数の合計と、不安定な失敗の有無(あればテスト名とスタック)を報告に書く。
- [ ] **Step 5: 文書を直す。** `README.md`: Android の節(できること・開発手順・偽サーバーの `/debug/listing`)を今の状態に直し、「## 実装履歴」先頭に段階4b の完了を 1〜2 行。`docs/infra.drawio`: Android アプリからサーバーへの線に、出品の 3 本(手数料見積り・出品制限・出品)が含まれているかを見て、iOS の線と同じ書き方で足りなければ足す(サーバーの構成は変わっていないので、箱は増やさない)。
- [ ] **Step 6: コミット。**

---

## 段階5 へ送る事項

- 本物の Amazon アカウントでの出品の確認(リリース版で、依頼者が行う)。`submitListing` の 60 秒の待ちが実際に足りるか、サーバーのエラー文言がそのまま読めるか。
- サーバーの本番への反映(未実施)。Android 用の課金の検証が本番に無い間は、Pro の機能を本番で確かめられない。
- 共有先のアプリ(Google ドライブ、Gmail、Excel)で CSV が文字化けせずに開けるか(実機)。
- Play のデータ セーフティ: 仕入れリスト(仕入れ価格・仕入先・メモ)は端末内とバックアップにだけあり、サーバーへは出品に必要な項目(ASIN・SKU・価格・数量・説明文・コンディション)だけを送る。
- iOS と同じにした既知の弱点(上の「iOS と同じにした既知の弱点」)を直すかどうか。直すなら iOS と Android を同時に。
- TalkBack での通しの操作(仕入れフォーム、選択バー、SKU フォーマットの並べ替え)、実機でのキーボードの種類(数字のキーボードに「完了」が出るか)。
- アプリ内レビュー依頼が一括出品のあとに実際に出るか(Play の内部テストで確かめる)。
- 設計書 8.6 が「次に触るときに直す」とした 2 点(設定の ViewModel の保留、「連携して送ったか」の控え)は、4b ではその箇所を触らないので直していない。段階5の仕上げで扱う。
