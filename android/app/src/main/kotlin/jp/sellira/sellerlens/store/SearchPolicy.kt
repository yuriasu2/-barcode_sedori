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

    /** 前のスキャン開始からこの時間未満で次をスキャンしたら「連続スキャン」とみなす。 */
    const val RAPID_SCAN_INTERVAL_MS = 7_000L

    /** 連続スキャンのときに、グラフの取得の前に置く待ち時間。 */
    const val RAPID_SCAN_GRAPH_DELAY_MS = 7_000L

    /**
     * グラフ取得の前の待ち時間(iOS の GraphFetchPolicy と同じ規則)。
     * 連携済みの検索は間隔が短く、グラフは新しい商品1件ごとに共有の Keepa トークンを使うので、
     * 連続スキャンのときだけ、手を止めて見ている商品に絞る。待つのは、連携済み(Pro で自前キーが効くときを除く)で、
     * 前のスキャンからの間隔 [msSincePreviousScan] が [RAPID_SCAN_INTERVAL_MS] 未満のときだけ。
     * 最初のスキャン(null)と負の値は連続スキャンとみなさず、再読み込み([isRetry])は本人が求めた操作なので待たない。
     */
    fun graphFetchDelayMs(
        isPro: Boolean,
        spApiLinkUsable: Boolean,
        keepaKeyUsable: Boolean,
        msSincePreviousScan: Long?,
        isRetry: Boolean,
    ): Long {
        val usesSharedKeepa = spApiLinkUsable && !(isPro && keepaKeyUsable)
        val isRapidScan = msSincePreviousScan != null && msSincePreviousScan in 0 until RAPID_SCAN_INTERVAL_MS
        return if (usesSharedKeepa && isRapidScan && !isRetry) RAPID_SCAN_GRAPH_DELAY_MS else 0L
    }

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
