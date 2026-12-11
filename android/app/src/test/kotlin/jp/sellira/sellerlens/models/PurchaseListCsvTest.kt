package jp.sellira.sellerlens.models

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Test
import org.junit.Assert.assertEquals

class PurchaseListCsvTest {
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private fun ms(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0, zone: ZoneId = tokyo) =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    private val header = "仕入れ日,商品名,ASIN,JAN/ISBN,コンディション,出品価格,数量,SKU,配送方法,仕入れ価格,配送料,発送費用,仕入先,メモ,出品状況,出品日"

    @Test fun emptyListIsHeaderOnly() = assertEquals(header, PurchaseListCsv.makeCsv(emptyList(), tokyo))

    @Test fun fullRow() {
        val item = PurchaseListItem(
            id = "i", addedAt = ms(2026, 1, 1), asin = "B012345678", title = "本", scannedCode = "4900", isbn13 = "9784",
            isListed = true, listedSku = "LISTED", listedAt = ms(2026, 12, 9),
            condition = ListingConditionType.USED_GOOD, price = 1500, quantity = 2, sku = "SKU1", useFba = true,
            purchasePrice = 500, shippingCost = 200, shippingIncome = 300, purchaseDate = ms(2026, 12, 8),
            supplier = "店", memo = "メモ",
        )
        assertEquals(
            header + "\r\n" + "2026/12/08,本,B012345678,9784,良い,1500,2,LISTED,FBA,500,300,200,店,メモ,出品済み,2026/12/09",
            PurchaseListCsv.makeCsv(listOf(item), tokyo),
        )
    }

    @Test fun missingValuesAreBlank() {
        val item = PurchaseListItem(id = "i", addedAt = ms(2026, 1, 1), asin = "B1", listedSku = "ignored", scannedCode = "49")
        assertEquals(header + "\r\n" + "2026/01/01,,B1,49,,,,,,,,,,,未出品,", PurchaseListCsv.makeCsv(listOf(item), tokyo))
        val own = item.copy(useFba = false)
        assertEquals(true, PurchaseListCsv.makeCsv(listOf(own), tokyo).contains(",自己発送,"))
    }

    @Test fun escaping() {
        val item = PurchaseListItem(id = "i", addedAt = ms(2026, 1, 1), asin = "B1", title = "a,b", memo = "say \"hi\"\nline\rcr", supplier = "plain")
        val csv = PurchaseListCsv.makeCsv(listOf(item), tokyo)
        assertEquals(true, csv.contains(",\"a,b\","))
        assertEquals(true, csv.contains("\"say \"\"hi\"\"\nline\rcr\""))
        assertEquals(true, csv.contains(",plain,"))
    }

    @Test fun separatorsAndNoTrailingNewline() {
        val a = PurchaseListItem(id = "a", addedAt = ms(2026, 1, 1), asin = "A")
        val csv = PurchaseListCsv.makeCsv(listOf(a, a.copy(id = "b", asin = "B")), tokyo)
        assertEquals(3, csv.split("\r\n").size)
        assertEquals(false, csv.endsWith("\n"))
        assertEquals(false, csv.startsWith(PurchaseListCsv.BOM))
    }

    @Test fun fileNameUsesTokyo() {
        val utc = ms(2026, 12, 10, 6, 30, ZoneId.of("UTC"))
        assertEquals("仕入れリスト_20261210_1530.csv", PurchaseListCsv.fileName(utc))
    }

    @Test fun bom() {
        assertEquals(1, PurchaseListCsv.BOM.length)
        assertEquals(0xFEFF, PurchaseListCsv.BOM[0].code)
    }

    @Test fun listedItemExportsListedSkuNotTheEditedField() {
        val base = PurchaseListItem(id = "i", addedAt = ms(2026, 1, 1), asin = "B1", sku = "EDITED", listedSku = "ON-AMAZON")
        val listed = PurchaseListCsv.makeCsv(listOf(base.copy(isListed = true, listedAt = ms(2026, 12, 9))), tokyo)
        assertEquals(true, listed.contains(",ON-AMAZON,"))
        assertEquals(false, listed.contains("EDITED"))
        val unlisted = PurchaseListCsv.makeCsv(listOf(base), tokyo)
        assertEquals(true, unlisted.contains(",EDITED,"))
    }
}
