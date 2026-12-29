package jp.sellira.sellerlens.ui.purchase

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.DangerousGoodsDeclaration
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.ProfitAlertInput
import jp.sellira.sellerlens.store.PurchaseFormRequest
import jp.sellira.sellerlens.store.PurchaseListStore
import jp.sellira.sellerlens.ui.common.Formatters
import jp.sellira.sellerlens.ui.common.GroupedNumberTransformation
import jp.sellira.sellerlens.ui.common.LegacyInitialFocusEffect
import jp.sellira.sellerlens.ui.common.ProductSummaryHeader
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.ios.*
import jp.sellira.sellerlens.ui.purchase.PurchaseFormViewModel.FeesState
import jp.sellira.sellerlens.ui.purchase.PurchaseFormViewModel.RestrictionState
import jp.sellira.sellerlens.ui.theme.IosElevatedColors
import jp.sellira.sellerlens.ui.theme.IosTheme
import kotlinx.coroutines.launch

private val DateFormat = DateTimeFormatter.ofPattern("yyyy/M/d")
private val TimeFormat = DateTimeFormatter.ofPattern("HH:mm")

/** フォームの行の左右の余白(iOS のシートの中の一覧は 20)。 */
private val RowPadding = 20.dp

/** 1行だけの footnote の高さ(iOS の実測 15.67。複数行の折り返しは 18)。 */
private val TightFootnoteLine = 15.67.sp

/**
 * 「仕入れ内容」フォーム。新規の追加は下から出るシート、一覧からの編集は横から進む画面(iOS と同じ出し方)。
 * ViewModel は [storeOwner] の保存場所に作る(閉じるときに RootScreen が捨てる。画面の作り直しでは残る)。
 * 閉じる操作(キャンセル・戻る・引き下げ・保存の完了)は [onClose] に任せる。保存のほかは保存しない。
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
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 入力欄にフォーカスがあるまま閉じると、閉じた後の検索タブの入力欄にフォーカスとキーボードが移るので、先に外す。
    val releaseFocus = {
        focus.clearFocus(force = true)
        keyboard?.hide()
    }
    val close = {
        releaseFocus()
        onClose()
    }

    LaunchedEffect(viewModel) { viewModel.onShown() }

    // ジェスチャー操作の細いバーの裏には中身を流し(iOS と同じ)、3ボタンのバーは中身と重ねない。
    val density = LocalDensity.current
    val underNavigationBar = WindowInsets.navigationBars.getBottom(density) < with(density) { 32.dp.toPx() }

    if (request is PurchaseFormRequest.New) {
        IosElevatedColors {
            IosSheet(onDismissRequest = close, underNavigationBar = underNavigationBar) {
                val dark = IosTheme.colors.isDark
                val headerColor = if (dark) Color(0xFF242426) else Color(0xFFF9F9FE)
                LaunchedEffect(state.isDone) {
                    if (state.isDone) {
                        releaseFocus()
                        dismiss()
                    }
                }
                FormHeader(
                    headerColor = headerColor,
                    lineColor = if (dark) Color(0xFF3A3A3D) else Color(0xFFE1E2E6),
                    canSave = state.canSave,
                    onSave = {
                        focus.clearFocus()
                        viewModel.save()
                    },
                    onBack = null,
                    onCancel = {
                        releaseFocus()
                        dismiss()
                    },
                    modifier = Modifier.sheetDragHandle().background(headerColor).padding(top = 16.dp),
                )
                FormBody(viewModel, state, Modifier.weight(1f))
            }
        }
    } else {
        LaunchedEffect(state.isDone) { if (state.isDone) close() }
        PushScreen(onDismissRequest = close) { back ->
            val dark = IosTheme.colors.isDark
            val headerColor = if (dark) Color(0xFF080808) else Color(0xFFF9F9FE)
            Column(
                Modifier
                    .fillMaxSize()
                    .background(headerColor)
                    .windowInsetsPadding(
                        WindowInsets.systemBars.union(WindowInsets.displayCutout).only(
                            if (underNavigationBar) WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                            else WindowInsetsSides.Top + WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                        ),
                    )
                    .background(IosTheme.colors.groupedBackground),
            ) {
                FormHeader(
                    headerColor = headerColor,
                    lineColor = if (dark) Color(0xFF222121) else Color(0xFFE1E2E6),
                    canSave = state.canSave,
                    onSave = {
                        focus.clearFocus()
                        viewModel.save()
                    },
                    onBack = {
                        releaseFocus()
                        back()
                    },
                    onCancel = null,
                )
                CompositionLocalProvider(LocalIosRowPadding provides RowPadding) {
                    FormBody(viewModel, state, Modifier.weight(1f))
                }
            }
        }
    }

    if (state.saveFailed) {
        val blocked by viewModel.loadIssue.collectAsStateWithLifecycle()
        IosAlert(
            title = null,
            message = stringResource(
                if (blocked == PurchaseListStore.LoadIssue.READ_FAILED) R.string.purchase_save_blocked_by_load
                else R.string.purchase_form_save_failed,
            ),
            buttons = listOf(IosAlertButton(stringResource(R.string.common_close), onClick = viewModel::dismissSaveError)),
            onDismissRequest = viewModel::dismissSaveError,
        )
    }
}

/** 一覧からの編集の画面。画面全体の Dialog を右から滑り込ませる。[content] の引数は滑り出して閉じる操作。 */
@Composable
private fun PushScreen(onDismissRequest: () -> Unit, content: @Composable (back: () -> Unit) -> Unit) {
    val currentDismiss by rememberUpdatedState(onDismissRequest)
    val scope = rememberCoroutineScope()
    // 0 = 出きった状態、1 = 画面の右。画面の作り直しでは出し直しの動きをしない。
    var shown by rememberSaveable { mutableStateOf(false) }
    val hidden = remember { Animatable(if (shown) 0f else 1f) }
    val back: () -> Unit = {
        scope.launch {
            hidden.animateTo(1f, tween(250))
            currentDismiss()
        }
    }
    Dialog(
        onDismissRequest = back,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // Android 8・8.1 だけ。開いた時点で入力欄が勝手に入力状態になるのを防ぐ(API 28 以上では何もしない)。
        LegacyInitialFocusEffect()
        LaunchedEffect(Unit) {
            shown = true
            hidden.animateTo(0f, tween(300))
        }
        val view = LocalView.current
        val dark = isSystemInDarkTheme()
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            window.setDimAmount(0f)
            window.setWindowAnimations(0)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        // 滑り込む間のタップは下の画面に通さない。
        Box(Modifier.fillMaxSize().pointerInput(Unit) {}) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = hidden.value * size.width }) { content(back) }
        }
    }
}

/** 見出し(左は「‹」か「キャンセル」、中央に題、右に保存の緑のチェック、下に細い線)。 */
@Composable
private fun FormHeader(
    headerColor: Color,
    lineColor: Color,
    canSave: Boolean,
    onSave: () -> Unit,
    onBack: (() -> Unit)?,
    onCancel: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth()) {
        IosNavBar(
            title = stringResource(R.string.purchase_form_title),
            onBack = onBack,
            backDescription = stringResource(R.string.purchase_form_back),
            leading = onCancel?.let { { IosCapsuleButton(stringResource(R.string.purchase_form_cancel), onClick = it) } },
            trailing = {
                IosCircleButton(
                    IosIcons.CheckmarkToolbar,
                    contentDescription = stringResource(R.string.purchase_form_save),
                    onClick = onSave,
                    tint = if (canSave) IosTheme.colors.green else IosTheme.colors.tertiaryLabel,
                    enabled = canSave,
                )
            },
            containerColor = headerColor,
        )
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(0.34.dp).background(lineColor))
    }
}

@Composable
private fun FormBody(viewModel: PurchaseFormViewModel, state: PurchaseFormViewModel.UiState, modifier: Modifier) {
    val context = LocalContext.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(IosTheme.colors.groupedBackground)
            // キーボードの高さの分だけスクロールの枠を縮める(中身の余白にすると、入力中の欄がキーボードの裏に残る)。
            .imePadding()
            .verticalScroll(rememberScrollState())
            // 中身は下のナビゲーションバーの裏まで流し、末尾にその分を空ける。
            .navigationBarsPadding()
            .padding(top = 13.dp, bottom = 16.dp),
    ) {
        // 商品の箱と出品制限は、隙間なく1枚のカードにする。
        // 商品の箱の文字は色の指定が無いので、本文の色をここで渡す(暗い画面の Dialog では黒のままになる)。
        CompositionLocalProvider(LocalContentColor provides IosTheme.colors.label) {
            Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(26.dp)).background(IosTheme.colors.card)) {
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
                        titleMaxLines = 1,
                    )
                }
                RestrictionRow(
                    state = state.restriction,
                    onApply = { openInBrowser(context, it) },
                    onRetry = viewModel::retryRestriction,
                )
            }
        }
        ListingSection(state, viewModel)
        InfoSection(state, viewModel)
    }
}

/** 出品制限の行。[RestrictionState.Hidden] なら何も出さない。 */
@Composable
private fun RestrictionRow(state: RestrictionState, onApply: (String) -> Unit, onRetry: () -> Unit) {
    if (state == RestrictionState.Hidden) return
    val colors = IosTheme.colors
    val style = IosTheme.type.body.copy(lineHeight = 20.33.sp)
    IosDivider()
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 40.33.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val message = Modifier.weight(1f).padding(vertical = 10.dp)
        when (state) {
            RestrictionState.Checking -> {
                IosSpinner(size = 16.dp, color = colors.secondaryLabel)
                Spacer(Modifier.width(8.dp))
                ShrinkText(stringResource(R.string.purchase_form_restriction_checking), style, colors.secondaryLabel, message)
            }
            RestrictionState.Allowed ->
                ShrinkText(stringResource(R.string.purchase_form_restriction_allowed), style, colors.label, message)
            is RestrictionState.Restricted -> {
                ShrinkText(stringResource(R.string.purchase_form_restriction_restricted), style, colors.orange, message)
                state.approvalUrl?.let { url ->
                    RowLink(stringResource(R.string.purchase_form_restriction_apply), style) { onApply(url) }
                }
            }
            RestrictionState.Failed -> {
                ShrinkText(stringResource(R.string.purchase_form_restriction_failed), style, colors.secondaryLabel, message)
                RowLink(stringResource(R.string.purchase_form_restriction_retry), style, onRetry)
            }
            RestrictionState.Hidden -> Unit
        }
    }
}

@Composable
private fun RowLink(text: String, style: TextStyle, onClick: () -> Unit) {
    IosText(
        text,
        style = style,
        color = IosTheme.colors.tint,
        maxLines = 1,
        modifier = Modifier.padding(start = 8.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp),
    )
}

/** 1行に収まらないときは 0.7 倍まで縮める(iOS の minimumScaleFactor)。 */
@Composable
private fun ShrinkText(text: String, style: TextStyle, color: Color, modifier: Modifier) {
    var scale by remember(text) { mutableFloatStateOf(1f) }
    IosText(
        text,
        style = style.copy(fontSize = style.fontSize * scale),
        color = color,
        modifier = modifier,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (it.hasVisualOverflow && scale > 0.7f) scale = (scale - 0.05f).coerceAtLeast(0.7f) },
    )
}

@Composable
private fun ListingSection(state: PurchaseFormViewModel.UiState, vm: PurchaseFormViewModel) {
    IosSection(header = stringResource(R.string.purchase_form_section_listing)) {
        MoneyRow(stringResource(R.string.purchase_form_price), state.priceText, vm::setPriceText)
        ShippingRow(yen(state.shippingIncome.toLong()))
        MoneyRow(stringResource(R.string.purchase_form_purchase_price), state.purchasePriceText, vm::setPurchasePriceText)
        ProfitRows(state)
        MenuRow(
            label = stringResource(R.string.purchase_form_condition),
            value = state.condition.displayName,
            options = ListingConditionType.entries.map { it.displayName },
            onSelect = { vm.setCondition(ListingConditionType.entries[it]) },
        )
        NoteRow(state.conditionNote, vm::setConditionNote, stringResource(R.string.purchase_form_condition_note))
        SkuRow(state, vm::setSku)
        QuantityRow(state.quantity, vm::setQuantity)
        IosToggleRow(stringResource(R.string.purchase_form_fba), checked = state.useFba, onCheckedChange = vm::setUseFba)
        if (state.useFba) DangerousGoodsSection(state, vm)
    }
}

@Composable
private fun ShippingRow(value: String) {
    val style = IosTheme.type.footnote
    val color = IosTheme.colors.secondaryLabel
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = IosRowMinHeight).padding(horizontal = RowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IosText(stringResource(R.string.purchase_form_shipping), style = style, color = color, modifier = Modifier.weight(1f))
        IosText(value, style = style, color = color)
    }
}

/** FBA のときだけ出す「危険物・電池(FBA)」の申告。「あり」のときはアプリから FBA 出品できない(保存はできる)。 */
@Composable
private fun DangerousGoodsSection(state: PurchaseFormViewModel.UiState, vm: PurchaseFormViewModel) {
    val colors = IosTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = RowPadding, end = RowPadding, top = 15.6.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IosText(
            stringResource(R.string.purchase_form_dg_title),
            style = IosTheme.type.footnote.copy(lineHeight = TightFootnoteLine),
            color = colors.secondaryLabel,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IosText(stringResource(R.string.purchase_form_dg_hazmat), style = IosTheme.type.body, color = colors.label)
            Spacer(Modifier.width(8.dp))
            DgChoice(
                options = listOf(
                    "none" to R.string.purchase_form_dg_hazmat_none,
                    "applicable" to R.string.purchase_form_dg_hazmat_applicable,
                ),
                selected = state.dgHazmat,
                onSelect = vm::setDgHazmat,
                modifier = Modifier.weight(1f),
            )
        }
        // こちらの項目名は長いので、分割ボタンの上に置く。
        IosText(stringResource(R.string.purchase_form_dg_batteries), style = IosTheme.type.body, color = colors.label)
        DgChoice(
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
        if (notice != null) IosText(notice, style = IosTheme.type.footnote, color = colors.orange)
    }
}

@Composable
private fun DgChoice(options: List<Pair<String, Int>>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    IosSegmentedControl(
        options = options.map { stringResource(it.second) },
        selectedIndex = options.indexOfFirst { it.first == selected },
        onSelect = { onSelect(options[it].first) },
        modifier = modifier,
    )
}

@Composable
private fun InfoSection(state: PurchaseFormViewModel.UiState, vm: PurchaseFormViewModel) {
    var picking by rememberSaveable { mutableStateOf(PickerStep.NONE) }
    var pickedDate by rememberSaveable { mutableStateOf<Long?>(null) }
    val zone = ZoneId.systemDefault()
    IosSection(header = stringResource(R.string.purchase_form_section_info)) {
        DateRow(Instant.ofEpochMilli(state.purchaseDate).atZone(zone), onClick = { picking = PickerStep.DATE })
        val noneLabel = stringResource(R.string.purchase_form_supplier_none)
        MenuRow(
            label = stringResource(R.string.purchase_form_supplier),
            value = state.supplier ?: noneLabel,
            options = listOf(noneLabel) + state.supplierOptions,
            onSelect = { vm.setSupplier(if (it == 0) null else state.supplierOptions[it - 1]) },
        )
        NoteRow(state.memo, vm::setMemo, stringResource(R.string.purchase_form_memo))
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

/** 仕入れ日。日付と時刻の丸枠。行のどこを押しても日付 → 時刻の順に選ぶ。幅が足りないときは丸枠を次の行へ送る。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DateRow(value: ZonedDateTime, onClick: () -> Unit) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 66.7.dp)
            .padding(horizontal = RowPadding, vertical = 15.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.heightIn(min = 36.dp), contentAlignment = Alignment.CenterStart) {
            IosText(stringResource(R.string.purchase_form_date), style = IosTheme.type.body, color = IosTheme.colors.label)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.5.dp)) {
            IosDatePill(value.format(DateFormat))
            IosDatePill(value.format(TimeFormat))
        }
    }
}

/** ラベル・右寄せの数字の入力欄・「円」の 1 行。数字以外を除いたものを3桁区切りで表示して ViewModel へ渡す。 */
@Composable
private fun MoneyRow(label: String, value: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf(value) }
    val sync = remember { TextSyncState(value) }
    LaunchedEffect(value) { sync.onModelValue(value)?.let { text = it } }
    IosTextFieldRow(
        value = text,
        onValueChange = { raw ->
            val digits = ProfitAlertInput.sanitize(raw)
            text = digits
            sync.onUserEdit(digits)
            onChange(digits)
        },
        label = label,
        placeholder = label,
        suffix = stringResource(R.string.purchase_form_yen),
        suffixColor = IosTheme.colors.label,
        suffixSpacing = 0.dp,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        visualTransformation = GroupedNumberTransformation,
    )
}

/**
 * 枠の無い文字の入力欄。画面の中に持った文字列を表示に使い、変更のたびに ViewModel へ渡す(ViewModel の値を直結すると、
 * 日本語の変換中に文字が飛ぶことがあるため)。ViewModel 側が値を書き換えたとき(コンディション・数量の変更)だけ追従する。
 */
@Composable
private fun SyncedTextField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = 6,
    textAlign: TextAlign = TextAlign.Start,
    /** 改行を入れさせない(SKU は 1 行の値。折り返して見せるだけ)。 */
    noNewline: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    var text by remember { mutableStateOf(value) }
    val sync = remember { TextSyncState(value) }
    // 自分が渡した値が遅れて届いても書き戻さない(変換中の文字が途切れるため)。ViewModel が書き換えたときだけ追従する。
    LaunchedEffect(value) { sync.onModelValue(value)?.let { text = it } }
    val colors = IosTheme.colors
    BasicTextField(
        value = text,
        onValueChange = { raw ->
            val cleaned = if (noNewline) raw.replace("\n", "") else raw
            text = cleaned
            sync.onUserEdit(cleaned)
            onChange(cleaned)
        },
        textStyle = style.copy(color = colors.label, textAlign = textAlign),
        cursorBrush = SolidColor(colors.tint),
        visualTransformation = iosVisualTransformation(style),
        keyboardOptions = keyboardOptions,
        maxLines = maxLines,
        modifier = modifier.semantics { contentDescription = label },
        decorationBox = { field ->
            Box(contentAlignment = if (textAlign == TextAlign.End) Alignment.TopEnd else Alignment.TopStart) {
                if (text.isEmpty()) IosText(label, style = style, color = colors.placeholder, maxLines = 1)
                field()
            }
        },
    )
}

/** コンディション説明・メモ。行全体が入力欄で、6行まで広がる。 */
@Composable
private fun NoteRow(value: String, onChange: (String) -> Unit, label: String) {
    val focus = remember { FocusRequester() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(indication = null, interactionSource = null) { focus.requestFocus() }
            .heightIn(min = IosRowMinHeight)
            .padding(horizontal = RowPadding, vertical = 15.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        // iOS の複数行の入力欄は行の幅より少し狭い所で折り返す(実画面に合わせる)。
        SyncedTextField(value, onChange, label, IosTheme.type.body, Modifier.fillMaxWidth().padding(end = 5.dp).focusRequester(focus))
    }
}

@Composable
private fun SkuRow(state: PurchaseFormViewModel.UiState, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val colors = IosTheme.colors
    val label = stringResource(R.string.purchase_form_sku)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(indication = null, interactionSource = null) { focus.requestFocus() }
            .heightIn(min = IosRowMinHeight)
            .padding(horizontal = RowPadding, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IosText(label, style = IosTheme.type.body, color = colors.label)
            Spacer(Modifier.width(12.dp))
            SyncedTextField(
                state.sku, onChange, label, IosTheme.type.caption,
                Modifier.weight(1f).focusRequester(focus),
                maxLines = 3, textAlign = TextAlign.End, noNewline = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
            )
        }
        state.skuNotice?.let { IosText(it, style = IosTheme.type.footnote, color = colors.red) }
        state.skuWarning?.let { IosText(it, style = IosTheme.type.footnote, color = colors.secondaryLabel) }
    }
}

/** 値を選ぶ行。右に今の値と上下の山形。押すとメニュー。 */
@Composable
private fun MenuRow(label: String, value: String, options: List<String>, onSelect: (Int) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val colors = IosTheme.colors
    IosRow(
        label = label,
        modifier = Modifier.clickable(role = Role.DropdownList) { expanded = true },
        trailing = {
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IosText(value, style = IosTheme.type.body, color = colors.secondaryLabel)
                    Spacer(Modifier.width(5.dp))
                    Icon(IosIcons.ChevronUpDown, contentDescription = null, tint = colors.secondaryLabel)
                }
                IosMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    options.forEachIndexed { index, option ->
                        IosMenuItem(option, selected = option == value, onClick = {
                            expanded = false
                            onSelect(index)
                        })
                    }
                }
            }
        },
    )
}

@Composable
private fun QuantityRow(quantity: Int, onChange: (Int) -> Unit) {
    IosRow(
        label = stringResource(R.string.purchase_form_quantity, quantity),
        trailing = {
            IosStepper(
                onDecrement = { onChange(quantity - 1) },
                onIncrement = { onChange(quantity + 1) },
                decrementDescription = stringResource(R.string.purchase_form_quantity_down),
                incrementDescription = stringResource(R.string.purchase_form_quantity_up),
                decrementEnabled = quantity > 1,
                incrementEnabled = quantity < 99,
            )
        },
    )
}

/** 粗利益の行。押すと明細(出品価格・配送料・仕入れ価格・発送費用・手数料)の行が下に開く。費用は赤。 */
@Composable
private fun ProfitRows(state: PurchaseFormViewModel.UiState) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var feesExpanded by rememberSaveable { mutableStateOf(false) }
    val q = state.quantity.toLong()
    val colors = IosTheme.colors
    val cost = colors.red
    IosRow(
        label = stringResource(R.string.purchase_form_profit),
        onClick = { expanded = !expanded },
        trailing = {
            IosText(yenOrDash(state.grossProfit?.toLong()), style = IosTheme.type.body, color = colors.label)
            Disclosure(expanded)
        },
    )
    if (!expanded) return
    Column(
        // 明細の行は iOS と同じく 20 だけ字下げする(下の線も同じ位置から)。
        modifier = Modifier
            .iosDividerInset(RowPadding * 2)
            .fillMaxWidth()
            .padding(start = RowPadding * 2, end = RowPadding, top = 17.dp, bottom = 14.6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        DetailLine(stringResource(R.string.purchase_form_price), yenOrDash(state.priceText.toIntOrNull()?.let { q * it }), colors.label)
        DetailLine(stringResource(R.string.purchase_form_shipping), yen(q * state.shippingIncome), colors.label)
        DetailLine(stringResource(R.string.purchase_form_purchase_price), yenOrDash(state.purchasePriceText.toIntOrNull()?.let { q * it }), cost)
        DetailLine(stringResource(R.string.purchase_form_detail_shipping_cost), yen(q * state.shippingCost), cost)
        FeesLines(state.fees, q, feesExpanded, { feesExpanded = !feesExpanded })
    }
}

@Composable
private fun Disclosure(expanded: Boolean) {
    // 開いても閉じても右端の位置は同じ。
    Icon(
        if (expanded) IosIcons.DisclosureDown else IosIcons.DisclosureRight,
        contentDescription = null,
        tint = IosTheme.colors.label,
        modifier = Modifier.padding(start = 2.dp),
    )
}

@Composable
private fun detailStyle(): TextStyle = IosTheme.type.footnote.copy(lineHeight = TightFootnoteLine)

@Composable
private fun FeesLines(fees: FeesState, q: Long, expanded: Boolean, onToggle: () -> Unit) {
    val cost = IosTheme.colors.red
    val style = detailStyle()
    val label = stringResource(R.string.purchase_form_detail_fees)
    when (fees) {
        is FeesState.Loaded -> {
            val estimate = if (fees.isEstimate) stringResource(R.string.purchase_form_estimate) else ""
            Row(modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle), verticalAlignment = Alignment.CenterVertically) {
                IosText(label, style = style, color = cost, modifier = Modifier.weight(1f))
                IosText(yen(q * fees.total) + estimate, style = style, color = cost)
                Spacer(Modifier.width(7.dp))
                Disclosure(expanded)
            }
            if (expanded) {
                Column(modifier = Modifier.padding(top = 1.6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    fees.breakdown.forEach { DetailLine(it.label, yen(q * it.amount), cost) }
                    if (fees.fbaNeedsLink) {
                        DetailLine(stringResource(R.string.purchase_form_fba_fee), stringResource(R.string.purchase_form_fba_needs_link), cost)
                    }
                }
            }
        }
        FeesState.Idle -> DetailLine(label, "—", cost)
        FeesState.Loading -> Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IosText(label, style = style, color = cost, modifier = Modifier.weight(1f))
            IosSpinner(size = 16.dp)
        }
        is FeesState.Unavailable -> Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            IosText(label, style = style, color = cost)
            IosText(fees.message, style = style, color = cost, textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(start = 8.dp))
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String, color: Color) {
    val style = detailStyle()
    Row(modifier = Modifier.fillMaxWidth()) {
        IosText(label, style = style, color = color, modifier = Modifier.weight(1f))
        IosText(value, style = style, color = color, textAlign = TextAlign.End, modifier = Modifier.padding(start = 12.dp))
    }
}
