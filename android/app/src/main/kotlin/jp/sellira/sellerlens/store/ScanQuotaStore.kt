package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.models.QuotaInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 無料枠(1日あたりのユニット)のローカルミラー。iOS の ScanQuotaStore と同じ規則。
 * 最終的な判定はサーバーが行い、応答のたびに [apply] で是正する。日付は端末の日付で数える。
 * メインスレッド専用。
 */
class ScanQuotaStore(
    private val prefs: KeyValueStore,
    private val today: () -> String = { java.time.LocalDate.now().toString() },
) {
    data class State(
        val unitsRemaining: Int,
        val baseRemaining: Int,
        val adAvailable: Boolean,
        val capReached: Boolean,
        val baseDailyUnitsToday: Int,
        val ocrUsesToday: Int,
    ) {
        val canScanToday: Boolean get() = unitsRemaining > 0
        val canUseOcrToday: Boolean get() = ocrUsesToday < FREE_OCR_DAILY_LIMIT
    }

    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state.asStateFlow()

    private fun load(): State {
        val baseUnits = prefs.getInt(KEY_BASE_DAILY)?.takeIf { it >= 0 } ?: BASE_DAILY_UNITS
        val now = today()
        val ocr = ocrCountToday(now)
        return if (prefs.getString(KEY_DATE) == now) {
            State(
                unitsRemaining = prefs.getInt(KEY_UNITS) ?: baseUnits,
                baseRemaining = prefs.getInt(KEY_BASE) ?: baseUnits,
                adAvailable = prefs.getBoolean(KEY_AD) ?: true,
                capReached = prefs.getBoolean(KEY_CAP) ?: false,
                baseDailyUnitsToday = baseUnits,
                ocrUsesToday = ocr,
            )
        } else {
            freshDay(baseUnits, ocr)
        }
    }

    private fun freshDay(baseUnits: Int, ocr: Int) = State(
        unitsRemaining = baseUnits,
        baseRemaining = baseUnits,
        adAvailable = true,
        capReached = false,
        baseDailyUnitsToday = baseUnits,
        ocrUsesToday = ocr,
    )

    private fun ocrCountToday(now: String): Int =
        if (prefs.getString(KEY_OCR_DATE) == now) prefs.getInt(KEY_OCR_COUNT) ?: 0 else 0

    /** 日付が変わっていたら残量を基礎枠いっぱいに戻し、OCR の回数も読み直す。 */
    fun resetForNewDayIfNeeded() {
        val now = today()
        val current = _state.value
        if (prefs.getString(KEY_DATE) != now) {
            val fresh = freshDay(current.baseDailyUnitsToday, ocrCountToday(now))
            _state.value = fresh
            persist(fresh, now)
        } else {
            _state.value = current.copy(ocrUsesToday = ocrCountToday(now))
        }
    }

    /** サーバー応答の quota を反映する。null・unknown・unlimited のときは残量を変えない。 */
    fun apply(quota: QuotaInfo?) {
        // 設定値(limits)は残量とは別物なので、早期終了の前に取り込む。
        val limit = quota?.limits?.baseDailyUnits
        if (limit != null && limit >= 0) {
            _state.value = _state.value.copy(baseDailyUnitsToday = limit)
            prefs.put(KEY_BASE_DAILY, limit)
        }
        if (quota == null || quota.unknown == true || quota.unlimited == true) return

        resetForNewDayIfNeeded()
        val s = _state.value
        val next = s.copy(
            unitsRemaining = quota.unitsRemaining ?: s.unitsRemaining,
            baseRemaining = quota.baseRemaining ?: s.baseRemaining,
            adAvailable = quota.adAvailable ?: s.adAvailable,
            capReached = quota.capReached ?: s.capReached,
        )
        _state.value = next
        persist(next, today())
    }

    /** 応答を待たずにユニットを 1 つ減らす(0 未満にはしない)。 */
    fun consumeLocally() {
        resetForNewDayIfNeeded()
        val s = _state.value
        val next = s.copy(
            unitsRemaining = maxOf(0, s.unitsRemaining - 1),
            baseRemaining = maxOf(0, s.baseRemaining - 1),
        )
        _state.value = next
        persist(next, today())
    }

    /** OCR を 1 回記録する。上限の判定はしない(呼ぶ側が読み取り時に [State.canUseOcrToday] を見る)。 */
    fun recordOcrUse() {
        val now = today()
        val count = ocrCountToday(now) + 1
        prefs.put(KEY_OCR_DATE, now)
        prefs.put(KEY_OCR_COUNT, count)
        _state.value = _state.value.copy(ocrUsesToday = count)
    }

    private fun persist(s: State, date: String) {
        prefs.put(KEY_DATE, date)
        prefs.put(KEY_UNITS, s.unitsRemaining)
        prefs.put(KEY_BASE, s.baseRemaining)
        prefs.put(KEY_AD, s.adAvailable)
        prefs.put(KEY_CAP, s.capReached)
    }

    companion object {
        const val BASE_DAILY_UNITS = 5
        const val FREE_OCR_DAILY_LIMIT = 1

        private const val KEY_DATE = "scanQuota.date"
        private const val KEY_UNITS = "scanQuota.unitsRemaining"
        private const val KEY_BASE = "scanQuota.baseRemaining"
        private const val KEY_AD = "scanQuota.adAvailable"
        private const val KEY_CAP = "scanQuota.capReached"
        private const val KEY_OCR_DATE = "scanQuota.ocrDate"
        private const val KEY_OCR_COUNT = "scanQuota.ocrCount"
        private const val KEY_BASE_DAILY = "scanQuota.baseDailyUnitsFromServer"

        /** 読み間違いや該当商品なしでその日の1回が無くならないように、無料の OCR は商品(ASIN)が見つかったときだけ数える。 */
        fun shouldCountOcrUse(isOcr: Boolean, isPro: Boolean, asin: String?): Boolean =
            isOcr && !isPro && !asin.isNullOrEmpty()
    }
}
