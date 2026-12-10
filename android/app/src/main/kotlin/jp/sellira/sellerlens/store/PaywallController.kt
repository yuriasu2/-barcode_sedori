package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * ペイウォールを出すかどうか。[trigger] が null でなければ画面全体のペイウォールを出す(RootScreen が見る)。
 * 出すときにレビュー依頼の抑止(ネガティブイベント)と計測を記録する。
 */
class PaywallController(
    private val analytics: Analytics,
    private val review: ReviewPromptController,
) {
    private val _trigger = MutableStateFlow<AnalyticsEvent.PaywallTrigger?>(null)
    val trigger: StateFlow<AnalyticsEvent.PaywallTrigger?> = _trigger.asStateFlow()

    fun show(trigger: AnalyticsEvent.PaywallTrigger) {
        review.recordNegativeEvent()
        analytics.capture(AnalyticsEvent.PaywallShown(trigger))
        _trigger.value = trigger
    }

    fun dismiss() {
        _trigger.value = null
    }
}
