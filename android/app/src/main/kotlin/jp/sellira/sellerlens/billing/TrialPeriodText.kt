package jp.sellira.sellerlens.billing

private val PERIOD = Regex("^P(\\d+)([DWMY])$")

/** ISO 8601 の期間(`P7D` など)を「7日間」の形にする。読めない値は null。 */
fun trialPeriodText(iso: String?): String? {
    val m = PERIOD.matchEntire(iso ?: return null) ?: return null
    val n = m.groupValues[1].toLongOrNull() ?: return null
    return when (m.groupValues[2]) {
        "D" -> "${n}日間"
        "W" -> "${n * 7}日間"
        "M" -> "${n}か月間"
        "Y" -> "${n}年間"
        else -> null
    }
}
