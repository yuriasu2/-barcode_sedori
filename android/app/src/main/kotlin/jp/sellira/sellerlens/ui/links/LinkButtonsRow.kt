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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.store.PurchaseButtonState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.runtime.remember
import android.graphics.Typeface
import android.os.Build
import androidx.core.content.res.ResourcesCompat
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.theme.IosTheme

private val ButtonShape = RoundedCornerShape(12.dp)

/** 追加済みの仕入れボタン(押せない灰色)の地とチェックの色(ライト / ダーク)。iOS の実画面の値。 */
private val AddedGrayLight = Color(0xFFC4C4C6)
private val AddedGrayDark = Color(0xFF47474A)
private val AddedCheckLight = Color(0xFFE2E2E3)
private val AddedCheckDark = Color(0xFFA3A2A4)

/**
 * 結果カードのリンクボタンの行。表示条件を満たす種類だけを、渡された順に幅いっぱいへ等分して並べる。
 * 仕入れボタン(「仕」)は [purchaseState] が [PurchaseButtonState.HIDDEN] の間は出さない。LOCKED は鍵つき、ADDED は灰色のチェックで押せない。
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
    rakutenAffiliateId: String? = null,
) {
    val visible = kinds.filter { LinkUrlBuilder.isVisible(it, asin, keyword, purchaseState != PurchaseButtonState.HIDDEN) }
    if (visible.isEmpty()) return
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (kind in visible) {
            val onClick: () -> Unit = if (kind == LinkButtonKind.PURCHASE) {
                onPurchaseTap
            } else {
                { LinkUrlBuilder.url(kind, asin, keyword, rakutenAffiliateId)?.let(onOpenLink) }
            }
            LinkButton(kind, onClick, Modifier.weight(1f), if (kind == LinkButtonKind.PURCHASE) purchaseState else PurchaseButtonState.HIDDEN)
        }
    }
}

@Composable
private fun LinkButton(kind: LinkButtonKind, onClick: () -> Unit, modifier: Modifier, purchaseState: PurchaseButtonState) {
    val added = purchaseState == PurchaseButtonState.ADDED
    val dark = IosTheme.colors.isDark
    val base = if (added) (if (dark) AddedGrayDark else AddedGrayLight) else LinkButtonStyle.background(kind)
    val brush = if (added) SolidColor(base) else Brush.linearGradient(listOf(base, darkened(base, 0.15f)), start = Offset.Zero, end = Offset.Infinite)
    val description = when (purchaseState) {
        PurchaseButtonState.LOCKED -> stringResource(R.string.purchase_button_locked)
        PurchaseButtonState.ADDED -> stringResource(R.string.purchase_button_added)
        else -> kind.displayName
    }
    // 鍵はボタンの右上の角からはみ出すので、ボタンの切り抜きの外に重ねる。
    Box(modifier = modifier.height(34.dp)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (added) Modifier else Modifier.dropShadow(
                        ButtonShape,
                        Shadow(radius = 8.dp, color = base.copy(alpha = 0.35f), offset = DpOffset(0.dp, 2.dp)),
                    ),
                )
                .clip(ButtonShape)
                .background(brush)
                .clickable(enabled = !added, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            val foreground = LinkButtonStyle.foreground(kind)
            if (kind == LinkButtonKind.PURCHASE) {
                if (added) {
                    Icon(IosIcons.Checkmark, contentDescription = null, tint = if (dark) AddedCheckDark else AddedCheckLight, modifier = Modifier.size(16.dp))
                } else {
                    Icon(IosIcons.CartBadgePlus, contentDescription = null, tint = foreground, modifier = Modifier.size(26.dp))
                }
            } else {
                GlyphLabel(kind, foreground)
            }
        }
        if (purchaseState == PurchaseButtonState.LOCKED) {
            Image(
                painterResource(R.drawable.lock_icon),
                contentDescription = null,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(13.dp),
            )
        }
    }
}

/**
 * ボタンの1〜2文字。行の高さではなく字面(実際に描かれる範囲)の中央をボタンの中央に合わせる
 * (iOS の LinkButtonGlyphLabel と同じ。「a」「m」が下に寄って見えないように)。
 */
@Composable
private fun GlyphLabel(kind: LinkButtonKind, color: Color) {
    val context = LocalContext.current
    val textSize = with(LocalDensity.current) { LinkButtonStyle.fontSizeSp(kind).sp.toPx() }
    val paint = remember(kind, color, textSize) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.textSize = textSize
            this.color = color.toArgb()
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = when (kind) {
                LinkButtonKind.YAHOO_SHOPPING -> heavy(Typeface.SERIF)
                LinkButtonKind.YAHOO_AUCTION -> heavy(Typeface.DEFAULT)
                else -> ResourcesCompat.getFont(context, R.font.inter_bold)
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val ink = android.graphics.Rect()
        paint.getTextBounds(kind.label, 0, kind.label.length, ink)
        // 入りきらないときは 0.6 倍まで縮める。
        val scale = (size.width / paint.measureText(kind.label)).coerceIn(0.6f, 1f)
        paint.textSize = textSize * scale
        drawIntoCanvas {
            it.nativeCanvas.drawText(kind.label, center.x, center.y - (ink.top + ink.bottom) / 2f * scale, paint)
        }
        paint.textSize = textSize
    }
}

private fun heavy(family: Typeface): Typeface =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Typeface.create(family, 900, false) else Typeface.create(family, Typeface.BOLD)

/** 明度(HSV の V)を [amount] だけ下げる。iOS 版 Color.darkened と同じ。 */
private fun darkened(color: Color, amount: Float): Color {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(color.toArgb(), hsv)
    hsv[2] = (hsv[2] - amount).coerceAtLeast(0f)
    return Color(AndroidColor.HSVToColor(hsv))
}
