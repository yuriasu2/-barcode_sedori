package jp.sellira.sellerlens.ui.products

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.store.GraphArchive
import jp.sellira.sellerlens.ui.common.Formatters
import jp.sellira.sellerlens.ui.common.ProductImage
import java.time.ZoneId

/** 履歴の行に出す文字の組み立て(iOS の HistoryRow と同じ。オファー一覧は段階4なので、保存してある価格と出品者数だけを使う)。 */
internal object HistoryRowText {
    fun code(item: ScanHistoryItem): String = item.isbn13 ?: item.scannedCode

    fun title(item: ScanHistoryItem): String = item.title ?: item.scannedCode

    fun scannedAt(item: ScanHistoryItem, zone: ZoneId): String = Formatters.historyDateTime(item.scannedAt, zone)

    /** "1234位"(位の数字は区切りなし)。順位が無ければ null。 */
    fun rank(item: ScanHistoryItem): String? = item.salesRank?.let { "${it}位" }

    fun newPrice(item: ScanHistoryItem): String? =
        item.prices?.new?.let { withSellerCount("新品:¥$it", item.sellerCounts?.new) }

    fun usedPrice(item: ScanHistoryItem): String? =
        item.prices?.used?.let { withSellerCount("中古品:¥$it", item.sellerCounts?.used) }

    /** 新品・中古のうち取れたものを空白2つでつなぐ。どちらも無ければ null(行ごと出さない)。 */
    fun priceLine(item: ScanHistoryItem): String? =
        listOfNotNull(newPrice(item), usedPrice(item)).takeIf { it.isNotEmpty() }?.joinToString("  ")

    private fun withSellerCount(text: String, count: Int?): String =
        if (count == null) text else "${text}(出品者${count}人)"
}

/**
 * 履歴1行。左にサムネイル(50dp)とミニ順位グラフ、右にタイトル・検索日/コード/順位・価格。
 * 右側の文字は幅に合わせて末尾を省略する(日付 > コード > 順位の優先で残す)。
 * 利益アラートの枠とカートへの一括追加は段階4。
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
    val zone = ZoneId.systemDefault()
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val selectionDescription = stringResource(if (isSelected) R.string.products_row_selected else R.string.products_row_unselected)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = if (isSelecting) Role.Checkbox else Role.Button, onClick = onClick)
            .padding(horizontal = if (isSelecting) 12.dp else 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (isSelecting) {
            Icon(
                imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = selectionDescription,
                tint = if (isSelected) MaterialTheme.colorScheme.primary else secondary,
                modifier = Modifier.size(24.dp),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(50.dp)) {
            ProductImage(item.imageUrl, Modifier.size(50.dp), placeholderPadding = 10.dp)
            if (item.asin != null) {
                Spacer(Modifier.height(4.dp))
                MiniRankChart(item.asin, graphArchive)
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = HistoryRowText.title(item),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CaptionText(stringResource(R.string.products_row_scanned_at, HistoryRowText.scannedAt(item, zone)), secondary)
                CaptionText(HistoryRowText.code(item), secondary, Icons.Filled.QrCodeScanner)
                HistoryRowText.rank(item)?.let {
                    CaptionText(it, secondary, Icons.AutoMirrored.Filled.ShowChart, Modifier.weight(1f, fill = false))
                }
            }
            HistoryRowText.priceLine(item)?.let {
                CaptionText(it, MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CaptionText(
    text: String,
    color: androidx.compose.ui.graphics.Color,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
) {
    if (icon == null) {
        Text(text, fontSize = 11.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
    } else {
        Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(12.dp))
            Text(text, fontSize = 11.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
    }
}
