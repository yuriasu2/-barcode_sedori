package jp.sellira.sellerlens.billing

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DebugFakeBillingGatewayTest {
    private companion object {
        const val LOCAL = "http://10.0.2.2:8787"
        const val PRODUCTION = "https://api.sellira.jp"
    }

    private val host = PurchaseHost { error("偽の課金は Activity を使わない") }

    private suspend fun DebugFakeBillingGateway.loaded(): ProProduct =
        (loadProduct() as ProductLoad.Loaded).product

    @Test
    fun trialMode() = runTest {
        val gateway = DebugFakeBillingGateway({ LOCAL }, FakeBillingMode.TRIAL)
        val product = gateway.loaded()
        assertEquals("¥1,980", product.formattedPrice)
        assertEquals("P1M", product.billingPeriodIso)
        assertEquals("P1W", product.trialPeriodIso)
        assertEquals(PurchaseLookup.None, gateway.queryPurchase())
        assertEquals(PurchaseOutcome.Purchased("fake-token-1"), gateway.purchase(host, product, "acct"))
        assertEquals(PurchaseLookup.Found("fake-token-1"), gateway.queryPurchase())
    }

    @Test
    fun noTrialMode() = runTest {
        val gateway = DebugFakeBillingGateway({ LOCAL }, FakeBillingMode.NO_TRIAL)
        val product = gateway.loaded()
        assertEquals("¥1,980", product.formattedPrice)
        assertEquals("P1M", product.billingPeriodIso)
        assertNull(product.trialPeriodIso)
        assertEquals(PurchaseLookup.None, gateway.queryPurchase())
        assertEquals(PurchaseOutcome.Purchased("fake-token-1"), gateway.purchase(host, product, "acct"))
        assertEquals(PurchaseLookup.Found("fake-token-1"), gateway.queryPurchase())
    }

    @Test
    fun unavailableMode() = runTest {
        val gateway = DebugFakeBillingGateway({ LOCAL }, FakeBillingMode.UNAVAILABLE)
        assertEquals(ProductLoad.Failed, gateway.loadProduct())
        assertEquals(PurchaseLookup.Unavailable, gateway.queryPurchase())
        val product = ProProduct("¥1,980", "P1M", null)
        assertEquals(PurchaseOutcome.Failed, gateway.purchase(host, product, "acct"))
    }

    @Test
    fun pendingMode() = runTest {
        val gateway = DebugFakeBillingGateway({ LOCAL }, FakeBillingMode.PENDING)
        val product = gateway.loaded()
        assertEquals("P1W", product.trialPeriodIso)
        assertEquals(PurchaseOutcome.Pending, gateway.purchase(host, product, "acct"))
        assertEquals(PurchaseLookup.PendingOnly, gateway.queryPurchase())
    }

    @Test
    fun cancelMode() = runTest {
        val gateway = DebugFakeBillingGateway({ LOCAL }, FakeBillingMode.CANCEL)
        val product = gateway.loaded()
        assertEquals("P1W", product.trialPeriodIso)
        assertEquals(PurchaseOutcome.Canceled, gateway.purchase(host, product, "acct"))
        assertEquals(PurchaseLookup.None, gateway.queryPurchase())
    }

    @Test
    fun fakeModeParsing() {
        assertEquals(FakeBillingMode.TRIAL, FakeBillingMode.fromExtra("trial"))
        assertEquals(FakeBillingMode.NO_TRIAL, FakeBillingMode.fromExtra("notrial"))
        assertEquals(FakeBillingMode.UNAVAILABLE, FakeBillingMode.fromExtra("unavailable"))
        assertEquals(FakeBillingMode.PENDING, FakeBillingMode.fromExtra("pending"))
        assertEquals(FakeBillingMode.CANCEL, FakeBillingMode.fromExtra("cancel"))
        assertNull(FakeBillingMode.fromExtra("off"))
        assertNull(FakeBillingMode.fromExtra("bogus"))
    }

    @Test
    fun storedNameParsing() {
        assertEquals(FakeBillingMode.TRIAL, FakeBillingMode.fromStored("TRIAL"))
        assertNull(FakeBillingMode.fromStored("trial2"))
        assertNull(FakeBillingMode.fromStored(null))
    }

    @Test
    fun productionServerReturnsNothingFake() = runTest {
        for (mode in FakeBillingMode.entries) {
            val gateway = DebugFakeBillingGateway({ PRODUCTION }, mode)
            assertEquals(ProductLoad.Failed, gateway.loadProduct())
            assertEquals(PurchaseLookup.Unavailable, gateway.queryPurchase())
            assertEquals(PurchaseOutcome.Failed, gateway.purchase(host, ProProduct("¥1,980", "P1M", null), "acct"))
        }
    }

    @Test
    fun switchingServerUrlAfterPurchaseHidesAndRestoresIt() = runTest {
        var url = LOCAL
        val gateway = DebugFakeBillingGateway({ url }, FakeBillingMode.TRIAL)
        val product = gateway.loaded()
        gateway.purchase(host, product, "acct")
        assertEquals(PurchaseLookup.Found("fake-token-1"), gateway.queryPurchase())
        url = PRODUCTION
        assertEquals(PurchaseLookup.Unavailable, gateway.queryPurchase())
        url = LOCAL
        assertEquals(PurchaseLookup.Found("fake-token-1"), gateway.queryPurchase())
    }

    @Test
    fun purchaseOnProductionDoesNotMarkOwned() = runTest {
        var url = LOCAL
        val gateway = DebugFakeBillingGateway({ url }, FakeBillingMode.TRIAL)
        val product = gateway.loaded()
        url = PRODUCTION
        assertEquals(PurchaseOutcome.Failed, gateway.purchase(host, product, "acct"))
        url = LOCAL
        assertEquals(PurchaseLookup.None, gateway.queryPurchase())
    }
}
