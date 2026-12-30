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

    private fun delayMs(
        since: Long?,
        isPro: Boolean = false,
        linked: Boolean = true,
        keepaKey: Boolean = false,
        isRetry: Boolean = false,
    ) = SearchPolicy.graphFetchDelayMs(isPro, linked, keepaKey, since, isRetry)

    @Test
    fun 前のスキャンから7秒未満なら7秒待つ() {
        assertEquals(7000L, delayMs(since = 6990))
        assertEquals(7000L, delayMs(since = 0))
    }

    @Test
    fun ちょうど7秒以上なら待たない() {
        assertEquals(0L, delayMs(since = 7000))
        assertEquals(0L, delayMs(since = 60_000))
    }

    @Test
    fun 最初のスキャンは待たない() = assertEquals(0L, delayMs(since = null))

    @Test
    fun 間隔が負なら待たない() = assertEquals(0L, delayMs(since = -1))

    @Test
    fun 再読み込みは待たない() = assertEquals(0L, delayMs(since = 100, isRetry = true))

    @Test
    fun 自分のキーが有効なProは待たない() = assertEquals(0L, delayMs(since = 100, isPro = true, keepaKey = true))

    @Test
    fun 連携済みでキーの無いProと無料でキーだけある人は待つ() {
        assertEquals(7000L, delayMs(since = 100, isPro = true))
        assertEquals(7000L, delayMs(since = 100, keepaKey = true))
    }

    @Test
    fun 待ち時間の全組み合わせ() {
        val flags = listOf(false, true)
        for (pro in flags) for (linked in flags) for (key in flags) for (retry in flags) {
            for (since in listOf(null, -1L, 0L, 6999L, 7000L)) {
                val waits = linked && !(pro && key) && !retry && (since == 0L || since == 6999L)
                assertEquals(
                    "pro=$pro linked=$linked key=$key retry=$retry since=$since",
                    if (waits) 7000L else 0L,
                    delayMs(since, pro, linked, key, retry),
                )
            }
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
