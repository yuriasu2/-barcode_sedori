package jp.sellira.sellerlens.store

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KeystoreSecureStoreTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val rawPrefs = context.getSharedPreferences("secure_store", Context.MODE_PRIVATE)
    private val keys = listOf("test.a", "test.b", "test.never")

    @Before fun setUp() = cleanUp()

    @After fun tearDown() = cleanUp()

    private fun cleanUp() {
        val store = KeystoreSecureStore(context)
        keys.forEach { store.delete(it) }
        rawPrefs.edit().apply { keys.forEach { remove(it) } }.commit()
    }

    @Test fun setThenGet() {
        val store = KeystoreSecureStore(context)
        assertTrue(store.set("test.a", "Atzr|秘密"))
        assertEquals("Atzr|秘密", store.get("test.a"))
    }

    @Test fun newInstanceReadsValueWrittenByAnother() {
        assertTrue(KeystoreSecureStore(context).set("test.a", "Atzr|秘密"))
        assertEquals("Atzr|秘密", KeystoreSecureStore(context).get("test.a"))
    }

    @Test fun deleteRemovesValue() {
        val store = KeystoreSecureStore(context)
        assertTrue(store.set("test.a", "v"))
        store.delete("test.a")
        assertNull(store.get("test.a"))
    }

    @Test fun corruptedEntryReturnsNullAndIsRemoved() {
        rawPrefs.edit().putString("test.a", "bogus-not-a-ciphertext").commit()
        assertNull(KeystoreSecureStore(context).get("test.a"))
        assertFalse(rawPrefs.contains("test.a"))
    }

    @Test fun sameValueStoresDifferentRawStrings() {
        val store = KeystoreSecureStore(context)
        assertTrue(store.set("test.a", "same"))
        assertTrue(store.set("test.b", "same"))
        val a = rawPrefs.getString("test.a", null)
        val b = rawPrefs.getString("test.b", null)
        assertNotEquals(a, b)
        assertEquals("same", store.get("test.a"))
        assertEquals("same", store.get("test.b"))
    }

    @Test fun neverSetKeyReturnsNull() {
        assertNull(KeystoreSecureStore(context).get("test.never"))
    }

    @Test fun authenticationFailureAgainstRealKeyRemovesEntry() {
        val store = KeystoreSecureStore(context)
        assertTrue(store.set("test.a", "Atzr|秘密"))
        val raw = java.util.Base64.getDecoder().decode(rawPrefs.getString("test.a", null))
        raw[raw.size - 1] = (raw.last().toInt() xor 1).toByte()
        rawPrefs.edit().putString("test.a", java.util.Base64.getEncoder().encodeToString(raw)).commit()
        assertNull(store.get("test.a"))
        assertFalse(rawPrefs.contains("test.a"))
    }

    @Test fun deletedKeystoreKeyRemovesEntryAndStoreRecovers() {
        val store = KeystoreSecureStore(context)
        assertTrue(store.set("test.a", "before"))
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("sellerlens.secure.v1")
        assertNull(store.get("test.a"))
        assertFalse(rawPrefs.contains("test.a"))
        // 新しい鍵が作られ、以後は使える
        assertTrue(store.set("test.a", "after"))
        assertEquals("after", KeystoreSecureStore(context).get("test.a"))
    }

    @Test fun transientKeyFailureKeepsEntry() {
        assertTrue(KeystoreSecureStore(context).set("test.a", "Atzr|秘密"))
        val before = rawPrefs.getString("test.a", null)
        val broken = KeystoreSecureStore(rawPrefs, SecureCodec { throw java.security.ProviderException("transient") })
        assertNull(broken.get("test.a"))
        assertEquals(before, rawPrefs.getString("test.a", null))
        assertEquals("Atzr|秘密", KeystoreSecureStore(context).get("test.a"))
    }
}
