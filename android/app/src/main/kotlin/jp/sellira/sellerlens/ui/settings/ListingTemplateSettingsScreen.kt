package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.ui.ios.IosNoteRow
import jp.sellira.sellerlens.ui.ios.IosSection
import jp.sellira.sellerlens.ui.ios.LocalIosRowPadding
import jp.sellira.sellerlens.ui.ios.iosVisualTransformation
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * 出品説明文テンプレート(コンディション 5 種)。入力のたびに保存する。
 * 入力欄は画面の中に持った文字列を表示に使い、変更のたびに store へ書く
 * (store の値を直結すると、日本語の変換中に文字が飛ぶことがあるため)。
 */
@Composable
fun ListingTemplateSettingsScreen(store: ListingSettingsStore, onBack: () -> Unit, modifier: Modifier = Modifier) {
    SettingsSubScreen(stringResource(R.string.settings_listing_templates), onBack, modifier) {
        ListingConditionType.entries.forEachIndexed { index, condition ->
            var text by rememberSaveable(condition.wire) { mutableStateOf(store.template(condition)) }
            IosSection(header = condition.displayName, topSpacing = if (index == 0) 0.dp else 17.7.dp) {
                TemplateEditor(text) {
                    text = it
                    store.setTemplate(condition, it)
                }
            }
        }
        IosSection {
            IosNoteRow(stringResource(R.string.listing_template_note))
        }
    }
}

/** iOS の TextEditor と同じ、枠の無い複数行の入力欄。カードのどこを押しても入力できる。 */
@Composable
private fun TemplateEditor(value: String, onValueChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val colors = IosTheme.colors
    val style = IosTheme.type.body
    val padding = LocalIosRowPadding.current
    Box(
        Modifier
            .fillMaxWidth()
            .clickable(indication = null, interactionSource = null) { focus.requestFocus() }
            .heightIn(min = 110.dp)
            .padding(start = padding + 5.dp, end = padding + 5.dp, top = 22.dp, bottom = 23.5.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = style.copy(color = colors.label),
            cursorBrush = SolidColor(colors.tint),
            visualTransformation = iosVisualTransformation(style),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}
