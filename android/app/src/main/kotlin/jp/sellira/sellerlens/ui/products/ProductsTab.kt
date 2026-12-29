package jp.sellira.sellerlens.ui.products

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.ui.ads.AdSlotView
import jp.sellira.sellerlens.ui.ios.HideIosTabBar
import jp.sellira.sellerlens.ui.ios.IosAlert
import jp.sellira.sellerlens.ui.ios.IosAlertButton
import jp.sellira.sellerlens.ui.ios.IosAlertRole
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosSpinner
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.LocalTabBarInset
import jp.sellira.sellerlens.ui.theme.IosTheme

/** iOS の .gray(使えないボタン)。 */
internal val SystemGray = Color(0xFF8E8E93)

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
    // 中身は下部タブの裏まで続くので、末尾にタブの高さの余白を付ける。広告があるときは、広告を下部タブの上に置く。
    val density = LocalDensity.current
    var adHeightPx by remember { mutableIntStateOf(0) }
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val tabInset = if (imeVisible) 0.dp else LocalTabBarInset.current
    val contentInset = if (adHeightPx > 0) 0.dp else tabInset
    val statusInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)
    val colors = IosTheme.colors

    // 一覧・商品詳細・複数選択のどれでも、いちばん下に広告枠を置く(中身はその上に収める)。
    Column(modifier = modifier.fillMaxSize().imePadding()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (detail != null) {
                ProductDetailScreen(
                    detail,
                    container,
                    onBack = viewModel::closeDetail,
                    modifier = Modifier.fillMaxSize().background(colors.groupedBackground).windowInsetsPadding(statusInsets),
                    bottomInset = contentInset,
                )
            } else {
                val query = state.query.trim()
                val displayed: List<ScanHistoryItem>? = if (query.isEmpty()) history.items else state.searchResults
                Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(statusInsets)) {
                    if (history.items.isEmpty() && query.isEmpty()) {
                        EmptyState(
                            IosIcons.BarcodeViewfinder, 72.dp, stringResource(R.string.products_empty),
                            Modifier.weight(1f).padding(bottom = contentInset),
                        )
                    } else {
                        if (state.isSelecting) {
                            SelectionBar(
                                allSelected = displayed != null && displayed.isNotEmpty() && displayed.all { it.id in state.selectedIds },
                                onBack = viewModel::exitSelection,
                                onToggleAll = viewModel::toggleSelectAll,
                                height = 38.dp,
                            ) {
                                val canAct = state.selectedIds.isNotEmpty()
                                BarButton(width = 19.dp, height = 38.dp, enabled = canAct, onClick = viewModel::requestDelete) {
                                    Icon(
                                        IosIcons.Trash,
                                        contentDescription = stringResource(R.string.products_delete_selected),
                                        tint = if (canAct) colors.red else SystemGray,
                                        modifier = Modifier.requiredSize(23.dp),
                                    )
                                }
                                // 仕入れリストへの一括追加。Pro でなければ鍵つきで常に押せる(押すとペイウォール)。
                                BarButton(width = 24.dp, height = 38.dp, enabled = !isPro || canAct, onClick = viewModel::addSelectedToPurchaseList) {
                                    Box {
                                        Icon(
                                            IosIcons.CartBadgePlus,
                                            contentDescription = stringResource(R.string.products_add_to_purchase),
                                            tint = if (canAct) colors.tint else SystemGray,
                                            modifier = Modifier.requiredSize(27.dp),
                                        )
                                        if (!isPro) LockBadge(12.dp, 8.dp, (-6).dp, Modifier.align(Alignment.TopEnd))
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
                                displayed == null -> Box(Modifier.fillMaxSize().padding(bottom = contentInset), contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        IosSpinner()
                                        IosText(stringResource(R.string.search_searching), style = IosTheme.type.body, color = colors.secondaryLabel)
                                    }
                                }
                                displayed.isEmpty() -> EmptyState(
                                    IosIcons.Magnifier, 48.dp, stringResource(R.string.products_no_results),
                                    Modifier.fillMaxSize().padding(bottom = contentInset),
                                )
                                else -> HistoryList(displayed, state, container, viewModel, contentInset)
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().onSizeChanged { adHeightPx = it.height }) {
            if (!imeVisible) AdSlotView(slotId = "products_bottom", container = container, fixedHeight = 50.dp)
        }
        if (adHeightPx > 0) Spacer(Modifier.height(tabInset))
    }

    state.bulkAddResult?.let { result ->
        IosAlert(
            title = if (result.failed) null else stringResource(R.string.products_add_result_title),
            message = if (result.failed) {
                stringResource(R.string.products_add_result_failed)
            } else {
                stringResource(R.string.products_add_result_message, result.added) +
                    if (result.skipped > 0) "\n" + stringResource(R.string.products_add_result_skipped, result.skipped) else ""
            },
            buttons = listOf(IosAlertButton(stringResource(R.string.common_ok), onClick = viewModel::dismissBulkAddResult)),
            onDismissRequest = viewModel::dismissBulkAddResult,
        )
    }

    if (state.showsDeleteConfirm) {
        // iOS の confirmationDialog と同じ小さな吹き出し(ボタンは「削除」だけ。外を押すか戻る操作で取り消す)。
        IosAlert(
            title = stringResource(R.string.products_delete_confirm_title, state.selectedIds.size),
            buttons = listOf(
                IosAlertButton(stringResource(R.string.products_delete), IosAlertRole.Destructive, onClick = viewModel::confirmDelete),
            ),
            onDismissRequest = viewModel::cancelDelete,
            compact = true,
        )
    }
}

@Composable
private fun HistoryList(
    items: List<ScanHistoryItem>,
    state: ProductsViewModel.UiState,
    container: AppContainer,
    viewModel: ProductsViewModel,
    bottomInset: Dp,
) {
    val listState = rememberLazyListState()
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomInset)) {
        itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
            HistoryRow(
                item = item,
                isSelecting = state.isSelecting,
                isSelected = item.id in state.selectedIds,
                graphArchive = container.graphArchive,
                onClick = { if (state.isSelecting) viewModel.toggle(item.id) else viewModel.openDetail(item) },
            )
            if (index < items.lastIndex) HairlineDivider(startPadding = if (state.isSelecting) 40.dp else 0.dp)
            LaunchedEffect(item.id, items.size) { viewModel.onRowBecameVisible(index) }
        }
    }
}
