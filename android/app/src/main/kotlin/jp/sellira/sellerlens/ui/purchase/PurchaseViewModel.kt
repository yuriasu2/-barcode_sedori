package jp.sellira.sellerlens.ui.purchase

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.time.ZoneId
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.store.AppNavigation
import jp.sellira.sellerlens.store.BulkListingCoordinator
import jp.sellira.sellerlens.store.EntitlementStore
import jp.sellira.sellerlens.store.PurchaseFormRequest
import jp.sellira.sellerlens.store.PurchaseListStore
import jp.sellira.sellerlens.store.SettingsStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 一覧の上に出す案内。Pro のときだけ出る。 */
enum class LinkNotice { NEEDS_LINK, NEEDS_RELINK }

/**
 * 仕入れタブの状態(iOS の PurchaseTabView の @State に当たる)。入口はメインスレッドから呼ぶ。
 * 選択は常に「いま見えている項目」の部分集合に保つ(検索語・タブ・一覧が変わって見えなくなった項目は選択から外す)。
 * 削除・コンディション変更などの一括操作の対象は、見えていて選択中の項目だけ。
 */
class PurchaseViewModel(
    private val purchaseList: PurchaseListStore,
    settings: SettingsStore,
    entitlements: EntitlementStore,
    private val navigation: AppNavigation,
    private val bulkListing: BulkListingCoordinator,
    private val cacheDir: File,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {
    data class UiState(
        val isLoaded: Boolean,
        val isListEmpty: Boolean,
        val segment: PurchaseSegment,
        val query: String,
        val visible: List<PurchaseListItem>,
        val isSelecting: Boolean,
        val selectedIds: Set<String>,
        val showsDeleteConfirm: Boolean,
        val showsListConfirm: Boolean,
        /** 出品できない状態(Pro でない・連携されていない)で出品のボタンを押したときの案内。 */
        val showsListLocked: Boolean,
        val linkNotice: LinkNotice?,
        val canBulkList: Boolean,
        val storageFailed: Boolean,
        val showsCsvConfirm: Boolean,
        /** 書き出せた CSV。画面が共有の一覧を開いたら [onShareHandled] で空にする。 */
        val csvShareFile: File?,
        val csvFailed: Boolean,
        val shareUnavailable: Boolean,
        /** 読み込みの問題の案内。まだ利用者が閉じていないときだけ非 null。 */
        val loadNotice: PurchaseListStore.LoadIssue?,
        /** 読み出せず保存を止めているとき true(保存失敗の文言を切り替える)。 */
        val savingBlockedByLoad: Boolean,
    ) {
        /** [visible] の順で、選択中のものだけ。 */
        val selectedVisible: List<PurchaseListItem> get() = visible.filter { it.id in selectedIds }

        override fun toString(): String = "PurchaseViewModel.UiState(redacted)"
    }

    private data class Local(
        val segment: PurchaseSegment = PurchaseSegment.UNLISTED,
        val query: String = "",
        val isSelecting: Boolean = false,
        val selectedIds: Set<String> = emptySet(),
        val showsDeleteConfirm: Boolean = false,
        val showsListConfirm: Boolean = false,
        val showsListLocked: Boolean = false,
        val storageFailed: Boolean = false,
        val showsCsvConfirm: Boolean = false,
        val csvShareFile: File? = null,
        val csvFailed: Boolean = false,
        val shareUnavailable: Boolean = false,
    )

    private data class Flags(
        val isPro: Boolean,
        val linkUsable: Boolean,
        val listingReady: Boolean,
        val loadIssue: PurchaseListStore.LoadIssue?,
        val loadNoticePending: Boolean,
    )

    private val local = MutableStateFlow(Local())

    private val flags = combine(
        entitlements.isPro, settings.spApiLinkUsable, settings.listingReady, purchaseList.loadIssue, purchaseList.loadNoticePending,
        ::Flags,
    )

    private val sources = combine(local, purchaseList.items, purchaseList.isLoaded, flags) { l, items, loaded, f ->
        build(l, items, loaded, f)
    }

    val uiState: StateFlow<UiState> = sources.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        build(
            local.value, purchaseList.items.value, purchaseList.isLoaded.value,
            Flags(
                entitlements.isPro.value, settings.spApiLinkUsable.value, settings.listingReady.value,
                purchaseList.loadIssue.value, purchaseList.loadNoticePending.value,
            ),
        ),
    )

    init {
        // 削除・出品済みへの移動などで一覧が変わったら、見えなくなった項目を選択から外す。
        viewModelScope.launch { purchaseList.items.collect { items -> local.update { normalize(it, items) } } }
        // 一括出品の結果が出たら、選択を空にする(選択モードは続く)。
        viewModelScope.launch { bulkListing.result.collect { if (it != null) clearSelection() } }
    }

    private fun build(l: Local, items: List<PurchaseListItem>, loaded: Boolean, f: Flags): UiState {
        val visible = PurchaseListFilter.apply(items, l.segment, l.query, zone)
        val visibleIds = visible.mapTo(HashSet()) { it.id }
        return UiState(
            isLoaded = loaded,
            isListEmpty = items.isEmpty(),
            segment = l.segment,
            query = l.query,
            visible = visible,
            isSelecting = l.isSelecting,
            selectedIds = l.selectedIds.filterTo(LinkedHashSet()) { it in visibleIds },
            showsDeleteConfirm = l.showsDeleteConfirm,
            showsListConfirm = l.showsListConfirm,
            showsListLocked = l.showsListLocked,
            linkNotice = when {
                !f.isPro -> null
                !f.linkUsable -> LinkNotice.NEEDS_LINK
                !f.listingReady -> LinkNotice.NEEDS_RELINK
                else -> null
            },
            canBulkList = f.isPro && f.listingReady,
            storageFailed = l.storageFailed,
            showsCsvConfirm = l.showsCsvConfirm,
            csvShareFile = l.csvShareFile,
            csvFailed = l.csvFailed,
            shareUnavailable = l.shareUnavailable,
            loadNotice = if (f.loadNoticePending) f.loadIssue else null,
            savingBlockedByLoad = f.loadIssue == PurchaseListStore.LoadIssue.READ_FAILED,
        )
    }

    /** 見えなくなった ID を外す。一覧が空になったら選択モードも抜ける(操作できる画面が無くなるため)。 */
    private fun normalize(l: Local, items: List<PurchaseListItem>): Local {
        val visibleIds = PurchaseListFilter.apply(items, l.segment, l.query, zone).mapTo(HashSet()) { it.id }
        val kept = l.selectedIds.filterTo(LinkedHashSet()) { it in visibleIds }
        val selecting = l.isSelecting && items.isNotEmpty()
        val confirm = l.showsDeleteConfirm && kept.isNotEmpty()
        val csvConfirm = l.showsCsvConfirm && kept.isNotEmpty()
        val listConfirm = l.showsListConfirm && kept.isNotEmpty()
        return l.copy(
            selectedIds = kept, isSelecting = selecting, showsDeleteConfirm = confirm, showsCsvConfirm = csvConfirm,
            showsListConfirm = listConfirm,
        )
    }

    private fun visibleNow(l: Local = local.value) =
        PurchaseListFilter.apply(purchaseList.items.value, l.segment, l.query, zone)

    fun setQuery(query: String) {
        local.update { normalize(it.copy(query = query), purchaseList.items.value) }
    }

    fun setSegment(segment: PurchaseSegment) {
        local.update {
            if (it.segment == segment) it else it.copy(segment = segment, selectedIds = emptySet(), showsDeleteConfirm = false, showsCsvConfirm = false, showsListConfirm = false)
        }
    }

    fun enterSelection() {
        local.update { it.copy(isSelecting = true) }
    }

    fun exitSelection() {
        local.update { it.copy(isSelecting = false, selectedIds = emptySet(), showsDeleteConfirm = false, showsCsvConfirm = false, showsListConfirm = false) }
    }

    fun toggle(id: String) {
        local.update { l ->
            if (id !in visibleNow(l).map { it.id }) l
            else l.copy(selectedIds = if (id in l.selectedIds) l.selectedIds - id else l.selectedIds + id)
        }
    }

    /** 見えている項目の全部。全部選択中なら全解除。 */
    fun toggleSelectAll() {
        local.update { l ->
            val ids = visibleNow(l).mapTo(LinkedHashSet()) { it.id }
            val all = ids.isNotEmpty() && ids.all { it in l.selectedIds }
            l.copy(selectedIds = if (all) emptySet() else ids)
        }
    }

    fun requestDelete() {
        if (uiState.value.selectedVisible.isEmpty()) return
        local.update { it.copy(showsDeleteConfirm = true) }
    }

    fun cancelDelete() {
        local.update { it.copy(showsDeleteConfirm = false) }
    }

    /** 見えていて選択中の項目だけを消し、成功したら選択モードを抜ける。保存に失敗したら一覧も選択も変えない。 */
    fun confirmDelete() {
        val ids = uiState.value.selectedVisible.mapTo(HashSet()) { it.id }
        local.update { it.copy(showsDeleteConfirm = false) }
        if (ids.isEmpty()) return
        viewModelScope.launch {
            if (purchaseList.remove(ids)) exitSelection() else markStorageFailed()
        }
    }

    fun requestCsvExport() {
        if (uiState.value.selectedVisible.isEmpty()) return
        local.update { it.copy(showsCsvConfirm = true) }
    }

    fun cancelCsvExport() {
        local.update { it.copy(showsCsvConfirm = false) }
    }

    /** 見えていて選択中の項目を表示順に書き出す。選択は変えない。書けなければ [UiState.csvFailed]。 */
    fun confirmCsvExport() {
        val items = uiState.value.selectedVisible
        local.update { it.copy(showsCsvConfirm = false) }
        if (items.isEmpty()) return
        viewModelScope.launch {
            val file = CsvExport.write(cacheDir, items, nowMs(), zone, io)
            local.update { if (file != null) it.copy(csvShareFile = file) else it.copy(csvFailed = true) }
        }
    }

    fun onShareHandled() {
        local.update { it.copy(csvShareFile = null) }
    }

    /** 共有の一覧を開けなかった(共有先が無い以外の失敗)。CSV の失敗として伝える。 */
    fun onShareFailed() {
        local.update { it.copy(csvShareFile = null, csvFailed = true) }
    }

    fun onShareUnavailable() {
        local.update { it.copy(csvShareFile = null, shareUnavailable = true) }
    }

    fun dismissCsvFailed() {
        local.update { it.copy(csvFailed = false) }
    }

    fun dismissShareUnavailable() {
        local.update { it.copy(shareUnavailable = false) }
    }

    /** 出品のボタン。出品できない状態なら案内を出し、選択が空なら何もしない。 */
    fun requestBulkList() {
        if (!uiState.value.canBulkList) {
            local.update { it.copy(showsListLocked = true) }
            return
        }
        if (uiState.value.selectedVisible.isEmpty()) return
        local.update { it.copy(showsListConfirm = true) }
    }

    fun cancelBulkList() {
        local.update { it.copy(showsListConfirm = false) }
    }

    fun dismissListLocked() {
        local.update { it.copy(showsListLocked = false) }
    }

    /**
     * 確認の時点の一覧・タブ・検索語・選択から、見えていて選択中の項目の ID を表示順に組み立てて出品を始める
     * (少し前に作られた画面の状態には頼らない)。実行はアプリ全体のスコープで行うので、このタブを離れても続く。
     */
    fun confirmBulkListing() {
        local.update { it.copy(showsListConfirm = false) }
        val l = local.value
        val ids = visibleNow(l).filter { it.id in l.selectedIds }.map { it.id }
        if (ids.isEmpty()) return
        // 確認を開いている間に Pro が切れた・連携が使えなくなったときは、黙って何もしない代わりに案内を出す。
        if (!bulkListing.start(ids) && !uiState.value.canBulkList) local.update { it.copy(showsListLocked = true) }
    }

    /** 見えていて選択中の項目だけ。説明文は変えない。 */
    fun changeCondition(condition: ListingConditionType) {
        val ids = uiState.value.selectedVisible.mapTo(HashSet()) { it.id }
        if (ids.isEmpty()) return
        viewModelScope.launch {
            if (!purchaseList.updateCondition(ids, condition)) markStorageFailed()
        }
    }

    /** 行のスワイプ。確認なし。 */
    fun removeOne(id: String) {
        viewModelScope.launch {
            if (!purchaseList.remove(setOf(id))) markStorageFailed()
        }
    }

    fun onRowTap(item: PurchaseListItem) {
        if (local.value.isSelecting) toggle(item.id) else navigation.openPurchaseForm(PurchaseFormRequest.Edit(item.id))
    }

    /** 選択だけを空にする(選択モードは続く)。 */
    fun clearSelection() {
        local.update { it.copy(selectedIds = emptySet(), showsDeleteConfirm = false, showsCsvConfirm = false, showsListConfirm = false) }
    }

    fun acknowledgeLoadNotice() {
        purchaseList.acknowledgeLoadNotice()
    }

    fun dismissStorageError() {
        local.update { it.copy(storageFailed = false) }
    }

    private fun markStorageFailed() {
        local.update { it.copy(storageFailed = true) }
    }

    /** 出品の確認 → CSV の確認 → 削除の確認 → 選択モードの順に1段閉じる。何かを閉じたら true。 */
    fun onBack(): Boolean {
        val l = local.value
        when {
            l.showsListConfirm -> cancelBulkList()
            l.showsCsvConfirm -> cancelCsvExport()
            l.showsDeleteConfirm -> cancelDelete()
            l.isSelecting -> exitSelection()
            else -> return false
        }
        return true
    }
}
