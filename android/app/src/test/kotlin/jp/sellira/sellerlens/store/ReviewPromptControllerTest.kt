package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPromptControllerTest {
    private val d = 86_400_000L
    private var now = 1_800_000_000_000L
    private var day = "2026-12-10"
    private val prefs = InMemoryKeyValueStore()

    private fun controller(store: KeyValueStore = prefs) =
        ReviewPromptController(store, "1.0.0", nowMs = { now }, today = { day })

    private fun makeEligible(c: ReviewPromptController) {
        repeat(10) { c.recordSearchSucceeded() }
        c.recordLaunch()
        day = "2026-12-11"
        c.recordLaunch()
    }

    private fun history(): List<String> =
        prefs.getString("review.requestHistory").orEmpty().split(",").filter { it.isNotEmpty() }

    @Test
    fun consumeRecordsHistoryAndVersion() {
        val c = controller()
        makeEligible(c)
        assertTrue(c.consumeEligibility())
        assertFalse(c.consumeEligibility())
        assertEquals("1.0.0", prefs.getString("review.lastRequestedVersion"))
        assertEquals(listOf(now.toString()), history())
    }

    @Test
    fun oldHistoryIsPruned() {
        prefs.put("review.requestHistory", (now - 400 * d).toString())
        prefs.put("review.lastRequestedVersion", "0.9.0")
        val c = controller()
        makeEligible(c)
        assertTrue(c.consumeEligibility())
        assertEquals(listOf(now.toString()), history())
    }

    @Test
    fun recordLaunchCountsCalendarDays() {
        val c = controller()
        repeat(3) { c.recordLaunch() }
        assertEquals(1, prefs.getInt("review.activeDayCount"))
        day = "2026-12-11"
        c.recordLaunch()
        assertEquals(2, prefs.getInt("review.activeDayCount"))
        assertEquals("2026-12-11", prefs.getString("review.lastActiveDay"))
    }

    @Test
    fun launchTriggerIsCheckedOncePerProcess() {
        val c = controller()
        assertTrue(c.shouldCheckLaunchTrigger())
        assertFalse(c.shouldCheckLaunchTrigger())
    }

    @Test
    fun negativeEventIsNotPersisted() {
        val c = controller()
        makeEligible(c)
        c.recordNegativeEvent()
        assertFalse(c.consumeEligibility())
        assertTrue(controller().consumeEligibility())
    }

    @Test
    fun corruptHistoryIsTreatedAsEmpty() {
        prefs.put("review.requestHistory", "abc,,12x")
        val c = controller()
        makeEligible(c)
        assertTrue(c.consumeEligibility())
    }

    @Test
    fun countersOnlyCountUp() {
        val c = controller()
        c.recordPurchaseListAdd()
        c.recordBulkListingSuccess()
        assertEquals(1, prefs.getInt("review.purchaseAddCount"))
        assertEquals(1, prefs.getInt("review.bulkListingSuccessCount"))
    }
}
