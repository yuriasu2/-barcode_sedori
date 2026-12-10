package jp.sellira.sellerlens.ui.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R

/** 「価格とランキング」+ ランキング / Amazon / 新品 / 中古。常に全項目を出す。 */
@Composable
fun MainChartLegend(modifier: Modifier = Modifier) {
    ChartLegend(
        title = stringResource(R.string.graph_legend_main_title),
        items = listOf(
            SeriesKind.RANK to stringResource(R.string.graph_legend_rank),
            SeriesKind.AMAZON to stringResource(R.string.graph_legend_amazon),
            SeriesKind.NEW to stringResource(R.string.graph_legend_new),
            SeriesKind.USED to stringResource(R.string.graph_legend_used),
        ),
        modifier = modifier,
    )
}

/** 「出品者数」+ 中古 / 新品 / コレクター。 */
@Composable
fun CountChartLegend(modifier: Modifier = Modifier) {
    ChartLegend(
        title = stringResource(R.string.graph_legend_count_title),
        items = listOf(
            SeriesKind.USED_COUNT to stringResource(R.string.graph_legend_used),
            SeriesKind.NEW_COUNT to stringResource(R.string.graph_legend_new),
            SeriesKind.COLLECTIBLE_COUNT to stringResource(R.string.graph_legend_collectible),
        ),
        modifier = modifier,
    )
}

@Composable
private fun ChartLegend(title: String, items: List<Pair<SeriesKind, String>>, modifier: Modifier) {
    val dark = isDarkTheme()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val hGap = 12.dp
    val vGap = 2.dp
    // 1行に収まれば「左に見出し、右に項目」。収まらなければ項目を次の行へ折り返す(各行は右寄せ、見出しは1行目の左)。
    Layout(
        modifier = modifier.fillMaxWidth().padding(top = 2.dp),
        content = {
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = muted, maxLines = 1)
            for ((kind, label) in items) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(seriesColor(kind, dark, onSurface), CircleShape))
                    Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = muted, maxLines = 1, softWrap = false)
                }
            }
        },
    ) { measurables, constraints ->
        val maxW = constraints.maxWidth
        val gap = hGap.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(loose) }
        // 先頭が見出し。行ごとに貪欲に詰める(見出しは1行目に含める)。
        val lines = mutableListOf(mutableListOf(placeables[0]))
        var used = placeables[0].width
        for (item in placeables.drop(1)) {
            if (used + gap + item.width <= maxW) {
                lines.last().add(item)
                used += gap + item.width
            } else {
                lines.add(mutableListOf(item))
                used = item.width
            }
        }
        val lineHeights = lines.map { l -> l.maxOf { it.height } }
        val vGapPx = vGap.roundToPx()
        val totalH = lineHeights.sum() + vGapPx * (lines.size - 1)
        layout(maxW, totalH) {
            var y = 0
            lines.forEachIndexed { index, line ->
                val itemsOfLine = if (index == 0) line.drop(1) else line
                val itemsW = itemsOfLine.sumOf { it.width } + gap * (itemsOfLine.size - 1).coerceAtLeast(0)
                if (index == 0) line[0].placeRelative(0, y + (lineHeights[0] - line[0].height) / 2)
                var x = maxW - itemsW
                for (p in itemsOfLine) {
                    p.placeRelative(x, y + (lineHeights[index] - p.height) / 2)
                    x += p.width + gap
                }
                y += lineHeights[index] + vGapPx
            }
        }
    }
}
