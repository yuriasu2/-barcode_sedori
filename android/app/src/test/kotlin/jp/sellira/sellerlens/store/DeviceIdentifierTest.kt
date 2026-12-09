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

    // 注意: この値を変えると、サーバー側で Android 端末ごとの無料枠とリワード広告の付与が
    // 全端末ぶん別の端末として数え直される(識別子が変わる)。導出方法を変えてはいけない。
    // 期待値は Kotlin とは独立に Python で計算した:
    //   MD5("jp.sellira.sellerlens.device:abc123" の UTF-8) に UUID バージョン3・バリアントのビットを立てる
    @Test fun derivationMatchesGoldenValue() {
        assertEquals("ce5f1130-9c0f-3cf1-b3fc-f67002b0b62f", deriveDeviceId("abc123"))
    }

    @Test fun androidIdWithSurroundingSpacesAndBadValueGivesNull() {
        assertNull(deriveDeviceId(" 9774d56d682e549c "))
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
