package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ProfitAlertInput
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.store.ShippingKind
import jp.sellira.sellerlens.ui.common.CompactNumberField

/** 送料設定。配送料(購入者が払う)と発送費用(自分が払う)の名前つき金額を登録し、使うものを選ぶ。 */
@Composable
fun ShippingPresetSettingsScreen(store: ListingSettingsStore, onBack: () -> Unit, modifier: Modifier = Modifier) {
    // 追加ダイアログを開いている種類。"" は閉じている。
    var addingKind by rememberSaveable { mutableStateOf("") }

    Column(modifier = modifier.fillMaxSize()) {
        SettingsScreenHeader(stringResource(R.string.settings_listing_shipping), onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                stringResource(R.string.shipping_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PresetSection(store, ShippingKind.INCOME, R.string.shipping_section_income, R.string.shipping_income_note) { addingKind = ShippingKind.INCOME.name }
            PresetSection(store, ShippingKind.COST, R.string.shipping_section_cost, R.string.shipping_cost_note) { addingKind = ShippingKind.COST.name }
        }
    }

    val kind = ShippingKind.entries.firstOrNull { it.name == addingKind }
    if (kind != null) {
        AddPresetDialog(store, kind, onClose = { addingKind = "" })
    }
}

@Composable
private fun PresetSection(store: ListingSettingsStore, kind: ShippingKind, title: Int, note: Int, onAdd: () -> Unit) {
    val list by store.presets(kind).collectAsStateWithLifecycle()
    SectionTitle(stringResource(title), modifier = Modifier.padding(top = 24.dp))
    list.presets.forEach { preset ->
        key(preset.id) {
            val selected = preset.id == list.selectedId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(vertical = 4.dp)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { store.selectPreset(kind, preset.id) }),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RadioButton(selected = selected, onClick = null)
                Text(preset.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                CompactNumberField(
                    value = preset.amount,
                    onCommit = { store.setPresetAmount(kind, preset.id, it) },
                    placeholder = stringResource(R.string.shipping_amount_placeholder),
                )
                Text(stringResource(R.string.shipping_yen), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = { store.removePreset(kind, preset.id) }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.shipping_delete))
                }
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onAdd),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.shipping_add), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
    }
    Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** 名前と金額の入力。不正なら閉じず、該当の欄の下に赤字を出す。外側を押しても閉じない。 */
@Composable
private fun AddPresetDialog(store: ListingSettingsStore, kind: ShippingKind, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf("") }
    var nameError by rememberSaveable { mutableStateOf<String?>(null) }
    var amountError by rememberSaveable { mutableStateOf<String?>(null) }
    val title = if (kind == ShippingKind.INCOME) R.string.shipping_add_income_title else R.string.shipping_add_cost_title

    AlertDialog(
        onDismissRequest = onClose,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; nameError = null },
                    singleLine = true,
                    isError = nameError != null,
                    placeholder = { Text(stringResource(R.string.shipping_name_placeholder)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                nameError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = ProfitAlertInput.sanitize(it); amountError = null },
                        singleLine = true,
                        isError = amountError != null,
                        placeholder = { Text(stringResource(R.string.shipping_amount_placeholder)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier.weight(1f),
                    )
                    Text(stringResource(R.string.shipping_yen), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                amountError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val errors = store.addPreset(kind, name, amountText)
                nameError = errors.name
                amountError = errors.amount
                if (errors.name == null && errors.amount == null) onClose()
            }) { Text(stringResource(R.string.common_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.settings_cancel)) }
        },
    )
}
