package jp.sellira.sellerlens.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R

/** 英数字は同梱の Inter(OFL 1.1)。日本語は端末の書体に自動で落ちる。 */
val InterFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

private fun style(size: Int, lineHeight: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = InterFontFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = 0.sp,
    // iOS の日本語は仮名と記号が詰まって並ぶので、端末の書体の詰め組み(palt)を使って近づける。
    fontFeatureSettings = "palt",
    // 端末の言語が日本語でなくても、漢字は日本の字形にする。
    localeList = LocaleList("ja-JP"),
    // 字の送りを整数 px に丸めない(丸めると大きさによって行の幅が iOS から数 dp ずれる)。
    textMotion = TextMotion.Animated,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

/** iOS の文字の段(大きさ/行高は設計書の表)。色は持たないので、使う側で指定する。 */
@Immutable
data class IosType(
    val title: TextStyle = style(28, 34),
    val title2: TextStyle = style(22, 28, FontWeight.Bold),
    val title3: TextStyle = style(20, 25),
    val headline: TextStyle = style(17, 22, FontWeight.SemiBold),
    val body: TextStyle = style(17, 22),
    val callout: TextStyle = style(16, 21),
    val subheadline: TextStyle = style(15, 20),
    val footnote: TextStyle = style(13, 18),
    val caption: TextStyle = style(12, 16),
    val caption2: TextStyle = style(11, 13),
)
