package jp.sellira.sellerlens.ui.chart

import jp.sellira.sellerlens.models.GraphData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GraphMathTest {
    private fun d(n: Int): Double = n * 86400.0
    private fun p(t: Double, v: Double) = ChartPoint(t, v)
    private val now = d(100)

    private fun row(t: Double, v: Double) = listOf(t, v)

    private fun series(
        amazon: List<List<Double>> = emptyList(),
        new: List<List<Double>> = emptyList(),
        used: List<List<Double>> = emptyList(),
        rank: List<List<Double>> = emptyList(),
        newCount: List<List<Double>> = emptyList(),
    ) = GraphData.Series(amazon, new, used, rank, newCount = newCount)

    @Test
    fun filteredPoints_窓左端に直前値を復元し右端をnowまで延長する() {
        assertEquals(
            listOf(p(d(70), 1200.0), p(d(100), 1200.0)),
            GraphMath.filteredPoints(listOf(row(d(10), 1000.0), row(d(50), 1200.0)), now, 30),
        )
    }

    @Test
    fun filteredPoints_直前が無効なら復元しない() {
        assertEquals(
            listOf(p(d(90), 800.0), p(d(100), 800.0)),
            GraphMath.filteredPoints(listOf(row(d(10), 1000.0), row(d(50), -1.0), row(d(90), 800.0)), now, 30),
        )
    }

    @Test
    fun filteredPoints_最後が無効なら延長しない() {
        assertEquals(
            listOf(p(d(70), 1000.0), p(d(95), -1.0)),
            GraphMath.filteredPoints(listOf(row(d(10), 1000.0), row(d(95), -1.0)), now, 30),
        )
    }

    @Test
    fun filteredPoints_窓の前の点が無効だけなら空() {
        assertEquals(emptyList<ChartPoint>(), GraphMath.filteredPoints(listOf(row(d(10), -1.0)), now, 30))
    }

    @Test
    fun filteredPoints_全期間は全点と右端延長() {
        assertEquals(
            listOf(p(d(10), 500.0), p(d(20), -1.0), p(d(30), 700.0), p(d(100), 700.0)),
            GraphMath.filteredPoints(
                listOf(row(d(10), 500.0), row(d(20), -1.0), row(d(30), 700.0)), now, 0,
            ),
        )
    }

    @Test
    fun filteredPoints_長さ2でない行は捨てる() {
        assertEquals(
            listOf(p(d(10), 500.0), p(d(100), 500.0)),
            GraphMath.filteredPoints(listOf(row(d(10), 500.0), listOf(d(20))), now, 0),
        )
    }

    @Test
    fun filteredPoints_空は空() {
        assertEquals(emptyList<ChartPoint>(), GraphMath.filteredPoints(emptyList(), now, 30))
    }

    @Test
    fun segments_無効の時刻に終端点を足して区切る() {
        assertEquals(
            listOf(
                ChartSegment(listOf(p(d(10), 500.0), p(d(20), 500.0))),
                ChartSegment(listOf(p(d(30), 700.0), p(d(100), 700.0))),
            ),
            GraphMath.segments(listOf(row(d(10), 500.0), row(d(20), -1.0), row(d(30), 700.0)), now, 0),
        )
    }

    @Test
    fun segments_先頭の無効は捨てる() {
        assertEquals(
            listOf(ChartSegment(listOf(p(d(10), 500.0), p(d(100), 500.0)))),
            GraphMath.segments(listOf(row(d(5), -1.0), row(d(10), 500.0)), now, 0),
        )
    }

    @Test
    fun segments_無効が連続しても空の区間を作らない() {
        assertEquals(
            listOf(
                ChartSegment(listOf(p(d(0), 5.0), p(d(10), 5.0))),
                ChartSegment(listOf(p(d(30), 7.0), p(d(100), 7.0))),
            ),
            GraphMath.segments(
                listOf(row(d(0), 5.0), row(d(10), -1.0), row(d(20), -1.0), row(d(30), 7.0)), now, 0,
            ),
        )
    }

    @Test
    fun segments_有効値が無ければ空() {
        assertEquals(
            emptyList<ChartSegment>(),
            GraphMath.segments(listOf(row(d(10), -1.0), row(d(20), -1.0)), now, 0),
        )
    }

    @Test
    fun stepVertices_水平に進んでから垂直() {
        assertEquals(
            listOf(p(0.0, 5.0), p(10.0, 5.0), p(10.0, 7.0), p(20.0, 7.0)),
            GraphMath.stepVertices(listOf(p(0.0, 5.0), p(10.0, 7.0), p(20.0, 7.0))),
        )
    }

    @Test
    fun stepVertices_空と1点() {
        assertEquals(emptyList<ChartPoint>(), GraphMath.stepVertices(emptyList()))
        assertEquals(listOf(p(1.0, 2.0)), GraphMath.stepVertices(listOf(p(1.0, 2.0))))
    }

    @Test
    fun xDomain_期間指定() {
        assertEquals(d(110)..d(200), GraphMath.xDomain(series(), d(200), 90))
    }

    @Test
    fun xDomain_全期間は4系列の最小時刻_出品者数は見ない() {
        val s = series(
            amazon = listOf(row(d(30), 1.0)),
            new = listOf(row(d(10), 1.0)),
            used = listOf(row(d(50), 1.0)),
            rank = listOf(row(d(20), 1.0)),
            newCount = listOf(row(d(1), 1.0)),
        )
        assertEquals(d(10)..d(200), GraphMath.xDomain(s, d(200), 0))
    }

    @Test
    fun xDomain_全期間で4系列とも空なら直近1日() {
        assertEquals(d(199)..d(200), GraphMath.xDomain(series(), d(200), 0))
    }

    private fun assertScale(min: Double, max: Double, ticks: List<Double>, actual: AxisScale) {
        assertEquals(min, actual.min, 1e-9)
        assertEquals(max, actual.max, 1e-9)
        assertEquals(ticks.size, actual.ticks.size)
        ticks.zip(actual.ticks).forEach { (e, a) -> assertEquals(e, a, 1e-9) }
    }

    @Test
    fun niceScale_表の全行() {
        assertScale(1000.0, 3000.0, listOf(1000.0, 1500.0, 2000.0, 2500.0, 3000.0), GraphMath.niceScale(1000.0, 3000.0))
        assertScale(1000.0, 3000.0, listOf(1000.0, 1500.0, 2000.0, 2500.0, 3000.0), GraphMath.niceScale(1234.0, 2980.0))
        assertScale(460.0, 540.0, listOf(460.0, 480.0, 500.0, 520.0, 540.0), GraphMath.niceScale(500.0, 500.0))
        assertScale(0.0, 1.0, listOf(0.0, 0.5, 1.0), GraphMath.niceScale(0.0, 0.0))
        assertScale(
            0.0, 100000.0, listOf(0.0, 20000.0, 40000.0, 60000.0, 80000.0, 100000.0),
            GraphMath.niceScale(100.0, 100000.0),
        )
        assertScale(2.0, 10.0, listOf(2.0, 4.0, 6.0, 8.0, 10.0), GraphMath.niceScale(2.0, 9.0))
    }

    private fun assertRank(min: Double, max: Double, step: Double, actual: AxisScale?) {
        assertNotNull(actual)
        actual!!
        assertEquals(min, actual.min, 1e-9)
        assertEquals(max, actual.max, 1e-9)
        actual.ticks.forEachIndexed { i, t -> assertEquals(min + step * i, t, 1e-9) }
        assertEquals(step, actual.ticks[1] - actual.ticks[0], 1e-9)
    }

    @Test
    fun alignedRankScale_表の全行() {
        val a = GraphMath.alignedRankScale(1200.0, 85000.0, 4)
        assertRank(0.0, 200000.0, 50000.0, a)
        assertEquals(5, a!!.ticks.size)
        assertRank(2.0, 4.0, 0.5, GraphMath.alignedRankScale(3.0, 3.0, 4))
        assertRank(46000.0, 56000.0, 2000.0, GraphMath.alignedRankScale(50000.0, 50000.0, 5))
        assertRank(0.0, 20.0, 5.0, GraphMath.alignedRankScale(1.0, 9.0, 4))
        assertRank(100000.0, 600000.0, 100000.0, GraphMath.alignedRankScale(120000.0, 480000.0, 5))
        assertNull(GraphMath.alignedRankScale(1.0, 2.0, 0))
    }

    @Test
    fun normalizeRank_順位が大きいほど上_反転しない() {
        val rank = AxisScale(0.0, 200000.0, emptyList())
        val price = AxisScale(1000.0, 3000.0, emptyList())
        assertEquals(1500.0, GraphMath.normalizeRank(50000.0, rank, price), 1e-9)
        assertEquals(3000.0, GraphMath.normalizeRank(200000.0, rank, price), 1e-9)
    }

    // ミニ順位グラフ(1年 = 2025-01-01〜2026-01-01 の UTC)
    private val utc = java.time.ZoneId.of("UTC")
    private val miniEnd = 1767225600.0 // 2026-01-01T00:00:00Z
    private val miniStart = 1735689600.0 // 2025-01-01T00:00:00Z

    @Test
    fun miniRankSegments_順位が大きいほど上で点をそのまま直線でつなぐ() {
        val mid = (miniStart + miniEnd) / 2
        val segments = GraphMath.miniRankSegments(
            listOf(row(miniStart, 100.0), row(mid, 300.0), row(miniEnd, 200.0)), miniEnd, utc,
        )
        assertEquals(1, segments.size)
        val points = segments[0]
        // 100 → 300(最大が y=0)→ 200。階段の頂点は足さず、3点のまま。
        assertEquals(3, points.size)
        assertEquals(0.0, points[0].time, 1e-9)
        assertEquals(1.0, points[0].value, 1e-9)
        assertEquals(0.5, points[1].time, 1e-9)
        assertEquals(0.0, points[1].value, 1e-9)
        assertEquals(1.0, points[2].time, 1e-9)
        assertEquals(0.5, points[2].value, 1e-9)
    }

    @Test
    fun miniRankSegments_順位が0以下で線を区切り点が1つの線は捨てる() {
        val t = { n: Int -> miniStart + n * 86400.0 }
        val segments = GraphMath.miniRankSegments(
            listOf(row(t(1), 100.0), row(t(2), 200.0), row(t(3), -1.0), row(t(4), 150.0), row(t(5), 0.0)),
            miniEnd, utc,
        )
        assertEquals(1, segments.size)
    }

    @Test
    fun miniRankSegments_全部同じ順位なら真ん中で有効な順位が無ければ空() {
        val flat = GraphMath.miniRankSegments(listOf(row(miniStart + 100, 50.0), row(miniStart + 200, 50.0)), miniEnd, utc)
        assertEquals(listOf(0.5), flat.single().map { it.value }.distinct())
        assertEquals(emptyList<List<ChartPoint>>(), GraphMath.miniRankSegments(listOf(row(miniStart + 100, -1.0)), miniEnd, utc))
        assertEquals(emptyList<List<ChartPoint>>(), GraphMath.miniRankSegments(emptyList(), miniEnd, utc))
    }

    @Test
    fun 期間の切替は短い順で先頭が1週間() {
        assertEquals(listOf("1週間", "1ヶ月", "3ヶ月", "1年", "全期間"), GraphRange.entries.map { it.label })
        assertEquals(7, GraphRange.ONE_WEEK.days)
    }

    @Test
    fun filteredPoints_1週間は7日前の左端に直前値を復元する() {
        assertEquals(
            listOf(p(d(93), 1000.0), p(d(96), 1200.0), p(d(100), 1200.0)),
            GraphMath.filteredPoints(
                listOf(row(d(10), 1000.0), row(d(96), 1200.0)), now, GraphRange.ONE_WEEK.days,
            ),
        )
    }
}
