package jp.sellira.sellerlens.billing

import android.content.Context
import com.android.billingclient.api.BillingClient as PlayClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/**
 * Google Play Billing(9.2.1)の実装。JVM の単体テストの対象外(判断は [OfferSelection.kt] の純粋な関数に切り出してある)。
 * メソッドは例外を外へ投げない(接続失敗・SDK の例外は Failed / Unavailable)。
 * acknowledgePurchase / consume は呼ばない(サーバーが行う)。purchaseToken はログに出さない。
 */
class GooglePlayBillingGateway(
    context: Context,
    private val productId: String = PRO_PRODUCT_ID,
) : PlayBillingGateway {
    /** [ProProduct.handle] に入れる、Play の商品情報と選んだ特典の組。 */
    private class Handle(val details: ProductDetails, val offerToken: String)

    /** purchase() が結果を待っているあいだだけ入る。 */
    private val waiter = AtomicReference<CompletableDeferred<PurchaseOutcome>?>(null)

    // 送り側が止まらない(trySend)。Play のコールバックの中で待たないため。
    private val updates = Channel<String>(capacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override val purchaseUpdates: Flow<String> = updates.receiveAsFlow()

    private val listener = PurchasesUpdatedListener { result, purchases ->
        try {
            val snapshots = purchases?.map { it.toSnapshot() }
            val pending = waiter.getAndSet(null)
            if (pending != null) {
                pending.complete(outcomeForPurchasesUpdated(result.responseCode, snapshots, productId))
            } else if (result.responseCode == PlayClient.BillingResponseCode.OK) {
                purchasedTokens(snapshots, productId).forEach { updates.trySend(it) }
            }
        } catch (e: Exception) {
            waiter.getAndSet(null)?.complete(PurchaseOutcome.Failed)
        }
    }

    // 1つだけ作って使い回す。自動再接続が有効なので、切断のコールバックから startConnection は呼ばない。
    private val client: PlayClient by lazy {
        PlayClient.newBuilder(context.applicationContext)
            .setListener(listener)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build()
    }

    private val connectLock = Mutex()

    override suspend fun loadProduct(): ProductLoad = try {
        if (!ensureConnected()) {
            ProductLoad.Failed
        } else {
            val params = QueryProductDetailsParams.newBuilder()
                .setProductList(
                    listOf(
                        QueryProductDetailsParams.Product.newBuilder()
                            .setProductId(productId)
                            .setProductType(PlayClient.ProductType.SUBS)
                            .build(),
                    ),
                )
                .build()
            val result = client.queryProductDetails(params)
            if (result.billingResult.responseCode != PlayClient.BillingResponseCode.OK) {
                ProductLoad.Failed
            } else {
                val details = result.productDetailsList.orEmpty().firstOrNull()
                val offers = details?.subscriptionOfferDetails.orEmpty()
                val selected = selectOffer(
                    offers.map { offer ->
                        OfferSnapshot(
                            offerToken = offer.offerToken,
                            offerId = offer.offerId,
                            phases = offer.pricingPhases.pricingPhaseList.map {
                                PhaseSnapshot(it.formattedPrice, it.priceAmountMicros, it.billingPeriod)
                            },
                        )
                    },
                )
                if (details == null || selected == null) {
                    ProductLoad.NotFound
                } else {
                    ProductLoad.Loaded(
                        ProProduct(
                            formattedPrice = selected.formattedPrice,
                            billingPeriodIso = selected.billingPeriodIso,
                            trialPeriodIso = selected.trialPeriodIso,
                            handle = Handle(details, selected.offerToken),
                        ),
                    )
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ProductLoad.Failed
    }

    override suspend fun queryPurchase(): PurchaseLookup = try {
        if (!ensureConnected()) {
            PurchaseLookup.Unavailable
        } else {
            val result = client.queryPurchasesAsync(
                QueryPurchasesParams.newBuilder().setProductType(PlayClient.ProductType.SUBS).build(),
            )
            if (result.billingResult.responseCode != PlayClient.BillingResponseCode.OK) {
                PurchaseLookup.Unavailable
            } else {
                lookupFromPurchases(result.purchasesList.map { it.toSnapshot() }, productId)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        PurchaseLookup.Unavailable
    }

    override suspend fun purchase(host: PurchaseHost, product: ProProduct, obfuscatedAccountId: String): PurchaseOutcome {
        val handle = product.handle as? Handle ?: return PurchaseOutcome.Failed
        val deferred = CompletableDeferred<PurchaseOutcome>()
        if (!waiter.compareAndSet(null, deferred)) return PurchaseOutcome.Failed
        try {
            if (!ensureConnected()) return PurchaseOutcome.Failed
            val flowParams = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(
                    listOf(
                        BillingFlowParams.ProductDetailsParams.newBuilder()
                            .setProductDetails(handle.details)
                            .setOfferToken(handle.offerToken)
                            .build(),
                    ),
                )
                .setObfuscatedAccountId(obfuscatedAccountId)
                .build()
            val launch = withContext(Dispatchers.Main) { client.launchBillingFlow(host.activity(), flowParams) }
            if (launch.responseCode != PlayClient.BillingResponseCode.OK) {
                return outcomeForLaunchFailure(launch.responseCode)
            }
            return deferred.await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return PurchaseOutcome.Failed
        } finally {
            waiter.compareAndSet(deferred, null)
        }
    }

    /**
     * 接続済みなら true。未接続なら接続して結果を待つ(同時に複数回は接続しない)。
     * Play がコールバックを返さなくても [CONNECT_TIMEOUT_MS] で打ち切り、false(接続できなかった)にする。
     * 時間切れ・取り消しの後に遅れて届いたコールバックは、`cont.isActive` を見て捨てる(二重に再開しない)。
     */
    private suspend fun ensureConnected(): Boolean = connectLock.withLock {
        if (client.isReady) return@withLock true
        withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                client.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(result: BillingResult) {
                        if (cont.isActive) cont.resume(result.responseCode == PlayClient.BillingResponseCode.OK)
                    }

                    override fun onBillingServiceDisconnected() {
                        // 自動再接続に任せる。ここから startConnection は呼ばない。
                    }
                })
            }
        } ?: false
    }

    private fun Purchase.toSnapshot(): PurchaseSnapshot =
        PurchaseSnapshot(productIds = productsList.map { it.productId }, purchaseState = purchaseState, purchaseToken = purchaseToken)

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000L
    }
}
