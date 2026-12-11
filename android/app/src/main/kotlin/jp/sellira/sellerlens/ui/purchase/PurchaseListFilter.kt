package jp.sellira.sellerlens.ui.purchase

import java.time.Instant
import java.time.ZoneId
import jp.sellira.sellerlens.models.PurchaseListItem

/** 仕入れタブの「未出品 / 出品済み」の切り替え。 */
enum class PurchaseSegment { UNLISTED, LISTED }

object PurchaseListFilter {
    /**
     * 先にタブで分け、次に検索語(前後の空白を除く。空なら全件)で絞る。並びは元のまま。
     * 商品名と JAN は小文字にして部分一致、日付は仕入れ日(無ければ追加日)を M/d にした文字列の部分一致。
     */
    fun apply(items: List<PurchaseListItem>, segment: PurchaseSegment, query: String, zone: ZoneId): List<PurchaseListItem> {
        val inSegment = items.filter { it.isListed == (segment == PurchaseSegment.LISTED) }
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return inSegment
        val lower = trimmed.lowercase()
        return inSegment.filter { item ->
            item.title?.lowercase()?.contains(lower) == true ||
                item.janText?.lowercase()?.contains(lower) == true ||
                monthDay(item.effectivePurchaseDate, zone).contains(trimmed)
        }
    }

    private fun monthDay(epochMillis: Long, zone: ZoneId): String {
        val d = Instant.ofEpochMilli(epochMillis).atZone(zone)
        return "${d.monthValue}/${d.dayOfMonth}"
    }
}
