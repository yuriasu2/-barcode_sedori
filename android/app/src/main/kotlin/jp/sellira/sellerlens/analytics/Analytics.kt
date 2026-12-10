package jp.sellira.sellerlens.analytics

import android.app.Application
import android.util.Log
import com.posthog.PostHog
import com.posthog.android.PostHogAndroid
import com.posthog.android.PostHogAndroidConfig
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 行動計測で送ってよいイベントの全部(iOS の AnalyticsEvent と同じ名前・同じ値)。
 *
 * 送れるのはここに並んだ型だけで、プロパティの値も下の列挙型(閉じた値)か件数だけ。
 * コード・ASIN・タイトル・価格・エラーの文言などは、型の上で入れられない。
 * `com.posthog` を import してよいのはこのファイルだけ([AnalyticsImportRuleTest] が確かめる)。
 */
sealed interface AnalyticsEvent {
    enum class SearchOrigin(internal val wire: String) { BARCODE("barcode"), OCR("ocr"), MANUAL("manual") }

    enum class SearchFailureReason(internal val wire: String) {
        QUOTA_EXCEEDED("quota_exceeded"), KEEPA_BUSY("keepa_busy"), NETWORK("network"), OTHER("other")
    }

    enum class PaywallTrigger(internal val wire: String) {
        SETTINGS_UPGRADE_BUTTON("settings_upgrade_button"), PROFIT_ALERT_LOCK("profit_alert_lock"),
        KEEPA_LINK_LOCK("keepa_link_lock"), LISTING_LOCK("listing_lock"), OCR_LIMIT_ALERT("ocr_limit_alert"),
        SCAN_QUOTA_OVERLAY("scan_quota_overlay"), SEARCH_QUOTA_GUARD("search_quota_guard"),
        GRAPH_QUOTA_EXHAUSTED("graph_quota_exhausted"), PURCHASE_LIST_LOCK("purchase_list_lock"),
        BULK_ADD_TO_PURCHASE_LIST_LOCK("bulk_add_to_purchase_list_lock"),
    }

    data object AppLaunched : AnalyticsEvent
    data class SearchSucceeded(val source: SearchOrigin) : AnalyticsEvent
    data class SearchFailed(val reason: SearchFailureReason) : AnalyticsEvent
    data object PurchaseListAdded : AnalyticsEvent
    data class BulkListingSucceeded(val count: Int) : AnalyticsEvent
    data class PaywallShown(val trigger: PaywallTrigger) : AnalyticsEvent
    data object ProPurchased : AnalyticsEvent
    data object AmazonLinkCompleted : AnalyticsEvent
    data object RewardedAdWatched : AnalyticsEvent
    data object QuotaExhausted : AnalyticsEvent
}

internal val AnalyticsEvent.wireName: String
    get() = when (this) {
        AnalyticsEvent.AppLaunched -> "app_launched"
        is AnalyticsEvent.SearchSucceeded -> "search_succeeded"
        is AnalyticsEvent.SearchFailed -> "search_failed"
        AnalyticsEvent.PurchaseListAdded -> "purchase_list_added"
        is AnalyticsEvent.BulkListingSucceeded -> "bulk_listing_succeeded"
        is AnalyticsEvent.PaywallShown -> "paywall_shown"
        AnalyticsEvent.ProPurchased -> "pro_purchased"
        AnalyticsEvent.AmazonLinkCompleted -> "amazon_link_completed"
        AnalyticsEvent.RewardedAdWatched -> "rewarded_ad_watched"
        AnalyticsEvent.QuotaExhausted -> "quota_exhausted"
    }

internal val AnalyticsEvent.wireProperties: Map<String, Any>
    get() = when (this) {
        is AnalyticsEvent.SearchSucceeded -> mapOf("source" to source.wire)
        is AnalyticsEvent.SearchFailed -> mapOf("reason" to reason.wire)
        is AnalyticsEvent.BulkListingSucceeded -> mapOf("count" to count)
        is AnalyticsEvent.PaywallShown -> mapOf("trigger" to trigger.wire)
        AnalyticsEvent.AppLaunched,
        AnalyticsEvent.PurchaseListAdded,
        AnalyticsEvent.ProPurchased,
        AnalyticsEvent.AmazonLinkCompleted,
        AnalyticsEvent.RewardedAdWatched,
        AnalyticsEvent.QuotaExhausted,
        -> emptyMap()
    }

/** 送り先。本番は PostHog、デバッグは logcat、テストは記録用の偽物。 */
internal fun interface AnalyticsSink {
    fun send(name: String, properties: Map<String, Any>)
}

/**
 * 行動計測の窓口。[sink] が null(キー未設定のリリースビルド)なら何もしない。
 * distinct_id は SDK が作る匿名 ID に任せる(identify・alias・group は呼ばない)。
 * iOS と Android の見分けは SDK が自動で付ける `$lib` と `$os_name` で行い、独自の platform は足さない。
 */
class Analytics internal constructor(private val sink: AnalyticsSink?) {
    val isEnabled: Boolean get() = sink != null

    private val launchSent = AtomicBoolean(false)

    fun capture(event: AnalyticsEvent) {
        sink?.send(event.wireName, event.wireProperties)
    }

    /** 1プロセスで1回だけ app_launched を送る(Activity の作り直しや回転では送らない)。 */
    fun captureAppLaunchedOnce() {
        if (launchSent.compareAndSet(false, true)) capture(AnalyticsEvent.AppLaunched)
    }

    companion object {
        private const val PRODUCTION_HOST = "https://us.i.posthog.com"
        private const val DEBUG_API_KEY = "phc_local_debug"
        private const val LOG_TAG = "Analytics"

        fun create(app: Application, apiKey: String, debugHost: String, isDebug: Boolean): Analytics =
            Analytics(
                chooseSink(
                    apiKey = apiKey,
                    debugHost = debugHost,
                    isDebug = isDebug,
                    postHog = { key, host -> postHogSink(app, key, host) },
                    logcat = { logcatSink() },
                ),
            )

        internal fun chooseSink(
            apiKey: String,
            debugHost: String,
            isDebug: Boolean,
            postHog: (key: String, host: String) -> AnalyticsSink,
            logcat: () -> AnalyticsSink,
        ): AnalyticsSink? = if (isDebug) {
            // デバッグビルドは本番へ送らない。-PposthogDebugHost のときだけ偽サーバーへ、無ければ logcat に名前だけ。
            if (debugHost.isNotBlank()) postHog(DEBUG_API_KEY, debugHost.trim()) else logcat()
        } else {
            if (apiKey.isNotBlank()) postHog(apiKey.trim(), PRODUCTION_HOST) else null
        }

        private fun postHogSink(app: Application, key: String, host: String): AnalyticsSink {
            val config = PostHogAndroidConfig(projectToken = key, host = host).apply {
                captureApplicationLifecycleEvents = true
                captureDeepLinks = false
                captureScreenViews = false
                sessionReplay = false
                surveys = false
                preloadFeatureFlags = false
                sendFeatureFlagEvent = false
                capturePushNotificationSubscriptions = false
                capturePushNotificationOpened = false
            }
            PostHogAndroid.setup(app, config)
            return AnalyticsSink { name, properties -> PostHog.capture(event = name, properties = properties) }
        }

        private fun logcatSink(): AnalyticsSink = AnalyticsSink { name, properties ->
            Log.d(LOG_TAG, if (properties.isEmpty()) name else "$name $properties")
        }
    }
}
