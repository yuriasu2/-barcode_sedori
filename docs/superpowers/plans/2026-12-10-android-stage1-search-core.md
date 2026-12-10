# Android版 段階1: 検索の中核 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Android 版で、バーコード/OCR スキャンと手入力から商品を検索し、結果カード・価格推移グラフ・リンクボタンを表示し、履歴に残して見返せるところまでを、iOS 版と同じ挙動で動かす。

**Architecture:** 段階0の土台(`AppContainer`、`ApiClient`、`SettingsStore`、`KeyValueStore`、4タブの枠)に載せる。判定・計算・保存は Android の API に触れない Kotlin のクラスに置いて JVM の単体テストで固め、画面(Compose)とカメラ(CameraX + ML Kit)はそれを呼ぶだけの薄い層にする。Pro・Amazon 連携・広告は段階3以降なので、段階1では「常に非Pro・未連携」を返す継ぎ目だけを置き、iOS の判定式そのものは今の時点で実装する。

**Tech Stack:** 段階0のもの(Kotlin、Compose + Material 3、OkHttp、kotlinx.serialization、DataStore)に、CameraX、ML Kit(barcode-scanning / text-recognition の同梱版)、Coil、androidx.browser(Custom Tabs)を足す。グラフは Compose の Canvas で自前描画。

**Spec:** `docs/superpowers/specs/2026-12-09-android-version-design.md`(5.1〜5.5、5.8、7章、8章の段階1、8.1、8.2)

**略記:** `P` = `android/app/src/main/kotlin/jp/sellira/sellerlens`、`T` = `android/app/src/test/kotlin/jp/sellira/sellerlens`、`IOS` = `ios/BarcodeSedori/Sources`。

## Global Constraints

- iOS 版のソース(`IOS/`)が仕様書。文言・既定値・判定は iOS の該当ファイルを読んで同じにする。iOS に無い挙動を発明しない(ライト、ズーム、読み取り枠、ガイド文、効果音、コピー操作、スワイプ削除、並べ替えは作らない)。この計画が iOS と違う値を明記している箇所だけは計画に従う。
- `ios/` と `server/` 以下のファイルを変更しない。`IOS/API/APIClient.swift` は冒頭 4〜60 行(エラー定義)以外を開かない・引用しない(開発用の秘密値が書かれている)。
- 段階1の利用者は全員「非Pro・Amazon 未連携」。Pro 案内・広告・Amazon 連携・仕入れリスト・利益アラート・オファー一覧・出品制限・行動計測・レビュー依頼は作らない(呼び出しごと省く)。後の段階で足せる継ぎ目は、この計画が名前を挙げたものだけ置く。
- 追加してよい依存は次の5種だけ。バージョンは着手時点の最新安定版を公式ドキュメントで確認し、`android/gradle/libs.versions.toml` に書く。これ以外(Navigation Compose、Room、Hilt、Robolectric、グラフ用ライブラリ、Compose の UI テスト用ライブラリ、accompanist など)を足したくなったら、実装せずに報告する。
  - CameraX(`androidx.camera` の core / camera2 / lifecycle / view / mlkit-vision)
  - ML Kit `com.google.mlkit:barcode-scanning` と `com.google.mlkit:text-recognition`(どちらもモデル同梱版。`play-services-mlkit-*` は使わない)
  - Coil(compose 用と OkHttp 用のネットワーク部品)
  - `androidx.browser:browser`
- 本番サーバー(`https://api.sellira.jp`)を呼ばない。画面の確認は Task 8 で作る偽サーバー(`android/scripts/fake_server.py`)に向けて行う。例外は Task 14 のリリースビルドが起動時に自動で行う告知の取得だけ。実際の検索を本番へ送らない(Keepa のトークンと無料枠を使うため。依頼者の承認後に設計者が別途行う)。
- エミュレータで `adb shell pm clear` を行うと、サーバー URL の設定が本番に戻る。その後の起動には必ず `--es debugServerUrl http://10.0.2.2:8787` を付け、偽サーバーに向いていることを確かめてから検索する(Task 8 以降)。
- 秘密値をコミットしない。管理トークンをコード・テスト・報告のどこにも書かない。
- Amazon 由来のデータ(ASIN、タイトル、価格、コード)をログに出さない。
- デバッグ専用の機能は `BuildConfig.DEBUG` で囲むか `src/debug/` に置き、リリースビルドに含めない。
- 画面に「App Store」「Apple ID」「iPhone」を書かない。
- 数値の区切りと日付の書式は `Locale.JAPAN` 固定。タイムゾーンは端末の設定(`ZoneId.systemDefault()`)で、テストでは引数で渡す。数字の判定は半角の `0`〜`9` だけを数字として扱う。
- 画面の状態は `ViewModel` + `StateFlow`。ViewModel の作り方は既存の `P/ui/settings/SettingsTab.kt` と同じ(`viewModel(factory = …)` で `AppContainer` から組み立てる)。ViewModel は Activity に属するので、タブを切り替えても状態が残る。
- システムの戻る操作で、ダイアログ・複数選択モード・商品詳細・設定の下位画面・告知が1段ずつ閉じること。
- コマンドはすべて `android/` で `source scripts/env.sh` を実行したシェルで行う。
- 単体テストは `./gradlew testDebugUnitTest`。エミュレータ上のテスト(`connectedDebugAndroidTest`)は「成功」と表示されても0件のことがあるので、`app/build/outputs/androidTest-results/connected/` の XML で件数を確認する。
- 待ち合わせに `pgrep -f` を使うループを書かない(自分のコマンド行に一致して終わらなくなる)。Gradle は前面で実行して終了を待つ。
- コミットは main ブランチへ、パスを指定して行う(`git add <パス…>`、`git commit`)。`git add -A` や `git add .` を使わない。作業ツリーに `design/appstore-screenshots/phone_alert.png` の削除が残っているが、触らずコミットにも含めない。コミットのたびに `git push origin main`。コミットメッセージは日本語、末尾に `Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>`。
- 画面に見える機能を足したタスク(Task 8〜13)は、同じコミットで `README.md` の「## 実装履歴」の先頭に日付付きの1行を足す。
- 設計書やこの計画と矛盾する変更が必要になったら、実装せずに報告する。

## Review Focus

仕様が暗に求めているが、放っておくとテストされない入力・状況。各行のテストは担当タスクに入れてある。

1. **通信できない・タイムアウト・サーバーが HTML を返す**(機内モード、Cloudflare の 52x)→ 落ちず、日本語の短い文言を出す。応答本文や英語の例外文を画面に出さない。(Task 7)
2. **同じコードが毎フレーム届く / クールダウン中に別のコードが届く / 古い検索の応答が後から届く** → 検索は1回だけ、無料枠も1回分だけ減り、画面は新しい検索の結果のまま。(Task 7)
3. **アプリを開いたまま日付が変わる** → 無料枠と OCR の回数が翌日の分に戻る。(Task 2、画面側は Task 8)
4. **保存ファイルが壊れている**(履歴のチャンク、グラフのファイル)→ そのファイルだけ読み飛ばし(グラフは削除)、ほかは読める。落ちない。(Task 3、Task 4)
5. **タイトルや型番に `&` `+` `/` `#` や絵文字が入っている** → リンクの検索語が途中で切れない。Shift_JIS に無い文字があっても落ちない。(Task 6)

## ファイル構成

| 置き場所 | 役割 | タスク |
|---|---|---|
| `P/scanner/CodeValidators.kt`、`OcrCodeExtractor.kt`、`BarcodeNormalizer.kt` | チェックデジット、OCR 文字列からのコード抽出、バーコード値の正規化 | 1 |
| `P/ui/search/ManualCodeInput.kt` | 手入力の判定 | 1 |
| `P/store/ScanQuotaStore.kt`、`SearchCooldownStore.kt`、`EntitlementStore.kt`、`SearchPolicy.kt` | 無料枠、クールダウン、Pro の継ぎ目、判定式 | 2 |
| `P/models/ScanHistoryItem.kt`、`P/store/HistoryChunkStorage.kt`、`ScanHistoryStore.kt` | 履歴1件と分割保存 | 3 |
| `P/store/GraphArchive.kt`、`GraphRepository.kt` | グラフの保存、メモリキャッシュ、取得 | 4 |
| `P/ui/chart/GraphMath.kt`、`P/ui/common/Formatters.kt` | グラフの計算、表示用の整形 | 5 |
| `P/models/LinkButtonKind.kt`、`P/ui/links/LinkUrlBuilder.kt`、`P/store/SettingsStore.kt`(追記) | リンクボタンの種類・URL・設定3項目 | 6 |
| `P/scanner/ScanEmitter.kt`、`P/ui/search/SearchViewModel.kt`、`SearchErrorText.kt` | 連続読み取りの抑止、検索の流れ、エラー文言 | 7 |
| `P/ui/search/*.kt`、`P/ui/links/*.kt`、`P/ui/common/*.kt`、`android/scripts/fake_server.py` | 検索タブの画面、リンクボタン、画像、偽サーバー | 8 |
| `P/ui/chart/PriceHistoryChart.kt` ほか | グラフの画面 | 9 |
| `P/scanner/ScannerView.kt` ほか | カメラ、読み取り、許可 | 10 |
| `P/ui/products/*.kt`、`P/ui/common/ProductSummaryHeader.kt` | 履歴タブ、商品詳細 | 11 |
| `P/ui/settings/*.kt` | 設定画面 | 12 |
| `P/store/NoticeStore.kt`、`P/ui/notice/NoticePopup.kt` | 告知 | 13 |

---

### Task 1: コードの検証と正規化

**Files:**
- Create: `P/scanner/CodeValidators.kt`、`P/scanner/OcrCodeExtractor.kt`、`P/scanner/BarcodeNormalizer.kt`、`P/ui/search/ManualCodeInput.kt`
- Test: `T/scanner/CodeValidatorsTest.kt`、`T/scanner/OcrCodeExtractorTest.kt`、`T/scanner/BarcodeNormalizerTest.kt`、`T/ui/search/ManualCodeInputTest.kt`

**Interfaces:**
- Consumes: なし
- Produces:

```kotlin
object Ean13Validator {
    fun checkDigit(body12: String): Int?      // 12桁の半角数字でなければ null
    fun isValid(code: String): Boolean
}
object Isbn10Validator {
    fun isValid(code: String): Boolean        // チェック文字の X は大文字だけ
    fun toIsbn13(isbn10: String): String      // 前提: 妥当な ISBN-10
}
object OcrCodeExtractor {
    fun extractCode(raw: String): String?
    internal fun containsHyphenated(code: String, text: String): Boolean
}
enum class BarcodeSymbology { EAN_13, UPC_A }
object BarcodeNormalizer {
    fun normalize(rawValue: String?, symbology: BarcodeSymbology): String?
}
sealed interface ManualCodeInput {
    data object Empty : ManualCodeInput
    data object Invalid : ManualCodeInput
    data class Search(val code: String) : ManualCodeInput
}
fun parseManualCode(text: String): ManualCodeInput
```

仕様の出どころ: `IOS/Scanner/ScannerView.swift:629-683`(抽出)、`:709-761`(検証)、`:502-533`(191/192 の除外)、`IOS/Views/SearchTabView.swift:881-898`(手入力)。

- [ ] **Step 1: 失敗するテストを書く**

`CodeValidatorsTest`:

```kotlin
assertEquals(4, Ean13Validator.checkDigit("490123456789"))
assertEquals(8, Ean13Validator.checkDigit("978410109205"))
assertNull(Ean13Validator.checkDigit("49012345678"))        // 11桁
assertTrue(Ean13Validator.isValid("4901234567894"))
assertTrue(Ean13Validator.isValid("9784101092058"))
assertTrue(Ean13Validator.isValid("0000000000000"))
assertFalse(Ean13Validator.isValid("4901234567895"))
assertFalse(Ean13Validator.isValid("978410109205"))          // 12桁
assertFalse(Ean13Validator.isValid("49012345678A4"))
assertFalse(Ean13Validator.isValid("４９０１２３４５６７８９４"))   // 全角数字
assertTrue(Isbn10Validator.isValid("4101092052"))
assertTrue(Isbn10Validator.isValid("4003101014"))
assertTrue(Isbn10Validator.isValid("400000008X"))
assertFalse(Isbn10Validator.isValid("4101092053"))
assertFalse(Isbn10Validator.isValid("410109205X"))
assertFalse(Isbn10Validator.isValid("40000000X0"))
assertFalse(Isbn10Validator.isValid("400000008x"))           // 小文字
assertFalse(Isbn10Validator.isValid("410109205"))            // 9桁
assertEquals("9784101092058", Isbn10Validator.toIsbn13("4101092052"))
assertEquals("9784003101018", Isbn10Validator.toIsbn13("4003101014"))
assertEquals("9784062748612", Isbn10Validator.toIsbn13("4062748614"))
assertEquals("9784000000086", Isbn10Validator.toIsbn13("400000008X"))
```

`OcrCodeExtractorTest`(`extractCode` の入力 → 期待値):

| 入力 | 期待値 |
|---|---|
| `"ISBN978-4-10-109205-8"` | `"9784101092058"` |
| `"978-4-10-109205-8"` | `"9784101092058"` |
| `"isbn 9784101092058"` | `"9784101092058"` |
| `"9784101092058"`(手がかりの無い13桁の ISBN) | `null` |
| `"4901234567894"` | `"4901234567894"` |
| `"4 9012　34567 894"`(半角・全角の空白) | `"4901234567894"` |
| `"JAN 4901234567894 ¥1,200"` | `"4901234567894"` |
| `"4901234567895"` | `null` |
| `"ISBN4-10-109205-2"` | `"9784101092058"` |
| `"4101092052"` | `"9784101092058"` |
| `"14101092052"` | `null` |
| `"410109205X"` | `null` |
| `"ISBN978-4-10-109205-9"` | `null` |
| `""` | `null` |

`containsHyphenated("9784101092058", text)`: `"978-4-10-109205-8"` → true、`"978-4101092058"` → true、`"9784101092058"` → false、`"ISBN9784101092058"` → false。

`BarcodeNormalizerTest`:

```kotlin
assertEquals("4901234567894", BarcodeNormalizer.normalize("4901234567894", BarcodeSymbology.EAN_13))
assertEquals("9784101092058", BarcodeNormalizer.normalize("9784101092058", BarcodeSymbology.EAN_13))
assertEquals("0049000028911", BarcodeNormalizer.normalize("049000028911", BarcodeSymbology.UPC_A))
assertNull(BarcodeNormalizer.normalize("1920123456789", BarcodeSymbology.EAN_13))   // 書籍の2段目
assertNull(BarcodeNormalizer.normalize("1910123456789", BarcodeSymbology.EAN_13))
assertNull(BarcodeNormalizer.normalize(null, BarcodeSymbology.EAN_13))
assertNull(BarcodeNormalizer.normalize("", BarcodeSymbology.EAN_13))
assertNull(BarcodeNormalizer.normalize("49012345", BarcodeSymbology.EAN_13))        // 桁数違い
assertNull(BarcodeNormalizer.normalize("04900002891", BarcodeSymbology.UPC_A))      // 11桁
```

`ManualCodeInputTest`:

```kotlin
assertEquals(ManualCodeInput.Empty, parseManualCode("  \n"))
assertEquals(ManualCodeInput.Search("4901234567894"), parseManualCode(" 4901234567894 "))
assertEquals(ManualCodeInput.Search("4901234567895"), parseManualCode("4901234567895"))  // 13桁は検算しない
assertEquals(ManualCodeInput.Search("9784101092058"), parseManualCode("4101092052"))
assertEquals(ManualCodeInput.Search("9784000000086"), parseManualCode("400000008x"))     // 大文字にしてから判定
assertEquals(ManualCodeInput.Invalid, parseManualCode("490123456789"))                   // 12桁
assertEquals(ManualCodeInput.Invalid, parseManualCode("978-4-10-109205-8"))
assertEquals(ManualCodeInput.Invalid, parseManualCode("B012345678"))                     // ASIN
assertEquals(ManualCodeInput.Invalid, parseManualCode("４９０１２３４５６７８９４"))
```

- [ ] **Step 2: テストが失敗することを確かめる**

Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.scanner.*" --tests "jp.sellira.sellerlens.ui.search.ManualCodeInputTest"`
Expected: コンパイルエラー(未定義)

- [ ] **Step 3: 実装する**

- `extractCode` の手順は iOS と同じ順: 大文字化 → 半角空白と全角空白(U+3000)を除く → `ISBN` を含むか → ハイフン `-` を除く → `97[89]\d{10}`(最初の1件。EAN-13 として妥当で、かつ `ISBN` を含むかハイフン区切りのとき採用)→ `4\d{12}`(最初の1件。妥当なら採用)→ `(?<!\d)4\d{8}[0-9X](?!\d)`(最初の1件。妥当な ISBN-10 なら13桁に直して採用)。各段は最初の1件しか見ない。
- `normalize`: `UPC_A` は12桁の半角数字のとき先頭に `0` を付ける(iOS は UPC-A を先頭0付きの13桁で返すため)。結果が13桁の半角数字でなければ null。`191` か `192` で始まれば null。チェックデジットは検算しない(読み取りエンジンを信頼する。iOS と同じ)。

- [ ] **Step 4: テストが通ることを確かめる**

Run: Step 2 と同じ。Expected: 全件成功。

- [ ] **Step 5: コミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/scanner android/app/src/main/kotlin/jp/sellira/sellerlens/ui/search/ManualCodeInput.kt android/app/src/test/kotlin/jp/sellira/sellerlens/scanner android/app/src/test/kotlin/jp/sellira/sellerlens/ui/search/ManualCodeInputTest.kt
git commit -m "Android: コードの検証・OCR 抽出・手入力の判定を追加"
git push origin main
```

---

### Task 2: 無料枠・クールダウン・Pro の継ぎ目

**Files:**
- Create: `P/store/ScanQuotaStore.kt`、`P/store/SearchCooldownStore.kt`、`P/store/EntitlementStore.kt`、`P/store/SearchPolicy.kt`
- Modify: `P/AppContainer.kt`
- Test: `T/store/ScanQuotaStoreTest.kt`、`T/store/SearchCooldownStoreTest.kt`、`T/store/SearchPolicyTest.kt`

**Interfaces:**
- Consumes: `KeyValueStore`、`QuotaInfo`(`P/models/SearchModels.kt`)、テスト用の `InMemoryKeyValueStore`
- Produces:

```kotlin
class EntitlementStore {
    val isPro: StateFlow<Boolean>            // 段階1は常に false。段階3で中身を差し替える
}
object SearchPolicy {
    fun isSearchUnlimited(isPro: Boolean, spApiLinkUsable: Boolean): Boolean
    fun consumesSharedKeepaToken(isPro: Boolean, spApiLinkUsable: Boolean, keepaKeyUsable: Boolean): Boolean
    fun cooldownSeconds(consumesSharedKeepaToken: Boolean): Double     // 7.0 / 1.0
}
class SearchCooldownStore(private val nowMillis: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    fun remainingSeconds(cooldownSeconds: Double): Int
    fun markSearched()
}
class ScanQuotaStore(
    private val prefs: KeyValueStore,
    private val today: () -> String = { java.time.LocalDate.now().toString() },   // "yyyy-MM-dd"、端末の日付
) {
    data class State(
        val unitsRemaining: Int, val baseRemaining: Int,
        val adAvailable: Boolean, val capReached: Boolean,
        val baseDailyUnitsToday: Int, val ocrUsesToday: Int,
    ) {
        val canScanToday: Boolean get() = unitsRemaining > 0
        val canUseOcrToday: Boolean get() = ocrUsesToday < FREE_OCR_DAILY_LIMIT
    }
    val state: StateFlow<State>
    fun resetForNewDayIfNeeded()
    fun apply(quota: QuotaInfo?)
    fun consumeLocally()
    fun registerOcrUseIfAllowed(): Boolean
    companion object { const val BASE_DAILY_UNITS = 5; const val FREE_OCR_DAILY_LIMIT = 5 }
}
```

- `AppContainer` に `val entitlements`、`val quota`、`val cooldown` を足し、`ApiClient` の `isProCached` を `{ entitlements.isPro.value }` につなぐ。

仕様の出どころ: `IOS/Store/ScanQuotaStore.swift` 全体、`IOS/Store/SearchCooldownStore.swift`、`IOS/Views/SearchTabView.swift:469`(無制限)・`:622-642`(クールダウン)。保存キーは iOS と同じ名前(`scanQuota.date` / `unitsRemaining` / `baseRemaining` / `adAvailable` / `capReached` / `ocrDate` / `ocrCount` / `baseDailyUnitsFromServer`)。

- [ ] **Step 1: 失敗するテストを書く**

`ScanQuotaStoreTest`(`today` は差し替え可能な変数 `var day = "2026-12-10"` を返す):

```kotlin
// 初期値
store.state.value.let { assertEquals(5, it.unitsRemaining); assertTrue(it.canScanToday); assertTrue(it.adAvailable); assertFalse(it.capReached) }
// 手元で減らす。0 未満にならない
repeat(6) { store.consumeLocally() }
assertEquals(0, store.state.value.unitsRemaining); assertFalse(store.state.value.canScanToday)
// 保存される(同じ prefs で作り直す)
assertEquals(0, ScanQuotaStore(prefs) { day }.state.value.unitsRemaining)
// 日付が変わると戻る(Review Focus 3)
day = "2026-12-11"; store.resetForNewDayIfNeeded()
assertEquals(5, store.state.value.unitsRemaining)
// 作り直しでも、保存された日付が今日でなければ初期値
// サーバーの値を取り込む
store.apply(QuotaInfo(unitsRemaining = 2, baseRemaining = 1, adAvailable = false, capReached = true))
// → unitsRemaining 2、baseRemaining 1、adAvailable false、capReached true
// null・unknown・unlimited では残量を変えない
store.apply(null); store.apply(QuotaInfo(unitsRemaining = 9, unknown = true)); store.apply(QuotaInfo(unitsRemaining = 9, unlimited = true))
assertEquals(2, store.state.value.unitsRemaining)
// limits は unknown / unlimited でも取り込む。翌日の初期値がその値になる
store.apply(QuotaInfo(unlimited = true, limits = QuotaLimitsInfo(baseDailyUnits = 3)))
assertEquals(3, store.state.value.baseDailyUnitsToday)
day = "2026-12-12"; store.resetForNewDayIfNeeded(); assertEquals(3, store.state.value.unitsRemaining)
// 負の baseDailyUnits は無視
// OCR: 1日5回
repeat(5) { assertTrue(store.registerOcrUseIfAllowed()) }
assertFalse(store.registerOcrUseIfAllowed()); assertFalse(store.state.value.canUseOcrToday)
day = "2026-12-13"; store.resetForNewDayIfNeeded()
assertTrue(store.state.value.canUseOcrToday); assertTrue(store.registerOcrUseIfAllowed())
```

`SearchCooldownStoreTest`(`nowMillis` を差し替える。経過 → 期待値): 未記録 → 0 / 経過 0.0 秒・7.0 → 7 / 2.3 秒・7.0 → 5 / 6.99 秒・7.0 → 1 / 7.0 秒・7.0 → 0 / 0.2 秒・1.0 → 1。

`SearchPolicyTest`:

```kotlin
assertFalse(SearchPolicy.isSearchUnlimited(isPro = false, spApiLinkUsable = false))
assertTrue(SearchPolicy.isSearchUnlimited(true, false)); assertTrue(SearchPolicy.isSearchUnlimited(false, true))
assertTrue(SearchPolicy.consumesSharedKeepaToken(isPro = false, spApiLinkUsable = false, keepaKeyUsable = false))
assertTrue(SearchPolicy.consumesSharedKeepaToken(false, false, true))    // 非Pro の自前キーは効かない
assertTrue(SearchPolicy.consumesSharedKeepaToken(true, false, false))
assertFalse(SearchPolicy.consumesSharedKeepaToken(true, false, true))
assertFalse(SearchPolicy.consumesSharedKeepaToken(false, true, false))
assertEquals(7.0, SearchPolicy.cooldownSeconds(true), 0.0); assertEquals(1.0, SearchPolicy.cooldownSeconds(false), 0.0)
```

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.store.*"`。Expected: コンパイルエラー。

- [ ] **Step 3: 実装する**

- `apply` の順序は iOS と同じ: 先に `limits.baseDailyUnits`(0 以上)を取り込んで保存 → null・`unknown == true`・`unlimited == true` ならここで終わり → `resetForNewDayIfNeeded()` → 入っている項目だけ上書き → 保存。
- `ocrUsesToday` は、保存された `ocrDate` が今日でなければ 0。`resetForNewDayIfNeeded()` は OCR の回数も読み直して `state` に反映する(iOS は読むたびに計算しているが、Android は `StateFlow` に載せるため)。
- iOS の `waitForAdGrant` は作らない(リワード広告は段階3)。`/api/quota` を起動時に呼ばない(iOS も呼ばない。残量は検索とグラフの応答で更新される)。
- `remainingSeconds`: 未記録なら 0。経過が `cooldownSeconds` 以上なら 0。それ以外は `max(1, ceil(cooldownSeconds - 経過))`。

- [ ] **Step 4: 通ることを確かめる** — Run: Step 2 と同じ。続けて `./gradlew assembleDebug`。Expected: 成功。

- [ ] **Step 5: コミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/store android/app/src/main/kotlin/jp/sellira/sellerlens/AppContainer.kt android/app/src/test/kotlin/jp/sellira/sellerlens/store
git commit -m "Android: 無料枠・クールダウン・Pro 判定の継ぎ目を追加"
git push origin main
```

---

### Task 3: 履歴の保存

**Files:**
- Create: `P/models/ScanHistoryItem.kt`、`P/store/HistoryChunkStorage.kt`、`P/store/ScanHistoryStore.kt`
- Modify: `P/AppContainer.kt`
- Test: `T/store/HistoryChunkStorageTest.kt`、`T/store/ScanHistoryStoreTest.kt`

**Interfaces:**
- Consumes: `SearchResult`、`SearchPrices`、`ProfitInputs.ConditionCounts`、`OffersResult`、`CodeType`
- Produces:

```kotlin
@Serializable
data class ScanHistoryItem(
    val id: String,
    val scannedAt: Long,                    // エポックミリ秒
    val scannedCode: String,
    val codeType: CodeType,
    val asin: String? = null, val title: String? = null, val isbn13: String? = null,
    val imageUrl: String? = null, val salesRank: Int? = null, val prices: SearchPrices? = null,
    val listPrice: Int? = null, val releaseDate: String? = null,
    val sellerCounts: ProfitInputs.ConditionCounts? = null,
    val offersResult: OffersResult? = null, val profitAlertTriggered: Boolean? = null,
) {
    companion object {
        fun from(scannedCode: String, result: SearchResult,
                 id: String = java.util.UUID.randomUUID().toString(),
                 scannedAt: Long = System.currentTimeMillis()): ScanHistoryItem
    }
}
class HistoryChunkStorage(
    private val directory: java.io.File,
    private val maxItems: Int = 5000,
    private val zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
) {
    data class Cursor(val sequence: Int, val offset: Int)
    data class Page(val items: List<ScanHistoryItem>, val nextCursor: Cursor?, val totalCount: Int)
    fun loadPage(limit: Int, after: Cursor? = null): Page
    fun append(item: ScanHistoryItem)
    fun update(id: String, transform: (ScanHistoryItem) -> ScanHistoryItem): Boolean
    fun remove(ids: Set<String>)
    fun clear()
    fun search(query: String): List<ScanHistoryItem>
    companion object { const val CHUNK_SIZE = 100 }
}
class ScanHistoryStore(
    private val storage: HistoryChunkStorage,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    data class State(val items: List<ScanHistoryItem> = emptyList(), val totalCount: Int = 0,
                     val hasMore: Boolean = false, val isLoadingMore: Boolean = false)
    val state: StateFlow<State>
    suspend fun load()
    suspend fun add(item: ScanHistoryItem)
    suspend fun update(id: String, transform: (ScanHistoryItem) -> ScanHistoryItem)
    suspend fun remove(ids: Set<String>)
    suspend fun clear()
    suspend fun loadMore()
    suspend fun search(query: String): List<ScanHistoryItem>
    suspend fun seedDummyItems(count: Int)
    companion object { const val MAX_ITEMS = 5000; const val PAGE_SIZE = 100 }
}
```

- `AppContainer` に `val appScope: CoroutineScope`(無ければ `SupervisorJob() + Dispatchers.Main.immediate` で作る)と `val history`(保存先 `File(context.filesDir, "scan_history")`)を足し、生成後に `appScope.launch { history.load() }` を1回呼ぶ。

仕様の出どころ: `IOS/Models/ScanHistoryItem.swift`、`IOS/Store/HistoryChunkStorage.swift`、`IOS/Store/ScanHistoryStore.swift`、`ios/tests/HistoryChunkStorageTests.swift`。iOS のテスト4本のうち3本を移植する(`testLegacyFileIsIgnored` は、Android に旧形式のファイルが無いので移植しない)。

- [ ] **Step 1: 失敗するテストを書く**

共通の `makeItem(index: Int, title: String = "商品 $index")`: `id = "id-$index"`、`scannedAt = index * 1000L`、`scannedCode = "490000000%04d".format(index)`、`codeType = JAN`、`asin = "ASIN%06d".format(index)`、`salesRank = index`。保存先は JUnit の `TemporaryFolder`。`zone` は `ZoneId.of("Asia/Tokyo")`。

`HistoryChunkStorageTest`:

- `chunksAndPages`(iOS `testChunksAndPages`): 0〜249 を順に `append` → ディレクトリのファイルが `chunk-00000001.json`〜`chunk-00000003.json` の3つ。`loadPage(100)` の `totalCount == 250`、先頭が `id-249`、`nextCursor != null`。カーソルを渡して最後まで読むと、合計250件・id の重複なし・`id-249`〜`id-0` の順・最後のページの `nextCursor == null`。
- `searchUpdateAndDeleteAcrossChunks`(iOS 同名): 0〜249 を追加(index 2 だけタイトル `"old needle product"`)。`search("NEEDLE")` が1件で `id-2`。`update("id-2") { it.copy(profitAlertTriggered = true) }` が true を返し、`search("needle")` の結果に反映されている。`update("no-such-id") { it }` は false。`remove(setOf("id-2", "id-249"))` の後 `loadPage(100).totalCount == 248`、先頭が `id-248`。
- `maximumCountTrimsOldestRecords`(iOS 同名): 0〜5000 の5001件を追加 → `totalCount == 5000`、先頭が `id-5000`、ページを最後まで読んだ最後の1件が `id-1`(最も古い `id-0` が消えている)。
- `searchMatchesCodeAndDate`: `scannedAt` を `2026-08-05T14:03+09:00` にした1件(タイトル `"テスト本"`、`isbn13 = "9784101092058"`、`scannedCode = "4101092052"`)。`search("8/5")` で見つかる。`search("08/05")` では見つからない。`search("97841010")` で見つかる。`search("4101092052")` では見つからない(`isbn13` があるときは `isbn13` だけを見る。2026-12-10 修正: 当初の検索語 `41010920` は `isbn13` 自体に含まれており、テストとして成り立たなかった)。`search("ASIN")` では見つからない(ASIN は対象外)。`search("  ")` は全件を新しい順で返す。
- `brokenChunkIsSkipped`(Review Focus 4): 250件を追加した後、`chunk-00000002.json` を `"{ broken"` で上書き → 新しい `HistoryChunkStorage` で `loadPage(100)` が例外を出さず、ページを最後まで読むと150件(index 100〜199 が無い)。その後の `append` と `search("商品 5")` も例外を出さない。
- `removeDeletesEmptyChunkFile`: 150件を追加し、index 100〜149 の50件を `remove` → `chunk-00000002.json` が無い。続けて1件 `append` すると `chunk-00000003.json` ではなく、残っている最新チャンク(`chunk-00000001.json` は100件で満杯)の次の連番 `chunk-00000002.json` に入る。

`ScanHistoryStoreTest`(`io = UnconfinedTestDispatcher()`):

- `load` 後の `state`: 250件を入れた保存先で `items.size == 100`、`totalCount == 250`、`hasMore == true`。`loadMore()` を2回 → `items.size == 250`、`hasMore == false`。
- `add` → `state.items.first()` がその1件、`totalCount` が1増える。`loadMore()` で250件まで読んだ後に `add` すると `items.size == 100`(最新ページへ読み直す。iOS と同じ)。
- `clear()` → `items` が空、`totalCount == 0`。
- `seedDummyItems(250)` → `totalCount == 250`。

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.store.HistoryChunkStorageTest" --tests "jp.sellira.sellerlens.store.ScanHistoryStoreTest"`。Expected: コンパイルエラー。

- [ ] **Step 3: 実装する**

- ファイル名は `chunk-%08d.json`(連番は1から)。1ファイルは `List<ScanHistoryItem>` の JSON で、新しいものが先頭。最新チャンク(連番が最大)が100件未満なら先頭に入れ、満杯なら連番+1 の新しいファイルを作る。読むときは連番の降順。
- 書き込みは一時ファイルに書いてから名前を付け替える(途中で落ちても壊れたファイルを残さない)。
- `remove` で空になったチャンクはファイルを消す。詰め直さない。
- 上限を超えた分は、最も古いチャンクの末尾(最も古い1件)から消す。
- `search`: 前後の空白を除き、空なら全件。タイトルの小文字の部分一致、または `(isbn13 ?: scannedCode)` の部分一致、または `scannedAt` を `M/d`(ゼロ埋めなし、`zone`)にした文字列の部分一致。
- `from`: `listPrice = result.profitInputs?.listPrice`、`sellerCounts = result.profitInputs?.sellerCounts`。`offersResult` と `profitAlertTriggered` は null のまま(段階4で使う)。
- `ScanHistoryStore` は保存処理を `io` 上で `Mutex` で直列にし、`add` / `update` / `remove` / `clear` のたびに最新の1ページを読み直す。`JSON` の設定は `ApiClient` と同じもの(既存の定義を共有する)。
- `seedDummyItems` は `ASIN` や画像の無い、見分けのつくダミー(タイトル `"ダミー商品 N"`)を作る。呼ぶのは Task 12 のデバッグ用ボタンだけ。

- [ ] **Step 4: 通ることを確かめる** — Run: Step 2 と同じ、続けて `./gradlew assembleDebug`。Expected: 成功。

- [ ] **Step 5: コミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/models/ScanHistoryItem.kt android/app/src/main/kotlin/jp/sellira/sellerlens/store android/app/src/main/kotlin/jp/sellira/sellerlens/AppContainer.kt android/app/src/test/kotlin/jp/sellira/sellerlens/store
git commit -m "Android: 検索履歴の分割保存を追加(iOS のテストを移植)"
git push origin main
```

---

### Task 4: グラフの保存と取得

**Files:**
- Create: `P/store/GraphArchive.kt`、`P/store/GraphRepository.kt`
- Modify: `P/AppContainer.kt`、`android/app/src/main/res/xml/data_extraction_rules.xml`、`android/app/src/main/res/xml/full_backup_content.xml`
- Test: `T/store/GraphArchiveTest.kt`、`T/store/GraphRepositoryTest.kt`

**Interfaces:**
- Consumes: `ApiClient.graphData(asin)`、`ApiError.QuotaExceeded` / `KeepaBusy`、`ScanQuotaStore.apply`、`GraphData`、フィクスチャ `graph-data.json`
- Produces:

```kotlin
class GraphArchive(
    private val directory: java.io.File,
    private val maxFiles: Int = 5000,
    private val pruneSlack: Int = 200,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    val stored: SharedFlow<String>                       // 保存が終わった ASIN
    suspend fun hasData(asin: String): Boolean
    suspend fun data(asin: String): GraphData?
    suspend fun yearlyRank(asin: String, endingAtSeconds: Double): List<List<Double>>?   // ファイルが無ければ null
    suspend fun store(data: GraphData, asin: String)
    suspend fun removeAll()
}
class GraphRepository(
    private val api: ApiClient,
    private val archive: GraphArchive,
    private val quota: ScanQuotaStore,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val cacheMax: Int = 500,
) {
    sealed interface Result {
        data class Loaded(val data: GraphData) : Result
        data class Failed(val busyMessage: String?) : Result     // 混雑のときだけ文言が入る
        data object QuotaExceeded : Result
    }
    fun cached(asin: String): GraphData?                 // メモリだけ。期限切れは捨てる
    suspend fun hasLocal(asin: String): Boolean          // メモリか保存ファイルにある
    suspend fun load(asin: String, allowsRemoteFetch: Boolean): Result
    fun clearMemoryCache()
    companion object { const val CACHE_TTL_MS = 3_600_000L }
}
```

- `AppContainer` に `val graphArchive`(保存先 `File(context.filesDir, "graphs-v2")`)と `val graphs` を足す。

仕様の出どころ: `IOS/Store/GraphArchive.swift`、`IOS/Views/PriceHistoryChartView.swift:164-364`(読み込み順とキャッシュ)、`ios/tests/GraphArchiveTests.swift`。

- [ ] **Step 1: 失敗するテストを書く**

`GraphArchiveTest`(`TemporaryFolder`、`io = UnconfinedTestDispatcher()`、`data` は `graph-data.json` を読んだもの):

- `storeNotifiesAsin`(iOS のテストの移植): `stored` を集めながら `store(data, "B000TEST01")` → `"B000TEST01"` が1回流れる。`hasData("B000TEST01") == true`、`data("B000TEST01") == data`。
- `rejectsUnsafeAsin`: `store(data, "")`、`store(data, "../x")`、`store(data, "a.b")`、`store(data, "a/b")` のどれも、ディレクトリにファイルを作らず、`stored` にも流さない。`data("../x") == null`。
- `corruptFileIsDeleted`(Review Focus 4): `B000BROKEN.json` に `"{ broken"` を書いておく → `data("B000BROKEN") == null`、ファイルが消えている、`hasData("B000BROKEN") == false`。
- `yearlyRank`: `series.rank = [[t0 - 400日, 100], [t0 - 300日, 200], [t0 - 1日, 300]]` を保存 → `yearlyRank(asin, endingAtSeconds = t0)` が後ろの2行。保存していない ASIN は null。
- `prunesOldestBeyondSlack`: `maxFiles = 5, pruneSlack = 2`。7件保存(各ファイルの更新日時を1秒ずつ変える)→ 7ファイルのまま。8件目を保存 → 5ファイル、最も古い3件が消えている。
- `removeAll` → ディレクトリが空、`hasData` が false。

`GraphRepositoryTest`(`MockWebServer` + 実物の `ApiClient` + `InMemoryKeyValueStore` の `ScanQuotaStore`。組み立ては既存の `T/ui/settings/SettingsViewModelTest.kt` と同じ):

- `remoteSuccess`: 200 で `graph-data.json`(`quota.unitsRemaining = 3` を足した本文)を返す → `load("B000TEST01", true)` が `Loaded`。その後 `archive.hasData` が true、`quota.state.value.unitsRemaining == 3`、`cached("B000TEST01") != null`。
- `memoryHitSkipsNetwork`: 続けて `load` → `Loaded`、`server.requestCount == 1` のまま。
- `archiveHitSkipsNetwork`: 新しい `GraphRepository`(同じ `archive`)で `load` → `Loaded`、通信0回。
- `noRemoteFetch`: 何も無い ASIN で `load(asin, allowsRemoteFetch = false)` → `Failed(null)`、通信0回。
- `quotaExceeded`: 429 `{"error":"quota_exceeded","quota":{"unitsRemaining":0}}` → `QuotaExceeded`、`quota.state.value.unitsRemaining == 0`。
- `keepaBusy`: 429 `{"error":"keepa_busy","message":"混雑中"}` → `Failed("混雑中")`。`message` が無ければ `Failed("混み合っているので時間を空けてお試しください。")`。
- `otherFailure`: 500 → `Failed(null)`。サーバーを止めた状態 → `Failed(null)`(例外を外へ出さない)。
- `cacheExpires`: `nowMillis` を 3,600,001 ms 進める → `cached(asin) == null`。
- `cacheEvictsLeastRecentlyUsed`: `cacheMax = 2` で A・B を読み、A を `cached` で触ってから C を読む → `cached("B") == null`、A と C は残る。

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.store.Graph*"`。Expected: コンパイルエラー。

- [ ] **Step 3: 実装する**

- `load` の順序は iOS と同じ: メモリ → 保存ファイル(見つけたらメモリにも入れる)→ `allowsRemoteFetch == false` なら `Failed(null)` → `api.graphData(asin)` → メモリに入れる → `archive.store` → `quota.apply(data.quota)` → `Loaded`。iOS にある「連携済みのとき5秒待つ」処理は作らない(段階4)。
- 保存ファイルは `{asin}.json`。ASIN が空、または `/` か `.` を含むときは何もしない。
- `maxFiles + pruneSlack` を超えたら、更新日時の古い順に `maxFiles` まで消す。
- ファイルの一覧は最初に使うときに1回だけ読み、以後はメモリ上の集合で持つ。
- バックアップ: `graphs-v2` は最大で数百MBになり、Auto Backup の上限(25MB)を超えるとバックアップ全体が失敗する(iOS もバックアップ対象から外している)。`data_extraction_rules.xml` の `<cloud-backup>` と `full_backup_content.xml` に `<exclude domain="file" path="graphs-v2" />` を足す。`<device-transfer>`(端末間の直接移行。容量の上限なし)には足さない。履歴(`scan_history`)はバックアップ対象のまま。

- [ ] **Step 4: 通ることを確かめる** — Run: Step 2 と同じ、続けて `./gradlew assembleDebug lint`。Expected: 成功、lint に新しい警告なし。

- [ ] **Step 5: コミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/store android/app/src/main/kotlin/jp/sellira/sellerlens/AppContainer.kt android/app/src/main/res/xml android/app/src/test/kotlin/jp/sellira/sellerlens/store
git commit -m "Android: グラフデータの保存・キャッシュ・取得を追加"
git push origin main
```

---

### Task 5: グラフの計算と表示用の整形

**Files:**
- Create: `P/ui/chart/GraphMath.kt`、`P/ui/common/Formatters.kt`
- Test: `T/ui/chart/GraphMathTest.kt`、`T/ui/common/FormattersTest.kt`

**Interfaces:**
- Consumes: `GraphData.Series`
- Produces:

```kotlin
enum class GraphRange(val days: Int, val label: String) {
    ONE_MONTH(30, "1ヶ月"), THREE_MONTHS(90, "3ヶ月"), ONE_YEAR(365, "1年"), ALL(0, "全期間")
}
data class ChartPoint(val time: Double, val value: Double)     // time はエポック秒
data class ChartSegment(val points: List<ChartPoint>)
data class AxisScale(val min: Double, val max: Double, val ticks: List<Double>)
object GraphMath {
    fun filteredPoints(raw: List<List<Double>>, now: Double, rangeDays: Int): List<ChartPoint>
    fun segments(raw: List<List<Double>>, now: Double, rangeDays: Int): List<ChartSegment>   // 空 = 系列なし
    fun stepVertices(points: List<ChartPoint>): List<ChartPoint>
    fun xDomain(series: GraphData.Series, now: Double, rangeDays: Int): ClosedFloatingPointRange<Double>
    fun xTicks(domain: ClosedFloatingPointRange<Double>): List<Double>
    fun niceScale(dataMin: Double, dataMax: Double, targetTicks: Int = 5): AxisScale
    fun alignedRankScale(dataMin: Double, dataMax: Double, regions: Int): AxisScale?
    fun normalizeRank(rank: Double, rankScale: AxisScale, priceScale: AxisScale): Double
}
object Formatters {
    fun yen(value: Double): String                       // "¥1,500"
    fun rankAxis(value: Double): String                  // "9999" / "1万" / "10.5万"
    fun axisDate(epochSeconds: Double, zone: ZoneId): String        // "8/5"
    fun groupedRank(rank: Int?): String                  // "1,234位" / "圏外"
    fun plainRank(rank: Int?): String                    // "1234位" / "ランキング圏外"
    fun listPrice(price: Int?): String                   // "¥1,650" / "-"
    fun releaseDate(iso: String?): String                // "2025/6/17" / "-"
    fun date(epochMillis: Long?, zone: ZoneId): String   // "2026/8/14" / "-"
    fun historyDateTime(epochMillis: Long, zone: ZoneId): String    // "8/5 14:03"
}
```

仕様の出どころ: `IOS/Views/PriceHistoryChartView.swift:35-144`(目盛り)、`:716-795`(点の加工)、`:806-824`(軸の表記)、`IOS/Views/ProductSummaryHeader.swift:25-68`(見出しの整形)、`IOS/Views/SearchTabView.swift:20-37`(期間)。

- [ ] **Step 1: 失敗するテストを書く**

`GraphMathTest`。`d(n) = n * 86400.0`、`p(t, v) = ChartPoint(t, v)`、`now = d(100)`。

`filteredPoints`(窓30日 → 左端 `d(70)`):

| raw | rangeDays | 期待値 |
|---|---|---|
| `[[d10,1000],[d50,1200]]` | 30 | `[p(d70,1200), p(d100,1200)]`(左端に直前値を復元、右端を今まで延長) |
| `[[d10,1000],[d50,-1],[d90,800]]` | 30 | `[p(d90,800), p(d100,800)]`(直前が -1 なら復元しない) |
| `[[d10,1000],[d95,-1]]` | 30 | `[p(d70,1000), p(d95,-1)]`(最後が -1 なら延長しない) |
| `[[d10,-1]]` | 30 | `[]` |
| `[[d10,500],[d20,-1],[d30,700]]` | 0 | `[p(d10,500), p(d20,-1), p(d30,700), p(d100,700)]` |
| `[[d10,500],[d20]]`(長さ2でない行) | 0 | `[p(d10,500), p(d100,500)]` |
| `[]` | 30 | `[]` |

`segments`:

| raw(rangeDays = 0、now = d100) | 期待値 |
|---|---|
| `[[d10,500],[d20,-1],[d30,700]]` | `[[p(d10,500), p(d20,500)], [p(d30,700), p(d100,700)]]`(-1 の時刻に終端点を足して区切る) |
| `[[d5,-1],[d10,500]]` | `[[p(d10,500), p(d100,500)]]`(先頭の -1 は捨てる) |
| `[[d0,5],[d10,-1],[d20,-1],[d30,7]]` | `[[p(d0,5), p(d10,5)], [p(d30,7), p(d100,7)]]` |
| `[[d10,-1],[d20,-1]]` | `[]` |

`stepVertices([p(0,5), p(10,7), p(20,7)])` → `[p(0,5), p(10,5), p(10,7), p(20,7)]`(水平に進んでから垂直。値が同じなら垂直の点を足さない)。

`xDomain`: `rangeDays = 90, now = d200` → `d110..d200`。全期間で amazon / new / used / rank の最小時刻が `d10` → `d10..d200`(出品者数の3系列は見ない)。4系列とも空 → `d199..d200`。

`xTicks(d100..d200)` → `[d100, d125, d150, d175]`(4等分の左4本)。

`niceScale`(`min, max, ticks`):

| 入力 | 期待値 |
|---|---|
| `(1000, 3000)` | `1000, 3000, [1000,1500,2000,2500,3000]` |
| `(1234, 2980)` | 同上 |
| `(500, 500)` | `460, 540, [460,480,500,520,540]` |
| `(0, 0)` | `0, 1, [0, 0.5, 1]` |
| `(100, 100000)` | `0, 100000, [0,20000,40000,60000,80000,100000]` |
| `(2, 9)` | `2, 10, [2,4,6,8,10]` |

`alignedRankScale`(`min, max` と目盛りの間隔):

| 入力 | 期待値 |
|---|---|
| `(1200, 85000, 4)` | `0..200000`、間隔 50000、目盛り5個 |
| `(3, 3, 4)` | `2..4`、間隔 0.5 |
| `(50000, 50000, 5)` | `46000..56000`、間隔 2000 |
| `(1, 9, 4)` | `0..20`、間隔 5 |
| `(120000, 480000, 5)` | `100000..600000`、間隔 100000 |
| `(1, 2, 0)` | `null` |

`normalizeRank(50000, AxisScale(0, 200000, …), AxisScale(1000, 3000, …))` → `1500.0`。`normalizeRank(200000, …)` → `3000.0`(順位の数字が大きいほど上。反転しない)。

`FormattersTest`(`zone = ZoneId.of("Asia/Tokyo")`、時刻は `ZonedDateTime.of(…, zone)` から作る):

```kotlin
assertEquals("¥1,500", Formatters.yen(1500.0)); assertEquals("¥1,000", Formatters.yen(999.6)); assertEquals("¥0", Formatters.yen(0.0))
assertEquals("9999", Formatters.rankAxis(9999.0)); assertEquals("1万", Formatters.rankAxis(10000.0))
assertEquals("10万", Formatters.rankAxis(100400.0)); assertEquals("10.5万", Formatters.rankAxis(104900.0)); assertEquals("15万", Formatters.rankAxis(150000.0))
assertEquals("8/5", Formatters.axisDate(/* 2026-08-05 00:00 */, zone))
assertEquals("1,234,567位", Formatters.groupedRank(1234567)); assertEquals("0位", Formatters.groupedRank(0)); assertEquals("圏外", Formatters.groupedRank(null))
assertEquals("1234位", Formatters.plainRank(1234)); assertEquals("ランキング圏外", Formatters.plainRank(null))
assertEquals("¥1,650", Formatters.listPrice(1650)); assertEquals("-", Formatters.listPrice(null))
assertEquals("2025/6/17", Formatters.releaseDate("2025-06-17")); assertEquals("-", Formatters.releaseDate(null))
assertEquals("-", Formatters.releaseDate("2019-5")); assertEquals("-", Formatters.releaseDate("abc")); assertEquals("-", Formatters.releaseDate("2019-05-30T00:00:00Z"))
assertEquals("2026/8/14", Formatters.date(/* 2026-08-14 12:00 */, zone)); assertEquals("-", Formatters.date(null, zone))
assertEquals("8/5 14:03", Formatters.historyDateTime(/* 2026-08-05 14:03 */, zone))
```

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.ui.chart.*" --tests "jp.sellira.sellerlens.ui.common.*"`。Expected: コンパイルエラー。

- [ ] **Step 3: 実装する**

iOS の該当行をそのまま移す。iOS に書かれていない、この計画で決めた点:

- X 軸の目盛りは iOS では描画ライブラリ任せで本数が決まっていない。Android は「範囲を4等分した左4本」に固定する(`xTicks`)。
- `rankAxis` の小数第1位の丸めは Kotlin 標準(四捨五入)でよい。iOS とは `1.25万` のような値で差が出うるが、目盛りは 1・2・5 の倍数なので実際には現れない。
- 並べ替え・補間・間引き・外れ値の切り捨てはしない(iOS もしていない)。

- [ ] **Step 4: 通ることを確かめる** — Run: Step 2 と同じ。Expected: 全件成功。

- [ ] **Step 5: コミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/ui/chart/GraphMath.kt android/app/src/main/kotlin/jp/sellira/sellerlens/ui/common/Formatters.kt android/app/src/test/kotlin/jp/sellira/sellerlens/ui/chart android/app/src/test/kotlin/jp/sellira/sellerlens/ui/common
git commit -m "Android: グラフの計算関数と表示用の整形を追加"
git push origin main
```

---

### Task 6: リンクボタンの種類・URL と設定3項目

**Files:**
- Create: `P/models/LinkButtonKind.kt`、`P/ui/links/LinkUrlBuilder.kt`
- Modify: `P/store/SettingsStore.kt`
- Test: `T/models/LinkButtonKindTest.kt`、`T/ui/links/LinkUrlBuilderTest.kt`、`T/store/SettingsStoreTest.kt`(追記)

**Interfaces:**
- Consumes: `KeyValueStore`
- Produces:

```kotlin
enum class LinkButtonKind(val wire: String, val label: String, val displayName: String) {
    PURCHASE("purchase", "仕", "仕入れリストへ追加"), AMAZON("amazon", "a", "Amazon"),
    MERCARI("mercari", "m", "メルカリ"), KAKAKU("kakaku", "価", "価格.com"),
    RAKUTEN("rakuten", "R", "楽天市場"), YAHOO_SHOPPING("yahooShopping", "Y!", "Yahoo!ショッピング"),
    YAHOO_AUCTION("yahooAuction", "ヤ", "ヤフオク"), RAKUMA("rakuma", "R", "ラクマ"), KEEPA("keepa", "K", "Keepa");
    companion object {
        val DEFAULT: List<LinkButtonKind>                 // [PURCHASE, AMAZON, MERCARI, RAKUTEN]
        fun decodeList(stored: String?): List<LinkButtonKind>
        fun encodeList(kinds: List<LinkButtonKind>): String
    }
}
object LinkUrlBuilder {
    fun searchKeyword(title: String?, modelNumber: String?, byModelNumber: Boolean): String?
    fun url(kind: LinkButtonKind, asin: String?, keyword: String?): String?      // PURCHASE と条件不足は null
    fun isVisible(kind: LinkButtonKind, asin: String?, keyword: String?, purchaseEnabled: Boolean): Boolean
}
// SettingsStore に追加
val linkButtons: StateFlow<List<LinkButtonKind>>;         fun setLinkButtons(kinds: List<LinkButtonKind>)
val linkSearchByModelNumber: StateFlow<Boolean>;          fun setLinkSearchByModelNumber(value: Boolean)
val scanSuccessHapticsEnabled: StateFlow<Boolean>;        fun setScanSuccessHapticsEnabled(value: Boolean)
```

保存キーと既定値(iOS と同じ): `settings.linkButtons`(JSON の文字列配列、既定 `["purchase","amazon","mercari","rakuten"]`)、`settings.linkSearchByModelNumber`(false)、`settings.scanSuccessHapticsEnabled`(true)。

仕様の出どころ: `IOS/Models/LinkButtonKind.swift`、`IOS/Views/ResultCardActionButtons.swift:35-56`・`:174-304`、`IOS/Store/SettingsStore.swift:76-78`・`:172-185`・`:205`・`:542-548`。

- [ ] **Step 1: 失敗するテストを書く**

`LinkButtonKindTest`:

```kotlin
assertEquals(listOf(PURCHASE, AMAZON, MERCARI, RAKUTEN), LinkButtonKind.DEFAULT)
assertEquals("""["keepa","amazon","rakuma","kakaku"]""", LinkButtonKind.encodeList(listOf(KEEPA, AMAZON, RAKUMA, KAKAKU)))
assertEquals(listOf(KEEPA, AMAZON, RAKUMA, KAKAKU), LinkButtonKind.decodeList("""["keepa","amazon","rakuma","kakaku"]"""))
// 既定に戻す場合: null、壊れた JSON、知らない値、3個、5個、重複
for (bad in listOf(null, "{", """["amazon","mercari","rakuten","ebay"]""", """["amazon","mercari","rakuten"]""",
                   """["amazon","mercari","rakuten","keepa","kakaku"]""", """["amazon","amazon","mercari","rakuten"]"""))
    assertEquals(LinkButtonKind.DEFAULT, LinkButtonKind.decodeList(bad))
```

`LinkUrlBuilderTest`:

```kotlin
// 検索語
assertEquals("タイトル", LinkUrlBuilder.searchKeyword("タイトル", "ABC-1", byModelNumber = false))
assertEquals(" ABC-1 ", LinkUrlBuilder.searchKeyword("タイトル", " ABC-1 ", byModelNumber = true))   // 空白の判定だけ trim、値は原文
assertEquals("タイトル", LinkUrlBuilder.searchKeyword("タイトル", "   ", byModelNumber = true))
assertEquals("タイトル", LinkUrlBuilder.searchKeyword("タイトル", null, byModelNumber = true))
assertNull(LinkUrlBuilder.searchKeyword(null, null, byModelNumber = false))
// URL
assertEquals("https://www.amazon.co.jp/dp/B012345678/ref=olp-opf-redir?aod=1", LinkUrlBuilder.url(AMAZON, "B012345678", null))
assertEquals("https://keepa.com/#!product/5-B012345678", LinkUrlBuilder.url(KEEPA, "B012345678", null))
assertEquals("https://jp.mercari.com/search?keyword=%E3%83%AF%E3%83%B3%E3%83%94%E3%83%BC%E3%82%B9%201%E5%B7%BB", LinkUrlBuilder.url(MERCARI, null, "ワンピース 1巻"))
assertEquals("https://search.rakuten.co.jp/search/mall/%E6%9C%AC/", LinkUrlBuilder.url(RAKUTEN, null, "本"))
assertEquals("https://shopping.yahoo.co.jp/search?p=%E6%9C%AC", LinkUrlBuilder.url(YAHOO_SHOPPING, null, "本"))
assertEquals("https://auctions.yahoo.co.jp/search/search?p=%E6%9C%AC", LinkUrlBuilder.url(YAHOO_AUCTION, null, "本"))
assertEquals("https://fril.jp/s?query=%E6%9C%AC", LinkUrlBuilder.url(RAKUMA, null, "本"))
assertEquals("https://kakaku.com/search_results/%96%7B/", LinkUrlBuilder.url(KAKAKU, null, "本"))
assertEquals("https://kakaku.com/search_results/%81%60/", LinkUrlBuilder.url(KAKAKU, null, "～"))      // U+FF5E
// 記号と絵文字(Review Focus 5)
assertEquals("https://shopping.yahoo.co.jp/search?p=A%26B%20C%2B%2B%2F%23%3D%3F", LinkUrlBuilder.url(YAHOO_SHOPPING, null, "A&B C++/#=?"))
assertEquals("https://search.rakuten.co.jp/search/mall/A%26B%2FC/", LinkUrlBuilder.url(RAKUTEN, null, "A&B/C"))
assertEquals("https://kakaku.com/search_results/A%3FB/", LinkUrlBuilder.url(KAKAKU, null, "A😀B"))   // 変換できない文字は ? になる。落ちない
// null になる場合
assertNull(LinkUrlBuilder.url(AMAZON, null, "本")); assertNull(LinkUrlBuilder.url(MERCARI, "B012345678", null)); assertNull(LinkUrlBuilder.url(PURCHASE, "B012345678", "本"))
// 表示条件
assertTrue(LinkUrlBuilder.isVisible(AMAZON, "B0", null, purchaseEnabled = false)); assertFalse(LinkUrlBuilder.isVisible(AMAZON, null, "本", false))
assertTrue(LinkUrlBuilder.isVisible(MERCARI, null, "本", false)); assertFalse(LinkUrlBuilder.isVisible(MERCARI, "B0", null, false))
assertFalse(LinkUrlBuilder.isVisible(PURCHASE, "B0", "本", purchaseEnabled = false)); assertTrue(LinkUrlBuilder.isVisible(PURCHASE, "B0", null, purchaseEnabled = true))
```

`SettingsStoreTest` に追記: 3項目の既定値。`setLinkButtons` は4個・重複なしのときだけ保存し、それ以外は無視。作り直しても値が戻る。保存値が壊れているときは既定。

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.models.LinkButtonKindTest" --tests "jp.sellira.sellerlens.ui.links.*" --tests "jp.sellira.sellerlens.store.SettingsStoreTest"`。Expected: コンパイルエラー。

- [ ] **Step 3: 実装する**

iOS と違う、この計画で決めた点(設計書 8.2):

- **検索語のエンコード**: 半角英数字と `-` `.` `_` `~` 以外は、すべて UTF-8 の `%XX`(大文字)にする。iOS は `&` `+` `=` `/` などを素通しにするため、`&` を含むタイトルで検索語が途中で切れる。Android は切れない側に直す。価格.com だけは文字コードを `windows-31j`(Shift_JIS の Windows 拡張)にしてから同じ規則で `%XX` にする。変換できない文字は Java の標準どおり `?` になる。
- **仕入れボタン(`PURCHASE`)**: 種類・既定の並び・保存値は iOS のまま持つが、`purchaseEnabled = false` の間は表示しない。段階1では常に false(既定の並びだとカードに出るボタンは3つ)。段階4で仕入れリストができたら true にする。押しても何も起きないボタンを置かないため。
- 楽天のアフィリエイト URL(`hb.afl.rakuten.co.jp`)は作らない(段階3)。

- [ ] **Step 4: 通ることを確かめる** — Run: Step 2 と同じ。Expected: 全件成功。

- [ ] **Step 5: コミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/models/LinkButtonKind.kt android/app/src/main/kotlin/jp/sellira/sellerlens/ui/links android/app/src/main/kotlin/jp/sellira/sellerlens/store/SettingsStore.kt android/app/src/test/kotlin/jp/sellira/sellerlens/models android/app/src/test/kotlin/jp/sellira/sellerlens/ui/links android/app/src/test/kotlin/jp/sellira/sellerlens/store/SettingsStoreTest.kt
git commit -m "Android: リンクボタンの種類・URL 生成と設定3項目を追加"
git push origin main
```

---

### Task 7: 検索の流れ(ViewModel)

**Files:**
- Create: `P/scanner/ScanEmitter.kt`、`P/ui/search/SearchViewModel.kt`、`P/ui/search/SearchErrorText.kt`
- Test: `T/scanner/ScanEmitterTest.kt`、`T/ui/search/SearchViewModelTest.kt`、`T/ui/search/SearchErrorTextTest.kt`

**Interfaces:**
- Consumes: `ApiClient.search`、`ApiError`、`ScanHistoryStore.add`、`ScanHistoryItem.from`、`ScanQuotaStore`、`SearchCooldownStore`、`EntitlementStore`、`SettingsStore`、`SearchPolicy`、`parseManualCode`、`GraphRange`
- Produces:

```kotlin
class ScanEmitter(
    private val remainingSeconds: () -> Int,
    private val onCooldown: (remaining: Int) -> Unit,
    private val onEmit: (code: String) -> Unit,
) {
    fun offer(code: String)
    fun reset()
}
object SearchErrorText { fun message(error: Throwable): String }

enum class ScanMode(val label: String) { BARCODE("バーコード"), OCR("OCR") }
enum class SearchSource { BARCODE, OCR, MANUAL }
data class CooldownNotice(val id: Long, val remaining: Int)
data class SearchUiState(
    val scanMode: ScanMode = ScanMode.BARCODE,
    val latestResult: SearchResult? = null, val latestScannedCode: String? = null,
    val isSearching: Boolean = false,
    val searchErrorMessage: String? = null, val keepaBusyMessage: String? = null,
    val lastSearchQuotaExceeded: Boolean = false, val lastGraphQuotaExceeded: Boolean = false,
    val cooldownNotice: CooldownNotice? = null,
    val showsOcrLimitAlert: Boolean = false, val showsInvalidCodeAlert: Boolean = false,
    val graphRange: GraphRange = GraphRange.THREE_MONTHS,
)
class SearchViewModel(
    private val api: ApiClient, private val history: ScanHistoryStore, private val quota: ScanQuotaStore,
    private val cooldown: SearchCooldownStore, private val entitlements: EntitlementStore, private val settings: SettingsStore,
) : ViewModel() {
    val uiState: StateFlow<SearchUiState>
    val isQuotaExhausted: StateFlow<Boolean>
    val showsGraph: StateFlow<Boolean>
    val hapticEvents: SharedFlow<Unit>              // 読み取り成功。画面側が振動させる
    fun onDetected(code: String)                    // スキャナーから毎フレーム届きうる(正規化済み)
    fun submitManual(text: String)
    fun retryAfterBusy()
    fun setScanMode(mode: ScanMode)
    fun onGraphQuotaExceeded()
    fun setGraphRange(range: GraphRange)
    fun dismissOcrLimitAlert(); fun dismissInvalidCodeAlert(); fun clearCooldownNotice()
    fun onResume()                                  // quota.resetForNewDayIfNeeded()
}
```

仕様の出どころ: `IOS/Scanner/ScannerView.swift:474-496`(連続読み取りの抑止)、`IOS/Views/SearchTabView.swift:117-214`(検索と結果の反映)、`:379-383`、`:469-502`、`:554-563`、`:653-671`(入口の判定)、`:881-898`。

**処理の順序(iOS と同じ。この順を変えない):**

1. `onDetected(code)` → `ScanEmitter.offer`: 直前に通したコードと同じなら何もしない → `remainingSeconds() > 0` なら `onCooldown`(直前のコードは更新しない)→ 直前のコードを更新 → `onEmit`。
2. `onEmit`: `cooldownNotice = null` → 設定 `scanSuccessHapticsEnabled` が true なら `hapticEvents` に流す → 現在のモードから `source` を決めて次へ。
3. OCR で、Pro でなく、`quota.registerOcrUseIfAllowed()` が false → `showsOcrLimitAlert = true` で終わり。
4. 入口の判定(スキャン・手入力で共通): 最初に `quota.resetForNewDayIfNeeded()`(開いたまま日付が変わった場合に備える)→ 無制限でなく `canScanToday` が false → 何もせず終わり(枠切れの表示が理由を示している)→ クールダウンの残りが 0 より大きい → `cooldownNotice = CooldownNotice(新しい id, 残り秒)` で終わり → `cooldown.markSearched()` → 無制限でなければ `quota.consumeLocally()` → 検索開始。
5. 検索開始: 結果・エラー・混雑・2つの枠切れフラグを消し、`isSearching = true`、`latestScannedCode = code` → `api.search(code)`。
6. 成功: `quota.apply(result.quota)` → `codeType != UNRESOLVED` なら `history.add(ScanHistoryItem.from(code, result))`(ASIN が無くても追加)→ 画面へ反映。
7. 失敗: `KeepaBusy` → `keepaBusyMessage`(サーバーの文言、無ければ「混み合っているので時間を空けてお試しください。」)/ `QuotaExceeded` → `quota.apply(quota)`、`lastSearchQuotaExceeded = true`(文言は出さない)/ `Http` の 429 → `lastSearchQuotaExceeded = true` と文言 / その他 → `SearchErrorText.message(error)`。
8. `retryAfterBusy()` は 3・4 を通さず、`latestScannedCode` で 5 から行う。
9. `setScanMode(OCR)`: Pro でなく `canUseOcrToday` が false なら切り替えず `showsOcrLimitAlert = true`。モードが変わったら `ScanEmitter.reset()`。
10. `isQuotaExhausted = !無制限 && !canScanToday && !isSearching`。true になった時点でモードが OCR ならバーコードへ戻す。
11. `showsGraph`: Pro なら true。そうでなければ `!lastSearchQuotaExceeded && !lastGraphQuotaExceeded`。

**iOS に無い、この計画で足す点:** 検索に世代番号を付ける。5 で番号を1つ進め、6・7 で「自分の番号が最新でない」応答は、`quota.apply` と履歴への追加(6 の前半)だけ行い、画面の状態(結果・エラー・`isSearching`)には触れない。段階0の接続テストと同じ理由(古い応答が新しい表示を上書きしない)。

**エラー文言(`SearchErrorText.message`):**

| エラー | 文言 |
|---|---|
| `ApiError.Underlying`、原因が `UnknownHostException` | インターネット接続がオフラインのようです。 |
| 同、`SocketTimeoutException` | 要求がタイムアウトになりました。 |
| 同、`ConnectException` / `NoRouteToHostException` | サーバーに接続できませんでした。 |
| 同、`SSLException` | サーバーとの安全な接続を確立できませんでした。 |
| 同、その他 | 通信に失敗しました。時間を空けてお試しください。 |
| `ApiError.Http`、status 429 | 本日の無料スキャン上限に達しました。Proにアップグレードすると無制限に使えます。 |
| `ApiError.Http`、status 500〜599 | サーバーエラーが発生しました(`status`)。時間を空けてお試しください。 |
| `ApiError.Http`、その他 | サーバーエラー(`status`) |
| `ApiError.Decoding` | 応答の解析に失敗しました。 |
| `ApiError.InvalidBaseUrl` / `InvalidResponse` / `RateLimited` / `KeepaBusy` / `QuotaExceeded` | そのエラーの `message` |
| `ApiError` 以外 | 通信に失敗しました。時間を空けてお試しください。 |

応答本文(`Http.body`)と例外の英語メッセージは、どの場合も画面に出さない。

- [ ] **Step 1: 失敗するテストを書く**

`ScanEmitterTest`(`remaining` は変数。`emitted` と `cooldowns` に記録):

```kotlin
emitter.offer("A"); assertEquals(listOf("A"), emitted)
emitter.offer("A"); emitter.offer("A"); assertEquals(listOf("A"), emitted); assertTrue(cooldowns.isEmpty())   // 同じコードは無言で捨てる
remaining = 3; emitter.offer("B"); assertEquals(listOf("A"), emitted); assertEquals(listOf(3), cooldowns)
emitter.offer("A"); assertEquals(listOf(3), cooldowns)            // 直前のコードは A のまま
remaining = 0; emitter.offer("B"); assertEquals(listOf("A", "B"), emitted)
emitter.offer("B"); assertEquals(listOf("A", "B"), emitted)
emitter.reset(); emitter.offer("B"); assertEquals(listOf("A", "B", "B"), emitted)
```

`SearchErrorTextTest`: 上の表の各行を1つずつ。加えて `ApiError.Http(502, "<html>Bad Gateway</html>")` の文言に `html` が含まれないこと、`ApiError.Underlying(UnknownHostException("api.sellira.jp"))` の文言に `api.sellira.jp` が含まれないこと(Review Focus 1)。

`SearchViewModelTest`(`MockWebServer` + 実物の `ApiClient`、`InMemoryKeyValueStore`、`TemporaryFolder` の履歴、時計を差し替えた `SearchCooldownStore`、`Dispatchers.setMain(UnconfinedTestDispatcher())`。結果待ちは既存の `SettingsViewModelTest` の `awaitResult` と同じやり方):

- `successUpdatesStateQuotaAndHistory`: `search-keepa.json` に `"quota":{"unitsRemaining":3}` を足した本文 → `submitManual("4901234567894")` → `latestResult != null`、`isSearching == false`、`latestScannedCode == "4901234567894"`、`quota.state.value.unitsRemaining == 3`、履歴1件でその `scannedCode` が同じ。送った要求の `code` が `4901234567894`。
- `manualIsbn10IsConverted`: `submitManual("4101092052")` → 要求の `code` が `9784101092058`。
- `manualInvalidShowsAlert`: `submitManual("abc")` → `showsInvalidCodeAlert == true`、通信0回。`submitManual("  ")` → 何も変わらない。
- `unresolvedIsNotSavedToHistory`: `{"codeType":"unresolved"}` → `latestResult?.codeType == UNRESOLVED`、履歴0件。
- `resultWithoutAsinIsSaved`: `{"codeType":"jan","title":"x"}` → 履歴1件。
- `keepaBusy`: 429 `keepa_busy` → `keepaBusyMessage != null`、`searchErrorMessage == null`。続けて `retryAfterBusy()` → クールダウン中でも要求が飛ぶ(`requestCount == 2`)、`quota` の残りは2回目で減らない。
- `quotaExceeded`: 429 `quota_exceeded`(`quota.unitsRemaining = 0`)→ `lastSearchQuotaExceeded == true`、`searchErrorMessage == null`、`isQuotaExhausted.value == true`、`showsGraph.value == false`。
- `http429Other`: 429 `{"error":"other"}` → 文言が「本日の無料スキャン上限に達しました。Proにアップグレードすると無制限に使えます。」。
- `offline`(Review Focus 1): サーバーを止めてから検索 → `searchErrorMessage == "サーバーに接続できませんでした。"`、`isSearching == false`。
- `htmlErrorBodyIsNotShown`(Review Focus 1): 502 で本文 `<html>…</html>` → 文言が「サーバーエラーが発生しました(502)。時間を空けてお試しください。」。
- `cooldownBlocksSecondSearch`(Review Focus 2): 1回目の成功の後、時計を2.3秒進めて `submitManual(別のコード)` → 通信は1回のまま、`cooldownNotice?.remaining == 5`、`quota` の残りは1回分しか減っていない。7秒進めると通る。
- `sameCodeEveryFrameSearchesOnce`(Review Focus 2): `onDetected("4901234567894")` を30回 → 通信1回、残りは1回分だけ減る、`hapticEvents` は1回。
- `differentCodeDuringCooldown`(Review Focus 2): 1件読んだ直後に `onDetected(別のコード)` → 通信1回のまま、`cooldownNotice != null`。7秒後に同じ別コードをもう一度 → 通る。
- `staleResponseDoesNotOverwrite`(Review Focus 2): 1回目の応答を遅らせ(`MockResponse` の遅延)、時計を8秒進めて2回目を検索し、2回目を先に返す → 最後の `latestScannedCode` と `latestResult` は2回目のもの。両方とも履歴に入っている(2件)。
- `quotaZeroDoesNotSearch`: 残り0で `submitManual` → 通信0回、`searchErrorMessage == null`。
- `dayRolloverUnblocksSearch`(Review Focus 3): 残り0のまま `ScanQuotaStore` の日付を翌日に変えて `submitManual` → 検索される(通信1回)。
- `ocrLimit`: OCR モードで、時計を進めながら別々のコードを5回読む → 5回とも検索される。6回目 → `showsOcrLimitAlert == true`、通信は増えない。その状態で `setScanMode(BARCODE)` の後 `setScanMode(OCR)` → モードは BARCODE のまま、`showsOcrLimitAlert == true`。
- `hapticsFollowSetting`: `setScanSuccessHapticsEnabled(false)` → `onDetected` で `hapticEvents` が流れない。
- `quotaExhaustionForcesBarcodeMode`: OCR モードで残りを0にする応答 → `scanMode == BARCODE`。
- `modeSwitchResetsDedupe`: 読んだコードを、モードを切り替えて戻した後(時計は進める)にもう一度 → 検索される。

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.scanner.ScanEmitterTest" --tests "jp.sellira.sellerlens.ui.search.*"`。Expected: コンパイルエラー。

- [ ] **Step 3: 実装する** — 上の「処理の順序」「エラー文言」のとおり。`ScanEmitter` は ViewModel が1つ持つ(タブを離れて戻っても「直前のコード」が残る。iOS と同じ)。

- [ ] **Step 4: 通ることを確かめる** — Run: Step 2 と同じ、続けて `./gradlew testDebugUnitTest`(全件)。Expected: 全件成功。

- [ ] **Step 5: コミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/scanner/ScanEmitter.kt android/app/src/main/kotlin/jp/sellira/sellerlens/ui/search android/app/src/test/kotlin/jp/sellira/sellerlens/scanner/ScanEmitterTest.kt android/app/src/test/kotlin/jp/sellira/sellerlens/ui/search
git commit -m "Android: 検索の流れ(入口の判定・エラー文言・履歴への追加)を追加"
git push origin main
```

---

### Task 8: 検索タブの画面と偽サーバー

**Files:**
- Create: `P/ui/search/SearchBar.kt`、`LatestResultCard.kt`、`KeepaBusyCard.kt`、`ScanModeToggle.kt`、`QuotaExhaustedOverlay.kt`、`CooldownPill.kt`
- Create: `P/ui/links/LinkButtonsRow.kt`、`P/ui/links/LinkButtonStyle.kt`、`P/ui/common/ProductImage.kt`、`P/ui/common/Browser.kt`
- Create: `android/scripts/fake_server.py`
- Modify: `P/ui/search/SearchTab.kt`(置き換え)、`P/ui/RootScreen.kt`、`P/store/AppNavigation.kt`、`P/MainActivity.kt`、`android/gradle/libs.versions.toml`、`android/app/build.gradle.kts`、`android/app/src/main/res/values/strings.xml`、`README.md`
- Test: `T/ui/links/LinkButtonStyleTest.kt`、`T/store/AppNavigationTest.kt`(追記)

**Interfaces:**
- Consumes: `SearchViewModel`、`SearchUiState`、`LinkButtonKind`、`LinkUrlBuilder`、`Formatters.plainRank`、`SettingsStore.linkButtons` / `linkSearchByModelNumber`
- Produces:

```kotlin
@Composable fun SearchTab(container: AppContainer, modifier: Modifier = Modifier)
@Composable fun LinkButtonsRow(kinds: List<LinkButtonKind>, asin: String?, keyword: String?,
                               onOpenLink: (String) -> Unit, modifier: Modifier = Modifier,
                               onPurchaseTap: (() -> Unit)? = null)      // null の間は仕入れボタンを出さない
@Composable fun ProductImage(url: String?, modifier: Modifier = Modifier)   // 読み込み中 / 失敗・URL なし(画像アイコン)/ 成功
fun openInBrowser(context: Context, url: String)                           // Custom Tabs。開けなければ何もしない
data class QuotaAction(val title: String, val subtitle: String?, val icon: ImageVector,
                       val emphasized: Boolean, val enabled: Boolean, val onClick: () -> Unit)
@Composable fun QuotaExhaustedOverlay(actions: List<QuotaAction>, modifier: Modifier = Modifier)
object LinkButtonStyle {
    fun background(kind: LinkButtonKind): Color; fun foreground(kind: LinkButtonKind): Color
    fun fontSizeSp(kind: LinkButtonKind): Float
}
// AppNavigation に追加(iOS の pendingDebugSearchCode に当たる)
val pendingDebugSearchCode: StateFlow<String?>; fun setPendingDebugSearchCode(code: String?)
```

- スキャナーとグラフは後のタスクで入れる。`SearchTab` の中身は、スキャナーの場所とグラフの場所を引数(`@Composable` の関数)で受け取る形にし、このタスクでは黒い箱と「何も無し」を渡す。

仕様の出どころ: `IOS/Views/SearchTabView.swift:334-361`(構成)、`:840-939`(検索バー、モード切替)、`:943-998`・`:762-813`(結果領域)、`:1119-1273`(結果カード)、`IOS/Views/QuotaPaywallOverlay.swift`、`IOS/Views/ResultCardActionButtons.swift:58-172`、`IOS/Scanner/ScannerView.swift:164-226`(「あと◯秒」の表示)。

**画面の構成(上から):**

```
┌──────────────────────────────┐
│ 🔍 ISBN、JANコードで検索   [キャンセル] │  ← 入力中だけ「キャンセル」
├──────────────────────────────┤
│                              │
│   (カメラ。画面の高さ × 0.35)    │  ← 中央に「あと5秒」/ 枠切れの表示が重なる
│                              │
│ [ バーコード ]      OCR        │  ← 下端。黒 35% の帯、選択中は白い枠
├──────────────────────────────┤
│ ┌────┐ 商品タイトル(2行まで)     │
│ │画像│ ▣ 4901234567894         │
│ │80dp│ ↗ 1234位   [a][m][R]    │  ← リンクボタン(高さ34)
│ └────┘                        │
├──────────────────────────────┤
│ (グラフと期間の切替。Task 9)      │
└──────────────────────────────┘
```

全体を1つの縦スクロールに入れる(キーボードが出ても検索バーが隠れない。横向きや幅の広い画面でも、スクロールすれば全部に届く)。

**決めてある値と文言:**

- 検索バー: プレースホルダ「ISBN、JANコードで検索」。キーボードは英数字(`KeyboardType.Ascii`)、決定キーは「検索」(`ImeAction.Search`)、自動修正なし。数字専用のキーボードにしないのは、ISBN-10 の末尾の `X` を打てるようにするため(iOS と同じ理由)。決定で `submitManual`。送信後も入力は消さない。「キャンセル」は入力を空にしてフォーカスを外す。
- 入力が不正: ダイアログ「入力が間違っています。10桁or13桁で入力してください。」、ボタン「OK」。
- モード切替: 「バーコード」「OCR」。OCR が今日の上限に達していたら OCR に鍵のアイコン(Material の `Lock`)を添える。
- OCR の上限: ダイアログ「OCR機能を無制限に使うにはProにアップグレードしてください。」、ボタンは「閉じる」だけ(「アップグレード」は段階3で足す)。
- 結果領域(上から優先): 検索中「検索中…」とスピナー → 結果カード → 混雑カード(メッセージと「再試行」。Amazon 連携や Keepa キーへの誘導リンクは出さない)→ エラー文言(赤、小さめ)→ 何も無し。
- 結果カード: 画像80dp・角丸8。タイトル2行まで、null は「(タイトル不明)」。`UNRESOLVED` はタイトルの代わりに「見つかりません」(橙)で、リンクボタンを出さない。コードは `latestScannedCode`。順位は `Formatters.plainRank`。リンクボタンは設定の4つ(`settings.linkButtons`)を保存順に、表示条件を満たすものだけ等幅で並べる。
- リンクボタン: 高さ34dp、角丸12dp、左上→右下のグラデーション(地色 → 明度を 0.15 下げた色)、影。色と文字は下の表。押すと `LinkUrlBuilder.url` を Custom Tabs で開く。読み上げ用の名前は `displayName`。

| 種類 | 地色 | 文字色 | 文字 | 文字の大きさ | 太さ・書体 |
|---|---|---|---|---|---|
| PURCHASE | `#3B82F6` | 白 | カートに + のアイコン | — | — |
| AMAZON | `#FF9900` | 白 | a | 26 | 太字 |
| MERCARI | `#F04545` | 白 | m | 26 | 太字 |
| KAKAKU | `#E5E7EB` | `#1D4ED8` | 価 | 15 | 太字 |
| RAKUTEN | `#BF2121` | 白 | R | 20 | 太字 |
| YAHOO_SHOPPING | `#E5E7EB` | `#E60033` | Y! | 20 | 極太・セリフ体 |
| YAHOO_AUCTION | `#FBDA54` | 黒 | ヤ | 15 | 極太 |
| RAKUMA | `#E5E7EB` | `#1D4ED8` | R | 20 | 太字 |
| KEEPA | `#2B3D4F` | 白 | K | 20 | 太字 |

- 枠切れの表示: カメラの上に黒 75% を重ね、見出し「本日の無料スキャンを使い切りました」。その下に `actions` のボタンを並べる。段階1では `actions` は空(Pro・動画・Amazon 連携のボタンは後の段階が足す)。
- 「あと◯秒」: `cooldownNotice` が変わるたびにカメラの中央へ出す。黒 60%、角丸14、白の「あと`remaining`秒」。`remaining + 0.1` 秒で消し、消すときに `clearCooldownNotice()` を呼ぶ。補足の文(iOS の「Amazon連携で待ち時間が1秒になります」)を出す引数 `hint: String?` を用意し、段階1では null を渡す。
- 画面が前面に戻るたび(`ON_RESUME`)に `viewModel.onResume()` を呼ぶ(日付またぎ。Review Focus 3)。
- デバッグビルドだけ、起動インテントの `debugSearchCode`(文字列)を `AppNavigation.setPendingDebugSearchCode` に渡し、検索タブが受け取って `submitManual` し、null に戻す(iOS の起動引数 `-debugSearchCode` に当たる。既存の `debugTab` と同じ場所に書く)。
- デバッグビルドだけ、起動インテントの `debugServerUrl`(文字列)があれば、先に `settings.setServerURLString` で保存する。`debugSearchCode` は、その時点のサーバー URL のホストが `10.0.2.2`・`localhost`・`127.0.0.1` のいずれかのときだけ受け付け、それ以外(本番を含む)では無視する(判定は `P/store/DebugServerGuard.kt` の `isLocalDebugServer`。2026-12-10 のレビューで、当初の「既定 URL との一致で無視」から許可リスト方式へ厳格化)。自動操作で本番へ検索を送らないための安全策(2026-12-10 事前点検で追加)。
- 色は Material 3 のテーマから選ぶ(ライト・ダークの両方で読めること)。アイコンは `material-icons-extended` から選ぶ。

**追加する依存(必要性・代替・コスト):**

- Coil: 商品画像を URL から読み込んで表示する(読み込み中・失敗の表示、メモリとディスクのキャッシュ)。代替は自作だが、キャッシュと一覧での取り消しを自分で書くことになる。コストは APK が数百 KB 増えること。外すときは `ProductImage.kt` の1ファイルを書き換えれば済む。
- `androidx.browser`: リンクをアプリ内ブラウザ(Custom Tabs)で開く。代替は外部ブラウザへ渡すだけの `Intent` だが、アプリから離れてしまい iOS(アプリ内ブラウザ)と操作感が変わる。外すときは `Browser.kt` の1関数を書き換える。

**偽サーバー `android/scripts/fake_server.py`:** Python の標準ライブラリだけで書く(約80行)。`127.0.0.1:8787` で待ち受け、`android/app/src/test/resources/fixtures/` の JSON を返す。必要性: 本番の検索は Keepa のトークンと無料枠を使うので、画面の確認に使えない。代替の `wrangler dev` は Keepa の鍵が手元に無く検索が動かない。コスト: 開発専用の1ファイル。

| 要求 | 応答 |
|---|---|
| `GET /health` | 既存の `ApiClientTest` が接続テストの成功に使っている本文 |
| `GET /api/notice` | `notice.json` |
| `GET /api/search?code=0000000000000` | `{"codeType":"unresolved"}` |
| `GET /api/search?code=9990000000001` | 429 `{"error":"quota_exceeded","quota":{"unitsRemaining":0}}` |
| `GET /api/search?code=9990000000002` | 429 `{"error":"keepa_busy","message":"混み合っているので時間を空けてお試しください。"}` |
| `GET /api/search?code=9990000000003` | 502、本文は HTML |
| `GET /api/search?code=` その他 | `search-keepa.json` に `quota.unitsRemaining` を足したもの。4 から始めて呼ぶたびに1減らす(0 で止まる) |
| `GET /api/graph-data?asin=` | `graph-data.json`。時刻が古くて3ヶ月の表示が直線だけになるなら、現在時刻を基準に時刻をずらして返す |

- [ ] **Step 1: 失敗するテストを書く**

`LinkButtonStyleTest`: 上の表の「文字の大きさ」を9種類とも確かめる(`fontSizeSp(AMAZON) == 26f`、`fontSizeSp(KAKAKU) == 15f`、`fontSizeSp(YAHOO_SHOPPING) == 20f` …)。規則は iOS と同じ(文字がすべて ASCII なら 20、そうでなく2文字以上なら 11、それ以外 15。`a` と `m` だけ 1.3 倍)。

`AppNavigationTest` に追記: `pendingDebugSearchCode` の初期値は null。設定した値が読め、null に戻せる。

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.ui.links.LinkButtonStyleTest" --tests "jp.sellira.sellerlens.store.AppNavigationTest"`。Expected: コンパイルエラー。

- [ ] **Step 3: 依存を足し、画面と偽サーバーを実装する** — 上の「画面の構成」「決めてある値と文言」のとおり。

- [ ] **Step 4: ビルドとテスト** — Run: `./gradlew assembleDebug testDebugUnitTest lint`。Expected: 成功、lint に新しい警告なし。

- [ ] **Step 5: エミュレータで確かめる**

1. `python3 scripts/fake_server.py` を別の端末で起動し、`curl -s http://127.0.0.1:8787/health` が成功することを確かめる。
2. デバッグ版を入れ、`adb shell am start -n jp.sellira.sellerlens/.MainActivity --es debugServerUrl http://10.0.2.2:8787 --ei debugTab 3` で起動し、設定タブのサーバー URL が変わっていること、「接続テスト」が成功することを確かめる。
3. 次の起動でスクリーンショットを撮る(`adb shell am start -n jp.sellira.sellerlens/.MainActivity --es debugServerUrl http://10.0.2.2:8787 --es debugSearchCode <コード>`、`adb exec-out screencap -p > …`)。保存先は報告用の作業フォルダ(リポジトリに入れない)。
   - `4901234567894` → 結果カード(画像、タイトル、コード、順位、リンクボタン3つ)
   - `0000000000000` →「見つかりません」、リンクボタンなし
   - `9990000000002` → 混雑カードと「再試行」
   - `9990000000003` →「サーバーエラーが発生しました(502)。…」
   - `9990000000001` → カメラの場所に「本日の無料スキャンを使い切りました」
   - 検索バーに `abc` を入れて決定 → 不正入力のダイアログ
4. ダークテーマ(`adb shell cmd uimode night yes`)で結果カードを1枚撮り、文字が読めることを確かめる。終わったら `night no` に戻す。
5. リンクボタンを1つ押して Custom Tabs が開き、戻るとアプリに戻ることを確かめる。

Expected: 各画面が上の仕様どおり。落ちない。

- [ ] **Step 6: README とコミット**

`README.md` の「## 実装履歴」の先頭に1行(日付、Android 版の検索タブ・結果カード・リンクボタン・手入力検索を追加したこと)。

```bash
git add android/app android/gradle/libs.versions.toml android/scripts/fake_server.py README.md
git commit -m "Android: 検索タブの画面(検索バー・結果カード・リンクボタン)と開発用の偽サーバーを追加"
git push origin main
```

---

### Task 9: 価格推移グラフの画面

**Files:**
- Create: `P/ui/chart/PriceHistoryChart.kt`、`P/ui/chart/ChartCanvas.kt`、`P/ui/chart/ChartLegend.kt`、`P/ui/chart/GraphRangeSegment.kt`
- Modify: `P/ui/search/SearchTab.kt`、`README.md`

**Interfaces:**
- Consumes: `GraphRepository.load` / `Result`、`GraphMath`、`Formatters.yen` / `rankAxis` / `axisDate`、`GraphRange`、`SearchViewModel.showsGraph` / `onGraphQuotaExceeded` / `setGraphRange`
- Produces:

```kotlin
@Composable fun PriceHistoryChart(asin: String, range: GraphRange, graphs: GraphRepository,
                                  modifier: Modifier = Modifier, allowsRemoteFetch: Boolean = true,
                                  onQuotaExceeded: () -> Unit = {})
@Composable fun GraphRangeSegment(selected: GraphRange, onSelect: (GraphRange) -> Unit, modifier: Modifier = Modifier)
```

仕様の出どころ: `IOS/Views/PriceHistoryChartView.swift:235-241`(高さと色)、`:340-412`(状態と構成)、`:430-523`(凡例、出品者数)、`:540-709`(メインのグラフ)、`IOS/Views/SearchTabView.swift:1074-1114`。

**決めてある値:**

- グラフに操作は無い(表示だけ)。
- 読み込み: `asin` が変わるか「タップして再読み込み」が押されるたびに `graphs.load(asin, allowsRemoteFetch)`。`QuotaExceeded` は失敗の表示にして `onQuotaExceeded()` を呼ぶ。
- 状態ごとの表示(高さ140dp を保つ): 読み込み中はスピナー / 失敗は「グラフを一時的に取得できません」(混雑のときは `busyMessage`)と「タップして再読み込み」/ Amazon・新品・中古・ランキングがすべて空なら「履歴データがありません」(出品者数だけあっても同じ)。
- メインのグラフ(高さ140dp): 描く順は Amazon(下に薄い面、不透明度 0.15)→ 新品 → 中古 → ランキング。すべて階段状の線(`GraphMath.stepVertices`)、線幅1dp、区間(`ChartSegment`)どうしは結ばない。左の軸は `niceScale` の目盛りに「¥1,500」、横線あり。ランキングがあれば `alignedRankScale(…, regions = 目盛りの数 - 1)` で価格の軸に重ね(`normalizeRank`)、右の軸に同じ高さで `rankAxis`。`alignedRankScale` が null か幅が 0 以下ならランキングを描かない。価格の系列が1つも無くランキングだけなら、ランキングを実際の値のまま `niceScale` で描き、右の軸だけ出す。
- 出品者数のグラフ(高さ100dp、メインの下に14dp 空ける): 中古 → 新品 → コレクターの順。左の軸だけ、ラベルは整数。X の範囲はメインと同じ。3系列とも空ならグラフも凡例も出さない。
- X 軸: `GraphMath.xTicks` の4本に縦線と「8/5」。ラベルは線の右に置く。
- 軸のラベルは 9sp。
- 凡例(常に全項目): メインは「価格とランキング」(太字)と、右に ランキング / Amazon / 新品 / 中古。出品者数は「出品者数」(太字)と 中古 / 新品 / コレクター。各項目は直径7dp の丸とラベル。
- 色(ライト / ダーク): Amazon `#FF9500` / `#FF9F0A`、新品 `#007AFF` / `#0A84FF`、中古 = テーマの文字色(`onSurface`)、ランキング `#34C759` / `#30D158`、コレクター `#87C7FA`。
- 期間の切替: 「1ヶ月」「3ヶ月」「1年」「全期間」の4等分。選択中は基調色の地に白文字、ほかは基調色の文字。基調色の1dp の枠、角丸8dp。切り替えても通信しない。選んだ値は `SearchUiState.graphRange`(保存はしない。検索をまたいで残る)。
- 「今」の時刻は、データを受け取った時点で1回だけ取り、描画のたびに取り直さない。
- 検索タブへの組み込み: `showsGraph` が true で、結果に ASIN があるときだけ、結果カードの下にグラフと期間の切替を出す。それ以外は何も出さない。

- [ ] **Step 1: 実装する**(計算は Task 5 でテスト済み。このタスクは描画だけなので、新しい単体テストは無い)

- [ ] **Step 2: ビルドとテスト** — Run: `./gradlew assembleDebug testDebugUnitTest lint`。Expected: 成功。

- [ ] **Step 3: エミュレータで確かめる**(偽サーバーを起動)

- `debugSearchCode 4901234567894` → 結果カードの下に、メインのグラフ・凡例・出品者数のグラフ・期間の切替。スクリーンショットを撮り、軸のラベルが重なっていないこと、右の軸に「万」の表記が出ることを確かめる。
- 期間を4つとも切り替えて1枚ずつ撮る。
- ダークテーマで1枚。
- 偽サーバーの `/api/graph-data` を 500 にして(切り替えの引数を足してよい)検索 → 失敗の表示と「タップして再読み込み」を撮る。500 を戻してタップ → グラフが出る。
- `adb shell dumpsys gfxinfo jp.sellira.sellerlens` で、グラフを表示したまま上下にスクロールしたときのコマ落ちが目立たないことを確かめる(数値を報告に書く)。

- [ ] **Step 4: README とコミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/ui/chart android/app/src/main/kotlin/jp/sellira/sellerlens/ui/search/SearchTab.kt android/scripts/fake_server.py README.md
git commit -m "Android: 価格・ランキング・出品者数のグラフを追加"
git push origin main
```

---

### Task 10: スキャナー(カメラ、バーコード、OCR、許可)

**Files:**
- Create: `P/scanner/ScannerView.kt`、`P/scanner/ScanAnalyzer.kt`、`P/scanner/FrameThrottle.kt`、`P/ui/search/CameraPermissionOverlay.kt`
- Modify: `P/ui/search/SearchTab.kt`、`android/app/src/main/AndroidManifest.xml`、`android/gradle/libs.versions.toml`、`android/app/build.gradle.kts`、`README.md`
- Test: `T/scanner/FrameThrottleTest.kt`

**Interfaces:**
- Consumes: `BarcodeNormalizer`、`BarcodeSymbology`、`OcrCodeExtractor`、`SearchViewModel.onDetected` / `hapticEvents`、`ScanMode`
- Produces:

```kotlin
class FrameThrottle(private val intervalMillis: Long, private val nowMillis: () -> Long) {
    fun tryAcquire(): Boolean        // 前回 true を返してから intervalMillis 未満なら false
}
@Composable fun ScannerView(isActive: Boolean, isOcrMode: Boolean, onDetected: (String) -> Unit, modifier: Modifier = Modifier)
@Composable fun CameraPermissionOverlay(onOpenSettings: () -> Unit, modifier: Modifier = Modifier)
```

仕様の出どころ: 設計書 5.4、`IOS/Scanner/ScannerView.swift:297-377`(カメラ)、`:502-611`(検出)、`:236-241`・`:454-463`(緑の枠)、`IOS/Views/CameraPermissionOverlay.swift`、`IOS/Views/SearchTabView.swift:543-611`。

**決めてある値:**

- マニフェスト: `<uses-permission android:name="android.permission.CAMERA" />` と `<uses-feature android:name="android.hardware.camera" android:required="true" />`(背面カメラの無い端末には配らない。カメラが無いときの画面を作らずに済む)。
- カメラ: 背面、連続オートフォーカス(標準設定)、タップでピント合わせ(設計書 5.4)。ピンチでのズームは無効。ライト・読み取り枠・ガイド文・効果音は無い。プレビューは枠いっぱいに拡大して切り抜く(`FILL_CENTER`)。
- 構成の推奨: `LifecycleCameraController` + `PreviewView` + `MlKitAnalyzer`(座標を画面基準で受け取れる `COORDINATE_SYSTEM_VIEW_REFERENCED`)。着手時に公式ドキュメントで API を確かめ、この構成が使えなければ `ImageAnalysis` と自前の座標変換にしてよい(報告に書く)。
- バーコード: 形式は EAN-13 と UPC-A だけを要求する。検出した値を `BarcodeNormalizer.normalize` に通し、null でなければ緑の枠を出して `onDetected` を呼ぶ(1回の検出で確定。回数の要件は無い)。
- OCR: ML Kit の文字認識(ラテン文字、同梱版)。解析は 0.3 秒に1回まで(`FrameThrottle(300, …)`)、同時に1件だけ。認識結果を行の順に `OcrCodeExtractor.extractCode` に通し、最初に null でなかった行で確定して、その行に緑の枠(外側へ6dp 広げる)を出して `onDetected` を呼ぶ。信頼度の判定や複数フレームの照合はしない。
- バーコードモードでは文字認識を動かさず、OCR モードではバーコード検出を動かさない。
- 緑の枠: 線幅3dp、角丸4dp、`#34C759`、0.6秒で消す。
- `onDetected` はメインスレッドで呼ぶ。
- カメラを動かす条件: 検索タブが表示中、画面が前面(`RESUMED`)、枠切れでない、カメラの許可がある。条件を外れたらカメラを止める。
- 許可: 検索タブを最初に表示したとき、許可が無ければ、プロセスにつき1回だけ自動で許可を求める(OS のダイアログ。自前の事前説明は出さない)。求めた結果が拒否、または「今後表示しない」で即拒否なら、カメラの場所に案内を重ねる。画面が前面に戻るたびに許可の状態を読み直す(設定アプリで許可して戻ったら案内が消えてカメラが動く)。枠切れの表示があるときは案内を出さない(枠切れが優先)。
- 案内の文言: 見出し「カメラへのアクセスを許可してください」、本文「バーコードをスキャンするためにカメラを使用します。設定アプリから許可できます。」、ボタン「設定を開く」(このアプリの詳細設定画面 `Settings.ACTION_APPLICATION_DETAILS_SETTINGS` を開く)。黒 75% の背景、カメラのアイコン。
- 振動: `hapticEvents` を受けたら `HapticFeedbackConstants.CONFIRM`(API 30 以上。それ未満は `VIRTUAL_KEY`)。`VIBRATE` の権限は要らない。
- 検索タブの「黒い箱」を `ScannerView` に置き換える。

**追加する依存(必要性・代替・コスト):**

- CameraX: カメラのプレビューとフレームの取得。代替の Camera2 を直接使う方法は、端末ごとの差の吸収と画面回転の処理を自分で書くことになる。
- ML Kit(同梱版の2つ): バーコードと文字の認識。代替の Google Play 開発者サービス版はアプリが小さくなるが、初回にモデルのダウンロード待ちが入る(設計書 5.3 が同梱版と決めている)。コストは APK の増加(合わせて十数 MB の見込み。実測して報告する)。外すなら `ScanAnalyzer.kt` を差し替える。

- [ ] **Step 1: 失敗するテストを書く**

`FrameThrottleTest`: `intervalMillis = 300`。時刻 0 → true、100 → false、299 → false、300 → true、450 → false、600 → true。

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.scanner.FrameThrottleTest"`。Expected: コンパイルエラー。

- [ ] **Step 3: 依存を足して実装する**

- [ ] **Step 4: ビルドとテスト** — Run: `./gradlew assembleDebug testDebugUnitTest lint`。Expected: 成功。デバッグ APK の大きさを、このタスクの前後で比べて報告に書く。

- [ ] **Step 5: エミュレータで確かめる**(エミュレータの背面カメラは模擬映像。実際の読み取りは確かめられない)

1. `adb shell pm clear jp.sellira.sellerlens` の後に起動 → OS の許可ダイアログが出る(撮る)。
2. 許可 → カメラの映像が出て、モード切替が下端に重なる(撮る)。画面をタップしても落ちない。
3. 「OCR」に切り替えて10秒置く → 落ちない。`adb logcat` に例外が出ていない。
4. 履歴タブへ切り替えて戻る、ホームへ出て戻る → カメラが再開する。
5. `adb shell pm revoke jp.sellira.sellerlens android.permission.CAMERA` の後に起動し、ダイアログで拒否 → 案内が出る(撮る)。「設定を開く」でこのアプリの設定画面が開く。`adb shell pm grant …` で許可して戻る → 案内が消えてカメラが動く。
6. 偽サーバーで `9990000000001` を検索 → 枠切れの表示が出て、カメラが止まる。

Expected: 上のとおり。実機での読み取りの確認は依頼者が行う(この計画の範囲外)。

- [ ] **Step 6: README とコミット**

```bash
git add android/app android/gradle/libs.versions.toml README.md
git commit -m "Android: スキャナー(バーコード・OCR・カメラ許可の案内)を追加"
git push origin main
```

---

### Task 11: 履歴タブと商品詳細

**Files:**
- Create: `P/ui/products/ProductsViewModel.kt`、`HistoryRow.kt`、`MiniRankChart.kt`、`ProductDetailScreen.kt`、`P/ui/common/ProductSummaryHeader.kt`
- Modify: `P/ui/products/ProductsTab.kt`(置き換え)、`P/ui/RootScreen.kt`、`android/app/src/main/res/values/strings.xml`、`README.md`
- Test: `T/ui/products/ProductsViewModelTest.kt`

**Interfaces:**
- Consumes: `ScanHistoryStore`、`GraphArchive.yearlyRank` / `stored`、`GraphRepository.hasLocal`、`PriceHistoryChart(allowsRemoteFetch = false)`、`GraphRangeSegment`、`LinkButtonsRow`、`ProductImage`、`Formatters`
- Produces:

```kotlin
class ProductsViewModel(private val history: ScanHistoryStore) : ViewModel() {
    data class UiState(
        val query: String = "",
        val searchResults: List<ScanHistoryItem>? = null,     // null = 検索していない
        val isSelecting: Boolean = false, val selectedIds: Set<String> = emptySet(),
        val showsDeleteConfirm: Boolean = false,
        val detailItem: ScanHistoryItem? = null,
    )
    val uiState: StateFlow<UiState>
    val historyState: StateFlow<ScanHistoryStore.State>
    fun setQuery(text: String)
    fun enterSelection(); fun exitSelection(); fun toggle(id: String); fun toggleSelectAll()
    fun requestDelete(); fun confirmDelete(); fun cancelDelete()
    fun openDetail(item: ScanHistoryItem); fun closeDetail()
    fun onRowBecameVisible(index: Int)
    fun onBack(): Boolean          // 何かを閉じたら true
}
@Composable fun ProductsTab(container: AppContainer, modifier: Modifier = Modifier)
@Composable fun ProductSummaryHeader(imageUrl: String?, title: String?, jan: String?, asin: String?, salesRank: Int?,
                                     listPrice: Int?, releaseDate: String?, dateLabel: String, dateMillis: Long?,
                                     modifier: Modifier = Modifier)
```

仕様の出どころ: `IOS/Views/ProductsTabView.swift` 全体、`IOS/Views/ProductDetailView.swift:85-130`・`:176-299`、`IOS/Views/ProductSummaryHeader.swift`。

**決めてある値と文言:**

- 一覧が空:「スキャン履歴はまだありません」。
- 上部: 検索欄(プレースホルダ「タイトル、月/日、JANで検索」)と「選択」。入力のたびに全件を検索する。検索結果が0件なら「検索結果がありません」。
- 選択モード: 上部が「戻る」/「すべて選択」(全部選択済みなら「全解除」)/ ゴミ箱。「すべて選択」の対象は、いま表示している一覧(読み込み済みの分。検索中は検索結果)。ゴミ箱で確認「選択した`n`件を削除しますか?」「削除」「キャンセル」。削除したら選択モードを終える。
- 行: 左にサムネイル50dp、その下にミニ順位グラフ(50 × 31.2dp、直近1年、緑の折れ線(点を直線でつなぐ。iOS と同じ。2026-12-10 修正: 当初「階段線」と書いたのは誤り)。データ待ちは「読込中」、保存が無ければ「未取得」)。右に タイトル(2行まで、null は `scannedCode`)/「検索日:8/5 14:03」(`Formatters.historyDateTime`)/ コード(`isbn13 ?: scannedCode`)/ 順位 / 価格の行。価格の行の組み立てとミニグラフの上下の向き・終点の時刻は iOS の `ProductsTabView.swift` と同じにする。利益アラートの緑の枠と、カートへの一括追加ボタンは作らない(段階4)。
- 行を押すと商品詳細を開く(再検索はしない。通信しない)。ASIN の無い行は押しても何も起きない。選択モード中は選択の切替になる。
- 追加読み込み: 末尾近くの行が表示されたら `history.loadMore()`(100件ずつ)。検索中は追加読み込みをしない。
- スワイプでの削除、並べ替え、日付ごとの見出しは無い。
- 保存が終わった ASIN(`GraphArchive.stored`)の行は、ミニグラフを読み直す。
- 商品詳細(タイトル「商品詳細」、左上に戻る): `ProductSummaryHeader`(`jan = isbn13 ?: scannedCode`、`dateLabel = "検索日"`)→ リンクボタン(9種類すべて。検索語は常にタイトル。型番検索の設定は効かない。iOS と同じ)→ グラフ。`graphs.hasLocal(asin)` が true なら `PriceHistoryChart(allowsRemoteFetch = false)` と期間の切替(初期値は3ヶ月)、false なら「グラフは検索時に取得してないため表示できません。」。オファーの一覧は作らない(段階4)。
- `ProductSummaryHeader`: 画像88dp、タイトル4行まで(null は「(タイトル不明)」)、その下に3行×2列の表: JAN / ASIN、ランク(`groupedRank`)/ 参考価格(`listPrice`)、発売日(`releaseDate`)/ `dateLabel`(`date`)。値が無ければ「-」。コピーの操作は無い。
- 商品詳細は履歴タブの中で切り替える(Navigation Compose は使わない)。システムの戻るは `onBack()` に渡し、削除の確認 → 商品詳細 → 選択モードの順に1段ずつ閉じる。

**iOS と違う、この計画で決めた点:** iOS は検索結果を表示している最中に削除すると、消した行が画面に残る。Android は、削除した行を検索結果からも除く。

- [ ] **Step 1: 失敗するテストを書く**

`ProductsViewModelTest`(`TemporaryFolder` の履歴に `makeItem` で30件。index 2 のタイトルは `"needle"`、index 5 は ASIN なし):

- `setQuery("needle")` → `searchResults` が1件。`setQuery("")` → `searchResults == null`。
- `staleSearchDoesNotOverwrite`: `setQuery("商品 1")` の直後に `setQuery("needle")` → 落ち着いた後の `searchResults` は `needle` の1件(先の検索が後から終わっても上書きしない)。
- `toggleSelectAll`: 検索していないとき → `selectedIds` が読み込み済みの30件。もう一度 → 空。`setQuery("needle")` の後 → 1件だけ。
- `confirmDelete`: 2件選んで `requestDelete()` → `showsDeleteConfirm == true`。`confirmDelete()` → 履歴28件、`isSelecting == false`、`selectedIds` が空。
- `deleteWhileSearchingRemovesFromResults`: `setQuery("商品")` の結果から1件選んで削除 → `searchResults` にその id が無い。
- `openDetail`: ASIN のある行 → `detailItem` が入る。ASIN の無い行 → null のまま。選択モード中 → null のまま。
- `onBack`: 削除の確認を出した状態 → true で確認だけ閉じる。商品詳細を開いた状態 → true で閉じる。選択モード → true で終える。何も無い → false。

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.ui.products.*"`。Expected: コンパイルエラー。

- [ ] **Step 3: 実装する**

- [ ] **Step 4: ビルドとテスト** — Run: `./gradlew assembleDebug testDebugUnitTest lint`。Expected: 成功。

- [ ] **Step 5: エミュレータで確かめる**(偽サーバーを起動)

- `pm clear` の後、履歴タブ → 空の表示(撮る)。
- `debugSearchCode` で2件検索(間を8秒空ける)→ 履歴タブに2行。ミニグラフが出ている(撮る)。
- 行を押す → 商品詳細(ヘッダー、リンクボタン、グラフ)(撮る)。システムの戻るで一覧に戻る。
- 「選択」→ 1件選ぶ → ゴミ箱 → 確認 →「削除」→ 1行になる。
- 検索欄に今日の日付(`M/d`)を入れる → 行が残る。でたらめな文字 →「検索結果がありません」。

- [ ] **Step 6: README とコミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/ui android/app/src/main/res/values/strings.xml android/app/src/test/kotlin/jp/sellira/sellerlens/ui/products README.md
git commit -m "Android: 履歴タブと商品詳細を追加"
git push origin main
```

---

### Task 12: 設定画面

**Files:**
- Create: `P/ui/settings/LinkButtonSettingsScreen.kt`、`P/ui/settings/LinkButtonSelection.kt`、`P/ui/settings/SupportLinks.kt`
- Modify: `P/ui/settings/SettingsTab.kt`、`P/ui/settings/SettingsViewModel.kt`、`android/app/src/main/res/values/strings.xml`、`README.md`
- Test: `T/ui/settings/LinkButtonSelectionTest.kt`、`T/ui/settings/SupportLinksTest.kt`、`T/ui/settings/SettingsViewModelTest.kt`(追記)

**Interfaces:**
- Consumes: `SettingsStore`(Task 6 の3項目)、`ScanHistoryStore.clear` / `seedDummyItems`、`GraphArchive.removeAll`、`GraphRepository.clearMemoryCache`、`EntitlementStore.isPro`、`openInBrowser`、`LinkButtonStyle`
- Produces:

```kotlin
class LinkButtonSelection(initial: List<LinkButtonKind>) {
    val selected: List<LinkButtonKind>
    fun isEnabled(kind: LinkButtonKind): Boolean
    fun toggle(kind: LinkButtonKind): List<LinkButtonKind>?     // ちょうど4つになったら、保存する並びを返す
}
object SupportLinks {
    const val NEWS_URL = "https://sellira.jp/sellerlens/news/"
    fun contactUrl(appVersion: String, build: String, osRelease: String, deviceModel: String,
                   isPro: Boolean, spApiLinked: Boolean): String
}
// SettingsViewModel に追加
fun clearHistory()                 // 履歴、保存したグラフ、グラフのメモリキャッシュを消す
fun seedDummyHistory()             // デバッグビルドのときだけ動く
```

仕様の出どころ: `IOS/Views/SettingsView.swift:241-242`・`:500-560`(検索・サポートの区画)・`:700-720`(問い合わせ URL)、`IOS/Views/LinkButtonSettingsView.swift` 全体。

**決めてある値と文言:**

- 区画「検索」:
  - 「リンクボタン設定」→ 下位の画面へ。
  - 「バイブレーション」(スイッチ。`scanSuccessHapticsEnabled`)。
  - 「検索履歴を削除」→ 確認(タイトル「検索履歴を削除しますか？」、本文「履歴データを全て削除します。この操作は取り消せません。実行しますか？」、「削除する」「キャンセル」)→ `clearHistory()`。
  - 注記「5000件以降の履歴は古い順に削除されます」(数字は `ScanHistoryStore.MAX_ITEMS` から作る)。
- 区画「サポート」:
  - 「お知らせ」→ `SupportLinks.NEWS_URL` を Custom Tabs で開く。
  - 「ご意見・お問い合わせ」→ `contactUrl(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString(), "Android " + Build.VERSION.RELEASE, Build.MODEL, isPro, settings.isSpApiLinkUsable)` を開く。端末識別子など個人を特定できる値は入れない。
  - 「レビューを書く」は出さない(段階3)。
- プラン・Amazon 連携・出品の区画は出さない(段階3・4)。
- 段階0で置いた「アプリ情報 / バージョン」の行と文言は消す(iOS の設定画面に無い)。
- デバッグビルドだけ: 既存のサーバー設定に加えて、「ダミー履歴を5,000件生成」のボタン(`seedDummyHistory()`)。iOS のデバッグ機能のうち、グラフのダミー生成と無料枠のリセットは段階3で足す。
- リンクボタン設定の画面(タイトル「リンクボタン設定」、戻るで設定へ):
  - 見出し「表示する4つを選択」。9種類を固定の順(`LinkButtonKind.entries` の順)で並べる。各行は、ボタンの小さい見本(24dp、角丸6、地色のベタ塗り)・`displayName`・選択中のチェック。
  - 下の注記「現在`N`/4個選択中。4つ選ぶと結果カードに反映されます。4つ選択済みのときは他を外してから選んでください。」
  - 行を押すと選択の切替。選択中なら外し、未選択なら末尾に足す。4つ選択済みのとき、未選択の行は押せない。ちょうど4つになった瞬間だけ `settings.setLinkButtons` で保存する(3つ以下のまま画面を離れたら、前の4つのまま)。選んだ順がカードでの表示順になる。並べ替えや初期化のボタンは無い。
  - スイッチ「型番で検索する」と説明「オフのときは商品名で検索します。型番が無い商品(書籍など)は自動的に商品名で検索します。」

- [ ] **Step 1: 失敗するテストを書く**

`LinkButtonSelectionTest`:

```kotlin
val s = LinkButtonSelection(listOf(PURCHASE, AMAZON, MERCARI, RAKUTEN))
assertFalse(s.isEnabled(KEEPA)); assertTrue(s.isEnabled(AMAZON))          // 4つ選択済みなら未選択は押せない
assertNull(s.toggle(KEEPA)); assertEquals(4, s.selected.size)              // 押しても増えない
assertNull(s.toggle(PURCHASE)); assertEquals(listOf(AMAZON, MERCARI, RAKUTEN), s.selected)
assertTrue(s.isEnabled(KEEPA))
assertEquals(listOf(AMAZON, MERCARI, RAKUTEN, KEEPA), s.toggle(KEEPA))     // 4つになった瞬間だけ返す
assertNull(s.toggle(AMAZON)); assertNull(s.toggle(MERCARI))                // 2つに減らしても返さない
assertNull(s.toggle(KAKAKU)); assertEquals(listOf(RAKUTEN, KEEPA, KAKAKU, AMAZON), s.toggle(AMAZON))   // 選んだ順
```

`SupportLinksTest`:

```kotlin
assertEquals(
    "https://sellira.jp/contact/?app_version=1.0.0&build=1&os=Android%2016&device=Pixel%209%20Pro&plan=free&spapi=unlinked",
    SupportLinks.contactUrl("1.0.0", "1", "Android 16", "Pixel 9 Pro", isPro = false, spApiLinked = false))
assertTrue(SupportLinks.contactUrl("1.0.0", "1", "Android 16", "A&B", isPro = true, spApiLinked = true)
    .endsWith("device=A%26B&plan=pro&spapi=linked"))
```

`SettingsViewModelTest` に追記: 履歴を3件、グラフを1件保存しておく → `clearHistory()` の後、履歴0件、`graphArchive.hasData` が false、`graphs.cached` が null。`isDebug = false` で作った ViewModel の `seedDummyHistory()` は何もしない。

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.ui.settings.*"`。Expected: コンパイルエラー。

- [ ] **Step 3: 実装する** — 下位の画面は設定タブの中で切り替える(Navigation Compose は使わない)。

- [ ] **Step 4: ビルドとテスト** — Run: `./gradlew assembleDebug testDebugUnitTest lint`。Expected: 成功。使われなくなった文字列リソースが残っていない(lint の `UnusedResources` が出ない)。

- [ ] **Step 5: エミュレータで確かめる**

- 設定タブ(撮る)。「リンクボタン設定」→ 1つ外して Keepa を選ぶ → 戻って検索 → 結果カードのボタンが選んだ順に変わっている(撮る)。
- 「ダミー履歴を5,000件生成」→ 履歴タブを下までスクロールして追加読み込みが続くこと、スクロールが引っかからないことを確かめる。
- 「検索履歴を削除」→ 確認 →「削除する」→ 履歴タブが空。
- システムの戻るで、下位の画面 → 設定の順に戻る。

- [ ] **Step 6: README とコミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/ui/settings android/app/src/main/res/values/strings.xml android/app/src/test/kotlin/jp/sellira/sellerlens/ui/settings README.md
git commit -m "Android: 設定画面(リンクボタン設定・バイブレーション・履歴の削除・サポート)を追加"
git push origin main
```

---

### Task 13: 告知ポップアップ

**Files:**
- Create: `P/store/NoticeStore.kt`、`P/ui/notice/NoticePopup.kt`
- Modify: `P/AppContainer.kt`、`P/ui/RootScreen.kt`、`README.md`
- Test: `T/store/NoticeStoreTest.kt`

**Interfaces:**
- Consumes: `ApiClient.fetchNotice()`、`ServerNotice`、`KeyValueStore`、`AppContainer.appScope`、`openInBrowser`
- Produces:

```kotlin
class NoticeStore(
    private val api: ApiClient, private val prefs: KeyValueStore,
    private val scope: CoroutineScope, private val displayDelayMillis: Long = 2000,
) {
    val pending: StateFlow<ServerNotice?>
    fun start()                    // 1プロセスにつき1回だけ取得する
    fun markShown()
    companion object { const val LAST_SHOWN_ID_KEY = "notice.lastShownId" }
}
enum class NoticeLevel { INFO, WARNING; companion object { fun from(level: String?): NoticeLevel } }
@Composable fun NoticePopup(notice: ServerNotice, onOpenUrl: (String) -> Unit, onClose: () -> Unit)
```

- `AppContainer` に `val notices` を足す。`RootScreen` が最初に表示されたときに `notices.start()` を呼び、`pending` が null でなければ画面全体(下部タブより前面)に `NoticePopup` を重ねる。

仕様の出どころ: `IOS/Store/NoticeStore.swift`、`IOS/Models/NoticeModels.swift:28-47`、`IOS/Views/NoticePopupView.swift`、`IOS/Views/CenteredDialogContainer.swift`、`IOS/Views/RootTabView.swift:61-82`。

**決めてある値:**

- 取得に失敗したら何もしない(エラーを出さない)。告知が無い、または id が既読の id と同じなら出さない。出すのは取得から2秒後。本文は保存しない。
- `markShown()`: その id を `notice.lastShownId` に保存し、`pending` を null にする。
- レベル: `"warning"` なら WARNING、それ以外(null も)は INFO。
- 見た目: 画面全体に黒 40% の暗幕。中央に角丸20dp のカード(左右32dp の余白、内側24dp)。上から、直径56dp の丸(INFO は `#3B82F6` に拡声器のアイコン、WARNING は `#F97316` に三角の警告アイコン。白)、タイトル(太字、中央)、本文(中央、最大240dp でスクロール)、URL の行(あれば。リンクのアイコンと URL を1行、中央を省略)、「閉じる」のボタン(レベルの色の地に白文字、角丸12dp)。0.2秒でふわっと出る。
- URL の行を押すと Custom Tabs で開く。ポップアップは閉じない。URL が `http://` か `https://` で始まらないときは、URL の行を出さない。
- 暗幕を押しても閉じない。「閉じる」とシステムの戻るで閉じる(どちらも `markShown()`)。暗幕の下の画面は操作できない。

- [ ] **Step 1: 失敗するテストを書く**

`NoticeStoreTest`(`MockWebServer` + 実物の `ApiClient`、`displayDelayMillis = 0`、`scope` はテスト用):

- `showsNewNotice`: `notice.json` を返す → `start()` の後、`pending.value?.id` がその id。
- `sameIdIsNotShownAgain`: `markShown()` → `pending.value == null`、`prefs.getString("notice.lastShownId")` がその id。同じ `prefs` で作り直して `start()` → `pending.value == null` のまま(要求は飛ぶ)。
- `noNotice`: `{"notice":null}` → null のまま。
- `fetchFailureIsSilent`: 500、およびサーバー停止 → null のまま、例外が外へ出ない。
- `startTwiceFetchesOnce`: `start()` を2回 → `server.requestCount == 1`。
- `displayIsDelayed`: `displayDelayMillis = 300` → 応答を受けた直後は null、待つと入る。
- `NoticeLevel.from("warning") == WARNING`、`from("info")`・`from(null)`・`from("x")` は INFO。

- [ ] **Step 2: 失敗を確かめる** — Run: `./gradlew testDebugUnitTest --tests "jp.sellira.sellerlens.store.NoticeStoreTest"`。Expected: コンパイルエラー。

- [ ] **Step 3: 実装する**

- [ ] **Step 4: ビルドとテスト** — Run: `./gradlew assembleDebug testDebugUnitTest lint`。Expected: 成功。

- [ ] **Step 5: エミュレータで確かめる**(偽サーバーを起動)

- `pm clear` の後、サーバー URL を偽サーバーに向けて再起動 → 約2秒後にポップアップ(撮る)。暗幕を押しても閉じない。URL の行を押すと Custom Tabs が開き、戻るとポップアップが残っている。「閉じる」で消える。
- もう一度起動 → 出ない。
- 偽サーバーの告知の `level` を `warning` に変えた id 違いの告知で、橙の表示を撮る(偽サーバーに切り替えの引数を足してよい)。システムの戻るで閉じる。

- [ ] **Step 6: README とコミット**

```bash
git add android/app/src/main/kotlin/jp/sellira/sellerlens/store/NoticeStore.kt android/app/src/main/kotlin/jp/sellira/sellerlens/ui/notice android/app/src/main/kotlin/jp/sellira/sellerlens/AppContainer.kt android/app/src/main/kotlin/jp/sellira/sellerlens/ui/RootScreen.kt android/app/src/test/kotlin/jp/sellira/sellerlens/store/NoticeStoreTest.kt android/scripts/fake_server.py README.md
git commit -m "Android: 告知ポップアップを追加"
git push origin main
```

---

### Task 14: 仕上げ(広い画面、リリースビルド、lint、README)

**Files:**
- Modify: `android/app/lint.xml`、`android/app/proguard-rules.pro`、`README.md`
- Modify(問題が見つかったときだけ): Task 8〜13 の画面のファイル

**Interfaces:**
- Consumes: Task 1〜13 のすべて
- Produces: なし(確認と記録)

- [ ] **Step 1: lint の無視を絞る**

`android/app/lint.xml` の `DiscouragedApi` は、いまアプリ全体で無視になっている。`<issue id="DiscouragedApi"><ignore path="src/main/AndroidManifest.xml" /></issue>` に変え、マニフェスト(縦向き固定)だけを対象にする。`./gradlew lint` で、ほかの場所に同じ警告が出たら、その箇所を直す(無視を広げない)。

- [ ] **Step 2: 幅の広い画面と横向き**(設計書 8.1。短辺 600dp 以上では縦向き固定が効かない)

偽サーバーを起動し、検索結果とグラフを出した状態で確かめる。

```bash
adb shell wm size 1600x2560 && adb shell wm density 320      # 短辺 800dp 相当
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1                # 横向き
# 検索タブ(結果とグラフ)、履歴タブ、商品詳細、設定、告知ポップアップを撮る
adb shell settings put system user_rotation 0
adb shell wm size reset && adb shell wm density reset
```

Expected: 落ちない。向きを変えても、検索結果・入力中の文字・開いている商品詳細が残る。どの画面も、スクロールすればすべての要素に届く。カメラの映像が横倒しや極端な引き伸ばしにならない。グラフの軸ラベルが重ならない。問題があれば該当の画面を直し、直した内容を報告に書く。マニフェストの `PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY` は使わない。

- [ ] **Step 3: リリースビルド(R8 で縮小)**(設計書 8.1)

```bash
./gradlew assembleRelease
grep -c 'SearchResult\$\$serializer' app/build/outputs/mapping/release/mapping.txt
grep -c 'CodeTypeSerializer' app/build/outputs/mapping/release/mapping.txt
```

Expected: ビルド成功。2つの `grep` がどちらも1以上。

リリース APK の写しをデバッグ用の鍵(`~/.android/debug.keystore`)で署名し(`zipalign` → `apksigner sign`。写しは `app/build/` の下に置き、コミットしない)、エミュレータに入れて起動する。リリースビルドは本番サーバーに向くので、**起動して30秒待つだけにする。検索バーに何も入れない。**

Expected: 起動する。4つのタブを切り替えても落ちない。`adb logcat` に `FATAL EXCEPTION` と `SerializationException` が無い。

結果(日付、`grep` の件数、起動の成否)を `android/app/proguard-rules.pro` のコメントに書く。keep ルールは、失敗が出たときだけ足す。確認が終わったらデバッグ版を入れ直し、サーバー URL を偽サーバーに向けていた設定を既定に戻す。

実際の検索1回での確認(無料枠1回分と Keepa のトークンを使う)は、このタスクでは行わない。依頼者の承認の後、設計者が行う。

- [ ] **Step 4: 16KB ページへの対応**

ML Kit はネイティブライブラリを含む。Android の公式ドキュメント(16 KB page sizes)の手順で、リリース APK のネイティブライブラリが 16KB の境界に揃っていることを確かめ、結果を報告に書く。揃っていなければ、ML Kit のバージョンを対応済みのものに上げる。それでも揃わなければ、直さずに報告する。

- [ ] **Step 5: 全体のテスト**

```bash
./gradlew assembleDebug testDebugUnitTest lint
./gradlew connectedDebugAndroidTest
```

Expected: すべて成功。エミュレータ上のテストは `app/build/outputs/androidTest-results/connected/` の XML で件数を数え、段階0の9件が減っていないことを確かめる。単体テストの件数と lint の警告数を報告に書く。

- [ ] **Step 6: README**

- 「## 実装履歴」の先頭に1行(日付、Android 版の段階1が完了したこと、エミュレータで確認した範囲、実機での読み取りは未確認であること)。
- Android 版について書いてある節(構成、ビルド手順、開発用の手順)があれば、追加した依存・偽サーバーの使い方・`debugSearchCode` を書き足す。無ければ、開発用の手順として短い節を足す。

- [ ] **Step 7: コミット**

```bash
git add android/app/lint.xml android/app/proguard-rules.pro README.md
# Step 2 で画面を直した場合は、そのファイルも足す
git commit -m "Android: 段階1の仕上げ(幅の広い画面の確認、リリースビルドの確認、lint の無視を絞る)"
git push origin main
```

---

## この計画に含めないもの

- 実機でのスキャン・OCR の精度と速度、ピントの調整(依頼者の実機確認の後に調整する)。
- 本番サーバーへの実際の検索1回(依頼者の承認後に設計者が行う)。
- Pro 案内、広告、リワード広告、行動計測、レビュー依頼、Pro 強制と無料枠リセットのデバッグ機能(段階3)。
- 仕入れリストと仕入れボタン、利益アラート、オファー一覧、出品制限、Amazon 連携、Keepa キー、クールダウンの補足文(段階4)。
- アプリのアイコン、文言の総点検、署名付き AAB(段階5)。
