package jp.sellira.sellerlens.ads

import android.content.Context
import com.google.android.libraries.ads.mobile.sdk.MobileAds
import com.google.android.libraries.ads.mobile.sdk.initialization.InitializationConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 広告 SDK(次世代 Google Mobile Ads SDK)の初期化を1回だけ行う。Pro の利用者では呼ばれない(呼ぶ側が判断する)。
 *
 * 初期化は SDK の要件でメインスレッド以外([Dispatchers.IO])で行う。複数のスレッドから同時に呼んでも1回だけ。
 * 例外・タイムアウトで失敗したときは落とさず、待っていた側には false を返す。失敗の後に次の呼び出しがあれば
 * やり直す(自動では再試行しない)。
 */
class AdsRuntime(
    private val appContext: Context,
    private val appId: String,
    private val scope: CoroutineScope,
    private val initTimeoutMs: Long = INIT_TIMEOUT_MS,
) {
    private val lock = Any()
    private var current: Deferred<Boolean>? = null
    private var failed: Deferred<Boolean>? = null

    /** 何度呼んでも初期化は1回。バックグラウンドのスレッドで行う。 */
    fun ensureInitialized() {
        start()
    }

    /** 初期化が終わるまで待つ(まだなら始める)。成功なら true、失敗(例外・時間切れ)なら false。 */
    suspend fun awaitInitialized(): Boolean = start().await()

    private fun start(): Deferred<Boolean> = synchronized(lock) {
        val existing = current
        // 失敗が確定したものだけやり直す。進行中・成功済みはそのまま使う。
        if (existing != null && existing !== failed) return existing
        val done = CompletableDeferred<Boolean>()
        current = done
        scope.launch(Dispatchers.IO) {
            val ok = initialize()
            if (!ok) synchronized(lock) { failed = done }
            done.complete(ok)
        }
        done
    }

    private suspend fun initialize(): Boolean {
        return try {
            val finished = CompletableDeferred<Unit>()
            val config = InitializationConfig.Builder(appId).build()
            MobileAds.initialize(appContext, config) { finished.complete(Unit) }
            // コールバックが返らないときに待ち続けない。
            withTimeoutOrNull(initTimeoutMs) { finished.await() } != null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    private companion object {
        const val INIT_TIMEOUT_MS = 30_000L
    }
}
