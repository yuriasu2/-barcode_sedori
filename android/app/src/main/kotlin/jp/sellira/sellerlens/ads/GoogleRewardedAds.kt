package jp.sellira.sellerlens.ads

import com.google.android.libraries.ads.mobile.sdk.common.AdLoadCallback
import com.google.android.libraries.ads.mobile.sdk.common.AdRequest
import com.google.android.libraries.ads.mobile.sdk.common.FullScreenContentError
import com.google.android.libraries.ads.mobile.sdk.common.LoadAdError
import com.google.android.libraries.ads.mobile.sdk.rewarded.OnUserEarnedRewardListener
import com.google.android.libraries.ads.mobile.sdk.rewarded.RewardedAd
import com.google.android.libraries.ads.mobile.sdk.rewarded.RewardedAdEventCallback
import com.google.android.libraries.ads.mobile.sdk.rewarded.ServerSideVerificationOptions
import jp.sellira.sellerlens.billing.PurchaseHost
import jp.sellira.sellerlens.models.AdSlot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Google のリワード広告。保持する広告は1つ(iOS の RewardedAdManager と同じ規則)。
 *
 * - [preload] は、有効で・読み込み中でも表示中でもなく・保持していないときだけ、裏で読み込む。失敗しても何も知らせない。
 * - [show] は読み込み中なら二重に読み込まず、同じ読み込みの完了を待つ。広告を得るまで(初期化 + 読み込み)の待ちは
 *   [ACQUIRE_TIMEOUT_MS] まで。過ぎたら `(false, false)`。裏の読み込みは続き、終われば次回のために保持する。
 * - 得た広告は1回しか出せないので、保持を空にしてから出す。「報酬を得た」は覚えておくだけにして、**閉じたとき**に返す。
 *   結果を返すのは必ず1回(閉じた・表示失敗の通知が重なっても、呼び出し側の取り消しでも)。
 * - 状態は [lock] で守る。SDK のコールバックは任意のスレッドから来うる(読み込み完了はバックグラウンドで来た)。
 *   [show] の再開は呼び出し側のコンテキスト(メイン)で行われる。
 *
 * SDK の型に触るのは [SdkRewardedAdBackend] だけ。
 */
class GoogleRewardedAds internal constructor(
    private val isConfigured: Boolean,
    private val awaitInitialized: suspend () -> Boolean,
    private val backend: RewardedAdBackend,
    private val slots: () -> Map<String, AdSlot>,
    private val deviceId: String,
    private val isDebug: Boolean,
    private val scope: CoroutineScope,
    private val acquireTimeoutMs: Long = ACQUIRE_TIMEOUT_MS,
    private val loadTimeoutMs: Long = LOAD_TIMEOUT_MS,
) : RewardedAds {

    constructor(
        runtime: AdsRuntime,
        slots: () -> Map<String, AdSlot>,
        deviceId: String,
        isDebug: Boolean,
        scope: CoroutineScope,
    ) : this(
        isConfigured = runtime.isConfigured,
        awaitInitialized = runtime::awaitInitialized,
        backend = SdkRewardedAdBackend,
        slots = slots,
        deviceId = deviceId,
        isDebug = isDebug,
        scope = scope,
    )

    override val isEnabled: Boolean get() = AdsConfigStore.ENABLED && isConfigured

    private val lock = Any()
    private var held: LoadedRewardedAd? = null

    /** 読み込み1回分。完了([done])は成功・失敗・時間切れのどれでも立つ。 */
    private class Load {
        val done = CompletableDeferred<Unit>()

        @Volatile
        var job: Job? = null
    }

    /** 進行中の読み込み。無ければ null。 */
    private var loading: Load? = null
    private var presenting = false

    override fun preload() {
        if (!isEnabled) return
        val load = synchronized(lock) {
            if (held != null || loading != null || presenting) return
            newLoadLocked()
        }
        launchLoad(load)
    }

    override suspend fun show(host: PurchaseHost): RewardedResult {
        if (!isEnabled) return NOT_PRESENTED
        synchronized(lock) {
            if (presenting) return NOT_PRESENTED
            presenting = true
        }
        var presented = false
        try {
            val ad = withTimeoutOrNull(acquireTimeoutMs) { acquire() } ?: return NOT_PRESENTED
            presented = true
            return present(ad, host)
        } finally {
            synchronized(lock) { presenting = false }
            if (presented) preload()
        }
    }

    /** 保持中の広告か、読み込み中・これから始める読み込みの結果を取り出す。得られなければ null。 */
    private suspend fun acquire(): LoadedRewardedAd? {
        var started: Load? = null
        val wait = synchronized(lock) {
            held?.let {
                held = null
                return it
            }
            loading ?: newLoadLocked().also { started = it }
        }
        // 外部の SDK を呼ぶ読み込みは、lock の外で始める。
        started?.let(::launchLoad)
        wait.done.await()
        return synchronized(lock) { held.also { held = null } }
    }

    /** ロックの中で呼ぶ。読み込みの記録だけを作る(始めるのは [launchLoad])。 */
    private fun newLoadLocked(): Load = Load().also { loading = it }

    /** この読み込みを終わらせる。すでに時間切れなどで放棄されていたら、届いた広告は捨てる(二重に保持しない)。 */
    private fun finish(load: Load, ad: LoadedRewardedAd?) {
        synchronized(lock) {
            if (loading === load) {
                loading = null
                if (ad != null) held = ad
            }
        }
        load.done.complete(Unit)
        load.job?.cancel()
    }

    private fun launchLoad(load: Load) {
        val job = scope.launch {
            try {
                val unitId = rewardedUnitId(slots(), isDebug)
                if (unitId == null || !awaitInitialized()) return@launch finish(load, null)
                backend.load(
                    unitId,
                    object : RewardedAdBackend.Callback {
                        override fun onLoaded(ad: LoadedRewardedAd) = finish(load, ad)
                        override fun onFailed() = finish(load, null)
                    },
                )
                // コールバックが来ないまま残らないよう、上限で放棄する(待っている show はすでに戻っている)。
                delay(loadTimeoutMs)
                finish(load, null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                finish(load, null)
            }
        }
        load.job = job
        if (load.done.isCompleted) job.cancel()
        // 本体が始まる前に scope が取り消されたときも、読み込みの記録を残さない。
        job.invokeOnCompletion { cause -> if (cause != null) finish(load, null) }
    }

    private suspend fun present(ad: LoadedRewardedAd, host: PurchaseHost): RewardedResult =
        suspendCancellableCoroutine { cont ->
            val returned = AtomicBoolean(false)
            val earned = AtomicBoolean(false)

            fun finish(result: RewardedResult) {
                if (returned.compareAndSet(false, true)) cont.resume(result)
            }
            try {
                // サーバーが読むのは customData だけ。X-Device-Id と同じ値でなければ付与されない。
                ad.setServerSideVerification(userId = deviceId, customData = deviceId)
                ad.show(
                    host,
                    object : LoadedRewardedAd.Events {
                        override fun onEarned() {
                            earned.set(true)
                        }

                        override fun onDismissed() = finish(RewardedResult(earned.get(), true))
                        override fun onFailed() = finish(NOT_PRESENTED)
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                finish(NOT_PRESENTED)
            }
        }

    companion object {
        /** 広告を得るまで(初期化 + 読み込み)の待ちの上限。表示中の時間には付けない(動画は長い)。 */
        const val ACQUIRE_TIMEOUT_MS = 15_000L

        /** 読み込み1回の上限。過ぎたら放棄し、次の preload / show で新しく読み込む(遅れて届いた広告は捨てる)。 */
        const val LOAD_TIMEOUT_MS = 60_000L

        private val NOT_PRESENTED = RewardedResult(earnedReward = false, didPresent = false)
    }
}

/** 読み込み済みの広告1つ。SDK の型を隠す薄い層(テストで差し替える)。 */
internal interface LoadedRewardedAd {
    fun setServerSideVerification(userId: String, customData: String)

    /** メインスレッドで呼ぶ。結果は [events] へ(任意のスレッドから、重なって来うる)。 */
    fun show(host: PurchaseHost, events: Events)

    interface Events {
        fun onEarned()
        fun onDismissed()
        fun onFailed()
    }
}

/** 広告の読み込み。SDK の型を隠す薄い層(テストで差し替える)。 */
internal interface RewardedAdBackend {
    fun load(unitId: String, callback: Callback)

    interface Callback {
        fun onLoaded(ad: LoadedRewardedAd)
        fun onFailed()
    }
}

private object SdkRewardedAdBackend : RewardedAdBackend {
    override fun load(unitId: String, callback: RewardedAdBackend.Callback) {
        RewardedAd.load(
            AdRequest.Builder(unitId).build(),
            object : AdLoadCallback<RewardedAd> {
                override fun onAdLoaded(ad: RewardedAd) = callback.onLoaded(SdkLoadedRewardedAd(ad))
                override fun onAdFailedToLoad(adError: LoadAdError) = callback.onFailed()
            },
        )
    }
}

private class SdkLoadedRewardedAd(private val ad: RewardedAd) : LoadedRewardedAd {
    override fun setServerSideVerification(userId: String, customData: String) {
        ad.setServerSideVerificationOptions(ServerSideVerificationOptions(userId, customData))
    }

    override fun show(host: PurchaseHost, events: LoadedRewardedAd.Events) {
        ad.adEventCallback = object : RewardedAdEventCallback {
            override fun onAdDismissedFullScreenContent() = events.onDismissed()
            override fun onAdFailedToShowFullScreenContent(fullScreenContentError: FullScreenContentError) = events.onFailed()
        }
        ad.show(host.activity(), OnUserEarnedRewardListener { events.onEarned() })
    }
}
