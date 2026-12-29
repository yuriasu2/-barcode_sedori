package jp.sellira.sellerlens.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** iOS 版の色(実測)。画面では [IosTheme.colors] から読む。 */
@Immutable
data class IosColors(
    val isDark: Boolean,
    val tint: Color,
    val green: Color,
    val red: Color,
    val orange: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val placeholder: Color,
    val background: Color,
    val groupedBackground: Color,
    val card: Color,
    val secondaryBackground: Color,
    /** カード内の線。 */
    val separator: Color,
    /** カードでない素のリストの線。 */
    val plainSeparator: Color,
    val segmentTrack: Color,
    val segmentThumb: Color,
    val glass: Color,
    val glassBorder: Color,
    val glassSelected: Color,
    val switchOff: Color,
    val alertBackground: Color,
    val alertButton: Color,
    /** 押している間に重ねる色。 */
    val pressed: Color,
)

val IosLightColors = IosColors(
    isDark = false,
    tint = Color(0xFF0088FF),
    green = Color(0xFF34C759),
    red = Color(0xFFFF383C),
    orange = Color(0xFFFF8D28),
    label = Color(0xFF000000),
    secondaryLabel = Color(0x993C3C43),
    tertiaryLabel = Color(0x4D3C3C43),
    placeholder = Color(0x4D3C3C43),
    background = Color(0xFFFFFFFF),
    groupedBackground = Color(0xFFF2F2F7),
    card = Color(0xFFFFFFFF),
    secondaryBackground = Color(0xFFF2F2F7),
    separator = Color(0xFFE8E8E8),
    plainSeparator = Color(0xFFC6C6C8),
    segmentTrack = Color(0xFFEEEEEF),
    segmentThumb = Color(0xFFFFFFFF),
    glass = Color(0xFFFCFCFC),
    glassBorder = Color(0x1F000000),
    glassSelected = Color(0xFFE9E9E9),
    switchOff = Color(0xFFC5C5C7),
    alertBackground = Color(0xFFECECED),
    alertButton = Color(0xFFCCCCCD),
    pressed = Color(0x1A000000),
)

val IosDarkColors = IosColors(
    isDark = true,
    tint = Color(0xFF0091FF),
    green = Color(0xFF30D158),
    red = Color(0xFFFF4245),
    orange = Color(0xFFFF9230),
    label = Color(0xFFFFFFFF),
    secondaryLabel = Color(0x99EBEBF5),
    tertiaryLabel = Color(0x4DEBEBF5),
    placeholder = Color(0x4DEBEBF5),
    background = Color(0xFF000000),
    groupedBackground = Color(0xFF000000),
    card = Color(0xFF1C1C1E),
    secondaryBackground = Color(0xFF1C1C1E),
    separator = Color(0xFF38383A),
    plainSeparator = Color(0xFF38383A),
    segmentTrack = Color(0xFF1C1C1E),
    segmentThumb = Color(0xFF5B5B60),
    glass = Color(0xFF202020),
    glassBorder = Color(0x33FFFFFF),
    glassSelected = Color(0xFF0A0A0A),
    switchOff = Color(0xFF39393D),
    alertBackground = Color(0xFF232325),
    alertButton = Color(0xFF3A3A3C),
    pressed = Color(0x1FFFFFFF),
)

/** 暗い画面のシートの中の色(iOS はシートの中で地とカードが1段明るくなる。実測)。明るい画面は変わらない。 */
val IosDarkElevatedColors = IosDarkColors.copy(
    groupedBackground = Color(0xFF1C1C1E),
    card = Color(0xFF2C2C2E),
    secondaryBackground = Color(0xFF2C2C2E),
    separator = Color(0xFF404043),
    plainSeparator = Color(0xFF444447),
    segmentTrack = Color(0xFF3E3E42),
    segmentThumb = Color(0xFF717178),
    glass = Color(0xFF3A3A3C),
)
