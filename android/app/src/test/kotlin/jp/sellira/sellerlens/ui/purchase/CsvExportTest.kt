package jp.sellira.sellerlens.ui.purchase

import java.io.File
import java.time.ZoneId
import jp.sellira.sellerlens.models.PurchaseListCsv
import jp.sellira.sellerlens.models.PurchaseListItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CsvExportTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Tokyo")
    private val nowMs = 1_800_000_000_000L

    private fun items() = listOf(
        PurchaseListItem(id = "a", addedAt = 1L, asin = "B0TESTA", title = "試験,\"商品\"", memo = "1行目\n2行目"),
        PurchaseListItem(id = "b", addedAt = 2L, asin = "B0TESTB", title = "試験B"),
    )

    private fun write(cacheDir: File, list: List<PurchaseListItem> = items()): File? =
        runBlocking { CsvExport.write(cacheDir, list, nowMs, zone, Dispatchers.Unconfined) }

    @Test fun startsWithBomAndMatchesMakeCsv() {
        val file = write(tmp.newFolder("cache"))!!
        val bytes = file.readBytes()
        assertArrayEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), bytes.copyOfRange(0, 3))
        assertEquals(PurchaseListCsv.makeCsv(items(), zone), String(bytes, 3, bytes.size - 3, Charsets.UTF_8))
    }

    @Test fun fileNameFollowsCsvFileName() {
        val cache = tmp.newFolder("cache")
        val file = write(cache)!!
        assertEquals(PurchaseListCsv.fileName(nowMs), file.name)
        assertEquals(File(cache, "exports"), file.parentFile)
    }

    @Test fun oldFilesInExportsAreRemoved() {
        val cache = tmp.newFolder("cache")
        val exports = File(cache, "exports").also { it.mkdirs() }
        val old = File(exports, "古い.csv").also { it.writeText("old") }
        val file = write(cache)!!
        assertFalse(old.exists())
        assertTrue(file.exists())
        assertEquals(listOf(file.name), exports.list()!!.toList())
    }

    @Test fun returnsNullWhenExportsIsAFile() {
        val cache = tmp.newFolder("cache")
        File(cache, "exports").writeText("blocking file")
        assertNull(write(cache))
    }

    @Test fun emptyListStillWritesHeader() {
        val file = write(tmp.newFolder("cache"), emptyList())
        assertNotNull(file)
        val text = String(file!!.readBytes(), Charsets.UTF_8)
        assertTrue(text.startsWith(PurchaseListCsv.BOM + "仕入れ日,商品名,ASIN"))
        assertFalse(text.contains("\n"))
    }
}
