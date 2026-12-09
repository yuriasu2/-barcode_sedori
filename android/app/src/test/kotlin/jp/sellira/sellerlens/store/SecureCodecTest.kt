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

    @Test fun tamperedCiphertextGivesNull() {
        val encoded = codec.encrypt("secret-value")
        // 末尾の文字を、別の有効な Base64 文字に差し替える(Base64 として正しいまま、GCM タグの検証だけが失敗する)。
        // パディング '=' を避けるため、末尾が '=' でない位置の文字を変える。
        val idx = encoded.indexOfLast { it != '=' }
        val replacement = if (encoded[idx] == 'A') 'B' else 'A'
        val tampered = encoded.substring(0, idx) + replacement + encoded.substring(idx + 1)
        assertNotEquals(encoded, tampered)
        assertNull(codec.decrypt(tampered))
        // 元の文字列は引き続き復号できる(改ざん判定が単なる形式エラーでないことの対照)
        assertEquals("secret-value", codec.decrypt(encoded))
    }

    @Test fun wrongKeyGivesNull() {
        val encoded = codec.encrypt("secret-value")
        assertNull(SecureCodec { newKey() }.decrypt(encoded))
    }

    @Test fun garbageGivesNull() {
        for (s in listOf("", "x", "!!!not-base64!!!", "AAAA")) assertNull(codec.decrypt(s))
    }

    @Test fun tooShortValidBase64GivesNull() {
        // 12バイト未満(IV すら入らない)と、ちょうど IV だけ(タグ無し)
        assertNull(codec.decrypt(java.util.Base64.getEncoder().encodeToString(ByteArray(5))))
        assertNull(codec.decrypt(java.util.Base64.getEncoder().encodeToString(ByteArray(12))))
    }
}
