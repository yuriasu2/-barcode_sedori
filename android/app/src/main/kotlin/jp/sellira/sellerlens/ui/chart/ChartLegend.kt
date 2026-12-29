package jp.sellira.sellerlens.ui.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme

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

/** 見出しを2行にするときは、iOS と同じく語の切れ目で折る(「価格と/ランキング」)。 */
private val TitleBreak = LineBreak(LineBreak.Strategy.Simple, LineBreak.Strictness.Default, LineBreak.WordBreak.Phrase)

@Composable
private fun ChartLegend(title: String, items: List<Pair<SeriesKind, String>>, modifier: Modifier) {
    val dark = IosTheme.colors.isDark
    val onSurface = IosTheme.colors.label
    val muted = IosTheme.colors.secondaryLabel
    val style = IosTheme.type.caption2.copy(fontWeight = FontWeight.Bold)
    val hGap = 16.dp
    val vGap = 2.dp
    // 1行に収まれば「左に見出し、右に項目」。少し足りないときは iOS の HStack と同じく見出しだけを2行にする
    // (商品詳細の「価格と/ランキング」)。それでも足りなければ項目を次の行へ折り返す(各行は右寄せ、見出しは1行目の左)。
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            IosText(title, style = style.copy(lineBreak = TitleBreak), color = muted, maxLines = 2)
            for ((kind, label) in items) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(seriesColor(kind, dark, onSurface), CircleShape))
                    IosText(label, style = style, color = muted, maxLines = 1)
                }
            }
        },
    ) { measurables, constraints ->
        val maxW = constraints.maxWidth
        val gap = hGap.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val others = measurables.drop(1).map { it.measure(loose) }
        val titleW = measurables[0].maxIntrinsicWidth(Constraints.Infinity)
        // 見出しと項目の間は、iOS では Spacer(最小 8)とその両側の間隔が入る。
        val spacer = 8.dp.roundToPx()
        val titleRoom = maxW - others.sumOf { it.width } - gap * (others.size - 1) - gap * 2 - spacer
        val squeezed = titleRoom < titleW && titleRoom >= titleW * 7 / 10
        val head = measurables[0].measure(if (squeezed) loose.copy(maxWidth = titleRoom) else loose)
        val placeables = listOf(head) + others
        // 先頭が見出し。行ごとに貪欲に詰める(見出しは1行目に含める)。
        val lines = mutableListOf(mutableListOf(head))
        var used = if (squeezed) titleRoom else head.width
        for (item in placeables.drop(1)) {
            val needed = used + gap + item.width + if (lines.size == 1 && lines[0].size == 1) gap + spacer else 0
            if (needed <= maxW) {
                lines.last().add(item)
                used = needed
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
