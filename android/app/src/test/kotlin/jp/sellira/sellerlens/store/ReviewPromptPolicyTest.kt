package jp.sellira.sellerlens.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPromptPolicyTest {
    private val now = 1_800_000_000_000L
    private val d = 86_400_000L

    private fun snapshot(
        searches: Int = 10,
        days: Int = 2,
        negativeAt: Long? = null,
        history: List<Long> = emptyList(),
        version: String? = null,
    ) = ReviewPromptPolicy.Snapshot(searches, days, negativeAt, history, version)

    private fun eligible(s: ReviewPromptPolicy.Snapshot) = ReviewPromptPolicy.isEligible(s, "1.0.0", now)

    @Test
    fun eligibleAtTenSearchesAndTwoDays() {
        assertTrue(eligible(snapshot()))
    }

    @Test
    fun nineSearchesIsNotEligible() {
        assertFalse(eligible(snapshot(searches = 9)))
    }

    @Test
    fun oneDayIsNotEligible() {
        assertFalse(eligible(snapshot(days = 1)))
    }

    @Test
    fun negativeEventBlocksForFiveMinutes() {
        assertFalse(eligible(snapshot(negativeAt = now - 299_999)))
        assertTrue(eligible(snapshot(negativeAt = now - 300_000)))
    }

    @Test
    fun cooldownIs120Days() {
        assertFalse(eligible(snapshot(history = listOf(now - 120 * d + 1), version = "0.9.0")))
        assertTrue(eligible(snapshot(history = listOf(now - 120 * d), version = "0.9.0")))
    }

    @Test
    fun atMostTwoRequestsPerYear() {
        assertFalse(eligible(snapshot(history = listOf(now - 260 * d, now - 130 * d), version = "0.9.0")))
        assertTrue(eligible(snapshot(history = listOf(now - 366 * d, now - 130 * d), version = "0.9.0")))
    }

    @Test
    fun sameVersionIsNotAskedAgain() {
        assertFalse(eligible(snapshot(history = listOf(now - 200 * d), version = "1.0.0")))
        assertTrue(eligible(snapshot(history = listOf(now - 200 * d), version = "0.9.0")))
    }
}
