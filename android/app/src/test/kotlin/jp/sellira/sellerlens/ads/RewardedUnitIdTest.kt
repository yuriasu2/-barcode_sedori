package jp.sellira.sellerlens.ads

import jp.sellira.sellerlens.models.AdAudience
import jp.sellira.sellerlens.models.AdMobSlot
import jp.sellira.sellerlens.models.AdSlot
import jp.sellira.sellerlens.models.CustomAdSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RewardedUnitIdTest {
    private val serverUnit = "ca-app-pub-0000000000000000/1111111111"

    private fun admob(unitId: String) =
        AdSlot.AdMob(AdMobSlot(unitId, AdMobSlot.SizeKind.ADAPTIVE, AdAudience.ALL))

    private val custom = AdSlot.Custom(
        CustomAdSlot("c1", "https://example.com/a.png", "https://example.com/", 320.0, 50.0, CustomAdSlot.Fit.FILL, AdAudience.ALL),
    )

    @Test
    fun unitIdFromServerSlot() {
        val slots = mapOf(REWARDED_SLOT_ID to admob(serverUnit))
        assertEquals(serverUnit, rewardedUnitId(slots, isDebug = true))
        assertEquals(serverUnit, rewardedUnitId(slots, isDebug = false))
    }

    @Test
    fun debugFallsBackToTestUnit() {
        assertEquals(REWARDED_TEST_UNIT_ID, rewardedUnitId(emptyMap(), isDebug = true))
        assertEquals(REWARDED_TEST_UNIT_ID, rewardedUnitId(mapOf(REWARDED_SLOT_ID to custom), isDebug = true))
    }

    @Test
    fun releaseWithoutSlotIsNull() {
        assertNull(rewardedUnitId(emptyMap(), isDebug = false))
        assertNull(rewardedUnitId(mapOf(REWARDED_SLOT_ID to custom), isDebug = false))
        // 別の枠だけがあっても、リワードの枠は引かない。
        assertNull(rewardedUnitId(mapOf("search_ad" to admob(serverUnit)), isDebug = false))
    }
}
