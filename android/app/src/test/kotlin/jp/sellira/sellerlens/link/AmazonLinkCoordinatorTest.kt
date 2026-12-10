package jp.sellira.sellerlens.link

import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.fakes.RecordingSink
import jp.sellira.sellerlens.store.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AmazonLinkCoordinatorTest {
    private val token = "Atzr|secret-token-value"
    private val seller = "A1SECRETSELLER"
    private val secure = InMemorySecureStore()
    private val settings = SettingsStore(InMemoryKeyValueStore(), secure, isDebug = true, io = Dispatchers.Unconfined)
    private val sink = RecordingSink()
    private var now = 1_000L
    private val keyA = SpApiAuthCrypto.generateKeyPair()
    private val keyB = SpApiAuthCrypto.generateKeyPair()
    private val keys = ArrayDeque(listOf(keyA, keyB))

    private fun coordinator(url: String = "https://api.example.test", debug: Boolean = false) =
        AmazonLinkCoordinator(
            settings, Analytics(sink), { url }, debug, { now },
            newKeyPair = { keys.removeFirst() },
        )

    private fun body(t: String = token, s: String = seller) =
        """{"refresh_token":"$t","selling_partner_id":"$s"}"""

    private fun callbackFor(key: SpApiAuthCrypto.AppKeyPair, plaintext: String = body()): String {
        val (epk, iv, ct) = serverEncrypt(key.publicKeyRaw, plaintext.toByteArray())
        val e = SpApiAuthCrypto.base64UrlEncode(epk)
        val i = SpApiAuthCrypto.base64UrlEncode(iv)
        val c = SpApiAuthCrypto.base64UrlEncode(ct)
        return "barcodesedori://spapi-auth?v=2&epk=$e&iv=$i&ct=$c"
    }

    private fun assertNoSecrets(c: AmazonLinkCoordinator) {
        val m = c.message.value ?: return
        assertFalse(m.contains("secret-token-value"))
        assertFalse(m.contains("A1SECRETSELLER"))
    }

    private fun assertNotSaved() {
        assertFalse(settings.spApiLinkUsable.value)
        assertEquals("", settings.spapiRefreshToken.value)
    }

    @Test
    fun beginBuildsLoginUrlWithPublicKey() {
        val c = coordinator()
        val pk = SpApiAuthCrypto.base64UrlEncode(keyA.publicKeyRaw)
        assertEquals("https://api.example.test/oauth/login?platform=android&pk=$pk", c.begin())
    }

    @Test
    fun beginRejectsNonHttps() {
        val c = coordinator("http://api.example.test", debug = true)
        assertNull(c.begin())
        assertEquals(AmazonLinkMessages.START_FAILED, c.message.value)
    }

    @Test
    fun beginAllowsLocalDebugServerOnlyInDebug() {
        assertTrue(coordinator("http://10.0.2.2:8787", debug = true).begin() != null)
        keys.addFirst(keyA)
        assertNull(coordinator("http://10.0.2.2:8787", debug = false).begin())
    }

    @Test
    fun completesAndSaves() = runBlocking {
        val c = coordinator()
        c.begin()
        assertTrue(c.handleCallback(callbackFor(keyA)))
        assertTrue(settings.spApiLinkUsable.value)
        assertEquals(token, settings.spapiRefreshToken.value)
        assertEquals(seller, settings.spapiSellerId.value)
        assertEquals(AmazonLinkMessages.COMPLETED, c.message.value)
        assertEquals(listOf("amazon_link_completed"), sink.events.map { it.first })
        assertNoSecrets(c)
    }

    @Test
    fun rejectsCallbackWithoutFlow() = runBlocking {
        val c = coordinator()
        assertTrue(c.handleCallback(callbackFor(keyA)))
        assertNotSaved()
        assertEquals(AmazonLinkMessages.RESULT_INVALID, c.message.value)
        assertEquals(0, sink.events.size)
    }

    @Test
    fun rejectsSecondUseOfSameCallback() = runBlocking {
        val c = coordinator()
        c.begin()
        val url = callbackFor(keyA)
        c.handleCallback(url)
        // 成功の案内がまだ読まれていないうちに、遅れて同じ戻りが届いても、保存も案内も変わらない。
        assertTrue(c.handleCallback(url))
        assertTrue(settings.spApiLinkUsable.value)
        assertEquals(token, settings.spapiRefreshToken.value)
        assertEquals(AmazonLinkMessages.COMPLETED, c.message.value)
    }

    @Test
    fun secondUseAfterMessageWasReadIsInvalid() = runBlocking {
        val c = coordinator()
        c.begin()
        val url = callbackFor(keyA)
        c.handleCallback(url)
        settings.clearSpapiLink()
        c.consumeMessage()
        assertTrue(c.handleCallback(url))
        assertNotSaved()
        assertEquals(AmazonLinkMessages.RESULT_INVALID, c.message.value)
    }

    @Test
    fun failedBeginDiscardsPreviousKey() = runBlocking {
        var url = "https://api.example.test"
        val c = AmazonLinkCoordinator(
            settings, Analytics(sink), { url }, false, { now },
            newKeyPair = { keys.removeFirst() },
        )
        assertTrue(c.begin() != null)
        val issuedBefore = callbackFor(keyA)
        url = "http://insecure.example.test"
        assertNull(c.begin())
        assertEquals(AmazonLinkMessages.START_FAILED, c.message.value)
        c.consumeMessage()
        assertTrue(c.handleCallback(issuedBefore))
        assertNotSaved()
        assertEquals(AmazonLinkMessages.RESULT_INVALID, c.message.value)
    }

    @Test
    fun rejectsCallbackForOlderFlow() = runBlocking {
        val c = coordinator()
        c.begin()
        c.begin()
        assertTrue(c.handleCallback(callbackFor(keyA)))
        assertNotSaved()
        assertEquals(AmazonLinkMessages.RESULT_INVALID, c.message.value)
    }

    @Test
    fun rejectsExpiredFlow() = runBlocking {
        val c = coordinator()
        c.begin()
        now += AmazonLinkCoordinator.FLOW_TTL_MS + 1
        assertTrue(c.handleCallback(callbackFor(keyA)))
        assertNotSaved()
        assertEquals(AmazonLinkMessages.RESULT_INVALID, c.message.value)
    }

    @Test
    fun acceptsFlowAtExactTtl() = runBlocking {
        val c = coordinator()
        c.begin()
        now += AmazonLinkCoordinator.FLOW_TTL_MS
        c.handleCallback(callbackFor(keyA))
        assertEquals(AmazonLinkMessages.COMPLETED, c.message.value)
    }

    @Test
    fun rejectsPlaintextCallback() = runBlocking {
        val c = coordinator()
        c.begin()
        assertTrue(c.handleCallback("barcodesedori://spapi-auth?refresh_token=tok&selling_partner_id=S"))
        assertNotSaved()
        assertEquals(AmazonLinkMessages.RESULT_INVALID, c.message.value)
        assertNoSecrets(c)
    }

    @Test
    fun rejectsEmptySellerId() = runBlocking {
        val c = coordinator()
        c.begin()
        assertTrue(c.handleCallback(callbackFor(keyA, body(s = ""))))
        assertNotSaved()
        assertEquals(AmazonLinkMessages.RESULT_INVALID, c.message.value)
    }

    @Test
    fun reportsStorageFailure() = runBlocking {
        val c = coordinator()
        c.begin()
        secure.failWrites = true
        assertTrue(c.handleCallback(callbackFor(keyA)))
        assertEquals(AmazonLinkMessages.SAVE_FAILED, c.message.value)
        assertFalse(settings.spApiLinkUsable.value)
        assertEquals(0, sink.events.size)
        assertNoSecrets(c)
    }

    @Test
    fun ignoresForeignUrl() = runBlocking {
        val c = coordinator()
        c.begin()
        assertFalse(c.handleCallback("https://example.com/"))
        assertFalse(c.handleCallback("barcodesedori://other"))
        assertNull(c.message.value)
        assertTrue(c.handleCallback(callbackFor(keyA)))
        assertEquals(AmazonLinkMessages.COMPLETED, c.message.value)
    }

    @Test
    fun cancelDropsPendingKey() = runBlocking {
        val c = coordinator()
        c.begin()
        c.cancel()
        assertTrue(c.handleCallback(callbackFor(keyA)))
        assertNotSaved()
        assertEquals(AmazonLinkMessages.RESULT_INVALID, c.message.value)
    }

    @Test
    fun failStartDropsKeyAndReports() = runBlocking {
        val c = coordinator()
        c.begin()
        c.failStart()
        assertEquals(AmazonLinkMessages.START_FAILED, c.message.value)
        c.consumeMessage()
        assertNull(c.message.value)
        assertTrue(c.handleCallback(callbackFor(keyA)))
        assertNotSaved()
    }

    @Test
    fun concurrentCallbacksUseKeyOnlyOnce() = runBlocking {
        val c = coordinator()
        c.begin()
        val url = callbackFor(keyA)
        val results = (1..8).map { async(Dispatchers.Default) { c.handleCallback(url) } }.awaitAll()
        assertTrue(results.all { it })
        assertEquals(1, sink.events.size)
    }

    @Test
    fun messageNeverContainsSecrets() = runBlocking {
        val creds = SpApiCredentials(token, seller)
        fun assertClean(c: AmazonLinkCoordinator) {
            val m = checkNotNull(c.message.value)
            assertFalse(m.contains(token))
            assertFalse(m.contains(seller))
            for (text in listOf(creds.toString(), keyA.toString(), keyB.toString())) {
                assertFalse(text.contains(token))
                assertFalse(text.contains(seller))
            }
        }
        // 成功
        val ok = coordinator()
        ok.begin()
        ok.handleCallback(callbackFor(keyA))
        assertEquals(AmazonLinkMessages.COMPLETED, ok.message.value)
        assertClean(ok)
        // 拒否(別の鍵で暗号化された戻り)
        settings.clearSpapiLink()
        keys.addFirst(keyA)
        val rejected = coordinator()
        rejected.begin()
        rejected.handleCallback(callbackFor(keyB))
        assertEquals(AmazonLinkMessages.RESULT_INVALID, rejected.message.value)
        assertClean(rejected)
        // 保存失敗
        secure.failWrites = true
        keys.addFirst(keyA)
        val failed = coordinator()
        failed.begin()
        failed.handleCallback(callbackFor(keyA))
        assertEquals(AmazonLinkMessages.SAVE_FAILED, failed.message.value)
        assertClean(failed)
    }
}
