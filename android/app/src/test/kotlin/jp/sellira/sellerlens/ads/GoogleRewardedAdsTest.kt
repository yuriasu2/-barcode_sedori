package jp.sellira.sellerlens.ads

import jp.sellira.sellerlens.billing.PurchaseHost
import jp.sellira.sellerlens.models.AdSlot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
        val backend = FakeBackend()
        var initCalls = 0
        val ads = GoogleRewardedAds(
            isConfigured = configured,
            awaitInitialized = { initCalls++; initOk },
            backend = backend,
            slots = { emptyMap<String, AdSlot>() },
            deviceId = "device-1",
            isDebug = true,
            scope = scope.backgroundScope,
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
        assertEquals(RewardedResult(false, false), result.await())
    }

    @Test
    fun initFailureReturnsNotPresentedWithoutLoading() = runTest {
        val env = Env(this, initOk = false)
        val result = async { env.ads.show(host) }
        runCurrent()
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
}
