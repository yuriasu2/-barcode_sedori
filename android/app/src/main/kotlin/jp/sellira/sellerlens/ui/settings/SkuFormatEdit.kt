package jp.sellira.sellerlens.ui.settings

import java.time.ZoneId
import jp.sellira.sellerlens.models.SkuComponent
import jp.sellira.sellerlens.models.SkuGenerator

/** SKU フォーマット画面の編集操作(純粋な関数)。同じ部品を複数置けるので、すべて位置で指す。 */
object SkuFormatEdit {
    fun moveUp(format: List<SkuComponent>, index: Int): List<SkuComponent> =
        if (index !in 1 until format.size) format else swap(format, index - 1, index)

    fun moveDown(format: List<SkuComponent>, index: Int): List<SkuComponent> =
        if (index !in 0 until format.size - 1) format else swap(format, index, index + 1)

    fun removeAt(format: List<SkuComponent>, index: Int): List<SkuComponent> =
        if (index !in format.indices) format else format.filterIndexed { i, _ -> i != index }

    /** その位置が自由文字のときだけ置き換える。値は使える文字・10 文字に整える。 */
    fun replaceText(format: List<SkuComponent>, index: Int, value: String): List<SkuComponent> {
        if (format.getOrNull(index) !is SkuComponent.Text) return format
        return format.mapIndexed { i, c -> if (i == index) SkuComponent.Text(SkuGenerator.sanitizeText(value)) else c }
    }

    /** プレビュー用の SKU。ASIN=B00EXAMPLE、JAN なし、枝番 1、数量 3。 */
    fun preview(format: List<SkuComponent>, nowMs: Long, zone: ZoneId): String =
        SkuGenerator.build(format, nowMs, zone, asin = PREVIEW_ASIN, jan = null, sequence = 1, quantity = 3)

    private const val PREVIEW_ASIN = "B00EXAMPLE"

    private fun swap(format: List<SkuComponent>, a: Int, b: Int): List<SkuComponent> =
        format.toMutableList().also { val t = it[a]; it[a] = it[b]; it[b] = t }
}
