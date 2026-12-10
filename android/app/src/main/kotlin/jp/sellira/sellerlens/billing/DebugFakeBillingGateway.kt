package jp.sellira.sellerlens.billing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

enum class FakeBillingMode {
    TRIAL, NO_TRIAL, UNAVAILABLE, PENDING, CANCEL;

    companion object {
        /** 起動 extra `debugFakeBilling` の値。`off` と不明な値は null。 */
        fun fromExtra(value: String?): FakeBillingMode? = when (value) {
            "trial" -> TRIAL
            "notrial" -> NO_TRIAL
            "unavailable" -> UNAVAILABLE
            "pending" -> PENDING
            "cancel" -> CANCEL
            else -> null
        }

        /** 保存してある名前(`TRIAL` など)。 */
        fun fromStored(value: String?): FakeBillingMode? = entries.firstOrNull { it.name == value }
    }
}

/**
 * 偽サーバー相手の画面確認用の偽の課金。`BuildConfig.DEBUG` のときだけ作られる。
 * 「購入あり」はプロセスのメモリにだけ持つ。表示の価格は偽物で、本物の価格の埋め込みではない。
 */
class DebugFakeBillingGateway(private val mode: FakeBillingMode) : PlayBillingGateway {
    @Volatile
    private var owned = false

    override suspend fun loadProduct(): ProductLoad = when (mode) {
        FakeBillingMode.UNAVAILABLE -> ProductLoad.Failed
        FakeBillingMode.NO_TRIAL -> ProductLoad.Loaded(ProProduct(FAKE_PRICE, "P1M", null))
        else -> ProductLoad.Loaded(ProProduct(FAKE_PRICE, "P1M", "P1W"))
    }

    override suspend fun queryPurchase(): PurchaseLookup = when (mode) {
        FakeBillingMode.UNAVAILABLE -> PurchaseLookup.Unavailable
        FakeBillingMode.PENDING -> PurchaseLookup.PendingOnly
        FakeBillingMode.CANCEL -> PurchaseLookup.None
        FakeBillingMode.TRIAL, FakeBillingMode.NO_TRIAL ->
            if (owned) PurchaseLookup.Found(FAKE_TOKEN) else PurchaseLookup.None
    }

    override suspend fun purchase(host: PurchaseHost, product: ProProduct, obfuscatedAccountId: String): PurchaseOutcome =
        when (mode) {
            FakeBillingMode.UNAVAILABLE -> PurchaseOutcome.Failed
            FakeBillingMode.PENDING -> PurchaseOutcome.Pending
            FakeBillingMode.CANCEL -> PurchaseOutcome.Canceled
            FakeBillingMode.TRIAL, FakeBillingMode.NO_TRIAL -> {
                owned = true
                PurchaseOutcome.Purchased(FAKE_TOKEN)
            }
        }

    override val purchaseUpdates: Flow<String> = emptyFlow()

    private companion object {
        const val FAKE_PRICE = "¥1,980"
        const val FAKE_TOKEN = "fake-token-1"
    }
}
