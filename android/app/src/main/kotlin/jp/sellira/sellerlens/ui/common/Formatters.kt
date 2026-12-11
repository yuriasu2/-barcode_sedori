package jp.sellira.sellerlens.ui.common

import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** 数値・日付の表記。区切りと書式は Locale.JAPAN 固定、数字は半角。 */
object Formatters {
    private val isoDate = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")

    private fun grouped(value: Long): String =
        NumberFormat.getIntegerInstance(Locale.JAPAN).format(value)

    /** 桁区切りの整数。"1,200" / "-1,200"。 */
    fun amount(value: Long): String = grouped(value)

    /** "¥1,500"(小数は四捨五入)。 */
    fun yen(value: Double): String = "¥" + grouped(value.roundToLong())

    /** 軸用の短い順位表記。"9999" / "1万" / "10.5万"。 */
    fun rankAxis(value: Double): String {
        val intValue = value.roundToLong()
        if (intValue < 10000) return intValue.toString()
        val man = intValue / 10000.0
        if (abs(man - man.roundToLong()) < 0.05) return "${man.roundToLong()}万"
        return String.format(Locale.JAPAN, "%.1f万", man)
    }

    /** "8/5"。 */
    fun axisDate(epochSeconds: Double, zone: ZoneId): String {
        val d = Instant.ofEpochSecond(epochSeconds.toLong()).atZone(zone)
        return "${d.monthValue}/${d.dayOfMonth}"
    }

    /** "1,234位" / "圏外"。 */
    fun groupedRank(rank: Int?): String = rank?.let { "${grouped(it.toLong())}位" } ?: "圏外"

    /** "1234位" / "ランキング圏外"。 */
    fun plainRank(rank: Int?): String = rank?.let { "${it}位" } ?: "ランキング圏外"

    /** "¥1,650" / "-"。 */
    fun listPrice(price: Int?): String = price?.let { "¥" + grouped(it.toLong()) } ?: "-"

    /** "2025-06-17" → "2025/6/17"。書式が違えば "-"。 */
    fun releaseDate(iso: String?): String {
        if (iso == null || !isoDate.matches(iso)) return "-"
        val d = try {
            LocalDate.parse(iso)
        } catch (_: java.time.format.DateTimeParseException) {
            return "-"
        }
        return "${d.year}/${d.monthValue}/${d.dayOfMonth}"
    }

    /** "2026/8/14" / "-"。 */
    fun date(epochMillis: Long?, zone: ZoneId): String {
        if (epochMillis == null) return "-"
        val d = Instant.ofEpochMilli(epochMillis).atZone(zone)
        return "${d.year}/${d.monthValue}/${d.dayOfMonth}"
    }

    /** "8/5 14:03"。 */
    fun historyDateTime(epochMillis: Long, zone: ZoneId): String {
        val d = Instant.ofEpochMilli(epochMillis).atZone(zone)
        return String.format(Locale.JAPAN, "%d/%d %02d:%02d", d.monthValue, d.dayOfMonth, d.hour, d.minute)
    }
}
