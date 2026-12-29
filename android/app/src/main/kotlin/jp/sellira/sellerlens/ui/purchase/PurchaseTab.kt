package jp.sellira.sellerlens.ui.purchase

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.content.ActivityNotFoundException
import kotlinx.coroutines.CancellationException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.store.PurchaseListStore
import jp.sellira.sellerlens.ui.ios.HideIosTabBar
import jp.sellira.sellerlens.ui.ads.AdSlotView
import jp.sellira.sellerlens.ui.products.DeleteSelectedButton
import jp.sellira.sellerlens.ui.products.EmptyState
import jp.sellira.sellerlens.ui.products.SearchRow
import jp.sellira.sellerlens.ui.products.SelectionBar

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

    Column(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                // 読み込みが終わるまでは空の表示を出さない。
                !state.isLoaded -> Unit
                state.isListEmpty -> PurchaseEmptyState()
                else -> PurchaseContent(state, viewModel)
            }
        }
        AdSlotView(slotId = "purchase_bottom", container = container, fixedHeight = 50.dp)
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
        AlertDialog(
            onDismissRequest = viewModel::cancelBulkList,
            title = { Text(stringResource(R.string.purchase_bulk_list_confirm_title)) },
            text = { Text(stringResource(R.string.purchase_bulk_list_confirm_message, state.selectedVisible.size)) },
            confirmButton = { TextButton(onClick = viewModel::confirmBulkListing) { Text(stringResource(R.string.purchase_bulk_list_submit)) } },
            dismissButton = { TextButton(onClick = viewModel::cancelBulkList) { Text(stringResource(R.string.purchase_bulk_list_cancel)) } },
        )
    }
    if (state.showsListLocked) {
        AlertDialog(
            onDismissRequest = viewModel::dismissListLocked,
            text = { Text(stringResource(R.string.purchase_bulk_list_locked)) },
            confirmButton = { TextButton(onClick = viewModel::dismissListLocked) { Text(stringResource(R.string.common_close)) } },
        )
    }
    if (state.showsCsvConfirm) {
        AlertDialog(
            onDismissRequest = viewModel::cancelCsvExport,
            title = { Text(stringResource(R.string.purchase_csv_confirm_title)) },
            text = { Text(stringResource(R.string.purchase_csv_confirm_message, state.selectedVisible.size)) },
            confirmButton = { TextButton(onClick = viewModel::confirmCsvExport) { Text(stringResource(R.string.purchase_csv_create)) } },
            dismissButton = { TextButton(onClick = viewModel::cancelCsvExport) { Text(stringResource(R.string.purchase_csv_cancel)) } },
        )
    }
    if (state.csvFailed) {
        AlertDialog(
            onDismissRequest = viewModel::dismissCsvFailed,
            title = { Text(stringResource(R.string.purchase_csv_failed)) },
            confirmButton = { TextButton(onClick = viewModel::dismissCsvFailed) { Text(stringResource(R.string.common_close)) } },
        )
    }
    if (state.shareUnavailable) {
        AlertDialog(
            onDismissRequest = viewModel::dismissShareUnavailable,
            title = { Text(stringResource(R.string.purchase_csv_no_share_app)) },
            confirmButton = { TextButton(onClick = viewModel::dismissShareUnavailable) { Text(stringResource(R.string.common_close)) } },
        )
    }
    if (state.showsDeleteConfirm) {
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text(stringResource(R.string.products_delete_confirm_title, state.selectedVisible.size)) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDelete) {
                    Text(stringResource(R.string.products_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelDelete) { Text(stringResource(R.string.products_delete_cancel)) } },
        )
    }
    if (state.storageFailed) {
        AlertDialog(
            onDismissRequest = viewModel::dismissStorageError,
            title = { Text(stringResource(R.string.purchase_storage_failed_title)) },
            text = {
                Text(
                    stringResource(
                        if (state.savingBlockedByLoad) R.string.purchase_save_blocked_by_load else R.string.purchase_storage_failed_message,
                    ),
                )
            },
            confirmButton = { TextButton(onClick = viewModel::dismissStorageError) { Text(stringResource(R.string.common_ok)) } },
        )
    }
    // 読み込みの案内。ほかのダイアログより手前に出すため、最後に組み立てる(Compose は後から組んだダイアログが上に載る)。
    state.loadNotice?.let { issue ->
        AlertDialog(
            onDismissRequest = viewModel::acknowledgeLoadNotice,
            title = { Text(stringResource(R.string.purchase_load_notice_title)) },
            text = {
                Text(
                    stringResource(
                        if (issue == PurchaseListStore.LoadIssue.QUARANTINED) R.string.purchase_load_notice_quarantined
                        else R.string.purchase_load_notice_read_failed,
                    ),
                )
            },
            confirmButton = { TextButton(onClick = viewModel::acknowledgeLoadNotice) { Text(stringResource(R.string.common_ok)) } },
        )
    }
}

@Composable
private fun PurchaseEmptyState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                Icons.Filled.ShoppingCart,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(4.dp),
            )
            Text(stringResource(R.string.purchase_empty_title), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                stringResource(R.string.purchase_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
        }
    }
}

@Composable
private fun PurchaseContent(state: PurchaseViewModel.UiState, viewModel: PurchaseViewModel) {
    Column(Modifier.fillMaxSize()) {
        if (state.isSelecting) {
            val canAct = state.selectedVisible.isNotEmpty()
            SelectionBar(
                allSelected = state.visible.isNotEmpty() && state.visible.all { it.id in state.selectedIds },
                onBack = viewModel::exitSelection,
                onToggleAll = viewModel::toggleSelectAll,
            ) {
                DeleteSelectedButton(
                    enabled = canAct,
                    description = stringResource(R.string.purchase_delete_selected),
                    onClick = viewModel::requestDelete,
                )
                ConditionMenuButton(enabled = canAct, onSelect = viewModel::changeCondition)
                // 出品。出品できない状態(Pro でない・連携されていない)では鍵つきで常に押せる(押すと案内)。
                IconButton(onClick = viewModel::requestBulkList, enabled = !state.canBulkList || canAct) {
                    Box {
                        Icon(
                            Icons.Filled.CloudUpload,
                            contentDescription = stringResource(R.string.purchase_bulk_list),
                            tint = if (canAct && state.canBulkList) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        )
                        if (!state.canBulkList) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp).align(Alignment.TopEnd),
                            )
                        }
                    }
                }
                // CSV は端末内で完結するので、Pro でなくても使える。
                IconButton(onClick = viewModel::requestCsvExport, enabled = canAct) {
                    Icon(
                        Icons.Filled.TableChart,
                        contentDescription = stringResource(R.string.purchase_csv_export),
                        tint = if (canAct) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    )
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
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            state.linkNotice?.let { notice ->
                item(key = "notice") {
                    Text(
                        stringResource(
                            if (notice == LinkNotice.NEEDS_LINK) R.string.purchase_notice_needs_link else R.string.purchase_notice_needs_relink,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            if (state.visible.isEmpty()) {
                item(key = "none") {
                    Text(
                        stringResource(
                            if (state.segment == PurchaseSegment.UNLISTED) R.string.purchase_no_unlisted else R.string.purchase_no_listed,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            items(state.visible, key = { it.id }) { item ->
                SwipeableRow(item, state, viewModel)
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun SegmentRow(segment: PurchaseSegment, onSelect: (PurchaseSegment) -> Unit) {
    val options = listOf(
        PurchaseSegment.UNLISTED to R.string.purchase_segment_unlisted,
        PurchaseSegment.LISTED to R.string.purchase_segment_listed,
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = segment == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(stringResource(label)) }
        }
    }
}

@Composable
private fun ConditionMenuButton(enabled: Boolean, onSelect: (ListingConditionType) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(
                Icons.Filled.WorkspacePremium,
                contentDescription = stringResource(R.string.purchase_change_condition),
                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ListingConditionType.entries.forEach { condition ->
                DropdownMenuItem(
                    text = { Text(condition.displayName) },
                    onClick = {
                        expanded = false
                        onSelect(condition)
                    },
                )
            }
        }
    }
}

/** 右から左へのスワイプで、確認なしに1件削除する。選択モード中は無効。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableRow(item: PurchaseListItem, state: PurchaseViewModel.UiState, viewModel: PurchaseViewModel) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) viewModel.removeOne(item.id)
            // 消えるのは一覧が更新されたとき。保存に失敗したら元の位置へ戻す。
            false
        },
    )
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = !state.isSelecting,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error).padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.purchase_swipe_delete),
                    tint = MaterialTheme.colorScheme.onError,
                )
            }
        },
    ) {
        Box(Modifier.background(MaterialTheme.colorScheme.surface)) {
            PurchaseListRow(
                item = item,
                isSelecting = state.isSelecting,
                isSelected = item.id in state.selectedIds,
                onClick = { viewModel.onRowTap(item) },
            )
        }
    }
}
