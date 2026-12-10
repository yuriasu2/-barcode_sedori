package jp.sellira.sellerlens.ui.common

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private fun sec(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0): Double =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toEpochSecond().toDouble()
    private fun ms(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0): Long =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun yen() {
        assertEquals("¥1,500", Formatters.yen(1500.0))
        assertEquals("¥1,000", Formatters.yen(999.6))
        assertEquals("¥0", Formatters.yen(0.0))
    }

    @Test
    fun rankAxis() {
        assertEquals("9999", Formatters.rankAxis(9999.0))
        assertEquals("1万", Formatters.rankAxis(10000.0))
        assertEquals("10万", Formatters.rankAxis(100400.0))
        assertEquals("10.5万", Formatters.rankAxis(104900.0))
        assertEquals("15万", Formatters.rankAxis(150000.0))
    }

    @Test
    fun axisDate() {
        assertEquals("8/5", Formatters.axisDate(sec(2026, 8, 5), zone))
    }

    @Test
    fun ranks() {
        assertEquals("1,234,567位", Formatters.groupedRank(1234567))
        assertEquals("0位", Formatters.groupedRank(0))
        assertEquals("圏外", Formatters.groupedRank(null))
        assertEquals("1234位", Formatters.plainRank(1234))
        assertEquals("ランキング圏外", Formatters.plainRank(null))
    }

    @Test
    fun listPrice() {
        assertEquals("¥1,650", Formatters.listPrice(1650))
        assertEquals("-", Formatters.listPrice(null))
    }

    @Test
    fun releaseDate() {
        assertEquals("2025/6/17", Formatters.releaseDate("2025-06-17"))
        assertEquals("-", Formatters.releaseDate(null))
        assertEquals("-", Formatters.releaseDate("2019-5"))
        assertEquals("-", Formatters.releaseDate("abc"))
        assertEquals("-", Formatters.releaseDate("2019-05-30T00:00:00Z"))
        assertEquals("-", Formatters.releaseDate("2019-02-30"))
        assertEquals("-", Formatters.releaseDate("２０１９-０５-３０"))
    }

    @Test
    fun date() {
        assertEquals("2026/8/14", Formatters.date(ms(2026, 8, 14, 12), zone))
        assertEquals("-", Formatters.date(null, zone))
    }

    @Test
    fun historyDateTime() {
        assertEquals("8/5 14:03", Formatters.historyDateTime(ms(2026, 8, 5, 14, 3), zone))
        assertEquals("8/5 04:03", Formatters.historyDateTime(ms(2026, 8, 5, 4, 3), zone))
    }
}
