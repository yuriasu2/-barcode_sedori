package jp.sellira.sellerlens.ui.chart

import jp.sellira.sellerlens.models.GraphData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphPlotTest {
    private fun d(n: Int): Double = n * 86400.0
    private val now = d(100)
    private fun row(t: Double, v: Double) = listOf(t, v)

    private fun series(
        amazon: List<List<Double>> = emptyList(),
        used: List<List<Double>> = emptyList(),
        rank: List<List<Double>> = emptyList(),
        usedCount: List<List<Double>> = emptyList(),
        collectible: List<List<Double>> = emptyList(),
    ) = GraphData.Series(amazon, emptyList(), used, rank, usedCount = usedCount, collectibleCount = collectible)

    @Test
    fun mainPlot_メインの4系列が空なら出品者数があってもnull() {
        val s = series(usedCount = listOf(row(d(90), 5.0)))
        assertNull(GraphMath.mainPlot(s, now, 30))
        assertNotNull(GraphMath.countPlot(s, now, 30))
    }

    @Test
    fun mainPlot_価格とランキングは描く順で並び_ランキングは価格の軸へ写る() {
        val plot = GraphMath.mainPlot(
            series(
                amazon = listOf(row(d(80), 1000.0)),
                used = listOf(row(d(80), 2000.0)),
                rank = listOf(row(d(80), 12345.0)),
            ),
            now, 30,
        )!!
        assertEquals(listOf(SeriesKind.AMAZON, SeriesKind.USED, SeriesKind.RANK), plot.series.map { it.kind })
        assertEquals(plot.leftLabels.size, plot.rightLabels.size)
        assertEquals(plot.leftLabels.map { it.value }, plot.rightLabels.map { it.value })
        val rankValues = plot.series.last().segments.flatMap { it.points }.map { it.value }
        assertTrue(rankValues.all { it >= plot.yMin && it <= plot.yMax })
        assertEquals("¥1,000", plot.leftLabels.first { it.value == 1000.0 }.text)
    }

    @Test
    fun mainPlot_ランキングだけなら実際の値のまま右の軸だけ() {
        val plot = GraphMath.mainPlot(series(rank = listOf(row(d(80), 12345.0))), now, 30)!!
        assertTrue(plot.leftLabels.isEmpty())
        assertTrue(plot.rightLabels.isNotEmpty())
        assertEquals(12345.0, plot.series.single().segments.first().points.first().value, 0.0)
        assertTrue(plot.rightLabels.any { it.text.endsWith("万") })
    }

    @Test
    fun countPlot_中古_新品_コレクターの順で左の整数ラベルだけ() {
        val plot = GraphMath.countPlot(
            series(usedCount = listOf(row(d(80), 12.0)), collectible = listOf(row(d(80), 2.0))), now, 30,
        )!!
        assertEquals(listOf(SeriesKind.USED_COUNT, SeriesKind.COLLECTIBLE_COUNT), plot.series.map { it.kind })
        assertTrue(plot.rightLabels.isEmpty())
        assertTrue(plot.leftLabels.all { it.text.all { c -> c in '0'..'9' } })
        assertEquals(now, plot.domain.endInclusive, 0.0)
        assertEquals(d(70), plot.domain.start, 0.0)
    }

    @Test
    fun countPlot_3系列とも空ならnull() {
        assertNull(GraphMath.countPlot(series(amazon = listOf(row(d(80), 1000.0))), now, 30))
    }
}
