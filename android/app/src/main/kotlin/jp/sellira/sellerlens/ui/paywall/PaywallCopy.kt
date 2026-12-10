package jp.sellira.sellerlens.ui.paywall

import jp.sellira.sellerlens.billing.ProProduct
import jp.sellira.sellerlens.billing.trialPeriodText

/** ペイウォールの文言のうち、商品情報や設定値で変わるもの。価格・体験の期間は商品情報から組み立てる。 */
object PaywallCopy {
    private const val CANCEL_GUIDE = "解約は Google Play の「お支払いと定期購入」→「定期購入」からいつでも行えます。"

    fun benefits(baseDailyUnits: Int): List<String> = listOf(
        "スキャン・検索が無制限(無料は1日${baseDailyUnits}回まで)",
        "OCR(ISBN/JAN文字認識)スキャンが無制限",
        "Keepa価格推移グラフが無制限",
        "オファー一覧(送料込・最安順)をフル表示",
        "Amazon出品制限警告の表示(Amazon連携時)",
        "アプリから出品登録(Amazon連携時)",
        "広告なし",
        "仕入れリスト・利益アラートが使い放題",
    )

    fun periodUnit(billingPeriodIso: String): String? = when (billingPeriodIso) {
        "P1M" -> "月"
        "P1Y" -> "年"
        "P1W" -> "週"
        else -> null
    }

    fun priceText(product: ProProduct): String {
        val unit = periodUnit(product.billingPeriodIso) ?: return product.formattedPrice
        return "${product.formattedPrice} / $unit"
    }

    fun purchaseButtonTitle(product: ProProduct?): String =
        if (product == null) "Proを始める" else "Proを始める　${priceText(product)}"

    fun trialLine(product: ProProduct?): String? =
        trialPeriodText(product?.trialPeriodIso)?.let { "${it}無料でご利用できます。" }

    fun trialNote(product: ProProduct?): String? {
        val period = trialPeriodText(product?.trialPeriodIso) ?: return null
        return "${period}の無料体験中はいつでもキャンセルでき、料金は発生しません。" +
            "無料体験が終わると ${priceText(product!!)} が自動で請求されます。"
    }

    fun renewalNote(product: ProProduct?): String =
        if (product == null) {
            "サブスクリプションは、解約するまで自動的に更新されます。$CANCEL_GUIDE"
        } else {
            "サブスクリプションは、解約するまで ${priceText(product)} で自動的に更新されます。$CANCEL_GUIDE"
        }
}
