package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.models.LinkButtonKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SettingsStoreTest {
    private lateinit var prefs: InMemoryKeyValueStore
    private lateinit var secure: InMemorySecureStore

    @Before fun setUp() {
        prefs = InMemoryKeyValueStore()
        secure = InMemorySecureStore()
    }

    private fun store(isDebug: Boolean = true) = SettingsStore(prefs, secure, isDebug)

    @Test fun releaseBuildAlwaysUsesProductionServer() {
        prefs.put("settings.serverURL", "http://10.0.2.2:8787")
        val s = SettingsStore(prefs, secure, isDebug = false)
        assertEquals("https://api.sellira.jp", s.serverURLString.value)
        s.setServerURLString("http://evil.example")
        assertEquals("https://api.sellira.jp", s.serverURLString.value)
    }

    @Test fun debugBuildReadsAndPersistsServerUrl() {
        assertEquals(SettingsStore.DEFAULT_SERVER_URL, store().serverURLString.value)
        prefs.put("settings.serverURL", "http://10.0.2.2:8787")
        val s = store()
        assertEquals("http://10.0.2.2:8787", s.serverURLString.value)
        s.setServerURLString("http://192.168.0.5:8787")
        assertEquals("http://192.168.0.5:8787", s.serverURLString.value)
        assertEquals("http://192.168.0.5:8787", prefs.getString("settings.serverURL"))
        assertEquals("http://192.168.0.5:8787", store().serverURLString.value)
    }

    @Test fun spapiLinkEnabledDefaultsToFalseAndPersists() {
        val s = store()
        assertFalse(s.spapiLinkEnabled.value)
        s.setSpapiLinkEnabled(true)
        assertTrue(s.spapiLinkEnabled.value)
        assertEquals(true, prefs.getBoolean("settings.spapiLinkEnabled"))
        assertTrue(store().spapiLinkEnabled.value)
    }

    @Test fun secretsGoToSecureStoreNotPrefs() {
        val s = store()
        s.setSpapiRefreshToken("Atzr|x")
        s.setSpapiSellerId("A1SELLER")
        s.setKeepaApiKey("keepa-key")
        assertEquals("Atzr|x", secure.get("spapi.refreshToken"))
        assertEquals("A1SELLER", secure.get("spapi.sellerId"))
        assertEquals("keepa-key", secure.get("keepa.apiKey"))
        assertNull(prefs.getString("spapi.refreshToken"))
        assertNull(prefs.getString("spapi.sellerId"))
        assertNull(prefs.getString("keepa.apiKey"))
        assertEquals("Atzr|x", s.spapiRefreshToken.value)
        assertEquals("A1SELLER", s.spapiSellerId.value)
        assertEquals("keepa-key", s.keepaApiKey.value)
    }

    @Test fun emptySecretDeletesEntry() {
        val s = store()
        s.setSpapiRefreshToken("Atzr|x")
        s.setSpapiRefreshToken("")
        assertNull(secure.get("spapi.refreshToken"))
        assertEquals("", s.spapiRefreshToken.value)
        s.setKeepaApiKey("k")
        s.setKeepaApiKey("")
        assertNull(secure.get("keepa.apiKey"))
        s.setSpapiSellerId("A1")
        s.setSpapiSellerId("")
        assertNull(secure.get("spapi.sellerId"))
    }

    @Test fun secretsSurviveNewInstance() {
        val s = store()
        s.setSpapiRefreshToken("Atzr|x")
        s.setSpapiSellerId("A1SELLER")
        s.setKeepaApiKey("keepa-key")
        val s2 = store()
        assertEquals("Atzr|x", s2.spapiRefreshToken.value)
        assertEquals("A1SELLER", s2.spapiSellerId.value)
        assertEquals("keepa-key", s2.keepaApiKey.value)
    }

    @Test fun spApiLinkUsableNeedsToggleAndNonBlankToken() {
        val s = store()
        s.setSpapiLinkEnabled(false)
        s.setSpapiRefreshToken("Atzr|x")
        assertFalse(s.isSpApiLinkUsable)
        s.setSpapiLinkEnabled(true)
        s.setSpapiRefreshToken("  \n ")
        assertFalse(s.isSpApiLinkUsable)
        s.setSpapiRefreshToken("Atzr|x")
        assertTrue(s.isSpApiLinkUsable)
    }

    @Test fun keepaKeyUsableIgnoresWhitespace() {
        val s = store()
        assertFalse(s.isKeepaKeyUsable)
        s.setKeepaApiKey("   ")
        assertFalse(s.isKeepaKeyUsable)
        s.setKeepaApiKey(" abc ")
        assertTrue(s.isKeepaKeyUsable)
    }

    @Test fun undecryptableSecretReadsAsEmpty() {
        val unreadable = object : SecureStore {
            override fun get(key: String): String? = null
            override fun set(key: String, value: String) = true
            override fun delete(key: String) {}
        }
        val s = SettingsStore(prefs, unreadable, isDebug = true)
        assertEquals("", s.spapiRefreshToken.value)
        assertEquals("", s.spapiSellerId.value)
        assertEquals("", s.keepaApiKey.value)
    }

    @Test fun failedSecureSaveKeepsInMemoryValueAndDoesNotThrow() {
        val failing = object : SecureStore {
            override fun get(key: String): String? = null
            override fun set(key: String, value: String) = false
            override fun delete(key: String) {}
        }
        val s = SettingsStore(prefs, failing, isDebug = true)
        s.setSpapiRefreshToken("Atzr|x")
        s.setSpapiSellerId("A1")
        s.setKeepaApiKey("k")
        assertEquals("Atzr|x", s.spapiRefreshToken.value)
        assertEquals("A1", s.spapiSellerId.value)
        assertEquals("k", s.keepaApiKey.value)
    }

    @Test fun linkSettingsDefaults() {
        val s = store()
        assertEquals(LinkButtonKind.DEFAULT, s.linkButtons.value)
        assertFalse(s.linkSearchByModelNumber.value)
        assertTrue(s.scanSuccessHapticsEnabled.value)
    }

    @Test fun linkButtonsPersistWhenFourDistinct() {
        val s = store()
        val kinds = listOf(LinkButtonKind.KEEPA, LinkButtonKind.AMAZON, LinkButtonKind.RAKUMA, LinkButtonKind.KAKAKU)
        s.setLinkButtons(kinds)
        assertEquals(kinds, s.linkButtons.value)
        assertEquals("""["keepa","amazon","rakuma","kakaku"]""", prefs.getString("settings.linkButtons"))
        assertEquals(kinds, store().linkButtons.value)
    }

    @Test fun linkButtonsIgnoreInvalidSelections() {
        val s = store()
        s.setLinkButtons(listOf(LinkButtonKind.KEEPA, LinkButtonKind.AMAZON, LinkButtonKind.RAKUMA, LinkButtonKind.KAKAKU))
        val saved = s.linkButtons.value
        s.setLinkButtons(listOf(LinkButtonKind.AMAZON, LinkButtonKind.MERCARI, LinkButtonKind.RAKUTEN))
        s.setLinkButtons(
            listOf(LinkButtonKind.AMAZON, LinkButtonKind.MERCARI, LinkButtonKind.RAKUTEN, LinkButtonKind.KEEPA, LinkButtonKind.KAKAKU),
        )
        s.setLinkButtons(listOf(LinkButtonKind.AMAZON, LinkButtonKind.AMAZON, LinkButtonKind.MERCARI, LinkButtonKind.RAKUTEN))
        assertEquals(saved, s.linkButtons.value)
        assertEquals(saved, store().linkButtons.value)
    }

    @Test fun corruptLinkButtonsFallBackToDefault() {
        prefs.put("settings.linkButtons", "{broken")
        assertEquals(LinkButtonKind.DEFAULT, store().linkButtons.value)
    }

    @Test fun linkSearchByModelNumberAndHapticsPersist() {
        val s = store()
        s.setLinkSearchByModelNumber(true)
        s.setScanSuccessHapticsEnabled(false)
        assertTrue(s.linkSearchByModelNumber.value)
        assertFalse(s.scanSuccessHapticsEnabled.value)
        assertEquals(true, prefs.getBoolean("settings.linkSearchByModelNumber"))
        assertEquals(false, prefs.getBoolean("settings.scanSuccessHapticsEnabled"))
        val s2 = store()
        assertTrue(s2.linkSearchByModelNumber.value)
        assertFalse(s2.scanSuccessHapticsEnabled.value)
    }
}
