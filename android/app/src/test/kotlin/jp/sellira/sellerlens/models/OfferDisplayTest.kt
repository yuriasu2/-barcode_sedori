package jp.sellira.sellerlens.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfferDisplayTest {
    @Test
    fun conditionLabels() {
        assertEquals("新品", OfferDisplay.conditionLabel("new"))
        assertEquals("ほぼ新", OfferDisplay.conditionLabel("like_new"))
        assertEquals("非良い", OfferDisplay.conditionLabel("very_good"))
        assertEquals("良い", OfferDisplay.conditionLabel("good"))
        assertEquals("可", OfferDisplay.conditionLabel("acceptable"))
        assertEquals("中古", OfferDisplay.conditionLabel("used"))
        assertEquals("", OfferDisplay.conditionLabel(null))
        assertEquals("x", OfferDisplay.conditionLabel("x"))
    }

    @Test
    fun amazonNewGetsSuffixOthersDoNot() {
        assertEquals("新品(Ama)", OfferDisplay.panelConditionLabel(Offer(condition = "new", isAmazon = true)))
        assertEquals("新品", OfferDisplay.panelConditionLabel(Offer(condition = "new", isAmazon = false)))
        assertEquals("新品", OfferDisplay.panelConditionLabel(Offer(condition = "new")))
        assertEquals("良い", OfferDisplay.panelConditionLabel(Offer(condition = "good")))
    }

    @Test
    fun priceLabel() {
        assertEquals("-", OfferDisplay.panelPriceLabel(Offer(landed = null, shipping = 0), true))
        assertEquals("¥1200", OfferDisplay.panelPriceLabel(Offer(landed = 1200, shipping = null), true))
        assertEquals("¥1200(送257)", OfferDisplay.panelPriceLabel(Offer(landed = 1200, shipping = 257), true))
        assertEquals("¥1200(送257)", OfferDisplay.panelPriceLabel(Offer(landed = 1200, shipping = 257), false))
        assertEquals("¥1200(送無料)", OfferDisplay.panelPriceLabel(Offer(landed = 1200, shipping = 0), true))
        assertEquals("¥1200", OfferDisplay.panelPriceLabel(Offer(landed = 1200, shipping = 0), false))
        assertEquals("¥12000", OfferDisplay.panelPriceLabel(Offer(landed = 12000, shipping = null), true))
    }

    @Test
    fun sortedByLandedThenPriceNullsLastStable() {
        val a = Offer(condition = "a", landed = 500)
        val b = Offer(condition = "b", landed = 500)
        val c = Offer(condition = "c", landed = null, price = 300)
        val d = Offer(condition = "d")
        val e = Offer(condition = "e", landed = 100)
        assertEquals(listOf(e, c, a, b, d), OfferDisplay.sorted(listOf(d, a, b, c, e)))
        assertEquals(listOf(a, b), OfferDisplay.sorted(listOf(a, b)))
    }

    @Test
    fun sellerCountFallbackOrder() {
        val a = Offer()
        val b = Offer()
        assertEquals(3, OfferDisplay.sellerCount(3, listOf(a, b), 9))
        assertEquals(2, OfferDisplay.sellerCount(null, listOf(a, b), 9))
        assertEquals(9, OfferDisplay.sellerCount(null, null, 9))
        assertNull(OfferDisplay.sellerCount(null, null, null))
    }

    @Test
    fun panelTitle() {
        assertEquals("新品(出品者数3人)", OfferDisplay.panelTitle("新品", 3))
        assertEquals("中古", OfferDisplay.panelTitle("中古", null))
    }

    @Test
    fun lockedOnlyWhenOffersMissingAndAsinKnown() {
        assertTrue(OfferDisplay.isLocked(null, "B000000001"))
        assertFalse(OfferDisplay.isLocked(null, null))
        assertFalse(OfferDisplay.isLocked(OffersResult(), "B000000001"))
    }

    @Test
    fun tappableTruthTable() {
        val offers = OffersResult(source = "spapi")
        // ロック(オファー無し・ASIN あり)は常に押せる(連携画面)。
        assertTrue(OfferDisplay.isTappable(null, "B0", "keepa"))
        assertTrue(OfferDisplay.isTappable(null, "B0", null))
        // オファーあり: SP-API の結果だけ押せる(詳細)。
        assertTrue(OfferDisplay.isTappable(offers, "B0", "spapi"))
        assertFalse(OfferDisplay.isTappable(offers, "B0", "keepa"))
        assertFalse(OfferDisplay.isTappable(offers, "B0", null))
        // ASIN なし(未解決)は何も起きない。
        assertFalse(OfferDisplay.isTappable(null, null, null))
        assertFalse(OfferDisplay.isTappable(offers, null, "spapi"))
    }
}
