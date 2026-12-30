package jp.sellira.sellerlens.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchCooldownStoreTest {
    private var now = 1_000_000L
    private val store = SearchCooldownStore { now }

    private fun remainingAfter(elapsedMillis: Long, cooldown: Double): Int {
        store.markSearched()
        now += elapsedMillis
        return store.remainingSeconds(cooldown)
    }

    @Test fun 未記録は0() = assertEquals(0, store.remainingSeconds(7.0))

    @Test fun 経過0秒は7() = assertEquals(7, remainingAfter(0, 7.0))

    @Test fun 経過2_3秒は5() = assertEquals(5, remainingAfter(2300, 7.0))

    @Test fun 経過6_99秒は1() = assertEquals(1, remainingAfter(6990, 7.0))

    @Test fun 経過7秒は0() = assertEquals(0, remainingAfter(7000, 7.0))

    @Test fun クールダウン1秒で経過0_2秒は1() = assertEquals(1, remainingAfter(200, 1.0))

    @Test fun 最初のスキャンの間隔はnull() {
        assertNull(store.msSincePreviousScan)
        store.markScanStarted()
        assertNull(store.msSincePreviousScan)
    }

    @Test fun スキャンの間隔は直前の開始からの経過() {
        store.markScanStarted()
        now += 6_990
        store.markScanStarted()
        assertEquals(6_990L, store.msSincePreviousScan)
        now += 8_000
        // 次のスキャンが始まるまで、時間がたっても変わらない。
        assertEquals(6_990L, store.msSincePreviousScan)
        store.markScanStarted()
        assertEquals(8_000L, store.msSincePreviousScan)
    }

    @Test fun スキャン開始の記録はクールダウンの残りを変えない() {
        store.markScanStarted()
        assertEquals(0, store.remainingSeconds(7.0))
        store.markSearched()
        now += 2_300
        store.markScanStarted()
        assertEquals(5, store.remainingSeconds(7.0))
    }
}
