package jp.sellira.sellerlens.store

import org.junit.Assert.assertEquals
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
}
