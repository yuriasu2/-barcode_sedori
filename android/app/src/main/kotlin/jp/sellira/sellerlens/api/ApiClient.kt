package jp.sellira.sellerlens.api

import jp.sellira.sellerlens.models.AdminQuotaResetResult
import jp.sellira.sellerlens.models.AdsResponse
import jp.sellira.sellerlens.models.DangerousGoodsInfo
import jp.sellira.sellerlens.models.GraphData
import jp.sellira.sellerlens.models.FeesEstimateResult
import jp.sellira.sellerlens.models.KeepaTestResult
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.ListingRestrictionsResult
import jp.sellira.sellerlens.models.ListingSubmissionRequest
import jp.sellira.sellerlens.models.ListingSubmissionResult
import jp.sellira.sellerlens.models.NoticeResponse
import jp.sellira.sellerlens.models.QuotaInfo
import jp.sellira.sellerlens.models.SearchResult
import jp.sellira.sellerlens.models.ServerNotice
import jp.sellira.sellerlens.models.SpApiTestResult
import jp.sellira.sellerlens.store.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 知らない項目は無視する。null が来た非 null 項目は既定値に倒す(iOS の decodeIfPresent ?? と同じ)。 */
internal val apiJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

/** 429/502 のエラー本文。iOS の QuotaExceededBody と同じ。 */
@Serializable
private data class ErrorBody(
    val error: String? = null,
    val message: String? = null,
    val quota: QuotaInfo? = null,
)

@Serializable
private data class AdEventBody(val slot: String, val adId: String, val kind: String)

private class RawResponse(val status: Int, val body: String)

/**
 * サーバーとの通信を担うクライアント(iOS 版 APIClient と同じ契約)。
 * 設定(サーバーURL、トークン、キー)はリクエストのたびに読む。
 * すべての suspend 関数はメインスレッドから呼べる(通信と本文の読み取りは OkHttp のスレッド、
 * JSON の解析は Dispatchers.Default で行う)。呼び出し側のコルーチンがキャンセルされると
 * 実行中の OkHttp の呼び出しも取り消す。ログは出さない(ヘッダー値・本文を残さないため)。
 */
class ApiClient(
    private val settings: SettingsStore,
    private val deviceId: String,
    private val authorizer: BillingAuthorizer = NoBillingAuthorizer,
    private val isProCached: () -> Boolean = { false },
    private val http: OkHttpClient = defaultHttpClient(),
    /** 出品(POST /api/listings)の応答を待つ上限。Amazon 側の再試行で 10 秒を超えることがあるため既定は 60 秒。 */
    private val submitReadTimeoutMs: Long = 60_000,
) {
    /** GET /api/search?code={13桁} */
    suspend fun search(code: String): SearchResult =
        perform("GET", "/api/search", listOf("code" to code), serializer = SearchResult.serializer())

    /** GET /api/graph-data?asin={ASIN}(Pro 限定) */
    suspend fun graphData(asin: String): GraphData =
        perform("GET", "/api/graph-data", listOf("asin" to asin), serializer = GraphData.serializer())

    /** GET /api/quota */
    suspend fun quota(): QuotaInfo =
        perform("GET", "/api/quota", serializer = QuotaInfo.serializer())

    /** GET /api/spapi/test — 連携の接続テスト(連携のヘッダーは共通処理で付く)。 */
    suspend fun spapiTest(): SpApiTestResult =
        perform("GET", "/api/spapi/test", serializer = SpApiTestResult.serializer())

    /** GET /api/keepa-test — Keepa キーの接続テスト(Pro で保存済みのキーがあるときだけヘッダーが付く)。 */
    suspend fun keepaTest(): KeepaTestResult =
        perform("GET", "/api/keepa-test", serializer = KeepaTestResult.serializer())

    /** GET /api/ads?platform=android — サーバー管理型広告の配信設定(認証不要)。 */
    suspend fun fetchAds(): AdsResponse =
        perform("GET", "/api/ads", listOf("platform" to "android"), serializer = AdsResponse.serializer())

    /** GET /api/notice — 無ければ null。 */
    suspend fun fetchNotice(): ServerNotice? =
        perform("GET", "/api/notice", serializer = NoticeResponse.serializer()).notice

    /**
     * POST /api/ads/event — 広告の表示/クリックを計測する。応答の本文は使わず(204 もある)、
     * ステータスだけ確認する。iOS と同じく課金認証は付けない。
     */
    suspend fun sendAdEvent(slot: String, adId: String, kind: String) {
        val body = apiJson.encodeToString(AdEventBody.serializer(), AdEventBody(slot, adId, kind))
        val raw = exchange("POST", "/api/ads/event", emptyList(), jsonBody(body), useAuthorizer = false)
        if (raw.status !in 200..299) throw ApiError.InvalidResponse
    }

    /**
     * GET /health で疎通を確認する。iOS とは意図的に違い、/api/search は呼ばない
     * (検索は Keepa のトークンと無料枠を消費するため)。課金認証は付けない。
     */
    suspend fun testConnection() {
        val raw = exchange("GET", "/health", emptyList(), null, useAuthorizer = false)
        if (raw.status !in 200..299) throw ApiError.Http(raw.status, "")
    }

    /** GET /api/fees-estimate — Amazon の手数料見積り(Pro・連携が必要)。 */
    suspend fun feesEstimate(asin: String, price: Int, shipping: Int, fba: Boolean): FeesEstimateResult =
        perform(
            "GET", "/api/fees-estimate",
            listOf("asin" to asin, "price" to price.toString(), "shipping" to shipping.toString(), "fba" to if (fba) "1" else "0"),
            serializer = FeesEstimateResult.serializer(),
        )

    /** GET /api/listings/restrictions — 出品制限の確認(Pro・連携が必要)。 */
    suspend fun listingRestrictions(asin: String, condition: ListingConditionType): ListingRestrictionsResult =
        perform(
            "GET", "/api/listings/restrictions",
            listOf("asin" to asin, "condition" to condition.wire),
            serializer = ListingRestrictionsResult.serializer(),
        )

    /** GET /api/listings/dangerous-goods — カタログ上の電池・危険物の情報(Pro・連携が必要)。 */
    suspend fun dangerousGoodsInfo(asin: String): DangerousGoodsInfo =
        perform(
            "GET", "/api/listings/dangerous-goods",
            listOf("asin" to asin),
            serializer = DangerousGoodsInfo.serializer(),
        )

    /**
     * POST /api/listings — 出品する(Pro・連携が必要)。応答の読み取りは長め(submitReadTimeoutMs)に待つ。
     * 401 でも送り直さない(出品が Amazon に届いている可能性があるため)。
     */
    suspend fun submitListing(request: ListingSubmissionRequest): ListingSubmissionResult {
        val body = apiJson.encodeToString(ListingSubmissionRequest.serializer(), request)
        val raw = exchange("POST", "/api/listings", emptyList(), jsonBody(body), useAuthorizer = true, client = submitHttpClient())
        return withContext(Dispatchers.Default) { interpret(raw, ListingSubmissionResult.serializer()) }
    }

    /**
     * 出品用の派生クライアント(読み取りを長く待つ)。元のクライアントの接続プールを共有しない・待機中の接続を持たない
     * プールを使う(直前の GET の古い接続を POST が拾い、再送しないために即失敗するのを防ぐ)。
     * 1 つだけ作って使い回す。テストで設定を確かめるため internal。
     */
    internal fun submitHttpClient(): OkHttpClient = submitClient

    private val submitClient: OkHttpClient by lazy {
        http.newBuilder()
            .readTimeout(submitReadTimeoutMs, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .build()
    }

    /** POST /api/admin/quota-reset — 開発者向け。トークンは呼び出し側が渡す(ソースに持たない)。 */
    suspend fun resetQuota(adminToken: String): QuotaInfo =
        perform(
            "POST", "/api/admin/quota-reset",
            extraHeaders = mapOf("X-Admin-Token" to adminToken),
            serializer = AdminQuotaResetResult.serializer(),
        ).quota

    private suspend fun <T> perform(
        method: String,
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        extraHeaders: Map<String, String> = emptyMap(),
        serializer: KSerializer<T>,
    ): T {
        val body = if (method == "POST") EMPTY_BODY else null
        val raw = exchange(method, path, query, body, useAuthorizer = true, extraHeaders = extraHeaders)
        return withContext(Dispatchers.Default) { interpret(raw, serializer) }
    }

    private fun <T> interpret(raw: RawResponse, serializer: KSerializer<T>): T {
        if (raw.status !in 200..299) throw mapError(raw)
        return try {
            apiJson.decodeFromString(serializer, raw.body)
        } catch (e: Exception) {
            throw ApiError.Decoding(e)
        }
    }

    /** 429/502 の既知のエラー本文を専用エラーへ。読めない・知らない本文は Http(status, body)。 */
    private fun mapError(raw: RawResponse): ApiError {
        val parsed = runCatching { apiJson.decodeFromString(ErrorBody.serializer(), raw.body) }.getOrNull()
        if (parsed != null) {
            if (raw.status == 429) {
                when (parsed.error) {
                    "quota_exceeded" -> return ApiError.QuotaExceeded(parsed.quota, parsed.message)
                    "keepa_busy" -> return ApiError.KeepaBusy(parsed.message)
                    "rate_limited" -> return ApiError.RateLimited(parsed.message)
                }
            }
            if (raw.status == 422 && parsed.error == "dangerous_goods_unsupported") {
                return ApiError.DangerousGoodsUnsupported(parsed.message?.takeIf { it.isNotEmpty() })
            }
            if (raw.status == 502 && parsed.error == "fees_estimate_unavailable") {
                return ApiError.FeesEstimateUnavailable(parsed.message)
            }
        }
        return ApiError.Http(raw.status, raw.body)
    }

    /**
     * 1回の通信(必要なら 401 の再送を含む)。ネットワーク失敗は Underlying、キャンセルはそのまま伝える。
     * GET だけ 401 で再送する(POST は出品等が Amazon に届いている可能性があるため再送しない)。
     */
    private suspend fun exchange(
        method: String,
        path: String,
        query: List<Pair<String, String>>,
        body: RequestBody?,
        useAuthorizer: Boolean,
        extraHeaders: Map<String, String> = emptyMap(),
        client: OkHttpClient = http,
    ): RawResponse {
        val base = buildRequest(method, path, query, body, extraHeaders)
        try {
            val auth = if (useAuthorizer) authorizer.authorization(force = false) else emptyMap()
            val first = call(withHeaders(base, auth), client)
            if (useAuthorizer && first.status == 401 && method == "GET") {
                // 古い認証ヘッダーは付け直さない(base には元から付いていない)。
                val forced = authorizer.authorization(force = true)
                return call(withHeaders(base, forced), client)
            }
            return first
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            // IOException(接続失敗・タイムアウト・取り消し)や認証取得の失敗など
            throw ApiError.Underlying(e)
        }
    }

    private fun buildRequest(
        method: String,
        path: String,
        query: List<Pair<String, String>>,
        body: RequestBody?,
        extraHeaders: Map<String, String>,
    ): Request {
        val builder = Request.Builder().url(buildUrl(path, query)).method(method, body)
        builder.header("Accept", "application/json")
        builder.header("X-Device-Id", deviceId)
        // 設定由来の秘密値は、前後の空白を除いて送る。ヘッダーに使えない値は、そのヘッダーだけ付けずに送る
        // (リクエスト全体は失敗させない)。リフレッシュトークンを付けないときはセラーIDも付けない。
        if (settings.isSpApiLinkUsable) {
            val token = settings.spapiRefreshToken.value.trim()
            if (isLegalHeaderValue(token)) {
                builder.header("X-Spapi-Refresh-Token", token)
                val sellerId = settings.spapiSellerId.value.trim()
                if (sellerId.isNotEmpty() && isLegalHeaderValue(sellerId)) {
                    builder.header("X-Spapi-Seller-Id", sellerId)
                }
            }
        }
        if (isProCached() && settings.isKeepaKeyUsable) {
            val key = settings.keepaApiKey.value.trim()
            if (key.isNotEmpty() && isLegalHeaderValue(key)) builder.header("X-Keepa-Key", key)
        }
        for ((name, value) in extraHeaders) safeHeader(builder, name, value)
        return builder.build()
    }

    private fun withHeaders(base: Request, headers: Map<String, String>): Request {
        if (headers.isEmpty()) return base
        val builder = base.newBuilder()
        for ((name, value) in headers) safeHeader(builder, name, value)
        return builder.build()
    }

    /**
     * ヘッダー値に使えない文字(改行や非 ASCII)があると OkHttp は値を含むメッセージで例外にする。
     * 秘密値を例外メッセージ(画面・ログ)に出さないよう、名前だけを含む例外に置き換える。
     */
    private fun safeHeader(builder: Request.Builder, name: String, value: String) {
        try {
            builder.header(name, value)
        } catch (_: IllegalArgumentException) {
            throw ApiError.Underlying(IllegalArgumentException("$name に使えない文字が含まれています。"))
        }
    }

    /** OkHttp が値に課す規則と同じ(タブか、空白から ~ までの印字可能な ASCII)。値は例外にも出力にも載せない。 */
    private fun isLegalHeaderValue(value: String): Boolean =
        value.all { it == '\t' || it in '\u0020'..'\u007e' }

    /** 設定のサーバーURL(前後の空白を除く)に、末尾スラッシュを重ねずエンドポイントを連結する。 */
    private fun buildUrl(path: String, query: List<Pair<String, String>>): HttpUrl {
        val base = settings.serverURLString.value.trim().toHttpUrlOrNull() ?: throw ApiError.InvalidBaseUrl
        // toHttpUrlOrNull は http/https 以外を受け付けず、ホストが空のものも拒否する。
        val segments = base.encodedPathSegments.filter { it.isNotEmpty() } +
            path.split('/').filter { it.isNotEmpty() }
        val builder = base.newBuilder()
            .encodedPath("/" + segments.joinToString("/"))
            .query(null)
            .fragment(null)
        for ((name, value) in query) builder.addQueryParameter(name, value)
        return builder.build()
    }

    private suspend fun call(request: Request, client: OkHttpClient): RawResponse {
        val call = client.newCall(request)
        return call.awaitRaw()
    }

    companion object {
        private val EMPTY_BODY: RequestBody = ByteArray(0).toRequestBody()
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()

        private fun jsonBody(json: String): RequestBody = json.toRequestBody(JSON_MEDIA_TYPE)

        /** 接続・読み取り・書き込みとも 10 秒。 */
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            // 転送しない。OkHttp はクロスホストの転送で Authorization しか外さず、
            // X-Spapi-Refresh-Token などの秘密値が付いたまま転送先へ届いてしまう(API は転送しない)。
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}

/**
 * 呼び出しを非同期で実行し、本文まで OkHttp のスレッドで読む(メインスレッドをふさがない)。
 * コルーチンがキャンセルされたら呼び出しを取り消す(本文の読み取り中も含む)。
 */
private suspend fun Call.awaitRaw(): RawResponse = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val raw = try {
                    response.use { RawResponse(it.code, it.body.string()) }
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(e)
                    return
                }
                if (cont.isActive) cont.resume(raw)
            }
        },
    )
}
