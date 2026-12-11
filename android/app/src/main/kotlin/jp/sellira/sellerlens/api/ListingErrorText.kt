package jp.sellira.sellerlens.api

import jp.sellira.sellerlens.ui.search.SearchErrorText
import kotlinx.serialization.Serializable
import java.io.InterruptedIOException

@Serializable
private data class ListingErrorBody(val message: String? = null)

/** 出品まわり(手数料見積り・出品制限・出品)の失敗を画面に出す日本語にする。秘密値・応答の全文は出さない。 */
object ListingErrorText {
    const val RESULT_UNKNOWN =
        "通信がタイムアウトしました。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。"

    private const val MAX_SERVER_MESSAGE = 200

    /** 画面に出す文言。秘密値・応答の全文は含めない。 */
    fun message(error: Throwable, isSubmission: Boolean): String = when (error) {
        is ApiError.Underlying ->
            if (isSubmission && error.cause is InterruptedIOException) RESULT_UNKNOWN else SearchErrorText.message(error)
        is ApiError.FeesEstimateUnavailable -> error.serverMessage ?: "この商品の手数料情報を取得できませんでした。"
        is ApiError.Http -> httpMessage(error)
        is ApiError.Decoding -> "応答の解析に失敗しました。"
        is ApiError.RateLimited, is ApiError.QuotaExceeded, is ApiError.KeepaBusy, is ApiError.InvalidBaseUrl -> error.message.orEmpty()
        else -> "通信に失敗しました。時間を空けてお試しください。"
    }

    private fun httpMessage(error: ApiError.Http): String {
        val serverMessage = serverMessageOf(error.body)
        return when {
            serverMessage != null && error.status in listOf(400, 401, 403, 503) -> serverMessage
            serverMessage != null && error.status == 502 -> "Amazonでの処理に失敗しました($serverMessage)"
            else -> "サーバーエラーが発生しました(${error.status})。時間を空けてお試しください。"
        }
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
