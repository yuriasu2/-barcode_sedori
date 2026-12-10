package jp.sellira.sellerlens.fakes

import jp.sellira.sellerlens.billing.PlayBillingGateway
import jp.sellira.sellerlens.billing.ProProduct
import jp.sellira.sellerlens.billing.ProductLoad
import jp.sellira.sellerlens.billing.PurchaseHost
import jp.sellira.sellerlens.billing.PurchaseLookup
import jp.sellira.sellerlens.billing.PurchaseOutcome
import kotlinx.coroutines.flow.MutableSharedFlow

/** テスト用。各メソッドの戻り値を差し替えられ、呼ばれた回数と引数を覚える。 */
class FakeBillingGateway : PlayBillingGateway {
    var productResult: ProductLoad = ProductLoad.NotFound
    var lookupResult: PurchaseLookup = PurchaseLookup.None
    var purchaseResult: PurchaseOutcome = PurchaseOutcome.Canceled

    /** 設定すると queryPurchase がこれの完了まで止まる。 */
    var lookupGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    var loadProductCalls = 0
    var queryPurchaseCalls = 0
    val purchaseAccountIds = mutableListOf<String>()
    val updates = MutableSharedFlow<String>(extraBufferCapacity = 8)

    override suspend fun loadProduct(): ProductLoad {
        loadProductCalls++
        return productResult
    }

    override suspend fun queryPurchase(): PurchaseLookup {
        queryPurchaseCalls++
        lookupGate?.await()
        return lookupResult
    }

    override suspend fun purchase(host: PurchaseHost, product: ProProduct, obfuscatedAccountId: String): PurchaseOutcome {
        purchaseAccountIds += obfuscatedAccountId
        return purchaseResult
    }

    override val purchaseUpdates = updates
}
