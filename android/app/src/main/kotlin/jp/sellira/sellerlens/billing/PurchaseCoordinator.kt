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
    /** 単調増加の時計(ミリ秒)。直近の確認の経過時間を測る。 */
    private val elapsedMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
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

    private val _initialCheckDone = MutableStateFlow(false)

    /**
     * 起動時の最初の再確認が終わった(成功・失敗・Play に問い合わせられない・例外のどれでも)か、
     * [INITIAL_CHECK_TIMEOUT_MS] が過ぎたら true。一度 true になったら戻らない。広告を動かす前の待ちに使う。
     */
    val initialCheckDone: StateFlow<Boolean> = _initialCheckDone.asStateFlow()

    /**
     * このプロセスで最後に確認に成功した購入(Pro の応答だったものだけ)。メモリだけに持つ(保存しない・ログに出さない)。
     * [refresh] が同じ購入への確認を省くために使う。値は秘密なので toString に出さない。
     */
    private class VerifiedPurchase(val token: String, val atElapsed: Long) {
        override fun toString(): String = "VerifiedPurchase(redacted)"
    }

    private var lastVerified: VerifiedPurchase? = null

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
        startInitialTimer()
        scope.launch {
            safely { refresh() }
            safely { loadProduct() }
        }
    }

    fun onForeground() {
        startInitialTimer()
        scope.launch { safely { refresh() } }
    }

    private var timerStarted = false

    /** 最初の確認を待つ上限のタイマー。プロセスで最初に onForeground か start が呼ばれた時点から1回だけ数える。 */
    private fun startInitialTimer() {
        synchronized(this) {
            if (timerStarted) return
            timerStarted = true
        }
        scope.launch {
            delay(INITIAL_CHECK_TIMEOUT_MS)
            _initialCheckDone.value = true
        }
    }

    suspend fun refresh() {
        if (!gate.tryLock()) return // 進行中の操作があれば何もしない(最初の確認の完了とは数えない)
        try {
            when (val lookup = gateway.queryPurchase()) {
                is PurchaseLookup.Found -> try {
                    // サーバーの Google 検証には全体の上限がある。同じ購入を直近に Pro と確認していれば省く。
                    if (!canSkipVerify(lookup.purchaseToken)) verify(lookup.purchaseToken, refreshRetryDelaysMs, userInitiated = false)
                    _uiState.update { it.copy(isPurchaseSyncPending = false) }
                } catch (_: BillingPending) {
                    _uiState.update { it.copy(isPurchaseSyncPending = true) }
                }
                PurchaseLookup.None, PurchaseLookup.PendingOnly -> {
                    lastVerified = null
                    verifier.markNotPro()
                    _uiState.update { it.copy(isPurchaseSyncPending = false) }
                }
                PurchaseLookup.Unavailable -> Unit
            }
        } finally {
            gate.unlock()
            _initialCheckDone.value = true // gate を取れた再確認の終わり(成功・失敗・例外のどれでも)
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
                if (verify(outcome.purchaseToken, purchaseRetryDelaysMs, userInitiated = true)) {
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
                lastVerified = null
                verifier.markNotPro()
                _uiState.update { it.copy(restoreStatusMessage = BillingMessages.RESTORE_NOT_FOUND) }
                return false
            }
            is PurchaseLookup.Found -> return try {
                val pro = verify(lookup.purchaseToken, refreshRetryDelaysMs, userInitiated = true)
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
            // Play からの通知は、アプリで操作中とは限らない(保留の完了・再登録・遅れた結果)ので、鍵の作り直しは許さない。
            verify(token, purchaseRetryDelaysMs, userInitiated = false)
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

    /**
     * サーバーに確認する。[userInitiated] は、購入フローの結果の検証と復元(利用者の操作から始まる経路)だけ true で、
     * 資格の保存での鍵の作り直しを許す。起動時・復帰時の自動の再確認([refresh])は false。
     * [BillingPending] なら [delays] の各値だけ待ってやり直し、最後まで失敗したら最後の例外を投げる。 */
    private suspend fun verify(token: String, delays: List<Long>, userInitiated: Boolean): Boolean {
        var attempt = 0
        while (true) {
            try {
                val pro = verifier.synchronize(token, userInitiated)
                lastVerified = if (pro) VerifiedPurchase(token, elapsedMs()) else null
                return pro
            } catch (e: BillingPending) {
                if (attempt >= delays.size) {
                    lastVerified = null
                    throw e
                }
                pause(delays[attempt])
                attempt++
            }
        }
    }

    /** 同じ購入を [VERIFY_SKIP_WINDOW_MS] 未満の前に Pro と確認していて、今も Pro なら true。 */
    private fun canSkipVerify(token: String): Boolean {
        val last = lastVerified ?: return false
        return last.token == token && verifier.isPro && elapsedMs() - last.atElapsed < VERIFY_SKIP_WINDOW_MS
    }

    private companion object {
        /** 前面復帰の再確認を省く期間。サーバーが Google へ照会し直す間隔(15分)に合わせる。 */
        const val VERIFY_SKIP_WINDOW_MS = 15 * 60_000L

        /** 最初の確認を待つ上限。これを過ぎたら広告を動かしてよい。 */
        const val INITIAL_CHECK_TIMEOUT_MS = 3_000L
    }
}
