package jp.sellira.sellerlens.billing

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class BillingApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: BillingApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = BillingApi({ server.url("/").toString() })
    }

    @After
    fun tearDown() {
        try {
            server.close()
        } catch (_: Exception) {
        }
    }

    private fun ok(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()

    private fun next(): RecordedRequest =
        checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "リクエストが来ない" }

    private fun grant(extra: String = "") =
        """{"pro":true,"pending":false,"provisional":false,"expiresAt":1765300000000,"accessToken":"a","refreshToken":"r"$extra}"""

    private fun failure(block: suspend () -> Unit): BillingApiError = try {
        runBlocking { block() }
        throw AssertionError("BillingApiError が投げられるはず")
    } catch (e: BillingApiError) {
        e
    }

    @Test
    fun sessionPostsAndroidPlatform() {
        server.enqueue(ok("""{"session":"s1","appAccountToken":"u1"}"""))
        val reply = runBlocking { api.createSession() }
        val r = next()
        assertEquals("s1", reply.session)
        assertEquals("u1", reply.appAccountToken)
        assertEquals("POST", r.method)
        assertEquals("/api/billing/session", r.url.encodedPath)
        assertEquals("""{"platform":"android"}""", r.body?.utf8())
        assertEquals("application/json", r.headers["Accept"])
        assertTrue(r.headers["Content-Type"]!!.startsWith("application/json"))
        assertNull(r.headers["X-Device-Id"])
        assertNull(r.headers["Authorization"])
        assertNull(r.headers["X-Billing-Session"])
        assertNull(r.headers["X-Keepa-Key"])
    }

    @Test
    fun verifySendsSessionHeaderAndToken() {
        server.enqueue(ok(grant()))
        val reply = runBlocking { api.verifyGoogle("s1", "tok") }
        val r = next()
        assertEquals("/api/billing/google/verify", r.url.encodedPath)
        assertEquals("s1", r.headers["X-Billing-Session"])
        assertEquals("""{"purchaseToken":"tok"}""", r.body?.utf8())
        assertEquals(1765300000000L, reply.expiresAt)
        assertTrue(reply.pro)

        server.enqueue(ok("""{"pro":false,"expiresAt":0,"accessToken":null,"refreshToken":"r"}"""))
        val none = runBlocking { api.verifyGoogle("s1", "tok") }
        assertNull(none.accessToken)
        assertEquals(0L, none.expiresAt)
    }

    @Test
    fun refreshSendsRefreshToken() {
        server.enqueue(ok(grant()))
        runBlocking { api.refresh("s1", "r1") }
        val r = next()
        assertEquals("/api/billing/refresh", r.url.encodedPath)
        assertEquals("s1", r.headers["X-Billing-Session"])
        assertEquals("""{"refreshToken":"r1"}""", r.body?.utf8())
    }

    @Test
    fun redeemCodeSendsSessionAndCode() {
        server.enqueue(ok(grant()))
        val reply = runBlocking { api.redeemCode("s1", "c1") }
        val r = next()
        assertEquals("POST", r.method)
        assertEquals("/api/billing/code/redeem", r.url.encodedPath)
        assertEquals("s1", r.headers["X-Billing-Session"])
        assertEquals("""{"code":"c1"}""", r.body?.utf8())
        assertNull(r.headers["X-Device-Id"])
        assertNull(r.headers["Authorization"])
        assertNull(r.headers["X-Keepa-Key"])
        assertTrue(reply.pro)
        assertEquals("a", reply.accessToken)
    }

    @Test
    fun redeemCodeKeepsInvalidCode() {
        server.enqueue(ok("""{"error":"invalid_code","message":"X"}""", 400))
        assertEquals(
            BillingApiError.Http("/api/billing/code/redeem", 400, "invalid_code"),
            failure { api.redeemCode("s1", "c1") },
        )
    }

    @Test
    fun errorCodeIsAllowListed() {
        server.enqueue(ok("""{"error":"billing_rate_limited","message":"X"}""", 429))
        val e1 = failure { api.refresh("s1", "r1") }
        assertEquals(BillingApiError.Http("/api/billing/refresh", 429, "billing_rate_limited"), e1)

        server.enqueue(ok("""{"error":"something_else"}""", 503))
        val e2 = failure { api.refresh("s1", "r1") } as BillingApiError.Http
        assertNull(e2.code)

        server.enqueue(ok("<html>Bad Gateway</html>", 502))
        assertEquals(BillingApiError.Http("/api/billing/refresh", 502, null), failure { api.refresh("s1", "r1") })
    }

    @Test
    fun unreadableSuccessBodyIsHttp200() {
        server.enqueue(ok("not json"))
        assertEquals(BillingApiError.Http("/api/billing/session", 200, null), failure { api.createSession() })
    }

    @Test
    fun connectionFailureIsNetwork() {
        server.close()
        val e = failure { api.createSession() }
        assertTrue(e is BillingApiError.Network)
        assertTrue((e as BillingApiError.Network).kind.isNotEmpty())
    }
}
