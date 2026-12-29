package jp.sellira.sellerlens.ui.products

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.store.GraphArchive
import jp.sellira.sellerlens.ui.chart.ChartPoint
import jp.sellira.sellerlens.ui.chart.GraphMath
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val ChartWidth = 50.dp
private val ChartHeight = 31.2.dp

private sealed interface MiniState {
    data object Loading : MiniState
    data object Missing : MiniState
    data class Ready(val segments: List<List<ChartPoint>>) : MiniState
}

/**
 * 履歴一覧の行に出す、直近1年の保存済みランキングの形(軸・数値なし)。行が表示されたときにだけ読む
 * ([GraphArchive.yearlyRank] は IO 上で動く)。保存が終わった ASIN は読み直す。
 */
@Composable
fun MiniRankChart(asin: String, archive: GraphArchive, modifier: Modifier = Modifier) {
    var state by remember(asin) { mutableStateOf<MiniState>(MiniState.Loading) }
    var reloadToken by remember(asin) { mutableIntStateOf(0) }

    LaunchedEffect(asin, archive) {
        archive.stored.collect { if (it == asin) reloadToken += 1 }
    }
    LaunchedEffect(asin, archive, reloadToken) {
        val end = System.currentTimeMillis() / 1000.0
        val rows = archive.yearlyRank(asin, end)
        state = if (rows == null) {
            MiniState.Missing
        } else {
            val segments = withContext(Dispatchers.Default) { GraphMath.miniRankSegments(rows, end) }
            if (segments.isEmpty()) MiniState.Missing else MiniState.Ready(segments)
        }
    }

    val description = when (state) {
        MiniState.Loading -> stringResource(R.string.mini_chart_loading_description)
        MiniState.Missing -> stringResource(R.string.mini_chart_missing_description)
        is MiniState.Ready -> stringResource(R.string.mini_chart_description)
    }
    // iOS の .secondary.opacity(0.55)(secondary は不透明度 0.6)。
    val colors = IosTheme.colors
    val gridColor = colors.secondaryLabel.copy(alpha = colors.secondaryLabel.alpha * 0.55f)
    val rankColor = colors.green
    Box(
        modifier = modifier.size(ChartWidth, ChartHeight).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        when (val s = state) {
            is MiniState.Ready -> Canvas(Modifier.size(ChartWidth, ChartHeight)) { drawChart(s.segments, gridColor, rankColor) }
            else -> Box(
                Modifier.size(ChartWidth, ChartHeight).background(colors.secondaryBackground),
                contentAlignment = Alignment.Center,
            ) {
                IosText(
                    text = stringResource(if (s == MiniState.Loading) R.string.mini_chart_loading else R.string.mini_chart_missing),
                    style = IosTheme.type.caption2.copy(fontSize = 10.sp, lineHeight = 12.sp),
                    color = colors.secondaryLabel,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 外枠・横線4本・点線の縦線4本を背面に描いてから、ランキングの線(緑・1dp)を描く。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawChart(segments: List<List<ChartPoint>>, gridColor: Color, rankColor: Color) {
    val half = 0.5.dp.toPx()
    val left = half
    val top = half
    val width = (size.width - 2 * half).coerceAtLeast(0f)
    val height = (size.height - 2 * half).coerceAtLeast(0f)
    drawRect(gridColor, Offset(left, top), androidx.compose.ui.geometry.Size(width, height), style = Stroke(0.8.dp.toPx()))
    for (i in 1..4) {
        val y = top + height * i / 5
        drawLine(gridColor, Offset(left, y), Offset(left + width, y), strokeWidth = 0.6.dp.toPx())
    }
    val dash = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx()))
    for (i in 1..4) {
        val x = left + width * i / 5
        drawLine(gridColor, Offset(x, top), Offset(x, top + height), strokeWidth = 0.6.dp.toPx(), pathEffect = dash)
    }
    val path = Path()
    for (segment in segments) {
        segment.forEachIndexed { index, point ->
            val x = left + point.time.toFloat() * width
            val y = top + point.value.toFloat() * height
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
    }
    drawPath(path, rankColor, style = Stroke(1.dp.toPx()))
}
