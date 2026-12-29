package jp.sellira.sellerlens.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.models.ProfitAlertInput
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.iosVisualTransformation
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * 数字だけ・9 桁までの小さい入力欄(iOS の枠の無い右寄せの TextField)。フォーカスが外れたとき・
 * キーボードの「完了」・画面を離れるときに確定する(空なら直前の値に戻す)。確定の規則は利益アラート設定の数値欄と同じ。
 */
@Composable
fun CompactNumberField(value: Int, onCommit: (Int) -> Unit, modifier: Modifier = Modifier, placeholder: String = "") {
    var text by rememberSaveable(value) { mutableStateOf(value.toString()) }
    var hadFocus by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val currentText by rememberUpdatedState(text)
    val currentValue by rememberUpdatedState(value)
    val currentCommit by rememberUpdatedState(onCommit)

    fun commit() {
        val committed = ProfitAlertInput.commit(currentText, currentValue)
        text = committed.toString()
        if (committed != currentValue) currentCommit(committed)
    }
    DisposableEffect(Unit) { onDispose { if (hadFocus) commit() } }

    val colors = IosTheme.colors
    val style = IosTheme.type.body
    BasicTextField(
        value = text,
        onValueChange = { text = ProfitAlertInput.sanitize(it) },
        singleLine = true,
        textStyle = style.copy(color = colors.label, textAlign = TextAlign.End),
        cursorBrush = SolidColor(colors.tint),
        visualTransformation = iosVisualTransformation(style, GroupedNumberTransformation),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = modifier
            .width(70.dp)
            .onFocusChanged {
                if (it.isFocused) {
                    hadFocus = true
                } else if (hadFocus) {
                    hadFocus = false
                    commit()
                }
            },
        decorationBox = { field ->
            Box(contentAlignment = Alignment.CenterEnd) {
                if (text.isEmpty() && placeholder.isNotEmpty()) IosText(placeholder, style = style, color = colors.placeholder, maxLines = 1)
                field()
            }
        },
    )
}
