package jp.sellira.sellerlens.ui.purchase

import java.io.File
import java.time.ZoneId
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.fakes.RecordingSink
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.store.AppNavigation
import jp.sellira.sellerlens.store.BulkListingCoordinator
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.store.EntitlementStore
import jp.sellira.sellerlens.store.PurchaseFormRequest
import jp.sellira.sellerlens.store.PurchaseListStore
import jp.sellira.sellerlens.store.ReviewPromptController
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.testutil.awaitIdle
import jp.sellira.sellerlens.testutil.resetMainForTest
import jp.sellira.sellerlens.testutil.shutdownForTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PurchaseViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Tokyo")
    private val prefs = InMemoryKeyValueStore()
    private val secure = InMemorySecureStore()
    private lateinit var dir: File
    private lateinit var store: PurchaseListStore
    private lateinit var settings: SettingsStore
    private lateinit var entitlements: EntitlementStore
    private lateinit var navigation: AppNavigation
    private lateinit var vm: PurchaseViewModel
    private lateinit var cacheDir: File

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        dir = File(tmp.root, "purchase_list")
        cacheDir = File(tmp.root, "cache").also { it.mkdirs() }
        store = newStore(dir)
        settings = SettingsStore(prefs, secure, isDebug = true, io = Dispatchers.Unconfined)
        entitlements = EntitlementStore(initialServerPro = true)
        navigation = AppNavigation()
        vm = newVm()
    }

    @After fun tearDown() {
        http?.shutdownForTest()
        try {
            server?.close()
        } catch (_: Exception) {
        }
        resetMainForTest()
    }

    private fun newStore(directory: File) = PurchaseListStore(
        directory, prefs, Analytics(RecordingSink()), ReviewPromptController(prefs, "1.0"), UnconfinedTestDispatcher(), zone,
    )

    private var http: OkHttpClient? = null
    private var server: MockWebServer? = null
    private lateinit var bulk: BulkListingCoordinator

    private fun newBulk(): BulkListingCoordinator {
        // 通信は一括出品の対象が届いたかを確かめるテストだけが使う(そのとき以外は、要求の出ない使い方しかしない)。
        val client = http ?: ApiClient.defaultHttpClient().also { http = it }
        bulk = BulkListingCoordinator(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
            purchaseList = store, listingSettings = ListingSettingsStore(prefs), settings = settings,
            isPro = { entitlements.isPro.value },
            api = ApiClient(settings, deviceId = "test-device", http = client),
            analytics = Analytics(RecordingSink()), review = ReviewPromptController(prefs, "1.0"),
            nowMs = { 1_800_000_000_000L }, zone = zone,
        )
        return bulk
    }

    private fun newVm() = PurchaseViewModel(store, settings, entitlements, navigation, newBulk(), cacheDir, { 1_800_000_000_000L }, Dispatchers.Unconfined, zone)

    /** Pro・連携済み(出品者 ID あり)の設定にして、ViewModel を作り直す。 */
    private fun makeListingReady() {
        secure.set("spapi.refreshToken", "tok", false)
        secure.set("spapi.sellerId", "SELLER", false)
        prefs.put("settings.spapiLinkEnabled", true)
        settings = SettingsStore(prefs, secure, isDebug = true, io = Dispatchers.Unconfined)
        vm = newVm()
    }

    private val state get() = vm.uiState.value

    private fun draft(id: String, title: String = "商品$id", isListed: Boolean = false) =
        PurchaseListItem(id = id, addedAt = 1_800_000_000_000L, asin = "B0$id", title = title, isListed = isListed)

    /** 渡した順が上から並ぶように入れて、読み込みも済ませる。 */
    private fun seed(vararg items: PurchaseListItem) = runBlocking {
        store.load()
        store.addAll(items.toList())
    }

    private fun visibleIds() = state.visible.map { it.id }

    @Test fun emptyAndLoadedFlags() {
        assertFalse(state.isLoaded)
        runBlocking { store.load() }
        assertTrue(state.isLoaded)
        assertTrue(state.isListEmpty)
        runBlocking { store.add(draft("a")) }
        assertFalse(state.isListEmpty)
    }

    @Test fun segmentSwitchClearsSelectionAndKeepsSelecting() {
        seed(draft("a"), draft("b", isListed = true))
        vm.enterSelection()
        vm.toggle("a")
        assertEquals(setOf("a"), state.selectedIds)
        vm.setSegment(PurchaseSegment.LISTED)
        assertTrue(state.selectedIds.isEmpty())
        assertTrue(state.isSelecting)
        assertEquals(listOf("b"), visibleIds())
    }

    @Test fun queryChangeDropsHiddenSelection() {
        seed(draft("a", "りんご"), draft("b", "みかん"), draft("c", "ぶどう"))
        vm.enterSelection()
        vm.toggleSelectAll()
        assertEquals(setOf("a", "b", "c"), state.selectedIds)
        vm.setQuery("みかん")
        assertEquals(setOf("b"), state.selectedIds)
        vm.setQuery("")
        assertEquals(setOf("b"), state.selectedIds)
        assertEquals(listOf("b"), state.selectedVisible.map { it.id })
    }

    @Test fun selectAllCoversOnlyVisible() {
        seed(draft("a", "りんご"), draft("b", "みかん"), draft("c", "みかんゼリー"))
        vm.enterSelection()
        vm.setQuery("みかん")
        vm.toggleSelectAll()
        assertEquals(setOf("b", "c"), state.selectedIds)
        vm.toggleSelectAll()
        assertTrue(state.selectedIds.isEmpty())
    }

    @Test fun deleteRemovesOnlySelectedVisibleAndExitsSelection() {
        seed(draft("a", "りんご"), draft("b", "みかん"), draft("c", "ぶどう"))
        vm.enterSelection()
        vm.toggleSelectAll()
        vm.setQuery("みかん")
        vm.requestDelete()
        assertTrue(state.showsDeleteConfirm)
        vm.confirmDelete()
        assertEquals(listOf("a", "c"), store.items.value.map { it.id })
        assertFalse(state.isSelecting)
        assertTrue(state.selectedIds.isEmpty())
        assertFalse(state.showsDeleteConfirm)
    }

    @Test fun requestDeleteNeedsSelection() {
        seed(draft("a"))
        vm.enterSelection()
        vm.requestDelete()
        assertFalse(state.showsDeleteConfirm)
    }

    @Test fun changeConditionAffectsOnlySelectedVisible() {
        seed(draft("a", "りんご").copy(conditionNote = "メモA"), draft("b", "みかん").copy(conditionNote = "メモB"), draft("c", "ぶどう"))
        vm.enterSelection()
        vm.toggleSelectAll()
        vm.setQuery("りんご")
        vm.changeCondition(ListingConditionType.NEW_NEW)
        val byId = store.items.value.associateBy { it.id }
        assertEquals(ListingConditionType.NEW_NEW, byId.getValue("a").condition)
        assertNull(byId.getValue("b").condition)
        assertNull(byId.getValue("c").condition)
        assertEquals("メモA", byId.getValue("a").conditionNote)
        assertEquals("メモB", byId.getValue("b").conditionNote)
        assertTrue(state.isSelecting)
    }

    @Test fun listedItemsLeaveSelection() {
        seed(draft("a"), draft("b"))
        vm.enterSelection()
        vm.toggleSelectAll()
        runBlocking { store.markListed("a", "SKU-A", 1L) }
        assertEquals(listOf("b"), visibleIds())
        assertEquals(setOf("b"), state.selectedIds)
        vm.setSegment(PurchaseSegment.LISTED)
        assertEquals(listOf("a"), visibleIds())
    }

    @Test fun rowTapOpensEditOnlyWhenNotSelecting() {
        seed(draft("a"), draft("b"))
        val a = state.visible.first { it.id == "a" }
        vm.onRowTap(a)
        assertEquals(PurchaseFormRequest.Edit("a"), navigation.purchaseForm.value)
        navigation.closePurchaseForm()
        vm.enterSelection()
        vm.onRowTap(a)
        assertNull(navigation.purchaseForm.value)
        assertEquals(setOf("a"), state.selectedIds)
        vm.onRowTap(a)
        assertTrue(state.selectedIds.isEmpty())
    }

    @Test fun rowTapOpensEditForListedItemsAndForNonPro() {
        seed(draft("a", isListed = true))
        entitlements.setServerPro(false)
        vm.setSegment(PurchaseSegment.LISTED)
        vm.onRowTap(state.visible.single())
        assertEquals(PurchaseFormRequest.Edit("a"), navigation.purchaseForm.value)
    }

    @Test fun linkNoticeAndCanBulkList() {
        entitlements.setServerPro(false)
        assertNull(state.linkNotice)
        assertFalse(state.canBulkList)

        entitlements.setServerPro(true)
        assertEquals(LinkNotice.NEEDS_LINK, state.linkNotice)
        assertFalse(state.canBulkList)

        // トークンだけあって出品者 ID が無い
        secure.set("spapi.refreshToken", "tok", false)
        prefs.put("settings.spapiLinkEnabled", true)
        settings = SettingsStore(prefs, secure, isDebug = true, io = Dispatchers.Unconfined)
        vm = newVm()
        assertEquals(LinkNotice.NEEDS_RELINK, state.linkNotice)
        assertFalse(state.canBulkList)

        secure.set("spapi.sellerId", "SELLER", false)
        settings = SettingsStore(prefs, secure, isDebug = true, io = Dispatchers.Unconfined)
        vm = newVm()
        assertNull(state.linkNotice)
        assertTrue(state.canBulkList)
    }

    @Test fun storageFailureIsSurfaced() {
        assumeFalse("root では書き込み禁止が効かない", System.getProperty("user.name") == "root")
        seed(draft("a"), draft("b"))
        vm.enterSelection()
        vm.toggle("a")
        // 保存先を、同名のファイルに置き換えて書けなくする。
        dir.deleteRecursively()
        dir.writeText("x")
        vm.requestDelete()
        vm.confirmDelete()
        assertTrue(state.storageFailed)
        assertEquals(listOf("a", "b"), store.items.value.map { it.id })
        assertEquals(setOf("a"), state.selectedIds)
        vm.dismissStorageError()
        assertFalse(state.storageFailed)
        vm.removeOne("b")
        assertTrue(state.storageFailed)
        assertEquals(listOf("a", "b"), store.items.value.map { it.id })
    }

    @Test fun removeOneRemovesWithoutConfirm() {
        seed(draft("a"), draft("b"))
        vm.removeOne("a")
        assertEquals(listOf("b"), store.items.value.map { it.id })
        assertFalse(state.storageFailed)
    }

    @Test fun onBackOrder() {
        seed(draft("a"))
        vm.enterSelection()
        vm.toggle("a")
        vm.requestDelete()
        assertTrue(vm.onBack())
        assertFalse(state.showsDeleteConfirm)
        assertTrue(state.isSelecting)
        assertTrue(vm.onBack())
        assertFalse(state.isSelecting)
        assertTrue(state.selectedIds.isEmpty())
        assertFalse(vm.onBack())
    }

    @Test fun clearSelectionKeepsSelectingMode() {
        seed(draft("a"))
        vm.enterSelection()
        vm.toggle("a")
        vm.clearSelection()
        assertTrue(state.selectedIds.isEmpty())
        assertTrue(state.isSelecting)
    }

    @Test fun deletingEverythingLeavesSelectionMode() {
        seed(draft("a"))
        vm.enterSelection()
        vm.toggle("a")
        runBlocking { store.remove(setOf("a")) }
        assertFalse(state.isSelecting)
    }

    @Test fun csvConfirmNeedsSelection() {
        seed(draft("a"))
        vm.enterSelection()
        vm.requestCsvExport()
        assertFalse(state.showsCsvConfirm)
        vm.toggle("a")
        vm.requestCsvExport()
        assertTrue(state.showsCsvConfirm)
        vm.cancelCsvExport()
        assertFalse(state.showsCsvConfirm)
    }

    @Test fun csvExportWritesOnlySelectedVisibleInDisplayOrder() {
        seed(draft("a", "りんご"), draft("b", "みかん"), draft("c", "ぶどう"))
        vm.enterSelection()
        vm.toggleSelectAll()
        vm.toggle("b")
        vm.requestCsvExport()
        vm.confirmCsvExport()
        assertFalse(state.showsCsvConfirm)
        val file = state.csvShareFile!!
        val text = String(file.readBytes(), 3, file.length().toInt() - 3, Charsets.UTF_8)
        val expected = jp.sellira.sellerlens.models.PurchaseListCsv.makeCsv(state.visible.filter { it.id != "b" }, zone)
        assertEquals(expected, text)
        assertFalse(text.contains("みかん"))
        vm.onShareHandled()
        assertNull(state.csvShareFile)
        assertTrue(state.isSelecting)
    }

    @Test fun csvExportFailureIsSurfacedWithoutFile() {
        seed(draft("a"))
        File(cacheDir, "exports").writeText("blocking")
        vm.enterSelection()
        vm.toggle("a")
        vm.requestCsvExport()
        vm.confirmCsvExport()
        assertTrue(state.csvFailed)
        assertNull(state.csvShareFile)
        vm.dismissCsvFailed()
        assertFalse(state.csvFailed)
    }

    @Test fun shareUnavailableIsSurfaced() {
        seed(draft("a"))
        vm.enterSelection()
        vm.toggle("a")
        vm.requestCsvExport()
        vm.confirmCsvExport()
        vm.onShareUnavailable()
        assertNull(state.csvShareFile)
        assertTrue(state.shareUnavailable)
        vm.dismissShareUnavailable()
        assertFalse(state.shareUnavailable)
    }

    @Test fun backClosesCsvConfirmFirst() {
        seed(draft("a"))
        vm.enterSelection()
        vm.toggle("a")
        vm.requestCsvExport()
        assertTrue(vm.onBack())
        assertFalse(state.showsCsvConfirm)
        assertTrue(state.isSelecting)
        assertTrue(vm.onBack())
        assertFalse(state.isSelecting)
    }

    @Test fun csvConfirmClosesWhenSelectionBecomesEmpty() {
        seed(draft("a"))
        vm.enterSelection()
        vm.toggle("a")
        vm.requestCsvExport()
        runBlocking { store.remove(setOf("a")) }
        assertFalse(state.showsCsvConfirm)
    }

    // ---- 一括出品 ----

    @Test fun bulkListNeedsSelectionAndShowsLockedNoticeWhenNotReady() {
        seed(draft("a"))
        vm.enterSelection()
        // 出品できない状態(連携なし): 選択が無くても案内が出る。
        assertFalse(state.canBulkList)
        vm.requestBulkList()
        assertTrue(state.showsListLocked)
        assertFalse(state.showsListConfirm)
        vm.dismissListLocked()
        assertFalse(state.showsListLocked)

        // 出品できる状態: 選択が空なら何も起きない。
        makeListingReady()
        vm.enterSelection()
        vm.requestBulkList()
        assertFalse(state.showsListConfirm)
        assertFalse(state.showsListLocked)
        vm.toggle("a")
        vm.requestBulkList()
        assertTrue(state.showsListConfirm)
        vm.cancelBulkList()
        assertFalse(state.showsListConfirm)
        assertTrue(state.selectedIds.contains("a"))
    }

    @Test fun backClosesBulkListConfirmFirst() {
        seed(draft("a"))
        makeListingReady()
        vm.enterSelection()
        vm.toggle("a")
        vm.requestBulkList()
        assertTrue(vm.onBack())
        assertFalse(state.showsListConfirm)
        assertTrue(state.isSelecting)
        assertTrue(vm.onBack())
        assertFalse(state.isSelecting)
    }

    @Test fun bulkListConfirmClosesWhenSelectionBecomesEmpty() {
        seed(draft("a"))
        makeListingReady()
        vm.enterSelection()
        vm.toggle("a")
        vm.requestBulkList()
        runBlocking { store.remove(setOf("a")) }
        assertFalse(state.showsListConfirm)
    }

    @Test fun confirmBulkListingSendsVisibleSelectedInDisplayOrder() {
        val requests = LinkedBlockingQueue<String>()
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.put(request.url.queryParameter("asin").orEmpty())
                return MockResponse.Builder().code(200).body("""{"restricted":true,"message":"x"}""").build()
            }
        }
        srv.start()
        server = srv
        seed(draft("a"), draft("b"), draft("c"), draft("d", isListed = true))
        makeListingReady()
        settings.setServerURLString(srv.url("/").toString())
        vm.enterSelection()
        // 選んだ順ではなく表示順(a → c)で送られる。選んでいない b と、見えていない出品済みの d は送られない。
        vm.toggle("c")
        vm.toggle("a")
        vm.requestBulkList()
        vm.confirmBulkListing()
        assertFalse(state.showsListConfirm)
        // 結果が出る(= 全件の処理が終わる)まで、実時間の上限つきで待つ。
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (bulk.result.value == null) {
            check(System.nanoTime() < deadline) { "結果が出ない" }
            http!!.awaitIdle()
        }
        assertEquals(listOf("B0a", "B0c"), requests.toList())
        assertEquals(2, bulk.result.value!!.failures.size)
    }

    @Test fun resultClearsSelectionButKeepsSelectionMode() {
        seed(draft("a"), draft("b"))
        makeListingReady()
        vm.enterSelection()
        vm.toggle("a")
        vm.toggle("b")
        assertEquals(setOf("a", "b"), state.selectedIds)
        // 一覧に無い ID だけを渡すと、通信なしで結果(成功0件)がすぐに出る。
        assertTrue(bulk.start(listOf("missing")))
        assertTrue(bulk.result.value != null)
        assertTrue(state.selectedIds.isEmpty())
        assertTrue(state.isSelecting)
    }

    @Test fun confirmShowsLockedNoticeWhenStartIsRefusedBecauseNotReadyAnymore() {
        seed(draft("a"))
        makeListingReady()
        vm.enterSelection()
        vm.toggle("a")
        vm.requestBulkList()
        assertTrue(state.showsListConfirm)
        // 確認を開いている間に Pro が切れる。
        entitlements.setServerPro(false)
        vm.confirmBulkListing()
        assertFalse(state.showsListConfirm)
        assertTrue(state.showsListLocked)
        assertTrue(bulk.progress.value == null && bulk.result.value == null)
    }

    @Test fun loadNoticeAppearsForCorruptFileAndClearsOnAcknowledge() {
        dir.mkdirs()
        File(dir, "items.json").writeText("{not json")
        store = newStore(dir)
        vm = newVm()
        runBlocking { store.load() }
        assertEquals(PurchaseListStore.LoadIssue.QUARANTINED, state.loadNotice)
        assertFalse(state.savingBlockedByLoad)
        vm.acknowledgeLoadNotice()
        assertNull(state.loadNotice)
    }

    @Test fun readFailureShowsNoticeAndMarksSavingBlocked() {
        File(dir, "items.json").mkdirs()
        store = newStore(dir)
        vm = newVm()
        runBlocking { store.load() }
        assertEquals(PurchaseListStore.LoadIssue.READ_FAILED, state.loadNotice)
        assertTrue(state.savingBlockedByLoad)
        vm.acknowledgeLoadNotice()
        assertNull(state.loadNotice)
        assertTrue(state.savingBlockedByLoad)
    }

    @Test fun healthyLoadHasNoNotice() {
        runBlocking { store.load() }
        assertNull(state.loadNotice)
        assertFalse(state.savingBlockedByLoad)
    }
}
