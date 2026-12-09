package jp.sellira.sellerlens.store

import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SecureCodecTest {
    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val key = newKey()
    private val codec = SecureCodec { key }

    @Test fun roundTrip() {
        assertEquals("Atzr|秘密", codec.decrypt(codec.encrypt("Atzr|秘密")))
    }

    @Test fun emptyStringRoundTrips() {
        assertEquals("", codec.decrypt(codec.encrypt("")))
    }

    @Test fun sameInputGivesDifferentCiphertext() {
        assertNotEquals(codec.encrypt("a"), codec.encrypt("a"))
    }

    @Test fun ivIsFreshForEachEncryption() {
        val decoder = java.util.Base64.getDecoder()
        val a = decoder.decode(codec.encrypt("a")).copyOfRange(0, 12)
        val b = decoder.decode(codec.encrypt("a")).copyOfRange(0, 12)
        assertFalse(a.contentEquals(b))
    }

    private fun flipByte(encoded: String, index: Int): String {
        val raw = java.util.Base64.getDecoder().decode(encoded)
        val i = if (index >= 0) index else raw.size + index
        raw[i] = (raw[i].toInt() xor 1).toByte()
        return java.util.Base64.getEncoder().encodeToString(raw)
    }

    @Test fun tamperedCiphertextGivesNull() {
        // 毎回ランダムな IV に対して決定的に GCM 認証失敗を起こすため、デコード後のバイトを1ビット反転する。
        repeat(50) {
            val encoded = codec.encrypt("secret-value")
            for (index in listOf(12 /* 暗号文本体の先頭 */, -1 /* タグの末尾 */)) {
                val tampered = flipByte(encoded, index)
                assertNotEquals(encoded, tampered)
                assertNull(codec.decrypt(tampered))
                assertEquals(DecryptResult.BadData, codec.open(tampered))
            }
            assertEquals("secret-value", codec.decrypt(encoded))
        }
    }

    @Test fun wrongKeyGivesNull() {
        val encoded = codec.encrypt("secret-value")
        val other = SecureCodec { newKey() }
        assertNull(other.decrypt(encoded))
        assertEquals(DecryptResult.BadData, other.open(encoded))
    }

    @Test fun garbageGivesNull() {
        for (s in listOf("", "x", "!!!not-base64!!!", "AAAA")) {
            assertNull(codec.decrypt(s))
            assertEquals(DecryptResult.BadData, codec.open(s))
        }
    }

    @Test fun tooShortValidBase64GivesNull() {
        // 12バイト未満(IV すら入らない)と、ちょうど IV だけ(タグ無し)
        assertNull(codec.decrypt(java.util.Base64.getEncoder().encodeToString(ByteArray(5))))
        assertNull(codec.decrypt(java.util.Base64.getEncoder().encodeToString(ByteArray(12))))
    }

    @Test fun validValueGivesOk() {
        assertEquals(DecryptResult.Ok("v"), codec.open(codec.encrypt("v")))
    }

    @Test fun throwingKeySupplierGivesUnavailable() {
        val encoded = codec.encrypt("v")
        val broken = SecureCodec { throw java.security.ProviderException("keystore down") }
        assertEquals(DecryptResult.Unavailable, broken.open(encoded))
        assertNull(broken.decrypt(encoded))
    }
}
