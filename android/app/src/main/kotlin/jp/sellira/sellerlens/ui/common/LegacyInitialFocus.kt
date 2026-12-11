package jp.sellira.sellerlens.ui.common

import android.os.Build
import android.view.ViewGroup
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/**
 * Android 8・8.1(API 26・27)だけ。ウィンドウの中身の親を焦点の受け皿にして、入力欄が勝手に入力状態になるのを防ぐ。
 * Android 9 より前の OS は、最初の描画と clearFocus のあとに、最初に焦点を持てる View へ自動で焦点を当てる。
 * API 28 以上では何もしない(段階4b までに確かめた焦点の動きを変えない)。
 */
object LegacyInitialFocus {
    fun install(window: Window) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return
        val content = window.findViewById<ViewGroup>(android.R.id.content) ?: return
        content.isFocusable = true
        content.isFocusableInTouchMode = true
        content.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        // Android 8 以降は、タッチ以外(外付けキーボード・バーコードリーダー)で焦点を持った View に既定の強調表示を描く。受け皿の画面全体に色がかぶらないよう切る。
        content.defaultFocusHighlightEnabled = false
        content.requestFocus()
    }
}

/** Compose の Dialog の中身の先頭で呼ぶ。そのダイアログのウィンドウに install する。API 28 以上では何もしない。 */
@Composable
fun LegacyInitialFocusEffect() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return
    val view = LocalView.current
    DisposableEffect(view) {
        (view.parent as? DialogWindowProvider)?.window?.let { LegacyInitialFocus.install(it) }
        onDispose { }
    }
}
