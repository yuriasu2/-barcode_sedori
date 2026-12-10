package jp.sellira.sellerlens.store

import java.security.ProviderException
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeystoreSecureStoreRecoveryTest {
    private class MemoryBacking : SecureBacking {
        val map = mutableMapOf<String, String>()
        var writeResult = true
        override fun read(key: String): String? = map[key]
        override fun write(key: String, value: String): Boolean {
            if (!writeResult) return false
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

    private val badKey: SecretKey = SecretKeySpec(ByteArray(5), "AES")
    private val goodKey: SecretKey = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")

    @Test fun setRecreatesKeyOnceWhenKeyIsInvalid() {
        val backing = MemoryBacking()
        backing.map["old"] = "something"
        var recreated = 0
        var recovered = false
        val store = KeystoreSecureStore(
            backing,
            loadKey = { if (recovered) goodKey else badKey },
            recreateKey = {
                recreated++
                recovered = true
                goodKey
            },
        )
        assertTrue(store.set("a", "v"))
        assertEquals(1, recreated)
        assertNull(backing.read("old"))
        assertEquals("v", store.get("a"))
    }

    @Test fun setReturnsFalseWhenRecreatedKeyAlsoFails() {
        var recreated = 0
        val store = KeystoreSecureStore(
            MemoryBacking(),
            loadKey = { badKey },
            recreateKey = {
                recreated++
                badKey
            },
        )
        assertFalse(store.set("a", "v"))
        assertEquals(1, recreated)
    }

    @Test fun setDoesNotRecreateOnTransientFailure() {
        val backing = MemoryBacking()
        backing.map["old"] = "something"
        var recreated = 0
        val store = KeystoreSecureStore(
            backing,
            loadKey = { throw ProviderException("transient") },
            recreateKey = {
                recreated++
                goodKey
            },
        )
        assertFalse(store.set("a", "v"))
        assertEquals(0, recreated)
        assertEquals("something", backing.read("old"))
    }

    @Test fun setDoesNotRecreateWhenWriteFails() {
        val backing = MemoryBacking().apply { writeResult = false }
        var recreated = 0
        val store = KeystoreSecureStore(
            backing,
            loadKey = { goodKey },
            recreateKey = {
                recreated++
                goodKey
            },
        )
        assertFalse(store.set("a", "v"))
        assertEquals(0, recreated)
    }

    @Test fun recreateFailureReturnsFalse() {
        val store = KeystoreSecureStore(
            MemoryBacking(),
            loadKey = { badKey },
            recreateKey = { throw IllegalStateException("cannot recreate") },
        )
        assertFalse(store.set("a", "v"))
    }

    @Test fun getRemovesCorruptedEntryOnly() {
        val backing = MemoryBacking()
        val codec = SecureCodec { goodKey }
        backing.map["x"] = "not-base64!!"
        backing.map["y"] = codec.encrypt("ok")
        val store = KeystoreSecureStore(backing, loadKey = { goodKey }, recreateKey = { goodKey })
        assertNull(store.get("x"))
        assertNull(backing.read("x"))
        assertEquals("ok", store.get("y"))
    }
}
