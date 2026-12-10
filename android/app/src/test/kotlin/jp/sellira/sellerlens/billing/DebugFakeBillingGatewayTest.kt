package jp.sellira.sellerlens.billing

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DebugFakeBillingGatewayTest {
    private val host = PurchaseHost { error("偽の課金は Activity を使わない") }

    private suspend fun DebugFakeBillingGateway.loaded(): ProProduct =
        (loadProduct() as ProductLoad.Loaded).product

    @Test
    fun trialMode() = runTest {
        val gateway = DebugFakeBillingGateway(FakeBillingMode.TRIAL)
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
        val gateway = DebugFakeBillingGateway(FakeBillingMode.NO_TRIAL)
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
        val gateway = DebugFakeBillingGateway(FakeBillingMode.UNAVAILABLE)
        assertEquals(ProductLoad.Failed, gateway.loadProduct())
        assertEquals(PurchaseLookup.Unavailable, gateway.queryPurchase())
        val product = ProProduct("¥1,980", "P1M", null)
        assertEquals(PurchaseOutcome.Failed, gateway.purchase(host, product, "acct"))
    }

    @Test
    fun pendingMode() = runTest {
        val gateway = DebugFakeBillingGateway(FakeBillingMode.PENDING)
        val product = gateway.loaded()
        assertEquals("P1W", product.trialPeriodIso)
        assertEquals(PurchaseOutcome.Pending, gateway.purchase(host, product, "acct"))
        assertEquals(PurchaseLookup.PendingOnly, gateway.queryPurchase())
    }

    @Test
    fun cancelMode() = runTest {
        val gateway = DebugFakeBillingGateway(FakeBillingMode.CANCEL)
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
}
