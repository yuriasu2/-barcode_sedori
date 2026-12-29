package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosRow
import jp.sellira.sellerlens.ui.ios.IosRowMinHeight
import jp.sellira.sellerlens.ui.ios.IosSection
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.LocalIosRowPadding
import jp.sellira.sellerlens.ui.ios.iosVisualTransformation
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 仕入先の登録(仕入れフォームの選択肢になる)。iOS と同じく、行を左へ払うと削除できる。 */
@Composable
fun SupplierSettingsScreen(store: ListingSettingsStore, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val suppliers by store.suppliers.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val trimmed = input.trim()
    val canAdd = trimmed.isNotEmpty() && trimmed !in suppliers

    fun add() {
        if (store.addSupplier(input)) input = ""
    }

    SettingsSubScreen(stringResource(R.string.settings_listing_suppliers), onBack, modifier) {
        IosSection(header = stringResource(R.string.supplier_section), topSpacing = 0.dp) {
            suppliers.forEach { name ->
                key(name) {
                    SwipeToDeleteRow(stringResource(R.string.supplier_delete), onDelete = { store.removeSupplier(name) }) {
                        IosRow(label = name)
                    }
                }
            }
            AddRow(input, { input = it }, canAdd, ::add)
        }
    }
}

/** 入力欄と右の丸い「+」。 */
@Composable
private fun AddRow(value: String, onValueChange: (String) -> Unit, canAdd: Boolean, onAdd: () -> Unit) {
    val colors = IosTheme.colors
    val style = IosTheme.type.body
    val padding = LocalIosRowPadding.current
    val focus = remember { FocusRequester() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(indication = null, interactionSource = null) { focus.requestFocus() }
            .heightIn(min = IosRowMinHeight)
            .padding(start = padding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = style.copy(color = colors.label),
            cursorBrush = SolidColor(colors.tint),
            visualTransformation = iosVisualTransformation(style),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onAdd() }),
            modifier = Modifier.weight(1f).focusRequester(focus),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        IosText(stringResource(R.string.supplier_add_placeholder), style = style, color = colors.placeholder, maxLines = 1)
                    }
                    field()
                }
            },
        )
        // 見た目は 17dp の丸。押せる範囲は広く取る。
        Box(
            Modifier
                .size(width = 36.dp + padding, height = 48.dp)
                .clickable(enabled = canAdd, role = Role.Button, onClick = onAdd),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                IosIcons.PlusCircleFill,
                contentDescription = stringResource(R.string.supplier_add),
                tint = if (canAdd) colors.tint else colors.secondaryLabel.copy(alpha = 0.35f),
            )
        }
    }
}
