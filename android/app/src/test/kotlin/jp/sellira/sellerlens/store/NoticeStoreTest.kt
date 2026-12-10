package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.models.NoticeLevel
import jp.sellira.sellerlens.models.ServerNotice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class NoticeStoreTest {
    private lateinit var server: MockWebServer
    private lateinit var api: ApiClient
    private lateinit var prefs: InMemoryKeyValueStore
    private lateinit var scope: CoroutineScope

    private val noticeBody =
        """{"notice":{"id":"n1","title":"t","body":"b","url":null,"level":"warning"}}"""

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val settings = SettingsStore(InMemoryKeyValueStore(), InMemorySecureStore(), isDebug = true)
        settings.setServerURLString(server.url("/").toString())
        api = ApiClient(settings, deviceId = "test-device")
        prefs = InMemoryKeyValueStore()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
        try {
            server.close()
        } catch (_: Exception) {
            // 停止のテストで閉じ済み
        }
    }

    private fun enqueue(body: String, code: Int = 200) {
        server.enqueue(MockResponse.Builder().code(code).body(body).build())
    }

    private fun store(
        delayMillis: Long = 0,
        onNoticeFetched: () -> Unit = {},
        presentationDelay: suspend (Long) -> Unit = {},
    ) = NoticeStore(api, prefs, scope, delayMillis, presentationDelay, onNoticeFetched)

    /** 取得と判定が終わるまで待つ(pending が null のままであることの確認用。時間の経過に頼らない)。 */
    private fun awaitFetch(store: NoticeStore) {
        runBlocking { withTimeout(5_000) { checkNotNull(store.fetchJob).join() } }
    }

    private fun awaitPending(store: NoticeStore): ServerNotice =
        runBlocking { withTimeout(30_000) { store.pending.first { it != null }!! } }

    @Test
    fun showsNewNotice() {
        enqueue(noticeBody)
        val store = store()
        store.start()
        assertEquals("n1", awaitPending(store).id)
    }

    @Test
    fun sameIdIsNotShownAgain() {
        enqueue(noticeBody)
        val first = store()
        first.start()
        awaitPending(first)
        first.markShown()
        assertNull(first.pending.value)
        assertEquals("n1", prefs.getString("notice.lastShownId"))

        enqueue(noticeBody)
        val second = store()
        second.start()
        awaitFetch(second)
        assertNull(second.pending.value)
        assertEquals(2, server.requestCount) // 既読でも取得はする
    }

    @Test
    fun noNotice() {
        enqueue("""{"notice":null}""")
        val store = store()
        store.start()
        awaitFetch(store)
        assertNull(store.pending.value)
    }

    @Test
    fun fetchFailureIsSilent() {
        enqueue("{}", code = 500)
        val failed = store()
        failed.start()
        awaitFetch(failed)
        assertNull(failed.pending.value)

        server.close()
        val down = store()
        down.start()
        awaitFetch(down)
        assertNull(down.pending.value)
    }

    @Test
    fun startTwiceFetchesOnce() {
        enqueue(noticeBody)
        val store = store()
        store.start()
        store.start()
        awaitPending(store)
        store.start()
        assertEquals(1, server.requestCount)
    }

    @Test
    fun displayIsDelayed() {
        enqueue(noticeBody)
        val requested = CompletableDeferred<Long>()
        val gate = CompletableDeferred<Unit>()
        val store = store(delayMillis = 300) { millis ->
            requested.complete(millis)
            gate.await()
        }
        store.start()
        runBlocking {
            // 応答を受けて表示待ちに入った時点では、まだ出さない
            assertEquals(300L, withTimeout(30_000) { requested.await() })
            assertNull(store.pending.value)
            gate.complete(Unit)
            assertEquals("n1", withTimeout(30_000) { store.pending.first { it != null }!!.id })
        }
    }

    @Test
    fun levelFromString() {
        assertEquals(NoticeLevel.WARNING, NoticeLevel.from("warning"))
        assertEquals(NoticeLevel.INFO, NoticeLevel.from("info"))
        assertEquals(NoticeLevel.INFO, NoticeLevel.from(null))
        assertEquals(NoticeLevel.INFO, NoticeLevel.from("x"))
    }

    @Test
    fun noticeFetchCallsBack() {
        var calls = 0
        enqueue(noticeBody)
        val fresh = store(onNoticeFetched = { calls++ })
        fresh.start()
        awaitPending(fresh)
        assertEquals(1, calls)
        fresh.markShown()

        // 既読の id・告知なし・取得失敗では呼ばない
        enqueue(noticeBody)
        val seen = store(onNoticeFetched = { calls++ })
        seen.start()
        awaitFetch(seen)
        enqueue("""{"notice":null}""")
        val none = store(onNoticeFetched = { calls++ })
        none.start()
        awaitFetch(none)
        enqueue("{}", code = 500)
        val failed = store(onNoticeFetched = { calls++ })
        failed.start()
        awaitFetch(failed)
        assertEquals(1, calls)
    }

    @Test
    fun noticeFetchCallsBackBeforePresentationDelay() {
        var calls = 0
        enqueue(noticeBody)
        val gate = CompletableDeferred<Unit>()
        val store = store(presentationDelay = { gate.await() }, onNoticeFetched = { calls++ })
        store.start()
        runBlocking { withTimeout(5_000) { while (calls == 0) kotlinx.coroutines.delay(5) } }
        assertNull(store.pending.value)
        gate.complete(Unit)
    }
}
