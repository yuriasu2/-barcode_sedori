package jp.sellira.sellerlens.ui.theme

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val LocalIosColors = staticCompositionLocalOf { IosLightColors }
private val LocalIosType = staticCompositionLocalOf { IosType() }

/** iOS 版に合わせた色と文字。`IosTheme.colors.tint`、`IosTheme.type.body` のように使う。 */
object IosTheme {
    val colors: IosColors
        @Composable @ReadOnlyComposable get() = LocalIosColors.current
    val type: IosType
        @Composable @ReadOnlyComposable get() = LocalIosType.current
}

/** シートの中の色にする(暗い画面だけ [IosDarkElevatedColors])。 */
@Composable
fun IosElevatedColors(content: @Composable () -> Unit) {
    val colors = if (IosTheme.colors.isDark) IosDarkElevatedColors else IosTheme.colors
    CompositionLocalProvider(LocalIosColors provides colors, content = content)
}

/** Pro の表示と利益アラートの枠に使う緑(iOS の .green と同じ)。 */
val AlertGreen: Color
    @Composable @ReadOnlyComposable get() = IosTheme.colors.green

/** 利益アラートが発火した結果カード・履歴の行を囲む枠(角丸 10dp・太さ 3dp。iOS と同じ)。 */
@Composable
fun Modifier.alertFrame(): Modifier = border(3.dp, AlertGreen, RoundedCornerShape(10.dp))

/** まだ共通部品に置き換えていない Material の部品も、同じ色の表から色を取る。 */
private fun materialColors(c: IosColors) = (if (c.isDark) darkColorScheme() else lightColorScheme()).copy(
    primary = c.tint,
    onPrimary = Color.White,
    primaryContainer = c.secondaryBackground,
    onPrimaryContainer = c.label,
    inversePrimary = c.tint,
    secondary = c.tint,
    onSecondary = Color.White,
    secondaryContainer = c.secondaryBackground,
    onSecondaryContainer = c.label,
    tertiary = c.green,
    onTertiary = Color.White,
    tertiaryContainer = c.secondaryBackground,
    onTertiaryContainer = c.label,
    background = c.background,
    onBackground = c.label,
    surface = c.background,
    onSurface = c.label,
    surfaceVariant = c.secondaryBackground,
    onSurfaceVariant = c.secondaryLabel,
    surfaceTint = Color.Transparent,
    surfaceBright = c.card,
    surfaceDim = c.background,
    surfaceContainerLowest = c.card,
    surfaceContainerLow = c.card,
    surfaceContainer = c.secondaryBackground,
    surfaceContainerHigh = c.secondaryBackground,
    surfaceContainerHighest = c.secondaryBackground,
    outline = c.plainSeparator,
    outlineVariant = c.separator,
    error = c.red,
    onError = Color.White,
    errorContainer = c.secondaryBackground,
    onErrorContainer = c.red,
)

private fun materialTypography(t: IosType): Typography {
    val semibold = FontWeight.SemiBold
    return Typography(
        displayLarge = t.title,
        displayMedium = t.title,
        displaySmall = t.title,
        headlineLarge = t.title,
        headlineMedium = t.title,
        headlineSmall = t.title3,
        titleLarge = t.title2,
        titleMedium = t.headline,
        titleSmall = t.subheadline.copy(fontWeight = semibold),
        bodyLarge = t.body,
        bodyMedium = t.subheadline,
        bodySmall = t.footnote,
        labelLarge = t.callout,
        labelMedium = t.caption,
        labelSmall = t.caption2,
    )
}

/**
 * 端末のダークモード設定に従うテーマ。色・文字は iOS 版と同じ表([IosTheme])から作り、MaterialTheme にも同じ値を入れる。
 * 波紋は出さず、押している間だけ薄い色を重ねる。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SellerLensTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) IosDarkColors else IosLightColors
    val type = remember { IosType() }
    val typography = remember(type) { materialTypography(type) }
    MaterialTheme(colorScheme = materialColors(colors), typography = typography) {
        CompositionLocalProvider(
            LocalIosColors provides colors,
            LocalIosType provides type,
            LocalIndication provides IosPressIndication(colors.pressed),
            LocalRippleConfiguration provides null,
            content = content,
        )
    }
}
