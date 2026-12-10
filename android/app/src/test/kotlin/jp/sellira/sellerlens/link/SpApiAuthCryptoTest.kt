package jp.sellira.sellerlens.link

import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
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

    /** テスト側でサーバー役を務める(使い捨て鍵 → ECDH → HKDF → AES-GCM)。 */
    private fun serverEncrypt(appPublic: ByteArray, plaintext: ByteArray): Triple<ByteArray, ByteArray, ByteArray> {
        val eph = SpApiAuthCrypto.generateKeyPair()
        val spec = java.security.AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec("secp256r1"))
        }.getParameterSpec(java.security.spec.ECParameterSpec::class.java)
        val point = java.security.spec.ECPoint(
            BigInteger(1, appPublic.copyOfRange(1, 33)),
            BigInteger(1, appPublic.copyOfRange(33, 65)),
        )
        val appKey = KeyFactory.getInstance("EC").generatePublic(java.security.spec.ECPublicKeySpec(point, spec))
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(eph.privateKey)
            doPhase(appKey, true)
            generateSecret()
        }
        val label = SpApiAuthCrypto.LABEL.toByteArray(Charsets.UTF_8)
        val key = SpApiAuthCrypto.hkdfSha256(shared, ByteArray(32), label + eph.publicKeyRaw + appPublic, 32)
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(label)
        return Triple(eph.publicKeyRaw, iv, cipher.doFinal(plaintext))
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
