package jp.sellira.sellerlens.fakes

import jp.sellira.sellerlens.analytics.AnalyticsSink

/** テスト用。送られたイベント(名前とプロパティ)をそのまま記録する。 */
class RecordingSink : AnalyticsSink {
    val events: MutableList<Pair<String, Map<String, Any>>> = mutableListOf()

    override fun send(name: String, properties: Map<String, Any>) {
        events += name to properties
    }
}
