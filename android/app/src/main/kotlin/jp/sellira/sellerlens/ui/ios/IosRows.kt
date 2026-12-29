package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 行の最低の高さ(52.33dp = 線を含む)。 */
val IosRowMinHeight = 52.33.dp
private val LeadingSlot = 28.dp
private val LeadingGap = 12.dp

/**
 * カードの中の1行。[leading] は先頭のアイコン(28dp の枠。線は文字の左端から始まる)、[trailing] は右側の中身。
 * [showsChevron] で右端に「>」。[onClick] があれば行全体を押せる。
 */
@Composable
fun IosRow(
    label: String,
    modifier: Modifier = Modifier,
    labelColor: Color = Color.Unspecified,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    showsChevron: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    endPadding: Dp = LocalIosRowPadding.current,
    dimsWhenDisabled: Boolean = true,
) {
    val colors = IosTheme.colors
    val padding = LocalIosRowPadding.current
    val color = labelColor.takeOrElse { colors.label }
    Row(
        modifier = Modifier
            .iosDividerInset(if (leading != null) padding + LeadingSlot + LeadingGap else padding)
            .then(modifier)
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = IosRowMinHeight)
            .padding(start = padding, end = endPadding, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(Modifier.size(LeadingSlot), contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(LeadingGap))
        }
        IosText(label, style = IosTheme.type.body, color = if (enabled || !dimsWhenDisabled) color else color.copy(alpha = 0.3f), modifier = Modifier.weight(1f))
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = trailing)
        }
        if (showsChevron) {
            Spacer(Modifier.width(8.dp))
            Icon(IosIcons.ChevronRight, contentDescription = null, tint = colors.tertiaryLabel, modifier = Modifier.padding(end = 2.dp))
        }
    }
}

/** 次の画面へ進む行(右に「>」)。[value] は「>」の左の今の値。 */
@Composable
fun IosNavRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    leading: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    IosRow(
        label = label,
        modifier = modifier,
        leading = leading,
        trailing = value?.let { { IosText(it, style = IosTheme.type.body, color = IosTheme.colors.secondaryLabel) } },
        showsChevron = true,
        enabled = enabled,
        onClick = onClick,
    )
}

/** 押すと何かが起きる行。文字は tint(削除は `color = IosTheme.colors.red`)。 */
@Composable
fun IosButtonRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    // iOS の List の中の使えないボタンは、色によらず灰色になる。
    val active = color.takeOrElse { IosTheme.colors.tint }
    IosRow(
        label = text,
        modifier = modifier,
        labelColor = if (enabled) active else IosTheme.colors.tertiaryLabel,
        dimsWhenDisabled = false,
        leading = leading,
        enabled = enabled,
        onClick = onClick,
    )
}

/** 右にスイッチがある行。行のどこを押しても切り替わる。 */
@Composable
fun IosToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    dimsLabelWhenDisabled: Boolean = true,
) {
    IosRow(
        label = label,
        enabled = enabled,
        dimsWhenDisabled = dimsLabelWhenDisabled,
        modifier = modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        leading = leading,
        // iOS のスイッチは右の余白へ 2dp はみ出す。
        endPadding = LocalIosRowPadding.current - 2.dp,
        trailing = { IosSwitch(checked = checked, onCheckedChange = null, enabled = enabled) },
    )
}

/**
 * 文字を入れる行。[label] があれば左に項目名、入力欄は右寄せ。無ければ行全体が入力欄。行を押しても入力できる。
 * [suffix] は入力の後ろの単位(「円以上」など)。
 */
@Composable
fun IosTextFieldRow(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    suffix: String? = null,
    suffixColor: Color = Color.Unspecified,
    suffixSpacing: Dp = 8.dp,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    fieldModifier: Modifier = Modifier,
) {
    val colors = IosTheme.colors
    val padding = LocalIosRowPadding.current
    val focus = remember { FocusRequester() }
    val align = if (label != null) TextAlign.End else TextAlign.Start
    Row(
        modifier = Modifier
            .iosDividerInset(padding)
            .then(modifier)
            .fillMaxWidth()
            .clickable(enabled = enabled, indication = null, interactionSource = null) { focus.requestFocus() }
            .heightIn(min = IosRowMinHeight)
            .padding(horizontal = padding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (label != null) {
            IosText(label, style = IosTheme.type.body, color = colors.label)
            Spacer(Modifier.width(12.dp))
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            textStyle = IosTheme.type.body.copy(color = colors.label, textAlign = align),
            cursorBrush = SolidColor(colors.tint),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = iosVisualTransformation(IosTheme.type.body, visualTransformation),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focus)
                .then(fieldModifier)
                .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
            decorationBox = { field ->
                Box(contentAlignment = if (label != null) Alignment.CenterEnd else Alignment.CenterStart) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        IosText(placeholder, style = IosTheme.type.body, color = colors.placeholder, maxLines = 1)
                    }
                    field()
                }
            },
        )
        if (suffix != null) {
            Spacer(Modifier.width(suffixSpacing))
            IosText(suffix, style = IosTheme.type.body, color = suffixColor.takeOrElse { colors.secondaryLabel })
        }
    }
}

/** カードの中の小さい注意書き(footnote)。 */
@Composable
fun IosNoteRow(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    icon: ImageVector? = null,
    phraseBreak: Boolean = false,
    // iOS の和文は約1%広い。折り返しの位置が合わない注記だけ、右を狭めて合わせる。
    extraEnd: Dp = 0.dp,
) {
    val colors = IosTheme.colors
    val padding = LocalIosRowPadding.current
    val tint = color.takeOrElse { colors.secondaryLabel }
    Row(
        modifier = Modifier
            .iosDividerInset(padding)
            .then(modifier)
            .fillMaxWidth()
            .heightIn(min = IosRowMinHeight)
            .padding(start = padding, end = padding + extraEnd, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        val style = IosTheme.type.footnote
        IosText(text, style = if (phraseBreak) style.copy(lineBreak = PhraseBreak) else style, color = tint)
    }
}
