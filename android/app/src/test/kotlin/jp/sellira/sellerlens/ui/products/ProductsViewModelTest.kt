package jp.sellira.sellerlens.ui.products

import jp.sellira.sellerlens.testutil.resetMainForTest
import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.store.HistoryChunkStorage
import jp.sellira.sellerlens.store.ScanHistoryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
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
import java.io.File
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class ProductsViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var scheduler: TestCoroutineScheduler
    private lateinit var history: ScanHistoryStore
    private lateinit var vm: ProductsViewModel

    private fun storage() = HistoryChunkStorage(File(tmp.root, "scan_history"), 5000, ZoneId.of("Asia/Tokyo"))

    private fun makeItem(index: Int) = ScanHistoryItem(
        id = "id-$index",
        scannedAt = index * 1000L,
        scannedCode = "490000000%04d".format(index),
        codeType = CodeType.JAN,
        title = if (index == 2) "needle" else "商品 $index",
        asin = if (index == 5) null else "ASIN%06d".format(index),
        salesRank = index,
    )

    private fun seed(count: Int) {
        val s = storage()
        (0 until count).forEach { s.append(makeItem(it)) }
    }

    @Before
    fun setUp() {
        scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
        seed(30)
        history = ScanHistoryStore(storage(), UnconfinedTestDispatcher(scheduler))
        runBlocking { history.load() }
        vm = ProductsViewModel(history)
    }

    @After
    fun tearDown() {
        resetMainForTest()
    }

    private val state get() = vm.uiState.value

    @Test fun 検索すると結果が入り空にするとnullへ戻る() {
        vm.setQuery("needle")
        assertEquals(listOf("id-2"), state.searchResults?.map { it.id })
        vm.setQuery("")
        assertNull(state.searchResults)
        vm.setQuery("   ")
        assertNull(state.searchResults)
    }

    @Test fun staleSearchDoesNotOverwrite() {
        // 保存先の読み込みを、明示的に進めるまで終わらない dispatcher に載せる。
        val slowHistory = ScanHistoryStore(storage(), StandardTestDispatcher(scheduler))
        CoroutineScope(Dispatchers.Main).launch { slowHistory.load() }
        scheduler.advanceUntilIdle()
        val slowVm = ProductsViewModel(slowHistory)

        slowVm.setQuery("商品 1")
        slowVm.setQuery("needle")
        assertNull(slowVm.uiState.value.searchResults)
        scheduler.advanceUntilIdle()
        assertEquals(listOf("id-2"), slowVm.uiState.value.searchResults?.map { it.id })
    }

    @Test fun toggleSelectAll() {
        vm.enterSelection()
        vm.toggleSelectAll()
        assertEquals(30, state.selectedIds.size)
        vm.toggleSelectAll()
        assertTrue(state.selectedIds.isEmpty())
        vm.setQuery("needle")
        vm.toggleSelectAll()
        assertEquals(setOf("id-2"), state.selectedIds)
    }

    @Test fun confirmDelete() {
        vm.enterSelection()
        vm.toggle("id-3")
        vm.toggle("id-4")
        vm.requestDelete()
        assertTrue(state.showsDeleteConfirm)
        vm.confirmDelete()
        assertEquals(28, history.state.value.totalCount)
        assertEquals(28, vm.historyState.value.items.size)
        assertFalse(state.isSelecting)
        assertTrue(state.selectedIds.isEmpty())
        assertFalse(state.showsDeleteConfirm)
    }

    @Test fun deleteWhileSearchingRemovesFromResults() {
        vm.setQuery("商品")
        val target = state.searchResults!!.first().id
        vm.enterSelection()
        vm.toggle(target)
        vm.requestDelete()
        vm.confirmDelete()
        assertTrue(state.searchResults!!.none { it.id == target })
        assertEquals(28, state.searchResults!!.size)
    }

    @Test fun cancelDeleteは選択を残して確認だけ閉じる() {
        vm.enterSelection()
        vm.toggle("id-3")
        vm.requestDelete()
        vm.cancelDelete()
        assertFalse(state.showsDeleteConfirm)
        assertEquals(setOf("id-3"), state.selectedIds)
        assertEquals(30, history.state.value.totalCount)
    }

    @Test fun 選択が空のときはrequestDeleteしても確認を出さない() {
        vm.enterSelection()
        vm.requestDelete()
        assertFalse(state.showsDeleteConfirm)
    }

    @Test fun exitSelectionは選択を空にする() {
        vm.enterSelection()
        vm.toggle("id-3")
        vm.toggle("id-3")
        assertTrue(state.selectedIds.isEmpty())
        vm.toggle("id-4")
        vm.exitSelection()
        assertFalse(state.isSelecting)
        assertTrue(state.selectedIds.isEmpty())
    }

    @Test fun openDetail() {
        val items = vm.historyState.value.items.associateBy { it.id }
        vm.openDetail(items.getValue("id-5"))
        assertNull(state.detailItem)
        vm.openDetail(items.getValue("id-3"))
        assertEquals("id-3", state.detailItem?.id)
        vm.closeDetail()
        assertNull(state.detailItem)
        vm.enterSelection()
        vm.openDetail(items.getValue("id-3"))
        assertNull(state.detailItem)
    }

    @Test fun onBack() {
        assertFalse(vm.onBack())

        vm.enterSelection()
        vm.toggle("id-3")
        vm.requestDelete()
        assertTrue(vm.onBack())
        assertFalse(state.showsDeleteConfirm)
        assertTrue(state.isSelecting)
        assertTrue(vm.onBack())
        assertFalse(state.isSelecting)
        assertFalse(vm.onBack())

        vm.openDetail(vm.historyState.value.items.first { it.id == "id-3" })
        assertNotNull(state.detailItem)
        assertTrue(vm.onBack())
        assertNull(state.detailItem)
        assertFalse(vm.onBack())
    }

    @Test fun 末尾近くの行が見えたら次のページを読み込む() {
        val big = File(tmp.root, "big")
        val s = HistoryChunkStorage(File(big, "scan_history"), 5000, ZoneId.of("Asia/Tokyo"))
        (0 until 250).forEach { s.append(makeItem(it)) }
        val store = ScanHistoryStore(s, UnconfinedTestDispatcher(scheduler))
        runBlocking { store.load() }
        val bigVm = ProductsViewModel(store)
        assertEquals(100, store.state.value.items.size)

        bigVm.onRowBecameVisible(10)
        assertEquals(100, store.state.value.items.size)
        bigVm.onRowBecameVisible(99)
        assertEquals(200, store.state.value.items.size)
        // 検索中は追加読み込みをしない。
        bigVm.setQuery("商品")
        bigVm.onRowBecameVisible(199)
        assertEquals(200, store.state.value.items.size)
    }

    @Test fun 検索中に履歴を全削除すると検索結果が空になる() {
        vm.setQuery("商品")
        assertEquals(29, state.searchResults?.size)
        runBlocking { history.clear() }
        assertEquals(emptyList<String>(), state.searchResults?.map { it.id })
    }

    @Test fun 検索中に一致する項目を履歴へ足すと検索結果に入る() {
        vm.setQuery("needle")
        assertEquals(listOf("id-2"), state.searchResults?.map { it.id })
        val added = makeItem(99).copy(title = "needle 2")
        runBlocking { history.add(added) }
        assertEquals(setOf("id-2", "id-99"), state.searchResults?.map { it.id }?.toSet())
    }

    @Test fun 商品詳細を開いたまま全削除すると詳細が閉じる() {
        vm.openDetail(vm.historyState.value.items.first { it.id == "id-3" })
        assertNotNull(state.detailItem)
        runBlocking { history.clear() }
        assertNull(state.detailItem)
    }

    @Test fun 選択モードのまま全削除すると選択モードが終わる() {
        vm.enterSelection()
        vm.toggle("id-3")
        vm.toggle("id-4")
        vm.requestDelete()
        runBlocking { history.clear() }
        assertFalse(state.isSelecting)
        assertTrue(state.selectedIds.isEmpty())
        assertFalse(state.showsDeleteConfirm)
        assertFalse(vm.onBack())
    }

    @Test fun 履歴が変わると選択は表示中の一覧に残るidだけになる() {
        vm.enterSelection()
        vm.toggle("id-3")
        vm.toggle("id-4")
        runBlocking { history.remove(setOf("id-3")) }
        assertEquals(setOf("id-4"), state.selectedIds)
        assertTrue(state.isSelecting)
    }
}
