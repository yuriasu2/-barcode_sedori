package jp.sellira.sellerlens.billing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PurchaseUiStateTest {
    private val product = ProProduct("¥1,980", "P1M", null)

    @Test
    fun canStartPurchase() {
        val ok = PurchaseCoordinator.UiState(product = product)
        assertTrue(ok.canStartPurchase)
        assertFalse(ok.copy(product = null).canStartPurchase)
        assertFalse(ok.copy(purchaseInProgress = true).canStartPurchase)
        assertFalse(ok.copy(restoreInProgress = true).canStartPurchase)
        assertFalse(ok.copy(isPurchaseSyncPending = true).canStartPurchase)
    }
}
