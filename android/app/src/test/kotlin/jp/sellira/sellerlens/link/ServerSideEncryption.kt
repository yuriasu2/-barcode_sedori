package jp.sellira.sellerlens.link

import java.math.BigInteger
import java.security.KeyFactory
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** テスト用。サーバー役の暗号化(使い捨て鍵 → ECDH → HKDF → AES-GCM)。(epk, iv, ct) を返す。 */
internal fun serverEncrypt(appPublic: ByteArray, plaintext: ByteArray): Triple<ByteArray, ByteArray, ByteArray> {
    val eph = SpApiAuthCrypto.generateKeyPair()
    val spec = java.security.AlgorithmParameters.getInstance("EC").apply {
        init(ECGenParameterSpec("secp256r1"))
    }.getParameterSpec(ECParameterSpec::class.java)
    val point = ECPoint(
        BigInteger(1, appPublic.copyOfRange(1, 33)),
        BigInteger(1, appPublic.copyOfRange(33, 65)),
    )
    val appKey = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, spec))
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
