package jp.sellira.sellerlens.models

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class SkuGeneratorTest {
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val addedAt = ZonedDateTime.of(2026, 8, 7, 12, 0, 0, 0, tokyo).toInstant().toEpochMilli()

    private fun build(f: List<SkuComponent>, asin: String? = "B012345678", jan: String? = "4900", seq: Int = 1, qty: Int = 1) =
        SkuGenerator.build(f, addedAt, tokyo, asin, jan, seq, qty)

    @Test fun defaultFormat() = assertEquals("AMLZ-20260807001", build(SkuGenerator.DEFAULT_FORMAT))

    @Test fun zeroPadding() {
        assertEquals("260807", build(listOf(SkuComponent.Year2, SkuComponent.Month, SkuComponent.Day)))
        assertEquals("1000", build(listOf(SkuComponent.Sequence), seq = 1000))
        assertEquals("5", build(listOf(SkuComponent.Quantity), qty = 5))
    }

    @Test fun productCodeFallbacks() {
        val f = listOf(SkuComponent.ProductCode)
        assertEquals("B012345678", build(f))
        assertEquals("4900", build(f, asin = null))
        assertEquals("4900", build(f, asin = ""))
        assertEquals("", build(f, asin = null, jan = null))
    }

    @Test fun emptyAndLongNotTruncated() {
        assertEquals("", build(emptyList()))
        val long = "x".repeat(50)
        assertEquals(50, build(listOf(SkuComponent.Text(long))).length)
    }

    @Test fun nextSequence() {
        assertEquals(5, SkuGenerator.nextSequence("20260807", 4, "20260807"))
        assertEquals(1, SkuGenerator.nextSequence("20260806", 4, "20260807"))
        assertEquals(1, SkuGenerator.nextSequence(null, 4, "20260807"))
    }

    @Test fun dateStringHonorsZone() {
        val utc = ZonedDateTime.of(2026, 8, 7, 15, 30, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertEquals("20260807", SkuGenerator.dateString(utc, ZoneId.of("UTC")))
        assertEquals("20260808", SkuGenerator.dateString(utc, tokyo))
    }

    @Test fun sanitizeText() = assertEquals("abc-12_.XY", SkuGenerator.sanitizeText("ab c-12_あ.XYZ9876"))

    @Test fun forItem() {
        val base = PurchaseListItem(id = "i", addedAt = addedAt, asin = "B012345678", scannedCode = "4900")
        assertEquals("MY-1", SkuGenerator.forItem(SkuGenerator.DEFAULT_FORMAT, base.copy(sku = "  MY-1 "), tokyo))
        assertEquals("AMLZ-20260807001", SkuGenerator.forItem(SkuGenerator.DEFAULT_FORMAT, base.copy(sku = "  "), tokyo))
        val f = listOf(SkuComponent.ProductCode, SkuComponent.Sequence, SkuComponent.Quantity)
        assertEquals("B0123456780033", SkuGenerator.forItem(f, base.copy(skuSequence = 3, quantity = 3), tokyo))
        assertEquals("B0123456780011", SkuGenerator.forItem(f, base, tokyo))
        val g = listOf(SkuComponent.ProductCode)
        assertEquals("B012345678", SkuGenerator.forItem(g, base, tokyo))
    }

    @Test fun isValidForListing() {
        assertFalse(SkuGenerator.isValidForListing(""))
        assertFalse(SkuGenerator.isValidForListing("a".repeat(41)))
        assertFalse(SkuGenerator.isValidForListing("a b"))
        assertFalse(SkuGenerator.isValidForListing("あa"))
        assertTrue(SkuGenerator.isValidForListing("a".repeat(40)))
        assertTrue(SkuGenerator.isValidForListing("A-b_1.2"))
    }

    @Test fun encodeDecode() {
        val f = listOf(SkuComponent.Text("AB-"), SkuComponent.Year4, SkuComponent.Year2, SkuComponent.Month, SkuComponent.Day,
            SkuComponent.ProductCode, SkuComponent.Sequence, SkuComponent.Quantity)
        assertEquals(f, SkuGenerator.decode(SkuGenerator.encode(f)))
        assertEquals(SkuGenerator.DEFAULT_FORMAT, SkuGenerator.decode(null))
        assertEquals(SkuGenerator.DEFAULT_FORMAT, SkuGenerator.decode("壊れた文字列"))
        assertEquals(emptyList<SkuComponent>(), SkuGenerator.decode("[]"))
    }

    @Test fun displayNames() {
        assertEquals(listOf("年(4桁)", "年(2桁)", "月", "日", "商品コード", "自由文字", "枝番", "数量"),
            listOf(SkuComponent.Year4, SkuComponent.Year2, SkuComponent.Month, SkuComponent.Day, SkuComponent.ProductCode,
                SkuComponent.Text("a"), SkuComponent.Sequence, SkuComponent.Quantity).map { it.displayName })
    }
}
