package jp.sellira.sellerlens.models

import kotlinx.serialization.SerialName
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

/** 出品フォームのコンディション(Listings Items API の condition_type 値)。新品+中古4種。 */
@Serializable
enum class ListingConditionType(val wire: String, val displayName: String, val offerConditionCode: String) {
    @SerialName("new_new") NEW_NEW("new_new", "新品", "new"),
    @SerialName("used_like_new") USED_LIKE_NEW("used_like_new", "ほぼ新品", "like_new"),
    @SerialName("used_very_good") USED_VERY_GOOD("used_very_good", "非常に良い", "very_good"),
    @SerialName("used_good") USED_GOOD("used_good", "良い", "good"),
    @SerialName("used_acceptable") USED_ACCEPTABLE("used_acceptable", "可", "acceptable");

    /** 新品コンディションか(初期価格・出品者数の参照バケットの切替に使う)。 */
    val isNew: Boolean get() = this == NEW_NEW

    companion object {
        fun fromWire(wire: String?): ListingConditionType? = entries.firstOrNull { it.wire == wire }
    }
}

/** GET /api/listings/restrictions のレスポンス。 */
@Serializable
data class ListingRestrictionsResult(
    val restricted: Boolean,
    val message: String? = null,
    /** Seller Central の解除申請ページ URL(制限ありでリンクが取れた場合のみ)。 */
    val approvalUrl: String? = null,
)

/** POST /api/listings のリクエストボディ。値(ASIN・SKU・価格)をログに出さないため toString は伏せる。 */
@Serializable
data class ListingSubmissionRequest(
    val asin: String,
    val sku: String,
    val conditionType: String,
    val price: Int,
    val quantity: Int,
    val conditionNote: String,
    /** "DEFAULT"(自己発送)| "AMAZON_JP"(FBA)。 */
    val fulfillmentChannel: String,
    /** 危険物・電池の申告。FBA のときだけ入れる(自己発送は null で、JSON のキーごと省略される)。 */
    val dangerousGoods: DangerousGoodsDeclaration? = null,
) {
    override fun toString(): String = "ListingSubmissionRequest(redacted)"
}

/** GET /api/listings/dangerous-goods のレスポンス(カタログ上の電池・危険物の情報)。 */
@Serializable
data class DangerousGoodsInfo(
    val batteriesRequired: Boolean? = null,
    val hazmat: String? = null,
    val productType: String? = null,
    val caution: Boolean = false,
)

/**
 * 危険物・電池の申告値。サーバーへは hazmat が "none"/"applicable"、batteries が "none"/"required" で送る。
 * 「あり」側はアプリから FBA 出品できない(サーバーも 422 で拒否する)。
 */
@Serializable
data class DangerousGoodsDeclaration(val hazmat: String, val batteries: String) {
    /** 電池・危険物のどちらかがありか(ありならアプリから FBA 出品できない)。 */
    val hasDangerousGoods: Boolean get() = hazmat == "applicable" || batteries == "required"

    companion object {
        const val UNSUPPORTED_MESSAGE = "電池・危険物を含む商品はアプリからFBA出品できません。セラーセントラルから出品してください。"
        const val CAUTION_MESSAGE = "電池・危険物に該当しないか確認してください"

        /** 既定(危険物に該当しない・電池なし)。 */
        val NONE = DangerousGoodsDeclaration("none", "none")

        /** 保存済みの選択値から作る。null(旧データ)や知らない値は「なし」。 */
        fun fromSaved(hazmat: String?, batteries: String?) = DangerousGoodsDeclaration(
            hazmat = if (hazmat == "applicable") "applicable" else "none",
            batteries = if (batteries == "required") "required" else "none",
        )

        /** カタログ情報から既定の選択を決める。ありと分かる項目だけ「あり」、不明・取得失敗(null)は「なし」。 */
        fun defaults(info: DangerousGoodsInfo?) = DangerousGoodsDeclaration(
            hazmat = if (info?.hazmat == "applicable") "applicable" else "none",
            batteries = if (info?.batteriesRequired == true) "required" else "none",
        )

        /** 注意の1行を出すか。取得に失敗したとき(null)は出す。 */
        fun shouldShowCaution(info: DangerousGoodsInfo?): Boolean = info?.caution ?: true
    }
}

@Serializable
data class ListingIssue(
    val code: String? = null,
    val message: String? = null,
    val severity: String? = null,
    val attributeNames: List<String>? = null,
)

/** POST /api/listings のレスポンス(putListingsItem の応答の透過)。 */
@Serializable
data class ListingSubmissionResult(
    val status: String? = null,
    val submissionId: String? = null,
    val issues: List<ListingIssue>? = null,
) {
    /** 受理されたか(非同期反映のため「受理」であって「完了」ではない)。 */
    val isAccepted: Boolean get() = status?.uppercase() == "ACCEPTED"

    /** 受理されなかったときにそのまま出す issues の本文。 */
    val issuesText: String
        get() {
            val messages = (issues ?: emptyList()).mapNotNull { it.message }
            return if (messages.isEmpty()) "出品が受理されませんでした(status: ${status ?: "不明"})" else messages.joinToString("\n")
        }
}

@Serializable
data class FeeLine(val type: String, val label: String, val amount: Int)

/** GET /api/fees-estimate のレスポンス。金額はすべて整数円。 */
@Serializable
data class FeesEstimateResult(
    val total: Int,
    val breakdown: List<FeeLine> = emptyList(),
)

/** 出品まわりの純粋な計算(iOS の ListingModels と同じ)。 */
object ListingMath {
    data class FeeEstimate(val referral: Int, val closing: Int, val tax: Int) {
        val total: Int get() = referral + closing + tax
    }

    /** 新品なら新品バケット、中古4種なら中古バケット全体の最安 landed。 */
    fun bucketLowestPrice(offers: OffersResult?, condition: ListingConditionType): Int? {
        val bucket = (if (condition.isNew) offers?.new else offers?.used) ?: emptyList()
        return bucket.mapNotNull { it.landed }.minOrNull()
    }

    /** Keepa 経路のフォールバック最安値。送料込み(landed)を優先し、無ければ plain。 */
    fun fallbackLowestPrice(landed: LandedPrices?, plain: LandedPrices?, condition: ListingConditionType): Int? {
        val landedValue = if (condition.isNew) landed?.new else landed?.used
        if (landedValue != null) return landedValue
        return if (condition.isNew) plain?.new else plain?.used
    }

    /**
     * 出品価格の自動入力額。最安値が取れなければ null。引くのは設定オンかつ送料 > 0 のときだけ(下限 1 円)。
     * 中古コンディションで中古の価格がどこにも無いときは、同じ順で新品の最安値を目安に使う
     * (中古は新品より高く売れないので上限の目安になる)。新品コンディションでは中古へ落とさない。
     * 新品へ落ちたときも配送料の差し引きと下限は同じ。コンディション自体は変えない。
     */
    fun autoFillListingPrice(
        offers: OffersResult?,
        condition: ListingConditionType,
        shippingIncome: Int,
        subtractShipping: Boolean,
        landed: LandedPrices?,
        plain: LandedPrices?,
    ): Int? {
        fun lowestPrice(target: ListingConditionType): Int? =
            bucketLowestPrice(offers, target) ?: fallbackLowestPrice(landed, plain, target)
        val lowest = lowestPrice(condition)
            ?: (if (condition.isNew) null else lowestPrice(ListingConditionType.NEW_NEW))
            ?: return null
        if (!subtractShipping || shippingIncome <= 0) return lowest
        return maxOf(1, lowest - shippingIncome)
    }

    private const val DEFAULT_RATE = 15.0

    /** 手数料の概算(販売手数料 + 成約料 + 消費税)。円単位で四捨五入。 */
    fun estimateFees(price: Int, shipping: Int, feeInfo: FeeInfo?): FeeEstimate {
        val rate = feeInfo?.referralFeePercent ?: DEFAULT_RATE
        val referral = Math.round((price + shipping).toDouble() * rate / 100).toInt()
        val closing = if (feeInfo?.hasClosingFee == false) 0 else 80
        val tax = Math.round((referral + closing).toDouble() * 0.10).toInt()
        return FeeEstimate(referral, closing, tax)
    }

    /** 概算の内訳行。成約料が 0 円の行は出さない。 */
    fun estimateBreakdown(estimate: FeeEstimate, feeInfo: FeeInfo?): List<FeeLine> {
        val percent = feeInfo?.referralFeePercent
        val referralLabel = if (percent == null) "販売手数料" else "販売手数料(${formatRate(percent)}%)"
        return buildList {
            add(FeeLine("referral", referralLabel, estimate.referral))
            if (estimate.closing != 0) add(FeeLine("closing", "カテゴリ成約料", estimate.closing))
            add(FeeLine("tax", "消費税", estimate.tax))
        }
    }

    private fun formatRate(rate: Double): String =
        if (rate == Math.floor(rate) && !rate.isInfinite()) rate.toLong().toString() else rate.toString()

    /**
     * 粗利益 = (出品価格 + 配送料 - 仕入れ価格 - 手数料 - 発送費用) × 数量。
     * 価格・仕入れ価格・手数料のどれかが null、または結果が Int に収まらないとき null。配送料・発送費用の null は 0。
     */
    fun grossProfit(
        price: Int?,
        shippingIncome: Int?,
        purchasePrice: Int?,
        feeTotal: Int?,
        shippingCost: Int?,
        quantity: Int,
    ): Int? {
        if (price == null || purchasePrice == null || feeTotal == null) return null
        val perItem = price.toLong() + (shippingIncome ?: 0) - purchasePrice - feeTotal - (shippingCost ?: 0)
        val total = perItem * quantity
        return if (total in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) total.toInt() else null
    }
}
