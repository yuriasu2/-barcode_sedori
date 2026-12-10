package jp.sellira.sellerlens.ui.link

import jp.sellira.sellerlens.testutil.resetMainForTest
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.fakes.RecordingSink
import jp.sellira.sellerlens.link.AmazonLinkCoordinator
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.testutil.GatedDispatcher
import jp.sellira.sellerlens.testutil.awaitIdle
import jp.sellira.sellerlens.testutil.shutdownForTest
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AmazonLinkViewModelTest {
    private lateinit var server: MockWebServer
    private lateinit var settings: SettingsStore
    private lateinit var api: ApiClient
    private lateinit var http: OkHttpClient
    private val gate = GatedDispatcher()
    private lateinit var link: AmazonLinkCoordinator

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.start()
        settings = SettingsStore(InMemoryKeyValueStore(), InMemorySecureStore(), isDebug = true, io = Dispatchers.Unconfined)
        settings.setServerURLString(server.url("/").toString())
        http = ApiClient.defaultHttpClient()
        api = ApiClient(settings, deviceId = "test-device", http = http)
        link = AmazonLinkCoordinator(settings, Analytics(RecordingSink()), { server.url("/").toString() }, true, { 0L })
    }

    @After
    fun tearDown() {
        // 順序: OkHttp を止めて終わりを待つ → 止めていた応答を放す → サーバーを止める → 最後に Main を戻す。
        http.shutdownForTest()
        gate.release()
        try {
            server.close()
        } catch (_: Exception) {
            // 停止済み
        }
        resetMainForTest()
    }

    private fun viewModel() = AmazonLinkViewModel(settings, api, link)

    private fun AmazonLinkViewModel.awaitResult(): ConnectionTestResult = runBlocking {
        withTimeout(10_000) { testResult.first { it != null }!! }
    }

    private fun json(body: String, code: Int = 200) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    @Test
    fun statusOfCombinesRelinkAndUsable() {
        assertEquals(AmazonLinkStatus.RELINK_NEEDED, AmazonLinkStatus.of(needsRelink = true, usable = true))
        assertEquals(AmazonLinkStatus.RELINK_NEEDED, AmazonLinkStatus.of(needsRelink = true, usable = false))
        assertEquals(AmazonLinkStatus.LINKED, AmazonLinkStatus.of(needsRelink = false, usable = true))
        assertEquals(AmazonLinkStatus.UNLINKED, AmazonLinkStatus.of(needsRelink = false, usable = false))
    }

    @Test
    fun connectionTestSuccess() {
        server.enqueue(json("""{"ok":true}"""))
        val vm = viewModel()
        vm.testConnection()
        val r = vm.awaitResult()
        assertEquals("接続成功", r.title)
        assertEquals("SP-APIに接続できました。", r.message)
        assertFalse(vm.isTesting.value)
    }

    @Test
    fun connectionTestFailureShowsServerMessage() {
        server.enqueue(json("""{"ok":false,"message":"m"}"""))
        val vm = viewModel()
        vm.testConnection()
        val r = vm.awaitResult()
        assertEquals("接続失敗", r.title)
        assertEquals("m", r.message)
    }

    @Test
    fun connectionTestFailureWithoutMessageUsesDefault() {
        server.enqueue(json("""{"ok":false}"""))
        val vm = viewModel()
        vm.testConnection()
        val r = vm.awaitResult()
        assertEquals("接続失敗", r.title)
        assertEquals("SP-APIへの接続に失敗しました。", r.message)
    }

    @Test
    fun connectionTestExceptionUsesErrorText() {
        server.enqueue(json("""{"error":"x"}""", code = 503))
        val vm = viewModel()
        vm.testConnection()
        val r = vm.awaitResult()
        assertEquals("接続失敗", r.title)
        assertEquals("サーバーエラーが発生しました(503)。時間を空けてお試しください。", r.message)
    }

    @Test
    fun secondCallWhileTestingIsIgnored() {
        server.dispatcher = gate
        gate.enqueue(json("""{"ok":true}"""), gated = true)
        gate.enqueue(json("""{"ok":true}"""))
        val vm = viewModel()
        vm.testConnection()
        gate.awaitArrival()
        assertTrue(vm.isTesting.value)
        vm.testConnection()
        gate.release()
        vm.awaitResult()
        assertEquals(1, server.requestCount)
        assertFalse(vm.isTesting.value)
    }

    @Test
    fun dismissTestResultClearsIt() {
        server.enqueue(json("""{"ok":true}"""))
        val vm = viewModel()
        vm.testConnection()
        vm.awaitResult()
        vm.dismissTestResult()
        assertNull(vm.testResult.value)
    }

    @Test
    fun unlinkChangesStatusToUnlinked() {
        runBlocking { settings.saveSpapiLink("Atzr|token", "A1SELLER") }
        val vm = viewModel()
        assertEquals(AmazonLinkStatus.LINKED, vm.status.value)
        vm.unlink()
        runBlocking { withTimeout(5_000) { vm.status.first { it == AmazonLinkStatus.UNLINKED } } }
        assertEquals(AmazonLinkStatus.UNLINKED, vm.status.value)
    }

    @Test
    fun unlinkWhileTestingCancelsTheTestAndItsResult() {
        runBlocking { settings.saveSpapiLink("Atzr|token", "A1SELLER") }
        server.dispatcher = gate
        gate.enqueue(json("""{"ok":true}"""), gated = true)
        val vm = viewModel()
        vm.testConnection()
        gate.awaitArrival()
        assertTrue(vm.isTesting.value)
        vm.unlink()
        gate.release()
        http.awaitIdle()
        assertNull(vm.testResult.value)
        assertFalse(vm.isTesting.value)
    }

    @Test
    fun loginUrlComesFromCoordinatorAndBrowserFailureSetsMessage() {
        val vm = viewModel()
        val url = vm.loginUrl()
        assertTrue(url!!.contains("/oauth/login?platform=android&pk="))
        vm.onBrowserFailed()
        assertEquals(jp.sellira.sellerlens.link.AmazonLinkMessages.START_FAILED, link.message.value)
    }

    @Test
    fun closingScreenWhileTestingDiscardsLateResult() {
        server.dispatcher = gate
        gate.enqueue(json("""{"ok":true}"""), gated = true)
        val vm = viewModel()
        vm.testConnection()
        gate.awaitArrival()
        assertTrue(vm.isTesting.value)
        vm.onScreenClosed()
        assertFalse(vm.isTesting.value)
        gate.release()
        http.awaitIdle()
        assertNull(vm.testResult.value)
        assertFalse(vm.isTesting.value)
    }

    @Test
    fun closingScreenClearsShownResult() {
        server.enqueue(json("""{"ok":true}"""))
        val vm = viewModel()
        vm.testConnection()
        vm.awaitResult()
        vm.onScreenClosed()
        assertNull(vm.testResult.value)
    }

    @Test
    fun connectionTestWorksAgainAfterClose() {
        server.dispatcher = gate
        gate.enqueue(json("""{"ok":true}"""), gated = true)
        gate.enqueue(json("""{"ok":false,"message":"second"}"""))
        val vm = viewModel()
        vm.testConnection()
        gate.awaitArrival() // 1回目の要求が出てから閉じる
        vm.onScreenClosed()
        vm.testConnection()
        val r = vm.awaitResult()
        assertEquals("second", r.message)
        assertEquals(2, server.requestCount)
    }
}
