package jp.sellira.sellerlens.api

import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.store.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class ApiClientTest {
    private lateinit var server: MockWebServer
    private lateinit var settings: SettingsStore
    private lateinit var prefs: InMemoryKeyValueStore
    private lateinit var secure: InMemorySecureStore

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

    /** 保存時の検証を通さずに値を置く(不正な値を持つ端末状態の再現用)。設定を作り直す。 */
    private fun seed(token: String = "", seller: String = "", enabled: Boolean = false, keepa: String = "") {
        if (token.isNotEmpty()) secure.set("spapi.refreshToken", token)
        if (seller.isNotEmpty()) secure.set("spapi.sellerId", seller)
        if (keepa.isNotEmpty()) secure.set("keepa.apiKey", keepa)
        prefs.put("settings.spapiLinkEnabled", enabled)
        settings = newSettings()
    }

    @After
    fun tearDown() {
        try {
            server.close()
        } catch (_: Exception) {
            // 接続拒否のテストで閉じ済み
        }
    }

    private class RecordingAuthorizer(
        private val normal: Map<String, String> = emptyMap(),
        private val forced: Map<String, String> = emptyMap(),
    ) : BillingAuthorizer {
        val calls = mutableListOf<Boolean>()
        override suspend fun authorization(force: Boolean): Map<String, String> {
            calls += force
            return if (force) forced else normal
        }
    }

    private fun client(
        isPro: Boolean = false,
        authorizer: BillingAuthorizer = NoBillingAuthorizer,
        http: OkHttpClient = ApiClient.defaultHttpClient(),
    ) = ApiClient(settings, "device-test-1", authorizer, { isPro }, http)

    private fun ok(body: String = "{}", code: Int = 200) =
        MockResponse.Builder().code(code).body(body).build()

    private fun next(): RecordedRequest =
        checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "リクエストが来ない" }

    private val quotaJson = """{"unitsRemaining":1,"limit":3}"""

    private inline fun <reified T : ApiError> expectError(noinline block: suspend () -> Unit): T {
        val thrown: ApiError = try {
            runBlocking { block() }
            throw AssertionError("ApiError が投げられるはず")
        } catch (e: ApiError) {
            e
        }
        if (thrown !is T) {
            throw AssertionError("${T::class.simpleName} が投げられるはずだが ${thrown::class.simpleName} だった")
        }
        return thrown
    }

    // ---- 接続テスト ----

    @Test
    fun spapiTestCallsEndpointAndReadsResult() {
        server.enqueue(ok("""{"ok":false,"message":"x"}"""))
        val r = runBlocking { client().spapiTest() }
        assertFalse(r.ok)
        assertEquals("x", r.message)
        val req = next()
        assertEquals("GET", req.method)
        assertEquals("/api/spapi/test", req.url.encodedPath)
    }

    @Test
    fun keepaTestCallsEndpointAndReadsResult() {
        server.enqueue(ok("""{"ok":true,"tokensLeft":300}"""))
        val r = runBlocking { client().keepaTest() }
        assertTrue(r.ok)
        assertEquals(300, r.tokensLeft)
        val req = next()
        assertEquals("GET", req.method)
        assertEquals("/api/keepa-test", req.url.encodedPath)
    }

    @Test
    fun connectionTestsSendLinkAndKeepaHeaders() {
        seed(token = "fake-refresh-token", seller = "A000FAKESELLER", enabled = true, keepa = "fake-keepa-key")
        server.enqueue(ok("""{"ok":true}"""))
        server.enqueue(ok("""{"ok":true}"""))
        runBlocking {
            client(isPro = true).spapiTest()
            client(isPro = true).keepaTest()
        }
        val a = next()
        assertEquals("fake-refresh-token", a.headers["X-Spapi-Refresh-Token"])
        assertEquals("A000FAKESELLER", a.headers["X-Spapi-Seller-Id"])
        val b = next()
        assertEquals("fake-keepa-key", b.headers["X-Keepa-Key"])
    }

    @Test
    fun connectionTestsMapHttp400() {
        server.enqueue(ok("{}", 400))
        expectError<ApiError.Http> { client().spapiTest() }
        server.enqueue(ok("{}", 400))
        expectError<ApiError.Http> { client().keepaTest() }
    }

    // ---- ヘッダー ----

    @Test
    fun alwaysSendsDeviceIdAndAccept() {
        server.enqueue(ok(quotaJson))
        runBlocking { client().quota() }
        val r = next()
        assertEquals("device-test-1", r.headers["X-Device-Id"])
        assertEquals("application/json", r.headers["Accept"])
        assertNull(r.headers["X-Spapi-Refresh-Token"])
        assertNull(r.headers["X-Keepa-Key"])
        assertNull(r.headers["Authorization"])
    }

    @Test
    fun spapiHeadersOnlyWhenLinkUsable() {
        seed(token = "fake-refresh-token", seller = "A000FAKESELLER", enabled = false)
        // 連携トグルがオフ → 付けない
        server.enqueue(ok(quotaJson))
        runBlocking { client().quota() }
        val off = next()
        assertNull(off.headers["X-Spapi-Refresh-Token"])
        assertNull(off.headers["X-Spapi-Seller-Id"])
        // トグルオン + トークンあり → 付ける
        seed(token = "fake-refresh-token", seller = "A000FAKESELLER", enabled = true)
        server.enqueue(ok(quotaJson))
        runBlocking { client().quota() }
        val on = next()
        assertEquals("fake-refresh-token", on.headers["X-Spapi-Refresh-Token"])
        assertEquals("A000FAKESELLER", on.headers["X-Spapi-Seller-Id"])
        // トグルオン + トークン空 → 付けない
        secure.delete("spapi.refreshToken")
        settings = newSettings()
        server.enqueue(ok(quotaJson))
        runBlocking { client().quota() }
        val empty = next()
        assertNull(empty.headers["X-Spapi-Refresh-Token"])
        assertNull(empty.headers["X-Spapi-Seller-Id"])
    }

    @Test
    fun sellerIdHeaderOmittedWhenBlank() {
        seed(token = "fake-refresh-token", seller = "   ", enabled = true)
        server.enqueue(ok(quotaJson))
        runBlocking { client().quota() }
        val r = next()
        assertEquals("fake-refresh-token", r.headers["X-Spapi-Refresh-Token"])
        assertNull(r.headers["X-Spapi-Seller-Id"])
    }

    @Test
    fun keepaKeyOnlyWhenProAndKeyUsable() {
        // pro 偽 + キーあり → 無し
        seed(keepa = "fake-keepa-key")
        server.enqueue(ok(quotaJson))
        runBlocking { client(isPro = false).quota() }
        assertNull(next().headers["X-Keepa-Key"])
        // pro 真 + キー空 → 無し
        secure.delete("keepa.apiKey")
        settings = newSettings()
        server.enqueue(ok(quotaJson))
        runBlocking { client(isPro = true).quota() }
        assertNull(next().headers["X-Keepa-Key"])
        // pro 真 + キーあり → あり
        seed(keepa = "fake-keepa-key")
        server.enqueue(ok(quotaJson))
        runBlocking { client(isPro = true).quota() }
        assertEquals("fake-keepa-key", next().headers["X-Keepa-Key"])
    }

    @Test
    fun spapiTokenIsSentTrimmed() {
        seed(token = "  fake-refresh-token\n", seller = "A000FAKESELLER", enabled = true)
        server.enqueue(ok(quotaJson))
        runBlocking { client().quota() }
        val r = next()
        assertEquals("fake-refresh-token", r.headers["X-Spapi-Refresh-Token"])
        assertEquals("A000FAKESELLER", r.headers["X-Spapi-Seller-Id"])
    }

    @Test
    fun keepaKeyIsSentTrimmed() {
        seed(keepa = "fake-keepa-key\n")
        server.enqueue(ok(quotaJson))
        runBlocking { client(isPro = true).quota() }
        assertEquals("fake-keepa-key", next().headers["X-Keepa-Key"])
    }

    @Test
    fun illegalRefreshTokenOmitsTokenAndSellerIdButRequestSucceeds() {
        for (bad in listOf("fake-bad\ntoken", "fake-bad-\u30c8\u30fc\u30af\u30f3")) {
            seed(token = bad, seller = "A000FAKESELLER", enabled = true)
            server.enqueue(ok(quotaJson))
            runBlocking { client().quota() }
            val r = next()
            assertNull(r.headers["X-Spapi-Refresh-Token"])
            assertNull(r.headers["X-Spapi-Seller-Id"])
            assertEquals("device-test-1", r.headers["X-Device-Id"])
            assertEquals("application/json", r.headers["Accept"])
        }
    }

    @Test
    fun illegalKeepaKeyOmitsOnlyThatHeader() {
        seed(keepa = "fake-keepa-\u30ad\u30fc")
        server.enqueue(ok(quotaJson))
        runBlocking { client(isPro = true).quota() }
        val r = next()
        assertNull(r.headers["X-Keepa-Key"])
        assertEquals("device-test-1", r.headers["X-Device-Id"])
    }

    @Test
    fun illegalAdminTokenBecomesUnderlyingWithoutEchoingTheValue() {
        val e = expectError<ApiError.Underlying> { client().resetQuota("fake-bad\ntoken") }
        assertFalse((e.message ?: "").contains("fake-bad"))
        assertTrue((e.message ?: "").contains("X-Admin-Token"))
        assertEquals(0, server.requestCount)
    }

    // ---- defaultHttpClient ----

    @Test
    fun defaultHttpClientIsPinned() {
        val c = ApiClient.defaultHttpClient()
        assertEquals(10_000, c.connectTimeoutMillis)
        assertEquals(10_000, c.readTimeoutMillis)
        assertEquals(10_000, c.writeTimeoutMillis)
        assertFalse(c.followRedirects)
        assertFalse(c.followSslRedirects)
    }

    @Test
    fun redirectIsNotFollowedAndSecretsDoNotLeak() {
        val other = MockWebServer().also { it.start() }
        try {
            seed(token = "fake-refresh-token", enabled = true)
            server.enqueue(
                MockResponse.Builder().code(302).addHeader("Location", other.url("/stolen").toString()).build(),
            )
            val e = expectError<ApiError.Http> { client(http = ApiClient.defaultHttpClient()).quota() }
            assertEquals(302, e.status)
            assertEquals(1, server.requestCount)
            assertEquals(0, other.requestCount)
        } finally {
            other.close()
        }
    }

    // ---- URL ----

    @Test
    fun searchBuildsPathAndQuery() {
        server.enqueue(ok("""{"codeType":"isbn"}"""))
        val r = runBlocking { client().search("9784566034600") }
        assertEquals(CodeType.ISBN, r.codeType)
        val recorded = next()
        assertEquals("GET", recorded.method)
        assertEquals("/api/search?code=9784566034600", recorded.target)
    }

    @Test
    fun graphDataAndQuotaPaths() {
        server.enqueue(ok("""{"series":{"amazon":[],"new":[],"used":[],"rank":[]}}"""))
        runBlocking { client().graphData("B000000001") }
        assertEquals("/api/graph-data?asin=B000000001", next().target)
        server.enqueue(ok(quotaJson))
        assertEquals(1, runBlocking { client().quota() }.unitsRemaining)
        assertEquals("/api/quota", next().target)
    }

    @Test
    fun fetchAdsAsksForAndroidConfig() {
        server.enqueue(ok("""{"version":1,"slots":{}}"""))
        val ads = runBlocking { client().fetchAds() }
        assertEquals(1, ads.version)
        assertEquals("/api/ads?platform=android", next().target)
    }

    @Test
    fun trailingSlashInBaseUrlIsNotDoubled() { // Review Focus 5
        settings.setServerURLString(server.url("/").toString()) // ".../"
        server.enqueue(ok(quotaJson))
        runBlocking { client().quota() }
        assertEquals("/api/quota", next().target)

        settings.setServerURLString("  " + server.url("/").toString() + "/  ") // 余計なスラッシュと空白
        server.enqueue(ok(quotaJson))
        runBlocking { client().quota() }
        assertEquals("/api/quota", next().target)
    }

    @Test
    fun basePathIsKeptAndEndpointAppended() {
        settings.setServerURLString(server.url("/proxy/").toString())
        server.enqueue(ok(quotaJson))
        runBlocking { client().quota() }
        assertEquals("/proxy/api/quota", next().target)
    }

    @Test
    fun serverUrlChangeTakesEffectOnNextRequest() {
        val other = MockWebServer().also { it.start() }
        try {
            val c = client()
            server.enqueue(ok(quotaJson))
            runBlocking { c.quota() }
            next()
            settings.setServerURLString(other.url("/").toString())
            other.enqueue(ok(quotaJson))
            runBlocking { c.quota() }
            assertEquals("/api/quota", other.takeRequest(5, TimeUnit.SECONDS)?.target)
            assertEquals(1, server.requestCount)
        } finally {
            other.close()
        }
    }

    @Test
    fun invalidBaseUrlThrowsInvalidBaseUrl() { // Review Focus 5
        for (bad in listOf("not a url", "", "   ", "ftp://example.com", "http://", "example.com")) {
            settings.setServerURLString(bad)
            val e = expectError<ApiError.InvalidBaseUrl> { client().quota() }
            assertSame("入力: '$bad'", ApiError.InvalidBaseUrl, e)
        }
        assertEquals(0, server.requestCount)
    }

    // ---- エラー変換 ----

    @Test
    fun maps429QuotaExceededWithQuota() {
        server.enqueue(
            ok(
                """{"error":"quota_exceeded","message":"本日の上限です(サーバー文言)","quota":{"unitsRemaining":0,"limit":3}}""",
                429,
            ),
        )
        val e = expectError<ApiError.QuotaExceeded> { client().search("9784566034600") }
        e as ApiError.QuotaExceeded
        assertEquals(0, e.quota?.unitsRemaining)
        assertEquals("本日の上限です(サーバー文言)", e.serverMessage)
        assertEquals("本日の上限です(サーバー文言)", e.message)
    }

    @Test
    fun maps429KeepaBusyAndRateLimited() {
        server.enqueue(ok("""{"error":"keepa_busy","message":"混雑(サーバー文言)"}""", 429))
        val busy = expectError<ApiError.KeepaBusy> { client().search("9784566034600") }
        assertEquals("混雑(サーバー文言)", (busy as ApiError.KeepaBusy).serverMessage)

        server.enqueue(ok("""{"error":"rate_limited"}""", 429))
        val limited = expectError<ApiError.RateLimited> { client().search("9784566034600") }
        assertNull((limited as ApiError.RateLimited).serverMessage)
        assertEquals("アクセスが集中しています。しばらく時間を空けてお試しください。", limited.message)
    }

    @Test
    fun maps502FeesEstimateUnavailable() {
        server.enqueue(ok("""{"error":"fees_estimate_unavailable","message":"取得できません"}""", 502))
        val e = expectError<ApiError.FeesEstimateUnavailable> { client().quota() }
        assertEquals("取得できません", (e as ApiError.FeesEstimateUnavailable).serverMessage)
        assertEquals("この商品の手数料情報を取得できませんでした。", ApiError.FeesEstimateUnavailable(null).message)
    }

    @Test
    fun otherErrorsBecomeHttpWithStatusAndBody() {
        server.enqueue(ok("""{"error":"search_failed"}""", 502)) // 502 でも error が違えば Http
        val a = expectError<ApiError.Http> { client().quota() }
        a as ApiError.Http
        assertEquals(502, a.status)
        assertEquals("""{"error":"search_failed"}""", a.body)
        assertEquals("""サーバーエラー(502): {"error":"search_failed"}""", a.message)

        server.enqueue(ok("""{"error":"keepa_busy"}""", 503)) // 429 以外の keepa_busy は Http
        assertEquals(503, (expectError<ApiError.Http> { client().quota() } as ApiError.Http).status)

        server.enqueue(ok("Internal Server Error", 500)) // JSON でない本文 → Decoding ではなく Http
        val c = expectError<ApiError.Http> { client().quota() } as ApiError.Http
        assertEquals(500, c.status)
        assertEquals("Internal Server Error", c.body)

        server.enqueue(ok("""{"error":"quota_exceeded","quota":"oops"}""", 429)) // 形が崩れた本文 → Http
        assertEquals(429, (expectError<ApiError.Http> { client().quota() } as ApiError.Http).status)

        server.enqueue(ok("", 404))
        assertEquals(404, (expectError<ApiError.Http> { client().quota() } as ApiError.Http).status)
    }

    @Test
    fun connectionFailureBecomesUnderlying() { // Review Focus 1
        val c = client()
        server.close()
        val e = expectError<ApiError.Underlying> { c.quota() }
        assertTrue(e is ApiError.Underlying)
        assertTrue(e.cause != null)
    }

    @Test
    fun timeoutBecomesUnderlying() { // Review Focus 1
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        val shortHttp = OkHttpClient.Builder()
            .readTimeout(300, TimeUnit.MILLISECONDS)
            .connectTimeout(300, TimeUnit.MILLISECONDS)
            .build()
        val e = expectError<ApiError.Underlying> { client(http = shortHttp).quota() }
        assertTrue("cause: ${e.cause}", e.cause is java.net.SocketTimeoutException)
    }

    @Test
    fun malformedJsonBecomesDecoding() {
        server.enqueue(ok("{not json"))
        assertTrue(expectError<ApiError.Decoding> { client().quota() } is ApiError.Decoding)
        server.enqueue(ok("""{"codeType":"jan","salesRank":"abc"}"""))
        assertTrue(expectError<ApiError.Decoding> { client().search("1") } is ApiError.Decoding)
        server.enqueue(ok("")) // 2xx で本文が空
        assertTrue(expectError<ApiError.Decoding> { client().quota() } is ApiError.Decoding)
    }

    @Test
    fun decodingMessageDoesNotEchoResponseBody() {
        server.enqueue(ok("""{"unitsRemaining":"SECRET-BODY-MARKER"}"""))
        val e = expectError<ApiError.Decoding> { client().quota() }
        assertFalse((e.message ?: "").contains("SECRET-BODY-MARKER"))
    }

    // ---- 401 の再送 ----

    @Test
    fun getIsReplayedOnceOn401WithForcedAuthorization() {
        val auth = RecordingAuthorizer(
            normal = mapOf("Authorization" to "Bearer old", "X-Billing-Session" to "session-old"),
            forced = mapOf("Authorization" to "Bearer new"),
        )
        server.enqueue(ok("{}", 401))
        server.enqueue(ok(quotaJson))
        val q = runBlocking { client(authorizer = auth).quota() }
        assertEquals(1, q.unitsRemaining)
        assertEquals(listOf(false, true), auth.calls)
        assertEquals(2, server.requestCount)
        val first = next()
        assertEquals("Bearer old", first.headers["Authorization"])
        assertEquals("session-old", first.headers["X-Billing-Session"])
        val second = next()
        assertEquals("Bearer new", second.headers["Authorization"])
        assertNull(second.headers["X-Billing-Session"])
        assertEquals("device-test-1", second.headers["X-Device-Id"])
    }

    @Test
    fun getIsReplayedOnlyOnce() {
        val auth = RecordingAuthorizer()
        server.enqueue(ok("{}", 401))
        server.enqueue(ok("{}", 401))
        val e = expectError<ApiError.Http> { client(authorizer = auth).quota() }
        assertEquals(401, (e as ApiError.Http).status)
        assertEquals(listOf(false, true), auth.calls)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun postIsNotReplayedOn401() {
        val auth = RecordingAuthorizer()
        server.enqueue(ok("{}", 401))
        val e = expectError<ApiError.Http> { client(authorizer = auth).resetQuota("fake-admin-token") }
        assertEquals(401, (e as ApiError.Http).status)
        assertEquals(listOf(false), auth.calls)
        assertEquals(1, server.requestCount)
    }

    // ---- その他のエンドポイント ----

    @Test
    fun resetQuotaPostsWithAdminToken() {
        server.enqueue(ok("""{"ok":true,"quota":{"unitsRemaining":3,"limit":3}}"""))
        val q = runBlocking { client().resetQuota("fake-admin-token") }
        assertEquals(3, q.unitsRemaining)
        val r = next()
        assertEquals("POST", r.method)
        assertEquals("/api/admin/quota-reset", r.target)
        assertEquals("fake-admin-token", r.headers["X-Admin-Token"])
        assertEquals("device-test-1", r.headers["X-Device-Id"])
    }

    @Test
    fun fetchNoticeReturnsNullWhenNoticeIsNull() {
        server.enqueue(ok("""{"notice":null}"""))
        assertNull(runBlocking { client().fetchNotice() })
        assertEquals("/api/notice", next().target)
        server.enqueue(ok("""{"notice":{"id":"n1","title":"t","body":"b"}}"""))
        assertEquals("n1", runBlocking { client().fetchNotice() }?.id)
    }

    @Test
    fun sendAdEventAcceptsEmpty204() {
        server.enqueue(ok("", 204))
        runBlocking { client().sendAdEvent("banner_home", "ad-001", "impression") }
        val r = next()
        assertEquals("POST", r.method)
        assertEquals("/api/ads/event", r.target)
        assertTrue(r.headers["Content-Type"].orEmpty().startsWith("application/json"))
        assertEquals("""{"slot":"banner_home","adId":"ad-001","kind":"impression"}""", r.body?.utf8())
    }

    @Test
    fun sendAdEventFailsOnNon2xx() {
        server.enqueue(ok("{}", 500))
        assertSame(
            ApiError.InvalidResponse,
            expectError<ApiError.InvalidResponse> { client().sendAdEvent("s", "a", "click") },
        )
    }

    @Test
    fun testConnectionCallsHealthOnly() {
        server.enqueue(ok("ok"))
        runBlocking { client().testConnection() }
        assertEquals("/health", next().target)

        server.enqueue(ok("{}", 500))
        val e = expectError<ApiError.Http> { client().testConnection() }
        assertEquals(500, (e as ApiError.Http).status)
        assertEquals(2, server.requestCount) // /api/search は呼ばれない
        assertEquals("/health", next().target)
    }

    // ---- キャンセル ----

    @Test
    fun cancellingTheCallerCancelsTheOkHttpCall() = runBlocking {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        val http = ApiClient.defaultHttpClient()
        val job = async(Dispatchers.Default) { client(http = http).quota() }
        next() // サーバーに届いた = 応答待ちに入った
        job.cancel()
        withTimeout(3_000) { job.join() }
        assertTrue(job.isCancelled)
        try {
            job.await()
            fail("キャンセルされるはず")
        } catch (_: CancellationException) {
            // ApiError.Underlying などに変換されず、キャンセルとして伝わった
        }
        // OkHttp 側の呼び出しも止まっている
        withTimeout(3_000) {
            while (http.dispatcher.runningCallsCount() > 0) delay(20)
        }
        assertEquals(0, http.dispatcher.runningCallsCount())
    }

    // ---- メッセージ ----

    @Test
    fun errorMessagesMatchIos() {
        assertEquals("本日の無料スキャン上限に達しました。", ApiError.QuotaExceeded(null, null).message)
        assertEquals("混み合っているので時間を空けてお試しください。", ApiError.KeepaBusy(null).message)
        assertEquals("サーバーURLが不正です。設定タブでURLを確認してください。", ApiError.InvalidBaseUrl.message)
        assertEquals("サーバーからの応答が不正です。", ApiError.InvalidResponse.message)
        assertEquals("サーバーエラー(500): boom", ApiError.Http(500, "boom").message)
        assertEquals("応答の解析に失敗しました: bad", ApiError.Decoding(RuntimeException("bad")).message)
        assertEquals("io failed", ApiError.Underlying(java.io.IOException("io failed")).message)
        assertEquals("サーバー文言", ApiError.RateLimited("サーバー文言").message)
    }
}
