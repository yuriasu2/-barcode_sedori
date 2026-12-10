package jp.sellira.sellerlens.ads

import jp.sellira.sellerlens.billing.PurchaseHost
import jp.sellira.sellerlens.models.AdSlot

/** リワード広告1回の結果。[earnedReward] は報酬の条件を満たしたか、[didPresent] は広告を画面に出せたか。 */
data class RewardedResult(val earnedReward: Boolean, val didPresent: Boolean)

/** 動画を見ると無料のスキャン枠が増える広告。枠の付与はサーバーが行い、アプリは残量が増えるのを待つだけ。 */
interface RewardedAds {
    /** 広告を出せる状態か(元栓・アプリ ID の設定)。false なら SDK には一切触れない。 */
    val isEnabled: Boolean

    /** 次の広告を裏で読み込んでおく。読み込み中・保持中・表示中なら何もしない。 */
    fun preload()

    /** 広告を出し、閉じられたときに結果を返す。出せなければ `RewardedResult(false, false)`。 */
    suspend fun show(host: PurchaseHost): RewardedResult
}

/** サーバーの広告設定(GET /api/ads)でリワードの枠を指す ID。 */
const val REWARDED_SLOT_ID = "rewarded_scan"

/** Google が公開しているリワード広告のテスト用ユニット ID。 */
const val REWARDED_TEST_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"

/**
 * 使うユニット ID。サーバーの枠が AdMob ならその値(アプリの更新なしで差し替え・停止できる)。
 * 無い・自社広告の枠のときは、デバッグならテスト用 ID、リリースなら null(実利用者にテスト広告を見せない)。
 */
fun rewardedUnitId(slots: Map<String, AdSlot>, isDebug: Boolean): String? {
    val fromServer = (slots[REWARDED_SLOT_ID] as? AdSlot.AdMob)?.slot?.unitId?.takeIf { it.isNotBlank() }
    return fromServer ?: REWARDED_TEST_UNIT_ID.takeIf { isDebug }
}
