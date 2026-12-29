package jp.sellira.sellerlens.ui.settings

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.ios.IosAlert
import jp.sellira.sellerlens.ui.ios.IosAlertButton
import jp.sellira.sellerlens.ui.ios.IosButtonRow
import jp.sellira.sellerlens.ui.ios.IosNoteRow
import jp.sellira.sellerlens.ui.ios.IosRow
import jp.sellira.sellerlens.ui.ios.IosSection
import jp.sellira.sellerlens.ui.ios.IosSpinner
import jp.sellira.sellerlens.ui.ios.IosTextFieldRow
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * Keepa 連携の画面(設定タブの下位画面。Pro 限定)。キーは常に伏せ字で表示し、入力中の文字列は
 * ViewModel の状態だけで持つ(savedInstanceState には保存しない)。
 */
@Composable
fun KeepaLinkScreen(container: AppContainer, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel: KeepaLinkViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                KeepaLinkViewModel(container.settings, container.apiClient) as T
        },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // 閉じる経路(戻る・矢印)によらず、画面が消えたら接続テストと編集途中の状態を捨てる。
    DisposableEffect(Unit) { onDispose { viewModel.onScreenClosed() } }

    val colors = IosTheme.colors
    val fieldLabel = stringResource(R.string.keepa_link_field_label)
    SettingsSubScreen(stringResource(R.string.keepa_link_title), onBack, modifier) {
        IosSection {
            IosTextFieldRow(
                value = state.input,
                onValueChange = viewModel::onInputChange,
                placeholder = fieldLabel,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                fieldModifier = Modifier.semantics { contentDescription = fieldLabel },
            )
            state.errorText?.let { text ->
                IosNoteRow(text, color = colors.red, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (state.savedNotice) {
                IosNoteRow(
                    stringResource(R.string.keepa_link_saved),
                    color = colors.tint,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            IosNoteRow(stringResource(R.string.keepa_link_note), phraseBreak = true, extraEnd = 9.dp)
        }
        // iOS は入力と同時に保存するが、Android は「保存」で確定する(保存・削除は接続テストと同じ枠に置く)。
        IosSection {
            IosButtonRow(stringResource(R.string.keepa_link_save), onClick = viewModel::save, enabled = state.isDirty)
            if (state.hasSavedKey) {
                IosButtonRow(stringResource(R.string.keepa_link_delete), onClick = viewModel::delete, color = colors.red)
            }
            val canTest = state.hasSavedKey && !state.isDirty && !state.isTesting
            IosRow(
                label = stringResource(R.string.keepa_link_test),
                labelColor = if (canTest) colors.tint else colors.tertiaryLabel,
                dimsWhenDisabled = false,
                enabled = canTest,
                onClick = viewModel::testConnection,
                trailing = if (state.isTesting) ({ IosSpinner() }) else null,
            )
        }
    }

    state.testResult?.let { result ->
        IosAlert(
            title = result.title,
            message = result.message,
            buttons = listOf(IosAlertButton(stringResource(R.string.keepa_link_ok), onClick = viewModel::dismissTestResult)),
            onDismissRequest = viewModel::dismissTestResult,
        )
    }
}
