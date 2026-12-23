package jp.sellira.sellerlens.ui.products

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.ui.chart.GraphRange
import jp.sellira.sellerlens.ui.chart.GraphRangeSegment
import jp.sellira.sellerlens.ui.chart.PriceHistoryChart
import jp.sellira.sellerlens.ui.common.ProductSummaryHeader
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.links.LinkButtonsRow
import jp.sellira.sellerlens.ui.links.LinkUrlBuilder
import jp.sellira.sellerlens.ui.offers.OffersPanels

private val CardShape = RoundedCornerShape(14.dp)

/**
 * 商品詳細(履歴の1行を押したとき)。スキャン時に保存した内容だけで描き、検索し直さない(通信しない)。
 * 上から ヘッダー → オファーのパネル → リンクボタン → グラフ。オファーは保存した値だけで描く(保存が無ければロック表示)。
 */
@Composable
fun ProductDetailScreen(
    item: ScanHistoryItem,
    container: AppContainer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val asin = item.asin ?: return
    val context = LocalContext.current
    Column(modifier = modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.products_back))
            }
            Text(
                text = stringResource(R.string.detail_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(end = 48.dp),
                textAlign = TextAlign.Center,
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ProductSummaryHeader(
                imageUrl = item.imageUrl,
                title = item.title,
                jan = item.isbn13 ?: item.scannedCode,
                asin = asin,
                salesRank = item.salesRank,
                listPrice = item.listPrice,
                releaseDate = item.releaseDate,
                dateLabel = stringResource(R.string.summary_scanned_date),
                dateMillis = item.scannedAt,
            )
            // オファーの保存が無い(Keepa 経路・連携前の履歴)ときはロック表示。ロック中だけ押せて、連携画面を開く。
            val locked = item.offersResult == null
            OffersPanels(
                offers = item.offersResult,
                locked = locked,
                simpleNew = item.prices?.new,
                simpleUsed = item.prices?.used,
                fallbackCounts = item.sellerCounts,
                onTap = { container.navigation.setOpensAmazonLink(true) },
                isActionable = locked,
            )
            // 詳細では設定に関わらず全種類(型番検索の設定も効かず、検索語は常にタイトル)。
            val isPro by container.entitlements.isPro.collectAsStateWithLifecycle()
            val purchaseItems by container.purchaseList.items.collectAsStateWithLifecycle()
            val affiliates by container.adsConfig.affiliates.collectAsStateWithLifecycle()
            LinkButtonsRow(
                kinds = LinkButtonKind.entries,
                asin = asin,
                keyword = LinkUrlBuilder.searchKeyword(item.title, null, false),
                onOpenLink = { openInBrowser(context, it) },
                purchaseState = container.purchaseEntry.buttonState(asin, isPro, purchaseItems),
                onPurchaseTap = { container.purchaseEntry.onTap(item) },
                rakutenAffiliateId = affiliates["rakuten"],
            )
            GraphSection(asin, container)
        }
    }
}

@Composable
private fun GraphSection(asin: String, container: AppContainer) {
    // 保存の有無が分かるまでは何も出さない(「表示できません」が一瞬出るのを避ける)。
    val hasLocal by produceState<Boolean?>(null, asin) { value = container.graphs.hasLocal(asin) }
    var range by rememberSaveable(asin) { mutableStateOf(GraphRange.THREE_MONTHS) }
    when (hasLocal) {
        true -> Surface(shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PriceHistoryChart(asin = asin, range = range, graphs = container.graphs, allowsRemoteFetch = false)
                GraphRangeSegment(selected = range, onSelect = { range = it })
            }
        }
        false -> Surface(shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.detail_graph_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        null -> Unit
    }
}
