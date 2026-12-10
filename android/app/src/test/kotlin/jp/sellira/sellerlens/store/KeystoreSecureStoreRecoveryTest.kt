package jp.sellira.sellerlens.store

import java.security.ProviderException
import java.security.UnrecoverableKeyException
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
        var clearResult = true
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
            if (!clearResult) return false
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
        assertTrue(store.set("a", "v", recreateOnDeadKey = true))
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
        assertFalse(store.set("a", "v", recreateOnDeadKey = true))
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
        assertFalse(store.set("a", "v", recreateOnDeadKey = true))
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
        assertFalse(store.set("a", "v", recreateOnDeadKey = true))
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

    @Test fun consecutiveSetsRecreateKeyOnlyOnce() {
        val backing = MemoryBacking()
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
        assertTrue(store.set("a", "1", recreateOnDeadKey = true))
        assertTrue(store.set("b", "2", recreateOnDeadKey = true))
        assertEquals(1, recreated)
        assertEquals("1", store.get("a"))
        assertEquals("2", store.get("b"))
    }

    @Test fun setReturnsFalseWithoutRecreatingWhenClearFails() {
        val backing = MemoryBacking().apply { clearResult = false }
        var recreated = 0
        val store = KeystoreSecureStore(
            backing,
            loadKey = { badKey },
            recreateKey = {
                recreated++
                goodKey
            },
        )
        assertFalse(store.set("a", "v", recreateOnDeadKey = true))
        assertEquals(0, recreated)
    }

    @Test fun backgroundSetNeverRecreates() {
        val backing = MemoryBacking()
        backing.map["old"] = "something"
        var recreated = 0
        var loads = 0
        var cleared = 0
        val counting = object : SecureBacking by backing {
            override fun clear(): Boolean {
                cleared++
                return backing.clear()
            }
        }
        val store = KeystoreSecureStore(
            counting,
            loadKey = {
                loads++
                badKey
            },
            recreateKey = {
                recreated++
                goodKey
            },
        )
        assertFalse(store.set("a", "v"))
        assertEquals(2, loads) // 1回目 + やり直し1回
        assertEquals(0, cleared)
        assertEquals(0, recreated)
        assertEquals("something", backing.read("old"))
    }

    @Test fun retrySucceedsWithoutRecreate() {
        for (flag in listOf(false, true)) {
            val backing = MemoryBacking()
            backing.map["old"] = "something"
            var loads = 0
            var recreated = 0
            val store = KeystoreSecureStore(
                backing,
                loadKey = { if (loads++ == 0) badKey else goodKey },
                recreateKey = {
                    recreated++
                    goodKey
                },
            )
            assertTrue(store.set("a", "v", recreateOnDeadKey = flag))
            assertEquals(0, recreated)
            assertEquals("something", backing.read("old"))
            assertEquals("v", store.get("a"))
        }
    }

    @Test fun userSaveRecreatesAfterRetryFails() {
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
            isTransient = { false },
        )
        assertTrue(store.set("a", "v", recreateOnDeadKey = true))
        assertEquals(1, recreated)
        assertNull(backing.read("old"))
        assertEquals("v", store.get("a"))
    }

    @Test fun userSaveDoesNotRecreateOnTransientFailure() {
        val backing = MemoryBacking()
        backing.map["old"] = "something"
        var recreated = 0
        val store = KeystoreSecureStore(
            backing,
            loadKey = { badKey },
            recreateKey = {
                recreated++
                goodKey
            },
            isTransient = { true },
        )
        assertFalse(store.set("a", "v", recreateOnDeadKey = true))
        assertEquals(0, recreated)
        assertEquals("something", backing.read("old"))
    }

    @Test fun unrecoverableKeyFollowsSameRules() {
        val backing = MemoryBacking()
        backing.map["old"] = "something"
        var recreated = 0
        var recovered = false
        val store = KeystoreSecureStore(
            backing,
            loadKey = { if (recovered) goodKey else throw UnrecoverableKeyException("x") },
            recreateKey = {
                recreated++
                recovered = true
                goodKey
            },
        )
        // 背景の保存: 作り直さない
        assertFalse(store.set("a", "v"))
        assertEquals(0, recreated)
        assertEquals("something", backing.read("old"))
        // 利用者の保存: 作り直す
        assertTrue(store.set("a", "v", recreateOnDeadKey = true))
        assertEquals(1, recreated)
        assertNull(backing.read("old"))
    }
}
