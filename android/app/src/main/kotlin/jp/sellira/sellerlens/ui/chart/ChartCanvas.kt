package jp.sellira.sellerlens.ui.chart

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.common.Formatters
import java.time.ZoneId

/** 系列の色(ライト / ダーク)。中古は文字色に追従する。 */
internal fun seriesColor(kind: SeriesKind, dark: Boolean, onSurface: Color): Color = when (kind) {
    SeriesKind.AMAZON -> if (dark) Color(0xFFFF9F0A) else Color(0xFFFF9500)
    SeriesKind.NEW, SeriesKind.NEW_COUNT -> if (dark) Color(0xFF0A84FF) else Color(0xFF007AFF)
    SeriesKind.USED, SeriesKind.USED_COUNT -> onSurface
    SeriesKind.RANK -> if (dark) Color(0xFF30D158) else Color(0xFF34C759)
    SeriesKind.COLLECTIBLE_COUNT -> Color(0xFF87C7FA)
}

@Composable
internal fun isDarkTheme(): Boolean = isSystemInDarkTheme()

private class LabelLayouts(
    val left: List<Pair<AxisLabel, TextLayoutResult>>,
    val right: List<Pair<AxisLabel, TextLayoutResult>>,
    val x: List<Pair<Double, TextLayoutResult>>,
)

/**
 * 階段状の線グラフ1枚(価格とランキング、または出品者数)。操作は無い。
 * 軸の文字の測定は [model] が変わったときだけ、線の組み立ては大きさが変わったときだけ行う。
 */
@Composable
fun ChartCanvas(model: PlotModel, height: Dp, modifier: Modifier = Modifier) {
    val dark = isDarkTheme()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val gridColor = onSurface.copy(alpha = 0.15f)
    val measurer = rememberTextMeasurer()
    val labelStyle = remember(labelColor) { TextStyle(fontSize = 9.sp, color = labelColor) }
    val labels = remember(model, labelStyle) {
        val zone = ZoneId.systemDefault()
        LabelLayouts(
            left = model.leftLabels.map { it to measurer.measure(it.text, labelStyle) },
            right = model.rightLabels.map { it to measurer.measure(it.text, labelStyle) },
            x = GraphMath.xTicks(model.domain).map { it to measurer.measure(Formatters.axisDate(it, zone), labelStyle) },
        )
    }
    val colors = remember(model, dark, onSurface) {
        model.series.map { seriesColor(it.kind, dark, onSurface) }
    }
    val steps = remember(model) {
        model.series.map { s -> s.segments.map { GraphMath.stepVertices(it.points) } }
    }

    Box(
        modifier = modifier.fillMaxWidth().height(height).drawWithCache {
            // 大きさ・データ・色が変わったときだけここが走る。スクロール中の再描画は onDrawBehind だけ。
            val gap = 4.dp.toPx()
            val leftW = (labels.left.maxOfOrNull { it.second.size.width } ?: 0).let { if (it > 0) it + gap else 0f }
            val rightW = (labels.right.maxOfOrNull { it.second.size.width } ?: 0).let { if (it > 0) it + gap else 0f }
            val textH = labels.x.firstOrNull()?.second?.size?.height?.toFloat() ?: 0f
            val plot = Rect(
                left = leftW,
                top = textH / 2f + 1.dp.toPx(),
                right = size.width - rightW,
                bottom = size.height - textH - 3.dp.toPx(),
            )
            if (plot.width <= 0f || plot.height <= 0f) return@drawWithCache onDrawBehind { }
            val xSpan = model.domain.endInclusive - model.domain.start
            val ySpan = model.yMax - model.yMin
            fun px(t: Double) = plot.left + ((t - model.domain.start) / xSpan).toFloat() * plot.width
            fun py(v: Double) = plot.bottom - ((v - model.yMin) / ySpan).toFloat() * plot.height

            val hLines = (model.leftLabels + model.rightLabels).map { py(it.value) }.distinct()
            val leftAt = labels.left.map { (l, layout) -> layout to Offset(plot.left - gap - layout.size.width, py(l.value) - layout.size.height / 2f) }
            val rightAt = labels.right.map { (l, layout) -> layout to Offset(plot.right + gap, py(l.value) - layout.size.height / 2f) }
            val xAt = labels.x.map { (t, layout) -> px(t) to (layout to Offset(px(t) + 2.dp.toPx(), plot.bottom + 3.dp.toPx())) }

            class Built(val line: Path, val area: Path?, val color: Color)
            val built = ArrayList<Built>()
            model.series.forEachIndexed { i, s ->
                for (vertices in steps[i]) {
                    if (vertices.size < 2) continue
                    val line = Path()
                    vertices.forEachIndexed { j, p ->
                        if (j == 0) line.moveTo(px(p.time), py(p.value)) else line.lineTo(px(p.time), py(p.value))
                    }
                    val area = if (s.kind == SeriesKind.AMAZON) {
                        Path().apply {
                            addPath(line)
                            lineTo(px(vertices.last().time), plot.bottom)
                            lineTo(px(vertices.first().time), plot.bottom)
                            close()
                        }
                    } else null
                    built.add(Built(line, area, colors[i]))
                }
            }
            val stroke = Stroke(width = 1.dp.toPx())

            onDrawBehind {
                for (y in hLines) drawLine(gridColor, Offset(plot.left, y), Offset(plot.right, y), 1f)
                for ((layout, at) in leftAt) drawText(layout, topLeft = at)
                for ((layout, at) in rightAt) drawText(layout, topLeft = at)
                for ((x, la) in xAt) {
                    drawLine(gridColor, Offset(x, plot.top), Offset(x, plot.bottom), 1f)
                    drawText(la.first, topLeft = la.second)
                }
                clipRect(plot.left, plot.top - 1f, plot.right, plot.bottom + 1f) {
                    for (b in built) {
                        b.area?.let { drawPath(it, b.color.copy(alpha = 0.15f)) }
                        drawPath(b.line, b.color, style = stroke)
                    }
                }
            }
        },
    )
}
