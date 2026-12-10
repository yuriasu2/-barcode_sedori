package jp.sellira.sellerlens.ui.search

import jp.sellira.sellerlens.api.ApiError
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** 検索の失敗を画面に出す短い日本語にする。応答本文や英語の例外メッセージは出さない。 */
object SearchErrorText {
    private const val GENERIC = "通信に失敗しました。時間を空けてお試しください。"

    /**
     * [sentWithAmazonLink] は、その検索を送った時点で連携トークンを付けて送ったか
     * (連携を拒否されたときサーバーは 502 を返すので、その場合だけ接続テストへ誘導する)。
     */
    fun message(error: Throwable, sentWithAmazonLink: Boolean = false): String = when (error) {
        is ApiError.Underlying -> when (error.cause) {
            is UnknownHostException -> "インターネット接続がオフラインのようです。"
            is SocketTimeoutException -> "要求がタイムアウトになりました。"
            is ConnectException, is NoRouteToHostException -> "サーバーに接続できませんでした。"
            is SSLException -> "サーバーとの安全な接続を確立できませんでした。"
            else -> GENERIC
        }
        is ApiError.Http -> when (error.status) {
            429 -> "本日の無料スキャン上限に達しました。Proにアップグレードすると無制限に使えます。"
            502 -> if (sentWithAmazonLink) {
                "サーバーエラーが発生しました(502)。時間を空けてお試しください。" +
                    "続く場合は、設定の「Amazon連携」で接続テストをお試しください。"
            } else {
                "サーバーエラーが発生しました(502)。時間を空けてお試しください。"
            }
            in 500..599 -> "サーバーエラーが発生しました(${error.status})。時間を空けてお試しください。"
            else -> "サーバーエラー(${error.status})"
        }
        is ApiError.Decoding -> "応答の解析に失敗しました。"
        is ApiError.InvalidBaseUrl, is ApiError.InvalidResponse, is ApiError.RateLimited,
        is ApiError.KeepaBusy, is ApiError.QuotaExceeded,
        -> error.message ?: GENERIC
        else -> GENERIC
    }
}
