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

/** オファーパネルの表示用の変換(iOS の Offer 拡張と OffersPanelView の判定と同じ)。 */
object OfferDisplay {
    /** 狭いパネル用の略称。未知の値は元の文字列のまま返す(落とさない)。 */
    fun conditionLabel(condition: String?): String = when (condition) {
        null -> ""
        "new" -> "新品"
        "like_new" -> "ほぼ新"
        "very_good" -> "非良い"
        "good" -> "良い"
        "acceptable" -> "可"
        "used" -> "中古"
        else -> condition
    }

    /** Amazon 本体の在庫は「新品(Ama)」と表記して他の出品者と区別する。 */
    fun panelConditionLabel(offer: Offer): String {
        val name = conditionLabel(offer.condition)
        return if (offer.isAmazon == true) "$name(Ama)" else name
    }

    /**
     * 価格は送料込み(landed)。送料があれば括弧で内訳を添える(桁区切りなし)。
     * [shippingKnown] が false(Keepa 経路)のとき、送料 0 は「無料」と断定せず括弧を出さない。
     */
    fun panelPriceLabel(offer: Offer, shippingKnown: Boolean): String {
        val landed = offer.landed ?: return "-"
        val shipping = offer.shipping ?: return "¥$landed"
        return when {
            shipping > 0 -> "¥$landed(送$shipping)"
            shippingKnown -> "¥$landed(送無料)"
            else -> "¥$landed"
        }
    }

    /** landed の昇順。landed が無ければ price、どちらも無ければ末尾。同じ値は元の順を保つ。 */
    fun sorted(offers: List<Offer>): List<Offer> =
        offers.sortedBy { it.landed ?: it.price ?: Int.MAX_VALUE }

    /** 出品者数。取れなければ null(0 人と誤表示しない)。 */
    fun sellerCount(reported: Int?, offers: List<Offer>?, fallback: Int?): Int? =
        reported ?: offers?.size ?: fallback

    fun panelTitle(base: String, count: Int?): String =
        if (count == null) base else "$base(出品者数${count}人)"

    /** 検索は成功したのにオファーが無い(Keepa 経路)状態。ASIN が無い結果はロックではない。 */
    fun isLocked(offers: OffersResult?, asin: String?): Boolean = offers == null && asin != null

    /**
     * 検索結果のオファーのパネルを押して何かが起きるか(ロック中は連携画面、SP-API の結果は商品詳細)。
     * 押せる表示(ボタンとしての読み上げ)と実際の動作([jp.sellira.sellerlens.ui.search.SearchViewModel.onOffersTap])が同じ判定を使う。
     */
    fun isTappable(offers: OffersResult?, asin: String?, source: String?): Boolean =
        isLocked(offers, asin) || (asin != null && source == "spapi")
}
