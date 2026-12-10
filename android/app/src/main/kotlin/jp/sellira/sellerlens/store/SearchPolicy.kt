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

    /** 連携済みの検索はグラフを先入れしないので、グラフの取得ごとに枠を使う。商品を見比べるだけの連続取得を避けるため、通信の前にこれだけ待つ。 */
    const val LINKED_GRAPH_FETCH_DELAY_MS = 5_000L

    /** グラフ取得の前の待ち時間。連携済みで、消費先が共有の Keepa 枠になるとき(Pro で自前キーが効くときを除く)だけ待つ。 */
    fun graphFetchDelayMs(isPro: Boolean, spApiLinkUsable: Boolean, keepaKeyUsable: Boolean): Long =
        if (spApiLinkUsable && !(isPro && keepaKeyUsable)) LINKED_GRAPH_FETCH_DELAY_MS else 0L

    /**
     * グラフの場所にグラフを出してよいか(iOS の SearchTabView.showsGraph / canRequestGraph)。
     * 端末にあるグラフは通信せずに描けるので、残量に関わらず出す。連携済みは検索が枠を使わない分、
     * グラフの取得だけが枠を使うので、端末になくて残量も無いときは通信せずに案内へ倒す。
     * 未連携は検索時にサーバーがグラフ用データを先に作っているため、残量では止めない。
     */
    fun showsGraph(
        isPro: Boolean,
        quotaExceeded: Boolean,
        hasLocalGraph: Boolean,
        spApiLinkUsable: Boolean,
        canScanToday: Boolean,
    ): Boolean = when {
        isPro -> true
        quotaExceeded -> false
        hasLocalGraph -> true
        spApiLinkUsable -> canScanToday
        else -> true
    }

    /**
     * グラフが出ないときの Pro の案内を出すか。未連携の無料利用者には出さない(スキャン自体が止まり、
     * カメラ上の枠切れの表示と内容が重なるため)。
     */
    fun showsGraphQuotaGuidance(showsGraph: Boolean, isPro: Boolean, spApiLinkUsable: Boolean): Boolean =
        !showsGraph && (isPro || spApiLinkUsable)
}
