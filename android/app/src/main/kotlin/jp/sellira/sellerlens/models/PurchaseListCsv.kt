package jp.sellira.sellerlens.models

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 仕入れリストの CSV 書き出し(自分用のデータ出力)。ファイル I/O は呼び出し側。 */
object PurchaseListCsv {
    /** Windows 版 Excel の文字化け対策。ファイルへ書くときに呼び出し側が先頭へ付ける。 */
    const val BOM = "\uFEFF"

    private val header = listOf(
        "仕入れ日", "商品名", "ASIN", "JAN/ISBN", "コンディション",
        "出品価格", "数量", "SKU", "配送方法",
        "仕入れ価格", "配送料", "発送費用", "仕入先", "メモ",
        "出品状況", "出品日",
    )

    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.JAPAN)
    private val fileNameFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm", Locale.JAPAN)
    private val tokyo = ZoneId.of("Asia/Tokyo")

    /** 渡された順のまま CSV にする。BOM なし、CRLF、末尾に改行なし。 */
    fun makeCsv(items: List<PurchaseListItem>, zone: ZoneId): String {
        fun date(ms: Long) = dateFormatter.format(Instant.ofEpochMilli(ms).atZone(zone))
        val lines = mutableListOf(header.joinToString(",") { escape(it) })
        for (item in items) {
            val fields = listOf(
                date(item.effectivePurchaseDate),
                item.title ?: "",
                item.asin,
                item.janText ?: "",
                item.condition?.displayName ?: "",
                item.price?.toString() ?: "",
                item.quantity?.toString() ?: "",
                (if (item.isListed) item.listedSku ?: item.sku else item.sku) ?: "",
                when (item.useFba) { true -> "FBA"; false -> "自己発送"; null -> "" },
                item.purchasePrice?.toString() ?: "",
                item.shippingIncome?.toString() ?: "",
                item.shippingCost?.toString() ?: "",
                item.supplier ?: "",
                item.memo ?: "",
                if (item.isListed) "出品済み" else "未出品",
                item.listedAt?.let { date(it) } ?: "",
            )
            lines.add(fields.joinToString(",") { escape(it) })
        }
        return lines.joinToString("\r\n")
    }

    /** 仕入れリスト_yyyyMMdd_HHmm.csv(Asia/Tokyo 固定)。 */
    fun fileName(nowMs: Long): String =
        "仕入れリスト_${fileNameFormatter.format(Instant.ofEpochMilli(nowMs).atZone(tokyo))}.csv"

    private fun escape(value: String): String {
        if (!value.contains(',') && !value.contains('"') && !value.contains('\n') && !value.contains('\r')) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }
}
