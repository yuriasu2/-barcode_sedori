package jp.sellira.sellerlens.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPolicyTest {
    @Test
    fun 検索が無制限になる条件() {
        assertFalse(SearchPolicy.isSearchUnlimited(isPro = false, spApiLinkUsable = false))
        assertTrue(SearchPolicy.isSearchUnlimited(true, false))
        assertTrue(SearchPolicy.isSearchUnlimited(false, true))
    }

    @Test
    fun 共有Keepaトークンを使う条件() {
        assertTrue(SearchPolicy.consumesSharedKeepaToken(isPro = false, spApiLinkUsable = false, keepaKeyUsable = false))
        assertTrue(SearchPolicy.consumesSharedKeepaToken(false, false, true)) // 非Pro の自前キーは効かない
        assertTrue(SearchPolicy.consumesSharedKeepaToken(true, false, false))
        assertFalse(SearchPolicy.consumesSharedKeepaToken(true, false, true))
        assertFalse(SearchPolicy.consumesSharedKeepaToken(false, true, false))
    }

    @Test
    fun クールダウン秒数() {
        assertEquals(7.0, SearchPolicy.cooldownSeconds(true), 0.0)
        assertEquals(1.0, SearchPolicy.cooldownSeconds(false), 0.0)
    }

    @Test
    fun 混雑カードの案内() {
        assertEquals(BusyGuidance.AMAZON_LINK, SearchPolicy.busyGuidance(false, false, false))
        assertEquals(BusyGuidance.AMAZON_LINK, SearchPolicy.busyGuidance(true, false, true))
        assertEquals(BusyGuidance.KEEPA_KEY, SearchPolicy.busyGuidance(true, true, false))
        assertEquals(BusyGuidance.NONE, SearchPolicy.busyGuidance(true, true, true))
        assertEquals(BusyGuidance.NONE, SearchPolicy.busyGuidance(false, true, false))
        assertEquals(BusyGuidance.NONE, SearchPolicy.busyGuidance(false, true, true))
    }
}
