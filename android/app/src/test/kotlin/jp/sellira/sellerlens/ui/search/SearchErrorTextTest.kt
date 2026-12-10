package jp.sellira.sellerlens.ui.search

import jp.sellira.sellerlens.api.ApiError
import jp.sellira.sellerlens.models.QuotaInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class SearchErrorTextTest {
    private fun msg(e: Throwable) = SearchErrorText.message(e)

    @Test
    fun underlyingByCause() {
        assertEquals("インターネット接続がオフラインのようです。", msg(ApiError.Underlying(UnknownHostException("x"))))
        assertEquals("要求がタイムアウトになりました。", msg(ApiError.Underlying(SocketTimeoutException("x"))))
        assertEquals("サーバーに接続できませんでした。", msg(ApiError.Underlying(ConnectException("x"))))
        assertEquals("サーバーに接続できませんでした。", msg(ApiError.Underlying(NoRouteToHostException("x"))))
        assertEquals("サーバーとの安全な接続を確立できませんでした。", msg(ApiError.Underlying(SSLException("x"))))
        assertEquals("サーバーとの安全な接続を確立できませんでした。", msg(ApiError.Underlying(SSLHandshakeException("x"))))
        assertEquals("通信に失敗しました。時間を空けてお試しください。", msg(ApiError.Underlying(RuntimeException("boom"))))
    }

    @Test
    fun http502GuidesToConnectionTestOnlyWhenSentWithLink() {
        val guided = "サーバーエラーが発生しました(502)。時間を空けてお試しください。続く場合は、設定の「Amazon連携」で接続テストをお試しください。"
        val plain502 = "サーバーエラーが発生しました(502)。時間を空けてお試しください。"
        assertEquals(guided, SearchErrorText.message(ApiError.Http(502, ""), sentWithAmazonLink = true))
        assertEquals(plain502, SearchErrorText.message(ApiError.Http(502, ""), sentWithAmazonLink = false))
        assertEquals(plain502, SearchErrorText.message(ApiError.Http(502, "")))
        assertEquals(
            "サーバーエラーが発生しました(500)。時間を空けてお試しください。",
            SearchErrorText.message(ApiError.Http(500, ""), sentWithAmazonLink = true),
        )
        assertEquals(
            "サーバーエラーが発生しました(503)。時間を空けてお試しください。",
            SearchErrorText.message(ApiError.Http(503, ""), sentWithAmazonLink = true),
        )
    }

    @Test
    fun http() {
        assertEquals(
            "本日の無料スキャン上限に達しました。Proにアップグレードすると無制限に使えます。",
            msg(ApiError.Http(429, "{}")),
        )
        assertEquals("サーバーエラーが発生しました(500)。時間を空けてお試しください。", msg(ApiError.Http(500, "")))
        assertEquals("サーバーエラーが発生しました(599)。時間を空けてお試しください。", msg(ApiError.Http(599, "")))
        assertEquals("サーバーエラー(404)", msg(ApiError.Http(404, "not found")))
        assertEquals("サーバーエラー(600)", msg(ApiError.Http(600, "")))
    }

    @Test
    fun otherApiErrors() {
        assertEquals("応答の解析に失敗しました。", msg(ApiError.Decoding(RuntimeException("JSON input: secret"))))
        assertEquals(ApiError.InvalidBaseUrl.message, msg(ApiError.InvalidBaseUrl))
        assertEquals(ApiError.InvalidResponse.message, msg(ApiError.InvalidResponse))
        assertEquals(ApiError.RateLimited(null).message, msg(ApiError.RateLimited(null)))
        assertEquals("混雑", msg(ApiError.KeepaBusy("混雑")))
        assertEquals("上限", msg(ApiError.QuotaExceeded(QuotaInfo(), "上限")))
    }

    @Test
    fun nonApiError() {
        assertEquals("通信に失敗しました。時間を空けてお試しください。", msg(IllegalStateException("english message")))
    }

    @Test
    fun neverShowsBodyOrEnglishMessage() {
        assertFalse(msg(ApiError.Http(502, "<html>Bad Gateway</html>")).contains("html", ignoreCase = true))
        assertFalse(msg(ApiError.Underlying(UnknownHostException("api.sellira.jp"))).contains("api.sellira.jp"))
        assertFalse(msg(ApiError.Underlying(RuntimeException("api.sellira.jp"))).contains("api.sellira.jp"))
    }
}
