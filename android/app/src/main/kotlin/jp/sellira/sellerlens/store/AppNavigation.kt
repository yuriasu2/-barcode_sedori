package jp.sellira.sellerlens.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * タブの選択など、画面をまたぐ状態。iOS 版 RootTabView の選択タブ(0 検索 / 1 履歴 / 2 仕入れ / 3 設定)に当たる。
 * スレッドセーフ(StateFlow への書き込みのみ)。
 */
class AppNavigation {
    private val _selectedTab = MutableStateFlow(0)
    val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

    private val _opensAmazonLink = MutableStateFlow(false)
    val opensAmazonLink: StateFlow<Boolean> = _opensAmazonLink.asStateFlow()

    private val _pendingDebugSearchCode = MutableStateFlow<String?>(null)

    /** デバッグ起動引数 debugSearchCode の受け渡し(iOS の pendingDebugSearchCode に当たる)。検索タブが受け取って null に戻す。 */
    val pendingDebugSearchCode: StateFlow<String?> = _pendingDebugSearchCode.asStateFlow()

    private val _purchaseForm = MutableStateFlow<PurchaseFormRequest?>(null)

    /** 開いている「仕入れ内容」フォームの要求。null なら閉じている。 */
    val purchaseForm: StateFlow<PurchaseFormRequest?> = _purchaseForm.asStateFlow()

    /** すでに開いていれば無視する。 */
    fun openPurchaseForm(request: PurchaseFormRequest) {
        _purchaseForm.compareAndSet(null, request)
    }

    fun closePurchaseForm() {
        _purchaseForm.value = null
    }

    /** 0〜3 以外は無視する。 */
    fun selectTab(index: Int) {
        if (index in TAB_RANGE) _selectedTab.value = index
    }

    fun setPendingDebugSearchCode(code: String?) {
        _pendingDebugSearchCode.value = code
    }

    fun setOpensAmazonLink(value: Boolean) {
        _opensAmazonLink.value = value
    }

    companion object {
        val TAB_RANGE = 0..3
    }
}
