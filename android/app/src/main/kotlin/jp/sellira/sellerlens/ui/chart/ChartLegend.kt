package jp.sellira.sellerlens.ui.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = muted, maxLines = 1)
        Spacer(Modifier.weight(1f))
        for ((kind, label) in items) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(seriesColor(kind, dark, onSurface), CircleShape))
                Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = muted, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
            }
        }
    }
}
