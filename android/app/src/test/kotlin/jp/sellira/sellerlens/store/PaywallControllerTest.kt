package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.RecordingSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PaywallControllerTest {
    private val sink = RecordingSink()
    private val prefs = InMemoryKeyValueStore()
    private val review = ReviewPromptController(prefs, "1.0.0", nowMs = { 1_800_000_000_000L }, today = { "2026-12-10" })
    private val paywall = PaywallController(Analytics(sink), review)

    @Test
    fun showRecordsNegativeEventAndAnalytics() {
        prefs.put("review.searchCount", 10)
        prefs.put("review.activeDayCount", 2)
        assertNull(paywall.trigger.value)
        paywall.show(AnalyticsEvent.PaywallTrigger.OCR_LIMIT_ALERT)
        assertEquals(AnalyticsEvent.PaywallTrigger.OCR_LIMIT_ALERT, paywall.trigger.value)
        assertEquals(listOf("paywall_shown" to mapOf<String, Any>("trigger" to "ocr_limit_alert")), sink.events)
        assertFalse(review.consumeEligibility())
        paywall.dismiss()
        assertNull(paywall.trigger.value)
    }
}
