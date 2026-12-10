package jp.sellira.sellerlens.billing

import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.fakes.FakeBillingGateway
import jp.sellira.sellerlens.fakes.FakeProVerifier
import jp.sellira.sellerlens.fakes.RecordingSink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PurchaseCoordinatorTest {
    private val gateway = FakeBillingGateway()
    private val verifier = FakeProVerifier()
    private val sink = RecordingSink()
    private val pauses = mutableListOf<Long>()
    private val host = PurchaseHost { error("テストでは使わない") }
    private val product = ProProduct("x", "P1M", null)
    private val pending = BillingPending("d")

    private var clock = 0L

    private fun TestScope.coordinator(scope: kotlinx.coroutines.CoroutineScope = this) = PurchaseCoordinator(
        verifier, gateway, Analytics(sink), scope, isDebug = false,
        pause = { pauses += it },
        elapsedMs = { clock },
    )

    private fun purchaseEvents() = sink.events.count { it.first == "pro_purchased" }

    private suspend fun PurchaseCoordinator.withProduct() {
        gateway.productResult = ProductLoad.Loaded(product)
        loadProduct()
    }

    // ---- refresh ----

    @Test
    fun refreshVerifiesActivePurchase() = runTest {
        gateway.lookupResult = PurchaseLookup.Found("t")
        val c = coordinator()
        c.refresh()
        assertFalse(c.uiState.value.isPurchaseSyncPending)
        assertEquals(listOf("t"), verifier.synchronizedTokens)
        assertEquals(0, verifier.markNotProCalls)
    }

    @Test
    fun refreshRetriesOnceThenStaysPending() = runTest {
        gateway.lookupResult = PurchaseLookup.Found("t")
        verifier.setResults(pending)
        val c = coordinator()
        c.refresh()
        assertEquals(2, verifier.synchronizedTokens.size)
        assertEquals(listOf(3_000L), pauses)
        assertTrue(c.uiState.value.isPurchaseSyncPending)
        assertEquals(0, verifier.markNotProCalls)
    }

    @Test
    fun refreshWithoutPurchaseDropsPro() = runTest {
        val c = coordinator()
        gateway.lookupResult = PurchaseLookup.None
        c.refresh()
        assertEquals(1, verifier.markNotProCalls)
        gateway.lookupResult = PurchaseLookup.PendingOnly
        c.refresh()
        assertEquals(2, verifier.markNotProCalls)
        assertEquals(0, verifier.synchronizedTokens.size)
    }

    @Test
    fun refreshWhenPlayUnavailableChangesNothing() = runTest {
        gateway.lookupResult = PurchaseLookup.Unavailable
        val c = coordinator()
        c.refresh()
        assertEquals(0, verifier.synchronizedTokens.size)
        assertEquals(0, verifier.markNotProCalls)
    }

    @Test
    fun refreshReturnsWhileAnotherOperationRuns() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator()
        gateway.lookupResult = PurchaseLookup.Found("t")
        gateway.lookupGate = CompletableDeferred()
        val first = launchRefresh(c)
        c.refresh() // 進行中なので何もせず戻る
        assertEquals(1, gateway.queryPurchaseCalls)
        gateway.lookupGate!!.complete(Unit)
        first.join()
        assertEquals(1, gateway.queryPurchaseCalls)
    }

    private fun TestScope.launchRefresh(c: PurchaseCoordinator) = launch { c.refresh() }

    // ---- purchase ----

    @Test
    fun purchaseWithoutProductDoesNothing() = runTest {
        val c = coordinator()
        assertFalse(c.purchase(host))
        assertEquals(0, verifier.accountTokenCalls)
        assertTrue(gateway.purchaseAccountIds.isEmpty())
    }

    @Test
    fun purchaseSuccessTurnsProAndReportsOnce() = runTest {
        val c = coordinator()
        c.withProduct()
        gateway.purchaseResult = PurchaseOutcome.Purchased("t")
        assertTrue(c.purchase(host))
        assertEquals(1, purchaseEvents())
        assertEquals(listOf("account-1"), gateway.purchaseAccountIds)
        assertFalse(c.uiState.value.purchaseInProgress)
        assertFalse(c.uiState.value.isPurchaseSyncPending)
    }

    @Test
    fun purchaseRetriesSameTokenThenSucceeds() = runTest {
        val c = coordinator()
        c.withProduct()
        gateway.purchaseResult = PurchaseOutcome.Purchased("t")
        verifier.setResults(pending, pending, true)
        assertTrue(c.purchase(host))
        assertEquals(listOf("t", "t", "t"), verifier.synchronizedTokens)
        assertEquals(listOf(2_000L, 5_000L), pauses)
    }

    @Test
    fun purchaseStaysPendingAfterAllRetries() = runTest {
        val c = coordinator()
        c.withProduct()
        gateway.purchaseResult = PurchaseOutcome.Purchased("t")
        verifier.setResults(pending)
        assertFalse(c.purchase(host))
        assertEquals(4, verifier.synchronizedTokens.size)
        assertEquals(listOf(2_000L, 5_000L, 10_000L), pauses)
        assertTrue(c.uiState.value.isPurchaseSyncPending)
        assertTrue(c.uiState.value.lastActionErrorMessage!!.startsWith(BillingMessages.PENDING_SYNC))
        assertEquals(0, purchaseEvents())
    }

    @Test
    fun purchaseServerSaysNotPro() = runTest {
        val c = coordinator()
        c.withProduct()
        gateway.purchaseResult = PurchaseOutcome.Purchased("t")
        verifier.setResults(false)
        assertFalse(c.purchase(host))
        assertTrue(c.uiState.value.isPurchaseSyncPending)
        assertEquals(BillingMessages.PENDING_SYNC, c.uiState.value.lastActionErrorMessage)
        assertEquals(0, purchaseEvents())
    }

    @Test
    fun purchaseCanceledShowsNothing() = runTest {
        val c = coordinator()
        c.withProduct()
        gateway.purchaseResult = PurchaseOutcome.Canceled
        assertFalse(c.purchase(host))
        assertNull(c.uiState.value.lastActionErrorMessage)
    }

    @Test
    fun purchaseAwaitingApproval() = runTest {
        val c = coordinator()
        c.withProduct()
        gateway.purchaseResult = PurchaseOutcome.Pending
        assertFalse(c.purchase(host))
        assertEquals(BillingMessages.PURCHASE_AWAITING, c.uiState.value.lastActionErrorMessage)
        assertEquals(0, verifier.synchronizedTokens.size)
    }

    @Test
    fun purchaseFailedOutcome() = runTest {
        val c = coordinator()
        c.withProduct()
        gateway.purchaseResult = PurchaseOutcome.Failed
        assertFalse(c.purchase(host))
        assertEquals(BillingMessages.PURCHASE_FAILED, c.uiState.value.lastActionErrorMessage)
    }

    @Test
    fun purchaseFailsWhenSessionCannotBeCreated() = runTest {
        val c = coordinator()
        c.withProduct()
        verifier.accountTokenResult = pending
        assertFalse(c.purchase(host))
        assertEquals(BillingMessages.PURCHASE_FAILED, c.uiState.value.lastActionErrorMessage)
        assertTrue(gateway.purchaseAccountIds.isEmpty())
        assertFalse(c.uiState.value.purchaseInProgress)
    }

    @Test
    fun alreadyOwnedRunsRestore() = runTest {
        val c = coordinator()
        c.withProduct()
        gateway.purchaseResult = PurchaseOutcome.AlreadyOwned
        gateway.lookupResult = PurchaseLookup.Found("t")
        assertTrue(c.purchase(host))
        assertEquals(BillingMessages.RESTORED, c.uiState.value.restoreStatusMessage)
    }

    @Test
    fun purchaseOutcomeToStringHidesToken() {
        assertFalse(PurchaseOutcome.Purchased("secret-token").toString().contains("secret-token"))
    }

    // ---- restore ----

    @Test
    fun restoreNotFound() = runTest {
        val c = coordinator()
        gateway.lookupResult = PurchaseLookup.None
        assertFalse(c.restore())
        assertEquals(BillingMessages.RESTORE_NOT_FOUND, c.uiState.value.restoreStatusMessage)
        assertEquals(0, verifier.synchronizedTokens.size)
        assertFalse(c.uiState.value.restoreInProgress)
    }

    @Test
    fun restorePlayUnavailable() = runTest {
        val c = coordinator()
        gateway.lookupResult = PurchaseLookup.Unavailable
        assertFalse(c.restore())
        assertEquals(BillingMessages.RESTORE_FAILED, c.uiState.value.lastActionErrorMessage)
        assertEquals(0, verifier.markNotProCalls)
    }

    @Test
    fun restoreServerOutageKeepsPending() = runTest {
        val c = coordinator()
        gateway.lookupResult = PurchaseLookup.Found("t")
        verifier.setResults(pending)
        assertFalse(c.restore())
        assertTrue(c.uiState.value.isPurchaseSyncPending)
        assertNotNull(c.uiState.value.lastActionErrorMessage)
    }

    @Test
    fun restoreExpired() = runTest {
        val c = coordinator()
        gateway.lookupResult = PurchaseLookup.Found("t")
        verifier.setResults(false)
        assertFalse(c.restore())
        assertEquals(BillingMessages.RESTORE_NOT_ACTIVE, c.uiState.value.restoreStatusMessage)
        assertFalse(c.uiState.value.isPurchaseSyncPending)
    }

    @Test
    fun restoreActive() = runTest {
        val c = coordinator()
        gateway.lookupResult = PurchaseLookup.Found("t")
        assertTrue(c.restore())
        assertEquals(BillingMessages.RESTORED, c.uiState.value.restoreStatusMessage)
    }

    @Test
    fun restoreIsNotReentrant() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator()
        gateway.lookupResult = PurchaseLookup.None
        gateway.lookupGate = CompletableDeferred()
        val first = launch { c.restore() }
        assertTrue(c.uiState.value.restoreInProgress)
        assertFalse(c.restore())
        assertEquals(1, gateway.queryPurchaseCalls)
        gateway.lookupGate!!.complete(Unit)
        first.join()
        assertEquals(1, gateway.queryPurchaseCalls)
        assertFalse(c.uiState.value.restoreInProgress)
    }

    @Test
    fun restoreWaitsForRunningRefresh() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator()
        gateway.lookupResult = PurchaseLookup.None
        gateway.lookupGate = CompletableDeferred()
        val refreshJob = launch { c.refresh() }
        val restoreJob = launch { c.restore() }
        assertEquals(1, gateway.queryPurchaseCalls) // restore は refresh の完了待ち
        gateway.lookupGate!!.complete(Unit)
        refreshJob.join()
        restoreJob.join()
        assertEquals(2, gateway.queryPurchaseCalls)
    }

    // ---- 資格の保存で鍵の作り直しを許す経路(利用者の操作だけ) ----

    @Test
    fun purchaseAndRestoreVerifyAsUserInitiatedButUpdateAndRefreshDoNot() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator(backgroundScope)
        c.withProduct()
        gateway.purchaseResult = PurchaseOutcome.Purchased("p")
        c.purchase(host)
        assertEquals(listOf(true), verifier.synchronizeUserInitiated)
        gateway.lookupResult = PurchaseLookup.Found("r")
        c.restore()
        assertEquals(listOf(true, true), verifier.synchronizeUserInitiated)
        c.start() // Play からの購入更新の通知(start の再確認も false)
        gateway.updates.emit("u")
        assertEquals("u", verifier.synchronizedTokens.last())
        assertFalse(verifier.synchronizeUserInitiated.last())
        val before = verifier.synchronizeUserInitiated.size
        gateway.lookupResult = PurchaseLookup.Found("r2") // 自動の再確認
        c.refresh()
        assertEquals(before + 1, verifier.synchronizeUserInitiated.size)
        assertFalse(verifier.synchronizeUserInitiated.last())
    }

    // ---- 通知・商品 ----

    @Test
    fun purchaseUpdateIsVerifiedWithoutAnalytics() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator(backgroundScope)
        gateway.lookupResult = PurchaseLookup.None
        c.start()
        gateway.updates.emit("t2")
        assertTrue("t2" in verifier.synchronizedTokens)
        assertEquals(0, purchaseEvents())
        assertFalse(c.uiState.value.isPurchaseSyncPending)
    }

    @Test
    fun startRefreshesThenLoadsProduct() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator(backgroundScope)
        gateway.productResult = ProductLoad.Loaded(product)
        c.start()
        assertEquals(product, c.uiState.value.product)
        assertEquals(1, gateway.queryPurchaseCalls)
        c.start() // 2回目は何もしない
        assertEquals(1, gateway.loadProductCalls)
    }

    @Test
    fun loadProductStates() = runTest {
        val c = coordinator()
        gateway.productResult = ProductLoad.Loaded(product)
        c.loadProduct()
        assertEquals(product, c.uiState.value.product)
        gateway.productResult = ProductLoad.Failed
        c.loadProduct()
        assertNull(c.uiState.value.product)
        assertFalse(c.uiState.value.isLoadingProduct)
    }

    @Test
    fun clearActionErrorClearsMessages() = runTest {
        val c = coordinator()
        gateway.lookupResult = PurchaseLookup.Unavailable
        c.restore()
        c.clearActionError()
        assertNull(c.uiState.value.lastActionErrorMessage)
    }

    // ---- 追加(レビュー指摘) ----

    @Test
    fun purchaseIsNotReentrant() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator()
        c.withProduct()
        gateway.purchaseResult = PurchaseOutcome.Canceled
        gateway.purchaseGate = CompletableDeferred()
        val first = launch { c.purchase(host) }
        assertTrue(c.uiState.value.purchaseInProgress)
        assertFalse(c.purchase(host))
        gateway.purchaseGate!!.complete(Unit)
        first.join()
        assertEquals(1, gateway.purchaseAccountIds.size)
        assertEquals(1, verifier.accountTokenCalls)
    }

    @Test
    fun purchaseWaitsForRunningRefresh() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator()
        c.withProduct()
        gateway.lookupResult = PurchaseLookup.None
        gateway.lookupGate = CompletableDeferred()
        gateway.purchaseResult = PurchaseOutcome.Canceled
        val refreshJob = launch { c.refresh() }
        val purchaseJob = launch { c.purchase(host) }
        assertTrue(gateway.purchaseAccountIds.isEmpty()) // refresh の完了待ち
        gateway.lookupGate!!.complete(Unit)
        refreshJob.join()
        purchaseJob.join()
        assertEquals(1, gateway.purchaseAccountIds.size)
    }

    @Test
    fun unexpectedErrorInUpdateDoesNotStopLaterUpdates() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator(backgroundScope)
        gateway.lookupResult = PurchaseLookup.None
        c.start()
        verifier.setResults(IllegalStateException("x"), true)
        gateway.updates.emit("t1")
        gateway.updates.emit("t2")
        assertEquals(listOf("t1", "t2"), verifier.synchronizedTokens)
        assertFalse(c.uiState.value.isPurchaseSyncPending)
    }

    @Test
    fun unexpectedErrorInStartRefreshStillLoadsProduct() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator(backgroundScope)
        gateway.lookupError = IllegalStateException("x")
        gateway.productResult = ProductLoad.Loaded(product)
        c.start()
        assertEquals(product, c.uiState.value.product)
    }

    @Test
    fun unexpectedErrorInPurchaseShowsFailure() = runTest {
        val c = coordinator()
        c.withProduct()
        gateway.purchaseError = IllegalStateException("x")
        assertFalse(c.purchase(host))
        assertEquals(BillingMessages.PURCHASE_FAILED, c.uiState.value.lastActionErrorMessage)
        assertFalse(c.uiState.value.purchaseInProgress)
    }

    @Test
    fun unexpectedErrorInRestoreShowsFailure() = runTest {
        val c = coordinator()
        gateway.lookupError = IllegalStateException("x")
        assertFalse(c.restore())
        assertEquals(BillingMessages.RESTORE_FAILED, c.uiState.value.lastActionErrorMessage)
        assertFalse(c.uiState.value.restoreInProgress)
    }

    // ---- 全体レビューの修正: 前面復帰の確認の間引き / 最初の確認の完了 ----

    @Test
    fun foregroundRefreshSkipsVerifyWithin15Minutes() = runTest {
        gateway.lookupResult = PurchaseLookup.Found("t")
        val c = coordinator()
        c.refresh()
        assertEquals(1, verifier.synchronizedTokens.size)
        clock = 15 * 60_000L - 1_000L // 14分59秒後
        c.refresh()
        assertEquals("15分未満は省く", 1, verifier.synchronizedTokens.size)
        assertFalse(c.uiState.value.isPurchaseSyncPending)
        clock = 15 * 60_000L
        c.refresh()
        assertEquals("15分で確認する", 2, verifier.synchronizedTokens.size)
    }

    @Test
    fun foregroundRefreshVerifiesWhenTokenChanged() = runTest {
        gateway.lookupResult = PurchaseLookup.Found("t1")
        val c = coordinator()
        c.refresh()
        gateway.lookupResult = PurchaseLookup.Found("t2")
        clock = 1_000L
        c.refresh()
        assertEquals(listOf("t1", "t2"), verifier.synchronizedTokens)
    }

    @Test
    fun foregroundRefreshVerifiesAfterNotPro() = runTest {
        // 購入なし / 確認待ちだけ のあとは、同じ購入が見つかっても確認する。
        for (notFound in listOf(PurchaseLookup.None, PurchaseLookup.PendingOnly)) {
            verifier.synchronizedTokens.clear()
            gateway.lookupResult = PurchaseLookup.Found("t")
            val c = coordinator()
            c.refresh()
            gateway.lookupResult = notFound
            c.refresh()
            gateway.lookupResult = PurchaseLookup.Found("t")
            c.refresh()
            assertEquals(listOf("t", "t"), verifier.synchronizedTokens)
        }
    }

    @Test
    fun foregroundRefreshVerifiesAfterFailedVerify() = runTest {
        gateway.lookupResult = PurchaseLookup.Found("t")
        val c = coordinator()
        c.refresh()
        // 別の購入の確認が失敗した(15分以内)。覚えた内容は捨てられ、元の購入でも確認する。
        gateway.lookupResult = PurchaseLookup.Found("t2")
        verifier.setResults(pending)
        c.refresh()
        val afterFail = verifier.synchronizedTokens.size
        verifier.setResults(true)
        gateway.lookupResult = PurchaseLookup.Found("t")
        c.refresh()
        assertEquals(afterFail + 1, verifier.synchronizedTokens.size)
    }

    @Test
    fun foregroundRefreshVerifiesAfterProFalseReply() = runTest {
        gateway.lookupResult = PurchaseLookup.Found("t")
        verifier.setResults(false)
        val c = coordinator()
        c.refresh()
        c.refresh()
        assertEquals(listOf("t", "t"), verifier.synchronizedTokens)
    }

    @Test
    fun foregroundRefreshVerifiesWhenVerifierNoLongerPro() = runTest {
        gateway.lookupResult = PurchaseLookup.Found("t")
        val c = coordinator()
        c.refresh()
        verifier.isPro = false // 別の経路(401 の末など)で Pro でなくなった
        c.refresh()
        assertEquals(2, verifier.synchronizedTokens.size)
    }

    @Test
    fun purchaseAndRestoreAlwaysVerify() = runTest(UnconfinedTestDispatcher()) {
        val c = coordinator(backgroundScope)
        c.withProduct()
        gateway.lookupResult = PurchaseLookup.Found("t")
        c.refresh()
        assertEquals(1, verifier.synchronizedTokens.size)
        clock = 1_000L
        gateway.purchaseResult = PurchaseOutcome.Purchased("t")
        assertTrue(c.purchase(host))
        assertEquals(2, verifier.synchronizedTokens.size)
        clock = 2_000L
        assertTrue(c.restore())
        assertEquals(3, verifier.synchronizedTokens.size)
        c.start()
        clock = 3_000L
        gateway.updates.emit("t")
        assertEquals("購入の通知も省かない", 4, verifier.synchronizedTokens.size)
        // 購入・復元・通知の成功も「最後に確認した時刻」を更新する: その直後の前面復帰は省く。
        val before = verifier.synchronizedTokens.size
        c.refresh()
        assertEquals(before, verifier.synchronizedTokens.size)
    }

    @Test
    fun initialCheckDoneAfterFirstRefresh() = runTest(UnconfinedTestDispatcher()) {
        // 成功
        gateway.lookupResult = PurchaseLookup.Found("t")
        val ok = coordinator(backgroundScope)
        assertFalse(ok.initialCheckDone.value)
        ok.start()
        assertTrue(ok.initialCheckDone.value)

        // Play に問い合わせられない
        gateway.lookupResult = PurchaseLookup.Unavailable
        val unavailable = coordinator(backgroundScope)
        unavailable.start()
        assertTrue(unavailable.initialCheckDone.value)

        // 例外
        gateway.lookupError = IllegalStateException("x")
        val broken = coordinator(backgroundScope)
        broken.start()
        assertTrue(broken.initialCheckDone.value)
    }

    @Test
    fun initialCheckDoneAfterTimeout() = runTest {
        gateway.lookupGate = CompletableDeferred() // 確認が終わらない
        val c = coordinator(backgroundScope)
        c.start()
        runCurrent()
        assertFalse(c.initialCheckDone.value)
        advanceTimeBy(2_999)
        runCurrent()
        assertFalse(c.initialCheckDone.value)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(c.initialCheckDone.value)
        // 後から確認が終わっても戻らない。
        gateway.lookupGate!!.complete(Unit)
        runCurrent()
        assertTrue(c.initialCheckDone.value)
    }

    @Test
    fun initialCheckStaysFalseWhileForegroundRefreshHoldsGate() = runTest(UnconfinedTestDispatcher()) {
        gateway.lookupResult = PurchaseLookup.None
        gateway.lookupGate = CompletableDeferred()
        val c = coordinator(backgroundScope)
        c.onForeground() // gate を取ったまま Play の問い合わせで止まる
        c.start() // start の refresh は gate を取れず即戻る
        assertFalse(c.initialCheckDone.value)
        gateway.lookupGate!!.complete(Unit)
        assertTrue(c.initialCheckDone.value)
    }

    @Test
    fun initialCheckDoneByTimeoutFromFirstForeground() = runTest {
        gateway.lookupGate = CompletableDeferred()
        val c = coordinator(backgroundScope)
        c.onForeground()
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        c.start() // 後から start しても起点は最初の onForeground
        runCurrent()
        advanceTimeBy(999)
        runCurrent()
        assertFalse(c.initialCheckDone.value)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(c.initialCheckDone.value)
    }
}
