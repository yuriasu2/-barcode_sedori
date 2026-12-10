package jp.sellira.sellerlens.ui.links

import androidx.compose.ui.graphics.Color
import jp.sellira.sellerlens.models.LinkButtonKind
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkButtonStyleTest {
    @Test
    fun fontSizeFollowsCharacterKindForAllKinds() {
        val expected = mapOf(
            LinkButtonKind.PURCHASE to 15f, // アイコン表示のため実際には使わない(「仕」は1文字の CJK)
            LinkButtonKind.AMAZON to 26f, // ASCII 20 × 1.3
            LinkButtonKind.MERCARI to 26f,
            LinkButtonKind.KAKAKU to 15f,
            LinkButtonKind.RAKUTEN to 20f,
            LinkButtonKind.YAHOO_SHOPPING to 20f, // "Y!" はすべて ASCII
            LinkButtonKind.YAHOO_AUCTION to 15f,
            LinkButtonKind.RAKUMA to 20f,
            LinkButtonKind.KEEPA to 20f,
        )
        assertEquals(LinkButtonKind.entries.toSet(), expected.keys)
        for ((kind, size) in expected) {
            assertEquals(kind.name, size, LinkButtonStyle.fontSizeSp(kind), 0f)
        }
    }

    @Test
    fun backgroundColorsMatchTable() {
        assertEquals(Color(0xFF3B82F6), LinkButtonStyle.background(LinkButtonKind.PURCHASE))
        assertEquals(Color(0xFFFF9900), LinkButtonStyle.background(LinkButtonKind.AMAZON))
        assertEquals(Color(0xFFF04545), LinkButtonStyle.background(LinkButtonKind.MERCARI))
        assertEquals(Color(0xFFE5E7EB), LinkButtonStyle.background(LinkButtonKind.KAKAKU))
        assertEquals(Color(0xFFBF2121), LinkButtonStyle.background(LinkButtonKind.RAKUTEN))
        assertEquals(Color(0xFFE5E7EB), LinkButtonStyle.background(LinkButtonKind.YAHOO_SHOPPING))
        assertEquals(Color(0xFFFBDA54), LinkButtonStyle.background(LinkButtonKind.YAHOO_AUCTION))
        assertEquals(Color(0xFFE5E7EB), LinkButtonStyle.background(LinkButtonKind.RAKUMA))
        assertEquals(Color(0xFF2B3D4F), LinkButtonStyle.background(LinkButtonKind.KEEPA))
    }

    @Test
    fun foregroundColorsMatchTable() {
        assertEquals(Color.White, LinkButtonStyle.foreground(LinkButtonKind.PURCHASE))
        assertEquals(Color.White, LinkButtonStyle.foreground(LinkButtonKind.AMAZON))
        assertEquals(Color.White, LinkButtonStyle.foreground(LinkButtonKind.MERCARI))
        assertEquals(Color(0xFF1D4ED8), LinkButtonStyle.foreground(LinkButtonKind.KAKAKU))
        assertEquals(Color.White, LinkButtonStyle.foreground(LinkButtonKind.RAKUTEN))
        assertEquals(Color(0xFFE60033), LinkButtonStyle.foreground(LinkButtonKind.YAHOO_SHOPPING))
        assertEquals(Color.Black, LinkButtonStyle.foreground(LinkButtonKind.YAHOO_AUCTION))
        assertEquals(Color(0xFF1D4ED8), LinkButtonStyle.foreground(LinkButtonKind.RAKUMA))
        assertEquals(Color.White, LinkButtonStyle.foreground(LinkButtonKind.KEEPA))
    }
}
