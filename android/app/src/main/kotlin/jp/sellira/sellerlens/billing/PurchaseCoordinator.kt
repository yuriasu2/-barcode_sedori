package jp.sellira.sellerlens.billing

import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 購入・復元・購入状態の再確認の流れ。Pro かどうかは [ProVerifier](サーバーの答え)だけで決まり、
 * このクラスは Play の購入情報を渡して結果を画面用の状態にする。
 *
 * 排他: refresh は進行中の操作があれば何もせず戻る。purchase / restore は進行中の操作の完了を待ってから走る。
 */
class PurchaseCoordinator(
    private val verifier: ProVerifier,
    private val gateway: PlayBillingGateway,
    private val analytics: Analytics,
    private val scope: CoroutineScope,
    private val isDebug: Boolean,
    private val purchaseRetryDelaysMs: List<Long> = listOf(2_000, 5_000, 10_000),
    private val refreshRetryDelaysMs: List<Long> = listOf(3_000),
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    data class UiState(
        val product: ProProduct? = null,
        val isLoadingProduct: Boolean = false,
        val purchaseInProgress: Boolean = false,
        val isPurchaseSyncPending: Boolean = false,
        val restoreInProgress: Boolean = false,
        val restoreStatusMessage: String? = null,
        val lastActionErrorMessage: String? = null,
    ) {
        /** 購入ボタンを押せるか。商品があり、購入・復元の処理中でなく、購入の確認待ちでもないとき。 */
        val canStartPurchase: Boolean
            get() = product != null && !purchaseInProgress && !restoreInProgress && !isPurchaseSyncPending
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    /** 購入・復元・再確認・通知の確認が同時に走らないようにする。 */
    private val gate = Mutex()
    private var started = false

    fun start() {
        synchronized(this) {
            if (started) return
            started = true
        }
        scope.launch {
            gateway.purchaseUpdates.collect { token -> safely { gate.withLock { applyUpdate(token) } } }
        }
        scope.launch {
            safely { refresh() }
            safely { loadProduct() }
        }
    }

    fun onForeground() {
        scope.launch { safely { refresh() } }
    }

    suspend fun refresh() {
        if (!gate.tryLock()) return
        try {
            when (val lookup = gateway.queryPurchase()) {
                is PurchaseLookup.Found -> try {
                    verify(lookup.purchaseToken, refreshRetryDelaysMs)
                    _uiState.update { it.copy(isPurchaseSyncPending = false) }
                } catch (_: BillingPending) {
                    _uiState.update { it.copy(isPurchaseSyncPending = true) }
                }
                PurchaseLookup.None, PurchaseLookup.PendingOnly -> {
                    verifier.markNotPro()
                    _uiState.update { it.copy(isPurchaseSyncPending = false) }
                }
                PurchaseLookup.Unavailable -> Unit
            }
        } finally {
            gate.unlock()
        }
    }

    suspend fun loadProduct() {
        _uiState.update { it.copy(isLoadingProduct = true) }
        try {
            val result = gateway.loadProduct()
            _uiState.update {
                it.copy(product = (result as? ProductLoad.Loaded)?.product)
            }
        } finally {
            _uiState.update { it.copy(isLoadingProduct = false) }
        }
    }

    suspend fun purchase(host: PurchaseHost): Boolean {
        val product = _uiState.value.product ?: return false
        val before = _uiState.getAndUpdate {
            if (it.purchaseInProgress) it else it.copy(
                purchaseInProgress = true, restoreStatusMessage = null, lastActionErrorMessage = null,
            )
        }
        if (before.purchaseInProgress) return false
        try {
            return try {
                gate.withLock { purchaseLocked(host, product) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(BillingMessages.PURCHASE_FAILED) // 例外の中身は出さない
            }
        } finally {
            _uiState.update { it.copy(purchaseInProgress = false) }
        }
    }

    suspend fun restore(): Boolean {
        val before = _uiState.getAndUpdate {
            if (it.restoreInProgress) it else it.copy(
                restoreInProgress = true, restoreStatusMessage = null, lastActionErrorMessage = null,
            )
        }
        if (before.restoreInProgress) return false
        try {
            return try {
                gate.withLock { restoreLocked() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(BillingMessages.RESTORE_FAILED)
            }
        } finally {
            _uiState.update { it.copy(restoreInProgress = false) }
        }
    }

    /** エラーと復元の結果の行を消す(ペイウォールを開くとき)。 */
    fun clearMessages() {
        _uiState.update { it.copy(lastActionErrorMessage = null, restoreStatusMessage = null) }
    }

    fun clearActionError() {
        _uiState.update { it.copy(lastActionErrorMessage = null) }
    }

    // ---- 内部(gate を取った状態で呼ぶ) ----

    private suspend fun purchaseLocked(host: PurchaseHost, product: ProProduct): Boolean {
        val accountToken = try {
            verifier.appAccountToken()
        } catch (_: BillingPending) {
            return fail(BillingMessages.PURCHASE_FAILED)
        }
        return when (val outcome = gateway.purchase(host, product, accountToken)) {
            is PurchaseOutcome.Purchased -> try {
                if (verify(outcome.purchaseToken, purchaseRetryDelaysMs)) {
                    _uiState.update { it.copy(isPurchaseSyncPending = false) }
                    analytics.capture(AnalyticsEvent.ProPurchased)
                    true
                } else {
                    _uiState.update {
                        it.copy(isPurchaseSyncPending = true, lastActionErrorMessage = BillingMessages.PENDING_SYNC)
                    }
                    false
                }
            } catch (e: BillingPending) {
                _uiState.update {
                    it.copy(isPurchaseSyncPending = true, lastActionErrorMessage = e.userMessage(isDebug))
                }
                false
            }
            PurchaseOutcome.Pending -> fail(BillingMessages.PURCHASE_AWAITING)
            PurchaseOutcome.Canceled -> false
            PurchaseOutcome.AlreadyOwned -> restoreLocked()
            PurchaseOutcome.Failed -> fail(BillingMessages.PURCHASE_FAILED)
        }
    }

    private suspend fun restoreLocked(): Boolean {
        when (val lookup = gateway.queryPurchase()) {
            PurchaseLookup.Unavailable -> return fail(BillingMessages.RESTORE_FAILED)
            PurchaseLookup.None, PurchaseLookup.PendingOnly -> {
                verifier.markNotPro()
                _uiState.update { it.copy(restoreStatusMessage = BillingMessages.RESTORE_NOT_FOUND) }
                return false
            }
            is PurchaseLookup.Found -> return try {
                val pro = verify(lookup.purchaseToken, refreshRetryDelaysMs)
                _uiState.update {
                    it.copy(
                        isPurchaseSyncPending = false,
                        restoreStatusMessage = if (pro) BillingMessages.RESTORED else BillingMessages.RESTORE_NOT_ACTIVE,
                    )
                }
                pro
            } catch (e: BillingPending) {
                _uiState.update {
                    it.copy(isPurchaseSyncPending = true, lastActionErrorMessage = e.userMessage(isDebug))
                }
                false
            }
        }
    }

    private suspend fun applyUpdate(token: String) {
        try {
            verify(token, purchaseRetryDelaysMs)
            _uiState.update { it.copy(isPurchaseSyncPending = false) }
        } catch (_: BillingPending) {
            _uiState.update { it.copy(isPurchaseSyncPending = true) }
        }
    }

    /** 予期しない例外は状態を変えずに捨てて次へ進む(中身はログに出さない)。 */
    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun fail(message: String): Boolean {
        _uiState.update { it.copy(lastActionErrorMessage = message) }
        return false
    }

    /** サーバーに確認する。[BillingPending] なら [delays] の各値だけ待ってやり直し、最後まで失敗したら最後の例外を投げる。 */
    private suspend fun verify(token: String, delays: List<Long>): Boolean {
        var attempt = 0
        while (true) {
            try {
                return verifier.synchronize(token)
            } catch (e: BillingPending) {
                if (attempt >= delays.size) throw e
                pause(delays[attempt])
                attempt++
            }
        }
    }
}
