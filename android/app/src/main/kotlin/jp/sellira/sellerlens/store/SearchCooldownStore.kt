package jp.sellira.sellerlens.store

import kotlin.math.ceil
import kotlin.math.max

/**
 * スキャンと手入力で共有する「最後に検索した時刻」。どちらの経路で検索してもクールダウンが続くよう、
 * 1か所で持つ。メインスレッド専用。端末の時計の変更に影響されないよう単調増加の時計を使う。
 */
class SearchCooldownStore(
    private val nowMillis: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private var lastSearchAt: Long? = null
    private var lastScanStartedAt: Long? = null

    /** 直近のスキャン開始と、その1つ前の開始との間隔。最初のスキャンまでは null。 */
    var msSincePreviousScan: Long? = null
        private set

    /** 検索を実際に始めるときに呼ぶ。混雑後の再試行はクールダウンに数えないが、スキャンには数えるので別に持つ。 */
    fun markScanStarted() {
        val now = nowMillis()
        msSincePreviousScan = lastScanStartedAt?.let { now - it }
        lastScanStartedAt = now
    }

    /** 残り秒数。0 なら検索してよい。残りがわずかでも最低 1 秒として返す。 */
    fun remainingSeconds(cooldownSeconds: Double): Int {
        val last = lastSearchAt ?: return 0
        val elapsed = (nowMillis() - last) / 1000.0
        if (elapsed >= cooldownSeconds) return 0
        return max(1, ceil(cooldownSeconds - elapsed).toInt())
    }

    fun markSearched() {
        lastSearchAt = nowMillis()
    }
}
