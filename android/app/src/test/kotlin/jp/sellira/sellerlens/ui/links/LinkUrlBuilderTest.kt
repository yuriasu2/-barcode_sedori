package jp.sellira.sellerlens.ui.links

import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.models.LinkButtonKind.AMAZON
import jp.sellira.sellerlens.models.LinkButtonKind.KAKAKU
import jp.sellira.sellerlens.models.LinkButtonKind.KEEPA
import jp.sellira.sellerlens.models.LinkButtonKind.MERCARI
import jp.sellira.sellerlens.models.LinkButtonKind.PURCHASE
import jp.sellira.sellerlens.models.LinkButtonKind.RAKUMA
import jp.sellira.sellerlens.models.LinkButtonKind.RAKUTEN
import jp.sellira.sellerlens.models.LinkButtonKind.YAHOO_AUCTION
import jp.sellira.sellerlens.models.LinkButtonKind.YAHOO_SHOPPING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkUrlBuilderTest {
    @Test fun searchKeyword() {
        assertEquals("タイトル", LinkUrlBuilder.searchKeyword("タイトル", "ABC-1", byModelNumber = false))
        assertEquals(" ABC-1 ", LinkUrlBuilder.searchKeyword("タイトル", " ABC-1 ", byModelNumber = true))
        assertEquals("タイトル", LinkUrlBuilder.searchKeyword("タイトル", "   ", byModelNumber = true))
        assertEquals("タイトル", LinkUrlBuilder.searchKeyword("タイトル", null, byModelNumber = true))
        assertNull(LinkUrlBuilder.searchKeyword(null, null, byModelNumber = false))
    }

    @Test fun urls() {
        assertEquals("https://www.amazon.co.jp/dp/B012345678/ref=olp-opf-redir?aod=1", LinkUrlBuilder.url(AMAZON, "B012345678", null))
        assertEquals("https://keepa.com/#!product/5-B012345678", LinkUrlBuilder.url(KEEPA, "B012345678", null))
        assertEquals(
            "https://jp.mercari.com/search?keyword=%E3%83%AF%E3%83%B3%E3%83%94%E3%83%BC%E3%82%B9%201%E5%B7%BB",
            LinkUrlBuilder.url(MERCARI, null, "ワンピース 1巻"),
        )
        assertEquals("https://search.rakuten.co.jp/search/mall/%E6%9C%AC/", LinkUrlBuilder.url(RAKUTEN, null, "本"))
        assertEquals("https://shopping.yahoo.co.jp/search?p=%E6%9C%AC", LinkUrlBuilder.url(YAHOO_SHOPPING, null, "本"))
        assertEquals("https://auctions.yahoo.co.jp/search/search?p=%E6%9C%AC", LinkUrlBuilder.url(YAHOO_AUCTION, null, "本"))
        assertEquals("https://fril.jp/s?query=%E6%9C%AC", LinkUrlBuilder.url(RAKUMA, null, "本"))
        assertEquals("https://kakaku.com/search_results/%96%7B/", LinkUrlBuilder.url(KAKAKU, null, "本"))
        assertEquals("https://kakaku.com/search_results/%81%60/", LinkUrlBuilder.url(KAKAKU, null, "～"))
    }

    @Test fun symbolsAndEmojiDoNotBreakKeyword() {
        assertEquals(
            "https://shopping.yahoo.co.jp/search?p=A%26B%20C%2B%2B%2F%23%3D%3F",
            LinkUrlBuilder.url(YAHOO_SHOPPING, null, "A&B C++/#=?"),
        )
        assertEquals("https://search.rakuten.co.jp/search/mall/A%26B%2FC/", LinkUrlBuilder.url(RAKUTEN, null, "A&B/C"))
        assertEquals("https://kakaku.com/search_results/A%3FB/", LinkUrlBuilder.url(KAKAKU, null, "A😀B"))
        assertEquals("https://fril.jp/s?query=A-._~z9", LinkUrlBuilder.url(RAKUMA, null, "A-._~z9"))
    }

    @Test fun rakutenWithAffiliateId() {
        val id = "aaaa1111.bbbb2222.cccc3333.dddd4444"
        val book = "https%3A%2F%2Fsearch.rakuten.co.jp%2Fsearch%2Fmall%2F%25E6%259C%25AC%2F"
        assertEquals("https://hb.afl.rakuten.co.jp/hgc/$id/?pc=$book&m=$book", LinkUrlBuilder.url(RAKUTEN, null, "本", id))
        val symbols = "https%3A%2F%2Fsearch.rakuten.co.jp%2Fsearch%2Fmall%2FA%2526B%252FC%2F"
        assertEquals("https://hb.afl.rakuten.co.jp/hgc/$id/?pc=$symbols&m=$symbols", LinkUrlBuilder.url(RAKUTEN, null, "A&B/C", id))
        assertEquals(
            "https://hb.afl.rakuten.co.jp/hgc/$id/?pc=$book&m=$book",
            LinkUrlBuilder.url(RAKUTEN, null, "本", " \n $id \r\n"),
        )
    }

    @Test fun rakutenWithoutAffiliateId() {
        for (id in listOf(null, "", "  \n\t ")) {
            assertEquals("https://search.rakuten.co.jp/search/mall/%E6%9C%AC/", LinkUrlBuilder.url(RAKUTEN, null, "本", id))
        }
        assertNull(LinkUrlBuilder.url(RAKUTEN, null, null, "aaaa1111.bbbb2222.cccc3333.dddd4444"))
    }

    @Test fun affiliateIdDoesNotAffectOtherKinds() {
        for (kind in LinkButtonKind.entries.filter { it != RAKUTEN }) {
            assertEquals(
                LinkUrlBuilder.url(kind, "B012345678", "本"),
                LinkUrlBuilder.url(kind, "B012345678", "本", "aaaa1111.bbbb2222.cccc3333.dddd4444"),
            )
        }
    }

    @Test fun nullWhenInsufficient() {
        assertNull(LinkUrlBuilder.url(AMAZON, null, "本"))
        assertNull(LinkUrlBuilder.url(MERCARI, "B012345678", null))
        assertNull(LinkUrlBuilder.url(PURCHASE, "B012345678", "本"))
    }

    @Test fun visibility() {
        assertTrue(LinkUrlBuilder.isVisible(AMAZON, "B0", null, purchaseEnabled = false))
        assertFalse(LinkUrlBuilder.isVisible(AMAZON, null, "本", false))
        assertTrue(LinkUrlBuilder.isVisible(MERCARI, null, "本", false))
        assertFalse(LinkUrlBuilder.isVisible(MERCARI, "B0", null, false))
        assertFalse(LinkUrlBuilder.isVisible(PURCHASE, "B0", "本", purchaseEnabled = false))
        assertTrue(LinkUrlBuilder.isVisible(PURCHASE, "B0", null, purchaseEnabled = true))
        assertFalse(LinkUrlBuilder.isVisible(PURCHASE, null, "本", purchaseEnabled = true))
        assertTrue(LinkUrlBuilder.isVisible(KEEPA, "B0", null, false))
    }
}
