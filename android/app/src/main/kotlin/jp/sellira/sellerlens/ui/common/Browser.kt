package jp.sellira.sellerlens.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.app.Activity
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent

/**
 * URL をアプリ内ブラウザ(Custom Tabs)で開く。http / https 以外や、開けるブラウザが無いときは何もしない。
 * 外すときはこの関数だけ書き換えればよい。
 */
fun openInBrowser(context: Context, url: String) {
    val uri = Uri.parse(url)
    if (uri.scheme != "https" && uri.scheme != "http") return
    val intent = CustomTabsIntent.Builder().setShowTitle(true).build()
    if (context.findActivity() == null) intent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        intent.launchUrl(context, uri)
    } catch (_: ActivityNotFoundException) {
        // 開けるアプリが無い端末では何もしない。
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
