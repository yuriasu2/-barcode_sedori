package jp.sellira.sellerlens.models

import jp.sellira.sellerlens.models.LinkButtonKind.AMAZON
import jp.sellira.sellerlens.models.LinkButtonKind.KAKAKU
import jp.sellira.sellerlens.models.LinkButtonKind.KEEPA
import jp.sellira.sellerlens.models.LinkButtonKind.MERCARI
import jp.sellira.sellerlens.models.LinkButtonKind.PURCHASE
import jp.sellira.sellerlens.models.LinkButtonKind.RAKUMA
import jp.sellira.sellerlens.models.LinkButtonKind.RAKUTEN
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkButtonKindTest {
    @Test fun defaultIsPurchaseAmazonMercariRakuten() {
        assertEquals(listOf(PURCHASE, AMAZON, MERCARI, RAKUTEN), LinkButtonKind.DEFAULT)
    }

    @Test fun encodeProducesCompactJsonOfWireNames() {
        assertEquals(
            """["keepa","amazon","rakuma","kakaku"]""",
            LinkButtonKind.encodeList(listOf(KEEPA, AMAZON, RAKUMA, KAKAKU)),
        )
    }

    @Test fun decodeRestoresStoredList() {
        assertEquals(
            listOf(KEEPA, AMAZON, RAKUMA, KAKAKU),
            LinkButtonKind.decodeList("""["keepa","amazon","rakuma","kakaku"]"""),
        )
    }

    @Test fun decodeFallsBackToDefaultOnInvalidInput() {
        val bad = listOf(
            null,
            "{",
            """["amazon","mercari","rakuten","ebay"]""",
            """["amazon","mercari","rakuten"]""",
            """["amazon","mercari","rakuten","keepa","kakaku"]""",
            """["amazon","amazon","mercari","rakuten"]""",
        )
        for (s in bad) assertEquals("入力: $s", LinkButtonKind.DEFAULT, LinkButtonKind.decodeList(s))
    }

    @Test fun decodeFallsBackToDefaultOnNonStringElements() {
        assertEquals(LinkButtonKind.DEFAULT, LinkButtonKind.decodeList("""[1,2,3,4]"""))
        assertEquals(LinkButtonKind.DEFAULT, LinkButtonKind.decodeList("""{"a":1}"""))
    }

    @Test fun labelsAndDisplayNamesMatchIos() {
        assertEquals("仕入れリストへ追加", PURCHASE.displayName)
        assertEquals("Yahoo!ショッピング", LinkButtonKind.YAHOO_SHOPPING.displayName)
        assertEquals("Y!", LinkButtonKind.YAHOO_SHOPPING.label)
        assertEquals("yahooAuction", LinkButtonKind.YAHOO_AUCTION.wire)
    }
}
