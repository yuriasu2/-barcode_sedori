package jp.sellira.sellerlens.ui.settings

import java.time.ZoneId
import java.time.ZonedDateTime
import jp.sellira.sellerlens.models.SkuComponent
import jp.sellira.sellerlens.models.SkuGenerator
import org.junit.Test
import org.junit.Assert.assertEquals

class SkuFormatEditTest {
    private val a = SkuComponent.Year4
    private val b = SkuComponent.Month
    private val c = SkuComponent.Day
    private val list = listOf(a, b, c)

    @Test fun moveUpSwapsWithPrevious() = assertEquals(listOf(b, a, c), SkuFormatEdit.moveUp(list, 1))
    @Test fun moveUpAtTopOrOutOfRangeIsUnchanged() {
        assertEquals(list, SkuFormatEdit.moveUp(list, 0))
        assertEquals(list, SkuFormatEdit.moveUp(list, -1))
        assertEquals(list, SkuFormatEdit.moveUp(list, 3))
    }
    @Test fun moveDownSwapsWithNext() = assertEquals(listOf(a, c, b), SkuFormatEdit.moveDown(list, 1))
    @Test fun moveDownAtBottomOrOutOfRangeIsUnchanged() {
        assertEquals(list, SkuFormatEdit.moveDown(list, 2))
        assertEquals(list, SkuFormatEdit.moveDown(list, -1))
        assertEquals(list, SkuFormatEdit.moveDown(list, 3))
    }
    @Test fun removeAtRemovesOnlyThatPosition() {
        assertEquals(listOf(a, c), SkuFormatEdit.removeAt(list, 1))
        assertEquals(list, SkuFormatEdit.removeAt(list, 5))
    }
    @Test fun removeAtKeepsDuplicates() {
        assertEquals(listOf(a, b), SkuFormatEdit.removeAt(listOf(a, a, b), 0))
    }
    @Test fun replaceTextOnlyReplacesTextAndSanitizes() {
        val f = listOf(SkuComponent.Text("X"), SkuComponent.Day)
        assertEquals(listOf(SkuComponent.Text("AB-1"), SkuComponent.Day), SkuFormatEdit.replaceText(f, 0, "AB 日-1"))
        assertEquals(listOf(SkuComponent.Text("abcdefghij"), SkuComponent.Day), SkuFormatEdit.replaceText(f, 0, "abcdefghijklmn"))
    }
    @Test fun replaceTextOnNonTextOrOutOfRangeIsUnchanged() {
        val f = listOf(SkuComponent.Text("X"), SkuComponent.Day)
        assertEquals(f, SkuFormatEdit.replaceText(f, 1, "Z"))
        assertEquals(f, SkuFormatEdit.replaceText(f, 2, "Z"))
        assertEquals(f, SkuFormatEdit.replaceText(f, -1, "Z"))
    }

    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val noon = ZonedDateTime.of(2026, 8, 7, 12, 0, 0, 0, tokyo).toInstant().toEpochMilli()

    @Test fun previewOfDefaultFormat() = assertEquals("AMLZ-20260807001", SkuFormatEdit.preview(SkuGenerator.DEFAULT_FORMAT, noon, tokyo))
    @Test fun previewUsesExampleAsinAndQuantityThree() =
        assertEquals("B00EXAMPLE3", SkuFormatEdit.preview(listOf(SkuComponent.ProductCode, SkuComponent.Quantity), noon, tokyo))
}
