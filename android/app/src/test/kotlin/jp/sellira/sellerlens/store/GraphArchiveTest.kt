package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.api.apiJson
import jp.sellira.sellerlens.models.GraphData
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class GraphArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir get() = File(tmp.root, "graphs-v2")

    private fun archive(maxFiles: Int = 5000, pruneSlack: Int = 200) =
        GraphArchive(dir, maxFiles, pruneSlack, UnconfinedTestDispatcher())

    private fun sample(): GraphData {
        val text = checkNotNull(javaClass.getResourceAsStream("/fixtures/graph-data.json")) { "fixture が無い" }
            .bufferedReader().use { it.readText() }
        return apiJson.decodeFromString(GraphData.serializer(), text)
    }

    private fun files() = dir.listFiles()?.map { it.name }?.sorted().orEmpty()

    @Test fun storeNotifiesAsin() = runTest(UnconfinedTestDispatcher()) {
        val archive = archive()
        val data = sample()
        val received = mutableListOf<String>()
        val job = launch { archive.stored.collect { received += it } }
        archive.store(data, "B000TEST01")
        job.cancel()
        assertEquals(listOf("B000TEST01"), received)
        assertTrue(archive.hasData("B000TEST01"))
        assertEquals(data, archive.saved("B000TEST01")?.data)
    }

    @Test fun savedReturnsFileModifiedTime() = runTest(UnconfinedTestDispatcher()) {
        val archive = archive()
        archive.store(sample(), "B000TEST01")
        assertTrue(File(dir, "B000TEST01.json").setLastModified(1_700_000_000_000L))
        assertEquals(1_700_000_000_000L, archive.saved("B000TEST01")?.storedAt)
    }

    @Test fun rejectsUnsafeAsin() = runTest(UnconfinedTestDispatcher()) {
        val archive = archive()
        val data = sample()
        val received = mutableListOf<String>()
        val job = launch { archive.stored.collect { received += it } }
        listOf("", "../x", "a.b", "a/b").forEach { archive.store(data, it) }
        job.cancel()
        assertTrue(received.isEmpty())
        assertTrue(files().isEmpty())
        assertNull(archive.saved("../x"))
        assertFalse(archive.hasData("../x"))
    }

    @Test fun corruptFileIsDeleted() = runTest(UnconfinedTestDispatcher()) {
        dir.mkdirs()
        val broken = File(dir, "B000BROKEN.json").apply { writeText("{ broken") }
        val archive = archive()
        archive.store(sample(), "B000GOOD01")
        assertNull(archive.saved("B000BROKEN"))
        assertFalse(broken.exists())
        assertFalse(archive.hasData("B000BROKEN"))
        assertNotNullData(archive.saved("B000GOOD01")?.data)
    }

    private fun assertNotNullData(data: GraphData?) = assertTrue(data != null)

    @Test fun yearlyRank() = runTest(UnconfinedTestDispatcher()) {
        val archive = archive()
        val t0 = 1_800_000_000.0
        val day = 86_400.0
        val base = sample()
        val data = base.copy(
            series = base.series.copy(
                rank = listOf(
                    listOf(t0 - 400 * day, 100.0),
                    listOf(t0 - 300 * day, 200.0),
                    listOf(t0 - 1 * day, 300.0),
                ),
            ),
        )
        archive.store(data, "B000RANK01")
        assertEquals(
            listOf(listOf(t0 - 300 * day, 200.0), listOf(t0 - 1 * day, 300.0)),
            archive.yearlyRank("B000RANK01", t0),
        )
        assertNull(archive.yearlyRank("B000NONE01", t0))
    }

    @Test fun prunesOldestBeyondSlack() = runTest(UnconfinedTestDispatcher()) {
        val archive = archive(maxFiles = 5, pruneSlack = 2)
        val data = sample()
        repeat(7) { i ->
            archive.store(data, "A$i")
            File(dir, "A$i.json").setLastModified(1_700_000_000_000L + i * 1000L)
        }
        assertEquals(7, files().size)
        archive.store(data, "A7")
        assertEquals(listOf("A3.json", "A4.json", "A5.json", "A6.json", "A7.json"), files())
        assertFalse(archive.hasData("A0"))
        assertTrue(archive.hasData("A7"))
    }

    @Test fun removeAll() = runTest(UnconfinedTestDispatcher()) {
        val archive = archive()
        archive.store(sample(), "B000TEST01")
        archive.removeAll()
        assertTrue(files().isEmpty())
        assertFalse(archive.hasData("B000TEST01"))
    }
}
