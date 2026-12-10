package jp.sellira.sellerlens.ui.settings

import jp.sellira.sellerlens.testutil.resetMainForTest
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.api.ApiError
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.testutil.GatedDispatcher
import jp.sellira.sellerlens.testutil.awaitIdle
import jp.sellira.sellerlens.testutil.shutdownForTest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.store.GraphArchive
import jp.sellira.sellerlens.store.GraphRepository
import jp.sellira.sellerlens.store.HistoryChunkStorage
import jp.sellira.sellerlens.store.ScanHistoryStore
import jp.sellira.sellerlens.store.ScanQuotaStore
import java.io.File
import java.time.ZoneId
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private lateinit var server: MockWebServer
    private lateinit var settings: SettingsStore
    private lateinit var api: ApiClient
    private val clients = mutableListOf<OkHttpClient>()
    private val gate = GatedDispatcher()

    private fun trackedHttp(): OkHttpClient = ApiClient.defaultHttpClient().also { clients += it }
    private lateinit var history: ScanHistoryStore
    private lateinit var graphArchive: GraphArchive
    private lateinit var graphs: GraphRepository

    @get:Rule val tmp = TemporaryFolder()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.start()
        settings = SettingsStore(InMemoryKeyValueStore(), InMemorySecureStore(), isDebug = true)
        settings.setServerURLString(server.url("/").toString())
        api = ApiClient(settings, deviceId = "test-device", http = trackedHttp())
        history = ScanHistoryStore(
            HistoryChunkStorage(File(tmp.root, "scan_history"), 5000, ZoneId.of("Asia/Tokyo")),
            UnconfinedTestDispatcher(),
        )
        graphArchive = GraphArchive(File(tmp.root, "graphs-v2"), io = UnconfinedTestDispatcher())
        graphs = GraphRepository(api, graphArchive, ScanQuotaStore(InMemoryKeyValueStore()))
    }

    @After
    fun tearDown() {
        // 順序: OkHttp を止めて終わりを待つ → サーバーを止める → 最後に Main を戻す。
        clients.forEach { it.shutdownForTest() }
        try {
            server.close()
        } catch (_: Exception) {
            // 停止済み
        }
        resetMainForTest()
    }

    private val quotaStore = ScanQuotaStore(InMemoryKeyValueStore())

    private fun viewModel(isDebug: Boolean = true, adminToken: String = "fake-admin") = SettingsViewModel(
        settings, api, history, graphArchive, graphs, quotaStore, adminToken, isDebug = isDebug,
    )

    /** 結果(Success / Failure)が出るまで待つ。ネットワークは実スレッドで動くので実時間で待つ。 */
    private fun SettingsViewModel.awaitResult(): SettingsViewModel.ConnectionState = runBlocking {
        withTimeout(10_000) {
            connectionState.first {
                it !is SettingsViewModel.ConnectionState.Idle && it !is SettingsViewModel.ConnectionState.Testing
            }
        }
    }

    @Test
    fun startsIdleWithNoMessage() {
        val vm = viewModel()
        assertEquals(SettingsViewModel.ConnectionState.Idle, vm.connectionState.value)
        assertNull(vm.connectionMessage.value)
    }

    @Test
    fun connectionTestReportsSuccess() {
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())
        val vm = viewModel()
        vm.testConnection()
        assertEquals(SettingsViewModel.ConnectionState.Success, vm.awaitResult())
        assertEquals("サーバーに接続できました。", vm.connectionMessage.value)
        assertEquals("/health", server.takeRequest(5, TimeUnit.SECONDS)!!.target)
    }

    @Test
    fun connectionTestReportsFailureMessage() {
        server.close()
        val expected = runBlocking {
            try {
                api.testConnection()
                null
            } catch (e: ApiError) {
                assertTrue(e is ApiError.Underlying)
                e.message
            }
        }
        assertTrue(!expected.isNullOrBlank())
        val vm = viewModel()
        vm.testConnection()
        assertEquals(SettingsViewModel.ConnectionState.Failure(expected!!), vm.awaitResult())
        assertEquals(expected, vm.connectionMessage.value)
    }

    @Test
    fun http500ReportsTheApiErrorHttpMessage() {
        server.enqueue(MockResponse.Builder().code(500).body("x").build())
        val vm = viewModel()
        vm.testConnection()
        val expected = ApiError.Http(500, "").message
        assertEquals(SettingsViewModel.ConnectionState.Failure(expected!!), vm.awaitResult())
        assertEquals(expected, vm.connectionMessage.value)
    }

    @Test
    fun secondTestWhileRunningIssuesOnlyOneRequest() {
        server.dispatcher = gate
        gate.enqueue(MockResponse.Builder().code(200).body("ok").build(), gated = true)
        val vm = viewModel()
        vm.testConnection()
        gate.awaitArrival()
        assertEquals(SettingsViewModel.ConnectionState.Testing, vm.connectionState.value)
        assertNull(vm.connectionMessage.value)
        vm.testConnection()
        gate.release()
        assertEquals(SettingsViewModel.ConnectionState.Success, vm.awaitResult())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun editingTheUrlResetsToIdle() {
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())
        val vm = viewModel()
        vm.testConnection()
        vm.awaitResult()
        vm.setServerURLString("http://10.0.2.2:8787")
        assertEquals(SettingsViewModel.ConnectionState.Idle, vm.connectionState.value)
        assertNull(vm.connectionMessage.value)
        assertEquals("http://10.0.2.2:8787", vm.serverURLString.value)
        assertEquals("http://10.0.2.2:8787", settings.serverURLString.value)
    }

    @Test
    fun editingTheUrlDuringTestingResetsToIdleAndStaysIdle() {
        val http = trackedHttp()
        api = ApiClient(settings, deviceId = "test-device", http = http)
        server.dispatcher = gate
        gate.enqueue(MockResponse.Builder().code(200).body("ok").build(), gated = true)
        val vm = viewModel()
        vm.testConnection()
        gate.awaitArrival()
        assertEquals(SettingsViewModel.ConnectionState.Testing, vm.connectionState.value)
        vm.setServerURLString("http://10.0.2.2:8787")
        assertEquals(SettingsViewModel.ConnectionState.Idle, vm.connectionState.value)
        gate.release()
        http.awaitIdle()
        assertEquals(SettingsViewModel.ConnectionState.Idle, vm.connectionState.value)
        assertNull(vm.connectionMessage.value)
    }

    @Test
    fun testAfterEditingDuringTestingReportsOnlyTheNewRequest() {
        val http = trackedHttp()
        api = ApiClient(settings, deviceId = "test-device", http = http)
        val second = MockWebServer()
        second.start()
        try {
            server.dispatcher = gate
            gate.enqueue(MockResponse.Builder().code(200).body("ok").build(), gated = true)
            second.enqueue(MockResponse.Builder().code(500).body("x").build())
            val vm = viewModel()
            vm.testConnection()
            gate.awaitArrival()
            vm.setServerURLString(second.url("/").toString())
            assertEquals(SettingsViewModel.ConnectionState.Idle, vm.connectionState.value)
            vm.testConnection()
            val expected = SettingsViewModel.ConnectionState.Failure(ApiError.Http(500, "").message!!)
            assertEquals(expected, vm.awaitResult())
            assertEquals(1, second.requestCount)
            // 古いリクエストの結果が後から上書きしない
            gate.release()
            http.awaitIdle()
            assertEquals(expected, vm.connectionState.value)
        } finally {
            second.close()
        }
    }

    @Test
    fun settingTheSameUrlDoesNotCancelARunningTest() {
        server.dispatcher = gate
        gate.enqueue(MockResponse.Builder().code(200).body("ok").build(), gated = true)
        val vm = viewModel()
        vm.testConnection()
        gate.awaitArrival()
        vm.setServerURLString(vm.serverURLString.value)
        assertEquals(SettingsViewModel.ConnectionState.Testing, vm.connectionState.value)
        gate.release()
        assertEquals(SettingsViewModel.ConnectionState.Success, vm.awaitResult())
    }

    @Test
    fun exposesIsDebug() {
        assertTrue(viewModel().isDebug)
        assertTrue(!viewModel(isDebug = false).isDebug)
    }

    private fun item(i: Int) = ScanHistoryItem(
        id = "id-$i", scannedAt = i * 1000L, scannedCode = "490000000%04d".format(i),
        codeType = CodeType.JAN, title = "商品 $i",
    )

    @Test
    fun clearHistoryRemovesHistoryGraphsAndMemoryCache() = runBlocking {
        (0 until 3).forEach { history.add(item(it)) }
        val fixture = checkNotNull(javaClass.getResourceAsStream("/fixtures/graph-data.json")).bufferedReader().use { it.readText() }
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(fixture).build())
        graphs.load("B000TEST01", true)
        assertEquals(3, history.state.value.items.size)
        assertTrue(graphArchive.hasData("B000TEST01"))

        viewModel().clearHistory()

        assertEquals(0, history.state.value.items.size)
        assertEquals(0, history.state.value.totalCount)
        assertTrue(!graphArchive.hasData("B000TEST01"))
        assertNull(graphs.cached("B000TEST01"))
    }

    @Test
    fun seedDummyHistoryDoesNothingWhenNotDebug() = runBlocking {
        viewModel(isDebug = false).seedDummyHistory()
        assertEquals(0, history.state.value.items.size)
    }

    /** 結果の文言が出るまで待つ(ネットワークは実スレッドで動く)。 */
    private fun SettingsViewModel.awaitQuotaResult(): String = runBlocking {
        withTimeout(10_000) { quotaResetResultText.first { it != null }!! }
    }

    @Test
    fun resetQuotaAppliesServerQuota() {
        server.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                .body("""{"ok":true,"quota":{"unitsRemaining":5}}""").build(),
        )
        val vm = viewModel()
        assertTrue(vm.canResetQuota)
        vm.resetQuota()
        assertEquals("リセットしました(残り5回)", vm.awaitQuotaResult())
        assertEquals(5, quotaStore.state.value.unitsRemaining)
        val r = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/admin/quota-reset", r.target)
        assertEquals("fake-admin", r.headers["X-Admin-Token"])
    }

    @Test
    fun resetQuotaFailureShowsGenericText() {
        server.enqueue(
            MockResponse.Builder().code(403).addHeader("Content-Type", "application/json")
                .body("""{"error":"forbidden"}""").build(),
        )
        val vm = viewModel(adminToken = "secret-token-value")
        vm.resetQuota()
        val text = vm.awaitQuotaResult()
        assertEquals("失敗しました", text)
        assertTrue(!text.contains("secret-token-value"))
    }

    @Test
    fun blankTokenDisablesReset() {
        val vm = viewModel(adminToken = "  ")
        assertTrue(!vm.canResetQuota)
        vm.resetQuota()
        assertEquals(0, server.requestCount)
        assertNull(vm.quotaResetResultText.value)
    }

    @Test
    fun resetQuotaDoesNothingWhenNotDebug() {
        val vm = viewModel(isDebug = false)
        vm.resetQuota()
        assertEquals(0, server.requestCount)
    }
}
