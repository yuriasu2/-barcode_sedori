package jp.sellira.sellerlens.api

import jp.sellira.sellerlens.ui.search.SearchErrorText
import kotlinx.serialization.Serializable
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

@Serializable
private data class ListingErrorBody(val error: String? = null, val message: String? = null)

/** 出品まわり(手数料見積り・出品制限・出品)の失敗を画面に出す日本語にする。秘密値・応答の全文は出さない。 */
object ListingErrorText {
    const val RESULT_UNKNOWN =
        "通信がタイムアウトしました。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。"

    /** 要求を送ったあとに接続が切れた(届いたかどうか分からない)。 */
    const val RESULT_UNKNOWN_DISCONNECTED =
        "通信が途切れました。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。"

    /** 2xx だが応答を解釈できなかった(処理は終わっているかもしれない)。 */
    const val RESULT_UNKNOWN_BAD_RESPONSE =
        "サーバーの応答を確認できませんでした。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。"

    /** サーバーが Amazon へ送ったあとの失敗かもしれない HTTP エラー。 */
    fun resultUnknownHttp(status: Int): String =
        "サーバーエラーが発生しました($status)。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。"

    private const val MAX_SERVER_MESSAGE = 200

    /** 画面に出す文言。秘密値・応答の全文は含めない。 */
    fun message(error: Throwable, isSubmission: Boolean): String = when (error) {
        is ApiError.Underlying -> when {
            !isSubmission -> SearchErrorText.message(error)
            // 要求を送っていないと言い切れる失敗は、普通の通信失敗の文言。
            causes(error).any { it in NOT_SENT } -> SearchErrorText.message(error)
            causes(error).any { it is InterruptedIOException } -> RESULT_UNKNOWN
            else -> RESULT_UNKNOWN_DISCONNECTED
        }
        is ApiError.DangerousGoodsUnsupported -> error.message.orEmpty()
        is ApiError.FeesEstimateUnavailable -> error.serverMessage ?: "この商品の手数料情報を取得できませんでした。"
        is ApiError.Http -> httpMessage(error, isSubmission)
        is ApiError.Decoding -> if (isSubmission) RESULT_UNKNOWN_BAD_RESPONSE else "応答の解析に失敗しました。"
        is ApiError.RateLimited, is ApiError.QuotaExceeded, is ApiError.KeepaBusy, is ApiError.InvalidBaseUrl -> error.message.orEmpty()
        else -> "通信に失敗しました。時間を空けてお試しください。"
    }

    private val NOT_SENT = listOf(
        UnknownHostException::class, ConnectException::class, NoRouteToHostException::class,
        SSLHandshakeException::class, SSLPeerUnverifiedException::class,
    )

    private operator fun List<kotlin.reflect.KClass<out Throwable>>.contains(t: Throwable) = any { it.isInstance(t) }

    /** 原因の連なり(循環しても止まる)。 */
    private fun causes(error: Throwable): List<Throwable> {
        val result = ArrayList<Throwable>()
        var current: Throwable? = error.cause
        while (current != null && result.size < 10 && result.none { it === current }) {
            result += current
            current = current.cause
        }
        return result
    }

    private fun httpMessage(error: ApiError.Http, isSubmission: Boolean): String {
        val serverMessage = serverMessageOf(error.body)
        return when {
            serverMessage != null && error.status in listOf(400, 401, 403, 503) -> serverMessage
            serverMessage != null && error.status == 502 -> "Amazonでの処理に失敗しました($serverMessage)"
            isSubmission && submissionMayHaveReached(error) -> resultUnknownHttp(error.status)
            else -> "サーバーエラーが発生しました(${error.status})。時間を空けてお試しください。"
        }
    }

    /**
     * 出品の POST を始めたあとの失敗が、Amazon に届いたかもしれないか(true なら出品された可能性がある)。
     * 送っていない・サーバーが Amazon へ送る前に断った、と言えるものだけ false。
     */
    fun submissionMayHaveReached(error: Throwable): Boolean = when (error) {
        is ApiError.Underlying -> causes(error).none { it in NOT_SENT }
        // 「送っていない」と言えるのは、アプリのサーバー自身が(error つきの JSON で)断ったときだけ。基盤の 503・429 などは届いたかもしれない。
        is ApiError.Http -> !(error.status in listOf(400, 401, 403, 429, 503) && isAppServerJson(error.body))
        is ApiError.Decoding -> true
        // サーバーが Amazon へ送る前に断った(届いていない)。
        is ApiError.DangerousGoodsUnsupported -> false
        is ApiError.RateLimited, is ApiError.QuotaExceeded, is ApiError.KeepaBusy, is ApiError.InvalidBaseUrl -> false
        else -> true
    }

    private fun isAppServerJson(body: String): Boolean {
        val code = runCatching { apiJson.decodeFromString(ListingErrorBody.serializer(), body).error }.getOrNull()
        return !code.isNullOrEmpty()
    }

    /** 本文が JSON で `message` が空でないとき、その先頭 200 文字。 */
    private fun serverMessageOf(body: String): String? {
        val message = runCatching { apiJson.decodeFromString(ListingErrorBody.serializer(), body).message }.getOrNull()
        return message?.takeIf { it.isNotEmpty() }?.take(MAX_SERVER_MESSAGE)
    }

    /** 一括出品を止めるべき失敗か(その商品に固有でない失敗)。 */
    fun abortsRun(error: Throwable): Boolean = when (error) {
        is ApiError.Underlying, is ApiError.InvalidBaseUrl -> true
        is ApiError.Http -> error.status in listOf(401, 403, 503)
        is ApiError.RateLimited, is ApiError.QuotaExceeded, is ApiError.KeepaBusy -> true
        else -> false
    }
}
