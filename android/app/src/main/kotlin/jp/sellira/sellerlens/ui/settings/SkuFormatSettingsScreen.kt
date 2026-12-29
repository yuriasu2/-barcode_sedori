package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZoneId
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.SkuComponent
import jp.sellira.sellerlens.models.SkuGenerator
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.ui.ios.IosCapsuleButton
import jp.sellira.sellerlens.ui.ios.IosGroupedList
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosMenu
import jp.sellira.sellerlens.ui.ios.IosMenuItem
import jp.sellira.sellerlens.ui.ios.IosNavBar
import jp.sellira.sellerlens.ui.ios.IosNoteRow
import jp.sellira.sellerlens.ui.ios.IosRow
import jp.sellira.sellerlens.ui.ios.IosRowMinHeight
import jp.sellira.sellerlens.ui.ios.IosSection
import jp.sellira.sellerlens.ui.ios.IosSheet
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.IosTextFieldRow
import jp.sellira.sellerlens.ui.ios.IosToggleRow
import jp.sellira.sellerlens.ui.ios.LocalIosRowPadding
import jp.sellira.sellerlens.ui.ios.PhraseBreak
import jp.sellira.sellerlens.ui.ios.iosDividerInset
import jp.sellira.sellerlens.ui.ios.iosLineBox
import jp.sellira.sellerlens.ui.theme.IosTheme
import kotlin.math.abs

/**
 * SKU フォーマット(部品の並び)。iOS と同じく「編集」中に取っ手で並べ替え・赤い印で削除し、ふだんは行を左へ払って削除できる。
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
    // iOS の EditButton と同じ「編集」中は、削除の印と並べ替えの取っ手を出す。
    var editMode by rememberSaveable { mutableStateOf(false) }
    val reorder = remember { ReorderState() }
    val colors = IosTheme.colors
    val mono = IosTheme.type.body.copy(fontFamily = FontFamily.Monospace)

    SettingsSubScreen(
        title = stringResource(R.string.settings_listing_sku_format),
        onBack = onBack,
        modifier = modifier,
        trailing = {
            IosCapsuleButton(
                stringResource(if (editMode) R.string.sku_format_edit_done else R.string.sku_format_edit_mode),
                onClick = { editMode = !editMode },
            )
        },
    ) {
        IosSection(header = stringResource(R.string.sku_format_section_preview), topSpacing = 0.dp) {
            IosValueRow {
                Text(
                    preview.ifEmpty { " " },
                    style = mono,
                    color = colors.label,
                    modifier = Modifier.iosLineBox(mono),
                )
            }
            if (preview.length > SkuGenerator.MAX_LENGTH) {
                IosNoteRow(stringResource(R.string.sku_format_over_limit), color = colors.red)
            }
        }

        IosSection(header = stringResource(R.string.sku_format_section_parts)) {
            format.forEachIndexed { index, component ->
                ComponentRow(
                    component = component,
                    index = index,
                    count = format.size,
                    editMode = editMode,
                    reorder = reorder,
                    onMove = { from, to ->
                        val current = store.skuFormat.value
                        store.setSkuFormat(if (to < from) SkuFormatEdit.moveUp(current, from) else SkuFormatEdit.moveDown(current, from))
                    },
                    onEdit = {
                        editingText = (component as? SkuComponent.Text)?.value.orEmpty()
                        editingIndex = index
                    },
                    onDelete = { store.setSkuFormat(SkuFormatEdit.removeAt(store.skuFormat.value, index)) },
                )
            }
            IosRow(
                label = stringResource(R.string.sku_format_add_part),
                labelColor = colors.tint,
                leading = { Icon(IosIcons.PlusThin, contentDescription = null, tint = colors.tint) },
                onClick = { menuOpen = true },
                trailing = {
                    IosMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        ADDABLE.forEach { component ->
                            IosMenuItem(
                                component.displayName,
                                onClick = {
                                    menuOpen = false
                                    store.setSkuFormat(format + component)
                                },
                            )
                        }
                    }
                },
            )
        }

        IosSection(header = stringResource(R.string.sku_format_section_duplicate)) {
            IosToggleRow(
                stringResource(R.string.sku_format_prevent_duplicate),
                preventDuplicate,
                { store.setPreventDuplicateSku(it) },
            )
            IosNoteRow(stringResource(R.string.sku_format_prevent_duplicate_note))
        }
    }

    if (editingIndex >= 0) {
        IosSheet(onDismissRequest = { editingIndex = -1 }) {
            IosNavBar(
                title = stringResource(R.string.sku_format_edit_title),
                modifier = Modifier.padding(top = 16.dp).sheetDragHandle(),
                leading = { IosCapsuleButton(stringResource(R.string.settings_cancel), onClick = { dismiss() }) },
                trailing = {
                    IosCapsuleButton(
                        stringResource(R.string.sku_format_edit_done),
                        onClick = {
                            store.setSkuFormat(SkuFormatEdit.replaceText(store.skuFormat.value, editingIndex, editingText))
                            dismiss()
                        },
                    )
                },
            )
            IosGroupedList(modifier = Modifier.weight(1f), bottomPadding = 35.dp) {
                IosSection(header = stringResource(R.string.sku_format_edit_caption), topSpacing = 0.dp) {
                    IosTextFieldRow(
                        value = editingText,
                        onValueChange = { editingText = SkuGenerator.sanitizeText(it) },
                        placeholder = stringResource(R.string.sku_format_edit_placeholder),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    )
                }
            }
        }
    }
}

private val ADDABLE: List<SkuComponent> = listOf(
    SkuComponent.Year4, SkuComponent.Year2, SkuComponent.Month, SkuComponent.Day,
    SkuComponent.ProductCode, SkuComponent.Text(""), SkuComponent.Sequence, SkuComponent.Quantity,
)

/** 取っ手で引いている行の位置とずれ。部品は位置で指す(同じ部品を複数置けるため)。 */
private class ReorderState {
    var index by mutableIntStateOf(-1)
    var offset by mutableFloatStateOf(0f)
    val heights = HashMap<Int, Int>()

    fun drag(delta: Float, count: Int, onMove: (Int, Int) -> Unit) {
        if (index < 0) return
        offset += delta
        val to = if (offset > 0) index + 1 else index - 1
        if (to !in 0 until count) return
        val height = heights[to] ?: return
        if (abs(offset) < height / 2f) return
        onMove(index, to)
        offset -= if (to > index) height else -height
        index = to
    }

    fun end() {
        index = -1
        offset = 0f
    }
}

/** 文字だけの行(プレビュー)。 */
@Composable
private fun IosValueRow(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = IosRowMinHeight).padding(horizontal = LocalIosRowPadding.current, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) { content() }
}

@Composable
private fun ComponentRow(
    component: SkuComponent,
    index: Int,
    count: Int,
    editMode: Boolean,
    reorder: ReorderState,
    onMove: (Int, Int) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = IosTheme.colors
    val padding = LocalIosRowPadding.current
    val up = stringResource(R.string.sku_format_move_up)
    val down = stringResource(R.string.sku_format_move_down)
    val delete = stringResource(R.string.sku_format_delete)
    val currentCount by rememberUpdatedState(count)
    val currentMove by rememberUpdatedState(onMove)
    val dragging = reorder.index == index

    val row: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (component is SkuComponent.Text && !editMode) Modifier.clickable(role = Role.Button, onClick = onEdit) else Modifier)
                .heightIn(min = IosRowMinHeight)
                // 2行の注記がある枝番の行は、iOS では上下の余白が広い。
                .padding(horizontal = padding, vertical = if (component == SkuComponent.Sequence) 12.5.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (editMode) {
                Box(
                    Modifier.size(22.dp).clickable(role = Role.Button, onClick = onDelete),
                    contentAlignment = Alignment.Center,
                ) { Icon(IosIcons.MinusCircleFill, contentDescription = delete, tint = colors.red) }
                Spacer(Modifier.width(12.dp))
            }
            val style = IosTheme.type.body
            when (component) {
                is SkuComponent.Text -> {
                    IosText(component.displayName, style = style, color = colors.label, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    if (component.value.isEmpty()) {
                        IosText(stringResource(R.string.sku_format_text_empty), style = style, color = colors.secondaryLabel)
                    } else {
                        val mono = style.copy(fontFamily = FontFamily.Monospace)
                        Text(component.value, style = mono, color = colors.label, modifier = Modifier.iosLineBox(mono))
                    }
                }
                SkuComponent.Sequence -> {
                    IosText(component.displayName, style = style, color = colors.label, modifier = Modifier.alignByBaseline())
                    Spacer(Modifier.width(8.dp))
                    IosText(
                        stringResource(R.string.sku_format_sequence_note),
                        style = IosTheme.type.caption2.copy(lineBreak = PhraseBreak),
                        color = colors.secondaryLabel,
                        modifier = Modifier.weight(1f).alignByBaseline().padding(vertical = 4.dp),
                    )
                }
                else -> IosText(component.displayName, style = style, color = colors.label, modifier = Modifier.weight(1f))
            }
            if (editMode) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .size(width = 30.dp, height = 36.dp)
                        .pointerInput(index) {
                            detectDragGestures(
                                onDragStart = { reorder.index = index },
                                onDragEnd = { reorder.end() },
                                onDragCancel = { reorder.end() },
                            ) { change, amount ->
                                change.consume()
                                reorder.drag(amount.y, currentCount, currentMove)
                            }
                        },
                    contentAlignment = Alignment.CenterEnd,
                ) { Icon(IosIcons.DragHandle, contentDescription = null, tint = colors.tertiaryLabel) }
            }
        }
    }
    val rowModifier = Modifier
        .onSizeChanged { reorder.heights[index] = it.height }
        .zIndex(if (dragging) 1f else 0f)
        .graphicsLayer { translationY = if (dragging) reorder.offset else 0f }
        .then(if (dragging) Modifier.shadow(6.dp).background(colors.card) else Modifier)
        // 読み上げでは行の操作として並べ替えと削除を選べる。
        .semantics {
            customActions = buildList {
                if (index > 0) add(CustomAccessibilityAction(up) { onMove(index, index - 1); true })
                if (index < count - 1) add(CustomAccessibilityAction(down) { onMove(index, index + 1); true })
                add(CustomAccessibilityAction(delete) { onDelete(); true })
            }
        }
    if (editMode) {
        Box(Modifier.iosDividerInset(padding + 34.dp).then(rowModifier)) { row() }
    } else {
        SwipeToDeleteRow(delete, onDelete = onDelete, modifier = rowModifier) { row() }
    }
}
