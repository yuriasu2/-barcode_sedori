package jp.sellira.sellerlens.store

/** 混雑カードに添える案内。 */
enum class BusyGuidance { AMAZON_LINK, KEEPA_KEY, NONE }

/** 検索の制限・クールダウンの判定(iOS の SearchTabView と同じ規則)。 */
object SearchPolicy {
    /** Pro か Amazon(SP-API)連携が使えるとき、検索の無料枠は消費されない。 */
    fun isSearchUnlimited(isPro: Boolean, spApiLinkUsable: Boolean): Boolean = isPro || spApiLinkUsable

    /** 共有の Keepa トークンを使う検索か。自前の Keepa キーが効くのは Pro のときだけ。 */
    fun consumesSharedKeepaToken(isPro: Boolean, spApiLinkUsable: Boolean, keepaKeyUsable: Boolean): Boolean =
        !spApiLinkUsable && !(isPro && keepaKeyUsable)

    fun cooldownSeconds(consumesSharedKeepaToken: Boolean): Double = if (consumesSharedKeepaToken) 7.0 else 1.0

    /** 混雑カードの案内。未連携なら連携、連携済みの Pro でキー未設定ならキー設定(iOS と同じ)。 */
    fun busyGuidance(isPro: Boolean, spApiLinkUsable: Boolean, keepaKeyUsable: Boolean): BusyGuidance = when {
        !spApiLinkUsable -> BusyGuidance.AMAZON_LINK
        isPro && !keepaKeyUsable -> BusyGuidance.KEEPA_KEY
        else -> BusyGuidance.NONE
    }
}
