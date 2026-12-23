package jp.sellira.sellerlens.billing

import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.api.apiJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** セッション作成の応答。値は秘密なので toString に出さない。 */
@Serializable
data class SessionReply(val session: String, val appAccountToken: String) {
    override fun toString(): String = "SessionReply(redacted)"
}

/** verify / refresh / code/redeem の応答。トークンは秘密なので toString に出さない。 */
@Serializable
data class GrantReply(
    val pro: Boolean,
    val provisional: Boolean = false,
    val expiresAt: Long = 0,
    val accessToken: String? = null,
    val refreshToken: String,
) {
    override fun toString(): String = "GrantReply(pro=$pro, redacted)"
}

/** 課金 API の失敗。文言・値にはクラス名・パス・ステータス・許可リストのコードだけを載せる。 */
sealed class BillingApiError : Exception() {
    /** [kind] は例外のクラス名だけ。 */
    data class Network(val kind: String) : BillingApiError()

    data class Http(val path: String, val status: Int, val code: String?) : BillingApiError()
}

/** サーバーの課金 API(billing 系の経路)。端末識別子・Amazon 連携・Keepa のヘッダーは付けない。 */
class BillingApi(
    private val baseUrl: () -> String,
    http: OkHttpClient = ApiClient.defaultHttpClient(),
) {
    // サーバーが Google へ問い合わせるため、読み取りだけ 30 秒にする。
    private val http: OkHttpClient = http.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()

    suspend fun createSession(): SessionReply = post(
        "/api/billing/session",
        null,
        buildJsonObject { put("platform", JsonPrimitive("android")) },
        SessionReply.serializer(),
    )

    suspend fun verifyGoogle(session: String, purchaseToken: String): GrantReply = post(
        "/api/billing/google/verify",
        session,
        buildJsonObject { put("purchaseToken", JsonPrimitive(purchaseToken)) },
        GrantReply.serializer(),
    )

    suspend fun refresh(session: String, refreshToken: String): GrantReply = post(
        "/api/billing/refresh",
        session,
        buildJsonObject { put("refreshToken", JsonPrimitive(refreshToken)) },
        GrantReply.serializer(),
    )

    suspend fun redeemCode(session: String, code: String): GrantReply = post(
        "/api/billing/code/redeem",
        session,
        buildJsonObject { put("code", JsonPrimitive(code)) },
        GrantReply.serializer(),
    )

    private suspend fun <T> post(path: String, session: String?, body: JsonObject, serializer: KSerializer<T>): T {
        val url = buildUrl(path) ?: throw BillingApiError.Network("InvalidBaseUrl")
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(JSON))
        if (session != null) builder.header("X-Billing-Session", session)
        val raw = try {
            http.newCall(builder.build()).awaitBody()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw BillingApiError.Network(e::class.java.simpleName ?: "Exception")
        }
        if (raw.status != 200) throw BillingApiError.Http(path, raw.status, allowListedCode(raw.body))
        return try {
            apiJson.decodeFromString(serializer, raw.body)
        } catch (e: Exception) {
            throw BillingApiError.Http(path, 200, null)
        }
    }

    /** 本文の `error` が許可リストにあるときだけ返す。`message` は読まない。 */
    private fun allowListedCode(body: String): String? = try {
        val code = (apiJson.parseToJsonElement(body) as? JsonObject)?.get("error")?.jsonPrimitive?.contentOrNull
        code?.takeIf { it in ALLOWED_CODES }
    } catch (_: Exception) {
        null
    }

    private fun buildUrl(path: String): HttpUrl? {
        val base = baseUrl().trim().toHttpUrlOrNull() ?: return null
        val segments = base.encodedPathSegments.filter { it.isNotEmpty() } +
            path.split('/').filter { it.isNotEmpty() }
        return base.newBuilder()
            .encodedPath("/" + segments.joinToString("/"))
            .query(null)
            .fragment(null)
            .build()
    }

    private class Raw(val status: Int, val body: String)

    private suspend fun Call.awaitBody(): Raw = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val raw = try {
                        response.use { Raw(it.code, it.body.string()) }
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resumeWithException(e)
                        return
                    }
                    if (cont.isActive) cont.resume(raw)
                }
            },
        )
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        val ALLOWED_CODES = setOf(
            "invalid_purchase", "purchase_not_found", "invalid_environment",
            "billing_unavailable", "billing_unauthorized", "billing_rate_limited", "invalid_code",
        )
    }
}
