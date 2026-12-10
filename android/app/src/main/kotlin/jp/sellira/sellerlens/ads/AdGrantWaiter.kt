package jp.sellira.sellerlens.ads

import jp.sellira.sellerlens.models.QuotaInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * 広告の報酬(サーバーが Google の通知を受けて付与する)が残量に反映されるのを待つ。
 * 期限(開始 + [timeoutMs])まで、「[intervalMs] 待つ → [fetchQuota](失敗は無視して次へ)→ [apply] →
 * [unitsRemaining] が [before] より増えたら true」を繰り返す。期限を過ぎたら false。
 */
suspend fun waitForAdGrant(
    before: Int,
    fetchQuota: suspend () -> QuotaInfo,
    apply: (QuotaInfo) -> Unit,
    unitsRemaining: () -> Int,
    timeoutMs: Long = 12_000,
    intervalMs: Long = 1_000,
    nowMs: () -> Long = System::currentTimeMillis,
    pause: suspend (Long) -> Unit = { delay(it) },
): Boolean {
    val deadline = nowMs() + timeoutMs
    while (nowMs() < deadline) {
        pause(intervalMs)
        val info = try {
            fetchQuota()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            continue
        }
        apply(info)
        if (unitsRemaining() > before) return true
    }
    return false
}
