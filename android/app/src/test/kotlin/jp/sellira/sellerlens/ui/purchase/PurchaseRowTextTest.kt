package jp.sellira.sellerlens.ui.purchase

import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.PurchaseListItem
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PurchaseRowTextTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private fun at(month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private val bare = PurchaseListItem(id = "a", addedAt = at(8, 7, 14, 5), asin = "B0TEST")

    @Test fun missingValuesUseFallbacks() {
        assertEquals("(タイトル不明)", PurchaseRowText.title(bare))
        assertEquals("-", PurchaseRowText.jan(bare))
        assertNull(PurchaseRowText.rank(bare))
        assertEquals("良い", PurchaseRowText.condition(bare))
        assertNull(PurchaseRowText.price(bare))
        assertEquals("数量:1", PurchaseRowText.quantity(bare))
        assertNull(PurchaseRowText.sku(bare))
        assertEquals("仕入れ日:8/7 14:05", PurchaseRowText.purchaseDate(bare, zone))
    }

    @Test fun presentValuesAreFormattedWithoutGrouping() {
        val item = bare.copy(
            title = "テスト商品", scannedCode = "4900000000001", isbn13 = "9784000000002", salesRank = 1234567,
            condition = ListingConditionType.NEW_NEW, price = 15000, quantity = 3, sku = "S-1",
            purchaseDate = at(12, 1, 9, 3),
        )
        assertEquals("テスト商品", PurchaseRowText.title(item))
        assertEquals("9784000000002", PurchaseRowText.jan(item))
        assertEquals("1,234,567位", PurchaseRowText.rank(item))
        assertEquals("新品", PurchaseRowText.condition(item))
        assertEquals("出品価格:¥15,000", PurchaseRowText.price(item))
        assertEquals("数量:3", PurchaseRowText.quantity(item))
        assertEquals("SKU:S-1", PurchaseRowText.sku(item))
        assertEquals("仕入れ日:12/1 09:03", PurchaseRowText.purchaseDate(item, zone))
    }

    @Test fun janFallsBackToScannedCode() {
        assertEquals("4900000000001", PurchaseRowText.jan(bare.copy(scannedCode = "4900000000001")))
    }

    @Test fun skuFallsBackToListedSku() {
        assertEquals("SKU:L-9", PurchaseRowText.sku(bare.copy(listedSku = "L-9")))
        assertEquals("SKU:S-1", PurchaseRowText.sku(bare.copy(sku = "S-1", listedSku = "L-9")))
    }

    @Test fun listedItemShowsListedSkuEvenIfSkuFieldWasEdited() {
        assertEquals("SKU:L-9", PurchaseRowText.sku(bare.copy(isListed = true, sku = "EDITED", listedSku = "L-9")))
        assertEquals("SKU:S-1", PurchaseRowText.sku(bare.copy(isListed = true, sku = "S-1")))
    }

    @Test fun unconfirmedShownOnlyForUnlistedWithMarker() {
        assertEquals("出品結果未確認", PurchaseRowText.unconfirmed(bare.copy(unconfirmedSubmitSku = "S-1")))
        assertNull(PurchaseRowText.unconfirmed(bare))
        assertNull(PurchaseRowText.unconfirmed(bare.copy(unconfirmedSubmitSku = "")))
        assertNull(PurchaseRowText.unconfirmed(bare.copy(unconfirmedSubmitSku = "S-1", isListed = true, listedSku = "S-1")))
    }
}
