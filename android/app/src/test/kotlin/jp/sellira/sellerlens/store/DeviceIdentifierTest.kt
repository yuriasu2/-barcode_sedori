package jp.sellira.sellerlens.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

private class FakeFallbackStore : FallbackIdStore {
    var createCalls = 0
    private var stored: String? = null

    override fun getOrCreate(create: () -> String): String {
        stored?.let { return it }
        createCalls++
        return create().also { stored = it }
    }
}

class DeviceIdentifierTest {
    @Test fun sameAndroidIdGivesSameUuid() {
        assertEquals(deriveDeviceId("abc123"), deriveDeviceId("abc123"))
        assertNotEquals(deriveDeviceId("abc123"), deriveDeviceId("abc124"))
        assertEquals(36, deriveDeviceId("abc123")!!.length)
    }

    @Test fun derivedIdDoesNotContainAndroidId() {
        assertFalse(deriveDeviceId("abc123")!!.contains("abc123"))
    }

    @Test fun missingOrKnownBadAndroidIdGivesNull() {
        for (bad in listOf(null, "", "   ", "9774d56d682e549c")) assertNull(deriveDeviceId(bad))
    }

    @Test fun fallsBackToStoredRandomIdAndKeepsIt() {
        val store = FakeFallbackStore()
        val first = DeviceIdentifier(null, store).current
        assertEquals(first, DeviceIdentifier(null, store).current)
        assertEquals(1, store.createCalls)
    }

    @Test fun doesNotTouchFallbackWhenAndroidIdIsUsable() {
        val store = FakeFallbackStore()
        DeviceIdentifier("abc123", store).current
        assertEquals(0, store.createCalls)
    }
}
