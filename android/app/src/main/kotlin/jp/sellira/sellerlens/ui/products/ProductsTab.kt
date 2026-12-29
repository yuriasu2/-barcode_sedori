package jp.sellira.sellerlens.ui.products

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.ui.ios.HideIosTabBar
import jp.sellira.sellerlens.ui.ads.AdSlotView

/** 履歴タブ。一覧と商品詳細を同じタブの中で切り替える(Navigation Compose は使わない)。 */
@Composable
fun ProductsTab(container: AppContainer, modifier: Modifier = Modifier) {
    val viewModel: ProductsViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ProductsViewModel(
                container.history, container.purchaseList, container.entitlements, container.paywall,
            ) as T
        },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val history by viewModel.historyState.collectAsStateWithLifecycle()
    val isPro by viewModel.isPro.collectAsStateWithLifecycle()

    BackHandler(enabled = state.showsDeleteConfirm || state.detailItem != null || state.isSelecting) {
        viewModel.onBack()
    }

    // 選択モード中は iOS と同じく下部タブを隠す。
    HideIosTabBar(state.isSelecting)

    val detail = state.detailItem
    // 一覧・商品詳細・複数選択のどれでも、いちばん下に広告枠を置く(中身はその上に収める)。
    Column(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (detail != null) {
                ProductDetailScreen(detail, container, onBack = viewModel::closeDetail, modifier = Modifier.fillMaxSize())
            } else {
                val query = state.query.trim()
                val displayed: List<ScanHistoryItem>? = if (query.isEmpty()) history.items else state.searchResults
                Column(modifier = Modifier.fillMaxSize()) {
                    if (history.items.isEmpty() && query.isEmpty()) {
                        EmptyState(Icons.Filled.Inventory2, stringResource(R.string.products_empty), Modifier.weight(1f))
                    } else {
                        if (state.isSelecting) {
                            SelectionBar(
                                allSelected = displayed != null && displayed.isNotEmpty() && displayed.all { it.id in state.selectedIds },
                                onBack = viewModel::exitSelection,
                                onToggleAll = viewModel::toggleSelectAll,
                            ) {
                                DeleteSelectedButton(
                                    enabled = state.selectedIds.isNotEmpty(),
                                    description = stringResource(R.string.products_delete_selected),
                                    onClick = viewModel::requestDelete,
                                )
                                // 仕入れリストへの一括追加。Pro でなければ鍵つきで常に押せる(押すとペイウォール)。
                                val canAdd = state.selectedIds.isNotEmpty()
                                IconButton(onClick = viewModel::addSelectedToPurchaseList, enabled = !isPro || canAdd) {
                                    Box {
                                        Icon(
                                            Icons.Filled.AddShoppingCart,
                                            contentDescription = stringResource(R.string.products_add_to_purchase),
                                            tint = if (canAdd) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                        )
                                        if (!isPro) {
                                            Icon(
                                                Icons.Filled.Lock,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(12.dp).align(Alignment.TopEnd),
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            SearchRow(
                                query = state.query,
                                onQueryChange = viewModel::setQuery,
                                showsSelect = displayed?.isNotEmpty() == true,
                                onSelect = viewModel::enterSelection,
                            )
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when {
                                displayed == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        CircularProgressIndicator()
                                        Text(stringResource(R.string.search_searching), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                displayed.isEmpty() ->
                                    EmptyState(Icons.Filled.Search, stringResource(R.string.products_no_results), Modifier.fillMaxSize())
                                else -> HistoryList(displayed, state, container, viewModel)
                            }
                        }
                    }
                }
            }
        }
        AdSlotView(slotId = "products_bottom", container = container, fixedHeight = 50.dp)
    }

    state.bulkAddResult?.let { result ->
        AlertDialog(
            onDismissRequest = viewModel::dismissBulkAddResult,
            title = { if (!result.failed) Text(stringResource(R.string.products_add_result_title)) },
            text = {
                Text(
                    if (result.failed) {
                        stringResource(R.string.products_add_result_failed)
                    } else {
                        stringResource(R.string.products_add_result_message, result.added) +
                            if (result.skipped > 0) "\n" + stringResource(R.string.products_add_result_skipped, result.skipped) else ""
                    },
                )
            },
            confirmButton = { TextButton(onClick = viewModel::dismissBulkAddResult) { Text(stringResource(R.string.common_ok)) } },
        )
    }

    if (state.showsDeleteConfirm) {
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text(stringResource(R.string.products_delete_confirm_title, state.selectedIds.size)) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDelete) {
                    Text(stringResource(R.string.products_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelDelete) { Text(stringResource(R.string.products_delete_cancel)) }
            },
        )
    }
}

@Composable
private fun HistoryList(
    items: List<ScanHistoryItem>,
    state: ProductsViewModel.UiState,
    container: AppContainer,
    viewModel: ProductsViewModel,
) {
    val listState = rememberLazyListState()
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
            HistoryRow(
                item = item,
                isSelecting = state.isSelecting,
                isSelected = item.id in state.selectedIds,
                graphArchive = container.graphArchive,
                onClick = { if (state.isSelecting) viewModel.toggle(item.id) else viewModel.openDetail(item) },
            )
            if (index < items.lastIndex) HorizontalDivider(Modifier.padding(start = if (state.isSelecting) 48.dp else 0.dp))
            LaunchedEffect(item.id, items.size) { viewModel.onRowBecameVisible(index) }
        }
    }
}

@Composable
internal fun EmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, modifier: Modifier) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(44.dp))
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SearchRow(query: String, onQueryChange: (String) -> Unit, showsSelect: Boolean, onSelect: () -> Unit) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
            placeholder = { Text(stringResource(R.string.products_search_placeholder), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.products_clear_query))
                    }
                }
            } else {
                null
            },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        )
        // 入力中は「キャンセル」を出し、「選択」は隠す(右側を1ボタンにする。iOS と同じ)。
        if (focused) {
            TextButton(onClick = {
                onQueryChange("")
                focusManager.clearFocus()
            }) { Text(stringResource(R.string.search_cancel), maxLines = 1) }
        } else if (showsSelect) {
            TextButton(onClick = onSelect) { Text(stringResource(R.string.products_select), maxLines = 1) }
        }
    }
}

/** 選択モードの上の行。左に戻る・すべて選択/全解除、右に [actions](削除など)を並べる。 */
@Composable
internal fun SelectionBar(
    allSelected: Boolean,
    onBack: () -> Unit,
    onToggleAll: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.products_back))
        }
        TextButton(onClick = onToggleAll) {
            Text(stringResource(if (allSelected) R.string.products_deselect_all else R.string.products_select_all))
        }
        // 文字を大きくした小さい画面では右の操作が収まらないので、はみ出す分は横にスクロールして届くようにする。
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

@Composable
internal fun DeleteSelectedButton(enabled: Boolean, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            Icons.Filled.Delete,
            contentDescription = description,
            tint = if (enabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
        )
    }
}
