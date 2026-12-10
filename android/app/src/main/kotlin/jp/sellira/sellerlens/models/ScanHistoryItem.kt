package jp.sellira.sellerlens.models

import kotlinx.serialization.Serializable

/**
 * 「商品」タブに表示するスキャン履歴の1件(iOS の ScanHistoryItem と同じ内容)。
 * 検索結果にスキャン時刻とスキャンしたコードそのものを付けて保存する。
 * 端末の外へ出さないので、保存する JSON の形は iOS と合わせていない(scannedAt はエポックミリ秒)。
 */
@Serializable
data class ScanHistoryItem(
    val id: String,
    /** エポックミリ秒。 */
    val scannedAt: Long,
    val scannedCode: String,
    val codeType: CodeType,
    val asin: String? = null,
    val title: String? = null,
    val isbn13: String? = null,
    val imageUrl: String? = null,
    val salesRank: Int? = null,
    val prices: SearchPrices? = null,
    /** 定価(税込・円)。 */
    val listPrice: Int? = null,
    /** 発売日(ISO 日付文字列)。 */
    val releaseDate: String? = null,
    /** 新品/中古の出品者数。履歴からの詳細表示は API を呼び直さず、この保存値だけで描く。 */
    val sellerCounts: ProfitInputs.ConditionCounts? = null,
    /** SP-API 経路の検索で同梱されたオファー一覧。Keepa 経路・古い保存形式では null(商品詳細はロック表示)。 */
    val offersResult: OffersResult? = null,
    /** 利益アラートが発火したか。Pro でなく判定していないときは null(判定して該当しなかった false と区別する)。 */
    val profitAlertTriggered: Boolean? = null,
) {
    companion object {
        fun from(
            scannedCode: String,
            result: SearchResult,
            id: String = java.util.UUID.randomUUID().toString(),
            scannedAt: Long = System.currentTimeMillis(),
            profitAlertTriggered: Boolean? = null,
        ): ScanHistoryItem = ScanHistoryItem(
            id = id,
            scannedAt = scannedAt,
            scannedCode = scannedCode,
            codeType = result.codeType,
            asin = result.asin,
            title = result.title,
            isbn13 = result.isbn13,
            imageUrl = result.imageUrl,
            salesRank = result.salesRank,
            prices = result.prices,
            listPrice = result.profitInputs?.listPrice,
            releaseDate = result.releaseDate,
            sellerCounts = result.profitInputs?.sellerCounts,
            offersResult = result.offers,
            profitAlertTriggered = profitAlertTriggered,
        )
    }
}
