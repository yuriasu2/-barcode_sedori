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

    private fun TestScope.coordinator(scope: kotlinx.coroutines.CoroutineScope = this) = PurchaseCoordinator(
        verifier, gateway, Analytics(sink), scope, isDebug = false,
        pause = { pauses += it },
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
}
