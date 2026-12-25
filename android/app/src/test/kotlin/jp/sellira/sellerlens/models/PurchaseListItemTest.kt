package jp.sellira.sellerlens.models

import jp.sellira.sellerlens.api.apiJson
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull

class PurchaseListItemTest {
    private val offers = OffersResult(source = "spapi", used = listOf(Offer(landed = 500)))

    private fun result(asin: String? = "B012345678") = SearchResult(
        codeType = CodeType.ISBN,
        asin = asin,
        title = "商品",
        isbn13 = "9784000000000",
        imageUrl = "https://example.invalid/i.jpg",
        salesRank = 1234,
        releaseDate = "2025-06-17",
        prices = SearchPrices(new = 1500, used = 600),
        profitInputs = ProfitInputs(listPrice = 1800),
        feeInfo = FeeInfo(10.0, false),
        landedPrices = LandedPrices(1600, 700),
    )

    @Test fun draftFromSearchResultCarriesFields() {
        val item = PurchaseListItem.draft(result(), "9784000000000", offers, "id1", 1000L)!!
        assertEquals("id1", item.id)
        assertEquals(1000L, item.addedAt)
        assertEquals("B012345678", item.asin)
        assertEquals("商品", item.title)
        assertEquals("https://example.invalid/i.jpg", item.imageUrl)
        assertEquals("9784000000000", item.scannedCode)
        assertEquals("9784000000000", item.isbn13)
        assertEquals(1234, item.salesRank)
        assertEquals(1800, item.listPrice)
        assertEquals("2025-06-17", item.releaseDate)
        assertEquals(offers, item.offersResult)
        assertEquals(FeeInfo(10.0, false), item.feeInfo)
        assertEquals(LandedPrices(1600, 700), item.landedPrices)
        assertEquals(LandedPrices(1500, 600), item.plainPrices)
        assertFalse(item.isListed)
    }

    @Test fun draftWithoutAsinIsNull() {
        assertNull(PurchaseListItem.draft(result(asin = null), "x", null, "id", 0))
        assertNull(PurchaseListItem.draft(result(asin = "  "), "x", null, "id", 0))
    }

    @Test fun draftFromHistory() {
        val h = ScanHistoryItem(
            id = "h", scannedAt = 1, scannedCode = "4900000000000", codeType = CodeType.JAN, asin = "B000000001",
            title = "t", isbn13 = null, imageUrl = "u", salesRank = 5, listPrice = 900, releaseDate = "2020-01-01", offersResult = offers,
        )
        val item = PurchaseListItem.draft(h, "id2", 99L)!!
        assertEquals("4900000000000", item.scannedCode)
        assertEquals(offers, item.offersResult)
        assertEquals(900, item.listPrice)
        assertNull(item.feeInfo); assertNull(item.landedPrices); assertNull(item.plainPrices)
        assertNull(PurchaseListItem.draft(h.copy(asin = null), "id3", 99L))
    }

    @Test fun draftFromHistoryCarriesPricesAsPlainPrices() {
        val h = ScanHistoryItem(
            id = "h", scannedAt = 1, scannedCode = "4900000000000", codeType = CodeType.JAN, asin = "B000000001",
            prices = SearchPrices(cart = 2000, new = 1500, used = 600),
        )
        val item = PurchaseListItem.draft(h, "id2", 99L)!!
        assertEquals(LandedPrices(1500, 600), item.plainPrices)
        assertNull(item.landedPrices)
        assertNull(item.price)
        assertNull(PurchaseListItem.draft(h.copy(prices = null), "id3", 99L)!!.plainPrices)
    }

    @Test fun roundTrip() {
        val item = PurchaseListItem(id = "a", addedAt = 5, asin = "B1")
        val json = apiJson.encodeToString(PurchaseListItem.serializer(), item)
        assertEquals(item, apiJson.decodeFromString(PurchaseListItem.serializer(), json))
        val full = item.copy(condition = ListingConditionType.USED_GOOD, price = 1, useFba = true, offersResult = offers, feeInfo = FeeInfo(8.5, true))
        assertEquals(full, apiJson.decodeFromString(PurchaseListItem.serializer(), apiJson.encodeToString(PurchaseListItem.serializer(), full)))
    }

    @Test fun unknownConditionBecomesNullAndUnknownKeysIgnored() {
        val item = apiJson.decodeFromString(
            PurchaseListItem.serializer(),
            """{"id":"a","addedAt":5,"asin":"B1","condition":"mint","price":300,"futureKey":1}""",
        )
        assertNull(item.condition)
        assertEquals(300, item.price)
    }

    @Test fun savedJsonWithoutDangerousGoodsKeysMeansNone() {
        val item = apiJson.decodeFromString(PurchaseListItem.serializer(), """{"id":"a","addedAt":5,"asin":"B1","useFba":true}""")
        assertNull(item.dgHazmat)
        assertNull(item.dgBatteries)
        assertEquals(DangerousGoodsDeclaration.NONE, item.dangerousGoods)
    }

    @Test fun dangerousGoodsRoundTripsAndReadsSavedValues() {
        val item = PurchaseListItem(id = "a", addedAt = 5, asin = "B1", dgHazmat = "applicable", dgBatteries = "required")
        val back = apiJson.decodeFromString(PurchaseListItem.serializer(), apiJson.encodeToString(PurchaseListItem.serializer(), item))
        assertEquals(item, back)
        assertEquals(DangerousGoodsDeclaration("applicable", "required"), back.dangerousGoods)
    }

    @Test fun derivedValues() {
        val item = PurchaseListItem(id = "a", addedAt = 5, asin = "B1", scannedCode = "49", isbn13 = "97")
        assertEquals("97", item.janText)
        assertEquals("49", item.copy(isbn13 = null).janText)
        assertEquals(5L, item.effectivePurchaseDate)
        assertEquals(9L, item.copy(purchaseDate = 9).effectivePurchaseDate)
    }
}
