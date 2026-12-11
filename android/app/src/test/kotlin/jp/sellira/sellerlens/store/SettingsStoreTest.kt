package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.models.ProfitAlertSettings
import jp.sellira.sellerlens.models.ProfitAlertTarget
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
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

    private val io = UnconfinedTestDispatcher()

    private fun store(isDebug: Boolean = true) = SettingsStore(prefs, secure, isDebug, io = io)

    @Test fun releaseBuildAlwaysUsesProductionServer() {
        prefs.put("settings.serverURL", "http://10.0.2.2:8787")
        val s = SettingsStore(prefs, secure, isDebug = false, io = io)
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

    @Test fun spapiLinkEnabledDefaultsToFalse() {
        assertFalse(store().spapiLinkEnabled.value)
    }

    @Test fun secretsGoToSecureStoreNotPrefs() = runTest {
        val s = store()
        assertEquals(SecretSaveResult.SAVED, s.saveSpapiLink("Atzr|x", "A1SELLER"))
        assertEquals(SecretSaveResult.SAVED, s.saveKeepaApiKey("keepa-key"))
        assertEquals("Atzr|x", secure.get("spapi.refreshToken"))
        assertEquals("A1SELLER", secure.get("spapi.sellerId"))
        assertEquals("keepa-key", secure.get("keepa.apiKey"))
        assertNull(prefs.getString("spapi.refreshToken"))
        assertNull(prefs.getString("spapi.sellerId"))
        assertNull(prefs.getString("keepa.apiKey"))
        assertEquals(true, prefs.getBoolean("settings.spapiLinkEnabled"))
    }

    @Test fun savedSecretsSurviveNewInstance() = runTest {
        val s = store()
        s.saveSpapiLink("Atzr|x", "A1SELLER")
        s.saveKeepaApiKey("keepa-key")
        val s2 = store()
        assertEquals("Atzr|x", s2.spapiRefreshToken.value)
        assertEquals("A1SELLER", s2.spapiSellerId.value)
        assertEquals("keepa-key", s2.keepaApiKey.value)
        assertTrue(s2.spapiLinkEnabled.value)
        assertTrue(s2.isSpApiLinkUsable)
        assertTrue(s2.isKeepaKeyUsable)
    }

    @Test fun saveSpapiLinkStoresBothAndEnables() = runTest {
        val s = store()
        assertEquals(SecretSaveResult.SAVED, s.saveSpapiLink(" tok ", "SELLER"))
        assertEquals("tok", s.spapiRefreshToken.value)
        assertEquals("SELLER", s.spapiSellerId.value)
        assertTrue(s.spapiLinkEnabled.value)
        assertTrue(s.spApiLinkUsable.value)
        assertFalse(s.needsSpApiRelink.value)
        assertEquals("tok", secure.get("spapi.refreshToken"))
    }

    @Test fun saveSpapiLinkRejectsIllegalCharacters() = runTest {
        val s = store()
        for ((t, id) in listOf("to\nken" to "S", "tok" to "セラー", "" to "S", "tok" to " ")) {
            assertEquals(SecretSaveResult.INVALID_CHARACTERS, s.saveSpapiLink(t, id))
        }
        assertNull(secure.get("spapi.refreshToken"))
        assertNull(secure.get("spapi.sellerId"))
        assertEquals("", s.spapiRefreshToken.value)
        assertFalse(s.spapiLinkEnabled.value)
        assertFalse(s.spApiLinkUsable.value)
    }

    @Test fun saveSpapiLinkStorageFailureLeavesUnlinked() = runTest {
        secure.failWrites = true
        val s = store()
        assertEquals(SecretSaveResult.STORAGE_FAILED, s.saveSpapiLink("tok", "S"))
        assertEquals("", s.spapiRefreshToken.value)
        assertFalse(s.spApiLinkUsable.value)
        assertFalse(s.spapiLinkEnabled.value)
    }

    @Test fun saveSpapiLinkRollsBackTokenWhenSellerIdFails() = runTest {
        val backing = InMemorySecureStore()
        val flaky = object : SecureStore {
            override fun get(key: String) = backing.get(key)
            override fun set(key: String, value: String, recreateOnDeadKey: Boolean) =
                if (key == "spapi.sellerId") false else backing.set(key, value, recreateOnDeadKey)
            override fun delete(key: String) = backing.delete(key)
        }
        val s = SettingsStore(prefs, flaky, isDebug = true, io = io)
        assertEquals(SecretSaveResult.STORAGE_FAILED, s.saveSpapiLink("tok", "S"))
        assertNull(backing.get("spapi.refreshToken"))
        assertEquals("", s.spapiRefreshToken.value)
        assertFalse(s.spapiLinkEnabled.value)
    }

    @Test fun failedRelinkAfterTokenWriteClearsInMemoryToken() = runTest {
        val backing = InMemorySecureStore()
        var failSeller = false
        val flaky = object : SecureStore {
            override fun get(key: String) = backing.get(key)
            override fun set(key: String, value: String, recreateOnDeadKey: Boolean) =
                if (failSeller && key == "spapi.sellerId") false else backing.set(key, value, recreateOnDeadKey)
            override fun delete(key: String) = backing.delete(key)
        }
        val s = SettingsStore(prefs, flaky, isDebug = true, io = io)
        assertEquals(SecretSaveResult.SAVED, s.saveSpapiLink("old", "S"))
        failSeller = true
        assertEquals(SecretSaveResult.STORAGE_FAILED, s.saveSpapiLink("new", "S2"))
        assertNull(backing.get("spapi.refreshToken"))
        assertEquals("", s.spapiRefreshToken.value)
        assertFalse(s.spApiLinkUsable.value)
        assertTrue(s.needsSpApiRelink.value)
    }

    /** 保存の途中で、保存先から指定した項目が消える(鍵の作り直しの再現)。 */
    private class WipingStore(private val backing: InMemorySecureStore) : SecureStore {
        var wipeOnSetOf: String? = null
        var wipeKeys: List<String> = emptyList()

        /** 真のとき、wipeOnSetOf の set は保存先を空にして、書かずに false を返す(作り直しの途中で失敗)。 */
        var failAfterWipe = false
        override fun get(key: String) = backing.get(key)
        override fun set(key: String, value: String, recreateOnDeadKey: Boolean): Boolean {
            if (key == wipeOnSetOf && failAfterWipe) {
                wipeKeys.forEach { backing.delete(it) }
                return false
            }
            val ok = backing.set(key, value, recreateOnDeadKey)
            if (key == wipeOnSetOf) wipeKeys.forEach { backing.delete(it) }
            return ok
        }
        override fun delete(key: String) = backing.delete(key)
    }

    @Test fun saveKeepaKeySyncsMemoryWhenLinkWipedFromStorage() = runTest {
        val backing = InMemorySecureStore()
        val wiping = WipingStore(backing)
        val s = SettingsStore(prefs, wiping, isDebug = true, io = io)
        assertEquals(SecretSaveResult.SAVED, s.saveSpapiLink("tok", "SELLER"))
        assertTrue(s.spApiLinkUsable.value)
        wiping.wipeOnSetOf = "keepa.apiKey"
        wiping.wipeKeys = listOf("spapi.refreshToken", "spapi.sellerId")
        assertEquals(SecretSaveResult.SAVED, s.saveKeepaApiKey("abc"))
        assertEquals("abc", s.keepaApiKey.value)
        assertFalse(s.spApiLinkUsable.value)
        assertTrue(s.needsSpApiRelink.value)
        assertEquals("", s.spapiRefreshToken.value)
        assertEquals("", s.spapiSellerId.value)
    }

    @Test fun saveSpapiLinkSyncsMemoryWhenKeepaKeyWipedFromStorage() = runTest {
        val backing = InMemorySecureStore()
        val wiping = WipingStore(backing)
        val s = SettingsStore(prefs, wiping, isDebug = true, io = io)
        assertEquals(SecretSaveResult.SAVED, s.saveKeepaApiKey("abc"))
        assertTrue(s.keepaKeyUsable.value)
        wiping.wipeOnSetOf = "spapi.sellerId"
        wiping.wipeKeys = listOf("keepa.apiKey")
        assertEquals(SecretSaveResult.SAVED, s.saveSpapiLink("tok", "SELLER"))
        assertFalse(s.keepaKeyUsable.value)
        assertEquals("", s.keepaApiKey.value)
        assertTrue(s.spApiLinkUsable.value)
    }

    @Test fun failedKeepaSaveAfterWipeSyncsLinkMemory() = runTest {
        val wiping = WipingStore(InMemorySecureStore())
        val s = SettingsStore(prefs, wiping, isDebug = true, io = io)
        assertEquals(SecretSaveResult.SAVED, s.saveSpapiLink("tok", "SELLER"))
        wiping.wipeOnSetOf = "keepa.apiKey"
        wiping.wipeKeys = listOf("spapi.refreshToken", "spapi.sellerId")
        wiping.failAfterWipe = true
        assertEquals(SecretSaveResult.STORAGE_FAILED, s.saveKeepaApiKey("abc"))
        assertFalse(s.spApiLinkUsable.value)
        assertTrue(s.needsSpApiRelink.value)
        assertEquals("", s.keepaApiKey.value)
    }

    @Test fun failedLinkSaveAfterWipeSyncsKeepaMemory() = runTest {
        val wiping = WipingStore(InMemorySecureStore())
        val s = SettingsStore(prefs, wiping, isDebug = true, io = io)
        assertEquals(SecretSaveResult.SAVED, s.saveKeepaApiKey("abc"))
        wiping.wipeOnSetOf = "spapi.refreshToken"
        wiping.wipeKeys = listOf("keepa.apiKey")
        wiping.failAfterWipe = true
        assertEquals(SecretSaveResult.STORAGE_FAILED, s.saveSpapiLink("tok", "SELLER"))
        assertFalse(s.keepaKeyUsable.value)
        assertEquals("", s.keepaApiKey.value)
        assertFalse(s.spApiLinkUsable.value)
    }

    @Test fun sellerIdSaveThatWipesTokenFailsTheLinkSave() = runTest {
        val wiping = WipingStore(InMemorySecureStore())
        val s = SettingsStore(prefs, wiping, isDebug = true, io = io)
        wiping.wipeOnSetOf = "spapi.sellerId"
        wiping.wipeKeys = listOf("spapi.refreshToken") // 出品者 ID を書いた直後に、書いたばかりのトークンが消える
        assertEquals(SecretSaveResult.STORAGE_FAILED, s.saveSpapiLink("tok", "SELLER"))
        assertFalse(s.spApiLinkUsable.value)
        assertEquals("", s.spapiRefreshToken.value)
    }

    @Test fun userSavesRequestRecreationButOtherCallersDoNot() = runTest {
        val s = store()
        s.saveSpapiLink("tok", "SELLER")
        s.saveKeepaApiKey("abc")
        assertEquals(
            listOf("spapi.refreshToken" to true, "spapi.sellerId" to true, "keepa.apiKey" to true),
            secure.setCalls,
        )
    }

    @Test fun clearSpapiLinkKeepsSellerId() = runTest {
        val s = store()
        s.saveSpapiLink("tok", "SELLER")
        s.clearSpapiLink()
        assertEquals("", s.spapiRefreshToken.value)
        assertFalse(s.spapiLinkEnabled.value)
        assertEquals("SELLER", s.spapiSellerId.value)
        assertFalse(s.needsSpApiRelink.value)
        assertFalse(s.spApiLinkUsable.value)
        assertNull(secure.get("spapi.refreshToken"))
    }

    @Test fun needsRelinkWhenOnlyFlagWasRestored() = runTest {
        prefs.put("settings.spapiLinkEnabled", true)
        val s = store()
        assertTrue(s.needsSpApiRelink.value)
        assertFalse(s.spApiLinkUsable.value)
        assertFalse(s.isSpApiLinkUsable)
    }

    @Test fun needsRelinkWhenSellerIdIsMissing() = runTest {
        prefs.put("settings.spapiLinkEnabled", true)
        secure.set("spapi.refreshToken", "tok")
        val s = store()
        assertTrue(s.needsSpApiRelink.value)
        assertTrue(s.spApiLinkUsable.value)
    }

    @Test fun saveKeepaApiKeyValidatesAndStores() = runTest {
        val s = store()
        assertEquals(SecretSaveResult.SAVED, s.saveKeepaApiKey("  abc123 \n"))
        assertEquals("abc123", s.keepaApiKey.value)
        assertTrue(s.keepaKeyUsable.value)
        assertEquals(SecretSaveResult.INVALID_CHARACTERS, s.saveKeepaApiKey("a b"))
        assertEquals(SecretSaveResult.INVALID_CHARACTERS, s.saveKeepaApiKey("キー"))
        assertEquals("abc123", s.keepaApiKey.value)
    }

    @Test fun saveKeepaApiKeyStorageFailure() = runTest {
        secure.failWrites = true
        val s = store()
        assertEquals(SecretSaveResult.STORAGE_FAILED, s.saveKeepaApiKey("abc"))
        assertEquals("", s.keepaApiKey.value)
    }

    @Test fun clearKeepaApiKeyRemoves() = runTest {
        val s = store()
        s.saveKeepaApiKey("abc")
        s.clearKeepaApiKey()
        assertEquals("", s.keepaApiKey.value)
        assertFalse(s.keepaKeyUsable.value)
        assertNull(secure.get("keepa.apiKey"))
    }

    @Test fun undecryptableSecretReadsAsEmpty() {
        val unreadable = object : SecureStore {
            override fun get(key: String): String? = null
            override fun set(key: String, value: String, recreateOnDeadKey: Boolean) = true
            override fun delete(key: String) {}
        }
        val s = SettingsStore(prefs, unreadable, isDebug = true, io = io)
        assertEquals("", s.spapiRefreshToken.value)
        assertEquals("", s.spapiSellerId.value)
        assertEquals("", s.keepaApiKey.value)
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

    @Test fun profitAlertDefaultsWhenNothingSaved() {
        assertEquals(ProfitAlertSettings(), store().profitAlert.value)
    }

    @Test fun profitAlertSurvivesRecreate() {
        store().updateProfitAlert { it.copy(enabled = true, rankThreshold = 5000, targetCondition = ProfitAlertTarget.USED, sellerCountNewThreshold = 3) }
        val reloaded = store().profitAlert.value
        assertTrue(reloaded.enabled)
        assertEquals(5000, reloaded.rankThreshold)
        assertEquals(ProfitAlertTarget.USED, reloaded.targetCondition)
        assertEquals(3, reloaded.sellerCountNewThreshold)
        assertEquals(3, prefs.getInt("settings.profitAlert.sellerCountThreshold"))
        assertEquals("used", prefs.getString("settings.profitAlert.targetCondition"))
    }

    @Test fun unreadableTargetConditionIsBoth() {
        prefs.put("settings.profitAlert.targetCondition", "x")
        assertEquals(ProfitAlertTarget.BOTH, store().profitAlert.value.targetCondition)
    }

    @Test fun listingReadyNeedsLinkTokenAndSellerId() = runTest {
        val s = store()
        assertFalse(s.listingReady.value)
        assertFalse(s.isListingReady)
        assertEquals(SecretSaveResult.SAVED, s.saveSpapiLink("Atzr|x", "A1SELLER"))
        assertTrue(s.listingReady.value)
        assertTrue(s.isListingReady)
        assertTrue(store().listingReady.value)
    }

    @Test fun listingReadyIsFalseWhenSellerIdIsBlank() {
        prefs.put("settings.spapiLinkEnabled", true)
        secure.set("spapi.refreshToken", "Atzr|x", false)
        secure.set("spapi.sellerId", "   ", false)
        val s = store()
        assertTrue(s.spApiLinkUsable.value)
        assertFalse(s.listingReady.value)
        assertFalse(s.isListingReady)
    }

    @Test fun listingReadyBecomesFalseAfterClearAndWhenOnlyTokenIsMissing() = runTest {
        val s = store()
        s.saveSpapiLink("Atzr|x", "A1SELLER")
        assertTrue(s.listingReady.value)
        s.clearSpapiLink()
        assertFalse(s.listingReady.value)
        assertFalse(s.isListingReady)

        // トークンだけ消えた状態(連携は有効のまま)
        val relink = InMemorySecureStore().also { it.set("spapi.sellerId", "A1SELLER", false) }
        val p = InMemoryKeyValueStore().also { it.put("settings.spapiLinkEnabled", true) }
        val s2 = SettingsStore(p, relink, true, io = io)
        assertTrue(s2.needsSpApiRelink.value)
        assertFalse(s2.listingReady.value)
    }
}
