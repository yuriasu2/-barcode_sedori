package jp.sellira.sellerlens.ui.chart

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.GraphData
import jp.sellira.sellerlens.store.GraphRepository

private val MainHeight = 140.dp
private val CountHeight = 100.dp

private sealed interface LoadState {
    data object Loading : LoadState

    /** [now] はデータを受け取った時点(エポック秒)。描画のたびに取り直さない。 */
    data class Loaded(val data: GraphData, val now: Double) : LoadState

    data class Failed(val busyMessage: String?) : LoadState
}

/**
 * 価格・ランキング・出品者数のグラフ(表示だけ)。[asin] が変わるか「タップして再読み込み」で
 * [GraphRepository.load] を呼ぶ。[range] を変えても通信しない。
 */
@Composable
fun PriceHistoryChart(
    asin: String,
    range: GraphRange,
    graphs: GraphRepository,
    modifier: Modifier = Modifier,
    allowsRemoteFetch: Boolean = true,
    onQuotaExceeded: () -> Unit = {},
    onLoaded: () -> Unit = {},
) {
    var state by remember(asin) { mutableStateOf<LoadState>(LoadState.Loading) }
    var retryToken by remember(asin) { mutableIntStateOf(0) }
    val quotaCallback by rememberUpdatedState(onQuotaExceeded)
    val loadedCallback by rememberUpdatedState(onLoaded)

    LaunchedEffect(asin, retryToken, allowsRemoteFetch) {
        state = when (val result = graphs.load(asin, allowsRemoteFetch)) {
            is GraphRepository.Result.Loaded -> {
                loadedCallback()
                LoadState.Loaded(result.data, System.currentTimeMillis() / 1000.0)
            }
            is GraphRepository.Result.Failed -> LoadState.Failed(result.busyMessage)
            GraphRepository.Result.QuotaExceeded -> {
                quotaCallback()
                LoadState.Failed(null)
            }
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        when (val s = state) {
            LoadState.Loading -> Box(Modifier.fillMaxWidth().height(MainHeight), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 3.dp)
            }
            is LoadState.Failed -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MainHeight)
                    .clickable {
                        state = LoadState.Loading
                        retryToken += 1
                    },
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    s.busyMessage ?: stringResource(R.string.graph_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.graph_tap_to_reload),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            is LoadState.Loaded -> ChartsBody(s.data, s.now, range)
        }
    }
}

@Composable
private fun ChartsBody(data: GraphData, now: Double, range: GraphRange) {
    val main = remember(data, now, range) { GraphMath.mainPlot(data.series, now, range.days) }
    val counts = remember(data, now, range) { GraphMath.countPlot(data.series, now, range.days) }
    if (main == null) {
        Box(Modifier.fillMaxWidth().height(MainHeight), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.graph_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    Column {
        ChartCanvas(main, MainHeight)
        MainChartLegend()
        if (counts != null) {
            ChartCanvas(counts, CountHeight, Modifier.padding(top = 14.dp))
            CountChartLegend()
        }
    }
}
