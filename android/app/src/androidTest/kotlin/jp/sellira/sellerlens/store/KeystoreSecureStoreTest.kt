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
    private val testAlias = "sellerlens.secure.test"
    private val testPrefsName = "secure_store_test"
    private val rawPrefs = context.getSharedPreferences(testPrefsName, Context.MODE_PRIVATE)

    /** 本物の鍵と保存(sellerlens.secure.v1 / secure_store)には触らない。 */
    private fun newStore() = KeystoreSecureStore(context, keyAlias = testAlias, prefsName = testPrefsName)

    @Before fun setUp() = cleanUp()

    @After fun tearDown() = cleanUp()

    private fun cleanUp() {
        rawPrefs.edit().clear().commit()
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(testAlias)
    }

    @Test fun setThenGet() {
        val store = newStore()
        assertTrue(store.set("test.a", "Atzr|秘密"))
        assertEquals("Atzr|秘密", store.get("test.a"))
    }

    @Test fun newInstanceReadsValueWrittenByAnother() {
        assertTrue(newStore().set("test.a", "Atzr|秘密"))
        assertEquals("Atzr|秘密", newStore().get("test.a"))
    }

    @Test fun deleteRemovesValue() {
        val store = newStore()
        assertTrue(store.set("test.a", "v"))
        store.delete("test.a")
        assertNull(store.get("test.a"))
    }

    @Test fun corruptedEntryReturnsNullAndIsRemoved() {
        rawPrefs.edit().putString("test.a", "bogus-not-a-ciphertext").commit()
        assertNull(newStore().get("test.a"))
        assertFalse(rawPrefs.contains("test.a"))
    }

    @Test fun sameValueStoresDifferentRawStrings() {
        val store = newStore()
        assertTrue(store.set("test.a", "same"))
        assertTrue(store.set("test.b", "same"))
        val a = rawPrefs.getString("test.a", null)
        val b = rawPrefs.getString("test.b", null)
        assertNotEquals(a, b)
        assertEquals("same", store.get("test.a"))
        assertEquals("same", store.get("test.b"))
    }

    @Test fun neverSetKeyReturnsNull() {
        assertNull(newStore().get("test.never"))
    }

    @Test fun authenticationFailureAgainstRealKeyRemovesEntry() {
        val store = newStore()
        assertTrue(store.set("test.a", "Atzr|秘密"))
        val raw = java.util.Base64.getDecoder().decode(rawPrefs.getString("test.a", null))
        raw[raw.size - 1] = (raw.last().toInt() xor 1).toByte()
        rawPrefs.edit().putString("test.a", java.util.Base64.getEncoder().encodeToString(raw)).commit()
        assertNull(store.get("test.a"))
        assertFalse(rawPrefs.contains("test.a"))
    }

    @Test fun deletedKeystoreKeyRemovesEntryAndStoreRecovers() {
        val store = newStore()
        assertTrue(store.set("test.a", "before"))
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(testAlias)
        assertNull(store.get("test.a"))
        assertFalse(rawPrefs.contains("test.a"))
        // 新しい鍵が作られ、以後は使える
        assertTrue(store.set("test.a", "after"))
        assertEquals("after", newStore().get("test.a"))
    }

    @Test fun transientKeyFailureKeepsEntry() {
        assertTrue(newStore().set("test.a", "Atzr|秘密"))
        val before = rawPrefs.getString("test.a", null)
        val broken = KeystoreSecureStore(
            SharedPrefsBacking(rawPrefs),
            loadKey = { throw java.security.ProviderException("transient") },
            recreateKey = { throw java.security.ProviderException("transient") },
        )
        assertNull(broken.get("test.a"))
        assertEquals(before, rawPrefs.getString("test.a", null))
        assertEquals("Atzr|秘密", newStore().get("test.a"))
    }

    @Test fun setCreatesKeyWhenKeystoreKeyIsMissing() {
        val store = newStore()
        assertTrue(store.set("test.a", "before"))
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(testAlias)
        assertTrue(store.set("test.b", "after"))
        assertEquals("after", store.get("test.b"))
        assertEquals("after", newStore().get("test.b"))
    }

    private fun storeWithDecryptOnlyKey(): KeystoreSecureStore {
        val generator = javax.crypto.KeyGenerator.getInstance(
            android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore",
        )
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                testAlias,
                android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generator.generateKey()
        return newStore()
    }

    /** 復号専用の鍵では暗号化の init が失敗する。利用者の保存(recreateOnDeadKey = true)なら作り直して保存できる。 */
    @Test fun setRecreatesKeyWhenStoredKeyCannotEncrypt() {
        val store = storeWithDecryptOnlyKey()
        assertTrue(store.set("k", "v", recreateOnDeadKey = true))
        assertEquals("v", store.get("k"))
    }

    /** 既定(背景の保存)では作り直さず false。既存の項目も消えない。 */
    @Test fun setDoesNotRecreateKeyByDefault() {
        rawPrefs.edit().putString("keep", "existing").commit()
        val store = storeWithDecryptOnlyKey()
        assertFalse(store.set("k", "v"))
        assertEquals("existing", rawPrefs.getString("keep", null))
        assertFalse(rawPrefs.contains("k"))
    }
}
