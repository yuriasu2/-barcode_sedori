package jp.sellira.sellerlens.ui.products

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.store.ScanHistoryStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 履歴タブの状態(iOS の ProductsTabView の @State に当たる)。
 * 商品詳細・選択モード・削除の確認はこの1つの状態で持ち、システムの戻る([onBack])で1段ずつ閉じる。
 * 入口はメインスレッドから呼ぶ。
 */
class ProductsViewModel(private val history: ScanHistoryStore) : ViewModel() {
    data class UiState(
        val query: String = "",
        /** null = 検索していない。 */
        val searchResults: List<ScanHistoryItem>? = null,
        val isSelecting: Boolean = false,
        val selectedIds: Set<String> = emptySet(),
        val showsDeleteConfirm: Boolean = false,
        val detailItem: ScanHistoryItem? = null,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    /** 通常表示の一覧(読み込み済みのページ)。 */
    val historyState: StateFlow<ScanHistoryStore.State> = history.state

    private var searchJob: Job? = null
    private var searchGeneration = 0
    private var loadMoreJob: Job? = null

    init {
        // 履歴は設定タブの全削除や検索タブの追加でも変わるので、変わるたびに画面の状態を合わせる。
        viewModelScope.launch { history.state.collect { onHistoryChanged(it) } }
    }

    private fun onHistoryChanged(page: ScanHistoryStore.State) {
        if (page.items.isEmpty() && page.totalCount == 0) {
            _uiState.update {
                it.copy(detailItem = null, isSelecting = false, selectedIds = emptySet(), showsDeleteConfirm = false)
            }
        }
        if (_uiState.value.query.isNotBlank()) {
            startSearch(pruneSelection = true)
        } else {
            val ids = page.items.mapTo(HashSet()) { it.id }
            _uiState.update { it.copy(selectedIds = it.selectedIds.filterTo(LinkedHashSet()) { id -> id in ids }) }
        }
    }

    /** 入力のたびに全件を検索する。古い検索の結果は、新しい検索を上書きしない。 */
    fun setQuery(text: String) {
        _uiState.update { it.copy(query = text) }
        startSearch()
    }

    private fun startSearch(pruneSelection: Boolean = false) {
        searchJob?.cancel()
        val generation = ++searchGeneration
        val query = _uiState.value.query.trim()
        if (query.isEmpty()) {
            _uiState.update { it.copy(searchResults = null) }
            return
        }
        searchJob = viewModelScope.launch {
            val results = history.search(query)
            if (generation != searchGeneration) return@launch
            val ids = results.mapTo(HashSet()) { it.id }
            _uiState.update {
                it.copy(
                    searchResults = results,
                    selectedIds = if (pruneSelection) it.selectedIds.filterTo(LinkedHashSet()) { id -> id in ids } else it.selectedIds,
                )
            }
        }
    }

    fun enterSelection() {
        _uiState.update { it.copy(isSelecting = true) }
    }

    fun exitSelection() {
        _uiState.update { it.copy(isSelecting = false, selectedIds = emptySet()) }
    }

    fun toggle(id: String) {
        _uiState.update {
            it.copy(selectedIds = if (id in it.selectedIds) it.selectedIds - id else it.selectedIds + id)
        }
    }

    /** いま表示している一覧(検索していなければ読み込み済みの分、検索中は検索結果)が対象。 */
    fun toggleSelectAll() {
        val displayed = displayedIds()
        _uiState.update {
            val allSelected = displayed.isNotEmpty() && displayed.all { id -> id in it.selectedIds }
            it.copy(selectedIds = if (allSelected) emptySet() else displayed)
        }
    }

    private fun displayedIds(): Set<String> {
        val state = _uiState.value
        val items = if (state.query.isBlank()) history.state.value.items else state.searchResults.orEmpty()
        return items.mapTo(LinkedHashSet()) { it.id }
    }

    fun requestDelete() {
        _uiState.update { if (it.selectedIds.isEmpty()) it else it.copy(showsDeleteConfirm = true) }
    }

    fun cancelDelete() {
        _uiState.update { it.copy(showsDeleteConfirm = false) }
    }

    /** 選択した履歴を消し、選択モードを終える。検索結果に出ていた行もそこから除く。 */
    fun confirmDelete() {
        val ids = _uiState.value.selectedIds
        _uiState.update { it.copy(showsDeleteConfirm = false) }
        if (ids.isEmpty()) return
        viewModelScope.launch {
            history.remove(ids)
            _uiState.update {
                it.copy(
                    isSelecting = false,
                    selectedIds = emptySet(),
                    searchResults = it.searchResults?.filter { item -> item.id !in ids },
                )
            }
            // 削除の最中に届いた検索結果に消した行が残らないよう、検索中なら引き直す。
            if (_uiState.value.query.isNotBlank()) startSearch()
        }
    }

    /** ASIN のある行だけ、選択モードでないときに開く(通信はしない)。 */
    fun openDetail(item: ScanHistoryItem) {
        if (item.asin == null) return
        _uiState.update { if (it.isSelecting) it else it.copy(detailItem = item) }
    }

    fun closeDetail() {
        _uiState.update { it.copy(detailItem = null) }
    }

    /** 末尾近くの行が表示されたら次のページを足す。検索中は足さない。 */
    fun onRowBecameVisible(index: Int) {
        if (_uiState.value.query.isNotBlank()) return
        val page = history.state.value
        if (!page.hasMore || page.isLoadingMore) return
        if (index < page.items.size - LOAD_MORE_MARGIN) return
        if (loadMoreJob?.isActive == true) return
        loadMoreJob = viewModelScope.launch { history.loadMore() }
    }

    /** 削除の確認 → 商品詳細 → 選択モードの順に1段閉じる。何かを閉じたら true。 */
    fun onBack(): Boolean {
        val state = _uiState.value
        when {
            state.showsDeleteConfirm -> cancelDelete()
            state.detailItem != null -> closeDetail()
            state.isSelecting -> exitSelection()
            else -> return false
        }
        return true
    }

    private companion object {
        const val LOAD_MORE_MARGIN = 10
    }
}
