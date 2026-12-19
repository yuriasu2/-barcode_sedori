package jp.sellira.sellerlens.api

import jp.sellira.sellerlens.models.DangerousGoodsDeclaration
import jp.sellira.sellerlens.models.QuotaInfo

/** サーバー通信のエラー。message は iOS 版 APIClientError.errorDescription と同じ日本語。 */
sealed class ApiError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    object InvalidBaseUrl : ApiError("サーバーURLが不正です。設定タブでURLを確認してください。")

    object InvalidResponse : ApiError("サーバーからの応答が不正です。")

    class Http(val status: Int, val body: String) : ApiError("サーバーエラー($status): $body")

    /**
     * 2xx の応答を読み取れなかった。kotlinx.serialization の例外メッセージには入力 JSON の抜粋が
     * 入ることがあるため、メッセージには抜粋(「JSON input:」以降)を含めない。
     */
    class Decoding(cause: Throwable) :
        ApiError("応答の解析に失敗しました: ${cause.message.orEmpty().substringBefore("\nJSON input")}", cause)

    class Underlying(cause: Throwable) : ApiError(cause.message ?: cause.toString(), cause)

    /** 無料枠の上限超過(HTTP 429, error == "quota_exceeded")。 */
    class QuotaExceeded(val quota: QuotaInfo?, val serverMessage: String?) :
        ApiError(serverMessage ?: "本日の無料スキャン上限に達しました。")

    /** Keepa 混雑(HTTP 429, error == "keepa_busy")。 */
    class KeepaBusy(val serverMessage: String?) :
        ApiError(serverMessage ?: "混み合っているので時間を空けてお試しください。")

    /** IP レート制限(HTTP 429, error == "rate_limited")。 */
    class RateLimited(val serverMessage: String?) :
        ApiError(serverMessage ?: "アクセスが集中しています。しばらく時間を空けてお試しください。")

    /** FBA 手数料見積り不可(HTTP 502, error == "fees_estimate_unavailable")。 */
    class FeesEstimateUnavailable(val serverMessage: String?) :
        ApiError(serverMessage ?: "この商品の手数料情報を取得できませんでした。")

    /** 電池・危険物ありの FBA 出品を拒否された(HTTP 422, error == "dangerous_goods_unsupported")。 */
    class DangerousGoodsUnsupported(val serverMessage: String?) :
        ApiError(serverMessage ?: DangerousGoodsDeclaration.UNSUPPORTED_MESSAGE)
}
