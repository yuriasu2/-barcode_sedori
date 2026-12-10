package jp.sellira.sellerlens.ui.chart

import jp.sellira.sellerlens.models.GraphData
import jp.sellira.sellerlens.ui.common.Formatters
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** 価格推移グラフの期間。[days] は「今日からの日数」で、0 は全期間。 */
enum class GraphRange(val days: Int, val label: String) {
    ONE_MONTH(30, "1ヶ月"),
    THREE_MONTHS(90, "3ヶ月"),
    ONE_YEAR(365, "1年"),
    ALL(0, "全期間"),
}

/** [time] はエポック秒。値 -1 は「データなし」を表す。 */
data class ChartPoint(val time: Double, val value: Double)

data class ChartSegment(val points: List<ChartPoint>)

data class AxisScale(val min: Double, val max: Double, val ticks: List<Double>)

/** 系列の種類。色は描画側が決める。 */
enum class SeriesKind { AMAZON, NEW, USED, RANK, NEW_COUNT, USED_COUNT, COLLECTIBLE_COUNT }

/** [value] は Y 軸(描画の座標)上の位置、[text] は表示する文字。 */
data class AxisLabel(val value: Double, val text: String)

/** [segments] の値は既に描画の Y 座標系(ランキングは価格の軸へ写した後)。 */
data class PlotSeries(val kind: SeriesKind, val segments: List<ChartSegment>)

/** 1つのグラフを描くのに必要なものすべて。[series] は描く順。 */
data class PlotModel(
    val domain: ClosedFloatingPointRange<Double>,
    val yMin: Double,
    val yMax: Double,
    val leftLabels: List<AxisLabel>,
    val rightLabels: List<AxisLabel>,
    val series: List<PlotSeries>,
)

object GraphMath {
    private const val DAY_SECONDS = 86400.0
    private const val NO_DATA = -1.0

    /**
     * 期間でフィルタした点。最後が有効値なら now まで延長し、窓の左端には直前の有効値を復元する。
     * 直前が -1 なら復元しない。rangeDays が 0 なら全点。
     */
    fun filteredPoints(raw: List<List<Double>>, now: Double, rangeDays: Int): List<ChartPoint> {
        val points = raw.mapNotNull { pair ->
            if (pair.size == 2) ChartPoint(pair[0], pair[1]) else null
        }.toMutableList()
        val last = points.lastOrNull()
        if (last != null && last.value != NO_DATA && last.time < now) {
            points.add(ChartPoint(now, last.value))
        }
        if (rangeDays <= 0) return points

        val windowStart = now - rangeDays * DAY_SECONDS
        val windowed = points.filter { it.time >= windowStart }.toMutableList()
        val lastBefore = points.lastOrNull { it.time < windowStart }
        if (lastBefore != null && lastBefore.value != NO_DATA) {
            windowed.add(0, ChartPoint(windowStart, lastBefore.value))
        }
        return windowed
    }

    /** -1 の位置で区切った線分。-1 の時刻に直前の値の終端点を足す。空 = 系列なし。 */
    fun segments(raw: List<List<Double>>, now: Double, rangeDays: Int): List<ChartSegment> {
        val result = mutableListOf<ChartSegment>()
        var current = mutableListOf<ChartPoint>()
        for (point in filteredPoints(raw, now, rangeDays)) {
            if (point.value == NO_DATA) {
                if (current.isEmpty()) continue
                current.add(ChartPoint(point.time, current.last().value))
                result.add(ChartSegment(current))
                current = mutableListOf()
            } else {
                current.add(point)
            }
        }
        if (current.isNotEmpty()) result.add(ChartSegment(current))
        return result
    }

    /** ステップ線の頂点。水平に進んでから垂直に動く(値が同じなら垂直の点は足さない)。 */
    fun stepVertices(points: List<ChartPoint>): List<ChartPoint> {
        val result = mutableListOf<ChartPoint>()
        for (point in points) {
            val prev = result.lastOrNull()
            if (prev != null && prev.value != point.value) {
                result.add(ChartPoint(point.time, prev.value))
            }
            result.add(point)
        }
        return result
    }

    /**
     * 履歴一覧のミニ順位グラフ。[rows] は [時刻(秒), 順位] で、[endSeconds] までの直近1年が対象。
     * 返す点は 0〜1 の正規化座標: [ChartPoint.time] は左端(1年前)が 0・右端([endSeconds])が 1、
     * [ChartPoint.value] は順位の数字が大きいほど上(0 に近い)で、全部同じ順位なら 0.5。
     * 順位が 0 以下の行で線を区切り、点が2つ未満の線は捨てる。線は階段状(水平→垂直)の頂点に直す。
     */
    fun miniRankSegments(
        rows: List<List<Double>>,
        endSeconds: Double,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<List<ChartPoint>> {
        val valid = rows.filter { it.size >= 2 && it[0].isFinite() && it[1].isFinite() }
        val ranks = valid.map { it[1] }.filter { it > 0 }
        val low = ranks.minOrNull() ?: return emptyList()
        val high = ranks.maxOrNull() ?: return emptyList()
        val start = Instant.ofEpochSecond(endSeconds.toLong()).atZone(zone).minusYears(1).toEpochSecond().toDouble()
        val duration = max(1.0, endSeconds - start)
        val result = mutableListOf<List<ChartPoint>>()
        var current = mutableListOf<ChartPoint>()
        fun flush() {
            if (current.size > 1) result.add(stepVertices(current))
            current = mutableListOf()
        }
        for (row in valid) {
            if (row[1] <= 0) {
                flush()
                continue
            }
            val y = if (high == low) 0.5 else 1 - (row[1] - low) / (high - low)
            current.add(ChartPoint((row[0] - start) / duration, y))
        }
        flush()
        return result
    }

    /** 共有する X 軸の範囲(エポック秒)。全期間は amazon/new/used/rank の最小時刻から now まで。 */
    fun xDomain(series: GraphData.Series, now: Double, rangeDays: Int): ClosedFloatingPointRange<Double> {
        if (rangeDays > 0) return (now - rangeDays * DAY_SECONDS)..now
        val minTime = (series.amazon + series.new + series.used + series.rank)
            .filter { it.size == 2 }
            .minOfOrNull { it[0] }
        if (minTime == null || minTime >= now) return (now - DAY_SECONDS)..now
        return minTime..now
    }

    /** 範囲を4等分した左4本。 */
    fun xTicks(domain: ClosedFloatingPointRange<Double>): List<Double> {
        val span = domain.endInclusive - domain.start
        return (0 until 4).map { domain.start + span * it / 4 }
    }

    /** 1・2・5 × 10^n の間隔で内外に丸めた軸。区間数が targetTicks を超えない最小の間隔を使う。 */
    fun niceScale(dataMin: Double, dataMax: Double, targetTicks: Int = 5): AxisScale {
        var lo = dataMin
        var hi = dataMax
        if (lo == hi) {
            val pad = max(abs(lo) * 0.05, 1.0)
            lo -= pad
            hi += pad
        }
        val maxRegions = max(targetTicks, 1)
        val rawStep = (hi - lo) / maxRegions
        val magnitudeExponent = floor(log10(rawStep)).toInt()
        val normalized = rawStep / 10.0.pow(magnitudeExponent)
        val multipliers = doubleArrayOf(1.0, 2.0, 5.0)
        fun step(index: Int): Double =
            multipliers[index % multipliers.size] * 10.0.pow(magnitudeExponent + index / multipliers.size)

        var candidateIndex = when {
            normalized < 1.5 -> 0
            normalized < 3 -> 1
            normalized < 7 -> 2
            else -> 3
        }
        var currentStep = step(candidateIndex)
        var niceMin = max(0.0, floor(lo / currentStep) * currentStep)
        var niceMax = ceil(hi / currentStep) * currentStep
        var regionCount = Math.round((niceMax - niceMin) / currentStep).toInt()
        while (regionCount > maxRegions) {
            candidateIndex += 1
            currentStep = step(candidateIndex)
            niceMin = max(0.0, floor(lo / currentStep) * currentStep)
            niceMax = ceil(hi / currentStep) * currentStep
            regionCount = Math.round((niceMax - niceMin) / currentStep).toInt()
        }

        val ticks = mutableListOf<Double>()
        var v = niceMin
        while (v <= niceMax + currentStep * 0.001) {
            ticks.add(v)
            v += currentStep
        }
        return AxisScale(niceMin, niceMax, ticks)
    }

    /**
     * 価格軸の区間数 [regions] にちょうど収まるランキング軸。目盛りが価格軸の横線と1対1で重なる。
     * [regions] が 1 未満、または間隔が見つからなければ null。
     */
    fun alignedRankScale(dataMin: Double, dataMax: Double, regions: Int): AxisScale? {
        if (regions < 1) return null
        var lo = dataMin
        var hi = dataMax
        if (lo == hi) {
            val pad = max(abs(lo) * 0.05, 1.0)
            lo = max(0.0, lo - pad)
            hi += pad
        }
        val multipliers = doubleArrayOf(1.0, 2.0, 5.0)
        val startExponent = floor(log10(max((hi - lo) / regions, 1.0))).toInt() - 1
        for (exponent in startExponent..(startExponent + 12)) {
            for (multiplier in multipliers) {
                val step = multiplier * 10.0.pow(exponent)
                val base = max(0.0, floor(lo / step) * step)
                if (base + step * regions >= hi) {
                    return AxisScale(
                        min = base,
                        max = base + step * regions,
                        ticks = (0..regions).map { base + step * it },
                    )
                }
            }
        }
        return null
    }

    /** ランキング値を価格軸の範囲へ線形に写す(順位の数字が大きいほど上。反転しない)。 */
    fun normalizeRank(rank: Double, rankScale: AxisScale, priceScale: AxisScale): Double {
        val rankSpan = rankScale.max - rankScale.min
        if (rankSpan == 0.0) return priceScale.min
        val ratio = (rank - rankScale.min) / rankSpan
        return priceScale.min + ratio * (priceScale.max - priceScale.min)
    }

    private fun plotSeries(kind: SeriesKind, raw: List<List<Double>>, now: Double, rangeDays: Int): PlotSeries? {
        val segs = segments(raw, now, rangeDays)
        return if (segs.isEmpty()) null else PlotSeries(kind, segs)
    }

    private fun values(series: List<PlotSeries>): List<Double> =
        series.flatMap { s -> s.segments.flatMap { seg -> seg.points.map { it.value } } }

    private fun mapValues(series: PlotSeries, transform: (Double) -> Double) = PlotSeries(
        series.kind,
        series.segments.map { seg -> ChartSegment(seg.points.map { ChartPoint(it.time, transform(it.value)) }) },
    )

    /**
     * 価格(Amazon・新品・中古)とランキングを重ねたグラフ。描く順は Amazon → 新品 → 中古 → ランキング。
     * 価格が1つも無くランキングだけなら実際の値のまま描き、右の軸だけ出す。全部空なら null。
     */
    fun mainPlot(series: GraphData.Series, now: Double, rangeDays: Int): PlotModel? {
        val domain = xDomain(series, now, rangeDays)
        val prices = listOfNotNull(
            plotSeries(SeriesKind.AMAZON, series.amazon, now, rangeDays),
            plotSeries(SeriesKind.NEW, series.new, now, rangeDays),
            plotSeries(SeriesKind.USED, series.used, now, rangeDays),
        )
        val rank = plotSeries(SeriesKind.RANK, series.rank, now, rangeDays)
        if (prices.isEmpty()) {
            if (rank == null) return null
            val rankValues = values(listOf(rank))
            val scale = niceScale(rankValues.min(), rankValues.max())
            return PlotModel(
                domain, scale.min, scale.max,
                leftLabels = emptyList(),
                rightLabels = scale.ticks.map { AxisLabel(it, Formatters.rankAxis(it)) },
                series = listOf(rank),
            )
        }
        val priceValues = values(prices)
        val priceScale = niceScale(priceValues.min(), priceValues.max())
        val leftLabels = priceScale.ticks.map { AxisLabel(it, Formatters.yen(it)) }
        var drawn = prices
        var rightLabels = emptyList<AxisLabel>()
        if (rank != null) {
            val rankValues = values(listOf(rank))
            val rankScale = alignedRankScale(rankValues.min(), rankValues.max(), priceScale.ticks.size - 1)
            if (rankScale != null && rankScale.max > rankScale.min) {
                drawn = prices + mapValues(rank) { normalizeRank(it, rankScale, priceScale) }
                rightLabels = priceScale.ticks.mapIndexed { i, y -> AxisLabel(y, Formatters.rankAxis(rankScale.ticks[i])) }
            }
        }
        return PlotModel(domain, priceScale.min, priceScale.max, leftLabels, rightLabels, drawn)
    }

    /** 出品者数のグラフ。描く順は 中古 → 新品 → コレクター。左の軸だけで、ラベルは整数。3系列とも空なら null。 */
    fun countPlot(series: GraphData.Series, now: Double, rangeDays: Int): PlotModel? {
        val counts = listOfNotNull(
            plotSeries(SeriesKind.USED_COUNT, series.usedCount, now, rangeDays),
            plotSeries(SeriesKind.NEW_COUNT, series.newCount, now, rangeDays),
            plotSeries(SeriesKind.COLLECTIBLE_COUNT, series.collectibleCount, now, rangeDays),
        )
        if (counts.isEmpty()) return null
        val all = values(counts)
        val scale = niceScale(all.min(), all.max())
        return PlotModel(
            xDomain(series, now, rangeDays), scale.min, scale.max,
            leftLabels = scale.ticks.map { AxisLabel(it, Math.round(it).toString()) },
            rightLabels = emptyList(),
            series = counts,
        )
    }
}
