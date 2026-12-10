package jp.sellira.sellerlens.models

/** 利益アラートの粗利・定価超えの対象コンディション(iOS の ProfitAlertCondition)。 */
enum class ProfitAlertTarget(val wire: String) {
    NEW("new"),
    USED("used"),
    BOTH("both"),
    ;

    companion object {
        /** 読めない値は [BOTH](iOS と同じ)。 */
        fun fromWire(value: String?): ProfitAlertTarget = entries.firstOrNull { it.wire == value } ?: BOTH
    }
}

/** 利益アラートの設定(iOS の SettingsStore の profitAlert* と同じ項目・既定値)。 */
data class ProfitAlertSettings(
    val enabled: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val marginEnabled: Boolean = false,
    val marginThreshold: Int = 300,
    val purchaseCost: Int = 0,
    val targetCondition: ProfitAlertTarget = ProfitAlertTarget.BOTH,
    val rankEnabled: Boolean = false,
    val rankThreshold: Int = 100_000,
    val sellerCountEnabled: Boolean = false,
    val sellerCountNewThreshold: Int = 10,
    val sellerCountUsedThreshold: Int = 10,
    val listPriceEnabled: Boolean = false,
)

/** [grossMargin] は粗利(円)。算出できないとき(利益アラート無効・データ欠落)は null。 */
data class ProfitAlertVerdict(val isTriggered: Boolean, val grossMargin: Double?)

/**
 * 利益アラートの判定(iOS の ProfitAlertEvaluator と同じ純関数)。
 * 判定は AND。有効な条件がデータ欠落で判定できなければ不成立。
 * ただし定価条件だけは定価が無ければ数えず、判定した条件が 0 件なら発火しない。
 */
object ProfitAlertEvaluator {
    fun evaluate(settings: ProfitAlertSettings, result: SearchResult): ProfitAlertVerdict {
        if (!settings.enabled) return ProfitAlertVerdict(isTriggered = false, grossMargin = null)

        val grossMargin = breakEven(result, settings.targetCondition)?.let { it - settings.purchaseCost }

        var evaluated = 0
        var allSatisfied = true

        if (settings.marginEnabled) {
            evaluated++
            if (grossMargin == null || grossMargin < settings.marginThreshold) allSatisfied = false
        }

        if (settings.rankEnabled) {
            evaluated++
            val rank = result.salesRank
            if (rank == null || rank > settings.rankThreshold) allSatisfied = false
        }

        if (settings.sellerCountEnabled) {
            // 基準が 1 以上の側だけを判定する(0 以下は「判定しない」)。両方判定しなければ数えない。
            val newActive = settings.sellerCountNewThreshold >= 1
            val usedActive = settings.sellerCountUsedThreshold >= 1
            if (newActive || usedActive) {
                evaluated++
                val counts = result.profitInputs?.sellerCounts
                if (newActive) {
                    val count = counts?.new
                    if (count == null || count > settings.sellerCountNewThreshold) allSatisfied = false
                }
                if (usedActive) {
                    val count = counts?.used
                    if (count == null || count > settings.sellerCountUsedThreshold) allSatisfied = false
                }
            }
        }

        if (settings.listPriceEnabled) {
            val listPrice = result.profitInputs?.listPrice
            if (listPrice != null) {
                evaluated++
                val sellPrice = sellPrice(result, settings.targetCondition)
                if (sellPrice == null || sellPrice < listPrice) allSatisfied = false
            }
        }

        return ProfitAlertVerdict(isTriggered = evaluated > 0 && allSatisfied, grossMargin = grossMargin)
    }

    private fun breakEven(result: SearchResult, target: ProfitAlertTarget): Double? {
        val b = result.profitInputs?.breakEven ?: return null
        return when (target) {
            ProfitAlertTarget.NEW -> b.new
            ProfitAlertTarget.USED -> b.used
            ProfitAlertTarget.BOTH -> listOfNotNull(b.new, b.used).maxOrNull()
        }
    }

    private fun sellPrice(result: SearchResult, target: ProfitAlertTarget): Int? {
        val p = result.prices ?: return null
        return when (target) {
            ProfitAlertTarget.NEW -> p.new
            ProfitAlertTarget.USED -> p.used
            ProfitAlertTarget.BOTH -> listOfNotNull(p.new, p.used).maxOrNull()
        }
    }
}

/** 数値入力欄の文字の整え方。 */
object ProfitAlertInput {
    const val MAX_DIGITS = 9

    /** 数字以外を除き、先頭から [MAX_DIGITS] 桁まで。 */
    fun sanitize(text: String): String = text.filter { it in '0'..'9' }.take(MAX_DIGITS)

    /** 確定。空なら直前の値のまま。 */
    fun commit(text: String, previous: Int): Int {
        val digits = sanitize(text)
        return if (digits.isEmpty()) previous else digits.toInt()
    }
}
