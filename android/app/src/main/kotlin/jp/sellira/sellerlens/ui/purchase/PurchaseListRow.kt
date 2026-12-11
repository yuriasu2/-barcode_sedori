package jp.sellira.sellerlens.ui.purchase

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.ui.common.ProductImage
import jp.sellira.sellerlens.ui.products.FitFlow
import jp.sellira.sellerlens.ui.products.FitItem

/** 仕入れリストの行に出す文字の組み立て(iOS の PurchaseListRow と同じ。数字は桁区切りなし)。 */
internal object PurchaseRowText {
    fun title(item: PurchaseListItem): String = item.title ?: "(タイトル不明)"

    fun jan(item: PurchaseListItem): String = item.janText ?: "-"

    fun rank(item: PurchaseListItem): String? = item.salesRank?.let { "${it}位" }

    /** 未設定でも既定の「良い」を出す(保存してある値は変えない)。 */
    fun condition(item: PurchaseListItem): String = (item.condition ?: ListingConditionType.USED_GOOD).displayName

    fun price(item: PurchaseListItem): String? = item.price?.let { "出品価格:¥$it" }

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

/** 仕入れリスト1行。左に50dpのサムネイル、右に4段(タイトル・JAN/順位・状態/価格/数量・SKU/仕入れ日)。 */
@Composable
fun PurchaseListRow(
    item: PurchaseListItem,
    isSelecting: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
) {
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
            .padding(horizontal = if (isSelecting) 12.dp else 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isSelecting) {
            Icon(
                imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = selectionDescription,
                tint = if (isSelected) MaterialTheme.colorScheme.primary else secondary,
                modifier = Modifier.size(24.dp),
            )
        }
        ProductImage(item.imageUrl, Modifier.size(50.dp), placeholderPadding = 10.dp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = PurchaseRowText.title(item),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FitFlow(
                items = listOfNotNull(
                    FitItem(PurchaseRowText.jan(item), Icons.Filled.QrCodeScanner),
                    PurchaseRowText.rank(item)?.let { FitItem(it, Icons.AutoMirrored.Filled.ShowChart) },
                ),
                color = secondary,
                spacing = 8.dp,
            )
            FitFlow(
                items = listOfNotNull(
                    FitItem(PurchaseRowText.condition(item)),
                    PurchaseRowText.price(item)?.let { FitItem(it) },
                    FitItem(PurchaseRowText.quantity(item)),
                ),
                color = secondary,
                spacing = 8.dp,
            )
            FitFlow(
                items = listOfNotNull(
                    PurchaseRowText.sku(item)?.let { FitItem(it) },
                    FitItem(PurchaseRowText.purchaseDate(item, zone)),
                ),
                color = secondary,
                spacing = 8.dp,
            )
            PurchaseRowText.unconfirmed(item)?.let { text ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Warning, contentDescription = null,
                        tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp),
                    )
                    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
