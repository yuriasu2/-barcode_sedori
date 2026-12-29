package jp.sellira.sellerlens.ui.purchase

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.store.PurchaseListStore
import jp.sellira.sellerlens.ui.ads.AdSlotView
import jp.sellira.sellerlens.ui.ios.HideIosTabBar
import jp.sellira.sellerlens.ui.ios.IosAlert
import jp.sellira.sellerlens.ui.ios.IosAlertButton
import jp.sellira.sellerlens.ui.ios.IosAlertRole
import jp.sellira.sellerlens.ui.ios.IosDivider
import jp.sellira.sellerlens.ui.ios.IosSwipeToDelete
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosMenu
import jp.sellira.sellerlens.ui.ios.IosMenuItem
import jp.sellira.sellerlens.ui.ios.IosSegmentedControl
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.LocalTabBarInset
import jp.sellira.sellerlens.ui.products.BarButton
import jp.sellira.sellerlens.ui.products.LockBadge
import jp.sellira.sellerlens.ui.products.SearchRow
import jp.sellira.sellerlens.ui.products.SelectionBar
import jp.sellira.sellerlens.ui.products.SystemGray
import jp.sellira.sellerlens.ui.theme.IosTheme
import kotlinx.coroutines.CancellationException

/** 仕入れタブ。仕入れリストを見る・絞る・選ぶ・消す・コンディションを変える。編集フォームは行を押して開く。 */
@Composable
fun PurchaseTab(container: AppContainer, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val viewModel: PurchaseViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                PurchaseViewModel(
                    container.purchaseList, container.settings, container.entitlements, container.navigation, container.bulkListing,
                    context.applicationContext.cacheDir,
                ) as T
        },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // 選択モード中は iOS と同じく下部タブを隠す。
    HideIosTabBar(state.isSelecting)

    BackHandler(enabled = state.showsListConfirm || state.showsCsvConfirm || state.showsDeleteConfirm || state.isSelecting) { viewModel.onBack() }

    // 中身は下部タブの裏まで続くので、末尾にタブの高さの余白を付ける。広告があるときは、広告を下部タブの上に置く。
    val density = LocalDensity.current
    var adHeightPx by remember { mutableIntStateOf(0) }
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val tabInset = if (imeVisible) 0.dp else LocalTabBarInset.current
    val contentInset = if (adHeightPx > 0) 0.dp else tabInset
    val statusInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)

    Column(modifier = modifier.fillMaxSize().imePadding()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(statusInsets)) {
            when {
                // 読み込みが終わるまでは空の表示を出さない。
                !state.isLoaded -> Unit
                state.isListEmpty -> PurchaseEmptyState(Modifier.padding(bottom = contentInset))
                else -> PurchaseContent(state, viewModel, contentInset)
            }
        }
        Box(Modifier.fillMaxWidth().onSizeChanged { adHeightPx = it.height }) {
            if (!imeVisible) AdSlotView(slotId = "purchase_bottom", container = container, fixedHeight = 50.dp)
        }
        if (adHeightPx > 0) Spacer(Modifier.height(tabInset))
    }

    // 共有の一覧は、書き出せたファイルごとに1回だけ開く。
    state.csvShareFile?.let { file ->
        LaunchedEffect(file) {
            try {
                context.startActivity(CsvExport.shareIntent(context, file))
                viewModel.onShareHandled()
            } catch (_: ActivityNotFoundException) {
                viewModel.onShareUnavailable()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                viewModel.onShareFailed()
            }
        }
    }
    if (state.showsListConfirm) {
        CardDialog(
            icon = IosIcons.ShippingBoxFill,
            iconSize = 38.dp,
            title = stringResource(R.string.purchase_bulk_list_confirm_title),
            message = stringResource(R.string.purchase_bulk_list_confirm_message, state.selectedVisible.size),
            confirm = stringResource(R.string.purchase_bulk_list_submit),
            cancel = stringResource(R.string.purchase_bulk_list_cancel),
            onConfirm = viewModel::confirmBulkListing,
            onCancel = viewModel::cancelBulkList,
        )
    }
    if (state.showsListLocked) {
        NoticeAlert(null, stringResource(R.string.purchase_bulk_list_locked), stringResource(R.string.common_close), viewModel::dismissListLocked)
    }
    if (state.showsCsvConfirm) {
        CardDialog(
            icon = IosIcons.TableCells,
            iconSize = 40.dp,
            title = stringResource(R.string.purchase_csv_confirm_title),
            message = stringResource(R.string.purchase_csv_confirm_message, state.selectedVisible.size),
            confirm = stringResource(R.string.purchase_csv_create),
            cancel = stringResource(R.string.purchase_csv_cancel),
            onConfirm = viewModel::confirmCsvExport,
            onCancel = viewModel::cancelCsvExport,
        )
    }
    if (state.csvFailed) {
        NoticeAlert(stringResource(R.string.purchase_csv_failed), null, stringResource(R.string.common_close), viewModel::dismissCsvFailed)
    }
    if (state.shareUnavailable) {
        NoticeAlert(stringResource(R.string.purchase_csv_no_share_app), null, stringResource(R.string.common_close), viewModel::dismissShareUnavailable)
    }
    if (state.showsDeleteConfirm) {
        // iOS の confirmationDialog と同じ小さな吹き出し(ボタンは「削除」だけ。外を押すか戻る操作で取り消す)。
        IosAlert(
            title = stringResource(R.string.products_delete_confirm_title, state.selectedVisible.size),
            buttons = listOf(
                IosAlertButton(stringResource(R.string.products_delete), IosAlertRole.Destructive, onClick = viewModel::confirmDelete),
            ),
            onDismissRequest = viewModel::cancelDelete,
            compact = true,
        )
    }
    if (state.storageFailed) {
        NoticeAlert(
            stringResource(R.string.purchase_storage_failed_title),
            stringResource(
                if (state.savingBlockedByLoad) R.string.purchase_save_blocked_by_load else R.string.purchase_storage_failed_message,
            ),
            stringResource(R.string.common_ok),
            viewModel::dismissStorageError,
        )
    }
    // 読み込みの案内。ほかのダイアログより手前に出すため、最後に組み立てる(Compose は後から組んだダイアログが上に載る)。
    state.loadNotice?.let { issue ->
        NoticeAlert(
            stringResource(R.string.purchase_load_notice_title),
            stringResource(
                if (issue == PurchaseListStore.LoadIssue.QUARANTINED) R.string.purchase_load_notice_quarantined
                else R.string.purchase_load_notice_read_failed,
            ),
            stringResource(R.string.common_ok),
            viewModel::acknowledgeLoadNotice,
        )
    }
}

/** 閉じるボタン1つの案内。 */
@Composable
private fun NoticeAlert(title: String?, message: String?, button: String, onDismiss: () -> Unit) {
    IosAlert(
        title = title,
        message = message,
        buttons = listOf(IosAlertButton(button, onClick = onDismiss)),
        onDismissRequest = onDismiss,
        // 出品できない案内は、文節で折ると「Pro」だけの行ができる。
        messagePhraseBreak = false,
    )
}

@Composable
private fun PurchaseEmptyState(modifier: Modifier) {
    val colors = IosTheme.colors
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                IosIcons.CartBadgePlusLarge,
                contentDescription = null,
                tint = colors.secondaryLabel,
                // 絵は上の丸が切れないよう 2dp 下げて描いてあるので、位置を戻す。
                modifier = Modifier.offset(y = (-2).dp).size(64.dp, 52.dp),
            )
            IosText(stringResource(R.string.purchase_empty_title), style = IosTheme.type.body, color = colors.secondaryLabel, textAlign = TextAlign.Center)
            IosText(
                stringResource(R.string.purchase_empty_hint),
                style = IosTheme.type.footnote,
                color = colors.secondaryLabel,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun PurchaseContent(state: PurchaseViewModel.UiState, viewModel: PurchaseViewModel, bottomInset: Dp) {
    val colors = IosTheme.colors
    Column(Modifier.fillMaxSize()) {
        if (state.isSelecting) {
            val canAct = state.selectedVisible.isNotEmpty()
            val actionTint = if (canAct) colors.tint else SystemGray
            SelectionBar(
                allSelected = state.visible.isNotEmpty() && state.visible.all { it.id in state.selectedIds },
                onBack = viewModel::exitSelection,
                onToggleAll = viewModel::toggleSelectAll,
                height = 44.dp,
            ) {
                // 並びは iOS と同じ: 削除・コンディション・CSV・出品。
                BarButton(width = 25.dp, height = 44.dp, enabled = canAct, onClick = viewModel::requestDelete) {
                    BarIcon(IosIcons.Trash, stringResource(R.string.purchase_delete_selected), if (canAct) colors.red else SystemGray)
                }
                ConditionMenuButton(enabled = canAct, tint = actionTint, onSelect = viewModel::changeCondition)
                // CSV は端末内で完結するので、Pro でなくても使える。
                BarButton(width = 30.dp, height = 44.dp, enabled = canAct, onClick = viewModel::requestCsvExport) {
                    BarIcon(IosIcons.TableCells, stringResource(R.string.purchase_csv_export), actionTint)
                }
                // 出品。出品できない状態(Pro でない・連携されていない)では鍵つきで常に押せる(押すと案内)。
                BarButton(width = 28.dp, height = 44.dp, enabled = !state.canBulkList || canAct, onClick = viewModel::requestBulkList) {
                    Box {
                        BarIcon(IosIcons.ShippingBox, stringResource(R.string.purchase_bulk_list), actionTint)
                        if (!state.canBulkList) LockBadge(13.dp, 4.dp, (-4).dp, Modifier.align(Alignment.TopEnd))
                    }
                }
            }
        } else {
            SearchRow(
                query = state.query,
                onQueryChange = viewModel::setQuery,
                showsSelect = state.visible.isNotEmpty(),
                onSelect = viewModel::enterSelection,
            )
        }
        SegmentRow(state.segment, viewModel::setSegment)
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = bottomInset)) {
            state.linkNotice?.let { notice ->
                item(key = "notice") {
                    PlainNoteRow(
                        stringResource(
                            if (notice == LinkNotice.NEEDS_LINK) R.string.purchase_notice_needs_link else R.string.purchase_notice_needs_relink,
                        ),
                    )
                }
            }
            if (state.visible.isEmpty()) {
                item(key = "none") {
                    PlainNoteRow(
                        stringResource(
                            if (state.segment == PurchaseSegment.UNLISTED) R.string.purchase_no_unlisted else R.string.purchase_no_listed,
                        ),
                    )
                }
            }
            items(state.visible, key = { it.id }) { item ->
                // 右から左へのスワイプで、確認なしに1件削除する。選択モード中は無効。
                IosSwipeToDelete(
                    label = stringResource(R.string.products_delete),
                    actionLabel = stringResource(R.string.purchase_swipe_delete),
                    icon = IosIcons.Trash,
                    enabled = !state.isSelecting,
                    onDelete = { viewModel.removeOne(item.id) },
                ) {
                    PurchaseListRow(
                        item = item,
                        isSelecting = state.isSelecting,
                        isSelected = item.id in state.selectedIds,
                        onClick = { viewModel.onRowTap(item) },
                        markDimmed = state.showsDeleteConfirm,
                    )
                }
                // iOS は選択中の行の区切り線を出さない(線の場所も行の色で塗る)。
                if (state.isSelecting && item.id in state.selectedIds) {
                    IosDivider(color = selectedRowColor())
                } else {
                    IosDivider(startPadding = if (state.isSelecting) 118.dp else 78.dp, endPadding = 16.dp)
                }
            }
        }
    }
}

/** 一覧の中の案内の行(footnote)。 */
@Composable
private fun PlainNoteRow(text: String) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.5.dp)) {
        IosText(text, style = IosTheme.type.footnote, color = IosTheme.colors.secondaryLabel)
    }
    IosDivider(startPadding = 16.dp, endPadding = 16.dp)
}

@Composable
private fun SegmentRow(segment: PurchaseSegment, onSelect: (PurchaseSegment) -> Unit) {
    val segments = listOf(PurchaseSegment.UNLISTED, PurchaseSegment.LISTED)
    IosSegmentedControl(
        options = listOf(stringResource(R.string.purchase_segment_unlisted), stringResource(R.string.purchase_segment_listed)),
        selectedIndex = segments.indexOf(segment),
        onSelect = { onSelect(segments[it]) },
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
    )
}

@Composable
private fun BarIcon(icon: ImageVector, description: String, tint: Color) {
    Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.requiredSize(30.dp))
}

@Composable
private fun ConditionMenuButton(enabled: Boolean, tint: Color, onSelect: (ListingConditionType) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        BarButton(width = 22.dp, height = 44.dp, enabled = enabled, onClick = { expanded = true }) {
            BarIcon(IosIcons.Certificate, stringResource(R.string.purchase_change_condition), tint)
        }
        IosMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ListingConditionType.entries.forEach { condition ->
                IosMenuItem(
                    text = condition.displayName,
                    onClick = {
                        expanded = false
                        onSelect(condition)
                    },
                    showsCheckSlot = false,
                )
            }
        }
    }
}
