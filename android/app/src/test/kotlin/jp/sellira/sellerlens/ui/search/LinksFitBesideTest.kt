package jp.sellira.sellerlens.ui.search

import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.store.PurchaseButtonState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 結果カードで、リンクボタンの列を情報の横に置くか下の行へ回すかの判定。最小幅 34、間隔 6(単位は px で同じ比で検算)。 */
class LinksFitBesideTest {
    private fun fits(available: Int, count: Int) = linksFitBeside(available, count, minButtonPx = 34, spacingPx = 6)

    @Test fun 三つは境目の幅ちょうどで横に置く() {
        // 3 * 34 + 2 * 6 = 114
        assertTrue(fits(114, 3))
        assertFalse(fits(113, 3))
    }

    @Test fun 四つは境目の幅ちょうどで横に置く() {
        // 4 * 34 + 3 * 6 = 154
        assertTrue(fits(154, 4))
        assertFalse(fits(153, 4))
    }

    @Test fun 幅が十分なら横に置く() {
        assertTrue(fits(400, 3))
        assertTrue(fits(400, 4))
    }

    @Test fun 幅が足りなければ下の行へ回す() {
        assertFalse(fits(0, 3))
        assertFalse(fits(-20, 4))
        assertFalse(fits(100, 4))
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
