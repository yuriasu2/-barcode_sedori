package jp.sellira.sellerlens.link

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpApiAuthCallbackTest {

    private fun enc(b: ByteArray) = SpApiAuthCrypto.base64UrlEncode(b)
    private val epkBytes = ByteArray(65) { (it + 1).toByte() }.also { it[0] = 0x04 }
    private val ivBytes = ByteArray(12) { (it + 50).toByte() }
    private val ctBytes = ByteArray(40) { (it + 100).toByte() }
    private val e = enc(epkBytes)
    private val i = enc(ivBytes)
    private val c = enc(ctBytes)
    private val base = "barcodesedori://spapi-auth"

    private fun parse(u: String) = SpApiAuthCallback.parse(u)

    @Test
    fun parsesEncrypted() {
        val r = parse("$base?v=2&epk=$e&iv=$i&ct=$c")
        assertTrue(r is SpApiAuthCallback.Encrypted)
        r as SpApiAuthCallback.Encrypted
        assertArrayEquals(epkBytes, r.epk)
        assertArrayEquals(ivBytes, r.iv)
        assertArrayEquals(ctBytes, r.ct)
    }

    @Test
    fun schemeIsCaseInsensitive() {
        assertTrue(parse("BARCODESEDORI://spapi-auth?v=2&epk=$e&iv=$i&ct=$c") is SpApiAuthCallback.Encrypted)
    }

    @Test
    fun userinfoOrPortMakesItNotOurs() {
        assertEquals(SpApiAuthCallback.NotOurs, parse("barcodesedori://user@spapi-auth?v=2&epk=$e&iv=$i&ct=$c"))
        assertEquals(SpApiAuthCallback.NotOurs, parse("barcodesedori://spapi-auth:80?v=2&epk=$e&iv=$i&ct=$c"))
    }

    @Test
    fun foreignSchemeOrHostIsNotOurs() {
        assertEquals(SpApiAuthCallback.NotOurs, parse("https://spapi-auth?v=2&epk=$e&iv=$i&ct=$c"))
        assertEquals(SpApiAuthCallback.NotOurs, parse("barcodesedori://other?v=2&epk=$e&iv=$i&ct=$c"))
        assertEquals(SpApiAuthCallback.NotOurs, parse("not a url"))
        assertEquals(SpApiAuthCallback.NotOurs, parse(""))
    }

    @Test
    fun plaintextFormAndExtraFieldsAreRejected() {
        assertEquals(SpApiAuthCallback.Rejected, parse("$base?refresh_token=tok&selling_partner_id=S"))
        assertEquals(SpApiAuthCallback.Rejected, parse("$base?v=2&epk=$e&iv=$i&ct=$c&refresh_token=tok"))
    }

    @Test
    fun badVersionOrMissingOrDuplicateRejected() {
        assertEquals(SpApiAuthCallback.Rejected, parse("$base?v=1&epk=$e&iv=$i&ct=$c"))
        assertEquals(SpApiAuthCallback.Rejected, parse("$base?epk=$e&iv=$i&ct=$c"))
        assertEquals(SpApiAuthCallback.Rejected, parse("$base?v=2&epk=$e&iv=$i"))
        assertEquals(SpApiAuthCallback.Rejected, parse("$base?v=2&epk=$e&epk=$e&iv=$i&ct=$c"))
        assertEquals(SpApiAuthCallback.Rejected, parse(base))
    }

    @Test
    fun badLengthsRejected() {
        fun url(epk: ByteArray = epkBytes, iv: ByteArray = ivBytes, ct: ByteArray = ctBytes) =
            "$base?v=2&epk=${enc(epk)}&iv=${enc(iv)}&ct=${enc(ct)}"
        assertEquals(SpApiAuthCallback.Rejected, parse(url(epk = epkBytes.copyOf(64))))
        assertEquals(SpApiAuthCallback.Rejected, parse(url(epk = epkBytes.clone().also { it[0] = 0x02 })))
        assertEquals(SpApiAuthCallback.Rejected, parse(url(iv = ivBytes.copyOf(11))))
        assertEquals(SpApiAuthCallback.Rejected, parse(url(ct = ByteArray(16))))
        assertTrue(parse(url(ct = ByteArray(17))) is SpApiAuthCallback.Encrypted)
        assertTrue(parse(url(ct = ByteArray(4096))) is SpApiAuthCallback.Encrypted)
        assertEquals(SpApiAuthCallback.Rejected, parse(url(ct = ByteArray(4097))))
    }

    @Test
    fun nonBase64UrlCharactersRejected() {
        assertEquals(SpApiAuthCallback.Rejected, parse("$base?v=2&epk=${e.dropLast(1)}%2B&iv=$i&ct=$c"))
        assertEquals(SpApiAuthCallback.Rejected, parse("$base?v=2&epk=$e=&iv=$i&ct=$c"))
        assertEquals(SpApiAuthCallback.Rejected, parse("$base?v=2&epk=${e.dropLast(1)}+&iv=$i&ct=$c"))
    }

    private fun creds(json: String) = SpApiAuthCallback.credentials(json.toByteArray(Charsets.UTF_8))

    @Test
    fun credentialsParsed() {
        val r = creds("""{"refresh_token":"Atzr|x","selling_partner_id":"A1"}""")
        assertNotNull(r)
        assertEquals("Atzr|x", r!!.refreshToken)
        assertEquals("A1", r.sellerId)
        assertNotNull(creds("""{"refresh_token":"Atzr|x","selling_partner_id":"A1","extra":1}"""))
    }

    @Test
    fun credentialsInvalidAreNull() {
        assertNull(creds("""{"refresh_token":"Atzr|x","selling_partner_id":""}"""))
        assertNull(creds("""{"refresh_token":"Atzr|x"}"""))
        assertNull(creds("""{"selling_partner_id":"A1"}"""))
        assertNull(creds("{\"refresh_token\":\"a\\nb\",\"selling_partner_id\":\"A1\"}"))
        assertNull(creds("""{"refresh_token":"あ","selling_partner_id":"A1"}"""))
        assertNull(creds("not json"))
        assertNull(creds("""["a","b"]"""))
        assertNull(creds("""{"refresh_token":1,"selling_partner_id":"A1"}"""))
    }

    @Test
    fun credentialsToStringHidesValues() {
        val s = SpApiCredentials("SECRET-TOKEN", "SELLER-ID-1").toString()
        assertFalse(s.contains("SECRET-TOKEN"))
        assertFalse(s.contains("SELLER-ID-1"))
    }
}
