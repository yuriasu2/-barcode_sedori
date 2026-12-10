package jp.sellira.sellerlens.ui.products

import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.ProfitInputs
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.models.SearchPrices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

class HistoryRowTextTest {
    private fun item(
        title: String? = "商品",
        isbn13: String? = null,
        prices: SearchPrices? = null,
        counts: ProfitInputs.ConditionCounts? = null,
        rank: Int? = null,
    ) = ScanHistoryItem(
        id = "x", scannedAt = 0L, scannedCode = "4900000000001", codeType = CodeType.JAN,
        title = title, isbn13 = isbn13, prices = prices, sellerCounts = counts, salesRank = rank,
    )

    @Test fun タイトルが無ければスキャンしたコード() {
        assertEquals("4900000000001", HistoryRowText.title(item(title = null)))
        assertEquals("商品", HistoryRowText.title(item()))
    }

    @Test fun コードはisbn13を優先する() {
        assertEquals("9784000000000", HistoryRowText.code(item(isbn13 = "9784000000000")))
        assertEquals("4900000000001", HistoryRowText.code(item()))
    }

    @Test fun 価格の行は区切りなしの金額と出品者数をつなぐ() {
        val it = item(
            prices = SearchPrices(new = 1980, used = 980),
            counts = ProfitInputs.ConditionCounts(new = 3, used = null),
        )
        assertEquals("新品:¥1980(出品者3人)", HistoryRowText.newPrice(it))
        assertEquals("中古品:¥980", HistoryRowText.usedPrice(it))
        assertEquals("新品:¥1980(出品者3人)  中古品:¥980", HistoryRowText.priceLine(it))
    }

    @Test fun 価格が無ければ行ごと出さない() {
        assertNull(HistoryRowText.priceLine(item()))
        assertEquals("中古品:¥500", HistoryRowText.priceLine(item(prices = SearchPrices(used = 500))))
    }

    @Test fun 順位は区切りなしで無ければnull() {
        assertEquals("12345位", HistoryRowText.rank(item(rank = 12345)))
        assertNull(HistoryRowText.rank(item()))
    }

    @Test fun 検索日はM月d日と時刻() {
        // 2026-08-05 14:03 JST
        val millis = java.time.ZonedDateTime.of(2026, 8, 5, 14, 3, 0, 0, ZoneId.of("Asia/Tokyo")).toInstant().toEpochMilli()
        assertEquals("8/5 14:03", HistoryRowText.scannedAt(item().copy(scannedAt = millis), ZoneId.of("Asia/Tokyo")))
    }
}
