package jp.sellira.sellerlens.models

import kotlinx.serialization.Serializable

/** Keepa 経路の /api/search が返す手数料情報(カテゴリ紹介料率と成約料の有無)。旧サーバーでは null。 */
@Serializable
data class FeeInfo(
    /** カテゴリの販売手数料率(%)。取得できなければ null。 */
    val referralFeePercent: Double? = null,
    /** 成約料の有無。true=メディア系、false=非メディア、null=不明。 */
    val hasClosingFee: Boolean? = null,
)

/** 新品/中古の最安値ペア(送料込み)。 */
@Serializable
data class LandedPrices(
    val new: Int? = null,
    val used: Int? = null,
)
