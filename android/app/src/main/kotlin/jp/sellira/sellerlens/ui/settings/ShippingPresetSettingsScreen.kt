package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ProfitAlertInput
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.store.ShippingKind
import jp.sellira.sellerlens.ui.common.CompactNumberField
import jp.sellira.sellerlens.ui.ios.IosButtonRow
import jp.sellira.sellerlens.ui.ios.IosDivider
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosNoteRow
import jp.sellira.sellerlens.ui.ios.IosRowMinHeight
import jp.sellira.sellerlens.ui.ios.IosSection
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.LocalIosRowPadding
import jp.sellira.sellerlens.ui.ios.iosVisualTransformation
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 送料設定。配送料(購入者が払う)と発送費用(自分が払う)の名前つき金額を登録し、使うものを選ぶ。 */
@Composable
fun ShippingPresetSettingsScreen(store: ListingSettingsStore, onBack: () -> Unit, modifier: Modifier = Modifier) {
    // 追加ダイアログを開いている種類。"" は閉じている。
    var addingKind by rememberSaveable { mutableStateOf("") }

    SettingsSubScreen(stringResource(R.string.settings_listing_shipping), onBack, modifier) {
        IosSection {
            IosNoteRow(stringResource(R.string.shipping_notice), phraseBreak = true)
        }
        PresetSection(store, ShippingKind.INCOME, R.string.shipping_section_income, R.string.shipping_income_note) { addingKind = ShippingKind.INCOME.name }
        PresetSection(store, ShippingKind.COST, R.string.shipping_section_cost, R.string.shipping_cost_note) { addingKind = ShippingKind.COST.name }
    }

    val kind = ShippingKind.entries.firstOrNull { it.name == addingKind }
    if (kind != null) {
        AddPresetDialog(store, kind, onClose = { addingKind = "" })
    }
}

@Composable
private fun PresetSection(store: ListingSettingsStore, kind: ShippingKind, title: Int, note: Int, onAdd: () -> Unit) {
    val list by store.presets(kind).collectAsStateWithLifecycle()
    val colors = IosTheme.colors
    val padding = LocalIosRowPadding.current
    IosSection(header = stringResource(title)) {
        list.presets.forEach { preset ->
            key(preset.id) {
                val selected = preset.id == list.selectedId
                SwipeToDeleteRow(
                    stringResource(R.string.shipping_delete),
                    onDelete = { store.removePreset(kind, preset.id) },
                    dividerInset = padding + 30.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { store.selectPreset(kind, preset.id) })
                            .heightIn(min = IosRowMinHeight)
                            .padding(start = padding, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (selected) IosIcons.CheckmarkCircleFill else IosIcons.Circle,
                            contentDescription = null,
                            tint = if (selected) colors.tint else colors.secondaryLabel,
                        )
                        Spacer(Modifier.width(8.dp))
                        IosText(preset.name, style = IosTheme.type.body, color = colors.label, modifier = Modifier.weight(1f))
                        CompactNumberField(
                            value = preset.amount,
                            onCommit = { store.setPresetAmount(kind, preset.id, it) },
                            placeholder = stringResource(R.string.shipping_amount_placeholder),
                        )
                        IosText(stringResource(R.string.shipping_yen), style = IosTheme.type.body, color = colors.secondaryLabel)
                        // 押せる範囲は広く取る(絵は右の余白の位置)。
                        Box(
                            Modifier
                                .size(width = 30.dp + padding - 4.dp, height = 48.dp)
                                .clickable(role = Role.Button) { store.removePreset(kind, preset.id) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(IosIcons.Trash, contentDescription = stringResource(R.string.shipping_delete), tint = colors.secondaryLabel, modifier = Modifier.size(26.dp))
                        }
                    }
                }
            }
        }
        IosButtonRow(
            stringResource(R.string.shipping_add),
            onClick = onAdd,
            leading = { Icon(IosIcons.PlusThin, contentDescription = null, tint = colors.tint) },
        )
        // iOS の折り返しに合わせる(配送料の説明は文字の切れ目、発送費用の説明は文節の切れ目)。
        IosNoteRow(stringResource(note), phraseBreak = kind == ShippingKind.COST)
    }
}

/**
 * 名前と金額の入力(iOS の自前のポップアップと同じ形: 角丸 14、枠つきの入力欄、線で区切った2つのボタン)。
 * 不正なら閉じず、該当の欄の下に赤字を出す。外側を押しても閉じない。
 */
@Composable
private fun AddPresetDialog(store: ListingSettingsStore, kind: ShippingKind, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf("") }
    var nameError by rememberSaveable { mutableStateOf<String?>(null) }
    var amountError by rememberSaveable { mutableStateOf<String?>(null) }
    val title = if (kind == ShippingKind.INCOME) R.string.shipping_add_income_title else R.string.shipping_add_cost_title
    val colors = IosTheme.colors
    val nameFocus = remember { FocusRequester() }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0.4f) }
        // 開いた直後に名前を入力できるようにする。
        LaunchedEffect(Unit) { nameFocus.requestFocus() }
        Column(
            modifier = Modifier
                .padding(horizontal = 40.dp, vertical = 24.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (colors.isDark) colors.card else colors.background)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IosText(
                stringResource(title),
                style = IosTheme.type.headline,
                color = colors.label,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp).semantics { heading() },
            )
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BorderedField(
                    value = name,
                    onValueChange = { name = it; nameError = null },
                    placeholder = stringResource(R.string.shipping_name_placeholder),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().focusRequester(nameFocus),
                )
                nameError?.let { IosText(it, style = IosTheme.type.footnote, color = colors.red) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    BorderedField(
                        value = amountText,
                        onValueChange = { amountText = ProfitAlertInput.sanitize(it); amountError = null },
                        placeholder = stringResource(R.string.shipping_amount_placeholder),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier.weight(1f),
                    )
                    IosText(stringResource(R.string.shipping_yen), style = IosTheme.type.body, color = colors.secondaryLabel)
                }
                amountError?.let { IosText(it, style = IosTheme.type.footnote, color = colors.red) }
            }
            IosDivider()
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                PopupButton(stringResource(R.string.settings_cancel), FontWeight.Normal, Modifier.weight(1f), onClose)
                Box(Modifier.width(1.dp).fillMaxHeight().background(colors.separator))
                PopupButton(stringResource(R.string.common_ok), FontWeight.SemiBold, Modifier.weight(1f)) {
                    val errors = store.addPreset(kind, name, amountText)
                    nameError = errors.name
                    amountError = errors.amount
                    if (errors.name == null && errors.amount == null) onClose()
                }
            }
        }
    }
}

/** iOS の `.roundedBorder` の入力欄。 */
@Composable
private fun BorderedField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardOptions: KeyboardOptions,
    modifier: Modifier = Modifier,
) {
    val colors = IosTheme.colors
    val style = IosTheme.type.body
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = style.copy(color = colors.label),
        cursorBrush = SolidColor(colors.tint),
        visualTransformation = iosVisualTransformation(style),
        keyboardOptions = keyboardOptions,
        modifier = modifier,
        decorationBox = { field ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 34.dp)
                    .border(1.dp, colors.separator, RoundedCornerShape(6.dp))
                    .padding(horizontal = 7.dp, vertical = 5.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) IosText(placeholder, style = style, color = colors.placeholder, maxLines = 1)
                field()
            }
        },
    )
}

@Composable
private fun PopupButton(text: String, weight: FontWeight, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        IosText(text, style = IosTheme.type.body.copy(fontWeight = weight), color = IosTheme.colors.tint)
    }
}
