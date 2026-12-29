package jp.sellira.sellerlens.ui.chart

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** 期待値は Swift Charts(日付の軸の自動目盛り)で同じ期間を描いて確かめたもの。 */
class ChartAxisTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val end = LocalDate.of(2026, 12, 29)

    private fun ticks(days: Long): List<LocalDate> {
        val last = end.atTime(12, 0).atZone(zone).toEpochSecond().toDouble()
        return chartXTicks((last - days * 86400)..last, zone).map {
            java.time.Instant.ofEpochSecond(it.toLong()).atZone(zone).toLocalDate()
        }
    }

    private fun d(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day)

    @Test
    fun 三十日は日曜始まりの週ごと() {
        assertEquals(listOf(d(2026, 12, 6), d(2026, 12, 13), d(2026, 12, 20), d(2026, 12, 27)), ticks(30))
    }

    @Test
    fun 九十日は月ごと() {
        assertEquals(listOf(d(2026, 10, 1), d(2026, 11, 1), d(2026, 12, 1)), ticks(90))
    }

    @Test
    fun 一年は三か月ごと() {
        assertEquals(listOf(d(2026, 3, 1), d(2026, 6, 1), d(2026, 9, 1), d(2026, 12, 1)), ticks(365))
    }

    @Test
    fun 七日は二日おき() {
        assertEquals(listOf(d(2026, 12, 24), d(2026, 12, 26), d(2026, 12, 28)), ticks(7))
    }
}
