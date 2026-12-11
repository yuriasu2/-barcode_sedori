package jp.sellira.sellerlens.models

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import jp.sellira.sellerlens.api.apiJson

/**
 * SKU フォーマットの部品。年月日は「仕入れリストに追加した日付」(出品日ではない)。
 * JSON は sealed の既定(判別キー type)。
 */
@Serializable
sealed interface SkuComponent {
    val displayName: String

    @Serializable @SerialName("year4") data object Year4 : SkuComponent { override val displayName get() = "年(4桁)" }
    @Serializable @SerialName("year2") data object Year2 : SkuComponent { override val displayName get() = "年(2桁)" }
    @Serializable @SerialName("month") data object Month : SkuComponent { override val displayName get() = "月" }
    @Serializable @SerialName("day") data object Day : SkuComponent { override val displayName get() = "日" }
    @Serializable @SerialName("productCode") data object ProductCode : SkuComponent { override val displayName get() = "商品コード" }
    @Serializable @SerialName("text") data class Text(val value: String) : SkuComponent { override val displayName get() = "自由文字" }
    @Serializable @SerialName("sequence") data object Sequence : SkuComponent { override val displayName get() = "枝番" }
    @Serializable @SerialName("quantity") data object Quantity : SkuComponent { override val displayName get() = "数量" }
}

/** 出品 SKU の自動生成(純粋な関数)。 */
object SkuGenerator {
    val DEFAULT_FORMAT: List<SkuComponent> = listOf(
        SkuComponent.Text("AMLZ-"), SkuComponent.Year4, SkuComponent.Month, SkuComponent.Day, SkuComponent.Sequence,
    )
    const val MAX_LENGTH = 40
    const val TEXT_MAX_LENGTH = 10

    private val dateFormatter = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.JAPAN)
    private val validPattern = Regex("^[A-Za-z0-9._-]{1,40}$")
    private val listSerializer = ListSerializer(SkuComponent.serializer())

    fun dateString(epochMs: Long, zone: ZoneId): String =
        dateFormatter.format(Instant.ofEpochMilli(epochMs).atZone(zone))

    /** 同じ日なら +1、違えば(lastDate が null も含め)1。 */
    fun nextSequence(lastDate: String?, lastSequence: Int, today: String): Int =
        if (lastDate == today) lastSequence + 1 else 1

    /** 部品列から SKU を組み立てる。40 文字を超えても切らない(出品時にサーバーが弾く)。 */
    fun build(
        format: List<SkuComponent>,
        addedAtMs: Long,
        zone: ZoneId,
        asin: String?,
        jan: String?,
        sequence: Int,
        quantity: Int,
    ): String {
        val date = Instant.ofEpochMilli(addedAtMs).atZone(zone)
        return format.joinToString("") { component ->
            when (component) {
                SkuComponent.Year4 -> "%04d".format(Locale.ROOT, date.year)
                SkuComponent.Year2 -> "%02d".format(Locale.ROOT, date.year % 100)
                SkuComponent.Month -> "%02d".format(Locale.ROOT, date.monthValue)
                SkuComponent.Day -> "%02d".format(Locale.ROOT, date.dayOfMonth)
                SkuComponent.ProductCode -> if (!asin.isNullOrEmpty()) asin else jan ?: ""
                is SkuComponent.Text -> component.value
                SkuComponent.Sequence -> "%03d".format(Locale.ROOT, sequence)
                SkuComponent.Quantity -> quantity.toString()
            }
        }
    }

    /** 項目の sku があればそれ(前後の空白を除く)。無ければ書式から組み立てる。 */
    fun forItem(format: List<SkuComponent>, item: PurchaseListItem, zone: ZoneId): String {
        val saved = item.sku?.trim()
        if (!saved.isNullOrEmpty()) return saved
        return build(format, item.addedAt, zone, item.asin, item.scannedCode, item.skuSequence ?: 1, item.quantity ?: 1)
    }

    /** ASCII の英数字と . _ - だけ残し、先頭 10 文字。 */
    fun sanitizeText(input: String): String =
        input.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }
            .take(TEXT_MAX_LENGTH)

    fun isValidForListing(sku: String): Boolean = validPattern.matches(sku)

    fun encode(format: List<SkuComponent>): String = apiJson.encodeToString(listSerializer, format)

    /** null・壊れた値は既定の書式。空の配列はそのまま空。 */
    fun decode(json: String?): List<SkuComponent> {
        if (json == null) return DEFAULT_FORMAT
        return runCatching { apiJson.decodeFromString(listSerializer, json) }.getOrDefault(DEFAULT_FORMAT)
    }
}
