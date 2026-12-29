package jp.sellira.sellerlens.ui.purchase

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.ui.common.Formatters
import jp.sellira.sellerlens.ui.common.ProductImage
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.products.FitFlow
import jp.sellira.sellerlens.ui.products.FitItem
import jp.sellira.sellerlens.ui.products.RowTitleBreak
import jp.sellira.sellerlens.ui.products.SelectionMark
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 選択中の行の地(iOS の一覧の選択色)。 */
private val SelectedRowLight = Color(0xFFD1D1D6)
private val SelectedRowDark = Color(0xFF3A3A3C)

@Composable
internal fun selectedRowColor(): Color = if (IosTheme.colors.isDark) SelectedRowDark else SelectedRowLight

/** 仕入れリストの行に出す文字の組み立て(iOS の PurchaseListRow と同じ。順位と価格は桁区切り)。 */
internal object PurchaseRowText {
    fun title(item: PurchaseListItem): String = item.title ?: "(タイトル不明)"

    fun jan(item: PurchaseListItem): String = item.janText ?: "-"

    fun rank(item: PurchaseListItem): String? = item.salesRank?.let { Formatters.groupedRank(it) }

    /** 未設定でも既定の「良い」を出す(保存してある値は変えない)。 */
    fun condition(item: PurchaseListItem): String = (item.condition ?: ListingConditionType.USED_GOOD).displayName

    fun price(item: PurchaseListItem): String? = item.price?.let { "出品価格:¥${Formatters.amount(it.toLong())}" }

    fun quantity(item: PurchaseListItem): String = "数量:${item.quantity ?: 1}"

    /** 出品済みは、Amazon 上の SKU(出品したときのもの)を出す。編集で SKU 欄を変えても食い違わない。 */
    fun sku(item: PurchaseListItem): String? =
        (if (item.isListed) item.listedSku ?: item.sku else item.sku ?: item.listedSku)?.let { "SKU:$it" }

    /** 出品の結果を確認できていない項目だけ「出品結果未確認」。 */
    fun unconfirmed(item: PurchaseListItem): String? =
        if (!item.isListed && !item.unconfirmedSubmitSku.isNullOrEmpty()) "出品結果未確認" else null

    /** "仕入れ日:8/7 14:05"(仕入れ日が無ければ追加日)。 */
    fun purchaseDate(item: PurchaseListItem, zone: ZoneId): String {
        val d = Instant.ofEpochMilli(item.effectivePurchaseDate).atZone(zone)
        return String.format(java.util.Locale.JAPAN, "仕入れ日:%d/%d %02d:%02d", d.monthValue, d.dayOfMonth, d.hour, d.minute)
    }
}

/**
 * 仕入れリスト1行。左に50dpのサムネイル、右に4段(タイトル・JAN/順位・状態/価格/数量・SKU/仕入れ日)、選択モードでなければ右端に「>」。
 * [markDimmed] は確認の吹き出しを出している間(iOS と同じく選択の印が灰色になる)。
 */
@Composable
fun PurchaseListRow(
    item: PurchaseListItem,
    isSelecting: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
    markDimmed: Boolean = false,
) {
    val colors = IosTheme.colors
    val secondary = colors.secondaryLabel
    val selectionDescription = stringResource(if (isSelected) R.string.products_row_selected else R.string.products_row_unselected)
    val background = if (isSelecting && isSelected) selectedRowColor() else colors.background
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(background)
            .then(
                if (isSelecting) {
                    Modifier.toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { onClick() })
                } else {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                },
            )
            .padding(start = if (isSelecting) 17.dp else 16.dp, end = if (isSelecting) 16.dp else 18.dp, top = 16.5.dp, bottom = 16.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isSelecting) {
            val mark = when {
                !isSelected -> colors.tertiaryLabel
                markDimmed -> Color(0xFF959596)
                else -> colors.tint
            }
            SelectionMark(isSelected, selectionDescription, mark)
            Spacer(Modifier.width(17.dp))
        }
        ProductImage(item.imageUrl, Modifier.size(50.dp), placeholderPadding = 0.dp, cornerRadius = 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            IosText(
                text = PurchaseRowText.title(item),
                style = IosTheme.type.subheadline.copy(lineBreak = RowTitleBreak),
                color = colors.label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FitFlow(
                items = listOfNotNull(
                    FitItem(PurchaseRowText.jan(item), IosIcons.BarcodeSmall),
                    PurchaseRowText.rank(item)?.let { FitItem(it, IosIcons.ChartLineUptrend) },
                ),
                style = IosTheme.type.caption2,
                color = secondary,
                spacing = 8.dp,
            )
            FitFlow(
                items = listOfNotNull(
                    FitItem(PurchaseRowText.condition(item)),
                    PurchaseRowText.price(item)?.let { FitItem(it, style = IosTheme.type.caption.copy(fontWeight = FontWeight.SemiBold)) },
                    FitItem(PurchaseRowText.quantity(item)),
                ),
                style = IosTheme.type.caption,
                color = secondary,
                spacing = 8.dp,
            )
            FitFlow(
                items = listOfNotNull(
                    PurchaseRowText.sku(item)?.let { FitItem(it) },
                    FitItem(PurchaseRowText.purchaseDate(item, zone)),
                ),
                style = IosTheme.type.caption2,
                color = secondary,
                spacing = 8.dp,
            )
            PurchaseRowText.unconfirmed(item)?.let { text ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(imageVector = IosIcons.Warning, contentDescription = null, tint = colors.red, modifier = Modifier.size(14.dp))
                    IosText(text, style = IosTheme.type.caption, color = colors.red)
                }
            }
        }
        if (!isSelecting) {
            // iOS の一覧の「>」は文字の列との間が広い(題の折り返しが同じになる幅)。
            Spacer(Modifier.width(24.dp))
            Icon(IosIcons.ChevronRight, contentDescription = null, tint = colors.tertiaryLabel, modifier = Modifier.size(7.dp, 12.dp))
        }
    }
}
