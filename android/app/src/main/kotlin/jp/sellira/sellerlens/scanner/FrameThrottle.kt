package jp.sellira.sellerlens.scanner

/**
 * 解析の頻度を間引く。前回 true を返してから [intervalMillis] 未満なら false。
 * 解析スレッドの1本から使う想定だが、念のため同期する。
 */
class FrameThrottle(private val intervalMillis: Long, private val nowMillis: () -> Long) {
    private var lastAcquired: Long? = null

    @Synchronized
    fun tryAcquire(): Boolean {
        val now = nowMillis()
        val last = lastAcquired
        if (last != null && now - last < intervalMillis) return false
        lastAcquired = now
        return true
    }
}
