package jp.sellira.sellerlens.billing

import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.Purchase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfferSelectionTest {
    private fun paid(price: String = "¥1,980", period: String = "P1M") = PhaseSnapshot(price, 1_980_000_000, period)

    private fun free(period: String = "P1W") = PhaseSnapshot("¥0", 0, period)

    @Test
    fun prefersOfferWithFreePhase() {
        val base = OfferSnapshot("base-token", null, listOf(paid()))
        val trial = OfferSnapshot("trial-token", "trial-offer", listOf(free(), paid()))
        val selected = selectOffer(listOf(base, trial))
        assertEquals(SelectedOffer("trial-token", "¥1,980", "P1M", "P1W"), selected)
    }

    @Test
    fun fallsBackToBasePlan() {
        val base = OfferSnapshot("base-token", null, listOf(paid()))
        assertEquals(SelectedOffer("base-token", "¥1,980", "P1M", null), selectOffer(listOf(base)))

        val discount = OfferSnapshot("discount-token", "discount", listOf(paid("¥980", "P1M"), paid()))
        assertEquals(SelectedOffer("base-token", "¥1,980", "P1M", null), selectOffer(listOf(discount, base)))
    }

    @Test
    fun fallsBackToFirstWhenNoBasePlan() {
        val a = OfferSnapshot("a", "offer-a", listOf(paid()))
        val b = OfferSnapshot("b", "offer-b", listOf(paid("¥1,500", "P1M")))
        assertEquals("a", selectOffer(listOf(a, b))?.offerToken)
    }

    @Test
    fun emptyOffersIsNull() {
        assertNull(selectOffer(emptyList()))
    }

    @Test
    fun offerWithoutPaidPhaseIsIgnored() {
        val freeOnly = OfferSnapshot("free-only", "x", listOf(free()))
        assertNull(selectOffer(listOf(freeOnly)))
        val base = OfferSnapshot("base", null, listOf(paid()))
        assertEquals("base", selectOffer(listOf(freeOnly, base))?.offerToken)
    }

    @Test
    fun priceComesFromLastPaidPhase() {
        val offer = OfferSnapshot("t", "o", listOf(free("P1W"), paid("¥980", "P1M"), paid("¥1,980", "P1M")))
        val selected = selectOffer(listOf(offer))!!
        assertEquals("¥1,980", selected.formattedPrice)
        assertEquals("P1W", selected.trialPeriodIso)
    }

    @Test
    fun billingResponseMapping() {
        // BillingResponseCode: OK=0, USER_CANCELED=1, ITEM_ALREADY_OWNED=7
        assertEquals(PurchaseOutcome.Canceled, outcomeForLaunchFailure(1))
        assertEquals(PurchaseOutcome.AlreadyOwned, outcomeForLaunchFailure(7))
        assertEquals(PurchaseOutcome.Failed, outcomeForLaunchFailure(3))
        assertEquals(PurchaseOutcome.Failed, outcomeForLaunchFailure(6))
    }

    @Test
    fun purchaseResultMapping() {
        val purchased = listOf(PurchaseSnapshot(listOf(PRO_PRODUCT_ID), PURCHASE_STATE_PURCHASED, "tok"))
        assertEquals(PurchaseOutcome.Purchased("tok"), outcomeForPurchasesUpdated(0, purchased, PRO_PRODUCT_ID))
        val pending = listOf(PurchaseSnapshot(listOf(PRO_PRODUCT_ID), PURCHASE_STATE_PENDING, "tok"))
        assertEquals(PurchaseOutcome.Pending, outcomeForPurchasesUpdated(0, pending, PRO_PRODUCT_ID))
        assertEquals(PurchaseOutcome.Failed, outcomeForPurchasesUpdated(0, null, PRO_PRODUCT_ID))
        assertEquals(PurchaseOutcome.Failed, outcomeForPurchasesUpdated(0, emptyList(), PRO_PRODUCT_ID))
        assertEquals(PurchaseOutcome.Canceled, outcomeForPurchasesUpdated(1, null, PRO_PRODUCT_ID))
        assertEquals(PurchaseOutcome.AlreadyOwned, outcomeForPurchasesUpdated(7, null, PRO_PRODUCT_ID))
        assertEquals(PurchaseOutcome.Failed, outcomeForPurchasesUpdated(5, null, PRO_PRODUCT_ID))
        val other = listOf(PurchaseSnapshot(listOf("other"), PURCHASE_STATE_PURCHASED, "tok"))
        assertEquals(PurchaseOutcome.Failed, outcomeForPurchasesUpdated(0, other, PRO_PRODUCT_ID))
    }

    @Test
    fun purchaseLookupMapping() {
        fun snap(state: Int, id: String = PRO_PRODUCT_ID, token: String = "t$state") =
            PurchaseSnapshot(listOf(id), state, token)
        assertEquals(PurchaseLookup.None, lookupFromPurchases(emptyList(), PRO_PRODUCT_ID))
        assertEquals(PurchaseLookup.None, lookupFromPurchases(listOf(snap(PURCHASE_STATE_PURCHASED, "other")), PRO_PRODUCT_ID))
        assertEquals(PurchaseLookup.None, lookupFromPurchases(listOf(snap(0)), PRO_PRODUCT_ID)) // UNSPECIFIED
        assertEquals(PurchaseLookup.PendingOnly, lookupFromPurchases(listOf(snap(PURCHASE_STATE_PENDING)), PRO_PRODUCT_ID))
        assertEquals(PurchaseLookup.Found("t1"), lookupFromPurchases(listOf(snap(PURCHASE_STATE_PENDING), snap(PURCHASE_STATE_PURCHASED)), PRO_PRODUCT_ID))
    }

    @Test
    fun purchaseUpdatesTokensOnlyForPurchasedProduct() {
        val list = listOf(
            PurchaseSnapshot(listOf(PRO_PRODUCT_ID), PURCHASE_STATE_PENDING, "p"),
            PurchaseSnapshot(listOf("other"), PURCHASE_STATE_PURCHASED, "o"),
            PurchaseSnapshot(listOf(PRO_PRODUCT_ID), PURCHASE_STATE_PURCHASED, "ok"),
        )
        assertEquals(listOf("ok"), purchasedTokens(list, PRO_PRODUCT_ID))
        assertEquals(emptyList<String>(), purchasedTokens(null, PRO_PRODUCT_ID))
    }

    @Test
    fun constantsMatchSdk() {
        assertEquals(BillingResponseCode.OK, RESPONSE_OK)
        assertEquals(BillingResponseCode.USER_CANCELED, RESPONSE_USER_CANCELED)
        assertEquals(BillingResponseCode.ITEM_ALREADY_OWNED, RESPONSE_ITEM_ALREADY_OWNED)
        assertEquals(Purchase.PurchaseState.PURCHASED, PURCHASE_STATE_PURCHASED)
        assertEquals(Purchase.PurchaseState.PENDING, PURCHASE_STATE_PENDING)
    }
}
