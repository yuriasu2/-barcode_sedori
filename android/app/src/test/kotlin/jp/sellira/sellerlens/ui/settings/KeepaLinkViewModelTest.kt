package jp.sellira.sellerlens.ui.settings

import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.ui.link.ConnectionTestResult
import jp.sellira.sellerlens.ui.search.SearchErrorText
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class KeepaLinkViewModelTest {
    private lateinit var server: MockWebServer
    private lateinit var secure: InMemorySecureStore
    private lateinit var settings: SettingsStore
    private lateinit var api: ApiClient

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.start()
        secure = InMemorySecureStore()
        settings = SettingsStore(InMemoryKeyValueStore(), secure, isDebug = true, io = Dispatchers.Unconfined)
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

    private fun viewModel() = KeepaLinkViewModel(settings, api)

    private fun KeepaLinkViewModel.awaitResult(): ConnectionTestResult = runBlocking {
        withTimeout(10_000) { uiState.first { it.testResult != null }.testResult!! }
    }

    private fun json(body: String, code: Int = 200) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun delayed(body: String) =
        MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body(body).bodyDelay(500, TimeUnit.MILLISECONDS).build()

    @Test
    fun startsWithSavedKey() {
        runBlocking { settings.saveKeepaApiKey("saved-key") }
        val s = viewModel().uiState.value
        assertEquals("saved-key", s.input)
        assertTrue(s.hasSavedKey)
        assertFalse(s.isDirty)
    }

    @Test
    fun startsEmptyWithoutSavedKey() {
        val s = viewModel().uiState.value
        assertEquals("", s.input)
        assertFalse(s.hasSavedKey)
        assertFalse(s.isDirty)
    }

    @Test
    fun saveStoresTrimmedKey() {
        val vm = viewModel()
        vm.onInputChange(" k1 ")
        assertTrue(vm.uiState.value.isDirty)
        vm.save()
        assertEquals("k1", settings.keepaApiKey.value)
        val s = vm.uiState.value
        assertEquals("k1", s.input)
        assertTrue(s.savedNotice)
        assertNull(s.errorText)
        assertTrue(s.hasSavedKey)
        assertFalse(s.isDirty)
    }

    @Test
    fun saveRejectsIllegalCharacters() {
        val vm = viewModel()
        vm.onInputChange("キー")
        vm.save()
        assertEquals("APIキーに使えない文字が含まれています。", vm.uiState.value.errorText)
        assertFalse(vm.uiState.value.savedNotice)
        assertEquals("", settings.keepaApiKey.value)
    }

    @Test
    fun saveReportsStorageFailure() {
        secure.failWrites = true
        val vm = viewModel()
        vm.onInputChange("k1")
        vm.save()
        assertEquals("APIキーをこの端末に保存できませんでした。もう一度お試しください。", vm.uiState.value.errorText)
        assertEquals("", settings.keepaApiKey.value)
    }

    @Test
    fun saveWithEmptyInputDeletes() {
        runBlocking { settings.saveKeepaApiKey("saved-key") }
        val vm = viewModel()
        vm.onInputChange("")
        vm.save()
        assertEquals("", settings.keepaApiKey.value)
        assertFalse(vm.uiState.value.hasSavedKey)
        assertNull(vm.uiState.value.errorText)
    }

    @Test
    fun deleteClearsKeyAndInput() {
        runBlocking { settings.saveKeepaApiKey("saved-key") }
        val vm = viewModel()
        vm.delete()
        assertEquals("", settings.keepaApiKey.value)
        val s = vm.uiState.value
        assertEquals("", s.input)
        assertFalse(s.hasSavedKey)
        assertFalse(s.isDirty)
    }

    @Test
    fun editingClearsErrorAndNotice() {
        val vm = viewModel()
        vm.onInputChange("キー")
        vm.save()
        assertEquals("APIキーに使えない文字が含まれています。", vm.uiState.value.errorText)
        vm.onInputChange("k")
        assertNull(vm.uiState.value.errorText)
        vm.save()
        assertTrue(vm.uiState.value.savedNotice)
        vm.onInputChange("k2")
        assertFalse(vm.uiState.value.savedNotice)
    }

    @Test
    fun testConnectionWithTokensLeft() {
        server.enqueue(json("""{"ok":true,"tokensLeft":300}"""))
        val vm = viewModel()
        vm.testConnection()
        assertEquals(ConnectionTestResult("接続成功", "残トークン数: 300"), vm.awaitResult())
        assertFalse(vm.uiState.value.isTesting)
    }

    @Test
    fun testConnectionSuccessWithoutTokens() {
        server.enqueue(json("""{"ok":true}"""))
        val vm = viewModel()
        vm.testConnection()
        assertEquals(ConnectionTestResult("接続成功", "Keepaに接続できました。"), vm.awaitResult())
    }

    @Test
    fun testConnectionFailureShowsServerMessage() {
        server.enqueue(json("""{"ok":false,"message":"m"}"""))
        val vm = viewModel()
        vm.testConnection()
        assertEquals(ConnectionTestResult("接続失敗", "m"), vm.awaitResult())
    }

    @Test
    fun testConnectionFailureWithoutMessageUsesDefault() {
        server.enqueue(json("""{"ok":false}"""))
        val vm = viewModel()
        vm.testConnection()
        assertEquals(ConnectionTestResult("接続失敗", "Keepaへの接続に失敗しました。"), vm.awaitResult())
    }

    @Test
    fun testConnectionExceptionUsesErrorText() {
        server.enqueue(json("""{"error":"x"}""", code = 503))
        val vm = viewModel()
        vm.testConnection()
        val r = vm.awaitResult()
        assertEquals("接続失敗", r.title)
        assertEquals(SearchErrorText.message(jp.sellira.sellerlens.api.ApiError.Http(503, "")), r.message)
        assertEquals("サーバーエラーが発生しました(503)。時間を空けてお試しください。", r.message)
    }

    @Test
    fun secondCallWhileTestingIsIgnored() {
        server.enqueue(delayed("""{"ok":true}"""))
        server.enqueue(json("""{"ok":true}"""))
        val vm = viewModel()
        vm.testConnection()
        assertTrue(vm.uiState.value.isTesting)
        vm.testConnection()
        vm.awaitResult()
        assertEquals(1, server.requestCount)
        assertFalse(vm.uiState.value.isTesting)
    }

    @Test
    fun dismissTestResultClearsIt() {
        server.enqueue(json("""{"ok":true}"""))
        val vm = viewModel()
        vm.testConnection()
        vm.awaitResult()
        vm.dismissTestResult()
        assertNull(vm.uiState.value.testResult)
    }

    @Test
    fun closingScreenWhileTestingDiscardsLateResult() {
        server.enqueue(delayed("""{"ok":true}"""))
        val vm = viewModel()
        vm.testConnection()
        assertTrue(vm.uiState.value.isTesting)
        vm.onScreenClosed()
        assertFalse(vm.uiState.value.isTesting)
        Thread.sleep(1000)
        assertNull(vm.uiState.value.testResult)
        assertFalse(vm.uiState.value.isTesting)
    }

    @Test
    fun closingScreenClearsShownResultAndNotices() {
        server.enqueue(json("""{"ok":true}"""))
        val vm = viewModel()
        vm.testConnection()
        vm.awaitResult()
        vm.onScreenClosed()
        assertNull(vm.uiState.value.testResult)
        assertNull(vm.uiState.value.errorText)
        assertFalse(vm.uiState.value.savedNotice)
    }

    @Test
    fun closingScreenRevertsUnsavedInputToSavedKey() {
        runBlocking { settings.saveKeepaApiKey("saved-key") }
        val vm = viewModel()
        vm.onInputChange("typing-in-progress")
        assertTrue(vm.uiState.value.isDirty)
        vm.onScreenClosed()
        assertEquals("saved-key", vm.uiState.value.input)
        assertFalse(vm.uiState.value.isDirty)
    }

    @Test
    fun connectionTestWorksAgainAfterClose() {
        server.enqueue(delayed("""{"ok":true}"""))
        server.enqueue(json("""{"ok":false,"message":"second"}"""))
        val vm = viewModel()
        vm.testConnection()
        server.takeRequest(5, TimeUnit.SECONDS)
        vm.onScreenClosed()
        vm.testConnection()
        assertEquals("second", vm.awaitResult().message)
        assertEquals(2, server.requestCount)
    }
}
