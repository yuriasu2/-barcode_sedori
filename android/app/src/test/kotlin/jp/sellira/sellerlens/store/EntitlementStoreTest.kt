package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntitlementStoreTest {
    @Test
    fun proFollowsServer() {
        val store = EntitlementStore()
        assertFalse(store.isPro.value)
        store.setServerPro(true)
        assertTrue(store.isPro.value)
        store.setServerPro(false)
        assertFalse(store.isPro.value)
        assertTrue(EntitlementStore(initialServerPro = true).isPro.value)
    }

    @Test
    fun debugForceProOnlyInDebug() {
        val prefs = InMemoryKeyValueStore()
        val debug = EntitlementStore(prefs = prefs, isDebug = true)
        assertFalse(debug.isPro.value)
        debug.setDebugForcePro(true)
        assertTrue(debug.isPro.value)
        assertTrue(debug.debugForcePro.value)
        assertEquals(true, prefs.getBoolean("settings.debugForcePro"))
        assertTrue(EntitlementStore(prefs = prefs, isDebug = true).isPro.value)
        debug.setDebugForcePro(false)
        assertFalse(debug.isPro.value)

        // リリースでは保存値があっても効かない
        prefs.put("settings.debugForcePro", true)
        val release = EntitlementStore(prefs = prefs, isDebug = false)
        assertFalse(release.isPro.value)
        release.setDebugForcePro(true)
        assertFalse(release.isPro.value)
        assertFalse(release.debugForcePro.value)
    }
}
