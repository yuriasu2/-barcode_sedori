package jp.sellira.sellerlens.ads

import jp.sellira.sellerlens.models.QuotaInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdGrantWaiterTest {
    private var now = 0L
    private val pauses = mutableListOf<Long>()
    private var fetches = 0
    private val applied = mutableListOf<QuotaInfo>()
    private var units = 0

    private suspend fun pause(ms: Long) {
        pauses += ms
        now += ms
    }

    private fun wait(before: Int, fetch: suspend () -> QuotaInfo): Boolean = runBlocking {
        waitForAdGrant(
            before = before,
            fetchQuota = { fetches++; fetch() },
            apply = { applied += it; units = it.unitsRemaining ?: units },
            unitsRemaining = { units },
            nowMs = { now },
            pause = ::pause,
        )
    }

    @Test
    fun grantArrivesOnThirdPoll() {
        units = 0
        val granted = wait(0) { QuotaInfo(unitsRemaining = if (fetches >= 3) 5 else 0) }
        assertTrue(granted)
        assertEquals(listOf(1000L, 1000L, 1000L), pauses)
        assertEquals(3, applied.size)
    }

    @Test
    fun noGrantTimesOut() {
        units = 0
        val granted = wait(0) { QuotaInfo(unitsRemaining = 0) }
        assertFalse(granted)
        assertTrue("fetches=$fetches", fetches <= 12)
        assertTrue(fetches > 0)
    }

    @Test
    fun fetchFailuresAreSkipped() {
        units = 0
        val granted = wait(0) {
            if (fetches <= 2) throw java.io.IOException("x")
            QuotaInfo(unitsRemaining = 5)
        }
        assertTrue(granted)
        assertEquals(3, fetches)
        assertEquals(1, applied.size)
    }

    @Test
    fun increaseOfOneIsEnough() {
        units = 3
        assertTrue(wait(3) { QuotaInfo(unitsRemaining = 4) })
    }
}
