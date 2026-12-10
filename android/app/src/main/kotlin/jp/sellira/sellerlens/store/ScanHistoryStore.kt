package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.BuildConfig
import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.ProfitInputs
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.models.SearchPrices
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * 「商品」タブに出す検索履歴のストア(iOS の ScanHistoryStore と同じ仕様)。
 * 画面には現在読み込んだページだけを公開する。保存処理は [io] 上で [Mutex] により1つずつ行い、
 * 変更のたびに最新の1ページを読み直す。
 */
class ScanHistoryStore(
    private val storage: HistoryChunkStorage,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    data class State(
        val items: List<ScanHistoryItem> = emptyList(),
        val totalCount: Int = 0,
        val hasMore: Boolean = false,
        val isLoadingMore: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val mutex = Mutex()
    private var nextCursor: HistoryChunkStorage.Cursor? = null

    suspend fun load() = locked { loadInitialPage() }

    suspend fun add(item: ScanHistoryItem) = locked {
        runStorage { storage.append(item) }
        loadInitialPage()
    }

    /** 現在のページ外にあるレコードも更新する。 */
    suspend fun update(id: String, transform: (ScanHistoryItem) -> ScanHistoryItem) = locked {
        if (runStorage { storage.update(id, transform) } == true) loadInitialPage()
    }

    suspend fun remove(ids: Set<String>) {
        if (ids.isEmpty()) return
        locked {
            runStorage { storage.remove(ids) }
            loadInitialPage()
        }
    }

    suspend fun clear() = locked {
        runStorage { storage.clear() }
        nextCursor = null
        _state.value = State()
    }

    /** 一覧の末尾へ着いたとき、次の古いページを足す。 */
    suspend fun loadMore() = locked {
        val cursor = nextCursor ?: return@locked
        if (_state.value.isLoadingMore) return@locked
        _state.update { it.copy(isLoadingMore = true) }
        val page = runStorage { storage.loadPage(PAGE_SIZE, cursor) }
        if (page == null) {
            _state.update { it.copy(isLoadingMore = false) }
        } else {
            nextCursor = page.nextCursor
            _state.update {
                State(it.items + page.items, page.totalCount, page.nextCursor != null, false)
            }
        }
    }

    /** 全チャンクを検索する(読み込みは [io] 上)。失敗したら空。 */
    suspend fun search(query: String): List<ScanHistoryItem> =
        mutex.withLock { runStorage { storage.search(query) } ?: emptyList() }

    /** デバッグビルド専用: ダミーの履歴を既存より新しいものとして足す。リリースでは何もしない。 */
    suspend fun seedDummyItems(count: Int) = locked {
        if (!BuildConfig.DEBUG) return@locked
        val now = System.currentTimeMillis()
        val spanMillis = 60L * 24 * 60 * 60 * 1000
        val generated = (0 until count).map { index ->
            val newPrice = Random.nextInt(300, 9801)
            ScanHistoryItem(
                id = java.util.UUID.randomUUID().toString(),
                scannedAt = now - index * spanMillis / maxOf(count, 1),
                scannedCode = "4900000" + Random.nextInt(0, 100_000).toString().padStart(5, '0'),
                codeType = CodeType.JAN,
                title = "ダミー商品 ${index + 1}",
                salesRank = Random.nextInt(1, 900_001),
                prices = SearchPrices(new = newPrice, used = Random.nextInt(100, newPrice + 1)),
                listPrice = Random.nextInt(500, 12_001),
                sellerCounts = ProfitInputs.ConditionCounts(new = Random.nextInt(1, 41), used = Random.nextInt(1, 61)),
            )
        }
        runStorage { storage.replace(generated + storage.allItems()) }
        loadInitialPage()
    }

    private suspend fun <T> locked(block: suspend () -> T): T = mutex.withLock { block() }

    /** 保存先の入出力を [io] で実行する。失敗(ディスクフル等)は握りつぶして null(落とさない)。 */
    private suspend fun <T> runStorage(block: () -> T): T? = withContext(io) {
        try {
            block()
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun loadInitialPage() {
        val page = runStorage { storage.loadPage(PAGE_SIZE) }
        if (page == null) {
            nextCursor = null
            _state.value = State()
        } else {
            nextCursor = page.nextCursor
            _state.value = State(page.items, page.totalCount, page.nextCursor != null, false)
        }
    }

    companion object {
        const val MAX_ITEMS = 5000
        const val PAGE_SIZE = 100
    }
}
