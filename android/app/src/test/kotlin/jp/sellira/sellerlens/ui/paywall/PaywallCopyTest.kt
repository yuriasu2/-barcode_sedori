package jp.sellira.sellerlens.ui.paywall

import jp.sellira.sellerlens.billing.BillingMessages
import jp.sellira.sellerlens.billing.ProProduct
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PaywallCopyTest {
    private val p = ProProduct("¥1,980", "P1M", "P1W")
    private val q = ProProduct("¥1,980", "P1M", null)

    @Test
    fun benefitsUseServerLimit() {
        val b = PaywallCopy.benefits(5)
        assertEquals(8, b.size)
        assertEquals("スキャン・検索が無制限(無料は1日5回まで)", b[0])
        assertEquals("広告なし", b[6])
    }

    @Test
    fun buttonTitle() {
        assertEquals("Proを始める　¥1,980 / 月", PaywallCopy.purchaseButtonTitle(p))
        assertEquals("Proを始める", PaywallCopy.purchaseButtonTitle(null))
        assertEquals("Proを始める　¥1,980", PaywallCopy.purchaseButtonTitle(ProProduct("¥1,980", "P3M", null)))
    }

    @Test
    fun periodUnits() {
        assertEquals("月", PaywallCopy.periodUnit("P1M"))
        assertEquals("年", PaywallCopy.periodUnit("P1Y"))
        assertEquals("週", PaywallCopy.periodUnit("P1W"))
        assertNull(PaywallCopy.periodUnit("P3M"))
        assertEquals("¥1,980 / 月", PaywallCopy.priceText(p))
    }

    @Test
    fun trialTexts() {
        assertEquals("7日間無料でご利用できます。", PaywallCopy.trialLine(p))
        assertEquals(
            "7日間の無料体験中はいつでもキャンセルでき、料金は発生しません。無料体験が終わると ¥1,980 / 月 が自動で請求されます。",
            PaywallCopy.trialNote(p),
        )
        assertNull(PaywallCopy.trialLine(q))
        assertNull(PaywallCopy.trialNote(q))
        assertNull(PaywallCopy.trialLine(null))
    }

    @Test
    fun renewalNotes() {
        assertEquals(
            "サブスクリプションは、解約するまで ¥1,980 / 月 で自動的に更新されます。解約は Google Play の「お支払いと定期購入」→「定期購入」からいつでも行えます。",
            PaywallCopy.renewalNote(p),
        )
        assertEquals(
            "サブスクリプションは、解約するまで自動的に更新されます。解約は Google Play の「お支払いと定期購入」→「定期購入」からいつでも行えます。",
            PaywallCopy.renewalNote(null),
        )
    }

    @Test
    fun noAppleWords() {
        val all = PaywallCopy.benefits(5) + listOf(
            PaywallCopy.purchaseButtonTitle(p), PaywallCopy.purchaseButtonTitle(null),
            PaywallCopy.trialLine(p), PaywallCopy.trialNote(p), PaywallCopy.renewalNote(p), PaywallCopy.renewalNote(null),
            BillingMessages.PENDING_SYNC, BillingMessages.PENDING_NOTE, BillingMessages.PURCHASE_FAILED,
            BillingMessages.PURCHASE_AWAITING, BillingMessages.RESTORE_FAILED, BillingMessages.RESTORED,
            BillingMessages.RESTORE_NOT_ACTIVE, BillingMessages.RESTORE_NOT_FOUND,
        ).filterNotNull()
        for (s in all) for (w in listOf("App Store", "Apple", "StoreKit", "iPhone")) assertFalse("$w in $s", s.contains(w))
    }
}
