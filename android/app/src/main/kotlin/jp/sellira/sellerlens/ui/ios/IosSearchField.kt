package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * 検索欄(高さ 38、角丸 10)。文字があり [clearDescription] を渡すと、右に消すボタンを出す。
 * 焦点の監視などは [fieldModifier] に付ける。
 */
@Composable
fun IosSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    clearDescription: String? = null,
    iconDescription: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    contentPadding: Dp = 8.dp,
    iconSpacing: Dp = 8.dp,
) {
    val colors = IosTheme.colors
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = IosTheme.type.body.copy(color = colors.label),
        visualTransformation = iosVisualTransformation(IosTheme.type.body),
        cursorBrush = SolidColor(colors.tint),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        modifier = modifier.fillMaxWidth().then(fieldModifier),
        decorationBox = { field ->
            Row(
                modifier = Modifier
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.secondaryBackground)
                    .padding(horizontal = contentPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(IosIcons.Magnifier, contentDescription = iconDescription, tint = colors.secondaryLabel)
                Spacer(Modifier.width(iconSpacing))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        IosText(placeholder, style = IosTheme.type.body, color = colors.placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    field()
                }
                if (value.isNotEmpty() && clearDescription != null) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button) { onValueChange("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Cancel, clearDescription, tint = colors.secondaryLabel, modifier = Modifier.size(18.dp))
                    }
                }
            }
        },
    )
}
