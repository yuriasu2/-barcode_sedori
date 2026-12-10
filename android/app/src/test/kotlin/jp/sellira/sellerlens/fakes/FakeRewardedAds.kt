package jp.sellira.sellerlens.fakes

import jp.sellira.sellerlens.ads.RewardedAds
import jp.sellira.sellerlens.ads.RewardedResult
import jp.sellira.sellerlens.billing.PurchaseHost
import kotlinx.coroutines.CompletableDeferred

/** テスト用。show の結果を差し替えられ、[gate] で途中で止めておける。preload と show の回数を覚える。 */
class FakeRewardedAds : RewardedAds {
    override var isEnabled: Boolean = true
    var result: RewardedResult = RewardedResult(earnedReward = false, didPresent = false)

    /** 設定すると show がこれの完了まで止まる。 */
    var gate: CompletableDeferred<Unit>? = null

    /** show が始まった時点で呼ばれる(その時点の状態を確かめるため)。 */
    var onShowStarted: (() -> Unit)? = null

    var preloadCalls = 0
    var showCalls = 0

    override fun preload() {
        preloadCalls++
    }

    override suspend fun show(host: PurchaseHost): RewardedResult {
        showCalls++
        onShowStarted?.invoke()
        gate?.await()
        return result
    }
}
