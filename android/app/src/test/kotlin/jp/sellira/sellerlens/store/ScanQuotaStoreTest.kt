package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.models.QuotaInfo
import jp.sellira.sellerlens.models.QuotaLimitsInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanQuotaStoreTest {
    private val prefs = InMemoryKeyValueStore()
    private var day = "2026-12-10"
    private val store = ScanQuotaStore(prefs) { day }

    @Test
    fun 初期値() {
        store.state.value.let {
            assertEquals(5, it.unitsRemaining)
            assertEquals(5, it.baseRemaining)
            assertTrue(it.canScanToday)
            assertTrue(it.adAvailable)
            assertFalse(it.capReached)
        }
    }

    @Test
    fun 手元で減らし0未満にならず保存される() {
        repeat(6) { store.consumeLocally() }
        assertEquals(0, store.state.value.unitsRemaining)
        assertFalse(store.state.value.canScanToday)
        assertEquals(0, ScanQuotaStore(prefs) { day }.state.value.unitsRemaining)
    }

    @Test
    fun 日付が変わると戻る() {
        repeat(3) { store.consumeLocally() }
        assertEquals(2, store.state.value.unitsRemaining)
        day = "2026-12-11"
        store.resetForNewDayIfNeeded()
        assertEquals(5, store.state.value.unitsRemaining)
        assertEquals(5, store.state.value.baseRemaining)
    }

    @Test
    fun 作り直しでも保存された日付が今日でなければ初期値() {
        repeat(3) { store.consumeLocally() }
        day = "2026-12-11"
        assertEquals(5, ScanQuotaStore(prefs) { day }.state.value.unitsRemaining)
    }

    @Test
    fun サーバーの値を取り込む() {
        store.apply(QuotaInfo(unitsRemaining = 2, baseRemaining = 1, adAvailable = false, capReached = true))
        store.state.value.let {
            assertEquals(2, it.unitsRemaining)
            assertEquals(1, it.baseRemaining)
            assertFalse(it.adAvailable)
            assertTrue(it.capReached)
        }
        assertEquals(2, ScanQuotaStore(prefs) { day }.state.value.unitsRemaining)
    }

    @Test
    fun null_unknown_unlimitedでは残量を変えない() {
        store.apply(QuotaInfo(unitsRemaining = 2))
        store.apply(null)
        store.apply(QuotaInfo(unitsRemaining = 9, unknown = true))
        store.apply(QuotaInfo(unitsRemaining = 9, unlimited = true))
        assertEquals(2, store.state.value.unitsRemaining)
    }

    @Test
    fun limitsはunlimitedでも取り込み翌日の初期値になる() {
        store.apply(QuotaInfo(unlimited = true, limits = QuotaLimitsInfo(baseDailyUnits = 3)))
        assertEquals(3, store.state.value.baseDailyUnitsToday)
        assertEquals(5, store.state.value.unitsRemaining)
        day = "2026-12-12"
        store.resetForNewDayIfNeeded()
        assertEquals(3, store.state.value.unitsRemaining)
        assertEquals(3, ScanQuotaStore(prefs) { day }.state.value.baseDailyUnitsToday)
    }

    @Test
    fun 負のbaseDailyUnitsは無視する() {
        store.apply(QuotaInfo(limits = QuotaLimitsInfo(baseDailyUnits = -1)))
        assertEquals(5, store.state.value.baseDailyUnitsToday)
    }

    @Test
    fun OCRは1日1回まで() {
        assertTrue(store.state.value.canUseOcrToday)
        store.recordOcrUse()
        assertFalse(store.state.value.canUseOcrToday)
        assertEquals(1, store.state.value.ocrUsesToday)
        assertFalse(ScanQuotaStore(prefs) { day }.state.value.canUseOcrToday)
        day = "2026-12-13"
        store.resetForNewDayIfNeeded()
        assertTrue(store.state.value.canUseOcrToday)
        assertEquals(0, store.state.value.ocrUsesToday)
    }

    @Test
    fun 日付が変わったあとの記録は0から数え直す() {
        store.recordOcrUse()
        day = "2026-12-13"
        store.recordOcrUse()
        assertEquals(1, store.state.value.ocrUsesToday)
        assertEquals(1, ScanQuotaStore(prefs) { day }.state.value.ocrUsesToday)
    }

    @Test
    fun OCRで数えるのは無料で商品が見つかったときだけ() {
        assertTrue(ScanQuotaStore.shouldCountOcrUse(isOcr = true, isPro = false, asin = "B000000001"))
        assertFalse(ScanQuotaStore.shouldCountOcrUse(isOcr = false, isPro = false, asin = "B000000001"))
        assertFalse(ScanQuotaStore.shouldCountOcrUse(isOcr = true, isPro = true, asin = "B000000001"))
        assertFalse(ScanQuotaStore.shouldCountOcrUse(isOcr = true, isPro = false, asin = null))
        assertFalse(ScanQuotaStore.shouldCountOcrUse(isOcr = true, isPro = false, asin = ""))
    }
}
