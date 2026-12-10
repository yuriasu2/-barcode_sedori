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

    @Test
    fun グラフ取得前の待ち時間() {
        assertEquals(5000L, SearchPolicy.graphFetchDelayMs(isPro = false, spApiLinkUsable = true, keepaKeyUsable = false))
        assertEquals(5000L, SearchPolicy.graphFetchDelayMs(false, true, true))
        assertEquals(5000L, SearchPolicy.graphFetchDelayMs(true, true, false))
        assertEquals(0L, SearchPolicy.graphFetchDelayMs(true, true, true))
        for (pro in listOf(false, true)) for (key in listOf(false, true)) {
            assertEquals(0L, SearchPolicy.graphFetchDelayMs(pro, false, key))
        }
    }

    private fun shows(
        isPro: Boolean = false,
        quotaExceeded: Boolean = false,
        hasLocalGraph: Boolean = false,
        linked: Boolean = false,
        canScanToday: Boolean = true,
    ) = SearchPolicy.showsGraph(isPro, quotaExceeded, hasLocalGraph, linked, canScanToday)

    @Test
    fun グラフを出す条件() {
        // Pro は他の条件に関わらず出す
        assertTrue(shows(isPro = true, quotaExceeded = true, linked = true, canScanToday = false))
        // 無料で枠切れ(端末にあっても出さない)
        assertFalse(shows(quotaExceeded = true))
        assertFalse(shows(quotaExceeded = true, hasLocalGraph = true))
        // 端末にあれば出す(連携済みで残量 0 でも)
        assertTrue(shows(hasLocalGraph = true, linked = true, canScanToday = false))
        // 連携済み・端末になし
        assertFalse(shows(linked = true, canScanToday = false))
        assertTrue(shows(linked = true, canScanToday = true))
        // 未連携は残量 0 でも出す
        assertTrue(shows(linked = false, canScanToday = false))
    }

    @Test
    fun グラフ枠切れの案内を出す条件() {
        assertTrue(SearchPolicy.showsGraphQuotaGuidance(showsGraph = false, isPro = false, spApiLinkUsable = true))
        assertFalse(SearchPolicy.showsGraphQuotaGuidance(showsGraph = false, isPro = false, spApiLinkUsable = false))
        assertFalse(SearchPolicy.showsGraphQuotaGuidance(showsGraph = true, isPro = false, spApiLinkUsable = true))
        assertFalse(SearchPolicy.showsGraphQuotaGuidance(showsGraph = true, isPro = false, spApiLinkUsable = false))
        assertTrue(SearchPolicy.showsGraphQuotaGuidance(showsGraph = false, isPro = true, spApiLinkUsable = false))
    }
}
