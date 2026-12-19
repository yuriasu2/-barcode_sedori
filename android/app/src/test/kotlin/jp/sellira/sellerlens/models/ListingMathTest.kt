package jp.sellira.sellerlens.models

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class ListingMathTest {
    private val landed = LandedPrices(1600, 700)
    private val plain = LandedPrices(1500, 600)
    private val good = ListingConditionType.USED_GOOD
    private val new = ListingConditionType.NEW_NEW

    private fun fill(
        offers: OffersResult? = null,
        condition: ListingConditionType = new,
        shipping: Int = 0,
        subtract: Boolean = false,
        l: LandedPrices? = landed,
        p: LandedPrices? = plain,
    ) = ListingMath.autoFillListingPrice(offers, condition, shipping, subtract, l, p)

    @Test fun autoFillUsesLandedWhenNoOffers() {
        assertEquals(1600, fill())
        assertEquals(700, fill(condition = good))
    }

    @Test fun autoFillFallsBackToPlain() {
        assertEquals(600, fill(condition = good, l = LandedPrices(null, null)))
        assertEquals(1500, fill(l = null))
    }

    @Test fun autoFillReturnsNullWithoutAnyPrice() {
        assertNull(fill(l = null, p = null))
    }

    @Test fun autoFillSubtractsShipping() {
        assertEquals(400, fill(condition = good, shipping = 300, subtract = true))
        assertEquals(1, fill(condition = good, shipping = 900, subtract = true))
        assertEquals(700, fill(condition = good, shipping = 0, subtract = true))
    }

    @Test fun autoFillPrefersOffersBucketMinimum() {
        val offers = OffersResult(
            new = listOf(Offer(landed = 1200)),
            used = listOf(Offer(landed = 900), Offer(landed = 650), Offer(landed = null)),
        )
        for (c in listOf(
            ListingConditionType.USED_LIKE_NEW, ListingConditionType.USED_VERY_GOOD,
            ListingConditionType.USED_GOOD, ListingConditionType.USED_ACCEPTABLE,
        )) assertEquals(650, fill(offers = offers, condition = c))
        assertEquals(1200, fill(offers = offers, condition = new))
    }

    private fun offer(landed: Int) = Offer(landed = landed)

    @Test fun autoFillFallsBackToNewWhenNoUsed() {
        val newOnly = OffersResult(new = listOf(offer(2000), offer(1800)), used = emptyList())
        assertEquals(1800, fill(offers = newOnly, condition = good, l = null, p = null))
        assertEquals(1600, fill(condition = good, l = LandedPrices(1600, null), p = null))
        assertEquals(
            1800,
            fill(offers = OffersResult(new = listOf(offer(1800))), condition = good, l = null, p = LandedPrices(1500, null)),
        )
        assertEquals(1500, fill(condition = good, l = null, p = LandedPrices(1500, null)))
    }

    @Test fun autoFillKeepsUsedWhenUsedExists() {
        val withUsed = OffersResult(new = listOf(offer(1800)), used = listOf(offer(900), offer(1000)))
        assertEquals(900, fill(offers = withUsed, condition = good))
    }

    @Test fun autoFillNewConditionDoesNotFallToUsed() {
        assertNull(fill(offers = OffersResult(used = listOf(offer(900))), condition = new, l = null, p = null))
    }

    @Test fun autoFillNullWhenNeitherUsedNorNew() {
        assertNull(fill(condition = good, l = LandedPrices(null, null), p = LandedPrices(null, null)))
    }

    @Test fun autoFillSubtractsShippingFromNewFallback() {
        val newOnly = OffersResult(new = listOf(offer(2000), offer(1800)), used = emptyList())
        assertEquals(1500, fill(offers = newOnly, condition = good, shipping = 300, subtract = true, l = null, p = null))
        assertEquals(1, fill(offers = newOnly, condition = good, shipping = 5000, subtract = true, l = null, p = null))
    }

    @Test fun estimateFeesDefaults() {
        val e = ListingMath.estimateFees(1000, 0, null)
        assertEquals(150, e.referral); assertEquals(80, e.closing); assertEquals(23, e.tax); assertEquals(253, e.total)
    }

    @Test fun estimateFeesWithCategoryRate() {
        val a = ListingMath.estimateFees(2000, 0, FeeInfo(10.0, false))
        assertEquals(listOf(200, 0, 20, 220), listOf(a.referral, a.closing, a.tax, a.total))
        val b = ListingMath.estimateFees(2000, 0, FeeInfo(15.0, true))
        assertEquals(80, b.closing); assertEquals(418, b.total)
        val c = ListingMath.estimateFees(2000, 100, FeeInfo(8.0, null))
        assertEquals(168, c.referral); assertEquals(80, c.closing)
        val d = ListingMath.estimateFees(1000, 0, FeeInfo(null, false))
        assertEquals(150, d.referral); assertEquals(0, d.closing)
    }

    @Test fun estimateBreakdownLabels() {
        fun labels(price: Int, info: FeeInfo?): List<String> {
            val info2 = info
            return ListingMath.estimateBreakdown(ListingMath.estimateFees(price, 0, info2), info2).map { it.label }
        }
        assertEquals(listOf("販売手数料(10%)", "消費税"), labels(2000, FeeInfo(10.0, false)))
        assertEquals(listOf("販売手数料(8.5%)", "カテゴリ成約料", "消費税"), labels(2000, FeeInfo(8.5, true)))
        assertEquals(listOf("販売手数料", "カテゴリ成約料", "消費税"), labels(2000, null))
        val types = ListingMath.estimateBreakdown(ListingMath.estimateFees(2000, 0, null), null).map { it.type }
        assertEquals(listOf("referral", "closing", "tax"), types)
    }

    @Test fun grossProfitMultipliesByQuantity() {
        assertEquals(3141, ListingMath.grossProfit(2000, 300, 800, 253, 200, 3))
        assertNull(ListingMath.grossProfit(null, 300, 800, 253, 200, 3))
        assertNull(ListingMath.grossProfit(2000, 300, null, 253, 200, 3))
        assertNull(ListingMath.grossProfit(2000, 300, 800, null, 200, 3))
        assertEquals(1000 - 800 - 253, ListingMath.grossProfit(1000, null, 800, 253, null, 1))
    }

    @Test fun grossProfitIsNullWhenItDoesNotFitInInt() {
        assertNull(ListingMath.grossProfit(999_999_999, 0, 1, 1, 0, 99))
        assertEquals(-2_000_000_000 + 0, ListingMath.grossProfit(0, 0, 2_000_000_000, 0, 0, 1))
        assertEquals(3141, ListingMath.grossProfit(2000, 300, 800, 253, 200, 3))
    }
}
