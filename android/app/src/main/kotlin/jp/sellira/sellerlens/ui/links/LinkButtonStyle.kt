package jp.sellira.sellerlens.ui.links

import androidx.compose.ui.graphics.Color
import jp.sellira.sellerlens.models.LinkButtonKind

/** リンクボタンの色と文字の大きさ。iOS 版 LinkButtonKind(color / labelColor / 文字サイズ)と同じ値。 */
object LinkButtonStyle {
    private val ButtonGray = Color(0xFFE5E7EB)
    private val Blue = Color(0xFF1D4ED8)

    fun background(kind: LinkButtonKind): Color = when (kind) {
        LinkButtonKind.PURCHASE -> Color(0xFF3B82F6)
        LinkButtonKind.AMAZON -> Color(0xFFFF9900)
        LinkButtonKind.MERCARI -> Color(0xFFF04545)
        LinkButtonKind.KAKAKU -> ButtonGray
        LinkButtonKind.RAKUTEN -> Color(0xFFBF2121)
        LinkButtonKind.YAHOO_SHOPPING -> ButtonGray
        LinkButtonKind.YAHOO_AUCTION -> Color(0xFFFBDA54)
        LinkButtonKind.RAKUMA -> ButtonGray
        LinkButtonKind.KEEPA -> Color(0xFF2B3D4F)
    }

    fun foreground(kind: LinkButtonKind): Color = when (kind) {
        LinkButtonKind.KAKAKU, LinkButtonKind.RAKUMA -> Blue
        LinkButtonKind.YAHOO_SHOPPING -> Color(0xFFE60033)
        LinkButtonKind.YAHOO_AUCTION -> Color.Black
        else -> Color.White
    }

    /** 文字がすべて ASCII なら 20、2文字以上なら 11、それ以外 15。`a` と `m` だけ 1.3 倍。 */
    fun fontSizeSp(kind: LinkButtonKind): Float {
        val label = kind.label
        val base = when {
            label.all { it.code < 128 } -> 20f
            label.length >= 2 -> 11f
            else -> 15f
        }
        val scale = if (kind == LinkButtonKind.AMAZON || kind == LinkButtonKind.MERCARI) 1.3f else 1f
        return base * scale
    }
}
