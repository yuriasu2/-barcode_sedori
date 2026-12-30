package jp.sellira.sellerlens.ui.search

import jp.sellira.sellerlens.testutil.resetMainForTest
import jp.sellira.sellerlens.ads.RewardedResult
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.billing.PurchaseHost
import jp.sellira.sellerlens.fakes.FakeRewardedAds
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.fakes.RecordingSink
import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.ProfitAlertSettings
import jp.sellira.sellerlens.models.QuotaInfo
import jp.sellira.sellerlens.store.BusyGuidance
import jp.sellira.sellerlens.store.EntitlementStore
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.testutil.awaitIdle
import jp.sellira.sellerlens.testutil.drainBackgroundDispatchers
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import jp.sellira.sellerlens.store.PaywallController
import jp.sellira.sellerlens.store.HistoryChunkStorage
import jp.sellira.sellerlens.store.ScanHistoryStore
import jp.sellira.sellerlens.store.ReviewPromptController
import jp.sellira.sellerlens.store.ScanQuotaStore
import jp.sellira.sellerlens.store.SearchCooldownStore
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.testutil.GatedDispatcher
import jp.sellira.sellerlens.testutil.shutdownForTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var settings: SettingsStore
    private lateinit var api: ApiClient
    private lateinit var history: ScanHistoryStore
    private lateinit var quota: ScanQuotaStore
    private lateinit var cooldown: SearchCooldownStore
    private val entitlements = EntitlementStore()
    private var nowMs = 1_000_000L
    private var today = "2026-12-10"
    private val sink = RecordingSink()
    private val reviewPrefs = InMemoryKeyValueStore()
    private lateinit var review: ReviewPromptController
    private lateinit var paywall: PaywallController
    private lateinit var vm: SearchViewModel
    /** 端末にグラフがある ASIN(GraphRepository.hasLocal の代わり)。 */
    private val localGraphs = mutableSetOf<String>()
    private val rewarded = FakeRewardedAds()
    private val navigation = jp.sellira.sellerlens.store.AppNavigation()
    private val listingSettings = ListingSettingsStore(InMemoryKeyValueStore())
    private val rewardedUnit = MutableStateFlow(true)
    private var grantClock = 0L
    private val haptics = mutableListOf<Unit>()
    /** 利益アラートの振動の件数(OkHttp のスレッドから数えるので、スレッド間で安全な StateFlow にする)。 */
    private val alertHaptics = MutableStateFlow(0)
    private lateinit var hapticScope: CoroutineScope
    private lateinit var http: okhttp3.OkHttpClient

    private val okBody = """{"codeType":"jan","asin":"B000000001","title":"x","quota":{"unitsRemaining":99}}"""

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.start()
        settings = SettingsStore(InMemoryKeyValueStore(), InMemorySecureStore(), isDebug = true, io = UnconfinedTestDispatcher())
        settings.setServerURLString(server.url("/").toString())
        http = ApiClient.defaultHttpClient()
        api = ApiClient(settings, deviceId = "test-device", http = http)
        history = ScanHistoryStore(
            HistoryChunkStorage(File(tmp.root, "scan_history"), 5000, ZoneId.of("Asia/Tokyo")),
            UnconfinedTestDispatcher(),
        )
        quota = ScanQuotaStore(InMemoryKeyValueStore(), today = { today })
        cooldown = SearchCooldownStore(nowMillis = { nowMs })
        reviewPrefs.put("review.searchCount", 10)
        reviewPrefs.put("review.activeDayCount", 2)
        review = newReview()
        paywall = PaywallController(Analytics(sink), review)
        vm = newVm(rewarded, rewardedUnit)
        hapticScope = CoroutineScope(Job() + Dispatchers.Main)
        hapticScope.launch { vm.hapticEvents.collect { haptics += it } }
        hapticScope.launch { vm.alertHapticEvents.collect { alertHaptics.value += 1 } }
    }

    @After
    fun tearDown() {
        hapticScope.coroutineContext[Job]?.cancel()
        // 順序: OkHttp を止めて終わりを待つ → サーバーを止める → 最後に Main を戻す。
        http.shutdownForTest()
        try {
            server.close()
        } catch (_: Exception) {
            // 停止済み
        }
        resetMainForTest()
    }

    private fun newVm(
        ads: FakeRewardedAds,
        unit: MutableStateFlow<Boolean>,
        adsAllowed: MutableStateFlow<Boolean> = MutableStateFlow(true),
    ) = SearchViewModel(
        api, history, quota, cooldown, entitlements, settings, Analytics(sink), review, paywall,
        rewardedAds = ads,
        rewardedUnitAvailable = unit,
        adsAllowed = adsAllowed,
        // 待ち時間は実時間を待たず、疑似の時計を進める。
        adGrantNowMs = { grantClock },
        adGrantPause = { grantClock += it },
        hasLocalGraph = { it in localGraphs },
        navigation = navigation,
        listingSettings = listingSettings,
    )

    private val host = PurchaseHost { throw IllegalStateException("テストでは Activity を使わない") }

    private fun newReview() = ReviewPromptController(reviewPrefs, "1.0.0", nowMs = { 1_800_000_000_000L }, today = { today })

    private fun enqueue(body: String, code: Int = 200, delayMs: Long = 0) {
        val b = MockResponse.Builder().code(code).body(body)
        if (delayMs > 0) b.headersDelay(delayMs, TimeUnit.MILLISECONDS)
        server.enqueue(b.build())
    }

    private fun await(condition: (SearchUiState) -> Boolean): SearchUiState = runBlocking {
        withTimeout(10_000) { vm.uiState.first(condition) }
    }

    /** 通信が終わって isSearching が false になるまで待つ。 */
    private fun awaitIdle(): SearchUiState = await { !it.isSearching }

    private fun requestedCode(): String? =
        server.takeRequest(5, TimeUnit.SECONDS)?.url?.queryParameter("code")

    private fun historyItems() = history.state.value.items

    /** 結果の表示のあとで行う履歴の書き込みが終わるまで待つ。 */
    private fun awaitHistory(count: Int) {
        runBlocking { withTimeout(10_000) { history.state.first { it.totalCount >= count } } }
    }

    @Test
    fun successUpdatesStateQuotaAndHistory() {
        val fixture = File("src/test/resources/fixtures/search-keepa.json").readText()
            .replace(Regex("\"quota\":\\s*\\{[^}]*\\}"), "\"quota\":{\"unitsRemaining\":3}")
        enqueue(fixture)
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertNotNull(s.latestResult)
        assertFalse(s.isSearching)
        assertEquals("4901234567894", s.latestScannedCode)
        assertEquals(3, quota.state.value.unitsRemaining)
        awaitHistory(1)
        assertEquals(1, historyItems().size)
        assertEquals("4901234567894", historyItems()[0].scannedCode)
        assertEquals("4901234567894", requestedCode())
    }

    @Test
    fun manualIsbn10IsConverted() {
        enqueue(okBody)
        vm.submitManual("4101092052")
        awaitIdle()
        assertEquals("9784101092058", requestedCode())
    }

    @Test
    fun manualInvalidShowsAlert() {
        vm.submitManual("abc")
        assertTrue(vm.uiState.value.showsInvalidCodeAlert)
        assertEquals(0, server.requestCount)
        vm.dismissInvalidCodeAlert()
        val before = vm.uiState.value
        vm.submitManual("  ")
        assertEquals(before, vm.uiState.value)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun unresolvedIsNotSavedToHistory() {
        enqueue("""{"codeType":"unresolved"}""")
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertEquals(CodeType.UNRESOLVED, s.latestResult?.codeType)
        assertEquals(0, historyItems().size)
    }

    @Test
    fun resultWithoutAsinIsSaved() {
        enqueue("""{"codeType":"jan","title":"x"}""")
        vm.submitManual("4901234567894")
        awaitIdle()
        awaitHistory(1)
        assertEquals(1, historyItems().size)
    }

    @Test
    fun keepaBusy() {
        enqueue("""{"error":"keepa_busy"}""", code = 429)
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertNotNull(s.keepaBusyMessage)
        assertEquals("混み合っているので時間を空けてお試しください。", s.keepaBusyMessage)
        assertNull(s.searchErrorMessage)
        val remainingBeforeRetry = quota.state.value.unitsRemaining

        enqueue("""{"codeType":"jan"}""")
        vm.retryAfterBusy()
        val s2 = awaitIdle()
        assertNotNull(s2.latestResult)
        assertNull(s2.keepaBusyMessage)
        assertEquals(2, server.requestCount)
        // retryAfterBusy はローカルで消費しない(2回目の応答に quota は無い)
        assertEquals(remainingBeforeRetry, quota.state.value.unitsRemaining)
    }

    @Test
    fun quotaExceeded() {
        enqueue("""{"error":"quota_exceeded","quota":{"unitsRemaining":0}}""", code = 429)
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertTrue(s.lastSearchQuotaExceeded)
        assertNull(s.searchErrorMessage)
        // 派生した StateFlow は別のコルーチンで更新されるので、反映を待つ。
        runBlocking { withTimeout(10_000) { vm.isQuotaExhausted.first { it } } }
        runBlocking { withTimeout(10_000) { vm.showsGraph.first { !it } } }
    }

    @Test
    fun http429Other() {
        enqueue("""{"error":"other"}""", code = 429)
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertEquals("本日の無料スキャン上限に達しました。Proにアップグレードすると無制限に使えます。", s.searchErrorMessage)
        assertTrue(s.lastSearchQuotaExceeded)
    }

    @Test
    fun offline() {
        server.close()
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertEquals("サーバーに接続できませんでした。", s.searchErrorMessage)
        assertFalse(s.isSearching)
    }

    @Test
    fun htmlErrorBodyIsNotShown() {
        enqueue("<html>Bad Gateway</html>", code = 502)
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertEquals("サーバーエラーが発生しました(502)。時間を空けてお試しください。", s.searchErrorMessage)
    }

    @Test
    fun cooldownBlocksSecondSearch() {
        enqueue(okBody)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals(1, server.requestCount)
        val remainingBefore = quota.state.value.unitsRemaining

        nowMs += 2_300
        vm.submitManual("4901234567895")
        assertEquals(1, server.requestCount)
        assertEquals(5, vm.uiState.value.cooldownNotice?.remaining)
        assertEquals(remainingBefore, quota.state.value.unitsRemaining)
        assertFalse(vm.uiState.value.isSearching)

        nowMs += 4_700
        enqueue(okBody)
        vm.submitManual("4901234567895")
        awaitIdle()
        assertEquals(2, server.requestCount)
    }

    @Test
    fun consecutiveSearchesRecordScanInterval() {
        enqueue(okBody)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertNull(cooldown.msSincePreviousScan)
        nowMs += 8_000
        enqueue(okBody)
        vm.submitManual("4901234567895")
        awaitIdle()
        assertEquals(8_000L, cooldown.msSincePreviousScan)
    }

    @Test
    fun searchRejectedByCooldownDoesNotCountAsScan() {
        enqueue(okBody)
        vm.submitManual("4901234567894")
        awaitIdle()
        nowMs += 2_300
        vm.submitManual("4901234567895")
        assertNull(cooldown.msSincePreviousScan)
        nowMs += 4_700
        enqueue(okBody)
        vm.submitManual("4901234567895")
        awaitIdle()
        assertEquals(7_000L, cooldown.msSincePreviousScan)
    }

    @Test
    fun retryAfterBusyCountsAsScan() {
        enqueue("""{"error":"keepa_busy"}""", code = 429)
        vm.submitManual("4901234567894")
        awaitIdle()
        nowMs += 3_000
        enqueue(okBody)
        vm.retryAfterBusy()
        awaitIdle()
        assertEquals(3_000L, cooldown.msSincePreviousScan)
    }

    @Test
    fun sameCodeEveryFrameSearchesOnce() {
        enqueue("""{"codeType":"jan","asin":"B000000001","quota":{"unitsRemaining":4}}""")
        val start = quota.state.value.unitsRemaining
        repeat(30) { vm.onDetected("4901234567894") }
        val s = awaitIdle()
        assertEquals(1, server.requestCount)
        awaitHistory(1)
        assertEquals(1, historyItems().size)
        assertEquals(1, haptics.size)
        assertEquals(start - 1, quota.state.value.unitsRemaining)
        assertEquals("4901234567894", s.latestScannedCode)
    }

    @Test
    fun differentCodeDuringCooldown() {
        enqueue(okBody)
        vm.onDetected("4901234567894")
        awaitIdle()
        vm.onDetected("4901234567895")
        assertEquals(1, server.requestCount)
        assertNotNull(vm.uiState.value.cooldownNotice)

        nowMs += 7_000
        enqueue(okBody)
        vm.onDetected("4901234567895")
        awaitIdle()
        assertEquals(2, server.requestCount)
        assertNull(vm.uiState.value.cooldownNotice)
    }

    @Test
    fun staleResponseDoesNotOverwrite() {
        // 応答はリクエストの code で決める(届いた順に依存させない)。
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.url.queryParameter("code")) {
                    "4901234567894" -> MockResponse.Builder().code(200)
                        .body("""{"codeType":"jan","title":"first","quota":{"unitsRemaining":99}}""")
                        .headersDelay(1_000, TimeUnit.MILLISECONDS).build()
                    else -> MockResponse.Builder().code(200)
                        .body("""{"codeType":"jan","title":"second","quota":{"unitsRemaining":99}}""")
                        .build()
                }
        }
        // 画面状態の全変化を記録し、古い応答の結果が一瞬でも出ていないことを確かめる。
        val seenTitles = java.util.Collections.synchronizedList(mutableListOf<String?>())
        val collector = hapticScope.launch { vm.uiState.collect { seenTitles += it.latestResult?.title } }

        vm.submitManual("4901234567894")
        assertTrue(vm.uiState.value.isSearching)
        nowMs += 8_000
        vm.submitManual("4901234567895")
        await { it.latestResult?.title == "second" }
        // 遅れて届く1回目の処理が履歴追加まで終わるのを待つ。
        runBlocking { withTimeout(10_000) { history.state.first { it.totalCount == 2 } } }
        // 履歴追加の直後に画面へ反映する処理があれば走り切るのを、短い実時間で待つ。
        runBlocking { kotlinx.coroutines.delay(200) }
        collector.cancel()

        val s = vm.uiState.value
        assertEquals("4901234567895", s.latestScannedCode)
        assertEquals("second", s.latestResult?.title)
        assertFalse(s.isSearching)
        assertEquals(2, historyItems().size)
        assertFalse(seenTitles.toString(), seenTitles.contains("first"))
    }

    @Test
    fun quotaZeroDoesNotSearch() {
        quota.apply(QuotaInfo(unitsRemaining = 0))
        vm.submitManual("4901234567894")
        assertEquals(0, server.requestCount)
        assertNull(vm.uiState.value.searchErrorMessage)
        assertFalse(vm.uiState.value.isSearching)
    }

    @Test
    fun dayRolloverUnblocksSearch() {
        quota.apply(QuotaInfo(unitsRemaining = 0))
        today = "2026-12-11"
        enqueue(okBody)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals(1, server.requestCount)
    }

    private fun scanOcr(code: String, body: String, status: Int = 200): SearchUiState {
        enqueue(body, code = status)
        vm.onDetected(code)
        val s = awaitIdle()
        nowMs += 7_000
        return s
    }

    @Test
    fun ocrLimit() {
        vm.setScanMode(ScanMode.OCR)
        assertEquals(ScanMode.OCR, vm.uiState.value.scanMode)
        // 結果が画面に出た瞬間の状態を記録する(記録が表示より後だと true が入る)。
        val canUseWhenShown = CompletableDeferred<Boolean>()
        val collector = hapticScope.launch {
            vm.uiState.collect { if (it.latestResult != null) canUseWhenShown.complete(quota.state.value.canUseOcrToday) }
        }
        scanOcr("4901234567890", okBody)
        assertFalse(runBlocking { withTimeout(10_000) { canUseWhenShown.await() } })
        collector.cancel()
        assertEquals(1, quota.state.value.ocrUsesToday)

        vm.onDetected("4901234567891")
        assertTrue(vm.uiState.value.showsOcrLimitAlert)
        assertEquals(1, server.requestCount)

        vm.dismissOcrLimitAlert()
        vm.setScanMode(ScanMode.BARCODE)
        vm.setScanMode(ScanMode.OCR)
        assertEquals(ScanMode.BARCODE, vm.uiState.value.scanMode)
        assertTrue(vm.uiState.value.showsOcrLimitAlert)
    }

    @Test
    fun ocrWithoutProductIsNotCounted() {
        vm.setScanMode(ScanMode.OCR)
        scanOcr("4901234567890", """{"codeType":"unresolved"}""")
        assertEquals(0, quota.state.value.ocrUsesToday)
        scanOcr("4901234567891", """{"codeType":"jan","asin":"","title":"x"}""")
        assertEquals(0, quota.state.value.ocrUsesToday)

        scanOcr("4901234567892", okBody)
        assertEquals(3, server.requestCount)
        assertFalse(vm.uiState.value.showsOcrLimitAlert)
        assertEquals(1, quota.state.value.ocrUsesToday)
    }

    @Test
    fun ocrFailureIsNotCounted() {
        vm.setScanMode(ScanMode.OCR)
        val failed = scanOcr("4901234567890", "{}", status = 500)
        assertNotNull(failed.searchErrorMessage)
        assertEquals(0, quota.state.value.ocrUsesToday)

        scanOcr("4901234567891", okBody)
        assertEquals(2, server.requestCount)
        assertFalse(vm.uiState.value.showsOcrLimitAlert)
        assertEquals(1, quota.state.value.ocrUsesToday)
    }

    @Test
    fun overtakenOcrSearchIsStillCounted() {
        vm.setScanMode(ScanMode.OCR)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.url.queryParameter("code")) {
                    "4901234567894" -> MockResponse.Builder().code(200).body(okBody)
                        .headersDelay(1_000, TimeUnit.MILLISECONDS).build()
                    else -> MockResponse.Builder().code(200).body("""{"codeType":"unresolved"}""").build()
                }
        }
        vm.onDetected("4901234567894")
        nowMs += 8_000
        vm.submitManual("4901234567895")
        awaitIdle()
        runBlocking { withTimeout(10_000) { quota.state.first { it.ocrUsesToday == 1 } } }
    }

    @Test
    fun proOcrIsNotCounted() {
        vm = SearchViewModel(
            api, history, quota, cooldown, EntitlementStore(initialServerPro = true), settings, Analytics(sink), review, paywall, FakeRewardedAds(), MutableStateFlow(true), navigation = navigation, listingSettings = listingSettings,
        )
        vm.setScanMode(ScanMode.OCR)
        scanOcr("4901234567890", okBody)
        scanOcr("4901234567891", okBody)
        assertEquals(2, server.requestCount)
        assertEquals(0, quota.state.value.ocrUsesToday)
        assertFalse(vm.uiState.value.showsOcrLimitAlert)
    }

    @Test
    fun barcodeAndManualAreNotCounted() {
        enqueue(okBody)
        vm.onDetected("4901234567890")
        awaitIdle()
        nowMs += 7_000
        enqueue(okBody)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals(2, server.requestCount)
        assertEquals(0, quota.state.value.ocrUsesToday)
        assertTrue(quota.state.value.canUseOcrToday)
    }

    @Test
    fun ocrIsAvailableAgainOnNewDayWhileOpen() {
        vm.setScanMode(ScanMode.OCR)
        scanOcr("4901234567890", okBody)
        assertFalse(quota.state.value.canUseOcrToday)

        today = "2026-12-11"
        // モードの切り替えや onResume を挟まず、そのまま読み取る。
        scanOcr("4901234567891", okBody)
        assertEquals(2, server.requestCount)
        assertFalse(vm.uiState.value.showsOcrLimitAlert)
        assertEquals(1, quota.state.value.ocrUsesToday)
    }

    @Test
    fun hapticsFollowSetting() {
        settings.setScanSuccessHapticsEnabled(false)
        enqueue(okBody)
        vm.onDetected("4901234567894")
        awaitIdle()
        assertTrue(haptics.isEmpty())
    }

    @Test
    fun quotaExhaustionForcesBarcodeMode() {
        vm.setScanMode(ScanMode.OCR)
        enqueue("""{"codeType":"jan","quota":{"unitsRemaining":0}}""")
        vm.onDetected("4901234567894")
        awaitIdle()
        runBlocking { withTimeout(10_000) { vm.isQuotaExhausted.first { it } } }
        val s = await { it.scanMode == ScanMode.BARCODE }
        assertEquals(ScanMode.BARCODE, s.scanMode)
    }

    @Test
    fun modeSwitchResetsDedupe() {
        enqueue(okBody)
        vm.onDetected("4901234567894")
        awaitIdle()
        vm.setScanMode(ScanMode.OCR)
        vm.setScanMode(ScanMode.BARCODE)
        nowMs += 7_000
        enqueue(okBody)
        vm.onDetected("4901234567894")
        awaitIdle()
        assertEquals(2, server.requestCount)
    }

    @Test
    fun cameraPermissionRequestMarkIsKeptOncePerViewModel() {
        assertFalse(vm.hasRequestedCameraPermission)
        vm.markCameraPermissionRequested()
        assertTrue(vm.hasRequestedCameraPermission)
        vm.markCameraPermissionRequested()
        assertTrue(vm.hasRequestedCameraPermission)
    }

    @Test
    fun resultIsShownBeforeHistoryWriteFinishes() {
        // 履歴の保存先の入出力を、進めるまで終わらない dispatcher に載せる。
        val slowHistory = ScanHistoryStore(
            HistoryChunkStorage(File(tmp.root, "slow_history"), 5000, ZoneId.of("Asia/Tokyo")),
            kotlinx.coroutines.test.StandardTestDispatcher(),
        )
        val slowVm = SearchViewModel(api, slowHistory, quota, cooldown, entitlements, settings, Analytics(sink), review, paywall, FakeRewardedAds(), MutableStateFlow(true), navigation = navigation, listingSettings = listingSettings)
        enqueue(okBody)
        slowVm.submitManual("4901234567894")
        val s = runBlocking {
            withTimeout(3_000) { slowVm.uiState.first { it.latestResult != null && !it.isSearching } }
        }
        assertNotNull(s.latestResult)
        assertEquals(0, slowHistory.state.value.totalCount)
    }

    // --- 行動計測 ---

    private fun sentSources() = sink.events.filter { it.first == "search_succeeded" }.map { it.second["source"] }

    @Test
    fun successSendsSearchSucceededWithOrigin() {
        // 手入力
        enqueue(okBody)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals(listOf<Any?>("manual"), sentSources())

        // バーコード(クールダウンを越える)
        nowMs += 20_000
        enqueue(okBody)
        vm.onDetected("4901234567895")
        awaitIdle()
        assertEquals(listOf<Any?>("manual", "barcode"), sentSources())

        // OCR
        nowMs += 20_000
        vm.setScanMode(ScanMode.OCR)
        enqueue(okBody)
        vm.onDetected("4901234567896")
        awaitIdle()
        assertEquals(listOf<Any?>("manual", "barcode", "ocr"), sentSources())
        assertEquals(setOf("search_succeeded"), sink.events.map { it.first }.toSet())
        assertEquals(3, sink.events.size)
    }

    private val closedValues = setOf("barcode", "ocr", "manual", "quota_exceeded", "keepa_busy", "network", "other")

    private fun failureReason(): Any? {
        val failed = sink.events.filter { it.first == "search_failed" }
        assertEquals(1, failed.size)
        assertEquals(setOf("reason"), failed[0].second.keys)
        return failed[0].second["reason"]
    }

    @Test
    fun failureReasonsFollowIosTable() {
        enqueue("""{"error":"keepa_busy"}""", code = 429)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals("keepa_busy", failureReason())

        sink.events.clear()
        nowMs += 20_000
        enqueue("""{"error":"quota_exceeded","quota":{"unitsRemaining":0}}""", code = 429)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals("quota_exceeded", failureReason())
    }

    @Test
    fun failureReasonsForOtherFormats() {
        enqueue("""{"error":"other"}""", code = 429)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals("network", failureReason())

        sink.events.clear()
        nowMs += 20_000
        enqueue("<html>Bad Gateway</html>", code = 502)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals("other", failureReason())

        sink.events.clear()
        nowMs += 20_000
        server.close()
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals("other", failureReason())
    }

    @Test
    fun eventsCarryOnlyClosedValues() {
        val code = "4901234567894"
        enqueue("""{"error":"keepa_busy"}""", code = 429)
        vm.submitManual(code)
        awaitIdle()
        nowMs += 20_000
        enqueue("""{"error":"other"}""", code = 429)
        vm.submitManual(code)
        awaitIdle()
        nowMs += 20_000
        enqueue("<html>Bad Gateway</html>", code = 502)
        vm.submitManual(code)
        awaitIdle()
        nowMs += 20_000
        enqueue(okBody)
        vm.submitManual(code)
        awaitIdle()
        nowMs += 20_000
        server.close()
        vm.submitManual(code)
        awaitIdle()

        assertEquals(5, sink.events.size)
        for ((_, props) in sink.events) {
            for ((k, v) in props) {
                assertTrue("$k=$v", v is String && v in closedValues)
            }
        }
        assertFalse(sink.events.toString().contains(code))
        assertFalse(sink.events.toString().contains("B000000001"))
    }

    private val quotaRequests = java.util.concurrent.atomic.AtomicInteger()
    private val searchRequests = java.util.concurrent.atomic.AtomicInteger()
    private fun searchRequestCount() = searchRequests.get()
    @Volatile private var serverUp = false
    @Volatile private var searchDelayMs = 0L
    @Volatile private var quotaBody = """{"unitsRemaining":5,"baseRemaining":5}"""

    /** 検索と残量の取り直しを、経路ごとに応答する。serverUp が false の間は接続を切る。 */
    private fun installRoutingServer() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                if (path == "/api/quota") quotaRequests.incrementAndGet()
                if (path == "/api/search") searchRequests.incrementAndGet()
                if (!serverUp) {
                    return MockResponse.Builder().onRequestStart(mockwebserver3.SocketEffect.CloseSocket()).build()
                }
                return when (path) {
                    "/api/quota" -> MockResponse.Builder().code(200).body(quotaBody).build()
                    else -> MockResponse.Builder().code(200).body(okBody)
                        .apply { if (searchDelayMs > 0) headersDelay(searchDelayMs, TimeUnit.MILLISECONDS) }.build()
                }
            }
        }
    }

    /** 接続できないまま、残量の回数だけ検索して端末側の残量を尽きさせる。 */
    private fun exhaustLocallyWhileOffline() {
        repeat(ScanQuotaStore.BASE_DAILY_UNITS) { i ->
            vm.submitManual("490123456789$i")
            awaitIdle()
            nowMs += 8_000
        }
        assertFalse(quota.state.value.canScanToday)
        // 最後の失敗で始まる取り直し(接続できず失敗する)が済むまで待つ。
        runBlocking { withTimeout(10_000) { while (quotaRequests.get() < 1) kotlinx.coroutines.delay(10) } }
    }

    private fun awaitQuotaRestored() {
        // 取り直しが進行中の間の onResume は重ねて呼ばれないので、解けるまで呼び直す。
        runBlocking {
            withTimeout(10_000) {
                while (!quota.state.value.canScanToday) {
                    vm.onResume()
                    kotlinx.coroutines.delay(10)
                }
            }
        }
    }

    @Test
    fun exhaustedOnlyLocallyIsRestoredFromServerOnResume() {
        installRoutingServer()
        exhaustLocallyWhileOffline()
        serverUp = true
        awaitQuotaRestored()
        assertEquals(5, quota.state.value.unitsRemaining)
        vm.submitManual("4901234567899")
        assertNotNull(awaitIdle().latestResult)
    }

    @Test
    fun exhaustedAttemptRefreshesQuotaWithoutSearching() {
        installRoutingServer()
        exhaustLocallyWhileOffline()
        serverUp = true
        val searchesBefore = server.requestCount
        runBlocking {
            withTimeout(10_000) {
                while (!quota.state.value.canScanToday) {
                    vm.submitManual("4901234567899")
                    kotlinx.coroutines.delay(10)
                }
            }
        }
        assertEquals(5, quota.state.value.unitsRemaining)
        assertEquals(null, vm.uiState.value.latestResult)
        assertTrue(server.requestCount > searchesBefore)
    }

    @Test
    fun quotaRefreshFailureIsSilentAndStaysExhausted() {
        installRoutingServer()
        exhaustLocallyWhileOffline()
        vm.onResume()
        assertFalse(quota.state.value.canScanToday)
        assertTrue(quotaRequests.get() >= 1)
    }

    @Test
    fun serverAlsoReportingZeroKeepsExhausted() {
        installRoutingServer()
        serverUp = true
        quotaBody = """{"unitsRemaining":0,"baseRemaining":0}"""
        quota.apply(QuotaInfo(unitsRemaining = 0))
        vm.onResume()
        // 取り直しの完了を待ってから、枠切れのままであることを確かめる。
        runBlocking { withTimeout(10_000) { vm.quotaRefreshJob!!.join() } }
        assertEquals(1, quotaRequests.get())
        assertFalse(quota.state.value.canScanToday)
        assertEquals(0, quota.state.value.unitsRemaining)
    }

    @Test
    fun unlimitedDoesNotCallQuotaEndpoint() {
        installRoutingServer()
        serverUp = true
        quota.apply(QuotaInfo(unitsRemaining = 0))
        val proVm = SearchViewModel(
            api, history, quota, cooldown, EntitlementStore(initialServerPro = true), settings, Analytics(sink), review, paywall, FakeRewardedAds(), MutableStateFlow(true), navigation = navigation, listingSettings = listingSettings,
        )
        proVm.onResume()
        // 要求が出るなら取り直しのジョブが作られる。作られていなければ要求は0件。
        assertNull(proVm.quotaRefreshJob)
        assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS))
        assertEquals(0, quotaRequests.get())
    }

    @Test
    fun noQuotaRefreshWhileSearchIsInFlight() {
        installRoutingServer()
        serverUp = true
        searchDelayMs = 1_500
        // 残り1回の状態で検索を始める(ローカルで消費して端末側が尽きる)。
        quota.apply(QuotaInfo(unitsRemaining = 1))
        vm.submitManual("4901234567894")
        assertTrue(vm.uiState.value.isSearching)
        assertFalse(quota.state.value.canScanToday)
        vm.onResume()
        assertNull(vm.quotaRefreshJob)
        assertEquals(0, quotaRequests.get())
        awaitIdle()
    }

    @Test
    fun launchReviewIsRequestedWhenEligible() {
        assertTrue(runBlocking { vm.shouldRequestLaunchReview(delayMs = 0) })
    }

    @Test
    fun launchReviewIsRequestedOnlyOncePerProcess() {
        assertTrue(runBlocking { vm.shouldRequestLaunchReview(delayMs = 0) })
        assertFalse(runBlocking { vm.shouldRequestLaunchReview(delayMs = 0) })
    }

    @Test
    fun launchReviewIsSkippedWhileResultIsShown() {
        enqueue(okBody)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertFalse(runBlocking { vm.shouldRequestLaunchReview(delayMs = 0) })
    }

    @Test
    fun launchReviewDoesNotConsumeWhenQuotaExhausted() {
        quota.apply(QuotaInfo(unitsRemaining = 0))
        assertFalse(runBlocking { vm.shouldRequestLaunchReview(delayMs = 0) })
        assertTrue(newReview().consumeEligibility())
    }

    @Test
    fun searchSuccessIsCounted() {
        reviewPrefs.put("review.searchCount", 0)
        enqueue(okBody)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals(1, reviewPrefs.getInt("review.searchCount"))
    }

    @Test
    fun searchFailureRecordsNegativeEvent() {
        enqueue("{}", code = 500)
        vm.submitManual("4901234567894")
        awaitIdle()
        assertFalse(review.consumeEligibility())
    }

    @Test
    fun searchWhileExhaustedOpensPaywall() {
        installRoutingServer()
        quota.apply(QuotaInfo(unitsRemaining = 0))
        serverUp = true
        vm.submitManual("4901234567894")
        assertEquals(listOf("quota_exhausted", "paywall_shown"), sink.events.map { it.first })
        assertEquals(mapOf<String, Any>("trigger" to "search_quota_guard"), sink.events[1].second)
        assertEquals(jp.sellira.sellerlens.analytics.AnalyticsEvent.PaywallTrigger.SEARCH_QUOTA_GUARD, paywall.trigger.value)
        assertEquals(0, searchRequestCount())
        assertFalse(review.consumeEligibility())
    }

    @Test
    fun proNeverSeesQuotaPaywall() {
        enqueue(okBody)
        quota.apply(QuotaInfo(unitsRemaining = 0))
        val proVm = SearchViewModel(
            api, history, quota, cooldown, EntitlementStore(initialServerPro = true), settings, Analytics(sink), review, paywall, FakeRewardedAds(), MutableStateFlow(true), navigation = navigation, listingSettings = listingSettings,
        )
        proVm.submitManual("4901234567894")
        assertEquals("4901234567894", requestedCode())
        assertTrue(sink.events.none { it.first == "paywall_shown" })
        assertNull(paywall.trigger.value)
    }

    @Test
    fun ocrLimitAlertUpgradeOpensPaywall() {
        quota.recordOcrUse()
        vm.setScanMode(ScanMode.OCR)
        assertTrue(vm.uiState.value.showsOcrLimitAlert)
        vm.upgradeFromOcrLimitAlert()
        assertFalse(vm.uiState.value.showsOcrLimitAlert)
        assertEquals(jp.sellira.sellerlens.analytics.AnalyticsEvent.PaywallTrigger.OCR_LIMIT_ALERT, paywall.trigger.value)
        assertEquals(listOf("paywall_shown"), sink.events.map { it.first })
    }

    @Test
    fun quotaOverlayUpgradeOpensPaywall() {
        vm.showQuotaPaywall()
        assertEquals(jp.sellira.sellerlens.analytics.AnalyticsEvent.PaywallTrigger.SCAN_QUOTA_OVERLAY, paywall.trigger.value)
    }

    // ---- リワード広告 ----

    @Test
    fun rewardedOptionFollowsQuotaFlags() {
        quota.apply(QuotaInfo(unitsRemaining = 0, adAvailable = true, capReached = false))
        assertTrue(vm.showsRewardedAdOption.value)
        quota.apply(QuotaInfo(unitsRemaining = 0, adAvailable = true, capReached = true))
        assertFalse(vm.showsRewardedAdOption.value)
        quota.apply(QuotaInfo(unitsRemaining = 0, adAvailable = false, capReached = false))
        assertFalse(vm.showsRewardedAdOption.value)

        // ユニットが無い(設定が届いていない)間は出ない。届いたら出る。
        quota.apply(QuotaInfo(unitsRemaining = 0, adAvailable = true, capReached = false))
        val unit = MutableStateFlow(false)
        val waiting = newVm(FakeRewardedAds(), unit)
        assertFalse(waiting.showsRewardedAdOption.value)
        unit.value = true
        assertTrue(waiting.showsRewardedAdOption.value)

        // 広告が無効(アプリ ID 未設定など)なら出ない。
        val disabled = newVm(FakeRewardedAds().apply { isEnabled = false }, MutableStateFlow(true))
        assertFalse(disabled.showsRewardedAdOption.value)
    }

    @Test
    fun notPresentedShowsNotReadyAlert() {
        rewarded.result = RewardedResult(earnedReward = false, didPresent = false)
        vm.startRewardedAdFlow(host)
        val s = vm.uiState.value
        assertEquals(0, server.requestCount)
        assertEquals(RewardedAdAlert.NOT_READY, s.rewardedAdAlert)
        assertFalse(s.isProcessingRewardedAd)
        vm.dismissRewardedAdAlert()
        assertNull(vm.uiState.value.rewardedAdAlert)
    }

    @Test
    fun dismissedEarlyShowsNothing() {
        quota.apply(QuotaInfo(unitsRemaining = 0))
        enqueue("""{"unitsRemaining":0}""")
        rewarded.result = RewardedResult(earnedReward = false, didPresent = true)
        vm.startRewardedAdFlow(host)
        val s = vm.uiState.value
        assertNull(s.rewardedAdAlert)
        assertFalse(s.isProcessingRewardedAd)
        // 報酬の通知が閉じた通知より後に来た場合に備え、残量を1回だけ取り直す(結果は待たない・何も出さない)。
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS))
        assertEquals(1, server.requestCount)
        assertNull(vm.uiState.value.rewardedAdAlert)
    }

    @Test
    fun dismissedButGrantArrivedClearsExhaustion() {
        quota.apply(QuotaInfo(unitsRemaining = 0))
        assertTrue(vm.isQuotaExhausted.value)
        enqueue("""{"unitsRemaining":5,"adAvailable":true,"capReached":false}""")
        rewarded.result = RewardedResult(earnedReward = false, didPresent = true)
        vm.startRewardedAdFlow(host)
        runBlocking { withTimeout(10_000) { vm.isQuotaExhausted.first { !it } } }
        assertNull(vm.uiState.value.rewardedAdAlert)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun earnedWithGrantAlreadyAppliedFinishesWithoutWaiting() {
        // 広告の画面が閉じて onResume の取り直しが先に終わり、残量が増えた状態で show が戻る。
        quota.apply(QuotaInfo(unitsRemaining = 0))
        val gate = CompletableDeferred<Unit>()
        rewarded.gate = gate
        rewarded.result = RewardedResult(earnedReward = true, didPresent = true)
        vm.startRewardedAdFlow(host)
        quota.apply(QuotaInfo(unitsRemaining = 5))
        gate.complete(Unit)
        val s = vm.uiState.value
        assertFalse("問い合わせを待たずに終わる", s.isProcessingRewardedAd)
        assertNull(s.rewardedAdAlert)
        assertEquals(0, server.requestCount)
        assertEquals(0L, grantClock)
    }

    @Test
    fun earnedAndGrantedClearsExhaustion() {
        quota.apply(QuotaInfo(unitsRemaining = 0))
        assertTrue(vm.isQuotaExhausted.value)
        enqueue("""{"unitsRemaining":5,"baseRemaining":0,"adAvailable":true,"capReached":false}""")
        rewarded.result = RewardedResult(earnedReward = true, didPresent = true)
        vm.startRewardedAdFlow(host)
        val s = await { !it.isProcessingRewardedAd }
        assertNull(s.rewardedAdAlert)
        assertFalse(s.isProcessingRewardedAd)
        runBlocking { withTimeout(10_000) { vm.isQuotaExhausted.first { !it } } }
        assertEquals(5, quota.state.value.unitsRemaining)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun earnedButNotGrantedShowsDelayAlert() {
        quota.apply(QuotaInfo(unitsRemaining = 0))
        repeat(15) { enqueue("""{"unitsRemaining":0}""") }
        rewarded.result = RewardedResult(earnedReward = true, didPresent = true)
        vm.startRewardedAdFlow(host)
        val s = await { !it.isProcessingRewardedAd }
        assertEquals(RewardedAdAlert.GRANT_DELAYED, s.rewardedAdAlert)
        assertFalse(s.isProcessingRewardedAd)
        assertTrue(vm.isQuotaExhausted.value)
        // 疑似の時計が期限まで進んだだけで、実時間は待っていない。
        assertTrue(grantClock >= 12_000)
        assertTrue(server.requestCount in 1..12)
    }

    @Test
    fun doubleTapStartsOneFlow() {
        val gate = CompletableDeferred<Unit>()
        rewarded.gate = gate
        vm.startRewardedAdFlow(host)
        assertTrue(vm.uiState.value.isProcessingRewardedAd)
        vm.startRewardedAdFlow(host)
        assertEquals(1, rewarded.showCalls)
        assertEquals(1, sink.events.count { it.first == "rewarded_ad_watched" })
        gate.complete(Unit)
        assertFalse(vm.uiState.value.isProcessingRewardedAd)
        // 戻ったら、また押せる。
        rewarded.gate = null
        vm.startRewardedAdFlow(host)
        assertEquals(2, rewarded.showCalls)
    }

    @Test
    fun flowRecordsNegativeEventAndAnalyticsBeforeShow() {
        var watchedAtShow = false
        var processingAtShow = false
        rewarded.onShowStarted = {
            watchedAtShow = sink.events.any { it.first == "rewarded_ad_watched" }
            processingAtShow = vm.uiState.value.isProcessingRewardedAd
        }
        vm.startRewardedAdFlow(host)
        assertTrue(watchedAtShow)
        assertTrue(processingAtShow)
        assertFalse(review.consumeEligibility())
    }

    @Test
    fun preloadsWhenOneUnitLeft() {
        quota.apply(QuotaInfo(unitsRemaining = 2))
        assertEquals(0, rewarded.preloadCalls)
        quota.apply(QuotaInfo(unitsRemaining = 1))
        assertEquals(1, rewarded.preloadCalls)
        quota.apply(QuotaInfo(unitsRemaining = 0))
        assertEquals("同じ状態の間は何度も呼ばない", 1, rewarded.preloadCalls)
    }

    @Test
    fun doesNotPreloadForPro() {
        entitlements.setServerPro(true)
        quota.apply(QuotaInfo(unitsRemaining = 2))
        quota.apply(QuotaInfo(unitsRemaining = 1))
        assertEquals(0, rewarded.preloadCalls)
        entitlements.setServerPro(false)
        assertEquals("Pro でなくなって残りが1以下なら読む", 1, rewarded.preloadCalls)
    }

    @Test
    fun doesNotPreloadBeforeInitialCheck() {
        val allowed = MutableStateFlow(false)
        val ads = FakeRewardedAds()
        val waiting = newVm(ads, MutableStateFlow(true), allowed)
        quota.apply(QuotaInfo(unitsRemaining = 1))
        assertEquals("最初の購入の確認が済むまでは先読みしない", 0, ads.preloadCalls)
        allowed.value = true
        assertEquals("許可されたら先読みする", 1, ads.preloadCalls)
        assertNotNull(waiting)
    }

    @Test
    fun doesNotRefreshQuotaWhileProcessingRewardedAd() {
        installRoutingServer()
        serverUp = true
        quota.apply(QuotaInfo(unitsRemaining = 0))
        val gate = CompletableDeferred<Unit>()
        rewarded.gate = gate
        rewarded.result = RewardedResult(earnedReward = false, didPresent = false)
        vm.startRewardedAdFlow(host)
        assertTrue(vm.uiState.value.isProcessingRewardedAd)
        vm.onResume()
        assertNull(vm.quotaRefreshJob)
        assertEquals("処理中は /api/quota を要求しない", 0, quotaRequests.get())
        gate.complete(Unit)
        assertFalse(vm.uiState.value.isProcessingRewardedAd)
        // 処理が終われば、今までどおり取り直す。
        awaitQuotaRestored()
        assertTrue(quotaRequests.get() >= 1)
    }

    // ---- Amazon 連携・Keepa キーの反映 ----

    private fun link() = runBlocking { settings.saveSpapiLink("test-refresh-token", "TESTSELLER") }
    private fun unlink() = runBlocking { settings.clearSpapiLink() }
    private fun keepaKey() = runBlocking { settings.saveKeepaApiKey("test-keepa-key") }

    private fun proVm() = SearchViewModel(
        api, history, quota, cooldown, EntitlementStore(initialServerPro = true), settings, Analytics(sink), review, paywall,
        FakeRewardedAds(), MutableStateFlow(true),
        navigation = navigation,
        listingSettings = listingSettings,
    )

    @Test
    fun linkedFreeUserIsNeverQuotaExhausted() {
        quota.apply(QuotaInfo(unitsRemaining = 0))
        link()
        assertFalse(vm.isQuotaExhausted.value)
        enqueue(okBody)
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertNotNull(s.latestResult)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun linkedSearchDoesNotSpendLocalQuota() {
        link()
        val before = quota.state.value.unitsRemaining
        enqueue("""{"codeType":"jan","asin":"B000000001","title":"x"}""")
        vm.submitManual("4901234567894")
        awaitIdle()
        assertEquals(before, quota.state.value.unitsRemaining)
    }

    @Test
    fun unlinkingBringsQuotaGateBack() {
        quota.apply(QuotaInfo(unitsRemaining = 0))
        link()
        assertFalse(vm.isQuotaExhausted.value)
        unlink()
        runBlocking { withTimeout(10_000) { vm.isQuotaExhausted.first { it } } }
        assertTrue(vm.isQuotaExhausted.value)
    }

    private fun secondSearchCooldown(target: SearchViewModel): Int? {
        enqueue(okBody)
        target.submitManual("4901234567894")
        runBlocking { withTimeout(10_000) { target.uiState.first { !it.isSearching } } }
        target.submitManual("4901234567895")
        return target.uiState.value.cooldownNotice?.remaining
    }

    @Test
    fun cooldownIsOneSecondWhenLinked() {
        link()
        assertEquals(1, secondSearchCooldown(vm))
    }

    @Test
    fun cooldownIsOneSecondForProWithKeepaKey() {
        keepaKey()
        assertEquals(1, secondSearchCooldown(proVm()))
    }

    @Test
    fun cooldownStaysSevenForFreeWithKeepaKey() {
        keepaKey()
        assertEquals(7, secondSearchCooldown(vm))
    }

    @Test
    fun cooldownHintOnlyWhenSharedTokenIsUsed() {
        // 連携済み(無料)
        link()
        assertFalse(vm.showsCooldownHint.value)
        unlink()
        // Pro + キーあり(未連携)
        keepaKey()
        val pro = proVm()
        assertFalse(pro.showsCooldownHint.value)
        // 無料 + キーあり(未連携)
        assertTrue(vm.showsCooldownHint.value)
    }

    @Test
    fun amazonLinkOptionHiddenWhenLinked() {
        assertTrue(vm.showsAmazonLinkOption.value)
        link()
        assertFalse(vm.showsAmazonLinkOption.value)
        unlink()
        assertTrue(vm.showsAmazonLinkOption.value)
    }

    @Test
    fun busyGuidanceFollowsLinkAndKey() {
        val pro = proVm()
        assertEquals(BusyGuidance.AMAZON_LINK, vm.busyGuidance.value)
        link()
        assertEquals(BusyGuidance.NONE, vm.busyGuidance.value)
        assertEquals(BusyGuidance.KEEPA_KEY, pro.busyGuidance.value)
        keepaKey()
        assertEquals(BusyGuidance.NONE, pro.busyGuidance.value)
    }

    @Test
    fun linkedSearchRateLimitedShowsServerMessage() {
        link()
        quota.apply(QuotaInfo(unitsRemaining = 0))
        enqueue("""{"error":"rate_limited","message":"m"}""", code = 429)
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertEquals("m", s.searchErrorMessage)
        assertNull(s.keepaBusyMessage)
        assertFalse(s.lastSearchQuotaExceeded)
        assertEquals(0, quota.state.value.unitsRemaining)
        assertFalse(vm.isQuotaExhausted.value)
    }

    @Test
    fun cooldownWindowFollowsLinkStateAtNextSearch() {
        // 未連携で検索(7秒の窓)→ 0.5秒後に連携すると、残りは1秒の窓を基準に数える(7秒基準なら7)。
        enqueue(okBody)
        vm.submitManual("4901234567894")
        awaitIdle()
        nowMs += 500
        link()
        vm.submitManual("4901234567895")
        assertEquals(1, vm.uiState.value.cooldownNotice?.remaining)
        // 1.1秒たてば、連携済みの窓(1秒)を過ぎているので検索できる。
        vm.clearCooldownNotice()
        nowMs += 600
        enqueue(okBody)
        vm.submitManual("4901234567895")
        awaitIdle()
        assertNull(vm.uiState.value.cooldownNotice)
        // 連携済みで検索した直後(0.5秒後)に解除すると、残りは7秒の窓を基準に数える(1秒基準なら1)。
        nowMs += 500
        unlink()
        vm.submitManual("4901234567896")
        assertEquals(7, vm.uiState.value.cooldownNotice?.remaining)
    }

    // ---- 連携済みのときのグラフ ----

    /** 結果の反映は OkHttp のスレッドで行われるので、派生の値が落ち着くのをフローで待つ。 */
    private fun awaitValue(flow: kotlinx.coroutines.flow.StateFlow<Boolean>, expected: Boolean) {
        runBlocking { withTimeout(10_000) { flow.first { it == expected } } }
    }

    private fun searchLinkedWithQuota(units: Int) {
        quota.apply(QuotaInfo(unitsRemaining = units))
        link()
        enqueue("""{"codeType":"jan","asin":"B000000001","title":"x"}""")
        vm.submitManual("4901234567894")
        awaitIdle()
    }

    @Test
    fun linkedFreeWithNoQuotaHidesGraphAndShowsGuidance() {
        searchLinkedWithQuota(0)
        awaitValue(vm.showsGraph, false)
        awaitValue(vm.showsGraphQuotaGuidance, true)
        vm.onGraphQuotaGuidanceTap()
        assertEquals(jp.sellira.sellerlens.analytics.AnalyticsEvent.PaywallTrigger.GRAPH_QUOTA_EXHAUSTED, paywall.trigger.value)
    }

    @Test
    fun linkedFreeWithNoQuotaStillShowsGraphThatIsOnDevice() {
        localGraphs += "B000000001"
        searchLinkedWithQuota(0)
        awaitValue(vm.showsGraph, true)
        awaitValue(vm.showsGraphQuotaGuidance, false)
    }

    @Test
    fun linkedFreeWithQuotaShowsGraphWithoutGuidance() {
        searchLinkedWithQuota(3)
        awaitValue(vm.showsGraph, true)
        awaitValue(vm.showsGraphQuotaGuidance, false)
    }

    @Test
    fun graphLoadedOnLastUnitStaysVisible() {
        searchLinkedWithQuota(1)
        awaitValue(vm.showsGraph, true)
        // 取得した直後に残量が 0 になっても、いま取れたグラフは見せ続ける。
        vm.onGraphLoaded("B000000001")
        quota.apply(QuotaInfo(unitsRemaining = 0))
        awaitValue(vm.showsGraph, true)
        awaitValue(vm.showsGraphQuotaGuidance, false)
    }

    @Test
    fun graphStaysVisibleWhenQuotaHitsZeroBeforeLoadedCallback() {
        searchLinkedWithQuota(1)
        awaitValue(vm.showsGraph, true)
        // 結果の反映のあとに OkHttp のスレッドで行う履歴の書き込みまで待つ(そのスレッドの派生値の計算が終わっている印)。
        awaitHistory(1)
        // 本番の順: グラフの取得で残量が 0 になる → 直後に onGraphLoaded。
        quota.apply(QuotaInfo(unitsRemaining = 0))
        assertEquals(0, quota.state.value.unitsRemaining)
        vm.onGraphLoaded("B000000001")
        awaitValue(vm.showsGraph, true)
        awaitValue(vm.showsGraphQuotaGuidance, false)
        assertTrue(vm.showsGraph.value)
        assertFalse(vm.showsGraphQuotaGuidance.value)
    }

    @Test
    fun linkedSearch502ShowsLinkGuidance() {
        link()
        enqueue("""{"error":"search_failed"}""", code = 502)
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertEquals(
            "サーバーエラーが発生しました(502)。時間を空けてお試しください。続く場合は、設定の「Amazon連携」で接続テストをお試しください。",
            s.searchErrorMessage,
        )
    }

    @Test
    fun unlinkedFreeNeverShowsGraphGuidance() {
        quota.apply(QuotaInfo(unitsRemaining = 1))
        enqueue("""{"codeType":"jan","asin":"B000000001","title":"x","quota":{"unitsRemaining":0}}""")
        vm.submitManual("4901234567894")
        awaitIdle()
        awaitValue(vm.showsGraph, true)
        awaitValue(vm.showsGraphQuotaGuidance, false)
    }

    @Test
    fun staleGraphLoadedIsIgnored() {
        searchLinkedWithQuota(3)
        awaitValue(vm.showsGraph, true)
        assertFalse(vm.uiState.value.hasLocalGraph)
        vm.onGraphLoaded("B0OTHERASIN")
        assertFalse(vm.uiState.value.hasLocalGraph)
    }

    @Test
    fun newSearchResetsLocalGraphFlag() {
        localGraphs += "B000000001"
        searchLinkedWithQuota(3)
        assertTrue(vm.uiState.value.hasLocalGraph)
        // 2件目は応答を遅らせず、検索の開始直後の状態を見るため、結果の入れ替え前に失敗させる。
        nowMs += 2_000
        enqueue("""{"error":"x"}""", code = 500)
        vm.submitManual("4901234567895")
        val s = awaitIdle()
        assertFalse(s.hasLocalGraph)
    }

    // ---- オファー一覧 ----

    private fun spapiBody() = File("src/test/resources/fixtures/search-spapi.json").readText()

    @Test
    fun offersTapOnSpapiResultOpensDetailOfSavedItem() {
        link()
        enqueue(spapiBody())
        vm.submitManual("4901234567894")
        awaitIdle()
        awaitHistory(1)
        vm.onOffersTap()
        val detail = vm.uiState.value.detailItem
        assertNotNull(detail)
        assertEquals(historyItems()[0].id, detail?.id)
        assertEquals("B000000002", detail?.asin)
        assertNotNull(detail?.offersResult)
        vm.closeDetail()
        assertNull(vm.uiState.value.detailItem)
    }

    @Test
    fun offersTapOnLockedResultOpensAmazonLink() {
        enqueue(File("src/test/resources/fixtures/search-keepa.json").readText())
        vm.submitManual("4901234567894")
        awaitIdle()
        assertFalse(navigation.opensAmazonLink.value)
        vm.onOffersTap()
        assertTrue(navigation.opensAmazonLink.value)
        assertNull(vm.uiState.value.detailItem)
    }

    @Test
    fun offersTapOnUnresolvedResultDoesNothing() {
        enqueue("""{"codeType":"unresolved"}""")
        vm.submitManual("4901234567894")
        awaitIdle()
        vm.onOffersTap()
        assertNull(vm.uiState.value.detailItem)
        assertFalse(navigation.opensAmazonLink.value)
    }

    @Test
    fun newSearchClosesDetail() {
        link()
        enqueue(spapiBody())
        vm.submitManual("4901234567894")
        awaitIdle()
        awaitHistory(1)
        vm.onOffersTap()
        assertNotNull(vm.uiState.value.detailItem)
        nowMs += 2_000
        enqueue(spapiBody())
        vm.submitManual("4901234567895")
        awaitIdle()
        assertNull(vm.uiState.value.detailItem)
    }

    @Test
    fun offersTapWithoutResultDoesNothing() {
        vm.onOffersTap()
        assertNull(vm.uiState.value.detailItem)
    }

    // ---- 利益アラート ----

    private fun keepaFixture() = File("src/test/resources/fixtures/search-keepa.json").readText()

    /** 粗利の条件だけを有効にする(search-keepa.json の breakEven.new = 1210.5、仕入れ額 0、基準 300 で発火)。 */
    private fun enableMarginAlert(threshold: Int = 300, haptics: Boolean = true) {
        settings.updateProfitAlert {
            ProfitAlertSettings(enabled = true, hapticsEnabled = haptics, marginEnabled = true, marginThreshold = threshold, purchaseCost = 0)
        }
    }

    @Test
    fun proUserGetsAlert() {
        entitlements.setServerPro(true)
        enableMarginAlert()
        enqueue(keepaFixture())
        vm.submitManual("4901234567894")
        val s = await { it.profitAlertTriggered }
        assertTrue(s.profitAlertTriggered)
        runBlocking { withTimeout(10_000) { alertHaptics.first { it >= 1 } } }
        assertEquals(1, alertHaptics.value)
        awaitHistory(1)
        assertEquals(true, historyItems().single().profitAlertTriggered)
    }

    @Test
    fun alertWithoutHapticsWhenDisabled() {
        entitlements.setServerPro(true)
        enableMarginAlert(haptics = false)
        enqueue(keepaFixture())
        vm.submitManual("4901234567894")
        val s = await { it.profitAlertTriggered }
        assertTrue(s.profitAlertTriggered)
        assertEquals(0, alertHaptics.value)
    }

    @Test
    fun staleSearchResultDoesNotVibrate() {
        entitlements.setServerPro(true)
        enableMarginAlert()
        // 1回目(発火する結果)は止めておき、2回目(発火しない結果)が先に表示されたあとで解放する。
        val gate = GatedDispatcher()
        server.dispatcher = gate
        gate.enqueue(MockResponse.Builder().code(200).body(keepaFixture()).build(), gated = true)
        gate.enqueue(MockResponse.Builder().code(200).body(okBody).build())
        vm.submitManual("4901234567894")
        gate.awaitArrival()
        nowMs += 8_000
        vm.submitManual("4901234567895")
        val second = await { it.latestResult != null }
        assertFalse(second.profitAlertTriggered)
        gate.release()
        // 古い検索の処理が履歴の追加まで終わるのを待つ(固定時間の待ちではなく完了で待つ)。
        awaitHistory(2)
        val s = vm.uiState.value
        assertFalse(s.profitAlertTriggered)
        assertEquals("4901234567895", s.latestScannedCode)
        assertEquals(0, alertHaptics.value)
    }

    @Test
    fun alertHapticsIndependentOfScanHaptics() {
        entitlements.setServerPro(true)
        settings.setScanSuccessHapticsEnabled(false)
        enableMarginAlert(haptics = true)
        enqueue(keepaFixture())
        vm.submitManual("4901234567894")
        val s = await { it.profitAlertTriggered }
        assertTrue(s.profitAlertTriggered)
        runBlocking { withTimeout(10_000) { alertHaptics.first { it >= 1 } } }
        assertEquals(1, alertHaptics.value)
    }

    @Test
    fun freeUserNeverGetsAlert() {
        enableMarginAlert()
        enqueue(keepaFixture())
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertNotNull(s.latestResult)
        assertFalse(s.profitAlertTriggered)
        assertEquals(0, alertHaptics.value)
        awaitHistory(1)
        assertNull(historyItems().single().profitAlertTriggered)
    }

    @Test
    fun proUserNotTriggeredIsRecordedAsFalse() {
        entitlements.setServerPro(true)
        enableMarginAlert(threshold = 99_999)
        enqueue(keepaFixture())
        vm.submitManual("4901234567894")
        val s = awaitIdle()
        assertNotNull(s.latestResult)
        assertFalse(s.profitAlertTriggered)
        assertEquals(0, alertHaptics.value)
        awaitHistory(1)
        assertEquals(false, historyItems().single().profitAlertTriggered)
    }

    @Test
    fun alertClearsOnNextSearch() {
        entitlements.setServerPro(true)
        enableMarginAlert()
        enqueue(keepaFixture())
        vm.submitManual("4901234567894")
        await { it.profitAlertTriggered }
        nowMs += 60_000 // 検索の待ち時間を越える
        // 次の検索が失敗しても、検索を始めた時点で前の判定は消えている。
        enqueue("""{"error":"x"}""", code = 500)
        vm.submitManual("4101092052")
        val s = awaitIdle()
        assertNull(s.latestResult)
        assertFalse(s.profitAlertTriggered)
    }

    // ---- 出品制限のバッジ ----

    private val restrictionRequests = CopyOnWriteArrayList<RecordedRequest>()
    @Volatile private var restrictionsHandler: (RecordedRequest) -> MockResponse = { restrictionJson("""{"restricted":false}""") }

    private fun restrictionJson(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()

    /** /api/listings/restrictions だけ別の応答にする(検索は okBody)。 */
    private fun installRestrictionServer(searchBody: String = okBody) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/listings/restrictions" -> { restrictionRequests += request; restrictionsHandler(request) }
                else -> MockResponse.Builder().code(200).body(searchBody).build()
            }
        }
    }

    private fun makeListingReady() {
        entitlements.setServerPro(true)
        link()
        installRestrictionServer()
    }

    /** 通信と、その結果を画面の状態へ戻す作業が終わるまで待つ(固定時間の待ちではない)。 */
    private fun settleRestriction() {
        http.awaitIdle()
        drainBackgroundDispatchers()
    }

    private fun searchAndSettle() {
        vm.submitManual("4901234567894")
        awaitIdle()
        awaitHistory(1)
        settleRestriction()
    }

    @Test
    fun restrictedBadgeShownWhenRestricted() {
        makeListingReady()
        restrictionsHandler = { restrictionJson("""{"restricted":true,"approvalUrl":"https://example.com/a"}""") }
        vm.submitManual("4901234567894")
        val s = await { it.isListingRestricted }
        assertTrue(s.isListingRestricted)
        assertEquals("B000000001", restrictionRequests.single().url.queryParameter("asin"))
    }

    @Test
    fun badgeHiddenWhenNotRestricted() {
        makeListingReady()
        searchAndSettle()
        assertEquals(1, restrictionRequests.size)
        assertFalse(vm.uiState.value.isListingRestricted)
    }

    @Test
    fun restrictionNotCheckedWhenFree() {
        link()
        installRestrictionServer()
        searchAndSettle()
        assertEquals(0, restrictionRequests.size)
        assertFalse(vm.uiState.value.isListingRestricted)
    }

    @Test
    fun restrictionNotCheckedWhenNotLinked() {
        entitlements.setServerPro(true)
        installRestrictionServer()
        searchAndSettle()
        assertEquals(0, restrictionRequests.size)
    }

    @Test
    fun restrictionNotCheckedWhenSellerIdMissing() {
        entitlements.setServerPro(true)
        val secure = InMemorySecureStore()
        secure.set("spapi.refreshToken", "fake-token")
        val prefs = InMemoryKeyValueStore()
        prefs.put("settings.spapiLinkEnabled", true)
        val noSeller = SettingsStore(prefs, secure, isDebug = true, io = UnconfinedTestDispatcher())
        noSeller.setServerURLString(server.url("/").toString())
        assertTrue(noSeller.isSpApiLinkUsable)
        assertFalse(noSeller.isListingReady)
        val noSellerVm = SearchViewModel(
            ApiClient(noSeller, deviceId = "test-device", http = http), history, quota, cooldown, entitlements, noSeller,
            Analytics(sink), review, paywall, FakeRewardedAds(), MutableStateFlow(true),
            navigation = navigation, listingSettings = listingSettings,
        )
        installRestrictionServer()
        noSellerVm.submitManual("4901234567894")
        runBlocking { withTimeout(10_000) { noSellerVm.uiState.first { !it.isSearching && it.latestResult != null } } }
        awaitHistory(1)
        settleRestriction()
        assertEquals(0, restrictionRequests.size)
    }

    @Test
    fun restrictionNotCheckedWhenUnresolved() {
        entitlements.setServerPro(true)
        link()
        installRestrictionServer("""{"codeType":"unresolved","asin":"B000000001"}""")
        vm.submitManual("4901234567894")
        awaitIdle()
        settleRestriction()
        assertEquals(0, restrictionRequests.size)
        assertFalse(vm.uiState.value.isListingRestricted)
    }

    @Test
    fun restrictionNotCheckedWhenNoAsin() {
        entitlements.setServerPro(true)
        link()
        installRestrictionServer("""{"codeType":"jan","title":"x"}""")
        searchAndSettle()
        assertEquals(0, restrictionRequests.size)
    }

    @Test
    fun restrictionUsesLastConditionOrNew() {
        makeListingReady()
        searchAndSettle()
        assertEquals("new_new", restrictionRequests.last().url.queryParameter("condition"))
        listingSettings.setLastCondition(ListingConditionType.USED_VERY_GOOD)
        nowMs += 8_000
        vm.submitManual("4901234567895")
        awaitIdle()
        awaitHistory(2) // 出品制限の要求は、履歴の書き込みより先に始まる
        settleRestriction()
        assertEquals(2, restrictionRequests.size)
        assertEquals("used_very_good", restrictionRequests.last().url.queryParameter("condition"))
    }

    @Test
    fun restrictionFailureKeepsBadgeHidden() {
        makeListingReady()
        restrictionsHandler = { restrictionJson("""{"error":"restrictions_failed"}""", code = 502) }
        searchAndSettle()
        assertEquals(1, restrictionRequests.size)
        assertFalse(vm.uiState.value.isListingRestricted)
        assertNotNull(vm.uiState.value.latestResult)
        // 通信の失敗(接続を切る)でも出ない。
        restrictionsHandler = { MockResponse.Builder().onRequestStart(mockwebserver3.SocketEffect.CloseSocket()).build() }
        nowMs += 8_000
        vm.submitManual("4901234567895")
        awaitIdle()
        awaitHistory(2) // 出品制限の要求は、履歴の書き込みより先に始まる
        settleRestriction()
        assertTrue(restrictionRequests.size >= 2)
        assertFalse(vm.uiState.value.isListingRestricted)
    }

    @Test
    fun restrictionDoesNotDelaySearchResult() {
        makeListingReady()
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        restrictionsHandler = {
            arrived.countDown()
            release.await(10, TimeUnit.SECONDS)
            restrictionJson("""{"restricted":true}""")
        }
        try {
            vm.submitManual("4901234567894")
            assertTrue(arrived.await(5, TimeUnit.SECONDS))
            // 制限の応答を止めたまま、結果の表示と履歴への追加が済んでいる。
            val s = awaitIdle()
            assertNotNull(s.latestResult)
            awaitHistory(1)
            assertFalse(vm.uiState.value.isListingRestricted)
        } finally {
            release.countDown()
        }
        await { it.isListingRestricted }
    }

    @Test
    fun staleRestrictionResultIsDropped() {
        makeListingReady()
        val firstArrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        restrictionsHandler = { request ->
            if (restrictionRequests.indexOf(request) == 0) {
                firstArrived.countDown()
                release.await(10, TimeUnit.SECONDS)
                restrictionJson("""{"restricted":true}""")
            } else {
                restrictionJson("""{"restricted":false}""")
            }
        }
        try {
            vm.submitManual("4901234567894")
            assertTrue(firstArrived.await(5, TimeUnit.SECONDS))
            awaitIdle()
            nowMs += 8_000
            vm.submitManual("4901234567895")
            runBlocking { withTimeout(10_000) { vm.uiState.first { it.latestScannedCode == "4901234567895" && !it.isSearching } } }
            // 2 回目の制限の要求が届くまで待つ(1 回目は止めたまま)。
            runBlocking { withTimeout(10_000) { while (restrictionRequests.size < 2) kotlinx.coroutines.delay(1) } }
        } finally {
            release.countDown()
        }
        // 1 回目の「制限あり」を流し、その反映が終わるまで待つ。
        settleRestriction()
        assertFalse(vm.uiState.value.isListingRestricted)
    }

    @Test
    fun badgeClearsOnNextSearch() {
        makeListingReady()
        restrictionsHandler = { restrictionJson("""{"restricted":true}""") }
        vm.submitManual("4901234567894")
        await { it.isListingRestricted }
        nowMs += 8_000
        vm.submitManual("4901234567895")
        assertFalse(vm.uiState.value.isListingRestricted)
        awaitIdle()
    }
}
