package jp.sellira.sellerlens.ads

import android.content.Context
import com.google.android.libraries.ads.mobile.sdk.MobileAds
import com.google.android.libraries.ads.mobile.sdk.initialization.InitializationConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 広告 SDK(次世代 Google Mobile Ads SDK)の初期化を管理する。Pro の利用者では呼ばれない(呼ぶ側が判断する)。
 *
 * - アプリ ID が空(リリースビルドで `admob.appId` 未設定)なら初期化を一切呼ばず、[awaitInitialized] はすぐ false。
 * - 初期化は SDK の要件でメインスレッド以外([ioDispatcher])で、1回だけ行う。複数のスレッドから同時に呼んでも1回。
 * - 待つ側([awaitInitialized])は最大 [initTimeoutMs] で false を返す。時間切れでも初期化は呼び直さず続け、
 *   一度時間切れになった初期化に対する次の待ちは、待たずにすぐ false。遅れて完了したら以後はすぐ true。
 * - 初期化が例外を投げたら、次の呼び出しでやり直す。1プロセスで合計 [MAX_ATTEMPTS] 回まで、以後はすぐ false。
 * - 待つ側が取り消されても、ほかの待ち手や次の呼び出しには影響しない。
 */
class AdsRuntime(
    private val appContext: Context,
    private val appId: String,
    private val scope: CoroutineScope,
    private val initTimeoutMs: Long = INIT_TIMEOUT_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val initialize: (Context, String, onDone: () -> Unit) -> Unit = ::initializeMobileAds,
) {
    /** アプリ ID が設定されているか。false なら広告 SDK は動かさず、AdMob の枠は置かない。 */
    val isConfigured: Boolean = appId.isNotBlank()

    private class Attempt {
        val result = CompletableDeferred<Boolean>()

        @Volatile
        var timedOut = false
    }

    private val lock = Any()
    private var current: Attempt? = null
    private var attempts = 0
    private var succeeded = false

    /** 何度呼んでも初期化は1回。バックグラウンドのスレッドで行う。 */
    fun ensureInitialized() {
        synchronized(lock) { beginLocked() }
    }

    /** 初期化が終わるまで最大 [initTimeoutMs] 待つ(まだなら始める)。成功なら true、失敗・時間切れ・未設定なら false。 */
    suspend fun awaitInitialized(): Boolean {
        if (!isConfigured) return false
        val attempt = synchronized(lock) {
            if (succeeded) return true
            beginLocked()
        } ?: return false
        if (attempt.timedOut) return false
        val result = withTimeoutOrNull(initTimeoutMs) { attempt.result.await() }
        if (result == null) {
            attempt.timedOut = true
            return false
        }
        return result
    }

    /** ロックの中で呼ぶ。進行中の試行を返し、無ければ(失敗の後で回数が残っていれば)新しく始める。成功済み・上限・未設定は null。 */
    private fun beginLocked(): Attempt? {
        if (!isConfigured || succeeded) return null
        current?.let { if (!it.result.isCompleted) return it }
        if (attempts >= MAX_ATTEMPTS) return null
        attempts++
        val attempt = Attempt()
        current = attempt
        scope.launch(ioDispatcher) {
            try {
                initialize(appContext, appId) {
                    synchronized(lock) { succeeded = true }
                    attempt.result.complete(true)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                attempt.result.complete(false)
                throw e
            } catch (_: Throwable) {
                attempt.result.complete(false)
            }
        }.invokeOnCompletion { cause ->
            // 呼ぶ前にスコープが取り消されたとき、待ち手を残さない(正常終了ではコールバックを待つので触らない)。
            if (cause != null) attempt.result.complete(false)
        }
        return attempt
    }

    companion object {
        const val INIT_TIMEOUT_MS = 30_000L

        /** 初期化が例外を投げたときの試行の上限(1プロセスの合計)。 */
        const val MAX_ATTEMPTS = 3
    }
}

private fun initializeMobileAds(context: Context, appId: String, onDone: () -> Unit) {
    val config = InitializationConfig.Builder(appId).build()
    MobileAds.initialize(context, config) { onDone() }
}
