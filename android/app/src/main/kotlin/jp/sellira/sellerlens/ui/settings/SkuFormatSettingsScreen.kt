package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZoneId
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.SkuComponent
import jp.sellira.sellerlens.models.SkuGenerator
import jp.sellira.sellerlens.store.ListingSettingsStore

/**
 * SKU フォーマット(部品の並び)。iOS はドラッグで並べ替えるが、Android は行ごとの「上へ」「下へ」「削除」ボタン。
 * 部品は位置で指す(同じ部品を複数置けるため)。
 */
@Composable
fun SkuFormatSettingsScreen(store: ListingSettingsStore, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val format by store.skuFormat.collectAsStateWithLifecycle()
    val preventDuplicate by store.preventDuplicateSku.collectAsStateWithLifecycle()
    // 画面を開いた時刻で固定する(プレビューの日付が、開いている間に変わらないように)。
    val openedAt = rememberSaveable { System.currentTimeMillis() }
    val preview = SkuFormatEdit.preview(format, openedAt, ZoneId.systemDefault())
    // 編集中の自由文字の位置(-1 は閉じている)と入力中の文字列。
    var editingIndex by rememberSaveable { mutableIntStateOf(-1) }
    var editingText by rememberSaveable { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        SettingsScreenHeader(stringResource(R.string.settings_listing_sku_format), onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            SectionTitle(stringResource(R.string.sku_format_section_preview))
            Text(
                preview.ifEmpty { " " },
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            if (preview.length > SkuGenerator.MAX_LENGTH) {
                Text(
                    stringResource(R.string.sku_format_over_limit),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            SectionTitle(stringResource(R.string.sku_format_section_parts), modifier = Modifier.padding(top = 24.dp))
            format.forEachIndexed { index, component ->
                ComponentRow(
                    component = component,
                    isFirst = index == 0,
                    isLast = index == format.lastIndex,
                    onEdit = {
                        editingText = (component as? SkuComponent.Text)?.value.orEmpty()
                        editingIndex = index
                    },
                    onUp = { store.setSkuFormat(SkuFormatEdit.moveUp(format, index)) },
                    onDown = { store.setSkuFormat(SkuFormatEdit.moveDown(format, index)) },
                    onDelete = { store.setSkuFormat(SkuFormatEdit.removeAt(format, index)) },
                )
            }
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { menuOpen = true },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.sku_format_add_part), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    ADDABLE.forEach { component ->
                        DropdownMenuItem(
                            text = { Text(component.displayName) },
                            onClick = {
                                menuOpen = false
                                store.setSkuFormat(format + component)
                            },
                        )
                    }
                }
            }

            SectionTitle(stringResource(R.string.sku_format_section_duplicate), modifier = Modifier.padding(top = 24.dp))
            SettingsSwitchRow(stringResource(R.string.sku_format_prevent_duplicate), preventDuplicate, { store.setPreventDuplicateSku(it) })
            Text(
                stringResource(R.string.sku_format_prevent_duplicate_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )
        }
    }

    if (editingIndex >= 0) {
        AlertDialog(
            onDismissRequest = { editingIndex = -1 },
            title = { Text(stringResource(R.string.sku_format_edit_title)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.sku_format_edit_caption),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = editingText,
                        onValueChange = { editingText = SkuGenerator.sanitizeText(it) },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.sku_format_edit_placeholder)) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    store.setSkuFormat(SkuFormatEdit.replaceText(format, editingIndex, editingText))
                    editingIndex = -1
                }) { Text(stringResource(R.string.sku_format_edit_done)) }
            },
            dismissButton = {
                TextButton(onClick = { editingIndex = -1 }) { Text(stringResource(R.string.settings_cancel)) }
            },
        )
    }
}

private val ADDABLE: List<SkuComponent> = listOf(
    SkuComponent.Year4, SkuComponent.Year2, SkuComponent.Month, SkuComponent.Day,
    SkuComponent.ProductCode, SkuComponent.Text(""), SkuComponent.Sequence, SkuComponent.Quantity,
)

@Composable
private fun ComponentRow(
    component: SkuComponent,
    isFirst: Boolean,
    isLast: Boolean,
    onEdit: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val labelModifier = Modifier.weight(1f).let { if (component is SkuComponent.Text) it.clickable(onClick = onEdit) else it }
        Column(modifier = labelModifier.padding(vertical = 4.dp)) {
            if (component is SkuComponent.Text) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(component.displayName, style = MaterialTheme.typography.bodyLarge)
                    if (component.value.isEmpty()) {
                        Text(
                            stringResource(R.string.sku_format_text_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(component.value, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
                    }
                }
            } else {
                Text(component.displayName, style = MaterialTheme.typography.bodyLarge)
            }
            if (component == SkuComponent.Sequence) {
                Text(
                    stringResource(R.string.sku_format_sequence_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onUp, enabled = !isFirst) {
            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.sku_format_move_up))
        }
        IconButton(onClick = onDown, enabled = !isLast) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.sku_format_move_down))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.sku_format_delete))
        }
    }
}
