package jp.sellira.sellerlens.models

import kotlinx.serialization.Serializable

/**
 * 「仕入れ」タブの仕入れリストの1件(iOS の PurchaseListItem と同じ内容)。端末内にだけ保存する。
 * 時刻はエポックミリ秒。保存する JSON の形は iOS と合わせていない。
 */
@Serializable
data class PurchaseListItem(
    val id: String,
    val addedAt: Long,
    val asin: String,
    val title: String? = null,
    val imageUrl: String? = null,
    val scannedCode: String? = null,
    val isbn13: String? = null,
    val salesRank: Int? = null,
    val listPrice: Int? = null,
    val releaseDate: String? = null,
    val offersResult: OffersResult? = null,
    val isListed: Boolean = false,
    val listedSku: String? = null,
    val listedAt: Long? = null,
    /** 出品の POST を始めたが、結果を確認できていない SKU(届いたかもしれない)。結果がはっきりしたら消す。 */
    val unconfirmedSubmitSku: String? = null,
    val skuSequence: Int? = null,
    val skuSequenceDate: String? = null,
    val condition: ListingConditionType? = null,
    val price: Int? = null,
    val quantity: Int? = null,
    val conditionNote: String? = null,
    val sku: String? = null,
    val useFba: Boolean? = null,
    /** 危険物・電池の申告(FBA)。null は旧データで「なし」扱い。 */
    val dgHazmat: String? = null,
    val dgBatteries: String? = null,
    val purchasePrice: Int? = null,
    val shippingCost: Int? = null,
    val shippingIncome: Int? = null,
    val purchaseDate: Long? = null,
    val supplier: String? = null,
    val memo: String? = null,
    val feeInfo: FeeInfo? = null,
    val landedPrices: LandedPrices? = null,
    val plainPrices: LandedPrices? = null,
) {
    /** 表示用のコード。ISBN があればそれ、無ければスキャンしたコード。 */
    val janText: String? get() = isbn13 ?: scannedCode

    /** 保存済みの危険物・電池の申告(旧データ=null は「なし」)。 */
    val dangerousGoods: DangerousGoodsDeclaration get() = DangerousGoodsDeclaration.fromSaved(dgHazmat, dgBatteries)

    /** 仕入れ日。未保存なら追加日。 */
    val effectivePurchaseDate: Long get() = purchaseDate ?: addedAt

    /** 値(ASIN・商品名・価格・仕入れ情報)をログや例外に出さないため伏せる。 */
    override fun toString(): String = "PurchaseListItem(redacted)"

    companion object {
        /** 検索結果から作る下書き。ASIN が無い・空白だけなら null。 */
        fun draft(result: SearchResult, scannedCode: String, offers: OffersResult?, id: String, nowMs: Long): PurchaseListItem? {
            val asin = result.asin?.takeIf { it.isNotBlank() } ?: return null
            return PurchaseListItem(
                id = id,
                addedAt = nowMs,
                asin = asin,
                title = result.title,
                imageUrl = result.imageUrl,
                scannedCode = scannedCode,
                isbn13 = result.isbn13,
                salesRank = result.salesRank,
                listPrice = result.profitInputs?.listPrice,
                releaseDate = result.releaseDate,
                offersResult = offers,
                feeInfo = result.feeInfo,
                landedPrices = result.landedPrices,
                plainPrices = result.prices?.let { LandedPrices(new = it.new, used = it.used) },
            )
        }

        /** 履歴から作る下書き。手数料率・送料込み最安値は履歴に無いので入らない(出品価格の自動入力は、オファーが無ければ plainPrices を使う)。 */
        fun draft(history: ScanHistoryItem, id: String, nowMs: Long): PurchaseListItem? {
            val asin = history.asin?.takeIf { it.isNotBlank() } ?: return null
            return PurchaseListItem(
                id = id,
                addedAt = nowMs,
                asin = asin,
                title = history.title,
                imageUrl = history.imageUrl,
                scannedCode = history.scannedCode,
                isbn13 = history.isbn13,
                salesRank = history.salesRank,
                listPrice = history.listPrice,
                releaseDate = history.releaseDate,
                offersResult = history.offersResult,
                plainPrices = history.prices?.let { LandedPrices(new = it.new, used = it.used) },
            )
        }
    }
}
