package jp.sellira.sellerlens.ui.products

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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
import jp.sellira.sellerlens.ui.ios.IosNavBar
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.LocalTabBarInset
import jp.sellira.sellerlens.ui.ios.bandBehindStatusBar
import jp.sellira.sellerlens.ui.ios.iosBarBand
import jp.sellira.sellerlens.ui.links.LinkButtonsRow
import jp.sellira.sellerlens.ui.links.LinkUrlBuilder
import jp.sellira.sellerlens.ui.offers.OffersPanels
import jp.sellira.sellerlens.ui.theme.IosTheme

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
    bottomInset: Dp = LocalTabBarInset.current,
) {
    val asin = item.asin ?: return
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val scrolled by remember(scrollState) { derivedStateOf { scrollState.value > 0 } }
    val band = if (scrolled) iosBarBand(IosTheme.colors.isDark) else null
    Column(modifier = modifier.fillMaxSize()) {
        IosNavBar(
            title = stringResource(R.string.detail_title),
            onBack = onBack,
            backDescription = stringResource(R.string.products_back),
            modifier = Modifier.bandBehindStatusBar(band),
            band = band,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp + bottomInset),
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
    val card = Modifier.fillMaxWidth().clip(CardShape).background(IosTheme.colors.card)
    when (hasLocal) {
        true -> Column(modifier = card.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PriceHistoryChart(asin = asin, range = range, graphs = container.graphs, allowsRemoteFetch = false)
            GraphRangeSegment(selected = range, onSelect = { range = it })
        }
        false -> Box(modifier = card.padding(horizontal = 12.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
            IosText(
                text = stringResource(R.string.detail_graph_unavailable),
                style = IosTheme.type.footnote,
                color = IosTheme.colors.secondaryLabel,
                textAlign = TextAlign.Center,
            )
        }
        null -> Unit
    }
}
