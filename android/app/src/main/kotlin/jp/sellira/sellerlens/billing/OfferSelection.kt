package jp.sellira.sellerlens.billing

/*
 * Play Billing の SDK の型に触れない判断だけを置く(JVM の単体テストの対象)。
 * 数値は BillingClient.BillingResponseCode / Purchase.PurchaseState の値(テストで SDK の定数と一致を確かめる)。
 */

internal const val RESPONSE_OK = 0
internal const val RESPONSE_USER_CANCELED = 1
internal const val RESPONSE_ITEM_ALREADY_OWNED = 7
internal const val PURCHASE_STATE_PURCHASED = 1
internal const val PURCHASE_STATE_PENDING = 2

const val PRO_PRODUCT_ID = "jp.sellira.sellerlens.pro.monthly"

data class PhaseSnapshot(val formattedPrice: String, val priceAmountMicros: Long, val billingPeriod: String)

data class OfferSnapshot(val offerToken: String, val offerId: String?, val phases: List<PhaseSnapshot>)

data class SelectedOffer(
    val offerToken: String,
    val formattedPrice: String,
    val billingPeriodIso: String,
    val trialPeriodIso: String?,
)

/** 購入の一覧の1件(SDK の Purchase から必要な項目だけ写したもの)。purchaseToken は toString に出さない。 */
data class PurchaseSnapshot(val productIds: List<String>, val purchaseState: Int, val purchaseToken: String) {
    override fun toString(): String = "PurchaseSnapshot(state=$purchaseState, redacted)"
}

/**
 * 売る特典を選ぶ。価格のある段階を持たない特典は除く。残りのうち無料の段階を持つ最初の特典、
 * 無ければ基本プラン(offerId == null)、それも無ければ最初の特典。
 * 価格と周期は「価格のある最後の段階」から、体験の期間は「無料の最初の段階」から読む。
 */
fun selectOffer(offers: List<OfferSnapshot>): SelectedOffer? {
    val usable = offers.filter { offer -> offer.phases.any { it.priceAmountMicros > 0 } }
    val chosen = usable.firstOrNull { offer -> offer.phases.any { it.priceAmountMicros == 0L } }
        ?: usable.firstOrNull { it.offerId == null }
        ?: usable.firstOrNull()
        ?: return null
    val paid = chosen.phases.last { it.priceAmountMicros > 0 }
    val trial = chosen.phases.firstOrNull { it.priceAmountMicros == 0L }
    return SelectedOffer(chosen.offerToken, paid.formattedPrice, paid.billingPeriod, trial?.billingPeriod)
}

/** launchBillingFlow が OK 以外を返したときの結果。 */
internal fun outcomeForLaunchFailure(responseCode: Int): PurchaseOutcome = when (responseCode) {
    RESPONSE_ITEM_ALREADY_OWNED -> PurchaseOutcome.AlreadyOwned
    RESPONSE_USER_CANCELED -> PurchaseOutcome.Canceled
    else -> PurchaseOutcome.Failed
}

/** PurchasesUpdatedListener に届いた結果を、purchase() が待っていた結果に直す。 */
internal fun outcomeForPurchasesUpdated(
    responseCode: Int,
    purchases: List<PurchaseSnapshot>?,
    productId: String,
): PurchaseOutcome {
    if (responseCode != RESPONSE_OK) return outcomeForLaunchFailure(responseCode)
    val mine = purchases.orEmpty().filter { productId in it.productIds }
    mine.firstOrNull { it.purchaseState == PURCHASE_STATE_PURCHASED }
        ?.let { return PurchaseOutcome.Purchased(it.purchaseToken) }
    if (mine.any { it.purchaseState == PURCHASE_STATE_PENDING }) return PurchaseOutcome.Pending
    return PurchaseOutcome.Failed
}

/** 購入の一覧から、この商品の購入の有無を決める。 */
internal fun lookupFromPurchases(purchases: List<PurchaseSnapshot>, productId: String): PurchaseLookup {
    val mine = purchases.filter { productId in it.productIds }
    mine.firstOrNull { it.purchaseState == PURCHASE_STATE_PURCHASED }
        ?.let { return PurchaseLookup.Found(it.purchaseToken) }
    return if (mine.any { it.purchaseState == PURCHASE_STATE_PENDING }) PurchaseLookup.PendingOnly else PurchaseLookup.None
}

/** purchase() の外で届いた通知のうち、購入済みの purchaseToken。 */
internal fun purchasedTokens(purchases: List<PurchaseSnapshot>?, productId: String): List<String> =
    purchases.orEmpty()
        .filter { productId in it.productIds && it.purchaseState == PURCHASE_STATE_PURCHASED }
        .map { it.purchaseToken }
