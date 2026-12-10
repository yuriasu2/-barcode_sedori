package jp.sellira.sellerlens.ui.settings

import jp.sellira.sellerlens.models.LinkButtonKind

/**
 * リンクボタン設定画面の編集中の選択。選んだ順がそのまま並びになる。
 * ちょうど4つになった瞬間だけ [toggle] が保存する並びを返す(iOS 版 LinkButtonSettingsView と同じ)。
 */
class LinkButtonSelection(initial: List<LinkButtonKind>) {
    private val items = initial.toMutableList()

    val selected: List<LinkButtonKind> get() = items.toList()

    /** 4つ選択済みのとき、未選択の項目は押せない。 */
    fun isEnabled(kind: LinkButtonKind): Boolean = kind in items || items.size < REQUIRED_COUNT

    /** 選択を切り替える。ちょうど4つになったときだけ、保存する並びを返す。 */
    fun toggle(kind: LinkButtonKind): List<LinkButtonKind>? {
        if (kind in items) {
            items.remove(kind)
        } else {
            if (items.size >= REQUIRED_COUNT) return null
            items.add(kind)
        }
        return if (items.size == REQUIRED_COUNT) items.toList() else null
    }

    companion object {
        const val REQUIRED_COUNT = 4
    }
}
