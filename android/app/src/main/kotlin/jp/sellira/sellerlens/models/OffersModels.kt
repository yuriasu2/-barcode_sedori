package jp.sellira.sellerlens.models

import kotlinx.serialization.Serializable

/**
 * GET /api/search?code= の offers(SP-API 経路のみ同梱)に入る個別オファー(新品/中古共通)。
 * condition は正規化コード("new"|"like_new"|"very_good"|"good"|"acceptable")。
 */
@Serializable
data class Offer(
    val condition: String? = null,
    val price: Int? = null,
    val shipping: Int? = null,
    val landed: Int? = null,
    val isBuyBox: Boolean? = null,
    /** Amazon 本体の在庫か。旧サーバーではキーが無いため null。 */
    val isAmazon: Boolean? = null,
    val sameCount: Int? = null,
)

/** GET /api/search?code= の offers フィールドの型。 */
@Serializable
data class OffersResult(
    val source: String? = null,
    val referencePrice: Int? = null,
    val newCount: Int? = null,
    val usedCount: Int? = null,
    val releaseDate: String? = null,
    val new: List<Offer>? = null,
    val used: List<Offer>? = null,
)
