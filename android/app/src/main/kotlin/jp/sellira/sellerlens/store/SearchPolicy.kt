package jp.sellira.sellerlens.store

/** 検索の制限・クールダウンの判定(iOS の SearchTabView と同じ規則)。 */
object SearchPolicy {
    /** Pro か Amazon(SP-API)連携が使えるとき、検索の無料枠は消費されない。 */
    fun isSearchUnlimited(isPro: Boolean, spApiLinkUsable: Boolean): Boolean = isPro || spApiLinkUsable

    /** 共有の Keepa トークンを使う検索か。自前の Keepa キーが効くのは Pro のときだけ。 */
    fun consumesSharedKeepaToken(isPro: Boolean, spApiLinkUsable: Boolean, keepaKeyUsable: Boolean): Boolean =
        !spApiLinkUsable && !(isPro && keepaKeyUsable)

    fun cooldownSeconds(consumesSharedKeepaToken: Boolean): Double = if (consumesSharedKeepaToken) 7.0 else 1.0
}
