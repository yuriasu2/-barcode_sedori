package jp.sellira.sellerlens.ui.chart

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * X 軸の目盛り(エポック秒)。iOS の Swift Charts が日付の軸に自動で付ける目盛りと同じ並び方:
 * 期間の始まりを単位(日・週・月・年)の頭へ切り下げ、そこから一定の間隔で進む。
 */
internal fun chartXTicks(domain: ClosedFloatingPointRange<Double>, zone: ZoneId): List<Double> {
    fun date(seconds: Double) = Instant.ofEpochSecond(seconds.toLong()).atZone(zone).toLocalDate()
    val start = date(domain.start)
    val days = (domain.endInclusive - domain.start) / 86400.0

    val month = start.withDayOfMonth(1)
    val week = start.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
    val step: (Long) -> LocalDate = when {
        days <= 5 -> { k -> start.plusDays(k) }
        days <= 12 -> { k -> start.plusDays(2 * k) }
        days <= 35 -> { k -> week.plusWeeks(k) }
        days <= 82 -> { k -> week.plusWeeks(2 * k) }
        days <= 210 -> { k -> month.plusMonths(k) }
        days <= 330 -> { k -> month.plusMonths(2 * k) }
        days <= 600 -> { k -> month.plusMonths(3 * k) }
        days <= 1050 -> { k -> month.plusMonths(6 * k) }
        days <= 2500 -> { k -> LocalDate.of(start.year, 1, 1).plusYears(k) }
        days <= 5000 -> { k -> LocalDate.of(start.year, 1, 1).plusYears(2 * k) }
        else -> { k -> LocalDate.of(start.year - start.year % 5, 1, 1).plusYears(5 * k) }
    }
    return generateSequence(1L) { it + 1 }
        .map { step(it).atStartOfDay(zone).toEpochSecond().toDouble() }
        .takeWhile { it <= domain.endInclusive }
        .filter { it >= domain.start }
        .toList()
}
