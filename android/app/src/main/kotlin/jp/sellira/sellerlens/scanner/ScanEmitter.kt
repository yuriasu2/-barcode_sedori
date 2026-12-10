package jp.sellira.sellerlens.scanner

/**
 * スキャナーから毎フレーム届くコードを間引く(iOS の ScannerView の連続読み取り抑止と同じ規則)。
 * 直前に通したコードと同じなら何もしない。クールダウン中なら [onCooldown] を呼び、直前のコードは更新しない。
 * 単一スレッド(メイン)専用。
 */
class ScanEmitter(
    private val remainingSeconds: () -> Int,
    private val onCooldown: (remaining: Int) -> Unit,
    private val onEmit: (code: String) -> Unit,
) {
    private var lastEmitted: String? = null

    fun offer(code: String) {
        if (code == lastEmitted) return
        val remaining = remainingSeconds()
        if (remaining > 0) {
            onCooldown(remaining)
            return
        }
        lastEmitted = code
        onEmit(code)
    }

    fun reset() {
        lastEmitted = null
    }
}
