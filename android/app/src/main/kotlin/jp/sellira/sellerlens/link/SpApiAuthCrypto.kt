package jp.sellira.sellerlens.link

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Amazon 連携の戻り(サーバーが暗号化した値)を復号する。サーバー側 `_encryptForApp` と同じ仕様。
 * P-256 の ECDH → HKDF-SHA256 → AES-256-GCM。Android の API に触れない(JVM の単体テストで動く)。
 */
object SpApiAuthCrypto {
    const val LABEL = "sellerlens-spapi-auth-v2"

    /** [publicKeyRaw] は 0x04 ‖ X(32) ‖ Y(32)。秘密鍵は保存せず、連携の間だけ持つ。 */
    class AppKeyPair(val privateKey: PrivateKey, val publicKeyRaw: ByteArray) {
        override fun toString(): String = "AppKeyPair(...)"
    }

    private val curveSpec: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
            .getParameterSpec(ECParameterSpec::class.java)
    }

    // NIST P-256: y^2 = x^3 - 3x + b (mod p)
    private val P = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
    private val B = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)

    fun generateKeyPair(): AppKeyPair {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        val pair = gen.generateKeyPair()
        val w = (pair.public as ECPublicKey).w
        val raw = ByteArray(65)
        raw[0] = 0x04
        fixed32(w.affineX).copyInto(raw, 1)
        fixed32(w.affineY).copyInto(raw, 33)
        return AppKeyPair(pair.private, raw)
    }

    /** 復号できなければ null(例外を外へ出さない)。 */
    fun decrypt(keyPair: AppKeyPair, epk: ByteArray, iv: ByteArray, ct: ByteArray): ByteArray? {
        return try {
            if (iv.size != 12 || ct.size < 16 || !isOnCurve(epk)) return null
            val point = ECPoint(BigInteger(1, epk.copyOfRange(1, 33)), BigInteger(1, epk.copyOfRange(33, 65)))
            val peer = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, curveSpec))
            val shared = KeyAgreement.getInstance("ECDH").run {
                init(keyPair.privateKey)
                doPhase(peer, true)
                generateSecret()
            }
            val label = LABEL.toByteArray(Charsets.UTF_8)
            val key = hkdfSha256(shared, ByteArray(32), label + epk + keyPair.publicKeyRaw, 32)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(label)
            cipher.doFinal(ct)
        } catch (_: Exception) {
            null
        }
    }

    fun base64UrlEncode(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** `[A-Za-z0-9_-]` 以外・長さ不正・空は null。 */
    fun base64UrlDecode(text: String): ByteArray? {
        if (text.isEmpty() || text.length % 4 == 1) return null
        if (!text.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }) return null
        return try {
            Base64.getUrlDecoder().decode(text)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    internal fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(salt, ikm)
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            t = hmac(prk, t + info + byteArrayOf(counter.toByte()))
            out.write(t)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    internal fun isOnCurve(raw: ByteArray): Boolean {
        if (raw.size != 65 || raw[0].toInt() != 0x04) return false
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        if (x >= P || y >= P) return false
        val lhs = y.multiply(y).mod(P)
        val rhs = x.pow(3).subtract(x.multiply(BigInteger.valueOf(3))).add(B).mod(P)
        return lhs == rhs
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun fixed32(v: BigInteger): ByteArray {
        val b = v.toByteArray()
        return when {
            b.size == 32 -> b
            b.size > 32 -> b.copyOfRange(b.size - 32, b.size)
            else -> ByteArray(32 - b.size) + b
        }
    }
}
