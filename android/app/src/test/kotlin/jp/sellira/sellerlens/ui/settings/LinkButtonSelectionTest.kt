package jp.sellira.sellerlens.ui.settings

import jp.sellira.sellerlens.models.LinkButtonKind.AMAZON
import jp.sellira.sellerlens.models.LinkButtonKind.KAKAKU
import jp.sellira.sellerlens.models.LinkButtonKind.KEEPA
import jp.sellira.sellerlens.models.LinkButtonKind.MERCARI
import jp.sellira.sellerlens.models.LinkButtonKind.PURCHASE
import jp.sellira.sellerlens.models.LinkButtonKind.RAKUTEN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkButtonSelectionTest {
    @Test fun 四つ選択済みなら未選択は押せず外すと増やせる() {
        val s = LinkButtonSelection(listOf(PURCHASE, AMAZON, MERCARI, RAKUTEN))
        assertFalse(s.isEnabled(KEEPA))
        assertTrue(s.isEnabled(AMAZON))
        assertNull(s.toggle(KEEPA))
        assertEquals(4, s.selected.size)
        assertNull(s.toggle(PURCHASE))
        assertEquals(listOf(AMAZON, MERCARI, RAKUTEN), s.selected)
        assertTrue(s.isEnabled(KEEPA))
        assertEquals(listOf(AMAZON, MERCARI, RAKUTEN, KEEPA), s.toggle(KEEPA))
        assertNull(s.toggle(AMAZON))
        assertNull(s.toggle(MERCARI))
        assertNull(s.toggle(KAKAKU))
        assertEquals(listOf(RAKUTEN, KEEPA, KAKAKU, AMAZON), s.toggle(AMAZON))
    }
}
