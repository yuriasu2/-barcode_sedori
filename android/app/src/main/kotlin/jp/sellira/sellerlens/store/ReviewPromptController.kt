package jp.sellira.sellerlens.store

/**
 * レビュー依頼のカウンタと判定(iOS 版 ReviewPromptController と同じ保存キー)。
 * アプリは「依頼した」ことしか記録できない(実際に表示されたかは Google Play の判断)。
 * 複数の画面・Store から呼ばれうるので、保存値の読み書きは1つのロックで直列化する。
 */
class ReviewPromptController(
    private val prefs: KeyValueStore,
    private val currentVersion: String,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val today: () -> String = { java.time.LocalDate.now().toString() },
) {
    private val lock = Any()

    /** 直近のネガティブイベントの時刻。再起動をまたいで持ち越す意味が無いのでメモリにだけ持つ。 */
    private var lastNegativeEventAtMs: Long? = null
    private var launchTriggerChecked = false

    /** 起動のたびに呼ぶ。暦日が変わっていたときだけ起動日数を進める。 */
    fun recordLaunch() = synchronized(lock) {
        val day = today()
        if (prefs.getString(LAST_ACTIVE_DAY) == day) return@synchronized
        prefs.put(LAST_ACTIVE_DAY, day)
        increment(ACTIVE_DAY_COUNT)
    }

    fun recordSearchSucceeded() = synchronized(lock) { increment(SEARCH_COUNT) }

    /** 仕入れリストへの追加(段階4が呼ぶ)。数えるだけ。 */
    fun recordPurchaseListAdd() = synchronized(lock) { increment(PURCHASE_ADD_COUNT) }

    /** 一括出品の全件成功(段階4が呼ぶ)。数えるだけ。 */
    fun recordBulkListingSuccess() = synchronized(lock) { increment(BULK_LISTING_SUCCESS_COUNT) }

    /** エラー・告知など満足度が下がっていそうな瞬間に呼ぶ。保存しない。 */
    fun recordNegativeEvent() = synchronized(lock) { lastNegativeEventAtMs = nowMs() }

    /** 1プロセスにつき最初の1回だけ true。 */
    fun shouldCheckLaunchTrigger(): Boolean = synchronized(lock) {
        if (launchTriggerChecked) return@synchronized false
        launchTriggerChecked = true
        true
    }

    /** 対象なら「依頼した」記録(履歴と版)を残して true。対象外なら何も記録しない。 */
    fun consumeEligibility(): Boolean = synchronized(lock) {
        val now = nowMs()
        val snapshot = ReviewPromptPolicy.Snapshot(
            searchCount = prefs.getInt(SEARCH_COUNT) ?: 0,
            activeDayCount = prefs.getInt(ACTIVE_DAY_COUNT) ?: 0,
            lastNegativeEventAtMs = lastNegativeEventAtMs,
            requestHistoryMs = readHistory(),
            lastRequestedVersion = prefs.getString(LAST_REQUESTED_VERSION),
        )
        if (!ReviewPromptPolicy.isEligible(snapshot, currentVersion, now)) return@synchronized false
        val kept = (snapshot.requestHistoryMs + now).filter { it > now - ReviewPromptPolicy.YEAR_WINDOW_MS }
        prefs.put(REQUEST_HISTORY, kept.joinToString(","))
        prefs.put(LAST_REQUESTED_VERSION, currentVersion)
        true
    }

    private fun increment(key: String) {
        prefs.put(key, (prefs.getInt(key) ?: 0) + 1)
    }

    /** 壊れた値(数字でない項目)は無視する。 */
    private fun readHistory(): List<Long> =
        prefs.getString(REQUEST_HISTORY).orEmpty().split(",").mapNotNull { it.trim().toLongOrNull() }

    private companion object {
        const val SEARCH_COUNT = "review.searchCount"
        const val ACTIVE_DAY_COUNT = "review.activeDayCount"
        const val LAST_ACTIVE_DAY = "review.lastActiveDay"
        const val REQUEST_HISTORY = "review.requestHistory"
        const val LAST_REQUESTED_VERSION = "review.lastRequestedVersion"
        const val PURCHASE_ADD_COUNT = "review.purchaseAddCount"
        const val BULK_LISTING_SUCCESS_COUNT = "review.bulkListingSuccessCount"
    }
}
