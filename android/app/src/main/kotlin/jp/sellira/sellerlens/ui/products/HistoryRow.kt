package jp.sellira.sellerlens.ui.products

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.store.GraphArchive
import jp.sellira.sellerlens.ui.common.Formatters
import jp.sellira.sellerlens.ui.common.ProductImage
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme
import java.time.ZoneId

/** 履歴の行に出す文字の組み立て(iOS の HistoryRow と同じ。オファー一覧は段階4なので、保存してある価格と出品者数だけを使う)。 */
internal object HistoryRowText {
    fun code(item: ScanHistoryItem): String = item.isbn13 ?: item.scannedCode

    fun title(item: ScanHistoryItem): String = item.title ?: item.scannedCode

    fun scannedAt(item: ScanHistoryItem, zone: ZoneId): String = Formatters.historyDateTime(item.scannedAt, zone)

    /** "1,234位"(iOS の表示と同じく桁区切り)。順位が無ければ null。 */
    fun rank(item: ScanHistoryItem): String? = item.salesRank?.let { Formatters.groupedRank(it) }

    fun newPrice(item: ScanHistoryItem): String? =
        item.prices?.new?.let { withSellerCount("新品:¥$it", item.sellerCounts?.new) }

    fun usedPrice(item: ScanHistoryItem): String? =
        item.prices?.used?.let { withSellerCount("中古品:¥$it", item.sellerCounts?.used) }

    private fun withSellerCount(text: String, count: Int?): String =
        if (count == null) text else "${text}(出品者${count}人)"
}

/**
 * 履歴1行(iOS の HistoryRow)。左にサムネイル(50dp)とミニ順位グラフ、右にタイトル・検索日/コード/順位・価格。
 * 検索日/コード/順位の行と価格の行は、収まらなければ 0.7 倍まで縮め、それでも入らない項目は次の行へ送る。
 * 利益アラートが発火した行(profitAlertTriggered が true)は緑の枠(3dp・角丸10)で囲む。
 */
@Composable
fun HistoryRow(
    item: ScanHistoryItem,
    isSelecting: Boolean,
    isSelected: Boolean,
    graphArchive: GraphArchive,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val alerted = item.profitAlertTriggered == true
    val zone = ZoneId.systemDefault()
    val colors = IosTheme.colors
    val selectionDescription = stringResource(if (isSelected) R.string.products_row_selected else R.string.products_row_unselected)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isSelecting) {
                    Modifier.toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { onClick() })
                } else {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                },
            )
            .padding(horizontal = if (isSelecting) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isSelecting) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                SelectionMark(isSelected, selectionDescription, if (isSelected) colors.tint else colors.secondaryLabel)
            }
            Spacer(Modifier.width(8.dp))
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .then(if (alerted) Modifier.profitFrame(colors.green) else Modifier)
                // 右の 16 は iOS の 4 と、文字の後ろの Spacer の手前の間(12)。
                .padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.width(50.dp),
            ) {
                ProductImage(item.imageUrl, Modifier.size(50.dp), placeholderPadding = 0.dp, cornerRadius = 6.dp)
                if (item.asin != null) MiniRankChart(item.asin, graphArchive)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                IosText(
                    text = HistoryRowText.title(item),
                    style = IosTheme.type.subheadline.copy(lineBreak = RowTitleBreak),
                    color = colors.label,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FitFlow(
                    items = listOfNotNull(
                        FitItem(stringResource(R.string.products_row_scanned_at, HistoryRowText.scannedAt(item, zone))),
                        FitItem(HistoryRowText.code(item), IosIcons.BarcodeSmall),
                        HistoryRowText.rank(item)?.let { FitItem(it, IosIcons.ChartLineUptrend) },
                    ),
                    style = IosTheme.type.caption2,
                    color = colors.secondaryLabel,
                    spacing = 8.dp,
                )
                val prices = listOfNotNull(HistoryRowText.newPrice(item), HistoryRowText.usedPrice(item))
                if (prices.isNotEmpty()) {
                    FitFlow(items = prices.map { FitItem(it) }, style = IosTheme.type.caption2, color = colors.label, spacing = 10.dp)
                }
            }
        }
    }
}

/** 選択モードの丸い印。選んでいれば塗りの丸にチェック。 */
@Composable
internal fun SelectionMark(selected: Boolean, description: String, tint: androidx.compose.ui.graphics.Color) {
    Icon(
        imageVector = if (selected) IosIcons.CheckmarkCircleFill else IosIcons.SelectionCircle,
        contentDescription = description,
        tint = tint,
        modifier = Modifier.size(22.dp),
    )
}

/** 利益アラートの枠。iOS の overlay と同じく、線の中心を行の端に置く。 */
private fun Modifier.profitFrame(color: androidx.compose.ui.graphics.Color): Modifier = drawWithContent {
    drawContent()
    drawRoundRect(color, cornerRadius = CornerRadius(10.dp.toPx()), style = Stroke(3.dp.toPx()))
}
