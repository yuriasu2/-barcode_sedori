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
    /** 開くたびに呼ぶ(前回の購入・復元のメッセージを消す)。 */
    private val onShow: () -> Unit = {},
) {
    private val _trigger = MutableStateFlow<AnalyticsEvent.PaywallTrigger?>(null)
    val trigger: StateFlow<AnalyticsEvent.PaywallTrigger?> = _trigger.asStateFlow()

    fun show(trigger: AnalyticsEvent.PaywallTrigger) {
        // 開いている間の2回目以降は無視する(1回の開きにつき1回だけ記録する)。
        if (_trigger.value != null) return
        onShow()
        review.recordNegativeEvent()
        analytics.capture(AnalyticsEvent.PaywallShown(trigger))
        _trigger.value = trigger
    }

    fun dismiss() {
        _trigger.value = null
    }
}
