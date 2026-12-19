package jp.sellira.sellerlens.ui.purchase

import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.store.PurchaseListStore
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.ProfitAlertInput
import jp.sellira.sellerlens.store.PurchaseFormRequest
import jp.sellira.sellerlens.ui.common.Formatters
import jp.sellira.sellerlens.ui.common.LegacyInitialFocusEffect
import jp.sellira.sellerlens.ui.common.ProductSummaryHeader
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.notice.WarningColor
import jp.sellira.sellerlens.models.DangerousGoodsDeclaration
import jp.sellira.sellerlens.ui.purchase.PurchaseFormViewModel.FeesState
import jp.sellira.sellerlens.ui.purchase.PurchaseFormViewModel.RestrictionState

private val CardShape = RoundedCornerShape(14.dp)
private val DateTimeFormat = DateTimeFormatter.ofPattern("yyyy/M/d HH:mm")

/**
 * 「仕入れ内容」フォーム。Amazon 連携画面と同じく画面全体を覆う [Dialog] で出す。
 * ViewModel は [storeOwner] の保存場所に作る(閉じるときに RootScreen が捨てる。画面の作り直しでは残る)。
 * 閉じる操作(キャンセル・戻る・保存の完了)は [onClose] に任せる。戻る・キャンセルは保存しない。
 */
@Composable
fun PurchaseFormScreen(
    container: AppContainer,
    request: PurchaseFormRequest,
    storeOwner: PurchaseFormStoreOwner,
    onClose: () -> Unit,
) {
    val viewModel: PurchaseFormViewModel = viewModel(
        viewModelStoreOwner = storeOwner,
        key = request.key,
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = PurchaseFormViewModel(
                request = request,
                purchaseList = container.purchaseList,
                listingSettings = container.listingSettings,
                settings = container.settings,
                entitlements = container.entitlements,
                api = container.apiClient,
            ) as T
        },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 入力欄にフォーカスがあるまま閉じると、閉じた後の検索タブの入力欄にフォーカスとキーボードが移るので、先に外す。
    val close = {
        focus.clearFocus(force = true)
        keyboard?.hide()
        onClose()
    }

    LaunchedEffect(viewModel) { viewModel.onShown() }
    LaunchedEffect(state.isDone) { if (state.isDone) close() }

    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // Android 8・8.1 だけ。開いた時点で入力欄が勝手に入力状態になるのを防ぐ(API 28 以上では何もしない)。
        LegacyInitialFocusEffect()
        val view = LocalView.current
        val dark = isSystemInDarkTheme()
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            window.setDimAmount(0f)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
                FormTopBar(isNew = state.isNew, canSave = state.canSave, onClose = close, onSave = {
                    focus.clearFocus()
                    viewModel.save()
                })
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        // キーボードの高さの分だけスクロールの枠を縮める(中身の余白にすると、入力中の欄がキーボードの裏に残る)。
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    state.item?.let { item ->
                        ProductSummaryHeader(
                            imageUrl = item.imageUrl,
                            title = item.title,
                            jan = item.janText,
                            asin = item.asin,
                            salesRank = item.salesRank,
                            listPrice = item.listPrice,
                            releaseDate = item.releaseDate,
                            dateLabel = stringResource(R.string.purchase_form_date),
                            dateMillis = state.purchaseDate,
                        )
                    }
                    RestrictionRow(
                        state = state.restriction,
                        onApply = { openInBrowser(context, it) },
                        onRetry = viewModel::retryRestriction,
                    )
                    ListingSection(state, viewModel)
                    InfoSection(state, viewModel)
                }
            }
        }
    }

    if (state.saveFailed) {
        AlertDialog(
            onDismissRequest = viewModel::dismissSaveError,
            text = {
                val blocked by viewModel.loadIssue.collectAsStateWithLifecycle()
                Text(
                    stringResource(
                        if (blocked == PurchaseListStore.LoadIssue.READ_FAILED) R.string.purchase_save_blocked_by_load
                        else R.string.purchase_form_save_failed,
                    ),
                )
            },
            confirmButton = { TextButton(onClick = viewModel::dismissSaveError) { Text(stringResource(R.string.common_close)) } },
        )
    }
}

@Composable
private fun FormTopBar(isNew: Boolean, canSave: Boolean, onClose: () -> Unit, onSave: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左右は中身の幅(文字を最大にしても「キャンセル」が折り返さない)。題は残りの幅の中央。
        if (isNew) {
            TextButton(onClick = onClose) { Text(stringResource(R.string.purchase_form_cancel), maxLines = 1, softWrap = false) }
        } else {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.purchase_form_back))
            }
        }
        Text(
            text = stringResource(R.string.purchase_form_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )
        IconButton(onClick = onSave, enabled = canSave) {
            Icon(
                Icons.Filled.Check,
                contentDescription = stringResource(R.string.purchase_form_save),
                tint = if (canSave) SaveGreen else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            )
        }
    }
}

private val SaveGreen = Color(0xFF16A34A)

/** 出品制限の行。[RestrictionState.Hidden] なら何も出さない。 */
@Composable
private fun RestrictionRow(state: RestrictionState, onApply: (String) -> Unit, onRetry: () -> Unit) {
    if (state == RestrictionState.Hidden) return
    Surface(shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).heightIn(min = 36.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (state) {
                RestrictionState.Checking -> {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.purchase_form_restriction_checking), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                RestrictionState.Allowed ->
                    Text(stringResource(R.string.purchase_form_restriction_allowed), style = MaterialTheme.typography.bodyMedium)
                is RestrictionState.Restricted -> {
                    Text(stringResource(R.string.purchase_form_restriction_restricted), style = MaterialTheme.typography.bodyMedium, color = WarningColor, modifier = Modifier.weight(1f))
                    state.approvalUrl?.let { url ->
                        TextButton(onClick = { onApply(url) }) { Text(stringResource(R.string.purchase_form_restriction_apply)) }
                    }
                }
                RestrictionState.Failed -> {
                    Text(stringResource(R.string.purchase_form_restriction_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.purchase_form_restriction_retry)) }
                }
                RestrictionState.Hidden -> Unit
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp))
        Surface(shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
        }
    }
}

@Composable
private fun ListingSection(state: PurchaseFormViewModel.UiState, vm: PurchaseFormViewModel) {
    SectionCard(stringResource(R.string.purchase_form_section_listing)) {
        MoneyRow(stringResource(R.string.purchase_form_price), state.priceText, vm::setPriceText)
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.purchase_form_shipping), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(yen(state.shippingIncome.toLong()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        MoneyRow(stringResource(R.string.purchase_form_purchase_price), state.purchasePriceText, vm::setPurchasePriceText)
        ProfitRow(state)
        MenuRow(
            label = stringResource(R.string.purchase_form_condition),
            value = state.condition.displayName,
            options = ListingConditionType.entries.map { it.displayName },
            onSelect = { vm.setCondition(ListingConditionType.entries[it]) },
        )
        SyncedTextField(state.conditionNote, vm::setConditionNote, stringResource(R.string.purchase_form_condition_note), maxLines = 6)
        SyncedTextField(
            state.sku, vm::setSku, stringResource(R.string.purchase_form_sku), maxLines = 3, singleLine = false, noNewline = true,
            supportingText = state.skuWarning,
            errorNotice = state.skuNotice,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
            textStyle = MaterialTheme.typography.bodySmall,
        )
        QuantityRow(state.quantity, vm::setQuantity)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Switch) { vm.setUseFba(!state.useFba) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.purchase_form_fba), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = state.useFba, onCheckedChange = null)
        }
        if (state.useFba) DangerousGoodsSection(state, vm)
    }
}

/** FBA のときだけ出す「危険物・電池(FBA)」の申告。「あり」のときはアプリから FBA 出品できない(保存はできる)。 */
@Composable
private fun DangerousGoodsSection(state: PurchaseFormViewModel.UiState, vm: PurchaseFormViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.purchase_form_dg_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.purchase_form_dg_hazmat), style = MaterialTheme.typography.bodyMedium)
        DgChoiceRow(
            options = listOf(
                "none" to R.string.purchase_form_dg_hazmat_none,
                "applicable" to R.string.purchase_form_dg_hazmat_applicable,
            ),
            selected = state.dgHazmat,
            onSelect = vm::setDgHazmat,
        )
        Text(stringResource(R.string.purchase_form_dg_batteries), style = MaterialTheme.typography.bodyMedium)
        DgChoiceRow(
            options = listOf(
                "none" to R.string.purchase_form_dg_batteries_none,
                "required" to R.string.purchase_form_dg_batteries_required,
            ),
            selected = state.dgBatteries,
            onSelect = vm::setDgBatteries,
        )
        // 文言はモデルの定数が正(サーバーの案内文と同じ)。
        val notice = when {
            state.dgBlocksFbaListing -> DangerousGoodsDeclaration.UNSUPPORTED_MESSAGE
            state.dgShowsCaution -> DangerousGoodsDeclaration.CAUTION_MESSAGE
            else -> null
        }
        if (notice != null) Text(notice, style = MaterialTheme.typography.bodySmall, color = WarningColor)
    }
}

@Composable
private fun DgChoiceRow(options: List<Pair<String, Int>>, selected: String, onSelect: (String) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = selected == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(stringResource(label), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun InfoSection(state: PurchaseFormViewModel.UiState, vm: PurchaseFormViewModel) {
    var picking by rememberSaveable { mutableStateOf(PickerStep.NONE) }
    var pickedDate by rememberSaveable { mutableStateOf<Long?>(null) }
    val zone = ZoneId.systemDefault()
    SectionCard(stringResource(R.string.purchase_form_section_info)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { picking = PickerStep.DATE },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.purchase_form_date), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 12.dp))
            Text(
                Instant.ofEpochMilli(state.purchaseDate).atZone(zone).format(DateTimeFormat),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
        val noneLabel = stringResource(R.string.purchase_form_supplier_none)
        MenuRow(
            label = stringResource(R.string.purchase_form_supplier),
            value = state.supplier ?: noneLabel,
            options = listOf(noneLabel) + state.supplierOptions,
            onSelect = { vm.setSupplier(if (it == 0) null else state.supplierOptions[it - 1]) },
        )
        SyncedTextField(state.memo, vm::setMemo, stringResource(R.string.purchase_form_memo), maxLines = 6)
    }

    // 日付 → 時刻の順に選ぶ。キャンセルや外側のタップでは何も変えない。
    when (picking) {
        PickerStep.DATE -> {
            val local = Instant.ofEpochMilli(state.purchaseDate).atZone(zone).toLocalDate()
            val dateState = rememberDatePickerState(initialSelectedDateMillis = local.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
            DatePickerDialog(
                onDismissRequest = { picking = PickerStep.NONE },
                confirmButton = {
                    TextButton(onClick = {
                        pickedDate = dateState.selectedDateMillis
                        picking = if (pickedDate == null) PickerStep.NONE else PickerStep.TIME
                    }) { Text(stringResource(R.string.purchase_form_ok)) }
                },
                dismissButton = { TextButton(onClick = { picking = PickerStep.NONE }) { Text(stringResource(R.string.purchase_form_cancel)) } },
            ) { DatePicker(state = dateState) }
        }
        PickerStep.TIME -> {
            val current = Instant.ofEpochMilli(state.purchaseDate).atZone(zone)
            val timeState = rememberTimePickerState(initialHour = current.hour, initialMinute = current.minute, is24Hour = true)
            AlertDialog(
                onDismissRequest = { picking = PickerStep.NONE },
                text = { TimePicker(state = timeState) },
                confirmButton = {
                    TextButton(onClick = {
                        pickedDate?.let { millis ->
                            val date = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            vm.setPurchaseDate(date.atTime(LocalTime.of(timeState.hour, timeState.minute)).atZone(zone).toInstant().toEpochMilli())
                        }
                        picking = PickerStep.NONE
                    }) { Text(stringResource(R.string.purchase_form_ok)) }
                },
                dismissButton = { TextButton(onClick = { picking = PickerStep.NONE }) { Text(stringResource(R.string.purchase_form_cancel)) } },
            )
        }
        PickerStep.NONE -> Unit
    }
}

private enum class PickerStep { NONE, DATE, TIME }

private fun yen(value: Long) = Formatters.amount(value) + "円"

private fun yenOrDash(value: Long?) = value?.let(::yen) ?: "—"

/** ラベル・数字の入力欄・「円」の 1 行。数字以外を除いたものを表示して ViewModel へ渡す(追従は [SyncedTextField] と同じ [TextSyncState])。 */
@Composable
private fun MoneyRow(label: String, value: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf(value) }
    val sync = remember { TextSyncState(value) }
    LaunchedEffect(value) { sync.onModelValue(value)?.let { text = it } }
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        OutlinedTextField(
            value = text,
            onValueChange = { raw ->
                val digits = ProfitAlertInput.sanitize(raw)
                text = digits
                sync.onUserEdit(digits)
                onChange(digits)
            },
            singleLine = true,
            placeholder = { Text(label) },
            textStyle = TextStyle.Default.merge(MaterialTheme.typography.bodyLarge).copy(textAlign = TextAlign.End),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.width(150.dp),
        )
        Text(stringResource(R.string.purchase_form_yen), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 6.dp))
    }
}

/**
 * 文字の入力欄。画面の中に持った文字列を表示に使い、変更のたびに ViewModel へ渡す(ViewModel の値を直結すると、
 * 日本語の変換中に文字が飛ぶことがあるため)。ViewModel 側が値を書き換えたとき(コンディション・数量の変更)だけ追従する。
 */
@Composable
private fun SyncedTextField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    maxLines: Int,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    /** 改行を入れさせない(SKU は 1 行の値。折り返して見せるだけ)。 */
    noNewline: Boolean = false,
    supportingText: String? = null,
    /** 補足の上に、`error` の色で先に出す注意(あれば)。 */
    errorNotice: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    var text by remember { mutableStateOf(value) }
    val sync = remember { TextSyncState(value) }
    // 自分が渡した値が遅れて届いても書き戻さない(変換中の文字が途切れるため)。ViewModel が書き換えたときだけ追従する。
    LaunchedEffect(value) { sync.onModelValue(value)?.let { text = it } }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val cleaned = if (noNewline) raw.replace("\n", "") else raw
            text = cleaned
            sync.onUserEdit(cleaned)
            onChange(cleaned)
        },
        label = { Text(label) },
        textStyle = textStyle,
        minLines = 1,
        maxLines = maxLines,
        singleLine = singleLine,
        keyboardOptions = keyboardOptions,
        supportingText = if (supportingText == null && errorNotice == null) {
            null
        } else {
            {
                Column {
                    errorNotice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    supportingText?.let { Text(it) }
                }
            }
        },
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

@Composable
private fun MenuRow(label: String, value: String, options: List<String>, onSelect: (Int) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.DropdownList) { expanded = true },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.End)
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(text = { Text(option) }, onClick = {
                    expanded = false
                    onSelect(index)
                })
            }
        }
    }
}

@Composable
private fun QuantityRow(quantity: Int, onChange: (Int) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.purchase_form_quantity, quantity), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = { onChange(quantity - 1) }, enabled = quantity > 1) {
            Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.purchase_form_quantity_down))
        }
        IconButton(onClick = { onChange(quantity + 1) }, enabled = quantity < 99) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.purchase_form_quantity_up))
        }
    }
}

/** 粗利益の行。押すと明細(出品価格・配送料・仕入れ価格・発送費用・手数料)が開く。費用は赤。 */
@Composable
private fun ProfitRow(state: PurchaseFormViewModel.UiState) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var feesExpanded by rememberSaveable { mutableStateOf(false) }
    val q = state.quantity.toLong()
    val cost = MaterialTheme.colorScheme.error
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.purchase_form_profit), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(yenOrDash(state.grossProfit?.toLong()), style = MaterialTheme.typography.bodyLarge)
            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null)
        }
        if (!expanded) return@Column
        Column(modifier = Modifier.padding(start = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            DetailLine(stringResource(R.string.purchase_form_price), yenOrDash(state.priceText.toIntOrNull()?.let { q * it }), null)
            DetailLine(stringResource(R.string.purchase_form_shipping), yen(q * state.shippingIncome), null)
            DetailLine(stringResource(R.string.purchase_form_purchase_price), yenOrDash(state.purchasePriceText.toIntOrNull()?.let { q * it }), cost)
            DetailLine(stringResource(R.string.purchase_form_detail_shipping_cost), yen(q * state.shippingCost), cost)
            FeesLines(state.fees, q, feesExpanded, { feesExpanded = !feesExpanded })
        }
    }
}

@Composable
private fun FeesLines(fees: FeesState, q: Long, expanded: Boolean, onToggle: () -> Unit) {
    val cost = MaterialTheme.colorScheme.error
    val label = stringResource(R.string.purchase_form_detail_fees)
    when (fees) {
        is FeesState.Loaded -> {
            val estimate = if (fees.isEstimate) stringResource(R.string.purchase_form_estimate) else ""
            Row(modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = cost, modifier = Modifier.weight(1f))
                Text(yen(q * fees.total) + estimate, style = MaterialTheme.typography.bodySmall, color = cost)
                Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = cost, modifier = Modifier.size(16.dp))
            }
            if (expanded) {
                Column(modifier = Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    fees.breakdown.forEach { DetailLine(it.label, yen(q * it.amount), cost) }
                    if (fees.fbaNeedsLink) {
                        DetailLine(stringResource(R.string.purchase_form_fba_fee), stringResource(R.string.purchase_form_fba_needs_link), cost)
                    }
                }
            }
        }
        FeesState.Idle -> DetailLine(label, "—", cost)
        FeesState.Loading -> Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = cost, modifier = Modifier.weight(1f))
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = cost)
        }
        is FeesState.Unavailable -> Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = cost)
            Text(fees.message, style = MaterialTheme.typography.bodySmall, color = cost, textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(start = 12.dp))
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String, color: Color?) {
    val tint = color ?: MaterialTheme.colorScheme.onSurface
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = tint, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodySmall, color = tint, textAlign = TextAlign.End, modifier = Modifier.padding(start = 12.dp))
    }
}
