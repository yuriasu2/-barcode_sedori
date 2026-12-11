package jp.sellira.sellerlens.ui.purchase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextSyncStateTest {
    @Test
    fun ownValueArrivingLaterDoesNotRewriteScreen() {
        val sync = TextSyncState("")
        sync.onUserEdit("1")
        assertNull(sync.onModelValue("1"))
    }

    @Test
    fun delayedFirstValueDoesNotEraseSecondChar() {
        val sync = TextSyncState("")
        sync.onUserEdit("1")
        sync.onUserEdit("12")
        assertNull(sync.onModelValue("1")) // 1 文字目の値が遅れて届く
        assertNull(sync.onModelValue("12"))
    }

    @Test
    fun conflatedLaterValueAcknowledgesEarlierOnes() {
        val sync = TextSyncState("")
        sync.onUserEdit("1")
        sync.onUserEdit("12")
        sync.onUserEdit("123")
        assertNull(sync.onModelValue("123"))
        // 以後の別の値は ViewModel の書き換え
        assertEquals("999", sync.onModelValue("999"))
    }

    @Test
    fun followsWhenModelRewrites() {
        val sync = TextSyncState("1150")
        assertEquals("1500", sync.onModelValue("1500"))
        assertNull(sync.onModelValue("1500"))
    }

    @Test
    fun followsWhenModelReturnsFormattedValue() {
        val sync = TextSyncState("")
        sync.onUserEdit("12a")
        assertEquals("12", sync.onModelValue("12"))
    }

    @Test
    fun initialValueIsNotAChange() {
        val sync = TextSyncState("abc")
        assertNull(sync.onModelValue("abc"))
    }

    @Test
    fun editBackToKnownValueDoesNotLeaveStalePending() {
        val sync = TextSyncState("1")
        sync.onUserEdit("1") // 変わらない入力は ViewModel の値も変わらない
        assertEquals("7", sync.onModelValue("7"))
    }
}
