package jp.sellira.sellerlens.ui.settings

import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.api.ApiError
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.store.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private lateinit var server: MockWebServer
    private lateinit var settings: SettingsStore
    private lateinit var api: ApiClient

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.start()
        settings = SettingsStore(InMemoryKeyValueStore(), InMemorySecureStore(), isDebug = true)
        settings.setServerURLString(server.url("/").toString())
        api = ApiClient(settings, deviceId = "test-device")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        try {
            server.close()
        } catch (_: Exception) {
            // 停止済み
        }
    }

    private fun viewModel() = SettingsViewModel(settings, api, isDebug = true)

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
        server.enqueue(MockResponse.Builder().code(200).body("ok").headersDelay(500, TimeUnit.MILLISECONDS).build())
        val vm = viewModel()
        vm.testConnection()
        assertEquals(SettingsViewModel.ConnectionState.Testing, vm.connectionState.value)
        assertNull(vm.connectionMessage.value)
        vm.testConnection()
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
    fun exposesIsDebug() {
        assertTrue(viewModel().isDebug)
        assertTrue(!SettingsViewModel(settings, api, isDebug = false).isDebug)
    }
}
