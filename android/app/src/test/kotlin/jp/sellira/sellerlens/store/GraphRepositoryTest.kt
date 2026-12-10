package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
    private var now = 1_000_000L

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

    private fun repo(cacheMax: Int = 500) = GraphRepository(api, archive, quota, { now }, cacheMax)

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
        now += GraphRepository.CACHE_TTL_MS - 1
        assertNotNull(repo.cached(asin))
        now += 2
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
}
