package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.api.apiJson
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.models.GraphData
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class GraphRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var api: ApiClient
    private lateinit var archive: GraphArchive
    private lateinit var quota: ScanQuotaStore
    // 保存ファイルの更新日時と比べるので実際の時刻に寄せる(秒に丸めて、ファイル側の精度に左右されないようにする)。
    private var now = System.currentTimeMillis() / 1000 * 1000

    private val hour = 3_600_000L

    private val asin = "B000TEST01"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val settings = SettingsStore(InMemoryKeyValueStore(), InMemorySecureStore(), isDebug = true)
        settings.setServerURLString(server.url("/").toString())
        api = ApiClient(settings, deviceId = "test-device")
        archive = GraphArchive(File(tmp.root, "graphs-v2"), io = UnconfinedTestDispatcher())
        quota = ScanQuotaStore(InMemoryKeyValueStore())
    }

    @After
    fun tearDown() {
        try {
            server.close()
        } catch (_: Exception) {
            // 停止済み
        }
    }

    private fun repo(
        cacheMax: Int = 500,
        fetchDelayMs: (Boolean) -> Long = { 0L },
        pause: suspend (Long) -> Unit = {},
    ) = GraphRepository(api, archive, quota, { now }, cacheMax, fetchDelayMs, pause)

    private fun graphJson(units: Int = 3): String {
        val text = checkNotNull(javaClass.getResourceAsStream("/fixtures/graph-data.json")) { "fixture が無い" }
            .bufferedReader().use { it.readText() }
        return text.replace("\"unitsRemaining\": 1", "\"unitsRemaining\": $units")
    }

    private fun enqueueGraph(units: Int = 3) {
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(graphJson(units)).build())
    }

    private fun enqueueError(code: Int, body: String) {
        server.enqueue(MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build())
    }

    @Test fun remoteSuccess() = runTest {
        enqueueGraph()
        val repo = repo()
        assertTrue(repo.load(asin, true) is GraphRepository.Result.Loaded)
        assertTrue(archive.hasData(asin))
        assertEquals(3, quota.state.value.unitsRemaining)
        assertNotNull(repo.cached(asin))
    }

    @Test fun memoryHitSkipsNetwork() = runTest {
        enqueueGraph()
        val repo = repo()
        repo.load(asin, true)
        assertTrue(repo.load(asin, true) is GraphRepository.Result.Loaded)
        assertEquals(1, server.requestCount)
    }

    @Test fun archiveHitSkipsNetwork() = runTest {
        enqueueGraph()
        repo().load(asin, true)
        stampArchive(age = 0)
        val fresh = repo()
        assertTrue(fresh.hasLocal(asin))
        assertTrue(fresh.load(asin, true) is GraphRepository.Result.Loaded)
        assertNotNull(fresh.cached(asin))
        assertEquals(1, server.requestCount)
    }

    @Test fun noRemoteFetch() = runTest {
        val repo = repo()
        assertEquals(GraphRepository.Result.Failed(null), repo.load("B000NONE01", false))
        assertEquals(0, server.requestCount)
    }

    @Test fun quotaExceeded() = runTest {
        enqueueError(429, """{"error":"quota_exceeded","quota":{"unitsRemaining":0}}""")
        assertEquals(GraphRepository.Result.QuotaExceeded, repo().load(asin, true))
        assertEquals(0, quota.state.value.unitsRemaining)
    }

    @Test fun keepaBusy() = runTest {
        enqueueError(429, """{"error":"keepa_busy","message":"混雑中"}""")
        assertEquals(GraphRepository.Result.Failed("混雑中"), repo().load(asin, true))
        enqueueError(429, """{"error":"keepa_busy"}""")
        assertEquals(
            GraphRepository.Result.Failed("混み合っているので時間を空けてお試しください。"),
            repo().load(asin, true),
        )
    }

    @Test fun otherFailure() = runTest {
        enqueueError(500, "oops")
        assertEquals(GraphRepository.Result.Failed(null), repo().load(asin, true))
        server.close()
        assertEquals(GraphRepository.Result.Failed(null), repo().load(asin, true))
    }

    @Test fun cacheExpires() = runTest {
        enqueueGraph()
        val repo = repo()
        repo.load(asin, true)
        assertEquals(24 * hour, GraphRepository.CACHE_TTL_MS)
        now += GraphRepository.CACHE_TTL_MS - 1
        assertNotNull(repo.cached(asin))
        now += 1
        assertNull(repo.cached(asin))
    }

    @Test fun memoryExpiresWhenClockGoesBack() = runTest {
        enqueueGraph()
        val repo = repo()
        repo.load(asin, true)
        now -= 1
        assertNull(repo.cached(asin))
    }

    @Test fun cacheEvictsLeastRecentlyUsed() = runTest {
        val repo = repo(cacheMax = 2)
        repeat(3) { enqueueGraph() }
        repo.load("A", true)
        repo.load("B", true)
        assertNotNull(repo.cached("A"))
        repo.load("C", true)
        assertNull(repo.cached("B"))
        assertNotNull(repo.cached("A"))
        assertNotNull(repo.cached("C"))
    }

    @Test fun waitsBeforeFetchWhenDelayIsSet() = runTest {
        enqueueGraph()
        val pauses = mutableListOf<Long>()
        val repo = repo(fetchDelayMs = { 7000 }, pause = { pauses += it })
        assertTrue(repo.load(asin, true) is GraphRepository.Result.Loaded)
        assertEquals(listOf(7000L), pauses)
        assertEquals(1, server.requestCount)
    }

    @Test fun passesIsRetryToFetchDelay() = runTest {
        val seen = mutableListOf<Boolean>()
        val repo = repo(fetchDelayMs = { seen += it; 0 })
        enqueueError(500, "oops")
        repo.load(asin, true)
        enqueueGraph()
        repo.load(asin, true, isRetry = true)
        assertEquals(listOf(false, true), seen)
    }

    @Test fun doesNotWaitWhenDelayIsZero() = runTest {
        enqueueGraph()
        val pauses = mutableListOf<Long>()
        val repo = repo(fetchDelayMs = { 0 }, pause = { pauses += it })
        repo.load(asin, true)
        assertTrue(pauses.isEmpty())
    }

    @Test fun doesNotWaitWhenInMemoryOrArchived() = runTest {
        enqueueGraph()
        val pauses = mutableListOf<Long>()
        val first = repo(fetchDelayMs = { 7000 }, pause = { pauses += it })
        first.load(asin, true)
        pauses.clear()
        first.load(asin, true) // メモリ
        stampArchive(age = 0)
        // 保存ファイルだけにある(新しいリポジトリ)
        val second = repo(fetchDelayMs = { 7000 }, pause = { pauses += it })
        assertTrue(second.load(asin, true) is GraphRepository.Result.Loaded)
        assertTrue(pauses.isEmpty())
        assertEquals(1, server.requestCount)
    }

    @Test fun cancelDuringWaitDoesNotFetch() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val repo = repo(fetchDelayMs = { 7000 }, pause = { entered.complete(Unit); gate.await() })
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { repo.load(asin, true) }
        entered.await()
        job.cancel()
        job.join()
        assertEquals(0, server.requestCount)
    }

    private fun stampArchive(age: Long) {
        assertTrue(File(tmp.root, "graphs-v2/$asin.json").setLastModified(now - age))
    }

    /** [age] ミリ秒前に受け取ったことにした保存ファイルを作る。残量 9 が「保存してあった分」の目印。 */
    private suspend fun seedArchive(age: Long) {
        archive.store(apiJson.decodeFromString(GraphData.serializer(), graphJson(units = 9)), asin)
        stampArchive(age)
    }

    private fun unitsOf(result: GraphRepository.Result) =
        (result as GraphRepository.Result.Loaded).data.quota?.unitsRemaining

    @Test fun archiveJustUnderTtlSkipsNetwork() = runTest {
        seedArchive(age = GraphRepository.CACHE_TTL_MS - 1000)
        assertEquals(9, unitsOf(repo().load(asin, true)))
        assertEquals(0, server.requestCount)
    }

    @Test fun expiredArchiveIsFetchedAgain() = runTest {
        seedArchive(age = 24 * hour)
        enqueueGraph(units = 3)
        val repo = repo()
        assertEquals(3, unitsOf(repo.load(asin, true)))
        assertEquals(1, server.requestCount)
        assertEquals(3, repo.cached(asin)?.quota?.unitsRemaining)
        // 保存ファイルも新しくなっている
        stampArchive(age = 0)
        assertEquals(3, unitsOf(repo().load(asin, true)))
        assertEquals(1, server.requestCount)
    }

    @Test fun ttlIsNotCountedTwice() = runTest {
        seedArchive(age = 23 * hour)
        val repo = repo()
        assertEquals(9, unitsOf(repo.load(asin, true)))
        assertEquals(0, server.requestCount)
        now += 2 * hour
        enqueueGraph(units = 3)
        assertEquals(3, unitsOf(repo.load(asin, true)))
        assertEquals(1, server.requestCount)
    }

    @Test fun localOnlyReturnsOldArchive() = runTest {
        seedArchive(age = 400 * 24 * hour)
        val repo = repo()
        assertTrue(repo.hasLocal(asin))
        assertEquals(9, unitsOf(repo.load(asin, false)))
        assertEquals(9, unitsOf(repo.load(asin, false)))
        assertEquals(0, server.requestCount)
    }

    @Test fun expiredArchiveIsUsedWhenQuotaExceeded() = runTest {
        seedArchive(age = 25 * hour)
        enqueueError(429, """{"error":"quota_exceeded","quota":{"unitsRemaining":0}}""")
        assertEquals(9, unitsOf(repo().load(asin, true)))
        assertEquals(1, server.requestCount)
        assertEquals(0, quota.state.value.unitsRemaining)
    }

    @Test fun expiredArchiveIsUsedWhenKeepaBusy() = runTest {
        seedArchive(age = 25 * hour)
        enqueueError(429, """{"error":"keepa_busy","message":"混雑中"}""")
        assertEquals(9, unitsOf(repo().load(asin, true)))
        assertEquals(1, server.requestCount)
    }

    @Test fun expiredArchiveIsUsedOnServerErrorAndRetriedNextTime() = runTest {
        seedArchive(age = 25 * hour)
        val repo = repo()
        enqueueError(500, "oops")
        assertEquals(9, unitsOf(repo.load(asin, true)))
        enqueueGraph(units = 3)
        assertEquals(3, unitsOf(repo.load(asin, true)))
        assertEquals(2, server.requestCount)
    }

    @Test fun cancelDuringWaitDoesNotReturnExpiredArchive() = runTest {
        seedArchive(age = 25 * hour)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val repo = repo(fetchDelayMs = { 7000 }, pause = { entered.complete(Unit); gate.await() })
        var result: GraphRepository.Result? = null
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { result = repo.load(asin, true) }
        entered.await()
        job.cancel()
        job.join()
        assertNull(result)
        assertEquals(0, server.requestCount)
    }

    @Test fun archiveFromTheFutureIsFetchedAgain() = runTest {
        seedArchive(age = -hour)
        enqueueGraph(units = 3)
        assertEquals(3, unitsOf(repo().load(asin, true)))
        assertEquals(1, server.requestCount)
    }
}
