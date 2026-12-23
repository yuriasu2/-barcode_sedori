package jp.sellira.sellerlens.billing

import jp.sellira.sellerlens.fakes.InMemorySecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import jp.sellira.sellerlens.store.KeystoreSecureStore
import jp.sellira.sellerlens.store.SecureBacking
import jp.sellira.sellerlens.store.SecureStore
import kotlinx.coroutines.withTimeoutOrNull
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import java.util.concurrent.TimeUnit

class BillingClientTest {
    private lateinit var server: MockWebServer
    private lateinit var secure: InMemorySecureStore
    private var now = 1_000_000_000_000L
    private var elapsed = 0L
    private var serverUrl = ""
    private var lookup: PurchaseLookup = PurchaseLookup.None
    private var lookupCalls = 0

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        serverUrl = server.url("/").toString()
        secure = InMemorySecureStore()
    }

    @After
    fun tearDown() {
        try {
            server.close()
        } catch (_: Exception) {
        }
    }

    private fun newClient() = BillingClient(
        api = BillingApi({ serverUrl }),
        secure = secure,
        serverUrl = { serverUrl },
        purchases = { lookupCalls++; lookup },
        nowMs = { now },
        elapsedMs = { elapsed },
        io = Dispatchers.Unconfined,
    )

    private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun session(s: String = "s1") = reply("""{"session":"$s","appAccountToken":"u1"}""")

    private fun grant(
        pro: Boolean = true,
        access: String? = "acc1",
        refresh: String = "ref1",
        expiresAt: Long = now + 60_000,
    ) = reply(
        """{"pro":$pro,"pending":false,"provisional":false,"expiresAt":${if (pro) expiresAt else 0},""" +
            """"accessToken":${if (access != null) "\"$access\"" else "null"},"refreshToken":"$refresh"}""",
    )

    private fun error(code: Int, error: String, message: String = "m") =
        reply("""{"error":"$error","message":"$message"}""", code)

    private var taken = 0

    /** まだ取り出していない要求を、来た順に取り出す。 */
    private fun requests(): List<RecordedRequest> {
        val n = server.requestCount - taken
        taken += n
        return (0 until n).map { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
    }

    private fun pending(block: suspend () -> Unit): BillingPending = try {
        runBlocking { block() }
        throw AssertionError("BillingPending が投げられるはず")
    } catch (e: BillingPending) {
        e
    }

    private val bearer = mapOf("Authorization" to "Bearer acc1", "X-Billing-Session" to "s1")

    /** 資格(acc1/ref1、pro)を持つクライアントを作る。要求は session と verify の2回。 */
    private fun grantedClient(expiresAt: Long = now + 60_000): BillingClient {
        session()
        grant(expiresAt = expiresAt)
        val c = newClient()
        assertTrue(runBlocking { c.synchronize("tok") })
        requests()
        return c
    }

    @Test
    fun sessionCreationIsCoalesced() {
        session()
        val c = newClient()
        val tokens = runBlocking { listOf(async { c.appAccountToken() }, async { c.appAccountToken() }).awaitAll() }
        assertEquals(listOf("u1", "u1"), tokens)
        assertEquals(1, server.requestCount)
        assertEquals("/api/billing/session", requests().single().url.encodedPath)
    }

    @Test
    fun synchronizeStoresGrantAndTurnsPro() {
        session()
        grant()
        val c = newClient()
        assertFalse(c.pro.value)
        assertTrue(runBlocking { c.synchronize("tok") })
        assertTrue(c.pro.value)
        val r = requests()
        assertEquals(listOf("/api/billing/session", "/api/billing/google/verify"), r.map { it.url.encodedPath })
    }

    @Test
    fun initialProComesFromStore() {
        grantedClient()
        val again = newClient()
        assertTrue(again.pro.value)
        assertEquals(0, server.requestCount - 2)
    }

    @Test
    fun freshAccessDoesNotFetch() {
        val c = grantedClient()
        val before = server.requestCount
        assertEquals(bearer, runBlocking { c.authorization(false) })
        assertEquals(before, server.requestCount)
    }

    @Test
    fun accessExpiringWithin30sIsRefreshed() {
        val c = grantedClient(expiresAt = now + 29_999)
        elapsed += 61_000
        grant(access = "acc2", refresh = "ref2")
        val h = runBlocking { c.authorization(false) }
        assertEquals("Bearer acc2", h["Authorization"])
        grant(access = "acc3", refresh = "ref3")
        elapsed += 61_000
        now += 40_000
        runBlocking { c.authorization(true) }
        val r = requests()
        assertEquals(2, r.size)
        assertEquals("""{"refreshToken":"ref1"}""", r[0].body?.utf8())
        assertEquals("""{"refreshToken":"ref2"}""", r[1].body?.utf8())
        assertEquals("/api/billing/refresh", r[0].url.encodedPath)
    }

    @Test
    fun clockAheadDoesNotRefreshEveryCall() {
        val c = grantedClient()
        now += 3_600_000
        elapsed = 10_000
        assertEquals(bearer, runBlocking { c.authorization(false) })
        assertEquals(0, server.requestCount - 2)
        elapsed = 61_000
        grant(access = "acc2", refresh = "ref2")
        runBlocking { c.authorization(false) }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun outageKeepsCredentialsAndPro() {
        val c = grantedClient()
        error(503, "billing_unavailable")
        pending { c.authorization(true) }
        error(429, "billing_rate_limited")
        pending { c.authorization(true) }
        assertTrue(c.pro.value)
        assertEquals(0, lookupCalls)
        grant(access = "acc2", refresh = "ref2")
        assertEquals("Bearer acc2", runBlocking { c.authorization(true) }["Authorization"])
    }

    @Test
    fun revocationRemovesApiAccess() {
        val c = grantedClient()
        grant(pro = false, access = null)
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(true) })
        assertFalse(c.pro.value)
        assertEquals(1, server.requestCount - 2)
        // 失効後は refreshToken も残さないので、以後の呼び出しは通信も Play の問い合わせもしない。
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(false) })
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(false) })
        assertEquals(3, server.requestCount)
        assertEquals(0, lookupCalls)
    }

    @Test
    fun verifyRevocationStopsFurtherRequests() {
        session()
        grant(pro = false, access = null)
        val c = newClient()
        assertFalse(runBlocking { c.synchronize("tok") })
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(false) })
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(false) })
        assertEquals(2, server.requestCount)
        assertEquals(0, lookupCalls)
    }

    @Test
    fun verifyUnauthorizedClearsStoreAndPro() {
        // やり直しも 401 のとき: 保存が消え、Pro でなくなる(要求は新しいセッションの作成と verify が1回ずつ増える)。
        val c = grantedClient()
        error(401, "billing_unauthorized")
        session("s2")
        error(401, "billing_unauthorized")
        pending { c.synchronize("tok") }
        assertFalse(c.pro.value)
        assertNull(secure.get("billing.credentials.v1.$serverUrl"))
        session("s3")
        grant()
        assertTrue(runBlocking { c.synchronize("tok") })
        assertEquals(
            listOf(
                "/api/billing/google/verify", "/api/billing/session", "/api/billing/google/verify",
                "/api/billing/session", "/api/billing/google/verify",
            ),
            requests().map { it.url.encodedPath },
        )
    }

    /** pro の値の列を、操作の間じゅう記録する(StateFlow なので、同じ値の連続は1つ)。 */
    private fun <T> recordingPro(c: BillingClient, block: () -> T): Pair<T, List<Boolean>> {
        val seen = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        return runBlocking {
            val job = launch(Dispatchers.Unconfined) { c.pro.collect { seen += it } }
            val result = block()
            job.cancel()
            result to seen.toList()
        }
    }

    @Test
    fun verify401RetriesWithNewSessionAndStaysPro() {
        val c = grantedClient()
        error(401, "billing_unauthorized")
        session("s2")
        grant(access = "acc2", refresh = "ref2")
        val (pro, seen) = recordingPro(c) { runBlocking { c.synchronize("tok") } }
        assertTrue(pro)
        assertFalse("pro の流れに false が出ない: $seen", seen.contains(false))
        assertTrue(c.pro.value)
        val stored = checkNotNull(secure.get("billing.credentials.v1.$serverUrl"))
        assertTrue(stored.contains("\"session\":\"s2\""))
        assertEquals(
            listOf("/api/billing/google/verify", "/api/billing/session", "/api/billing/google/verify"),
            requests().map { it.url.encodedPath },
        )
        // 背景の保存なので、鍵の作り直し(保存の全消去)を求めない。
        assertTrue(secure.setCalls.isNotEmpty())
        assertTrue(secure.setCalls.all { (_, recreate) -> !recreate })
    }

    @Test
    fun verify401TwiceEndsNotPro() {
        val c = grantedClient()
        error(401, "billing_unauthorized")
        session("s2")
        error(401, "billing_unauthorized")
        val e = pending { c.synchronize("tok") }
        assertFalse(c.pro.value)
        assertNull(secure.get("billing.credentials.v1.$serverUrl"))
        assertNotNull(e)
        // やり直しは1回だけ: verify は2回で止まる(3回目の要求は無い)。
        assertEquals(
            listOf("/api/billing/google/verify", "/api/billing/session", "/api/billing/google/verify"),
            requests().map { it.url.encodedPath },
        )
        assertEquals(0, server.requestCount - taken)
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(false) })
    }

    @Test
    fun verify401ThenSessionFailureEndsNotPro() {
        val c = grantedClient()
        error(401, "billing_unauthorized")
        error(503, "billing_unavailable")
        pending { c.synchronize("tok") }
        assertFalse(c.pro.value)
        assertNull(secure.get("billing.credentials.v1.$serverUrl"))
        assertEquals(
            listOf("/api/billing/google/verify", "/api/billing/session"),
            requests().map { it.url.encodedPath },
        )
    }

    @Test
    fun verify401ThenInvalidPurchaseDropsGrant() {
        val c = grantedClient()
        error(401, "billing_unauthorized")
        session("s2")
        error(400, "invalid_purchase")
        assertFalse(runBlocking { c.synchronize("tok") })
        assertFalse(c.pro.value)
    }

    @Test
    fun markNotProWriteFailureClearsStoreAndStaysNotPro() {
        val c = grantedClient()
        secure.failWrites = true
        runBlocking { c.markNotPro() }
        assertFalse(c.pro.value)
        assertNull(secure.get("billing.credentials.v1.$serverUrl"))
        secure.failWrites = false
        session("s3")
        assertEquals("u1", runBlocking { c.appAccountToken() })
        assertEquals("/api/billing/session", requests().last().url.encodedPath)
    }

    @Test
    fun unauthorizedRefreshStartsOver() {
        val c = grantedClient()
        lookup = PurchaseLookup.Found("tok")
        error(401, "billing_unauthorized")
        session("s2")
        grant()
        val h = runBlocking { c.authorization(true) }
        assertEquals("Bearer acc1", h["Authorization"])
        assertEquals("s2", h["X-Billing-Session"])
        assertEquals(
            listOf("/api/billing/refresh", "/api/billing/session", "/api/billing/google/verify"),
            requests().map { it.url.encodedPath },
        )
        assertEquals(1, lookupCalls)
    }

    @Test
    fun refresh401RecoversThroughPlayAndStaysPro() {
        val c = grantedClient()
        lookup = PurchaseLookup.Found("tok")
        error(401, "billing_unauthorized")
        session("s2")
        grant(access = "acc2", refresh = "ref2")
        val (h, seen) = recordingPro(c) { runBlocking { c.authorization(true) } }
        assertFalse("pro の流れに false が出ない: $seen", seen.contains(false))
        assertTrue(c.pro.value)
        assertEquals("Bearer acc2", h["Authorization"])
        assertEquals("s2", h["X-Billing-Session"])
    }

    @Test
    fun refresh401WithoutPurchaseEndsNotPro() {
        for (result in listOf(PurchaseLookup.None, PurchaseLookup.Unavailable, PurchaseLookup.PendingOnly)) {
            val c = grantedClient()
            lookup = result
            error(401, "billing_unauthorized")
            assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(true) })
            assertFalse("$result", c.pro.value)
            assertNull(secure.get("billing.credentials.v1.$serverUrl"))
            requests()
            secure.delete("billing.credentials.v1.$serverUrl")
        }
    }

    @Test
    fun refresh401ThenVerifyFailureEndsNotPro() {
        val c = grantedClient()
        lookup = PurchaseLookup.Found("tok")
        error(401, "billing_unauthorized")
        session("s2")
        error(503, "billing_unavailable")
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(true) })
        assertFalse(c.pro.value)
    }

    @Test
    fun purchaseNotFoundRequeriesPlayOnce() {
        val c = grantedClient()
        lookup = PurchaseLookup.Found("tok")
        error(400, "purchase_not_found")
        error(400, "purchase_not_found")
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(true) })
        assertFalse(c.pro.value)
        assertEquals(1, lookupCalls)
        assertEquals(
            listOf("/api/billing/refresh", "/api/billing/google/verify"),
            requests().map { it.url.encodedPath },
        )
    }

    @Test
    fun purchaseNotFoundWithoutPlayPurchase() {
        val c = grantedClient()
        lookup = PurchaseLookup.None
        error(400, "purchase_not_found")
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(true) })
        assertEquals(1, lookupCalls)
        assertEquals(listOf("/api/billing/refresh"), requests().map { it.url.encodedPath })
    }

    @Test
    fun noCredentialsMeansNoNetworkAndNoPlayQuery() {
        val c = newClient()
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(false) })
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(true) })
        assertEquals(0, server.requestCount)
        assertEquals(0, lookupCalls)
    }

    @Test
    fun invalidPurchaseIsNotRetried() {
        session()
        error(400, "invalid_purchase")
        val c = newClient()
        assertFalse(runBlocking { c.synchronize("tok") })
        assertFalse(c.pro.value)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun saveFailureIsPending() {
        session()
        val c = newClient()
        runBlocking { c.appAccountToken() }
        secure.failWrites = true
        grant()
        val e = pending { c.synchronize("tok") }
        assertEquals("保存エラー", e.diagnostic)
        assertFalse(c.pro.value)
    }

    @Test
    fun errorsDoNotLeakSecrets() {
        session()
        error(503, "billing_unavailable", "SECRET-PURCHASE-DATA")
        val c = newClient()
        val e = pending { c.synchronize("private-proof") }
        val debug = e.userMessage(true)
        assertTrue(debug.contains("HTTP 503"))
        assertTrue(debug.contains("billing_unavailable"))
        assertFalse(debug.contains("SECRET-PURCHASE-DATA"))
        assertFalse(debug.contains("private-proof"))
        assertFalse(e.userMessage(false).contains("HTTP"))
        assertEquals(BillingMessages.PENDING_SYNC, e.userMessage(false))
        assertNull(e.message)
    }

    @Test
    fun markNotProKeepsSession() {
        val c = grantedClient()
        runBlocking { c.markNotPro() }
        assertFalse(c.pro.value)
        assertEquals("u1", runBlocking { c.appAccountToken() })
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(false) })
        assertEquals(0, server.requestCount - 2)
        assertEquals(0, lookupCalls)
    }

    @Test
    fun credentialsAreKeyedByServerUrl() {
        val c = grantedClient()
        serverUrl = "http://other.invalid/"
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(false) })
        assertEquals(2, server.requestCount)
        assertEquals(0, lookupCalls)
    }

    @Test
    fun corruptStoreIsTreatedAsEmpty() {
        secure.set("billing.credentials.v1.$serverUrl", "{")
        val c = newClient()
        assertFalse(c.pro.value)
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(false) })
    }

    @Test
    fun grantAndCredentialObjectsDoNotPrintSecrets() {
        val g = GrantReply(pro = true, expiresAt = 1, accessToken = "SECRET-A", refreshToken = "SECRET-R")
        assertFalse(g.toString().contains("SECRET"))
        assertFalse(SessionReply("SECRET-S", "SECRET-U").toString().contains("SECRET"))
        assertFalse(PurchaseLookup.Found("SECRET-P").toString().contains("SECRET"))
    }

    // ---- 資格の保存での鍵の作り直し(利用者の操作だけ許す) ----

    private val credKey get() = "billing.credentials.v1.$serverUrl"

    @Test
    fun purchaseStartRequestsRecreation() {
        session()
        runBlocking { newClient().appAccountToken() }
        assertEquals(listOf(credKey to true), secure.setCalls)
    }

    @Test
    fun userInitiatedSynchronizeRequestsRecreation() {
        session()
        grant()
        val c = newClient()
        assertTrue(runBlocking { c.synchronize("tok", userInitiated = true) })
        // セッションの保存と資格の保存の両方
        assertEquals(2, secure.setCalls.size)
        assertTrue(secure.setCalls.all { it.second })
    }

    @Test
    fun userInitiatedSynchronizeRequestsRecreationAlsoOnRetryAfter401() {
        session()
        error(401, "billing_unauthorized")
        session("s2")
        grant()
        val c = newClient()
        assertTrue(runBlocking { c.synchronize("tok", userInitiated = true) })
        assertTrue(secure.setCalls.isNotEmpty())
        assertTrue(secure.setCalls.all { it.second })
    }

    @Test
    fun backgroundRefreshNeverRequestsRecreation() {
        // 既定の synchronize(自動の同期)
        val c = grantedClient()
        assertTrue(secure.setCalls.isNotEmpty())
        assertTrue(secure.setCalls.all { !it.second })
        secure.setCalls.clear()
        // authorization() の更新(約15分ごと)
        grant(access = "acc2", refresh = "ref2")
        runBlocking { c.authorization(true) }
        assertEquals(1, secure.setCalls.size)
        assertTrue(secure.setCalls.all { !it.second })
        // authorization() が資格を取り直す経路(refresh が 401 → 購入を問い合わせて検証)
        secure.setCalls.clear()
        lookup = PurchaseLookup.Found("tok")
        error(401, "billing_unauthorized")
        session("s2")
        grant()
        runBlocking { c.authorization(true) }
        assertTrue(secure.setCalls.isNotEmpty())
        assertTrue(secure.setCalls.all { !it.second })
        // dropGrant()
        secure.setCalls.clear()
        runBlocking { c.markNotPro() }
        assertTrue(secure.setCalls.isNotEmpty())
        assertTrue(secure.setCalls.all { !it.second })
    }

    /** 同じ振る舞いの実物(KeystoreSecureStore の internal constructor)で、鍵が恒久的に壊れた端末を作る。 */
    private class MemoryBacking : SecureBacking {
        val map = mutableMapOf<String, String>()
        override fun read(key: String) = map[key]
        override fun write(key: String, value: String): Boolean {
            map[key] = value
            return true
        }
        override fun remove(key: String) {
            map.remove(key)
        }
        override fun clear(): Boolean {
            map.clear()
            return true
        }
    }

    @Test
    fun deadKeyPurchaseStartRecoversAfterRecreate() {
        val bad: SecretKey = SecretKeySpec(ByteArray(5), "AES") // 暗号化できない鍵
        val good: SecretKey = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        var recreated = 0
        var recovered = false
        val dead = KeystoreSecureStore(
            MemoryBacking(),
            loadKey = { if (recovered) good else bad },
            recreateKey = {
                recreated++
                recovered = true
                good
            },
        )
        val c = BillingClient(
            api = BillingApi({ serverUrl }), secure = dead, serverUrl = { serverUrl },
            purchases = { lookup }, nowMs = { now }, elapsedMs = { elapsed }, io = Dispatchers.Unconfined,
        )
        session()
        grant()
        // 購入の開始(利用者の操作)は、作り直して保存できる
        assertEquals("u1", runBlocking { c.appAccountToken() })
        assertEquals(1, recreated)
        assertTrue(runBlocking { c.synchronize("tok", userInitiated = true) })
        assertTrue(c.pro.value)
        assertTrue(c.isPro)
    }

    @Test
    fun deadKeyBackgroundSynchronizeStaysPendingWithoutRecreate() {
        val bad: SecretKey = SecretKeySpec(ByteArray(5), "AES")
        var recreated = 0
        val dead = KeystoreSecureStore(MemoryBacking(), loadKey = { bad }, recreateKey = { recreated++; bad })
        val c = BillingClient(
            api = BillingApi({ serverUrl }), secure = dead, serverUrl = { serverUrl },
            purchases = { lookup }, nowMs = { now }, elapsedMs = { elapsed }, io = Dispatchers.Unconfined,
        )
        session()
        val e = pending { c.synchronize("tok") }
        assertEquals("保存エラー", e.diagnostic)
        assertEquals(0, recreated)
    }

    // ---- 審査用コード ----

    private val code = "TEST-CODE-2345-6789"

    private fun newClientWith(store: SecureStore) = BillingClient(
        api = BillingApi({ serverUrl }),
        secure = store,
        serverUrl = { serverUrl },
        purchases = { lookupCalls++; lookup },
        nowMs = { now },
        elapsedMs = { elapsed },
        io = Dispatchers.Unconfined,
    )

    private fun redeem(c: BillingClient) = runBlocking { c.redeemCode(code) }

    /** コードで Pro にした(acc1/ref1)クライアントを作る。要求は session と redeem の2回。 */
    private fun codeClient(): BillingClient {
        session()
        grant()
        val c = newClient()
        assertEquals(RedeemResult.SUCCESS, redeem(c))
        requests()
        return c
    }

    private fun assertState(c: BillingClient, pro: Boolean, viaCode: Boolean) {
        assertEquals("pro", pro, c.pro.value)
        assertEquals("viaCode", viaCode, c.viaCode.value)
    }

    @Test
    fun redeemStoresGrantAndTurnsPro() {
        session()
        grant()
        val c = newClient()
        assertState(c, pro = false, viaCode = false)
        assertEquals(RedeemResult.SUCCESS, redeem(c))
        assertState(c, pro = true, viaCode = true)
        val r = requests()
        assertEquals(listOf("/api/billing/session", "/api/billing/code/redeem"), r.map { it.url.encodedPath })
        assertEquals("s1", r[1].headers["X-Billing-Session"])
        assertEquals("""{"code":"$code"}""", r[1].body?.utf8())
        assertState(newClient(), pro = true, viaCode = true)
    }

    @Test
    fun redeemInvalidStaysFree() {
        session()
        error(400, "invalid_code")
        val c = newClient()
        assertEquals(RedeemResult.INVALID, redeem(c))
        assertState(c, pro = false, viaCode = false)
        assertState(newClient(), pro = false, viaCode = false)
    }

    @Test
    fun redeemRateLimitedIsBusy() {
        session()
        error(429, "billing_rate_limited")
        val c = newClient()
        assertEquals(RedeemResult.BUSY, redeem(c))
        assertState(c, pro = false, viaCode = false)
    }

    @Test
    fun redeemSessionRateLimitedIsBusy() {
        error(429, "billing_rate_limited")
        val c = newClient()
        assertEquals(RedeemResult.BUSY, redeem(c))
        assertState(c, pro = false, viaCode = false)

        // 401 のやり直しの中の session も同じ
        session()
        error(401, "billing_unauthorized")
        error(429, "billing_rate_limited")
        assertEquals(RedeemResult.BUSY, redeem(c))
        assertState(c, pro = false, viaCode = false)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun redeemNetworkAndServerErrorsFail() {
        session()
        error(503, "billing_unavailable")
        val c = newClient()
        assertEquals(RedeemResult.FAILED, redeem(c))
        // pro:false の応答は保存しない
        grant(pro = false, access = null)
        assertEquals(RedeemResult.FAILED, redeem(c))
        // 利用証の無い Pro は、後で取り消せなくなるので保存しない
        grant(access = null)
        assertEquals(RedeemResult.FAILED, redeem(c))
        assertState(c, pro = false, viaCode = false)
        assertState(newClient(), pro = false, viaCode = false)
        server.close()
        assertEquals(RedeemResult.FAILED, redeem(c))
        assertState(c, pro = false, viaCode = false)
    }

    @Test
    fun redeemSaveFailureStaysFree() {
        session()
        val c = newClient()
        runBlocking { c.appAccountToken() }
        secure.failWrites = true
        grant()
        assertEquals(RedeemResult.FAILED, redeem(c))
        assertState(c, pro = false, viaCode = false)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun redeem401RetriesOnceWithNewSession() {
        session()
        error(401, "billing_unauthorized")
        session("s2")
        grant()
        val c = newClient()
        assertEquals(RedeemResult.SUCCESS, redeem(c))
        assertState(c, pro = true, viaCode = true)
        val r = requests()
        assertEquals(
            listOf(
                "/api/billing/session", "/api/billing/code/redeem",
                "/api/billing/session", "/api/billing/code/redeem",
            ),
            r.map { it.url.encodedPath },
        )
        assertEquals("s2", r[3].headers["X-Billing-Session"])

        error(401, "billing_unauthorized")
        session("s3")
        error(401, "billing_unauthorized")
        assertEquals(RedeemResult.FAILED, redeem(c))
        // やり直しは1回だけ
        assertEquals(3, requests().size)
        assertState(c, pro = false, viaCode = false)
        assertState(newClient(), pro = false, viaCode = false)
    }

    @Test
    fun redeem401ThenCancelEndsNotPro() {
        val c = codeClient()
        error(401, "billing_unauthorized")
        server.enqueue(MockResponse.Builder().headersDelay(5, TimeUnit.SECONDS).body("{}").build())
        assertNull(runBlocking { withTimeoutOrNull(1_000) { c.redeemCode(code) } })
        assertState(c, pro = false, viaCode = false)
    }

    @Test
    fun redeemRequestsRecreation() {
        session()
        grant()
        redeem(newClient())
        assertEquals(listOf(credKey to true, credKey to true), secure.setCalls)
    }

    @Test
    fun markNotProKeepsCodeGrant() {
        val c = codeClient()
        secure.setCalls.clear()
        runBlocking { c.markNotPro() }
        assertState(c, pro = true, viaCode = true)
        assertTrue(secure.setCalls.isEmpty())
        assertEquals(bearer, runBlocking { c.authorization(false) })
        assertState(newClient(), pro = true, viaCode = true)
    }

    @Test
    fun unreadableStoreDoesNotDestroyCodeGrant() {
        codeClient()
        var failReads = 0
        val flaky = object : SecureStore by secure {
            override fun get(key: String): String? = if (failReads-- > 0) null else secure.get(key)
        }
        val c = newClientWith(flaky)
        failReads = 1
        runBlocking { c.markNotPro() }
        assertState(c, pro = false, viaCode = false)
        assertState(newClient(), pro = true, viaCode = true)
        // 次に読めたときは、表示を保存に合わせて戻す
        runBlocking { c.markNotPro() }
        assertState(c, pro = true, viaCode = true)
    }

    @Test
    fun rejectedPurchaseKeepsCodeGrant() {
        for (rejection in listOf("invalid_purchase", "purchase_not_found")) {
            val c = codeClient()
            error(400, rejection)
            assertFalse(runBlocking { c.synchronize("tok") })
            assertState(c, pro = true, viaCode = true)
            assertState(newClient(), pro = true, viaCode = true)
            assertEquals(bearer, runBlocking { c.authorization(false) })
            requests()
            secure.delete(credKey)
        }
    }

    @Test
    fun inactivePurchaseKeepsCodeGrant() {
        val c = codeClient()
        grant(pro = false, access = null)
        assertFalse(runBlocking { c.synchronize("tok") })
        assertState(c, pro = true, viaCode = true)
        assertState(newClient(), pro = true, viaCode = true)
        assertEquals(bearer, runBlocking { c.authorization(false) })
    }

    @Test
    fun activePurchaseReplacesCodeGrant() {
        val c = codeClient()
        grant(access = "acc2", refresh = "ref2")
        val (pro, seen) = recordingPro(c) { runBlocking { c.synchronize("tok") } }
        assertTrue(pro)
        assertEquals(listOf(true), seen)
        assertState(c, pro = true, viaCode = false)
        assertState(newClient(), pro = true, viaCode = false)
        runBlocking { c.markNotPro() }
        assertState(c, pro = false, viaCode = false)
    }

    @Test
    fun codeRefreshKeepsViaCode() {
        val c = codeClient()
        grant(access = "acc2", refresh = "ref2")
        assertEquals("Bearer acc2", runBlocking { c.authorization(true) }["Authorization"])
        assertState(c, pro = true, viaCode = true)
        assertState(newClient(), pro = true, viaCode = true)
        // 更新が pro:false なら viaCode も残さない
        grant(pro = false, access = null)
        runBlocking { c.authorization(true) }
        assertState(c, pro = false, viaCode = false)
        assertState(newClient(), pro = false, viaCode = false)
    }

    @Test
    fun revokedCodeEndsPro() {
        val c = codeClient()
        error(400, "purchase_not_found")
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(true) })
        assertEquals(1, lookupCalls)
        assertState(c, pro = false, viaCode = false)
        assertState(newClient(), pro = false, viaCode = false)
    }

    @Test
    fun codeRefresh401EndsPro() {
        val c = codeClient()
        error(401, "billing_unauthorized")
        assertEquals(emptyMap<String, String>(), runBlocking { c.authorization(true) })
        assertState(c, pro = false, viaCode = false)
        assertState(newClient(), pro = false, viaCode = false)
    }

    @Test
    fun oldCredentialsWithoutViaCodeLoad() {
        secure.set(credKey, """{"session":"s1","appAccountToken":"u1","accessToken":"a","refreshToken":"r","pro":true}""")
        assertState(newClient(), pro = true, viaCode = false)
    }

    @Test
    fun codeDoesNotLeak() {
        // 成功: 結果にも保存内容にもコードが入らない
        session()
        grant()
        val c = newClient()
        val result = redeem(c)
        assertEquals(RedeemResult.SUCCESS, result)
        assertFalse(result.toString().contains(code))
        assertFalse(checkNotNull(secure.get(credKey)).contains(code))

        // 失敗: サーバーの文言にコードがあっても、例外には入らない
        val api = BillingApi({ serverUrl })
        for ((status, name) in listOf(400 to "invalid_code", 401 to "billing_unauthorized", 429 to "billing_rate_limited")) {
            error(status, name, code)
            val e = try {
                runBlocking { api.redeemCode("s1", code) }
                throw AssertionError("BillingApiError が投げられるはず")
            } catch (e: BillingApiError) {
                e
            }
            assertEquals(name, (e as BillingApiError.Http).code)
            assertFalse(e.toString().contains(code))
            assertFalse((e.message ?: "").contains(code))
            assertFalse(e.stackTraceToString().contains(code))
        }
    }

    @Test
    fun concurrentRedeemAndPurchaseStartShareOneSession() {
        val sessions = java.util.concurrent.atomic.AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.url.encodedPath == "/api/billing/session") {
                    sessions.incrementAndGet()
                    MockResponse.Builder().headersDelay(200, TimeUnit.MILLISECONDS)
                        .body("""{"session":"s1","appAccountToken":"u1"}""").build()
                } else {
                    MockResponse.Builder()
                        .body("""{"pro":true,"expiresAt":${now + 60_000},"accessToken":"acc1","refreshToken":"ref1"}""")
                        .build()
                }
        }
        val c = newClient()
        runBlocking {
            val redeeming = async { c.redeemCode(code) }
            val token = async { c.appAccountToken() }
            assertEquals(RedeemResult.SUCCESS, redeeming.await())
            assertEquals("u1", token.await())
        }
        assertEquals(1, sessions.get())
        assertState(newClient(), pro = true, viaCode = true)
        assertEquals(bearer, runBlocking { c.authorization(false) })
    }
}
