package jp.sellira.sellerlens.ads

import jp.sellira.sellerlens.billing.PurchaseHost
import jp.sellira.sellerlens.models.AdSlot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GoogleRewardedAdsTest {
    private val host = PurchaseHost { throw IllegalStateException("テストでは Activity を使わない") }

    private class FakeAd : LoadedRewardedAd {
        val log = mutableListOf<String>()
        var events: LoadedRewardedAd.Events? = null

        override fun setServerSideVerification(userId: String, customData: String) {
            log += "ssv:$userId:$customData"
        }

        override fun show(host: PurchaseHost, events: LoadedRewardedAd.Events) {
            log += "show"
            this.events = events
        }
    }

    private class FakeBackend : RewardedAdBackend {
        val loadedUnitIds = mutableListOf<String>()
        val callbacks = mutableListOf<RewardedAdBackend.Callback>()
        override fun load(unitId: String, callback: RewardedAdBackend.Callback) {
            loadedUnitIds += unitId
            callbacks += callback
        }
    }

    private class Env(scope: TestScope, configured: Boolean = true, initOk: Boolean = true) {
        val scopeJob = kotlinx.coroutines.Job()
        val backend = FakeBackend()
        var initCalls = 0
        val ads = GoogleRewardedAds(
            isConfigured = configured,
            awaitInitialized = { initCalls++; initOk },
            backend = backend,
            slots = { emptyMap<String, AdSlot>() },
            deviceId = "device-1",
            isDebug = true,
            scope = scope.backgroundScope + scopeJob,
        )
    }

    @Test
    fun preloadLoadsOnceAndHoldsOneAd() = runTest {
        val env = Env(this)
        env.ads.preload(); env.ads.preload(); env.ads.preload()
        runCurrent()
        assertEquals(1, env.backend.callbacks.size)
        assertEquals(REWARDED_TEST_UNIT_ID, env.backend.loadedUnitIds.single())
        env.backend.callbacks[0].onLoaded(FakeAd())
        env.ads.preload()
        runCurrent()
        assertEquals("保持中は読み込まない", 1, env.backend.callbacks.size)
    }

    @Test
    fun showWhileLoadingWaitsForSameLoad() = runTest {
        val env = Env(this)
        env.ads.preload()
        runCurrent()
        val ad = FakeAd()
        val result = async { env.ads.show(host) }
        runCurrent()
        assertEquals(1, env.backend.callbacks.size)
        assertFalse(result.isCompleted)
        env.backend.callbacks[0].onLoaded(ad)
        runCurrent()
        assertEquals(1, env.backend.callbacks.size)
        assertTrue(ad.log.contains("show"))
        ad.events!!.onDismissed()
        runCurrent()
        assertEquals(RewardedResult(false, true), result.await())
    }

    @Test
    fun showReturnsOnceEvenIfDismissAndFailBothArrive() = runTest {
        val env = Env(this)
        val ad = FakeAd()
        val result = async { env.ads.show(host) }
        runCurrent()
        env.backend.callbacks[0].onLoaded(ad)
        runCurrent()
        ad.events!!.onEarned()
        ad.events!!.onDismissed()
        ad.events!!.onFailed()
        runCurrent()
        assertEquals(RewardedResult(true, true), result.await())
    }

    @Test
    fun earnedIsReportedOnlyAfterDismiss() = runTest {
        val env = Env(this)
        val ad = FakeAd()
        val result = async { env.ads.show(host) }
        runCurrent()
        env.backend.callbacks[0].onLoaded(ad)
        runCurrent()
        ad.events!!.onEarned()
        runCurrent()
        assertFalse("報酬の通知だけでは返さない", result.isCompleted)
        ad.events!!.onDismissed()
        runCurrent()
        assertEquals(RewardedResult(true, true), result.await())
    }

    @Test
    fun loadFailureReturnsNotPresented() = runTest {
        val env = Env(this)
        val result = async { env.ads.show(host) }
        runCurrent()
        env.backend.callbacks[0].onFailed()
        runCurrent()
        assertTrue("時間切れを待たずに返る", result.isCompleted)
        assertEquals(0L, currentTime)
        assertEquals(RewardedResult(false, false), result.await())
    }

    @Test
    fun initFailureReturnsNotPresentedWithoutLoading() = runTest {
        val env = Env(this, initOk = false)
        val result = async { env.ads.show(host) }
        runCurrent()
        assertTrue("時間切れを待たずに返る", result.isCompleted)
        assertEquals(0L, currentTime)
        assertEquals(RewardedResult(false, false), result.await())
        assertEquals(0, env.backend.callbacks.size)
    }

    @Test
    fun showFailureReturnsNotPresented() = runTest {
        val env = Env(this)
        val ad = FakeAd()
        val result = async { env.ads.show(host) }
        runCurrent()
        env.backend.callbacks[0].onLoaded(ad)
        runCurrent()
        ad.events!!.onFailed()
        runCurrent()
        assertTrue("時間切れを待たずに返る", result.isCompleted)
        assertEquals(0L, currentTime)
        assertEquals(RewardedResult(false, false), result.await())
    }

    @Test
    fun secondShowWhilePresentingReturnsImmediately() = runTest {
        val env = Env(this)
        val ad = FakeAd()
        val first = async { env.ads.show(host) }
        runCurrent()
        env.backend.callbacks[0].onLoaded(ad)
        runCurrent()
        val second = async { env.ads.show(host) }
        runCurrent()
        assertEquals(RewardedResult(false, false), second.await())
        assertFalse(first.isCompleted)
        assertEquals("2回目は読み込みもしない", 1, env.backend.callbacks.size)
        ad.events!!.onDismissed()
        runCurrent()
        assertEquals(RewardedResult(false, true), first.await())
    }

    @Test
    fun afterShowPreloadsNext() = runTest {
        val env = Env(this)
        val ad = FakeAd()
        val result = async { env.ads.show(host) }
        runCurrent()
        env.backend.callbacks[0].onLoaded(ad)
        runCurrent()
        assertEquals(1, env.backend.callbacks.size)
        ad.events!!.onDismissed()
        runCurrent()
        result.await()
        assertEquals("返した後に次の読み込みが始まる", 2, env.backend.callbacks.size)
    }

    @Test
    fun notConfiguredNeverTouchesSdk() = runTest {
        val env = Env(this, configured = false)
        assertFalse(env.ads.isEnabled)
        env.ads.preload()
        val result = async { env.ads.show(host) }
        runCurrent()
        assertEquals(RewardedResult(false, false), result.await())
        assertEquals(0, env.backend.callbacks.size)
        assertEquals(0, env.initCalls)
    }

    @Test
    fun acquireTimeoutReturnsNotPresented() = runTest {
        val env = Env(this)
        val result = async { env.ads.show(host) }
        runCurrent()
        advanceTimeBy(GoogleRewardedAds.ACQUIRE_TIMEOUT_MS - 1)
        runCurrent()
        assertFalse(result.isCompleted)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(RewardedResult(false, false), result.await())

        // 遅れて読み込みが終われば保持され、次の show で使われる(読み込みは増えない)。
        val ad = FakeAd()
        env.backend.callbacks[0].onLoaded(ad)
        runCurrent()
        val again = async { env.ads.show(host) }
        runCurrent()
        assertEquals(1, env.backend.callbacks.size)
        assertTrue(ad.log.contains("show"))
        ad.events!!.onDismissed()
        runCurrent()
        assertEquals(RewardedResult(false, true), again.await())
    }

    @Test
    fun ssvCustomDataIsDeviceId() = runTest {
        val env = Env(this)
        val ad = FakeAd()
        val result = async { env.ads.show(host) }
        runCurrent()
        env.backend.callbacks[0].onLoaded(ad)
        runCurrent()
        assertEquals(listOf("ssv:device-1:device-1", "show"), ad.log)
        ad.events!!.onDismissed()
        runCurrent()
        result.await()
    }

    @Test
    fun cancelledShowReleasesPresenting() = runTest {
        val env = Env(this)
        val ad1 = FakeAd()
        val first = async { env.ads.show(host) }
        runCurrent()
        env.backend.callbacks[0].onLoaded(ad1)
        runCurrent()
        assertTrue(ad1.log.contains("show"))
        first.cancel()
        runCurrent()

        // 取り消しのあとの show は「表示中」で弾かれず、表示まで進む(取り消し後の先読みの広告を使う)。
        val ad2 = FakeAd()
        val second = async { env.ads.show(host) }
        runCurrent()
        env.backend.callbacks.last().onLoaded(ad2)
        runCurrent()
        assertTrue(ad2.log.contains("show"))
        ad2.events!!.onDismissed()
        runCurrent()
        assertEquals(RewardedResult(false, true), second.await())
    }

    @Test
    fun stuckLoadIsAbandonedAfterTimeout() = runTest {
        val env = Env(this)
        env.ads.preload()
        runCurrent()
        assertEquals(1, env.backend.callbacks.size)
        advanceTimeBy(GoogleRewardedAds.LOAD_TIMEOUT_MS - 1)
        runCurrent()
        env.ads.preload()
        runCurrent()
        assertEquals("上限の前は新しく読み込まない", 1, env.backend.callbacks.size)
        advanceTimeBy(2)
        runCurrent()
        env.ads.preload()
        runCurrent()
        assertEquals("上限を過ぎたら次の preload で読み込み直す", 2, env.backend.callbacks.size)

        // 遅れて届いた1回目の広告は捨てる。2回目の広告だけが使われる。
        val late = FakeAd()
        env.backend.callbacks[0].onLoaded(late)
        env.ads.preload()
        runCurrent()
        assertEquals(2, env.backend.callbacks.size)
        val ad2 = FakeAd()
        env.backend.callbacks[1].onLoaded(ad2)
        val result = async { env.ads.show(host) }
        runCurrent()
        assertTrue(ad2.log.contains("show"))
        assertTrue(late.log.isEmpty())
        ad2.events!!.onDismissed()
        runCurrent()
        assertEquals(RewardedResult(false, true), result.await())
    }

    @Test
    fun cancelledScopeDoesNotLeaveLoadingBehind() = runTest {
        val env = Env(this)
        env.scopeJob.cancel()
        // 本体が走らずに取り消されても、読み込みの記録は残らず、待っている show は時間切れを待たずに返る。
        val result = async { env.ads.show(host) }
        runCurrent()
        assertTrue(result.isCompleted)
        assertEquals(0L, currentTime)
        assertEquals(RewardedResult(false, false), result.await())
        assertEquals(0, env.backend.callbacks.size)
    }
}
