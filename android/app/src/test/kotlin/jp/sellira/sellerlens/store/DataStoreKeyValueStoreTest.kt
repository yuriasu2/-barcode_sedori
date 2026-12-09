package jp.sellira.sellerlens.store

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreKeyValueStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it }

    private fun file() = File(tmp.root, "settings.preferences_pb")

    private fun dataStore(scope: CoroutineScope): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = scope,
            produceFile = { file() },
        )

    private fun open(): Pair<DataStoreKeyValueStore, CoroutineScope> {
        val scope = newScope()
        return DataStoreKeyValueStore(dataStore(scope), scope) to scope
    }

    @After fun tearDown() {
        // 書き込み中に TemporaryFolder が消されないよう、スコープの終了を待つ
        runBlocking {
            scopes.forEach {
                it.cancel()
                it.coroutineContext[Job]!!.join()
            }
        }
    }

    @Test fun valueIsReadableImmediatelyAfterPut() {
        val (s, _) = open()
        s.put("a", "x")
        assertEquals("x", s.getString("a"))
    }

    @Test fun typesRoundTrip() {
        val (s, _) = open()
        s.put("s", "text")
        s.put("b", true)
        s.put("i", 42)
        assertEquals("text", s.getString("s"))
        assertEquals(true, s.getBoolean("b"))
        assertEquals(42, s.getInt("i"))
    }

    @Test fun putNullDeletes() {
        val (s, _) = open()
        s.put("a", "x")
        s.put("a", null)
        assertNull(s.getString("a"))
        runBlocking { s.flush() }
        val (s2, _) = reopen(s)
        assertNull(s2.getString("a"))
    }

    @Test fun wrongTypeReadReturnsNull() {
        val (s, _) = open()
        s.put("a", "x")
        s.put("b", true)
        assertNull(s.getBoolean("a"))
        assertNull(s.getInt("a"))
        assertNull(s.getString("b"))
    }

    @Test fun unsupportedTypeThrows() {
        val (s, _) = open()
        assertThrows(IllegalArgumentException::class.java) { s.put("a", 1.5) }
        assertThrows(IllegalArgumentException::class.java) { s.put("a", listOf("x")) }
        assertNull(s.getString("a"))
    }

    @Test fun flushedValuesSurviveNewInstance() {
        val (s, _) = open()
        s.put("s", "text")
        s.put("b", true)
        s.put("i", 42)
        val (s2, _) = reopen(s)
        assertEquals("text", s2.getString("s"))
        assertEquals(true, s2.getBoolean("b"))
        assertEquals(42, s2.getInt("i"))
    }

    @Test fun rapidPutsLeaveLastValueOnDisk() {
        val (s, _) = open()
        repeat(100) { s.put("k", "v$it") }
        val (s2, _) = reopen(s)
        assertEquals("v99", s2.getString("k"))
    }

    @Test fun corruptFileStartsEmptyAndNextWriteReplacesIt() {
        file().writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9))
        val (s, _) = open()
        assertNull(s.getString("a"))
        s.put("a", "x")
        val (s2, _) = reopen(s)
        assertEquals("x", s2.getString("a"))
    }

    @Test fun retypedKeyReplacesValueOfOtherType() {
        val (s, _) = open()
        s.put("k", "text")
        s.put("k", true)
        val (s2, _) = reopen(s)
        assertEquals(true, s2.getBoolean("k"))
        assertNull(s2.getString("k"))
        s2.put("k", "again")
        val (s3, _) = reopen(s2)
        assertEquals("again", s3.getString("k"))
        assertNull(s3.getBoolean("k"))
    }

    @Test fun concurrentPutsToSameKeyLeaveMemoryAndDiskAgreeing() {
        val scope = newScope()
        val ds = dataStore(scope)
        val s = DataStoreKeyValueStore(ds, scope)
        val rounds = 200
        val threads = 8
        repeat(rounds) { round ->
            val start = CountDownLatch(1)
            val workers = (0 until threads).map { t ->
                thread {
                    start.await()
                    repeat(20) { i -> s.put("k$round", "t$t-$i") }
                }
            }
            start.countDown()
            workers.forEach { it.join() }
        }
        runBlocking { s.flush() }
        val disk = runBlocking { ds.data.first() }
        repeat(rounds) { round ->
            assertEquals("round $round", s.getString("k$round"), disk[stringPreferencesKey("k$round")])
        }
    }

    /** s の書き込みをすべてディスクへ流し、その DataStore を閉じてから、同じファイルを開き直す。 */
    private fun reopen(s: DataStoreKeyValueStore): Pair<DataStoreKeyValueStore, CoroutineScope> {
        runBlocking { s.flush() }
        runBlocking {
            scopes.forEach {
                it.cancel()
                it.coroutineContext[Job]!!.join()
            }
        }
        scopes.clear()
        return open()
    }
}
