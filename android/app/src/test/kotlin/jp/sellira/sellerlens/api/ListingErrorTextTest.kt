package jp.sellira.sellerlens.api

import jp.sellira.sellerlens.models.QuotaInfo
import jp.sellira.sellerlens.ui.search.SearchErrorText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InterruptedIOException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import java.net.UnknownHostException

class ListingErrorTextTest {
    private fun http(status: Int, body: String) = ApiError.Http(status, body)
    private fun json(message: String) = """{"error":"x","message":"$message"}"""

    @Test
    fun timeoutOnSubmissionIsResultUnknown() {
        assertEquals(ListingErrorText.RESULT_UNKNOWN, ListingErrorText.message(ApiError.Underlying(SocketTimeoutException("t")), true))
        assertEquals(ListingErrorText.RESULT_UNKNOWN, ListingErrorText.message(ApiError.Underlying(InterruptedIOException("t")), true))
    }

    @Test
    fun disconnectAfterSendOnSubmissionIsUnknown() {
        for (e in listOf(IOException("unexpected end of stream"), java.net.SocketException("reset"), java.io.EOFException())) {
            assertEquals(ListingErrorText.RESULT_UNKNOWN_DISCONNECTED, ListingErrorText.message(ApiError.Underlying(e), true))
        }
        assertEquals(
            "通信が途切れました。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。",
            ListingErrorText.RESULT_UNKNOWN_DISCONNECTED,
        )
    }

    @Test
    fun notSentCausesKeepSearchTextEvenWhenWrapped() {
        val notSent = listOf(
            ConnectException("c"), UnknownHostException("h"), NoRouteToHostException("r"),
            SSLHandshakeException("s"), SSLPeerUnverifiedException("p"),
        )
        for (cause in notSent) {
            val error = ApiError.Underlying(cause)
            assertEquals(SearchErrorText.message(error), ListingErrorText.message(error, true))
            // 原因の連なりのどこかにあればよい(包まれていても)。
            val wrapped = ApiError.Underlying(IOException("outer", cause))
            assertEquals(SearchErrorText.message(wrapped), ListingErrorText.message(wrapped, true))
        }
        assertEquals("サーバーに接続できませんでした。", ListingErrorText.message(ApiError.Underlying(ConnectException("c")), true))
    }

    @Test
    fun nonSubmissionTextsUnchangedForDisconnects() {
        val error = ApiError.Underlying(IOException("unexpected end of stream"))
        assertEquals(SearchErrorText.message(error), ListingErrorText.message(error, false))
        assertTrue(ListingErrorText.abortsRun(error))
    }

    @Test
    fun timeoutOnNonSubmissionUsesSearchText() {
        assertEquals("要求がタイムアウトになりました。", ListingErrorText.message(ApiError.Underlying(SocketTimeoutException("t")), false))
    }

    @Test
    fun offlineUsesSearchText() {
        assertEquals("インターネット接続がオフラインのようです。", ListingErrorText.message(ApiError.Underlying(UnknownHostException("h")), true))
        assertEquals("インターネット接続がオフラインのようです。", ListingErrorText.message(ApiError.Underlying(UnknownHostException("h")), false))
    }

    @Test
    fun feesUnavailable() {
        assertEquals("サーバー文言", ListingErrorText.message(ApiError.FeesEstimateUnavailable("サーバー文言"), false))
        assertEquals("この商品の手数料情報を取得できませんでした。", ListingErrorText.message(ApiError.FeesEstimateUnavailable(null), false))
    }

    @Test
    fun serverMessageForGateAndValidationStatuses() {
        assertEquals(
            "この機能はProプランでご利用いただけます。",
            ListingErrorText.message(http(403, """{"error":"plan_required","message":"この機能はProプランでご利用いただけます。"}"""), true),
        )
        assertEquals("priceは1以上の整数(円)で指定してください", ListingErrorText.message(http(400, json("priceは1以上の整数(円)で指定してください")), true))
        assertEquals("購入状態", ListingErrorText.message(http(401, json("購入状態")), false))
        assertEquals("基盤障害", ListingErrorText.message(http(503, json("基盤障害")), false))
    }

    @Test
    fun serverMessageIsCutAt200Chars() {
        val long = "あ".repeat(300)
        assertEquals("あ".repeat(200), ListingErrorText.message(http(400, json(long)), true))
    }

    @Test
    fun amazonFailureWrapsMessage() {
        val text = ListingErrorText.message(http(502, json("い".repeat(300))), true)
        assertTrue(text.startsWith("Amazonでの処理に失敗しました("))
        assertTrue(text.endsWith(")"))
        assertEquals("い".repeat(200), text.removePrefix("Amazonでの処理に失敗しました(").removeSuffix(")"))
    }

    @Test
    fun nonJsonOrEmptyMessageFallsBackToGenericServerError() {
        assertEquals(
            ListingErrorText.resultUnknownHttp(502),
            ListingErrorText.message(http(502, "<html>Bad Gateway</html>"), true),
        )
        assertEquals(
            "サーバーエラーが発生しました(502)。時間を空けてお試しください。",
            ListingErrorText.message(http(502, "<html>Bad Gateway</html>"), false),
        )
        assertEquals(
            "サーバーエラーが発生しました(403)。時間を空けてお試しください。",
            ListingErrorText.message(http(403, """{"error":"x","message":""}"""), true),
        )
        assertEquals(
            ListingErrorText.resultUnknownHttp(500),
            ListingErrorText.message(http(500, json("内部")), true),
        )
    }

    @Test
    fun decodingAndOthers() {
        assertEquals("応答の解析に失敗しました。", ListingErrorText.message(ApiError.Decoding(RuntimeException("x")), false))
        assertEquals("通信に失敗しました。時間を空けてお試しください。", ListingErrorText.message(RuntimeException("x"), true))
        assertEquals("通信に失敗しました。時間を空けてお試しください。", ListingErrorText.message(ApiError.InvalidResponse, true))
    }

    @Test
    fun rateLimitsUseDefaultMessageAndAbort() {
        val errors = listOf(
            ApiError.RateLimited(null),
            ApiError.QuotaExceeded(QuotaInfo(), null),
            ApiError.KeepaBusy(null),
        )
        for (e in errors) {
            assertEquals(e.message, ListingErrorText.message(e, true))
            assertTrue(ListingErrorText.abortsRun(e))
        }
    }

    @Test
    fun invalidBaseUrlUsesDefaultMessage() {
        assertEquals(ApiError.InvalidBaseUrl.message, ListingErrorText.message(ApiError.InvalidBaseUrl, true))
        assertEquals("サーバーURLが不正です。設定タブでURLを確認してください。", ListingErrorText.message(ApiError.InvalidBaseUrl, false))
    }

    @Test
    fun abortsRun() {
        assertTrue(ListingErrorText.abortsRun(ApiError.Underlying(SocketTimeoutException("t"))))
        assertTrue(ListingErrorText.abortsRun(ApiError.Underlying(UnknownHostException("h"))))
        assertTrue(ListingErrorText.abortsRun(ApiError.InvalidBaseUrl))
        for (s in listOf(401, 403, 503)) assertTrue("$s", ListingErrorText.abortsRun(http(s, "")))
        for (s in listOf(400, 502, 404, 500)) assertFalse("$s", ListingErrorText.abortsRun(http(s, "")))
        assertFalse(ListingErrorText.abortsRun(ApiError.FeesEstimateUnavailable(null)))
        assertFalse(ListingErrorText.abortsRun(ApiError.Decoding(RuntimeException("x"))))
    }

    // ---- 出品の POST の失敗が Amazon に届いたかもしれないか ----

    @Test
    fun submissionMayHaveReachedTable() {
        val notSent = listOf(
            ConnectException("c"), UnknownHostException("h"), NoRouteToHostException("r"),
            SSLHandshakeException("s"), SSLPeerUnverifiedException("p"),
        )
        for (cause in notSent) {
            assertFalse(ListingErrorText.submissionMayHaveReached(ApiError.Underlying(cause)))
            assertFalse(ListingErrorText.submissionMayHaveReached(ApiError.Underlying(IOException("outer", cause))))
        }
        for (cause in listOf(SocketTimeoutException("t"), InterruptedIOException("t"), IOException("eof"), java.net.SocketException("reset"))) {
            assertTrue(ListingErrorText.submissionMayHaveReached(ApiError.Underlying(cause)))
        }
        for (s in listOf(400, 401, 403, 429, 503)) {
            // アプリのサーバーの JSON(error あり)だけが「送っていない」。
            assertFalse("$s", ListingErrorText.submissionMayHaveReached(http(s, json("x"))))
            assertTrue("$s html", ListingErrorText.submissionMayHaveReached(http(s, "<html>x</html>")))
            assertTrue("$s {}", ListingErrorText.submissionMayHaveReached(http(s, "{}")))
            assertTrue("$s empty error", ListingErrorText.submissionMayHaveReached(http(s, """{"error":"","message":"m"}""")))
        }
        for (s in listOf(500, 502, 404, 504, 418)) assertTrue("$s", ListingErrorText.submissionMayHaveReached(http(s, "")))
        assertTrue(ListingErrorText.submissionMayHaveReached(ApiError.Decoding(RuntimeException("x"))))
        assertFalse(ListingErrorText.submissionMayHaveReached(ApiError.RateLimited(null)))
        assertFalse(ListingErrorText.submissionMayHaveReached(ApiError.QuotaExceeded(QuotaInfo(), null)))
        assertFalse(ListingErrorText.submissionMayHaveReached(ApiError.KeepaBusy(null)))
        assertFalse(ListingErrorText.submissionMayHaveReached(ApiError.InvalidBaseUrl))
        assertTrue(ListingErrorText.submissionMayHaveReached(RuntimeException("x")))
        assertTrue(ListingErrorText.submissionMayHaveReached(ApiError.InvalidResponse))
    }

    @Test
    fun submissionResultUnknownTexts() {
        val bad = "サーバーの応答を確認できませんでした。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。"
        assertEquals(bad, ListingErrorText.RESULT_UNKNOWN_BAD_RESPONSE)
        assertEquals(bad, ListingErrorText.message(ApiError.Decoding(RuntimeException("x")), true))
        assertEquals("応答の解析に失敗しました。", ListingErrorText.message(ApiError.Decoding(RuntimeException("x")), false))
        val http500 = "サーバーエラーが発生しました(500)。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。"
        assertEquals(http500, ListingErrorText.resultUnknownHttp(500))
        assertEquals(http500, ListingErrorText.message(http(500, json("内部")), true))
        assertEquals(
            "サーバーエラーが発生しました(502)。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。",
            ListingErrorText.message(http(502, "<html>x</html>"), true),
        )
        // JSON でない 403・429・503(基盤の応答)は届いたかもしれない。error ありで message が無いものは従来の文言。
        for (s in listOf(403, 429, 503)) {
            assertEquals(ListingErrorText.resultUnknownHttp(s), ListingErrorText.message(http(s, "<html>x</html>"), true))
            assertEquals(
                "サーバーエラーが発生しました($s)。時間を空けてお試しください。",
                ListingErrorText.message(http(s, """{"error":"x"}"""), true),
            )
        }
        // 502 でサーバーの message があるときは今のまま。
        assertEquals("Amazonでの処理に失敗しました(理由)", ListingErrorText.message(http(502, json("理由")), true))
        // 出品以外は従来の文言。
        assertEquals("サーバーエラーが発生しました(500)。時間を空けてお試しください。", ListingErrorText.message(http(500, ""), false))
        assertEquals("サーバーエラーが発生しました(502)。時間を空けてお試しください。", ListingErrorText.message(http(502, ""), false))
    }
}
