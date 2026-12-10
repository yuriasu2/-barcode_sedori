package jp.sellira.sellerlens.scanner

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameThrottleTest {
    @Test
    fun allowsOnlyOncePerInterval() {
        var now = 0L
        val throttle = FrameThrottle(intervalMillis = 300, nowMillis = { now })
        val results = listOf(0L, 100L, 299L, 300L, 450L, 600L).map { t ->
            now = t
            throttle.tryAcquire()
        }
        assertEquals(listOf(true, false, false, true, false, true), results)
    }
}
