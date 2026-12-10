package jp.sellira.sellerlens.ui.settings

import java.net.URLEncoder

/**
 * サポート用のリンク。問い合わせ URL には、環境・状態に関する非個人情報だけを入れる。
 * 端末識別子・広告 ID・メールアドレス・出品者 ID・各種キーなど、利用者や端末を特定できる値は
 * 将来も追加しない(iOS 版 SettingsView.supportContactURL と同じ方針)。
 */
object SupportLinks {
    const val NEWS_URL = "https://sellira.jp/sellerlens/news/"
    const val STORE_PAGE_URL = "https://play.google.com/store/apps/details?id=jp.sellira.sellerlens"
    const val PRIVACY_POLICY_URL = "https://sellira.jp/privacy/"
    const val MANAGE_SUBSCRIPTION_URL =
        "https://play.google.com/store/account/subscriptions?sku=jp.sellira.sellerlens.pro.monthly&package=jp.sellira.sellerlens"
    private const val CONTACT_URL = "https://sellira.jp/contact/"

    fun contactUrl(
        appVersion: String,
        build: String,
        osRelease: String,
        deviceModel: String,
        isPro: Boolean,
        spApiLinked: Boolean,
    ): String {
        val query = listOf(
            "app_version" to appVersion,
            "build" to build,
            "os" to osRelease,
            "device" to deviceModel,
            "plan" to if (isPro) "pro" else "free",
            "spapi" to if (spApiLinked) "linked" else "unlinked",
        ).joinToString("&") { (k, v) -> "$k=${encode(v)}" }
        return "$CONTACT_URL?$query"
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
