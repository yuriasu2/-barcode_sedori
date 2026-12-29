package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.billing.RedeemResult
import jp.sellira.sellerlens.ui.ios.IosAlert
import jp.sellira.sellerlens.ui.ios.IosAlertButton
import jp.sellira.sellerlens.ui.ios.IosAlertRole
import jp.sellira.sellerlens.ui.ios.IosSpinner
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.iosVisualTransformation
import jp.sellira.sellerlens.ui.theme.IosTheme
import kotlinx.coroutines.launch

private const val MAX_CODE_LENGTH = 64

/**
 * 審査用コードの入力。入力は保存しない。
 * 閉じると結果を受け取るのをやめるので、[onRedeem] は閉じても引き換えが途中で切れないように作ること。
 */
@Composable
internal fun RedeemCodeDialog(onRedeem: suspend (String) -> RedeemResult, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var errorId by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    val colors = IosTheme.colors
    val style = IosTheme.type.body
    // ダイアログの中で取る: 外で取ると、後ろの画面のフォーカスを外すだけでキーボードが閉じない。
    var dialogFocus by remember { mutableStateOf<FocusManager?>(null) }
    fun submit() {
        // キーボードを閉じる: 文字が大きいと、失敗の文言が出たときにボタンがキーボードの下に隠れる。
        dialogFocus?.clearFocus()
        checking = true
        errorId = null
        scope.launch {
            val result = onRedeem(code)
            checking = false
            errorId = when (result) {
                RedeemResult.SUCCESS -> null
                RedeemResult.INVALID -> R.string.redeem_code_invalid
                RedeemResult.BUSY -> R.string.redeem_code_busy
                RedeemResult.FAILED -> R.string.redeem_code_failed
            }
            if (result == RedeemResult.SUCCESS) onDismiss()
        }
    }

    IosAlert(
        title = stringResource(R.string.redeem_code_title),
        message = stringResource(R.string.redeem_code_message),
        buttons = listOf(
            IosAlertButton(stringResource(R.string.redeem_code_close), IosAlertRole.Cancel, onClick = onDismiss),
            IosAlertButton(stringResource(R.string.redeem_code_submit), enabled = !checking && code.isNotBlank(), onClick = ::submit),
        ),
        onDismissRequest = onDismiss,
    ) {
        val focusManager = LocalFocusManager.current
        SideEffect { dialogFocus = focusManager }
        BasicTextField(
            value = code,
            onValueChange = {
                code = it.take(MAX_CODE_LENGTH)
                errorId = null
            },
            // 確認中は変えさせない: 前の入力の結果が、新しい文字の下に出るため。
            enabled = !checking,
            singleLine = true,
            textStyle = style.copy(color = colors.label),
            cursorBrush = SolidColor(colors.tint),
            visualTransformation = iosVisualTransformation(style),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
            ),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { field ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .background(if (colors.isDark) colors.card else colors.background, CircleShape)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { field() }
            },
        )
        errorId?.let {
            IosText(
                stringResource(it),
                style = IosTheme.type.footnote,
                color = colors.red,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp),
            )
        }
        if (checking) {
            IosSpinner(Modifier.padding(top = 12.dp).align(Alignment.CenterHorizontally), size = 24.dp)
        }
    }
}
