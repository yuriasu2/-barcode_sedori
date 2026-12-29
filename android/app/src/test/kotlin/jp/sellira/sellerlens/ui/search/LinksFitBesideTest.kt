package jp.sellira.sellerlens.ui.search

import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.store.PurchaseButtonState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 結果カードで、リンクボタンの列を情報の横に置くか下の行へ回すかの判定。間隔 6(px と dp を同じ比で検算)。 */
class LinksFitBesideTest {
    private fun fits(available: Int, count: Int) = linksFitBeside(available, count, minButtonPx = MinButtonWidth.value.toInt(), spacingPx = 6)

    @Test fun 三つは境目の幅ちょうどで横に置く() {
        // 3 * 20 + 2 * 6 = 72
        assertTrue(fits(72, 3))
        assertFalse(fits(71, 3))
    }

    @Test fun 四つは境目の幅ちょうどで横に置く() {
        // 4 * 20 + 3 * 6 = 98
        assertTrue(fits(98, 4))
        assertFalse(fits(97, 4))
    }

    /** 横幅の狭い実機(360dp と推定)で4つが下の行へ回った不具合の再発防止。画面幅 - 画像 80 - すき間 12 - 情報 約116 - すき間 10。 */
    @Test fun 横幅360と320の端末でも四つを横に置く() {
        assertTrue(fits(360 - 80 - 12 - 116 - 10, 4))
        assertTrue(fits(320 - 80 - 12 - 116 - 10, 4))
    }

    @Test fun 幅が十分なら横に置く() {
        assertTrue(fits(400, 3))
        assertTrue(fits(400, 4))
    }

    @Test fun 幅が足りなければ下の行へ回す() {
        assertFalse(fits(0, 3))
        assertFalse(fits(-20, 4))
        assertFalse(fits(90, 4))
    }

    @Test
    fun 仕が出るときはボタン数に数える() {
        val kinds = LinkButtonKind.DEFAULT // 仕・a・m・R
        assertEquals(4, visibleLinkCount(kinds, "B000TEST01", "kw", PurchaseButtonState.AVAILABLE))
        assertEquals(4, visibleLinkCount(kinds, "B000TEST01", "kw", PurchaseButtonState.LOCKED))
        assertEquals(4, visibleLinkCount(kinds, "B000TEST01", "kw", PurchaseButtonState.ADDED))
        assertEquals(3, visibleLinkCount(kinds, "B000TEST01", "kw", PurchaseButtonState.HIDDEN))
    }
}
