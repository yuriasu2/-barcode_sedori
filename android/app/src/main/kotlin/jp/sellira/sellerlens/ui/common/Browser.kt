package jp.sellira.sellerlens.ui.common

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.app.Activity
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import jp.sellira.sellerlens.ads.AdsConfigStore

/**
 * URL をアプリ内ブラウザ(Custom Tabs)で開く。開けたら true。http / https 以外や、開けるブラウザが無いときは何もせず false。
 * 外すときはこの関数だけ書き換えればよい。
 */
fun openInBrowser(context: Context, url: String): Boolean {
    // 開ける URL かどうかは広告のクリックと同じ判定(スキームの大文字小文字を区別しない)。
    if (!AdsConfigStore.isHttpUrl(url)) return false
    // 端末のブラウザの振り分けはスキームの大文字小文字を区別するので、小文字にそろえて渡す。
    val parsed = Uri.parse(url)
    val uri = parsed.scheme?.let { parsed.buildUpon().scheme(it.lowercase()).build() } ?: return false
    val intent = CustomTabsIntent.Builder().setShowTitle(true).build()
    if (context.findActivity() == null) intent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        intent.launchUrl(context, uri)
        return true
    } catch (_: Exception) {
        // 開けるアプリが無い(ActivityNotFoundException)・開く権限が無い(SecurityException)端末では何もしない。
        return false
    }
}

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
