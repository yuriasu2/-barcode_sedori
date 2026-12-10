package jp.sellira.sellerlens.analytics

import jp.sellira.sellerlens.analytics.AnalyticsEvent.PaywallTrigger
import jp.sellira.sellerlens.analytics.AnalyticsEvent.SearchFailureReason
import jp.sellira.sellerlens.analytics.AnalyticsEvent.SearchOrigin
import jp.sellira.sellerlens.fakes.RecordingSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalyticsTest {
    @Test
    fun wireNamesAndProperties() {
        val cases: List<Triple<AnalyticsEvent, String, Map<String, Any>>> = listOf(
            Triple(AnalyticsEvent.AppLaunched, "app_launched", emptyMap()),
            Triple(AnalyticsEvent.SearchSucceeded(SearchOrigin.OCR), "search_succeeded", mapOf("source" to "ocr")),
            Triple(AnalyticsEvent.SearchSucceeded(SearchOrigin.BARCODE), "search_succeeded", mapOf("source" to "barcode")),
            Triple(AnalyticsEvent.SearchSucceeded(SearchOrigin.MANUAL), "search_succeeded", mapOf("source" to "manual")),
            Triple(AnalyticsEvent.SearchFailed(SearchFailureReason.QUOTA_EXCEEDED), "search_failed", mapOf("reason" to "quota_exceeded")),
            Triple(AnalyticsEvent.SearchFailed(SearchFailureReason.KEEPA_BUSY), "search_failed", mapOf("reason" to "keepa_busy")),
            Triple(AnalyticsEvent.SearchFailed(SearchFailureReason.NETWORK), "search_failed", mapOf("reason" to "network")),
            Triple(AnalyticsEvent.SearchFailed(SearchFailureReason.OTHER), "search_failed", mapOf("reason" to "other")),
            Triple(AnalyticsEvent.PurchaseListAdded, "purchase_list_added", emptyMap()),
            Triple(AnalyticsEvent.BulkListingSucceeded(3), "bulk_listing_succeeded", mapOf("count" to 3)),
            Triple(
                AnalyticsEvent.PaywallShown(PaywallTrigger.SCAN_QUOTA_OVERLAY),
                "paywall_shown",
                mapOf("trigger" to "scan_quota_overlay"),
            ),
            Triple(AnalyticsEvent.ProPurchased, "pro_purchased", emptyMap()),
            Triple(AnalyticsEvent.AmazonLinkCompleted, "amazon_link_completed", emptyMap()),
            Triple(AnalyticsEvent.RewardedAdWatched, "rewarded_ad_watched", emptyMap()),
            Triple(AnalyticsEvent.QuotaExhausted, "quota_exhausted", emptyMap()),
        )
        for ((event, name, props) in cases) {
            assertEquals(name, event.wireName)
            assertEquals(props, event.wireProperties)
        }
    }

    @Test
    fun paywallTriggerWireValues() {
        assertEquals(
            listOf(
                "settings_upgrade_button", "profit_alert_lock", "keepa_link_lock", "listing_lock", "ocr_limit_alert",
                "scan_quota_overlay", "search_quota_guard", "graph_quota_exhausted", "purchase_list_lock",
                "bulk_add_to_purchase_list_lock",
            ),
            PaywallTrigger.entries.map { it.wire },
        )
    }

    @Test
    fun captureSendsToSink() {
        val sink = RecordingSink()
        val analytics = Analytics(sink)
        assertTrue(analytics.isEnabled)
        analytics.capture(AnalyticsEvent.SearchSucceeded(SearchOrigin.MANUAL))
        assertEquals(listOf("search_succeeded" to mapOf<String, Any>("source" to "manual")), sink.events)
    }

    @Test
    fun captureWithoutSinkDoesNothing() {
        val analytics = Analytics(null)
        assertFalse(analytics.isEnabled)
        analytics.capture(AnalyticsEvent.QuotaExhausted)
        analytics.captureAppLaunchedOnce()
    }

    @Test
    fun appLaunchedIsSentOncePerInstance() {
        val sink = RecordingSink()
        val analytics = Analytics(sink)
        analytics.captureAppLaunchedOnce()
        analytics.captureAppLaunchedOnce()
        assertEquals(listOf("app_launched"), sink.events.map { it.first })
    }

    // --- chooseSink ---

    private val postHogSink = AnalyticsSink { _, _ -> }
    private val logcatSink = AnalyticsSink { _, _ -> }

    private class Calls {
        val postHog = mutableListOf<Pair<String, String>>()
        var logcat = 0
    }

    private fun choose(apiKey: String, debugHost: String, isDebug: Boolean, calls: Calls): AnalyticsSink? =
        Analytics.chooseSink(
            apiKey = apiKey,
            debugHost = debugHost,
            isDebug = isDebug,
            postHog = { key, host -> calls.postHog += key to host; postHogSink },
            logcat = { calls.logcat++; logcatSink },
        )

    @Test
    fun chooseSinkTable() {
        // release + キーあり: 本番ホスト。キーは前後の空白を落とす。debugHost は見ない。
        var calls = Calls()
        assertEquals(postHogSink, choose(" phc_x ", "http://10.0.2.2:8787", false, calls))
        assertEquals(listOf("phc_x" to "https://us.i.posthog.com"), calls.postHog)
        assertEquals(0, calls.logcat)

        // release + キー空・空白だけ: 何もしない。
        for (key in listOf("", "   ", "\n\t")) {
            calls = Calls()
            assertNull(choose(key, "", false, calls))
            assertTrue(calls.postHog.isEmpty())
            assertEquals(0, calls.logcat)
        }

        // debug + debugHost あり: ダミーキーでそのホストへ。apiKey は見ない。
        calls = Calls()
        assertEquals(postHogSink, choose("phc_real", "http://10.0.2.2:8787", true, calls))
        assertEquals(listOf("phc_local_debug" to "http://10.0.2.2:8787"), calls.postHog)
        assertEquals(0, calls.logcat)

        // debug + debugHost 空: logcat だけ。
        calls = Calls()
        assertEquals(logcatSink, choose("phc_real", "", true, calls))
        assertTrue(calls.postHog.isEmpty())
        assertEquals(1, calls.logcat)
    }
}
