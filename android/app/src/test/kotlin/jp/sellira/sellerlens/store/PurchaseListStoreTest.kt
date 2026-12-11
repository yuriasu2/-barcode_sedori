package jp.sellira.sellerlens.store

import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.RecordingSink
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.PurchaseListItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PurchaseListStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Tokyo")
    private val prefs = InMemoryKeyValueStore()
    private val sink = RecordingSink()
    private lateinit var dir: File

    @Before fun setUp() {
        dir = File(tmp.root, "purchase_list")
    }

    private fun at(day: Int, hour: Int = 10): Long =
        ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun draft(id: String, asin: String = "B0$id", addedAt: Long = at(11)) =
        PurchaseListItem(id = id, addedAt = addedAt, asin = asin)

    private fun store(
        directory: File = dir,
        io: kotlinx.coroutines.CoroutineDispatcher = UnconfinedTestDispatcher(),
    ) = PurchaseListStore(directory, prefs, Analytics(sink), ReviewPromptController(prefs, "1.0"), io, zone)

    private fun PurchaseListStore.ids(): List<String> = items.value.map { it.id }

    @Test fun addInsertsAtTopAndPersists() = runTest {
        val s = store()
        s.load()
        assertEquals("a", s.add(draft("a"))?.id)
        s.add(draft("b"))
        assertEquals(listOf("b", "a"), s.ids())
        val reloaded = store()
        assertFalse(reloaded.isLoaded.value)
        reloaded.load()
        assertTrue(reloaded.isLoaded.value)
        assertEquals(listOf("b", "a"), reloaded.ids())
        assertEquals("B0b", reloaded.items.value[0].asin)
        assertEquals(2, reloaded.items.value[0].skuSequence)
    }

    @Test fun addAssignsDailySequence() = runTest {
        val s = store()
        s.load()
        val a = s.add(draft("a"))!!
        val b = s.add(draft("b"))!!
        val c = s.add(draft("c"))!!
        assertEquals(listOf(1, 2, 3), listOf(a, b, c).map { it.skuSequence })
        assertEquals(listOf("20261211", "20261211", "20261211"), listOf(a, b, c).map { it.skuSequenceDate })
        val next = s.add(draft("d", addedAt = at(12)))!!
        assertEquals(1, next.skuSequence)
        assertEquals("20261212", next.skuSequenceDate)
        assertEquals("20261212", prefs.getString("purchaseList.skuSeqLastDate"))
        assertEquals(1, prefs.getInt("purchaseList.skuSeqLastSequence"))
    }

    @Test fun sequenceSurvivesCounterLoss() = runTest {
        val s = store()
        s.load()
        s.add(draft("a"))
        s.add(draft("b"))
        prefs.put("purchaseList.skuSeqLastDate", null)
        prefs.put("purchaseList.skuSeqLastSequence", null)
        assertEquals(3, s.peekNextSequence(at(11)))
        assertEquals(3, s.add(draft("c"))!!.skuSequence)
    }

    @Test fun sequenceDoesNotReuseAfterRemove() = runTest {
        val s = store()
        s.load()
        s.add(draft("a"))
        s.add(draft("b"))
        s.add(draft("c"))
        assertTrue(s.remove(setOf("c")))
        assertEquals(4, s.add(draft("d"))!!.skuSequence)
        // カウンタが消えても、実データに残る最大(4)の次
        s.remove(setOf("d"))
        prefs.put("purchaseList.skuSeqLastDate", null)
        prefs.put("purchaseList.skuSeqLastSequence", null)
        assertEquals(3, s.peekNextSequence(at(11)))
    }

    @Test fun peekDoesNotAdvance() = runTest {
        val s = store()
        s.load()
        s.add(draft("a"))
        val first = s.peekNextSequence(at(11))
        assertEquals(2, first)
        assertEquals(first, s.peekNextSequence(at(11)))
        assertEquals(first, s.peekNextSequence(at(11)))
        assertEquals(first, s.add(draft("b"))!!.skuSequence)
        assertEquals(1, s.peekNextSequence(at(12)))
    }

    @Test fun addRecordsAnalyticsAndReviewOncePerItem() = runTest {
        val s = store()
        s.load()
        s.add(draft("a"))
        assertEquals(1, sink.events.count { it.first == "purchase_list_added" })
        assertEquals(1, prefs.getInt("review.purchaseAddCount"))
        assertEquals(3, s.addAll(listOf(draft("b"), draft("c"), draft("d"))))
        assertEquals(4, sink.events.count { it.first == "purchase_list_added" })
        assertEquals(4, prefs.getInt("review.purchaseAddCount"))
    }

    @Test fun addAllKeepsGivenOrderOnTop() = runTest {
        val s = store()
        s.load()
        s.add(draft("old"))
        assertEquals(3, s.addAll(listOf(draft("a"), draft("b"), draft("c"))))
        assertEquals(listOf("a", "b", "c", "old"), s.ids())
        assertEquals(listOf(2, 3, 4), s.items.value.take(3).map { it.skuSequence })
        assertEquals(0, s.addAll(emptyList()))
        assertEquals(listOf("a", "b", "c", "old"), store().also { it.load() }.ids())
    }

    @Test fun updateAndRemoveAndMarkListed() = runTest {
        val s = store()
        s.load()
        s.add(draft("a"))
        s.add(draft("b"))
        s.add(draft("c"))
        assertTrue(s.update("b") { it.copy(memo = "m", price = 900) })
        assertFalse(s.update("zzz") { it.copy(memo = "x") })
        assertEquals("m", s.items.value.first { it.id == "b" }.memo)
        assertNull(s.items.value.first { it.id == "a" }.memo)
        assertEquals(listOf("c", "b", "a"), s.ids())
        assertEquals(900, s.items.value.first { it.id == "b" }.price)

        assertTrue(s.updateCondition(setOf("a", "c"), ListingConditionType.USED_GOOD))
        assertEquals(ListingConditionType.USED_GOOD, s.items.value.first { it.id == "a" }.condition)
        assertEquals(ListingConditionType.USED_GOOD, s.items.value.first { it.id == "c" }.condition)
        assertNull(s.items.value.first { it.id == "b" }.condition)

        assertTrue(s.markListed("a", "SKU-1", 12345L))
        val a = s.items.value.first { it.id == "a" }
        assertTrue(a.isListed)
        assertEquals("SKU-1", a.listedSku)
        assertEquals(12345L, a.listedAt)
        assertFalse(s.markListed("zzz", "S", 1L))

        assertTrue(s.remove(setOf("a", "b")))
        assertEquals(listOf("c"), s.ids())

        val r = store()
        r.load()
        assertEquals(listOf("c"), r.ids())
        assertEquals(ListingConditionType.USED_GOOD, r.items.value[0].condition)
    }

    @Test fun containsIgnoresListedState() = runTest {
        val s = store()
        s.load()
        s.add(draft("a", asin = "B000000001"))
        assertTrue(s.contains("B000000001"))
        assertFalse(s.contains("B000000002"))
        s.markListed("a", "SKU", 1L)
        assertTrue(s.contains("B000000001"))
    }

    @Test fun saveFailureLeavesMemoryUntouched() = runTest {
        // 保存先のディレクトリと同じ名前のファイルを置いて、書き込めなくする。
        val blocked = File(tmp.root, "blocked").also { it.writeText("x") }
        val s = store(blocked)
        s.load()
        assertNull(s.add(draft("a")))
        assertTrue(s.items.value.isEmpty())
        assertNull(prefs.getString("purchaseList.skuSeqLastDate"))
        assertNull(prefs.getInt("purchaseList.skuSeqLastSequence"))
        assertEquals(1, s.peekNextSequence(at(11)))
        assertTrue(sink.events.isEmpty())
        assertNull(prefs.getInt("review.purchaseAddCount"))
        assertEquals(0, s.addAll(listOf(draft("b"), draft("c"))))
        assertTrue(s.items.value.isEmpty())
        assertTrue(sink.events.isEmpty())

        // 既にある項目の変更も、失敗したらメモリを変えない
        blocked.delete()
        assertNotNull(s.add(draft("ok")))
        blocked.deleteRecursively()
        blocked.writeText("x")
        assertFalse(s.update("ok") { it.copy(memo = "changed") })
        assertNull(s.items.value[0].memo)
        assertFalse(s.remove(setOf("ok")))
        assertFalse(s.markListed("ok", "S", 1L))
        assertEquals(listOf("ok"), s.ids())
    }

    @Test fun corruptFileIsMovedAsideNotOverwritten() = runTest {
        dir.mkdirs()
        File(dir, "items.json").writeText("{not json")
        val s = store()
        s.load()
        assertTrue(s.isLoaded.value)
        assertTrue(s.items.value.isEmpty())
        val corrupt = dir.listFiles().orEmpty().filter { it.name.startsWith("items.corrupt-") && it.name.endsWith(".json") }
        assertEquals(1, corrupt.size)
        assertEquals("{not json", corrupt[0].readText())
        assertFalse(File(dir, "items.json").exists())
        assertNotNull(s.add(draft("a")))
        assertTrue(File(dir, "items.json").exists())
        assertEquals("{not json", corrupt[0].readText())
        assertEquals(listOf("a"), store().also { it.load() }.ids())
    }

    @Test fun failedMoveAsideBlocksAllSaves() = runTest {
        dir.mkdirs()
        File(dir, "items.json").writeText("{not json")
        dir.setWritable(false)
        try {
            assumeFalse("この環境ではディレクトリを書き込み禁止にできない", dir.canWrite())
            val s = store()
            s.load()
            assertTrue(s.items.value.isEmpty())
            dir.setWritable(true)
            // 退避に失敗したので、書き込めるようになっても壊れたファイルは上書きしない
            assertNull(s.add(draft("a")))
            assertEquals("{not json", File(dir, "items.json").readText())
            assertTrue(s.items.value.isEmpty())
        } finally {
            dir.setWritable(true)
        }
    }

    @Test fun concurrentAddsGetDistinctSequences() = runTest {
        val s = store(io = StandardTestDispatcher(testScheduler))
        val loading = launch { s.load() }
        advanceUntilIdle()
        loading.join()
        val one = launch { s.add(draft("a")) }
        val two = launch { s.add(draft("b")) }
        advanceUntilIdle()
        one.join()
        two.join()
        assertEquals(2, s.items.value.size)
        assertEquals(setOf(1, 2), s.items.value.map { it.skuSequence }.toSet())
        val r = store()
        r.load()
        assertEquals(2, r.items.value.size)
        assertEquals(setOf(1, 2), r.items.value.map { it.skuSequence }.toSet())
    }

    @Test fun loadIsIdempotent() = runTest {
        val s = store()
        s.load()
        s.add(draft("a"))
        s.add(draft("b"))
        val r = store()
        r.load()
        r.load()
        assertEquals(2, r.items.value.size)
        s.load()
        assertEquals(2, s.items.value.size)
    }

    /** io の仕事を実行した直後に呼び出し側を取り消す(書き込みは済み、結果の受け取りだけが取り消しに当たる状況)。 */
    private class CancelAfterWriteDispatcher(private val delegate: kotlinx.coroutines.CoroutineDispatcher) :
        kotlinx.coroutines.CoroutineDispatcher() {
        var afterWrite: (() -> Unit)? = null

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            delegate.dispatch(context) {
                block.run()
                afterWrite?.also { afterWrite = null }?.invoke()
            }
        }
    }

    private fun diskIds(): List<String> = store().also { runBlockingLoad(it) }.ids()

    private fun runBlockingLoad(s: PurchaseListStore) = kotlinx.coroutines.runBlocking { s.load() }

    @Test fun cancelDuringAddKeepsMemoryDiskAndCounterConsistent() = runTest {
        val io = CancelAfterWriteDispatcher(StandardTestDispatcher(testScheduler))
        val s = store(io = io)
        launch { s.load() }
        advanceUntilIdle()
        val job = launch { s.add(draft("a")) }
        io.afterWrite = { job.cancel() }
        advanceUntilIdle()
        val memory = s.ids()
        assertEquals(listOf("a"), memory)
        assertEquals(memory, diskIds())
        assertEquals(if (memory.isEmpty()) null else 1, prefs.getInt("purchaseList.skuSeqLastSequence"))
        val next = launch { s.add(draft("b")) }
        advanceUntilIdle()
        next.join()
        assertEquals(memory.size + 1, s.items.value.size)
        assertEquals(s.items.value.size, s.items.value.map { it.skuSequence }.toSet().size)
        assertEquals(s.ids(), diskIds())
        assertTrue(s.ids().containsAll(memory))
    }

    @Test fun cancelDuringMarkListedKeepsListedMark() = runTest {
        val io = CancelAfterWriteDispatcher(StandardTestDispatcher(testScheduler))
        val s = store(io = io)
        launch { s.load() }
        advanceUntilIdle()
        launch { s.add(draft("a")) }
        advanceUntilIdle()
        val job = launch { s.markListed("a", "SKU-1", 99L) }
        io.afterWrite = { job.cancel() }
        advanceUntilIdle()
        val inMemory = s.items.value.first { it.id == "a" }.isListed
        val onDisk = store().also { runBlockingLoad(it) }.items.value.first { it.id == "a" }.isListed
        assertEquals(onDisk, inMemory)
        launch { s.add(draft("b")) }
        advanceUntilIdle()
        assertTrue(inMemory)
        assertTrue(s.items.value.first { it.id == "a" }.isListed)
        assertEquals(inMemory, store().also { runBlockingLoad(it) }.items.value.first { it.id == "a" }.isListed)
    }

    @Test fun unreadableFileThatIsNotJsonIsNeitherMovedNorOverwritten() = runTest {
        // items.json がディレクトリ: 読み取りは IOException になる(JSON の不正ではない)
        File(dir, "items.json").mkdirs()
        val s = store()
        s.load()
        assertTrue(s.items.value.isEmpty())
        assertTrue(dir.listFiles().orEmpty().none { it.name.startsWith("items.corrupt-") })
        assertTrue(File(dir, "items.json").isDirectory)
        assertNull(s.add(draft("a")))
        assertTrue(File(dir, "items.json").isDirectory)
        assertTrue(s.items.value.isEmpty())
    }

    @Test fun corruptFileSetsQuarantinedIssueAndPendingNotice() = runTest {
        dir.mkdirs()
        File(dir, "items.json").writeText("{not json")
        val s = store()
        assertNull(s.loadIssue.value)
        assertFalse(s.loadNoticePending.value)
        s.load()
        assertEquals(PurchaseListStore.LoadIssue.QUARANTINED, s.loadIssue.value)
        assertTrue(s.loadNoticePending.value)
        s.acknowledgeLoadNotice()
        assertFalse(s.loadNoticePending.value)
        assertEquals(PurchaseListStore.LoadIssue.QUARANTINED, s.loadIssue.value)
    }

    @Test fun unreadableFileSetsReadFailedIssue() = runTest {
        File(dir, "items.json").mkdirs()
        val s = store()
        s.load()
        assertEquals(PurchaseListStore.LoadIssue.READ_FAILED, s.loadIssue.value)
        assertTrue(s.loadNoticePending.value)
    }

    @Test fun healthyOrMissingFileHasNoLoadIssue() = runTest {
        val missing = store()
        missing.load()
        assertNull(missing.loadIssue.value)
        assertFalse(missing.loadNoticePending.value)
        missing.add(draft("a"))
        val reloaded = store()
        reloaded.load()
        assertNull(reloaded.loadIssue.value)
        assertFalse(reloaded.loadNoticePending.value)
    }

    @Test fun markListedClearsUnconfirmedSubmitSku() = runTest {
        val s = store()
        s.load()
        s.add(draft("a"))
        assertTrue(s.update("a") { it.copy(sku = "S-1", unconfirmedSubmitSku = "S-1") })
        assertEquals("S-1", s.items.value.first { it.id == "a" }.unconfirmedSubmitSku)
        assertTrue(s.markListed("a", "S-1", 5L))
        assertNull(s.items.value.first { it.id == "a" }.unconfirmedSubmitSku)
        assertNull(store().also { it.load() }.items.value.first { it.id == "a" }.unconfirmedSubmitSku)
    }

    @Test fun unconfirmedSubmitSkuSurvivesReloadAndOldJsonStillLoads() = runTest {
        val s = store()
        s.load()
        s.add(draft("a"))
        s.update("a") { it.copy(sku = "S-1", unconfirmedSubmitSku = "S-1") }
        assertEquals("S-1", store().also { it.load() }.items.value.single().unconfirmedSubmitSku)
        // 印の項目が無い古い形(キー自体が無い)
        val text = File(dir, "items.json").readText()
        assertTrue(text.contains("unconfirmedSubmitSku"))
        File(dir, "items.json").writeText(text.replace(Regex(",?\\s*\"unconfirmedSubmitSku\"\\s*:\\s*\"[^\"]*\""), ""))
        assertFalse(File(dir, "items.json").readText().contains("unconfirmedSubmitSku"))
        val old = store().also { it.load() }
        assertEquals(listOf("a"), old.ids())
        assertNull(old.items.value.single().unconfirmedSubmitSku)
    }
}
