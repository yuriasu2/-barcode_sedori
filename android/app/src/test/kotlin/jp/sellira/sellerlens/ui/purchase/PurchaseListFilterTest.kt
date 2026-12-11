package jp.sellira.sellerlens.ui.purchase

import jp.sellira.sellerlens.models.PurchaseListItem
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class PurchaseListFilterTest {
    private val zone = ZoneId.of("Asia/Tokyo")

    private fun at(month: Int, day: Int): Long =
        ZonedDateTime.of(2026, month, day, 14, 5, 0, 0, zone).toInstant().toEpochMilli()

    private fun item(
        id: String,
        title: String? = "商品$id",
        isListed: Boolean = false,
        scannedCode: String? = null,
        isbn13: String? = null,
        purchaseDate: Long? = null,
        addedAt: Long = at(1, 1),
    ) = PurchaseListItem(
        id = id, addedAt = addedAt, asin = "B0$id", title = title, isListed = isListed,
        scannedCode = scannedCode, isbn13 = isbn13, purchaseDate = purchaseDate,
    )

    private fun ids(list: List<PurchaseListItem>) = list.map { it.id }

    private fun apply(items: List<PurchaseListItem>, segment: PurchaseSegment = PurchaseSegment.UNLISTED, query: String = "") =
        PurchaseListFilter.apply(items, segment, query, zone)

    @Test fun segmentsSplitListedAndUnlisted() {
        val items = listOf(item("a"), item("b", isListed = true), item("c"))
        assertEquals(listOf("a", "c"), ids(apply(items, PurchaseSegment.UNLISTED)))
        assertEquals(listOf("b"), ids(apply(items, PurchaseSegment.LISTED)))
    }

    @Test fun titleMatchIgnoresCase() {
        val items = listOf(item("a", title = "Nintendo Switch"), item("b", title = "ほか"))
        assertEquals(listOf("a"), ids(apply(items, query = "SWITCH")))
        assertEquals(listOf("a"), ids(apply(items, query = "nintendo")))
    }

    @Test fun janPrefersIsbn13AndMatchesPartially() {
        val items = listOf(
            item("a", scannedCode = "4900000000001", isbn13 = "9784000000002"),
            item("b", scannedCode = "4911111111119"),
        )
        assertEquals(listOf("a"), ids(apply(items, query = "97840000")))
        assertEquals(emptyList<String>(), ids(apply(items, query = "4900000000001")))
        assertEquals(listOf("b"), ids(apply(items, query = "1111111")))
    }

    @Test fun dateMatchesMonthSlashDayOnly() {
        val items = listOf(
            item("a", purchaseDate = at(8, 7)),
            item("b", addedAt = at(9, 15)),
            item("c", purchaseDate = at(12, 1), addedAt = at(8, 7)),
        )
        assertEquals(listOf("a"), ids(apply(items, query = "8/7")))
        assertEquals(emptyList<String>(), ids(apply(items, query = "08/07")))
        // 仕入れ日が無ければ追加日
        assertEquals(listOf("b"), ids(apply(items, query = "9/15")))
        // 仕入れ日があれば追加日は見ない
        assertEquals(listOf("c"), ids(apply(items, query = "12/1")))
    }

    @Test fun surroundingWhitespaceIsIgnoredAndBlankMeansAll() {
        val items = listOf(item("a", title = "りんご"), item("b", title = "みかん"))
        assertEquals(listOf("a"), ids(apply(items, query = "  りんご \n")))
        assertEquals(listOf("a", "b"), ids(apply(items, query = "   ")))
        assertEquals(listOf("a", "b"), ids(apply(items, query = "")))
    }

    @Test fun keepsOriginalOrder() {
        val items = listOf(item("c", title = "x3"), item("a", title = "x1"), item("b", title = "x2"))
        assertEquals(listOf("c", "a", "b"), ids(apply(items, query = "x")))
    }

    @Test fun segmentIsAppliedBeforeQuery() {
        val items = listOf(item("a", title = "x"), item("b", title = "x", isListed = true))
        assertEquals(listOf("b"), ids(apply(items, PurchaseSegment.LISTED, "x")))
    }
}
