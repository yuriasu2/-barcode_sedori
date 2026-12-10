package jp.sellira.sellerlens.link

import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SpApiAuthCryptoTest {

    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun loadVector(): JsonObject {
        val file = File("../../server/test/fixtures/spapi-auth-v2-vector.json")
        if (!file.exists()) fail("既知の入力が見つからない: ${file.absolutePath}")
        return Json.parseToJsonElement(file.readText()).jsonObject
    }

    @Test
    fun decryptsServerVector() {
        val v = loadVector()
        fun s(k: String) = v[k]!!.jsonPrimitive.content
        val priv = KeyFactory.getInstance("EC")
            .generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(s("appPrivateKeyPkcs8"))))
        val pair = SpApiAuthCrypto.AppKeyPair(priv, SpApiAuthCrypto.base64UrlDecode(s("appPublicKey"))!!)
        val plain = SpApiAuthCrypto.decrypt(
            pair,
            SpApiAuthCrypto.base64UrlDecode(s("epk"))!!,
            SpApiAuthCrypto.base64UrlDecode(s("iv"))!!,
            SpApiAuthCrypto.base64UrlDecode(s("ct"))!!,
        )
        assertNotNull(plain)
        val creds = SpApiAuthCallback.credentials(plain!!)
        assertNotNull(creds)
        val expected = v["plaintext"]!!.jsonObject
        assertEquals(expected["refresh_token"]!!.jsonPrimitive.content, creds!!.refreshToken)
        assertEquals(expected["selling_partner_id"]!!.jsonPrimitive.content, creds.sellerId)
    }

    @Test
    fun hkdfMatchesRfc5869Case1() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = ByteArray(13) { it.toByte() }
        val info = ByteArray(10) { (0xf0 + it).toByte() }
        val out = SpApiAuthCrypto.hkdfSha256(ikm, salt, info, 42)
        assertArrayEquals(
            hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"),
            out,
        )
    }

    @Test
    fun generatedPublicKeyIsUncompressedPoint() {
        val a = SpApiAuthCrypto.generateKeyPair()
        val b = SpApiAuthCrypto.generateKeyPair()
        assertEquals(65, a.publicKeyRaw.size)
        assertEquals(0x04, a.publicKeyRaw[0].toInt())
        assertTrue(SpApiAuthCrypto.isOnCurve(a.publicKeyRaw))
        assertFalse(a.publicKeyRaw.contentEquals(b.publicKeyRaw))
    }

    @Test
    fun roundTripWithFreshKeys() {
        val app = SpApiAuthCrypto.generateKeyPair()
        val body = """{"refresh_token":"Atzr|x","selling_partner_id":"A1"}""".toByteArray()
        val (epk, iv, ct) = serverEncrypt(app.publicKeyRaw, body)
        assertArrayEquals(body, SpApiAuthCrypto.decrypt(app, epk, iv, ct))
    }

    @Test
    fun rejectsTamperedCiphertext() {
        val app = SpApiAuthCrypto.generateKeyPair()
        val (epk, iv, ct) = serverEncrypt(app.publicKeyRaw, "hello".toByteArray())
        assertNotNull(SpApiAuthCrypto.decrypt(app, epk, iv, ct))
        assertNull(SpApiAuthCrypto.decrypt(app, epk, iv, ct.clone().also { it[0] = (it[0].toInt() xor 1).toByte() }))
        assertNull(SpApiAuthCrypto.decrypt(app, epk, iv.clone().also { it[0] = (it[0].toInt() xor 1).toByte() }, ct))
        assertNull(SpApiAuthCrypto.decrypt(SpApiAuthCrypto.generateKeyPair(), epk, iv, ct))
    }

    @Test
    fun rejectsPointNotOnCurve() {
        val app = SpApiAuthCrypto.generateKeyPair()
        val (epk, iv, ct) = serverEncrypt(app.publicKeyRaw, "hello".toByteArray())
        assertNull(SpApiAuthCrypto.decrypt(app, epk.clone().also { it[64] = (it[64].toInt() xor 1).toByte() }, iv, ct))
        val badY = epk.clone().also { it[64] = (it[64].toInt() xor 1).toByte() }
        assertFalse(SpApiAuthCrypto.isOnCurve(badY))
        assertTrue(SpApiAuthCrypto.isOnCurve(epk))
        // 範囲チェックだけが拒否の理由になる入力: 座標に p を足しても曲線の式(mod p)は満たす。
        val p = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
        val bConst = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
        var x = BigInteger.ONE
        var y: BigInteger
        while (true) {
            val rhs = x.pow(3).subtract(x.multiply(BigInteger.valueOf(3))).add(bConst).mod(p)
            y = rhs.modPow(p.add(BigInteger.ONE).shiftRight(2), p) // p ≡ 3 (mod 4)
            if (y.multiply(y).mod(p) == rhs) break
            x = x.add(BigInteger.ONE)
        }
        fun point(px: BigInteger, py: BigInteger): ByteArray? {
            if (px.bitLength() > 256 || py.bitLength() > 256) return null
            fun fixed(v: BigInteger): ByteArray {
                val raw = v.toByteArray().let { if (it.size > 1 && it[0].toInt() == 0) it.copyOfRange(1, it.size) else it }
                return ByteArray(32 - raw.size) + raw
            }
            return byteArrayOf(0x04) + fixed(px) + fixed(py)
        }
        assertTrue(SpApiAuthCrypto.isOnCurve(point(x, y)!!))
        assertFalse(SpApiAuthCrypto.isOnCurve(point(x.add(p), y)!!))
        // y + p は多くの場合 32 バイトに収まらない(収まるときだけ確かめる)
        point(x, y.add(p))?.let { assertFalse(SpApiAuthCrypto.isOnCurve(it)) }
        assertNull(SpApiAuthCrypto.decrypt(app, epk.copyOf(64), iv, ct))
        assertNull(SpApiAuthCrypto.decrypt(app, epk.clone().also { it[0] = 0x02 }, iv, ct))
    }

    @Test
    fun base64UrlRejectsPaddingAndForeignCharacters() {
        assertArrayEquals(byteArrayOf(1, 2, 3), SpApiAuthCrypto.base64UrlDecode("AQID"))
        for (bad in listOf("AQID=", "AQ+D", "AQ/D", "", "A")) {
            assertNull("入力: $bad", SpApiAuthCrypto.base64UrlDecode(bad))
        }
        assertEquals("AQID", SpApiAuthCrypto.base64UrlEncode(byteArrayOf(1, 2, 3)))
        assertEquals("AQI", SpApiAuthCrypto.base64UrlEncode(byteArrayOf(1, 2)))
    }
}
