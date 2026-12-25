package jp.sellira.sellerlens.ui.purchase

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.fakes.RecordingSink
import jp.sellira.sellerlens.models.FeeInfo
import jp.sellira.sellerlens.models.LandedPrices
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.Offer
import jp.sellira.sellerlens.models.OffersResult
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.models.SearchPrices
import jp.sellira.sellerlens.models.SkuComponent
import jp.sellira.sellerlens.store.EntitlementStore
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.store.PurchaseFormRequest
import jp.sellira.sellerlens.store.PurchaseListStore
import jp.sellira.sellerlens.store.ReviewPromptController
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.store.ShippingKind
import jp.sellira.sellerlens.testutil.awaitIdle
import jp.sellira.sellerlens.testutil.drainBackgroundDispatchers
import jp.sellira.sellerlens.testutil.resetMainForTest
import jp.sellira.sellerlens.testutil.shutdownForTest
import jp.sellira.sellerlens.ui.purchase.PurchaseFormViewModel.FeesState
import jp.sellira.sellerlens.ui.purchase.PurchaseFormViewModel.RestrictionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.setMain
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PurchaseFormViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Tokyo")
    private lateinit var testDispatcher: kotlinx.coroutines.test.TestDispatcher
    private val scheduler: TestCoroutineScheduler get() = testDispatcher.scheduler
    private lateinit var server: MockWebServer
    private lateinit var http: OkHttpClient
    private lateinit var listing: ListingSettingsStore
    private lateinit var store: PurchaseListStore
    private val settingsPrefs = InMemoryKeyValueStore()
    private val storePrefs = InMemoryKeyValueStore()
    private val sink = RecordingSink()
    private val mainDispatches = java.util.concurrent.atomic.AtomicInteger()

    /** Main への切り替えの回数を数える(応答の反映が終わったかを、決まった回数ではなく「もう増えない」で確かめるため)。 */
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    private class CountingDispatcher(
        private val inner: kotlinx.coroutines.test.TestDispatcher,
        private val count: java.util.concurrent.atomic.AtomicInteger,
    ) : kotlinx.coroutines.CoroutineDispatcher(), kotlinx.coroutines.Delay by (inner as kotlinx.coroutines.Delay) {
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            count.incrementAndGet()
            inner.dispatch(context, block)
        }
    }

    /** パス別の応答。テストごとに差し替える。 */
    @Volatile private var feesHandler: (RecordedRequest) -> MockResponse = { json(FEES_300) }
    @Volatile private var restrictionsHandler: (RecordedRequest) -> MockResponse = { json("""{"restricted":false}""") }
    private val feesRequests = CopyOnWriteArrayList<RecordedRequest>()
    private val restrictionRequests = CopyOnWriteArrayList<RecordedRequest>()

    private fun at(day: Int, hour: Int = 10): Long =
        ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Before
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        mainDispatches.set(0)
        Dispatchers.setMain(CountingDispatcher(testDispatcher, mainDispatches))
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/fees-estimate" -> { feesRequests += request; feesHandler(request) }
                "/api/listings/restrictions" -> { restrictionRequests += request; restrictionsHandler(request) }
                else -> MockResponse.Builder().code(404).build()
            }
        }
        server.start()
        http = ApiClient.defaultHttpClient()
        listing = ListingSettingsStore(settingsPrefs)
        store = newStore(File(tmp.root, "purchase_list"))
        runBlocking { store.load() }
    }

    @After
    fun tearDown() {
        http.shutdownForTest()
        try {
            server.close()
        } catch (_: Exception) {
        }
        resetMainForTest()
    }

    private fun newStore(dir: File) = PurchaseListStore(
        dir, storePrefs, Analytics(sink), ReviewPromptController(storePrefs, "1.0"),
        kotlinx.coroutines.test.UnconfinedTestDispatcher(), zone,
    )

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()

    private fun draft(
        id: String = "d1",
        offers: OffersResult? = OffersResult(
            new = listOf(Offer(landed = 2000)),
            used = listOf(Offer(landed = 1200), Offer(landed = 900)),
        ),
        landed: LandedPrices? = null,
        plain: LandedPrices? = null,
        feeInfo: FeeInfo? = null,
    ) = PurchaseListItem(
        id = id, addedAt = at(11), asin = "B000TEST01", title = "テスト商品", scannedCode = "4901234567894",
        offersResult = offers, landedPrices = landed, plainPrices = plain, feeInfo = feeInfo,
    )

    /** 設定(連携の有無)・Pro・通信を組んで ViewModel を作る。 */
    private fun newVm(
        request: PurchaseFormRequest,
        pro: Boolean = false,
        linked: Boolean = false,
        sellerId: Boolean = true,
        purchaseList: PurchaseListStore = store,
        debounceMs: Long = 500,
    ): PurchaseFormViewModel {
        val secure = InMemorySecureStore()
        val prefs = InMemoryKeyValueStore()
        if (linked) {
            secure.set("spapi.refreshToken", "fake-token")
            if (sellerId) secure.set("spapi.sellerId", "FAKESELLER")
            prefs.put("settings.spapiLinkEnabled", true)
        }
        val settings = SettingsStore(prefs, secure, isDebug = true, io = Dispatchers.Unconfined)
        settings.setServerURLString(server.url("/").toString())
        val api = ApiClient(settings, deviceId = "test-device", http = http)
        return PurchaseFormViewModel(
            request, purchaseList, listing, settings, EntitlementStore(initialServerPro = pro), api,
            zone = zone, feeDebounceMs = debounceMs,
        )
    }

    private fun readyVm(request: PurchaseFormRequest) = newVm(request, pro = true, linked = true)

    private fun seedEdit(transform: (PurchaseListItem) -> PurchaseListItem = { it }): PurchaseListItem =
        runBlocking { store.add(transform(draft())) }!!

    /** 実時間の上限つきで、テスト用の時計を進めながら条件を待つ。 */
    private fun pump(until: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (true) {
            scheduler.runCurrent()
            if (until()) return
            check(System.nanoTime() < deadline) { "条件が満たされない" }
            Thread.sleep(1)
        }
    }

    /**
     * 進行中の通信が全部終わるのを待ち、その結果が画面の状態へ反映されるまで進める。
     * 応答は「Main → Default(解析)→ Main」と渡る。Main への切り替えがもう増えなくなるまで、
     * Main の作業と Default の作業を交互に空にする(固定回数ではない)。
     */
    private fun settle() {
        scheduler.runCurrent()
        http.awaitIdle()
        repeat(50) {
            val before = mainDispatches.get()
            scheduler.runCurrent()
            drainBackgroundDispatchers()
            if (mainDispatches.get() == before) return
        }
        error("反映が終わらない")
    }

    private fun elapse(ms: Long) {
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
    }

    private fun PurchaseFormViewModel.ui() = uiState.value

    private fun assertFees(expected: FeesState, actual: FeesState) = assertEquals(expected, actual)

    // ---- 初期値 ----

    @Test
    fun newFormInitialValues() {
        listing.addPreset(ShippingKind.INCOME, "通常", "300")
        listing.addPreset(ShippingKind.INCOME, "大型", "900")
        listing.addPreset(ShippingKind.COST, "通常", "200")
        listing.addSupplier("A店")
        listing.addSupplier("B店")
        listing.setLastSupplier("B店")
        listing.setLastPurchasePrice(500)
        val vm = newVm(PurchaseFormRequest.New(draft()))
        val s = vm.ui()
        assertTrue(s.isNew)
        assertNotNull(s.item)
        assertEquals(ListingConditionType.USED_VERY_GOOD, s.condition)
        assertEquals(listing.template(ListingConditionType.USED_VERY_GOOD), s.conditionNote)
        assertEquals(1, s.quantity)
        assertEquals("AMLZ-20261211001", s.sku)
        assertEquals(300, s.shippingIncome)
        assertEquals(200, s.shippingCost)
        assertEquals("500", s.purchasePriceText)
        assertEquals("B店", s.supplier)
        assertEquals(listOf("A店", "B店"), s.supplierOptions)
        assertEquals(at(11), s.purchaseDate)
        assertEquals("", s.memo)
        assertFalse(s.useFba)
        assertFalse(s.isDone)
        assertFalse(s.isSaving)
        assertFalse(s.saveFailed)
        assertEquals(FeesState.Idle, s.fees)
        assertEquals(RestrictionState.Hidden, s.restriction)
    }

    @Test
    fun newFormLastSupplierNotInListIsUnselectedAndNoLastPurchasePriceIsEmpty() {
        listing.addSupplier("A店")
        listing.setLastSupplier("消えた店")
        val s = newVm(PurchaseFormRequest.New(draft())).ui()
        assertNull(s.supplier)
        assertEquals("", s.purchasePriceText)
    }

    @Test
    fun newFormUsesLastConditionAndFbaDefault() {
        listing.setLastCondition(ListingConditionType.USED_GOOD)
        listing.setUseFbaDefault(true)
        listing.addPreset(ShippingKind.INCOME, "通常", "300")
        listing.addPreset(ShippingKind.COST, "通常", "200")
        val s = newVm(PurchaseFormRequest.New(draft())).ui()
        assertEquals(ListingConditionType.USED_GOOD, s.condition)
        assertEquals(listing.template(ListingConditionType.USED_GOOD), s.conditionNote)
        assertTrue(s.useFba)
        assertEquals(0, s.shippingIncome)
        assertEquals(0, s.shippingCost)
    }

    @Test
    fun newFormAutoFillsPrice() {
        // 中古の最安(送料込み)900。
        assertEquals("900", newVm(PurchaseFormRequest.New(draft())).ui().priceText)
        // 「配送料を引く」入で配送料 300 → 600。
        listing.setSubtractShippingFromLowest(true)
        listing.addPreset(ShippingKind.INCOME, "通常", "300")
        assertEquals("600", newVm(PurchaseFormRequest.New(draft())).ui().priceText)
        // FBA 入なら引かない。
        listing.setUseFbaDefault(true)
        assertEquals("900", newVm(PurchaseFormRequest.New(draft())).ui().priceText)
        // offers が無ければ送料込み最安値、それも無ければ通常の価格、どちらも無ければ空。
        listing.setUseFbaDefault(false)
        listing.setSubtractShippingFromLowest(false)
        assertEquals("1100", newVm(PurchaseFormRequest.New(draft(offers = null, landed = LandedPrices(used = 1100), plain = LandedPrices(used = 1000)))).ui().priceText)
        assertEquals("1000", newVm(PurchaseFormRequest.New(draft(offers = null, plain = LandedPrices(used = 1000)))).ui().priceText)
        assertEquals("", newVm(PurchaseFormRequest.New(draft(offers = null))).ui().priceText)
    }

    @Test
    fun editFormKeepsSavedValuesAndDoesNotAutoFill() {
        val saved = seedEdit {
            it.copy(
                price = 1800, condition = null, conditionNote = null, quantity = 2, sku = "MY-SKU", useFba = true,
                shippingIncome = 111, shippingCost = 222, purchasePrice = 700, purchaseDate = at(9),
                supplier = "消えた店", memo = "メモ",
            )
        }
        listing.addSupplier("A店")
        listing.setLastPurchasePrice(999)
        val s = newVm(PurchaseFormRequest.Edit(saved.id)).ui()
        assertFalse(s.isNew)
        assertEquals(saved.id, s.item?.id)
        assertEquals("1800", s.priceText)
        assertEquals(ListingConditionType.USED_GOOD, s.condition)
        assertEquals(listing.template(ListingConditionType.USED_GOOD), s.conditionNote)
        assertEquals(2, s.quantity)
        assertEquals("MY-SKU", s.sku)
        assertTrue(s.useFba)
        assertEquals(111, s.shippingIncome)
        assertEquals(222, s.shippingCost)
        assertEquals("700", s.purchasePriceText)
        assertEquals(at(9), s.purchaseDate)
        assertEquals("消えた店", s.supplier)
        assertEquals(listOf("A店", "消えた店"), s.supplierOptions)
        assertEquals("メモ", s.memo)

        val withValues = seedEdit {
            it.copy(id = "e2", price = 1500, condition = ListingConditionType.USED_LIKE_NEW, conditionNote = "手書き", sku = null)
        }
        val s2 = newVm(PurchaseFormRequest.Edit(withValues.id)).ui()
        assertEquals("1500", s2.priceText)
        assertEquals(ListingConditionType.USED_LIKE_NEW, s2.condition)
        assertEquals("手書き", s2.conditionNote)
        // 保存済みの SKU が無ければ書式から(追加日と枝番で)作る。
        assertEquals("AMLZ-2026121100${withValues.skuSequence}", s2.sku)
    }

    @Test
    fun conditionChangeOverwritesNoteAndRecalculatesPriceOnlyWhenNew() {
        val vm = newVm(PurchaseFormRequest.New(draft()))
        vm.setConditionNote("手書き")
        vm.setPriceText("5000")
        vm.setCondition(ListingConditionType.NEW_NEW)
        assertEquals(listing.template(ListingConditionType.NEW_NEW), vm.ui().conditionNote)
        assertEquals("2000", vm.ui().priceText)

        val saved = seedEdit { it.copy(id = "e1", price = 1500, condition = ListingConditionType.USED_GOOD, conditionNote = "手書き") }
        val edit = newVm(PurchaseFormRequest.Edit(saved.id))
        edit.setCondition(ListingConditionType.NEW_NEW)
        assertEquals(listing.template(ListingConditionType.NEW_NEW), edit.ui().conditionNote)
        assertEquals("1500", edit.ui().priceText)
        assertEquals(ListingConditionType.NEW_NEW, edit.ui().condition)
    }

    @Test
    fun fbaToggleUpdatesShipping() {
        listing.addPreset(ShippingKind.INCOME, "通常", "300")
        listing.addPreset(ShippingKind.COST, "通常", "200")
        val vm = newVm(PurchaseFormRequest.New(draft()))
        vm.setUseFba(true)
        assertEquals(0, vm.ui().shippingIncome)
        assertEquals(0, vm.ui().shippingCost)
        vm.setUseFba(false)
        assertEquals(300, vm.ui().shippingIncome)
        assertEquals(200, vm.ui().shippingCost)

        // 編集: 切に戻すと、開いた時点の値(プリセットではない)に戻る。
        val saved = seedEdit { it.copy(useFba = false, shippingIncome = 111, shippingCost = 222) }
        val edit = newVm(PurchaseFormRequest.Edit(saved.id))
        edit.setUseFba(true)
        assertEquals(0, edit.ui().shippingIncome)
        assertEquals(0, edit.ui().shippingCost)
        edit.setUseFba(false)
        assertEquals(111, edit.ui().shippingIncome)
        assertEquals(222, edit.ui().shippingCost)
    }

    @Test
    fun fbaToggleRecalculatesPriceOnlyWhenSubtractingAndResultExists() {
        listing.setSubtractShippingFromLowest(true)
        listing.addPreset(ShippingKind.INCOME, "通常", "300")
        val withPrices = newVm(PurchaseFormRequest.New(draft(offers = null, landed = LandedPrices(used = 1100))))
        assertEquals("800", withPrices.ui().priceText)
        withPrices.setUseFba(true)
        assertEquals("1100", withPrices.ui().priceText)
        withPrices.setUseFba(false)
        assertEquals("800", withPrices.ui().priceText)

        // 再計算の結果が無ければ、手入力の価格を消さない。
        val noData = newVm(PurchaseFormRequest.New(draft(offers = null)))
        noData.setPriceText("5000")
        noData.setUseFba(true)
        assertEquals("5000", noData.ui().priceText)

        // 「配送料を引く」が切なら、価格は触らない。
        listing.setSubtractShippingFromLowest(false)
        val off = newVm(PurchaseFormRequest.New(draft()))
        off.setPriceText("5000")
        off.setUseFba(true)
        assertEquals("5000", off.ui().priceText)
    }

    // ---- SKU ----

    @Test
    fun skuRegeneratesOnlyWhileUntouched() {
        listing.setSkuFormat(listOf(SkuComponent.Text("A-"), SkuComponent.Quantity))
        val vm = newVm(PurchaseFormRequest.New(draft()))
        assertEquals("A-1", vm.ui().sku)
        vm.setQuantity(3)
        assertEquals("A-3", vm.ui().sku)
        vm.setSku("manual")
        vm.setQuantity(4)
        assertEquals("manual", vm.ui().sku)
        // 直近に自動で作った値(A-3)へ手で戻すと、また自動になる。
        vm.setSku("A-3")
        vm.setQuantity(5)
        assertEquals("A-5", vm.ui().sku)
        // 1〜99 に丸める。
        vm.setQuantity(0)
        assertEquals(1, vm.ui().quantity)
        vm.setQuantity(100)
        assertEquals(99, vm.ui().quantity)
        assertEquals("A-99", vm.ui().sku)
    }

    @Test
    fun skuRegenerationInEditStartsFromTheGeneratedValueNotTheSavedOne() {
        listing.setSkuFormat(listOf(SkuComponent.Text("A-"), SkuComponent.Quantity))
        // 保存済みの SKU が「いまの書式で作った値」と違うので、数量を変えても自動では変わらない。
        val saved = seedEdit { it.copy(sku = "OLD-SKU", quantity = 1) }
        val vm = newVm(PurchaseFormRequest.Edit(saved.id))
        vm.setQuantity(2)
        assertEquals("OLD-SKU", vm.ui().sku)
        // 保存済みの SKU が無い項目は、書式で作った値が「自動」の初期値。
        val none = seedEdit { it.copy(id = "e2", sku = null, quantity = 1) }
        val auto = newVm(PurchaseFormRequest.Edit(none.id))
        assertEquals("A-1", auto.ui().sku)
        auto.setQuantity(2)
        assertEquals("A-2", auto.ui().sku)
    }

    @Test
    fun unconfirmedItemKeepsSkuWhenQuantityChanges() {
        listing.setSkuFormat(listOf(SkuComponent.Text("A-"), SkuComponent.Quantity))
        // 保存済みの SKU が自動生成と同じ(数量 1 → A-1)。
        val plain = seedEdit { it.copy(id = "p1", sku = "A-1", quantity = 1) }
        val normal = newVm(PurchaseFormRequest.Edit(plain.id))
        normal.setQuantity(2)
        assertEquals("A-2", normal.ui().sku)
        assertNull(normal.ui().skuNotice)

        val unconfirmed = seedEdit { it.copy(id = "u1", sku = "A-1", quantity = 1, unconfirmedSubmitSku = "A-1") }
        val vm = newVm(PurchaseFormRequest.Edit(unconfirmed.id))
        assertEquals(
            "前回の出品結果を確認できていません。SKUを変えずにもう一度出品してください(SKUを変えると二重に出品されることがあります)。",
            vm.ui().skuNotice,
        )
        vm.setQuantity(3)
        assertEquals(3, vm.ui().quantity)
        assertEquals("A-1", vm.ui().sku)
        assertNotNull(vm.ui().skuNotice)
    }

    @Test
    fun noticeAsksToRestorePreviousSkuWhenSavedSkuDiffersFromMarker() {
        val item = seedEdit { it.copy(sku = "B-2", unconfirmedSubmitSku = "A-1") }
        val vm = newVm(PurchaseFormRequest.Edit(item.id))
        val expected = "前回の出品結果を確認できていません。前回のSKU(A-1)に戻してから、もう一度出品してください。"
        assertEquals(expected, vm.ui().skuNotice)
        // フォームを開いている間は変えない(SKU を手で戻しても)。
        vm.setSku("A-1")
        assertEquals(expected, vm.ui().skuNotice)
        val same = seedEdit { it.copy(id = "s2", sku = "A-1", unconfirmedSubmitSku = "A-1") }
        assertEquals(
            "前回の出品結果を確認できていません。SKUを変えずにもう一度出品してください(SKUを変えると二重に出品されることがあります)。",
            newVm(PurchaseFormRequest.Edit(same.id)).ui().skuNotice,
        )
    }

    @Test
    fun skuNoticeOnlyForUnlistedUnconfirmedItems() {
        assertNull(newVm(PurchaseFormRequest.New(draft())).ui().skuNotice)
        val listed = seedEdit { it.copy(id = "l1", sku = "S", isListed = true, listedSku = "S", unconfirmedSubmitSku = "S") }
        assertNull(newVm(PurchaseFormRequest.Edit(listed.id)).ui().skuNotice)
        val blank = seedEdit { it.copy(id = "b1", sku = "S", unconfirmedSubmitSku = "") }
        assertNull(newVm(PurchaseFormRequest.Edit(blank.id)).ui().skuNotice)
    }

    @Test
    fun manualSkuChangeOfUnconfirmedItemSavesAndKeepsMarker() {
        val unconfirmed = seedEdit { it.copy(sku = "A-1", unconfirmedSubmitSku = "A-1") }
        val vm = newVm(PurchaseFormRequest.Edit(unconfirmed.id))
        vm.setSku("B-2")
        assertEquals("B-2", vm.ui().sku)
        vm.save()
        pump { vm.ui().isDone }
        val saved = store.items.value.single()
        assertEquals("B-2", saved.sku)
        assertEquals("A-1", saved.unconfirmedSubmitSku)
    }

    @Test
    fun skuWarningForInvalidSku() {
        val vm = newVm(PurchaseFormRequest.New(draft()))
        assertNull(vm.ui().skuWarning)
        val warning = "SKUは半角の英数字と . _ - で、40文字以内にしてください(このままでは出品できません)"
        vm.setSku("a".repeat(41))
        assertEquals(warning, vm.ui().skuWarning)
        assertTrue(vm.ui().canSave)
        vm.setSku("あいう")
        assertEquals(warning, vm.ui().skuWarning)
        assertTrue(vm.ui().canSave)
        vm.setSku("a".repeat(40))
        assertNull(vm.ui().skuWarning)
        vm.setSku("  OK-1.a_b  ")
        assertNull(vm.ui().skuWarning)
        vm.setSku("   ")
        assertNull(vm.ui().skuWarning)
        assertFalse(vm.ui().canSave)
    }

    // ---- 出品価格が無い項目の編集 ----

    /** 「配送料を引く」を入にし、配送料 300 の項目(価格は未保存)を仕入れリストへ入れる。 */
    private fun seedUnpriced(transform: (PurchaseListItem) -> PurchaseListItem = { it }): PurchaseListItem {
        listing.setSubtractShippingFromLowest(true)
        return seedEdit { transform(it.copy(price = null, useFba = false, shippingIncome = 300)) }
    }

    @Test
    fun newFormFromHistoryDraftFillsPrice() {
        val history = ScanHistoryItem(
            id = "h", scannedAt = 1, scannedCode = "4900000000000", codeType = CodeType.JAN, asin = "B000000001",
            prices = SearchPrices(new = 1500, used = 600),
        )
        val item = PurchaseListItem.draft(history, "id-h", at(11))!!
        assertNull(item.offersResult)
        assertEquals("600", newVm(PurchaseFormRequest.New(item)).ui().priceText)
    }

    @Test
    fun editOfUnpricedItemFillsPrice() {
        val saved = seedUnpriced()
        assertEquals("600", newVm(PurchaseFormRequest.Edit(saved.id)).ui().priceText)
        // 開いただけでは保存しない。
        assertNull(store.items.value.first { it.id == saved.id }.price)

        val fba = seedUnpriced { it.copy(id = "fba", useFba = true) }
        assertEquals("900", newVm(PurchaseFormRequest.Edit(fba.id)).ui().priceText)

        val brandNew = seedUnpriced { it.copy(id = "new", condition = ListingConditionType.NEW_NEW) }
        assertEquals("1700", newVm(PurchaseFormRequest.Edit(brandNew.id)).ui().priceText)

        val noData = seedUnpriced { it.copy(id = "none", offersResult = null) }
        assertEquals("", newVm(PurchaseFormRequest.Edit(noData.id)).ui().priceText)

        listing.setSubtractShippingFromLowest(false)
        assertEquals("900", newVm(PurchaseFormRequest.Edit(saved.id)).ui().priceText)
    }

    @Test
    fun editDoesNotAutoFillSavedPriceOrListedItem() {
        val priced = seedUnpriced { it.copy(price = 1500) }
        val pricedVm = newVm(PurchaseFormRequest.Edit(priced.id))
        assertEquals("1500", pricedVm.ui().priceText)
        pricedVm.setUseFba(true)
        assertEquals("1500", pricedVm.ui().priceText)

        val listed = seedUnpriced { it.copy(id = "listed", isListed = true) }
        val listedVm = newVm(PurchaseFormRequest.Edit(listed.id))
        assertEquals("", listedVm.ui().priceText)
        listedVm.setCondition(ListingConditionType.NEW_NEW)
        listedVm.setUseFba(true)
        assertEquals("", listedVm.ui().priceText)
    }

    @Test
    fun editRefillsAutoPriceOnConditionAndFbaChange() {
        val saved = seedUnpriced()
        val vm = newVm(PurchaseFormRequest.Edit(saved.id))
        vm.setCondition(ListingConditionType.NEW_NEW)
        assertEquals("1700", vm.ui().priceText)
        vm.setUseFba(true)
        assertEquals("2000", vm.ui().priceText)
        vm.setUseFba(false)
        assertEquals("1700", vm.ui().priceText)

        // 空欄どうし: 求められるようになったら入れる。
        val newOnly = seedUnpriced { it.copy(id = "newonly", offersResult = OffersResult(used = listOf(Offer(landed = 900)))) }
        val blank = newVm(PurchaseFormRequest.Edit(newOnly.id))
        blank.setCondition(ListingConditionType.NEW_NEW)
        assertEquals("", blank.ui().priceText)
        blank.setCondition(ListingConditionType.USED_GOOD)
        assertEquals("600", blank.ui().priceText)
    }

    @Test
    fun editKeepsManualPriceOnConditionAndFbaChange() {
        val saved = seedUnpriced()
        val vm = newVm(PurchaseFormRequest.Edit(saved.id))
        vm.setPriceText("5000")
        vm.setCondition(ListingConditionType.NEW_NEW)
        assertEquals("5000", vm.ui().priceText)
        vm.setUseFba(true)
        assertEquals("5000", vm.ui().priceText)

        // 消して空欄にしたのも、手での書き換え。
        val cleared = newVm(PurchaseFormRequest.Edit(saved.id))
        cleared.setPriceText("")
        cleared.setCondition(ListingConditionType.NEW_NEW)
        cleared.setUseFba(true)
        assertEquals("", cleared.ui().priceText)
    }

    @Test
    fun editRefillFetchesFeesForNewPrice() {
        val saved = seedUnpriced()
        val vm = readyVm(PurchaseFormRequest.Edit(saved.id))
        vm.onShown()
        pump { vm.ui().fees is FeesState.Loaded }
        assertEquals("600", feesRequests[0].url.queryParameter("price"))
        vm.setCondition(ListingConditionType.NEW_NEW)
        elapse(500)
        pump { feesRequests.size == 2 }
        assertEquals("1700", feesRequests[1].url.queryParameter("price"))
    }

    // ---- 手数料 ----

    @Test
    fun feesUseEstimateWhenNotListingReady() {
        val cases = listOf(
            newVm(PurchaseFormRequest.New(draft()), pro = false, linked = true),
            newVm(PurchaseFormRequest.New(draft()), pro = true, linked = false),
            newVm(PurchaseFormRequest.New(draft()), pro = true, linked = true, sellerId = false),
        )
        for (vm in cases) {
            vm.setPriceText("1000")
            vm.onShown()
            settle()
            val fees = vm.ui().fees as FeesState.Loaded
            // 1000 円、15%、成約料 80、消費税 10%: 150 + 80 + 23。
            assertEquals(253, fees.total)
            assertTrue(fees.isEstimate)
            assertFalse(fees.fbaNeedsLink)
            assertEquals(listOf("referral", "closing", "tax"), fees.breakdown.map { it.type })
            assertEquals(listOf(150, 80, 23), fees.breakdown.map { it.amount })
            vm.setUseFba(true)
            settle()
            assertTrue((vm.ui().fees as FeesState.Loaded).fbaNeedsLink)
            assertTrue((vm.ui().fees as FeesState.Loaded).isEstimate)
        }
        assertEquals(0, feesRequests.size)
        assertEquals(0, restrictionRequests.size)
    }

    @Test
    fun feesEstimateUsesFeeInfoAndShipping() {
        listing.addPreset(ShippingKind.INCOME, "通常", "200")
        val vm = newVm(PurchaseFormRequest.New(draft(feeInfo = FeeInfo(referralFeePercent = 10.0, hasClosingFee = false))))
        vm.setPriceText("800")
        vm.onShown()
        settle()
        // (800 + 200) * 10% = 100、成約料なし、消費税 10。
        val fees = vm.ui().fees as FeesState.Loaded
        assertEquals(110, fees.total)
        assertEquals(listOf("販売手数料(10%)", "消費税"), fees.breakdown.map { it.label })
    }

    @Test
    fun feesAreIdleWithoutPrice() {
        val vm = readyVm(PurchaseFormRequest.New(draft(offers = null)))
        vm.onShown()
        settle()
        assertEquals(FeesState.Idle, vm.ui().fees)
        assertEquals(0, feesRequests.size)
        vm.setPriceText("1000")
        elapse(500)
        pump { vm.ui().fees is FeesState.Loaded }
        vm.setPriceText("")
        assertEquals(FeesState.Idle, vm.ui().fees)
    }

    @Test
    fun feesCallApiWhenListingReady() {
        listing.addPreset(ShippingKind.INCOME, "通常", "250")
        val vm = readyVm(PurchaseFormRequest.New(draft()))
        vm.setPriceText("1500")
        vm.onShown()
        assertEquals(FeesState.Loading, vm.ui().fees)
        pump { vm.ui().fees is FeesState.Loaded }
        val fees = vm.ui().fees as FeesState.Loaded
        assertEquals(300, fees.total)
        assertFalse(fees.isEstimate)
        assertFalse(fees.fbaNeedsLink)
        assertEquals(listOf("referral", "fba"), fees.breakdown.map { it.type })
        assertEquals(1, feesRequests.size)
        val q = feesRequests[0].url
        assertEquals("B000TEST01", q.queryParameter("asin"))
        assertEquals("1500", q.queryParameter("price"))
        assertEquals("250", q.queryParameter("shipping"))
        assertEquals("0", q.queryParameter("fba"))
        // FBA の切り替えはすぐ取り直す(待たない)。
        vm.setUseFba(true)
        pump { feesRequests.size == 2 }
        val q2 = feesRequests[1].url
        assertEquals("1500", q2.queryParameter("price"))
        assertEquals("0", q2.queryParameter("shipping"))
        assertEquals("1", q2.queryParameter("fba"))
    }

    @Test
    fun feesUnavailableIsShownNotEstimated() {
        val vm = readyVm(PurchaseFormRequest.New(draft()))
        vm.setPriceText("1500")
        feesHandler = { json("""{"error":"fees_estimate_unavailable","message":"この商品は見積れません"}""", 502) }
        vm.onShown()
        pump { vm.ui().fees is FeesState.Unavailable }
        assertEquals(FeesState.Unavailable("この商品は見積れません"), vm.ui().fees)
        assertNull(vm.ui().grossProfit)

        // それ以外の 502 は概算へ。
        feesHandler = { json("""{"error":"fees_estimate_failed"}""", 502) }
        vm.setUseFba(true)
        pump { vm.ui().fees is FeesState.Loaded }
        assertTrue((vm.ui().fees as FeesState.Loaded).isEstimate)

        // 通信の失敗も概算へ。
        feesHandler = { MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build() }
        vm.setUseFba(false)
        assertEquals(FeesState.Loading, vm.ui().fees)
        pump { vm.ui().fees is FeesState.Loaded }
        assertTrue((vm.ui().fees as FeesState.Loaded).isEstimate)
    }

    @Test
    fun feesAreDebouncedAndStaleResultsDropped() {
        val slowArrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        feesHandler = { request ->
            if (request.url.queryParameter("price") == "1000") {
                slowArrived.countDown()
                release.await(10, TimeUnit.SECONDS)
                json("""{"total":111,"breakdown":[]}""")
            } else {
                json("""{"total":222,"breakdown":[]}""")
            }
        }
        val vm = readyVm(PurchaseFormRequest.New(draft(offers = null)))
        // 続けて 3 回変えても、500ms 待ってから最後の 1 回だけ。
        vm.setPriceText("11")
        vm.setPriceText("12")
        vm.setPriceText("13")
        elapse(499)
        settle()
        assertEquals(0, feesRequests.size)
        elapse(1)
        pump { vm.ui().fees is FeesState.Loaded }
        assertEquals(1, feesRequests.size)
        assertEquals("13", feesRequests[0].url.queryParameter("price"))
        assertEquals(222, (vm.ui().fees as FeesState.Loaded).total)

        // 遅い応答(価格 1000)を待っている間に、新しい取得(価格 2000)が終わる。遅い応答は捨てる。
        vm.setPriceText("1000")
        elapse(500)
        check(slowArrived.await(5, TimeUnit.SECONDS)) { "遅い要求が届かない" }
        vm.setPriceText("2000")
        elapse(500)
        pump { (vm.ui().fees as? FeesState.Loaded)?.total == 222 && feesRequests.size == 3 }
        release.countDown()
        settle()
        assertEquals(FeesState.Loaded(222, emptyList(), false, false), vm.ui().fees)
    }

    @Test
    fun grossProfitFollowsInputs() {
        listing.addPreset(ShippingKind.INCOME, "通常", "200")
        listing.addPreset(ShippingKind.COST, "通常", "100")
        val vm = readyVm(PurchaseFormRequest.New(draft()))
        assertNull(vm.ui().grossProfit)
        vm.setPriceText("1500")
        vm.setPurchasePriceText("500")
        vm.onShown()
        pump { vm.ui().fees is FeesState.Loaded }
        // (1500 + 200 - 500 - 300 - 100) × 1
        assertEquals(800, vm.ui().grossProfit)
        vm.setQuantity(2)
        assertEquals(1600, vm.ui().grossProfit)
        vm.setPurchasePriceText("")
        assertNull(vm.ui().grossProfit)
        vm.setPurchasePriceText("0")
        assertEquals(2600, vm.ui().grossProfit)
        vm.setPriceText("")
        assertNull(vm.ui().grossProfit)
    }

    @Test
    fun priceTextIsSanitized() {
        val vm = newVm(PurchaseFormRequest.New(draft()))
        vm.setPriceText("1,5a00")
        assertEquals("1500", vm.ui().priceText)
        vm.setPriceText("1234567890")
        assertEquals("123456789", vm.ui().priceText)
        vm.setPurchasePriceText("-12円")
        assertEquals("12", vm.ui().purchasePriceText)
    }

    // ---- 出品制限 ----

    @Test
    fun restrictionStates() {
        // Pro でない・出品できる状態でない → 通信せず Hidden。
        for (vm in listOf(
            newVm(PurchaseFormRequest.New(draft()), pro = false, linked = true),
            newVm(PurchaseFormRequest.New(draft()), pro = true, linked = false),
            newVm(PurchaseFormRequest.New(draft()), pro = true, linked = true, sellerId = false),
        )) {
            vm.onShown()
            vm.retryRestriction()
            settle()
            assertEquals(RestrictionState.Hidden, vm.ui().restriction)
        }
        assertEquals(0, restrictionRequests.size)

        val vm = readyVm(PurchaseFormRequest.New(draft()))
        restrictionsHandler = { json("""{"restricted":true,"message":"理由","approvalUrl":"https://example.com/approve"}""") }
        vm.onShown()
        assertEquals(RestrictionState.Checking, vm.ui().restriction)
        pump { vm.ui().restriction is RestrictionState.Restricted }
        assertEquals(RestrictionState.Restricted("https://example.com/approve"), vm.ui().restriction)
        assertEquals("used_very_good", restrictionRequests[0].url.queryParameter("condition"))
        assertEquals("B000TEST01", restrictionRequests[0].url.queryParameter("asin"))

        restrictionsHandler = { json("""{"restricted":true}""") }
        vm.retryRestriction()
        pump { vm.ui().restriction == RestrictionState.Restricted(null) }

        restrictionsHandler = { json("""{"error":"x"}""", 502) }
        vm.retryRestriction()
        pump { vm.ui().restriction == RestrictionState.Failed }

        restrictionsHandler = { json("""{"restricted":false}""") }
        vm.retryRestriction()
        pump { vm.ui().restriction == RestrictionState.Allowed }

        // コンディションを変えると、その wire で確かめ直す。
        val before = restrictionRequests.size
        vm.setCondition(ListingConditionType.NEW_NEW)
        assertEquals(RestrictionState.Checking, vm.ui().restriction)
        pump { restrictionRequests.size == before + 1 && vm.ui().restriction == RestrictionState.Allowed }
        assertEquals("new_new", restrictionRequests.last().url.queryParameter("condition"))
    }

    @Test
    fun staleRestrictionResultIsDropped() {
        val slowArrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        restrictionsHandler = { request ->
            if (request.url.queryParameter("condition") == "used_very_good") {
                slowArrived.countDown()
                release.await(10, TimeUnit.SECONDS)
                json("""{"restricted":false}""")
            } else {
                json("""{"restricted":true,"approvalUrl":"https://example.com/approve"}""")
            }
        }
        val vm = readyVm(PurchaseFormRequest.New(draft()))
        vm.onShown()
        pump { slowArrived.count == 0L }
        // 前のコンディションの応答を止めたまま、新しいコンディションの応答(制限あり)が先に届く。
        vm.setCondition(ListingConditionType.NEW_NEW)
        pump { vm.ui().restriction == RestrictionState.Restricted("https://example.com/approve") }
        release.countDown()
        settle()
        assertEquals(RestrictionState.Restricted("https://example.com/approve"), vm.ui().restriction)
    }

    @Test
    fun onShownRunsOnlyOnce() {
        val vm = readyVm(PurchaseFormRequest.New(draft()))
        vm.onShown()
        pump { vm.ui().restriction == RestrictionState.Allowed && vm.ui().fees is FeesState.Loaded }
        vm.onShown()
        settle()
        assertEquals(1, restrictionRequests.size)
        assertEquals(1, feesRequests.size)
    }

    // ---- 保存 ----

    @Test
    fun saveNewAddsItemAndRemembersChoices() {
        seedEdit { it.copy(id = "older") }
        val vm = newVm(PurchaseFormRequest.New(draft(id = "n1")))
        vm.setCondition(ListingConditionType.USED_GOOD)
        vm.setPriceText("1500")
        vm.setPurchasePriceText("500")
        vm.setConditionNote("説明  ")
        vm.setSku("SKU-1")
        vm.setQuantity(2)
        vm.setUseFba(true)
        vm.setPurchaseDate(at(9))
        vm.setSupplier("A店")
        vm.setMemo("メモ")
        vm.save()
        assertTrue(vm.ui().isSaving)
        pump { vm.ui().isDone }
        assertFalse(vm.ui().saveFailed)
        val saved = store.items.value.first()
        assertEquals("n1", saved.id)
        assertEquals(2, store.items.value.size)
        assertEquals("B000TEST01", saved.asin)
        assertEquals(1500, saved.price)
        assertEquals(500, saved.purchasePrice)
        assertEquals(ListingConditionType.USED_GOOD, saved.condition)
        assertEquals("説明  ", saved.conditionNote)
        assertEquals("SKU-1", saved.sku)
        assertEquals(2, saved.quantity)
        assertEquals(true, saved.useFba)
        assertEquals(0, saved.shippingIncome)
        assertEquals(0, saved.shippingCost)
        assertEquals(at(9), saved.purchaseDate)
        assertEquals("A店", saved.supplier)
        assertEquals("メモ", saved.memo)
        assertNotNull(saved.skuSequence)
        assertEquals(ListingConditionType.USED_GOOD, listing.lastCondition.value)
        assertEquals("A店", listing.lastSupplier)
        assertEquals(500, listing.lastPurchasePrice)
    }

    @Test
    fun saveEditUpdatesOnlyEditableFields() {
        val original = seedEdit { it.copy(price = 1000, purchasePrice = 300, memo = "旧", sku = "OLD") }
        val vm = newVm(PurchaseFormRequest.Edit(original.id))
        vm.setPriceText("2000")
        vm.setMemo("新")
        vm.setSku("NEW-1")
        vm.setSupplier(null)
        vm.save()
        pump { vm.ui().isDone }
        val saved = store.items.value.single()
        assertEquals(original.id, saved.id)
        assertEquals(original.asin, saved.asin)
        assertEquals(original.title, saved.title)
        assertEquals(original.addedAt, saved.addedAt)
        assertEquals(original.skuSequence, saved.skuSequence)
        assertEquals(original.skuSequenceDate, saved.skuSequenceDate)
        assertEquals(original.offersResult, saved.offersResult)
        assertEquals(2000, saved.price)
        assertEquals("新", saved.memo)
        assertEquals("NEW-1", saved.sku)
        assertNull(saved.supplier)
        // 編集でも、次の新規のための記憶は更新する。
        assertEquals(300, listing.lastPurchasePrice)
        assertNotNull(listing.lastCondition.value)
        // 仕入先が無いときは前回の仕入先を触らない。
        assertNull(listing.lastSupplier)
    }

    @Test
    fun saveTrimsSkuAndMemo() {
        val vm = newVm(PurchaseFormRequest.New(draft()))
        vm.setSku("  X-1  ")
        vm.setMemo("  \n  ")
        vm.save()
        pump { vm.ui().isDone }
        assertEquals("X-1", store.items.value.single().sku)
        assertNull(store.items.value.single().memo)

        val vm2 = newVm(PurchaseFormRequest.New(draft(id = "d2")))
        vm2.setMemo("\n メモ \n")
        vm2.save()
        pump { vm2.ui().isDone }
        assertEquals("メモ", store.items.value.first().memo)
    }

    @Test
    fun saveClearsLastPurchasePriceWhenEmpty() {
        listing.setLastPurchasePrice(500)
        val vm = newVm(PurchaseFormRequest.New(draft()))
        assertEquals("500", vm.ui().purchasePriceText)
        vm.setPurchasePriceText("")
        vm.save()
        pump { vm.ui().isDone }
        assertNull(listing.lastPurchasePrice)
        assertNull(store.items.value.single().purchasePrice)

        // 0 は 0 として残る。
        val vm2 = newVm(PurchaseFormRequest.New(draft(id = "d2")))
        vm2.setPurchasePriceText("0")
        vm2.save()
        pump { vm2.ui().isDone }
        assertEquals(0, listing.lastPurchasePrice)
        assertEquals(0, store.items.value.first().purchasePrice)
    }

    @Test
    fun doubleSaveAddsOnce() {
        val vm = newVm(PurchaseFormRequest.New(draft()))
        vm.save()
        vm.save()
        pump { vm.ui().isDone }
        scheduler.advanceUntilIdle()
        assertEquals(1, store.items.value.size)
        vm.save()
        scheduler.advanceUntilIdle()
        assertEquals(1, store.items.value.size)
    }

    @Test
    fun saveFailureAfterUnreadableLoadExposesReadFailedIssue() {
        // items.json がディレクトリ: 読み出せず、保存を止めている。
        val d = File(tmp.root, "unreadable")
        File(d, "items.json").mkdirs()
        val failing = newStore(d)
        val vm = newVm(PurchaseFormRequest.New(draft()), purchaseList = failing)
        assertNull(vm.loadIssue.value)
        vm.save()
        pump { vm.ui().saveFailed }
        assertTrue(vm.ui().saveFailed)
        assertEquals(PurchaseListStore.LoadIssue.READ_FAILED, vm.loadIssue.value)
    }

    @Test
    fun saveFailureKeepsFormOpen() {
        // 保存先の「フォルダ」が普通のファイルなので、書き込めない。
        val blocked = File(tmp.root, "blocked").also { it.createNewFile() }
        val failing = newStore(blocked)
        listing.setLastPurchasePrice(500)
        val vm = newVm(PurchaseFormRequest.New(draft()), purchaseList = failing)
        vm.setSupplier("A店")
        vm.setPurchasePriceText("700")
        vm.save()
        pump { vm.ui().saveFailed }
        val s = vm.ui()
        assertTrue(s.saveFailed)
        assertFalse(s.isDone)
        assertFalse(s.isSaving)
        assertTrue(s.canSave)
        assertTrue(failing.items.value.isEmpty())
        assertNull(listing.lastCondition.value)
        assertNull(listing.lastSupplier)
        assertEquals(500, listing.lastPurchasePrice)
        vm.dismissSaveError()
        assertFalse(vm.ui().saveFailed)
    }

    @Test
    fun editOfMissingItemClosesImmediately() {
        val vm = newVm(PurchaseFormRequest.Edit("nope"))
        assertTrue(vm.ui().isDone)
        assertNull(vm.ui().item)
        assertFalse(vm.ui().isNew)
        vm.onShown()
        vm.save()
        settle()
        assertTrue(store.items.value.isEmpty())
    }

    @Test
    fun clearingViewModelStoreCancelsPendingWork() {
        val vm = readyVm(PurchaseFormRequest.New(draft()))
        val vmStore = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
        }
        ViewModelProvider.create(vmStore, factory)["k", PurchaseFormViewModel::class]
        vm.onShown()
        vm.setPriceText("1500")
        vmStore.clear() // onCleared
        elapse(5_000)
        settle()
        assertEquals(0, feesRequests.size)
        assertEquals(0, restrictionRequests.size)
    }

    @Test
    fun grossProfitIsNullWhenItOverflows() {
        val vm = newVm(PurchaseFormRequest.New(draft()))
        vm.setPriceText("999999999")
        vm.setPurchasePriceText("1")
        vm.setQuantity(99)
        vm.onShown() // 未連携なので、手数料は通信せずに概算が入る
        assertTrue(vm.ui().fees is FeesState.Loaded)
        assertNull(vm.ui().grossProfit)
    }

    @Test
    fun requestKeys() {
        assertEquals("new:d1", PurchaseFormRequest.New(draft()).key)
        assertEquals("edit:x", PurchaseFormRequest.Edit("x").key)
    }

    private companion object {
        const val FEES_300 =
            """{"total":300,"breakdown":[{"type":"referral","label":"販売手数料","amount":225},{"type":"fba","label":"FBA手数料","amount":75}]}"""
    }
}
