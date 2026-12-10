package jp.sellira.sellerlens.store

/**
 * レビュー依頼を出してよいかの判定(iOS 版 ReviewPromptController の Policy と同じ値)。
 * 純粋な関数だけで、保存や時計には触れない。
 */
object ReviewPromptPolicy {
    const val MIN_SEARCH_COUNT = 10
    const val MIN_ACTIVE_DAY_COUNT = 2
    const val NEGATIVE_EVENT_COOLDOWN_MS = 5 * 60 * 1000L
    const val REQUEST_COOLDOWN_MS = 120L * 24 * 60 * 60 * 1000
    const val MAX_REQUESTS_PER_YEAR = 2
    const val YEAR_WINDOW_MS = 365L * 24 * 60 * 60 * 1000

    data class Snapshot(
        val searchCount: Int,
        val activeDayCount: Int,
        val lastNegativeEventAtMs: Long?,
        val requestHistoryMs: List<Long>,
        val lastRequestedVersion: String?,
    )

    fun isEligible(s: Snapshot, currentVersion: String, nowMs: Long): Boolean {
        if (s.searchCount < MIN_SEARCH_COUNT) return false
        if (s.activeDayCount < MIN_ACTIVE_DAY_COUNT) return false
        val negativeAt = s.lastNegativeEventAtMs
        if (negativeAt != null && nowMs - negativeAt < NEGATIVE_EVENT_COOLDOWN_MS) return false
        val last = s.requestHistoryMs.maxOrNull()
        if (last != null && nowMs - last < REQUEST_COOLDOWN_MS) return false
        if (s.requestHistoryMs.count { it > nowMs - YEAR_WINDOW_MS } >= MAX_REQUESTS_PER_YEAR) return false
        if (s.lastRequestedVersion == currentVersion) return false
        return true
    }
}
