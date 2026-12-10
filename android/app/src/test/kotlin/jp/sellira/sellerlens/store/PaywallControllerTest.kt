package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import jp.sellira.sellerlens.billing.ProProduct
import jp.sellira.sellerlens.billing.PurchaseCoordinator
import jp.sellira.sellerlens.billing.PurchaseLookup
import jp.sellira.sellerlens.fakes.FakeBillingGateway
import jp.sellira.sellerlens.fakes.FakeProVerifier
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.RecordingSink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PaywallControllerTest {
    private val sink = RecordingSink()
    private val prefs = InMemoryKeyValueStore()
    private val review = ReviewPromptController(prefs, "1.0.0", nowMs = { 1_800_000_000_000L }, today = { "2026-12-10" })
    private val gateway = FakeBillingGateway()
    private val purchases = PurchaseCoordinator(
        FakeProVerifier(), gateway, Analytics(sink), CoroutineScope(Job()), isDebug = false, pause = {},
    )
    private val paywall = PaywallController(Analytics(sink), review, onShow = purchases::clearMessages)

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

    @Test
    fun showClearsStaleErrorAndRestoreStatus() = runTest {
        gateway.lookupResult = PurchaseLookup.Unavailable
        purchases.restore()
        assertNotNull(purchases.uiState.value.lastActionErrorMessage)
        paywall.show(AnalyticsEvent.PaywallTrigger.SETTINGS_UPGRADE_BUTTON)
        assertNull(purchases.uiState.value.lastActionErrorMessage)

        gateway.lookupResult = PurchaseLookup.None
        paywall.dismiss()
        purchases.restore()
        assertNotNull(purchases.uiState.value.restoreStatusMessage)
        paywall.show(AnalyticsEvent.PaywallTrigger.SETTINGS_UPGRADE_BUTTON)
        assertNull(purchases.uiState.value.restoreStatusMessage)
    }

    @Test
    fun secondShowWhileOpenIsIgnored() {
        paywall.show(AnalyticsEvent.PaywallTrigger.SETTINGS_UPGRADE_BUTTON)
        paywall.show(AnalyticsEvent.PaywallTrigger.OCR_LIMIT_ALERT)
        assertEquals(AnalyticsEvent.PaywallTrigger.SETTINGS_UPGRADE_BUTTON, paywall.trigger.value)
        assertEquals(1, sink.events.size)
        paywall.dismiss()
        paywall.show(AnalyticsEvent.PaywallTrigger.OCR_LIMIT_ALERT)
        assertEquals(2, sink.events.size)
    }
}
