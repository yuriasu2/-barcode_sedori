package jp.sellira.sellerlens.billing

import android.app.Activity
import kotlinx.coroutines.flow.Flow

/** Pro の商品情報。[handle] は実装が持ち回る中身(Play の商品情報)。 */
data class ProProduct(
    val formattedPrice: String,
    val billingPeriodIso: String,
    val trialPeriodIso: String?,
    internal val handle: Any? = null,
)

sealed interface ProductLoad {
    data class Loaded(val product: ProProduct) : ProductLoad

    data object NotFound : ProductLoad

    data object Failed : ProductLoad
}

sealed interface PurchaseOutcome {
    data class Purchased(val purchaseToken: String) : PurchaseOutcome {
        override fun toString(): String = "Purchased(redacted)"
    }

    data object Pending : PurchaseOutcome

    data object Canceled : PurchaseOutcome

    data object AlreadyOwned : PurchaseOutcome

    data object Failed : PurchaseOutcome
}

/** 購入画面を出す Activity を、購入の直前に取り出すための口。 */
fun interface PurchaseHost {
    fun activity(): Activity
}

/** Google Play の購入を扱う継ぎ目。実装は Task 5。 */
interface PlayBillingGateway {
    suspend fun loadProduct(): ProductLoad

    suspend fun queryPurchase(): PurchaseLookup

    suspend fun purchase(host: PurchaseHost, product: ProProduct, obfuscatedAccountId: String): PurchaseOutcome

    /** purchase() の外で届いた、購入済みの purchaseToken(承認待ちが完了したときなど)。 */
    val purchaseUpdates: Flow<String>
}
