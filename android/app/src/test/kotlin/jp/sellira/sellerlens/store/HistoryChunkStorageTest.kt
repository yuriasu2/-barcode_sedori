package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.ScanHistoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

class HistoryChunkStorageTest {
    @get:Rule val tmp = TemporaryFolder()

    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val dir get() = File(tmp.root, "scan_history")

    private fun storage(maxItems: Int = 5000) = HistoryChunkStorage(dir, maxItems, tokyo)

    private fun makeItem(index: Int, title: String = "商品 $index") = ScanHistoryItem(
        id = "id-$index",
        scannedAt = index * 1000L,
        scannedCode = "490000000%04d".format(index),
        codeType = CodeType.JAN,
        title = title,
        asin = "ASIN%06d".format(index),
        salesRank = index,
    )

    private fun HistoryChunkStorage.appendRange(range: IntRange) = range.forEach { append(makeItem(it)) }

    private fun HistoryChunkStorage.readAll(): List<ScanHistoryItem> {
        val result = mutableListOf<ScanHistoryItem>()
        var cursor: HistoryChunkStorage.Cursor? = null
        do {
            val page = loadPage(100, cursor)
            result += page.items
            cursor = page.nextCursor
        } while (cursor != null)
        return result
    }

    private fun chunkNames() = dir.list().orEmpty().filter { it.startsWith("chunk-") }.sorted()

    @Test fun chunksAndPages() {
        val s = storage()
        s.appendRange(0..249)
        assertEquals(listOf("chunk-00000001.json", "chunk-00000002.json", "chunk-00000003.json"), chunkNames())

        val first = s.loadPage(100)
        assertEquals(250, first.totalCount)
        assertEquals("id-249", first.items.first().id)
        assertNotNull(first.nextCursor)

        val pages = mutableListOf<HistoryChunkStorage.Page>()
        var cursor: HistoryChunkStorage.Cursor? = null
        do {
            val page = s.loadPage(100, cursor)
            pages += page
            cursor = page.nextCursor
        } while (cursor != null)
        val ids = pages.flatMap { p -> p.items.map { it.id } }
        assertEquals(250, ids.size)
        assertEquals(250, ids.toSet().size)
        assertEquals((249 downTo 0).map { "id-$it" }, ids)
        assertNull(pages.last().nextCursor)
    }

    @Test fun searchUpdateAndDeleteAcrossChunks() {
        val s = storage()
        (0..249).forEach { s.append(makeItem(it, if (it == 2) "old needle product" else "商品 $it")) }
        assertEquals(listOf("id-2"), s.search("NEEDLE").map { it.id })

        assertTrue(s.update("id-2") { it.copy(profitAlertTriggered = true) })
        assertEquals(listOf(true), s.search("needle").map { it.profitAlertTriggered })
        assertFalse(s.update("no-such-id") { it })

        s.remove(setOf("id-2", "id-249"))
        val page = s.loadPage(100)
        assertEquals(248, page.totalCount)
        assertEquals("id-248", page.items.first().id)
    }

    @Test fun maximumCountTrimsOldestRecords() {
        val s = storage()
        s.appendRange(0..5000)
        val page = s.loadPage(100)
        assertEquals(5000, page.totalCount)
        assertEquals("id-5000", page.items.first().id)
        val all = s.readAll()
        assertEquals(5000, all.size)
        assertEquals("id-1", all.last().id)
    }

    @Test fun searchMatchesCodeAndDate() {
        val at = ZonedDateTime.parse("2026-08-05T14:03:00+09:00").toInstant().toEpochMilli()
        val s = storage()
        s.append(
            ScanHistoryItem(
                id = "book", scannedAt = at, scannedCode = "4101092052", codeType = CodeType.ISBN,
                title = "テスト本", isbn13 = "9784101092058", asin = "B000ASIN00",
            ),
        )
        assertEquals(1, s.search("8/5").size)
        assertEquals(0, s.search("08/05").size)
        assertEquals(1, s.search("97841010").size)
        // 指示書の "41010920" は isbn13 にも含まれるため、scannedCode だけに含まれる文字列で確かめる
        assertEquals(0, s.search("4101092052").size)
        assertEquals(0, s.search("ASIN").size)
        assertEquals(listOf("book"), s.search("  ").map { it.id })
    }

    @Test fun blankSearchReturnsAllNewestFirst() {
        val s = storage()
        s.appendRange(0..150)
        val all = s.search("  ")
        assertEquals(151, all.size)
        assertEquals("id-150", all.first().id)
        assertEquals("id-0", all.last().id)
    }

    @Test fun brokenChunkIsSkipped() {
        storage().appendRange(0..249)
        File(dir, "chunk-00000002.json").writeText("{ broken")

        val s = storage()
        val first = s.loadPage(100)
        assertEquals(150, first.totalCount)
        val all = s.readAll()
        assertEquals(150, all.size)
        assertTrue(all.none { it.id in (100..199).map { i -> "id-$i" } })

        s.append(makeItem(250))
        assertEquals(1, s.search("商品 5").count { it.id == "id-5" })
        assertEquals("id-250", s.loadPage(100).items.first().id)
    }

    @Test fun removeDeletesEmptyChunkFile() {
        val s = storage()
        s.appendRange(0..149)
        s.remove((100..149).map { "id-$it" }.toSet())
        assertFalse(File(dir, "chunk-00000002.json").exists())

        s.append(makeItem(150))
        assertEquals(listOf("chunk-00000001.json", "chunk-00000002.json"), chunkNames())
    }

    @Test fun noTemporaryFilesRemain() {
        val s = storage()
        s.appendRange(0..120)
        assertTrue(dir.list().orEmpty().none { it.endsWith(".tmp") })
    }
}
