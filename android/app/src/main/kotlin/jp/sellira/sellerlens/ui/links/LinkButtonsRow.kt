package jp.sellira.sellerlens.ui.links

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.store.PurchaseButtonState

private val ButtonShape = RoundedCornerShape(12.dp)

/** 追加済みの「仕」の背景(押せない灰色)。 */
private val AddedGray = Color(0xFF9CA3AF)

/** リンクボタン1個の幅の上限。幅の広い画面で帯のように伸びないようにする。 */
val MaxButtonWidth = 72.dp

/**
 * 結果カードのリンクボタンの行。表示条件を満たす種類だけを、渡された順に等幅で並べる。
 * 仕入れボタン(「仕」)は [purchaseState] が [PurchaseButtonState.HIDDEN] の間は出さない。LOCKED は鍵つき、ADDED は灰色のチェックで押せない。
 * 1個の幅は [MaxButtonWidth] まで。幅が余るときは詰めずに、[alignEnd] なら右寄せ、そうでなければ左寄せにする。
 */
@Composable
fun LinkButtonsRow(
    kinds: List<LinkButtonKind>,
    asin: String?,
    keyword: String?,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    purchaseState: PurchaseButtonState = PurchaseButtonState.HIDDEN,
    onPurchaseTap: () -> Unit = {},
    alignEnd: Boolean = false,
    rakutenAffiliateId: String? = null,
) {
    val visible = kinds.filter { LinkUrlBuilder.isVisible(it, asin, keyword, purchaseState != PurchaseButtonState.HIDDEN) }
    if (visible.isEmpty()) return
    // weight は受け取った幅を必ず埋めてしまい上限を掛けられないので、1個の幅を自分で求める。
    BoxWithConstraints(modifier = modifier) {
        val spacing = 6.dp
        val equalWidth = (maxWidth - spacing * (visible.size - 1)) / visible.size
        val buttonWidth = minOf(equalWidth, MaxButtonWidth)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing, if (alignEnd) Alignment.End else Alignment.Start),
        ) {
            for (kind in visible) {
                val onClick: () -> Unit = if (kind == LinkButtonKind.PURCHASE) {
                    onPurchaseTap
                } else {
                    { LinkUrlBuilder.url(kind, asin, keyword, rakutenAffiliateId)?.let(onOpenLink) }
                }
                LinkButton(kind, onClick, Modifier.width(buttonWidth), if (kind == LinkButtonKind.PURCHASE) purchaseState else PurchaseButtonState.HIDDEN)
            }
        }
    }
}

@Composable
private fun LinkButton(kind: LinkButtonKind, onClick: () -> Unit, modifier: Modifier, purchaseState: PurchaseButtonState) {
    val added = purchaseState == PurchaseButtonState.ADDED
    val base = if (added) AddedGray else LinkButtonStyle.background(kind)
    val description = when (purchaseState) {
        PurchaseButtonState.LOCKED -> stringResource(R.string.purchase_button_locked)
        PurchaseButtonState.ADDED -> stringResource(R.string.purchase_button_added)
        else -> kind.displayName
    }
    Box(
        modifier = modifier
            .height(34.dp)
            .shadow(4.dp, ButtonShape, ambientColor = base.copy(alpha = 0.35f), spotColor = base.copy(alpha = 0.35f))
            .clip(ButtonShape)
            .background(Brush.linearGradient(listOf(base, darkened(base, 0.15f)), start = Offset.Zero, end = Offset.Infinite))
            .clickable(enabled = !added, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val foreground = LinkButtonStyle.foreground(kind)
        if (kind == LinkButtonKind.PURCHASE) {
            Icon(if (added) Icons.Filled.Check else Icons.Filled.AddShoppingCart, contentDescription = null, tint = foreground)
        } else {
            Text(
                text = kind.label,
                color = foreground,
                fontSize = LinkButtonStyle.fontSizeSp(kind).sp,
                fontWeight = if (kind == LinkButtonKind.YAHOO_SHOPPING || kind == LinkButtonKind.YAHOO_AUCTION) FontWeight.Black else FontWeight.Bold,
                fontFamily = if (kind == LinkButtonKind.YAHOO_SHOPPING) FontFamily.Serif else null,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics { },
            )
        }
        if (purchaseState == PurchaseButtonState.LOCKED) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                tint = foreground,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 3.dp).size(12.dp),
            )
        }
    }
}

/** 明度(HSV の V)を [amount] だけ下げる。iOS 版 Color.darkened と同じ。 */
private fun darkened(color: Color, amount: Float): Color {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(color.toArgb(), hsv)
    hsv[2] = (hsv[2] - amount).coerceAtLeast(0f)
    return Color(AndroidColor.HSVToColor(hsv))
}
