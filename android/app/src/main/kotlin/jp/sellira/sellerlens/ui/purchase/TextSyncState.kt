package jp.sellira.sellerlens.ui.purchase

/**
 * 入力欄の「画面の文字列」と ViewModel の値の追従を決める(Compose に依存しない)。
 * 画面が ViewModel へ渡した値([onUserEdit])が遅れて届いても、画面は書き戻さない。
 * 渡した覚えのない値が届いたとき(ViewModel が書き換えた・整形した)だけ、[onModelValue] がその値を返す。
 */
class TextSyncState(initial: String) {
    private var lastSeen = initial

    /** 画面から渡したが、まだ ViewModel の値として届いていないもの(古い順)。 */
    private val pending = ArrayDeque<String>()

    /** 利用者の入力を ViewModel へ渡すとき。ViewModel の値が変わらない入力は、届かないので覚えない。 */
    fun onUserEdit(sent: String) {
        if (sent == lastSeen && pending.isEmpty()) return
        pending.addLast(sent)
    }

    /** ViewModel の値が届いたとき。画面の文字列をその値に置き換えるべきなら値を、不要なら null を返す。 */
    fun onModelValue(value: String): String? {
        val index = pending.indexOf(value)
        if (index >= 0) {
            repeat(index + 1) { pending.removeFirst() }
            lastSeen = value
            return null
        }
        if (value == lastSeen) return null
        lastSeen = value
        pending.clear()
        return value
    }
}
