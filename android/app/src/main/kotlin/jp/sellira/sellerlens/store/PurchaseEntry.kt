package jp.sellira.sellerlens.store

import java.util.UUID
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.models.SearchResult

/** 結果カード・商品詳細の「仕」ボタンの状態。 */
enum class PurchaseButtonState { HIDDEN, LOCKED, AVAILABLE, ADDED }

/**
 * 「仕」ボタンからの入口。ボタンの状態の判定と、押したときの動き(ペイウォール・フォームを開く)。
 * Pro かどうかは [isPro] だけを見る。状態の更新はメインスレッドから呼ぶ。
 */
class PurchaseEntry(
    private val purchaseList: PurchaseListStore,
    private val navigation: AppNavigation,
    private val paywall: PaywallController,
    private val isPro: () -> Boolean,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** ASIN が無い(空文字・空白だけも)なら出さない。Pro でなければ鍵、同じ ASIN が一覧にあれば追加済み(出品済みも)。 */
    fun buttonState(asin: String?, isPro: Boolean, items: List<PurchaseListItem>): PurchaseButtonState = when {
        asin.isNullOrBlank() -> PurchaseButtonState.HIDDEN
        !isPro -> PurchaseButtonState.LOCKED
        items.any { it.asin == asin } -> PurchaseButtonState.ADDED
        else -> PurchaseButtonState.AVAILABLE
    }

    /** 検索結果のカードから。 */
    fun onTap(result: SearchResult, scannedCode: String) {
        val asin = result.asin
        tap(asin) { PurchaseListItem.draft(result, scannedCode, result.offers, newId(), nowMs()) }
    }

    /** 商品詳細(履歴)から。 */
    fun onTap(history: ScanHistoryItem) {
        tap(history.asin) { PurchaseListItem.draft(history, newId(), nowMs()) }
    }

    private fun tap(asin: String?, makeDraft: () -> PurchaseListItem?) {
        if (asin.isNullOrBlank()) return
        if (!isPro()) {
            paywall.show(AnalyticsEvent.PaywallTrigger.PURCHASE_LIST_LOCK)
            return
        }
        // 読み込み前は「追加済み」の判定と枝番の先読みが誤るので、何もしない。
        if (!purchaseList.isLoaded.value) return
        if (purchaseList.contains(asin)) return
        val draft = makeDraft() ?: return
        navigation.openPurchaseForm(PurchaseFormRequest.New(draft))
    }
}
