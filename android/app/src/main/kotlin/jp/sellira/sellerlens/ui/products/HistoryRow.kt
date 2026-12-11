package jp.sellira.sellerlens.ui.products

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.store.GraphArchive
import jp.sellira.sellerlens.ui.common.Formatters
import jp.sellira.sellerlens.ui.common.ProductImage
import jp.sellira.sellerlens.ui.theme.alertFrame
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

    private fun withSellerCount(text: String, count: Int?): String =
        if (count == null) text else "${text}(出品者${count}人)"
}

/**
 * 履歴1行。左にサムネイル(50dp)とミニ順位グラフ、右にタイトル・検索日/コード/順位・価格。
 * 検索日/コード/順位の行と価格の行は、収まらなければ 0.7 倍まで縮め、それでも入らない項目は次の行へ送る。
 * 利益アラートが発火した行(profitAlertTriggered が true)は緑の枠で囲む。カートへの一括追加は段階4。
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
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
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
            // 発火した行は緑の枠で囲む。枠の分(横 8dp・縦 5dp)だけ外側の余白を減らし、中身の位置は変えない。
            .padding(horizontal = (if (isSelecting) 12.dp else 16.dp) - if (alerted) 8.dp else 0.dp, vertical = if (alerted) 1.dp else 6.dp)
            .then(if (alerted) Modifier.alertFrame().padding(horizontal = 8.dp, vertical = 5.dp) else Modifier),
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
            FitFlow(
                items = listOfNotNull(
                    FitItem(stringResource(R.string.products_row_scanned_at, HistoryRowText.scannedAt(item, zone))),
                    FitItem(HistoryRowText.code(item), Icons.Filled.QrCodeScanner),
                    HistoryRowText.rank(item)?.let { FitItem(it, Icons.AutoMirrored.Filled.ShowChart) },
                ),
                color = secondary,
                spacing = 8.dp,
            )
            val prices = listOfNotNull(HistoryRowText.newPrice(item), HistoryRowText.usedPrice(item))
            if (prices.isNotEmpty()) {
                FitFlow(items = prices.map { FitItem(it) }, color = MaterialTheme.colorScheme.onSurface, spacing = 10.dp)
            }
        }
    }
}

internal data class FitItem(val text: String, val icon: ImageVector? = null)

private const val CaptionSizeSp = 11f
private const val IconSizeDp = 12f
private const val IconGapDp = 3f
private val ShrinkScales = (0..6).map { 1f - 0.05f * it }

/**
 * 1行に収まらないとき、行全体の文字とアイコンを同じ割合で 0.7 倍まで縮める(iOS の minimumScaleFactor(0.7) と同じ)。
 * 0.7 倍でも収まらなければ、入りきらない項目を次の行へ送る(数字を「…」で切らない)。
 * 幅は [rememberTextMeasurer] で先に測るので、縮める過程で表示がちらつかない。
 */
@Composable
internal fun FitFlow(items: List<FitItem>, color: Color, spacing: Dp, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Text が使うのと同じ書体・字間で測る(字間の違いで実際より狭く見積もらないため)。
    val baseStyle = LocalTextStyle.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val maxPx = constraints.maxWidth.toFloat()
        val plan = remember(items, maxPx, density, baseStyle) {
            with(density) {
                fun widthOf(item: FitItem, scale: Float): Float {
                    val text = measurer.measure(
                        item.text,
                        baseStyle.copy(fontSize = (CaptionSizeSp * scale).sp),
                        softWrap = false,
                        maxLines = 1,
                    ).size.width
                    return text + if (item.icon != null) ((IconSizeDp + IconGapDp) * scale).dp.toPx() else 0f
                }
                val gap = spacing.toPx()
                val slack = 2.dp.toPx()
                val fitting = ShrinkScales.firstOrNull { scale ->
                    items.sumOf { widthOf(it, scale).toDouble() } + gap * (items.size - 1) + slack <= maxPx
                }
                if (fitting != null) {
                    fitting to listOf(items)
                } else {
                    val minScale = ShrinkScales.last()
                    val lines = mutableListOf<MutableList<FitItem>>()
                    var used = 0f
                    for (item in items) {
                        val w = widthOf(item, minScale)
                        if (lines.isEmpty() || used + gap + w + slack > maxPx) {
                            lines.add(mutableListOf(item))
                            used = w
                        } else {
                            lines.last().add(item)
                            used += gap + w
                        }
                    }
                    minScale to lines.toList()
                }
            }
        }
        val (scale, lines) = plan
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (line in lines) {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.CenterVertically) {
                    for (item in line) {
                        if (item.icon == null) {
                            CaptionText(item.text, color, scale)
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy((IconGapDp * scale).dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(item.icon, contentDescription = null, tint = color, modifier = Modifier.size((IconSizeDp * scale).dp))
                                CaptionText(item.text, color, scale)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CaptionText(text: String, color: Color, scale: Float) {
    Text(text, fontSize = (CaptionSizeSp * scale).sp, color = color, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}
