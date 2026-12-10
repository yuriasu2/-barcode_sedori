package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.ScanHistoryItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class ScanHistoryStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun storage() = HistoryChunkStorage(File(tmp.root, "scan_history"), 5000, ZoneId.of("Asia/Tokyo"))

    private fun makeItem(index: Int) = ScanHistoryItem(
        id = "id-$index",
        scannedAt = index * 1000L,
        scannedCode = "490000000%04d".format(index),
        codeType = CodeType.JAN,
        title = "商品 $index",
        asin = "ASIN%06d".format(index),
        salesRank = index,
    )

    private fun store(seed: Int = 0): ScanHistoryStore {
        val s = storage()
        (0 until seed).forEach { s.append(makeItem(it)) }
        return ScanHistoryStore(s, UnconfinedTestDispatcher())
    }

    @Test fun loadとloadMore() = runTest {
        val store = store(250)
        store.load()
        assertEquals(100, store.state.value.items.size)
        assertEquals(250, store.state.value.totalCount)
        assertTrue(store.state.value.hasMore)

        store.loadMore()
        store.loadMore()
        assertEquals(250, store.state.value.items.size)
        assertFalse(store.state.value.hasMore)
        assertEquals((249 downTo 0).map { "id-$it" }, store.state.value.items.map { it.id })
    }

    @Test fun addは先頭に入り件数が増える() = runTest {
        val store = store(5)
        store.load()
        store.add(makeItem(99))
        assertEquals("id-99", store.state.value.items.first().id)
        assertEquals(6, store.state.value.totalCount)
    }

    @Test fun loadMoreのあとのaddは最新ページへ読み直す() = runTest {
        val store = store(250)
        store.load()
        store.loadMore()
        store.loadMore()
        assertEquals(250, store.state.value.items.size)
        store.add(makeItem(999))
        assertEquals(100, store.state.value.items.size)
        assertEquals(251, store.state.value.totalCount)
        assertEquals("id-999", store.state.value.items.first().id)
    }

    @Test fun updateとremoveが反映される() = runTest {
        val store = store(10)
        store.load()
        store.update("id-3") { it.copy(profitAlertTriggered = true) }
        assertEquals(true, store.state.value.items.first { it.id == "id-3" }.profitAlertTriggered)
        store.remove(setOf("id-3", "id-4"))
        assertEquals(8, store.state.value.totalCount)
        assertTrue(store.state.value.items.none { it.id == "id-3" })
        assertEquals(listOf("id-9"), store.search("商品 9").map { it.id })
    }

    @Test fun clearで空になる() = runTest {
        val store = store(250)
        store.load()
        store.clear()
        assertTrue(store.state.value.items.isEmpty())
        assertEquals(0, store.state.value.totalCount)
        assertFalse(store.state.value.hasMore)
    }

    @Test fun seedDummyItems() = runTest {
        val store = store()
        store.load()
        store.seedDummyItems(250)
        assertEquals(250, store.state.value.totalCount)
        assertEquals(100, store.state.value.items.size)
        assertTrue(store.state.value.items.all { it.asin == null && it.imageUrl == null && it.title!!.startsWith("ダミー商品") })
    }
}
