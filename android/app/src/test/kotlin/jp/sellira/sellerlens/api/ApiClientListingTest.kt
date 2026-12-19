package jp.sellira.sellerlens.api

import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.models.DangerousGoodsDeclaration
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.ListingSubmissionRequest
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.testutil.shutdownForTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class ApiClientListingTest {
    private lateinit var server: MockWebServer
    private lateinit var settings: SettingsStore
    private lateinit var prefs: InMemoryKeyValueStore
    private lateinit var secure: InMemorySecureStore
    private val httpClients = mutableListOf<OkHttpClient>()

    private val token = "fake-refresh-token-secret"
    private val seller = "A000FAKESELLERSECRET"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        prefs = InMemoryKeyValueStore()
        secure = InMemorySecureStore()
        settings = newSettings()
        settings.setServerURLString(server.url("/").toString())
    }

    private fun newSettings() = SettingsStore(prefs, secure, isDebug = true, io = Dispatchers.Unconfined)

    private fun link() {
        secure.set("spapi.refreshToken", token)
        secure.set("spapi.sellerId", seller)
        prefs.put("settings.spapiLinkEnabled", true)
        settings = newSettings()
        settings.setServerURLString(server.url("/").toString())
    }

    @After
    fun tearDown() {
        httpClients.forEach { it.shutdownForTest() }
        try {
            server.close()
        } catch (_: Exception) {
        }
    }

    private class RecordingAuthorizer(
        private val normal: Map<String, String> = emptyMap(),
        private val forced: Map<String, String> = emptyMap(),
    ) : BillingAuthorizer {
        val calls = CopyOnWriteArrayList<Boolean>()
        override suspend fun authorization(force: Boolean): Map<String, String> {
            calls += force
            return if (force) forced else normal
        }
    }

    private val billing = mapOf("Authorization" to "Bearer tok-a", "X-Billing-Session" to "sess-1")

    private fun client(
        authorizer: BillingAuthorizer = RecordingAuthorizer(billing),
        http: OkHttpClient = ApiClient.defaultHttpClient(),
        submitReadTimeoutMs: Long = 60_000,
    ): ApiClient {
        httpClients += http
        return ApiClient(settings, "device-test-1", authorizer, { true }, http, submitReadTimeoutMs)
    }

    private fun ok(body: String = "{}", code: Int = 200) =
        MockResponse.Builder().code(code).body(body).build()

    private fun next(): RecordedRequest =
        checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "リクエストが来ない" }

    private fun request() = ListingSubmissionRequest(
        asin = "B00TEST", sku = "SKU-1", conditionType = "used_good", price = 1500,
        quantity = 2, conditionNote = "メモ", fulfillmentChannel = "DEFAULT",
    )

    private val feesJson =
        """{"total":300,"breakdown":[{"type":"referral","label":"販売手数料","amount":225},{"type":"fba","label":"FBA手数料","amount":75}]}"""

    @Test
    fun feesEstimateSendsQueryAndParses() {
        server.enqueue(ok(feesJson))
        server.enqueue(ok(feesJson))
        val r = runBlocking { client().feesEstimate("B00TEST", 1500, 300, true) }
        assertEquals(300, r.total)
        assertEquals(2, r.breakdown.size)
        assertEquals("fba", r.breakdown[1].type)
        val req = next()
        assertEquals("GET", req.method)
        assertEquals("/api/fees-estimate?asin=B00TEST&price=1500&shipping=300&fba=1", req.url.encodedPath + "?" + req.url.encodedQuery)
        runBlocking { client().feesEstimate("B00TEST", 1500, 300, false) }
        assertEquals("fba=0", next().url.encodedQuery!!.substringAfterLast("&"))
    }

    @Test
    fun restrictionsSendsWireCondition() {
        server.enqueue(ok("""{"restricted":true,"message":"理由","approvalUrl":"https://example.com/a"}"""))
        server.enqueue(ok("""{"restricted":false,"message":null,"approvalUrl":null}"""))
        val c = client()
        val r1 = runBlocking { c.listingRestrictions("B00TEST", ListingConditionType.USED_VERY_GOOD) }
        assertTrue(r1.restricted)
        assertEquals("理由", r1.message)
        assertEquals("https://example.com/a", r1.approvalUrl)
        val req = next()
        assertEquals("/api/listings/restrictions", req.url.encodedPath)
        assertEquals("B00TEST", req.url.queryParameter("asin"))
        assertEquals("used_very_good", req.url.queryParameter("condition"))
        val r2 = runBlocking { c.listingRestrictions("B00TEST", ListingConditionType.NEW_NEW) }
        assertFalse(r2.restricted)
        assertNull(r2.message)
        assertNull(r2.approvalUrl)
    }

    @Test
    fun dangerousGoodsInfoGetsWithAsinQuery() {
        server.enqueue(ok("""{"batteriesRequired":true,"hazmat":"not_applicable","productType":"HEADPHONES","caution":false}"""))
        val info = runBlocking { client().dangerousGoodsInfo("B00TEST") }
        assertEquals(true, info.batteriesRequired)
        assertEquals("not_applicable", info.hazmat)
        assertEquals("HEADPHONES", info.productType)
        assertFalse(info.caution)
        val req = next()
        assertEquals("GET", req.method)
        assertEquals("/api/listings/dangerous-goods", req.url.encodedPath)
        assertEquals("asin=B00TEST", req.url.encodedQuery)
    }

    @Test
    fun submit422DangerousGoodsUnsupportedUsesServerMessage() {
        server.enqueue(ok("""{"error":"dangerous_goods_unsupported","message":"サーバーの案内文"}""", 422))
        val e = try {
            runBlocking { client().submitListing(request()) }
            null
        } catch (e: ApiError) {
            e
        }
        assertTrue(e is ApiError.DangerousGoodsUnsupported)
        assertEquals("サーバーの案内文", e!!.message)
        assertEquals("サーバーの案内文", (e as ApiError.DangerousGoodsUnsupported).serverMessage)
        assertEquals(
            "電池・危険物を含む商品はアプリからFBA出品できません。セラーセントラルから出品してください。",
            ApiError.DangerousGoodsUnsupported(null).message,
        )
    }

    @Test
    fun submit422OtherErrorStaysHttp() {
        server.enqueue(ok("""{"error":"something_else","message":"別の理由"}""", 422))
        val e = try {
            runBlocking { client().submitListing(request()) }
            null
        } catch (e: ApiError) {
            e
        }
        assertTrue(e is ApiError.Http)
        assertEquals(422, (e as ApiError.Http).status)
    }

    @Test
    fun submitRequestSerializesDangerousGoodsOnlyForFba() {
        val fba = request().copy(fulfillmentChannel = "AMAZON_JP", dangerousGoods = DangerousGoodsDeclaration.NONE)
        val fbaJson = apiJson.encodeToString(ListingSubmissionRequest.serializer(), fba)
        assertTrue(fbaJson, fbaJson.contains(""""dangerousGoods":{"hazmat":"none","batteries":"none"}"""))
        val selfJson = apiJson.encodeToString(ListingSubmissionRequest.serializer(), request())
        assertFalse(selfJson, selfJson.contains("dangerousGoods"))
    }

    @Test
    fun submitListingPostsJsonBody() {
        server.enqueue(ok("""{"status":"INVALID","submissionId":"s-1","issues":[{"code":"c","message":"m1","severity":"ERROR"}]}"""))
        val r = runBlocking { client().submitListing(request()) }
        assertEquals("INVALID", r.status)
        assertEquals(1, r.issues?.size)
        assertFalse(r.isAccepted)
        val req = next()
        assertEquals("POST", req.method)
        assertEquals("/api/listings", req.url.encodedPath)
        assertTrue(req.headers["Content-Type"]!!.startsWith("application/json"))
        val body = Json.parseToJsonElement(req.body!!.utf8()).jsonObject
        assertEquals("B00TEST", body.getValue("asin").jsonPrimitive.content)
        assertEquals("SKU-1", body.getValue("sku").jsonPrimitive.content)
        assertEquals("used_good", body.getValue("conditionType").jsonPrimitive.content)
        assertEquals(1500, body.getValue("price").jsonPrimitive.int)
        assertEquals(2, body.getValue("quantity").jsonPrimitive.int)
        assertEquals("メモ", body.getValue("conditionNote").jsonPrimitive.content)
        assertEquals("DEFAULT", body.getValue("fulfillmentChannel").jsonPrimitive.content)
    }

    @Test
    fun listingCallsCarryBillingAndLinkHeaders() {
        link()
        repeat(3) { server.enqueue(ok(if (it == 0) feesJson else if (it == 1) """{"restricted":false}""" else """{"status":"ACCEPTED"}""")) }
        val c = client()
        runBlocking {
            c.feesEstimate("B00TEST", 1000, 0, false)
            c.listingRestrictions("B00TEST", ListingConditionType.NEW_NEW)
            c.submitListing(request())
        }
        repeat(3) {
            val req = next()
            assertEquals("Bearer tok-a", req.headers["Authorization"])
            assertEquals("sess-1", req.headers["X-Billing-Session"])
            assertEquals(token, req.headers["X-Spapi-Refresh-Token"])
            assertEquals(seller, req.headers["X-Spapi-Seller-Id"])
        }
    }

    @Test
    fun unlinkedCallsOmitLinkHeaders() {
        server.enqueue(ok(feesJson))
        runBlocking { client().feesEstimate("B00TEST", 1000, 0, false) }
        val req = next()
        assertEquals("Bearer tok-a", req.headers["Authorization"])
        assertNull(req.headers["X-Spapi-Refresh-Token"])
        assertNull(req.headers["X-Spapi-Seller-Id"])
    }

    @Test
    fun getRetriesOnceOn401ButPostDoesNot() {
        val auth = RecordingAuthorizer(billing, mapOf("Authorization" to "Bearer tok-b", "X-Billing-Session" to "sess-1"))
        server.enqueue(ok("{}", 401))
        server.enqueue(ok(feesJson))
        val r = runBlocking { client(auth).feesEstimate("B00TEST", 1000, 0, false) }
        assertEquals(300, r.total)
        assertEquals("Bearer tok-a", next().headers["Authorization"])
        assertEquals("Bearer tok-b", next().headers["Authorization"])
        assertEquals(listOf(false, true), auth.calls.toList())

        val postAuth = RecordingAuthorizer(billing, mapOf("Authorization" to "Bearer tok-b"))
        server.enqueue(ok("""{"error":"billing_unauthorized","message":"x"}""", 401))
        val e = try {
            runBlocking { client(postAuth).submitListing(request()) }
            null
        } catch (e: ApiError) {
            e
        }
        assertEquals(401, (e as ApiError.Http).status)
        next()
        assertEquals(1, server.requestCount - 2)
        assertEquals(listOf(false), postAuth.calls.toList())
    }

    @Test
    fun submitListingUsesLongReadTimeout() {
        val seen = CopyOnWriteArrayList<Pair<String, Int>>()
        val http = ApiClient.defaultHttpClient().newBuilder()
            .addInterceptor(Interceptor { chain ->
                seen += chain.request().url.encodedPath to chain.readTimeoutMillis()
                chain.proceed(chain.request())
            }).build()
        server.enqueue(ok(feesJson))
        server.enqueue(ok("""{"status":"ACCEPTED"}"""))
        // submitReadTimeoutMs を渡さない: ApiClient 自身の既定(60 秒)を確かめる。
        httpClients += http
        val c = ApiClient(settings, "device-test-1", RecordingAuthorizer(billing), { true }, http)
        runBlocking {
            c.feesEstimate("B00TEST", 1000, 0, false)
            c.submitListing(request())
        }
        assertEquals("/api/fees-estimate" to 10_000, seen[0])
        assertEquals("/api/listings" to 60_000, seen[1])
    }

    @Test
    fun submitClientDoesNotRetryOnConnectionFailureButOthersKeepDefault() {
        val http = ApiClient.defaultHttpClient()
        httpClients += http
        val c = ApiClient(settings, "device-test-1", RecordingAuthorizer(billing), { true }, http)
        val submit = c.submitHttpClient()
        assertFalse(submit.retryOnConnectionFailure)
        assertEquals(60_000, submit.readTimeoutMillis)
        assertTrue(http.retryOnConnectionFailure)
    }

    @Test
    fun submitClientUsesItsOwnNonReusingPoolAndIsCreatedOnce() {
        val http = ApiClient.defaultHttpClient()
        val poolBefore = http.connectionPool
        val c = client(http = http)
        val submit = c.submitHttpClient()
        assertTrue(submit.connectionPool !== http.connectionPool)
        assertTrue(http.connectionPool === poolBefore)
        assertTrue(http.retryOnConnectionFailure)
        assertFalse(submit.retryOnConnectionFailure)
        assertEquals(60_000, submit.readTimeoutMillis)
        // 出品のたびに作り直さない。
        assertTrue(c.submitHttpClient() === submit)
        assertTrue(c.submitHttpClient().connectionPool === submit.connectionPool)
    }

    @Test
    fun submitAfterGetUsesNewConnection() {
        server.enqueue(ok("""{"restricted":false}"""))
        server.enqueue(ok("""{"status":"ACCEPTED"}"""))
        val c = client()
        runBlocking {
            c.listingRestrictions("B00TEST", ListingConditionType.USED_GOOD)
            c.submitListing(request())
        }
        val get = next()
        val post = next()
        assertEquals("POST", post.method)
        // GET の接続を POST が拾わない(接続の番号が違う。新しい接続の最初のやり取りになる)。
        assertTrue(get.connectionIndex != post.connectionIndex)
        assertEquals(0, post.exchangeIndex)
    }

    @Test
    fun submitListingIsNotResentWhenConnectionDropsMidRequest() {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        server.enqueue(ok("""{"status":"ACCEPTED"}"""))
        val e = try {
            runBlocking { client().submitListing(request()) }
            null
        } catch (e: ApiError) {
            e
        }
        assertTrue(e is ApiError.Underlying)
        next()
        assertEquals(1, server.requestCount)
    }

    @Test
    fun submitListingTimeoutBecomesUnderlyingTimeout() {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        val e = try {
            runBlocking { client(submitReadTimeoutMs = 300).submitListing(request()) }
            null
        } catch (e: ApiError) {
            e
        }
        assertNotNull(e)
        assertTrue(e is ApiError.Underlying)
        assertTrue(e!!.cause is SocketTimeoutException)
    }

    @Test
    fun feesUnavailableMapsToDedicatedError() {
        server.enqueue(ok("""{"error":"fees_estimate_unavailable","message":"Amazonから取得できませんでした"}""", 502))
        val e1 = try {
            runBlocking { client().feesEstimate("B00TEST", 1000, 0, true) }
            null
        } catch (e: ApiError) {
            e
        }
        assertEquals("Amazonから取得できませんでした", (e1 as ApiError.FeesEstimateUnavailable).serverMessage)
        server.enqueue(ok("""{"error":"fees_estimate_failed","message":"x"}""", 502))
        val e2 = try {
            runBlocking { client().feesEstimate("B00TEST", 1000, 0, true) }
            null
        } catch (e: ApiError) {
            e
        }
        assertEquals(502, (e2 as ApiError.Http).status)
    }

    @Test
    fun errorsNeverCarrySecretsInMessage() {
        link()
        server.enqueue(ok("""{"error":"plan_required","message":"この機能はProプランでご利用いただけます。"}""", 403))
        val e = try {
            runBlocking { client().submitListing(request()) }
            null
        } catch (e: ApiError) {
            e
        }
        assertEquals(403, (e as ApiError.Http).status)
        for (text in listOf(e.message.orEmpty(), e.toString())) {
            assertFalse(text.contains(token))
            assertFalse(text.contains(seller))
        }
    }
}
