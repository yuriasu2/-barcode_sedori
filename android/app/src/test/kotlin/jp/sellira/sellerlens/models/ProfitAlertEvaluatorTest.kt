package jp.sellira.sellerlens.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfitAlertEvaluatorTest {
    /** 共通の前提: 仕入れ額 1000、粗利の基準 300、対象 BOTH、順位 100000、出品者数 10・10。条件は個別に有効にする。 */
    private fun settings(
        enabled: Boolean = true,
        margin: Boolean = false,
        rank: Boolean = false,
        sellers: Boolean = false,
        listPrice: Boolean = false,
        target: ProfitAlertTarget = ProfitAlertTarget.BOTH,
        sellerNew: Int = 10,
        sellerUsed: Int = 10,
    ) = ProfitAlertSettings(
        enabled = enabled,
        marginEnabled = margin,
        marginThreshold = 300,
        purchaseCost = 1000,
        targetCondition = target,
        rankEnabled = rank,
        rankThreshold = 100_000,
        sellerCountEnabled = sellers,
        sellerCountNewThreshold = sellerNew,
        sellerCountUsedThreshold = sellerUsed,
        listPriceEnabled = listPrice,
    )

    private fun result(
        beNew: Double? = null,
        beUsed: Double? = null,
        rank: Int? = null,
        countNew: Int? = null,
        countUsed: Int? = null,
        listPrice: Int? = null,
        priceNew: Int? = null,
        priceUsed: Int? = null,
        noInputs: Boolean = false,
    ) = SearchResult(
        codeType = CodeType.JAN,
        salesRank = rank,
        prices = SearchPrices(new = priceNew, used = priceUsed),
        profitInputs = if (noInputs) {
            null
        } else {
            ProfitInputs(
                listPrice = listPrice,
                sellerCounts = ProfitInputs.ConditionCounts(new = countNew, used = countUsed),
                breakEven = ProfitInputs.ConditionBreakEven(new = beNew, used = beUsed),
            )
        },
    )

    private fun triggered(s: ProfitAlertSettings, r: SearchResult) = ProfitAlertEvaluator.evaluate(s, r).isTriggered

    @Test fun r01_disabledNeverTriggersAndHasNoMargin() {
        val all = settings(enabled = false, margin = true, rank = true, sellers = true, listPrice = true)
        val v = ProfitAlertEvaluator.evaluate(all, result(beNew = 5000.0, rank = 1, countNew = 1, countUsed = 1, listPrice = 100, priceNew = 200))
        assertFalse(v.isTriggered)
        assertNull(v.grossMargin)
    }

    @Test fun r02_noConditionsNeverTriggersButShowsMargin() {
        val v = ProfitAlertEvaluator.evaluate(settings(), result(beNew = 2000.0))
        assertFalse(v.isTriggered)
        assertEquals(1000.0, v.grossMargin!!, 0.0)
    }

    @Test fun r03_marginBoundaryTriggers() = assertTrue(triggered(settings(margin = true), result(beNew = 1300.0)))

    @Test fun r04_marginJustBelowDoesNot() = assertFalse(triggered(settings(margin = true), result(beNew = 1299.99)))

    @Test fun r05_marginUsesLargerOfNewAndUsed() = assertTrue(triggered(settings(margin = true), result(beNew = 1100.0, beUsed = 1400.0)))

    @Test fun r06_marginWithOnlyNewValue() = assertTrue(triggered(settings(margin = true), result(beNew = 1400.0, beUsed = null)))

    @Test fun r07_marginTargetNewIgnoresUsed() =
        assertFalse(triggered(settings(margin = true, target = ProfitAlertTarget.NEW), result(beNew = null, beUsed = 2000.0)))

    @Test fun r08_marginWithoutProfitInputs() {
        val v = ProfitAlertEvaluator.evaluate(settings(margin = true), result(noInputs = true))
        assertFalse(v.isTriggered)
        assertNull(v.grossMargin)
    }

    @Test fun r09_rankBoundaryTriggers() = assertTrue(triggered(settings(rank = true), result(rank = 100_000)))

    @Test fun r10_rankMissingDoesNot() = assertFalse(triggered(settings(rank = true), result(rank = null)))

    @Test fun r11_sellerCountZeroSideIsNotJudged() =
        assertTrue(triggered(settings(sellers = true, sellerNew = 10, sellerUsed = 0), result(countNew = 10, countUsed = 999)))

    @Test fun r12_sellerCountNeedsBothSides() =
        assertFalse(triggered(settings(sellers = true), result(countNew = 5, countUsed = 11)))

    @Test fun r13_sellerCountBothZeroJudgesNothing() =
        assertFalse(triggered(settings(sellers = true, sellerNew = 0, sellerUsed = 0), result(countNew = 1, countUsed = 1)))

    @Test fun r14_sellerCountMissingValueDoesNot() =
        assertFalse(triggered(settings(sellers = true, sellerNew = 10, sellerUsed = 0), result(countNew = null, countUsed = 1)))

    @Test fun r15_listPriceWithoutListPriceJudgesNothing() =
        assertFalse(triggered(settings(listPrice = true), result(listPrice = null, priceNew = 9999)))

    @Test fun r16_listPriceEqualTriggers() =
        assertTrue(triggered(settings(listPrice = true), result(listPrice = 1500, priceNew = 1500)))

    @Test fun r17_listPriceUsesLargerPrice() =
        assertTrue(triggered(settings(listPrice = true), result(listPrice = 1500, priceNew = 1400, priceUsed = 1600)))

    @Test fun r18_listPriceNotCountedWhenMissingSoMarginDecides() =
        assertTrue(triggered(settings(margin = true, listPrice = true), result(beNew = 1300.0, listPrice = null)))

    @Test fun r19_allEnabledConditionsMustHold() =
        assertFalse(triggered(settings(margin = true, rank = true), result(beNew = 1300.0, rank = null)))

    @Test fun r20_listPriceUsesPricesNotBreakEven() =
        assertFalse(triggered(settings(listPrice = true), result(listPrice = 1500, priceNew = 1000, beNew = 5000.0)))

    @Test fun r21_sellerCountBelowOneIsNotJudged() =
        assertTrue(triggered(settings(sellers = true, sellerNew = -1, sellerUsed = 10), result(countNew = 0, countUsed = 5)))

    @Test fun inputSanitize() {
        assertEquals("123", ProfitAlertInput.sanitize("1a2,3"))
        assertEquals("123456789", ProfitAlertInput.sanitize("12345678901"))
        assertEquals("", ProfitAlertInput.sanitize(""))
    }

    @Test fun inputCommit() {
        assertEquals(300, ProfitAlertInput.commit("", 300))
        assertEquals(0, ProfitAlertInput.commit("0", 300))
        assertEquals(50, ProfitAlertInput.commit("050", 1))
    }

    @Test fun unknownTargetWireIsBoth() {
        assertEquals(ProfitAlertTarget.BOTH, ProfitAlertTarget.fromWire("x"))
        assertEquals(ProfitAlertTarget.USED, ProfitAlertTarget.fromWire("used"))
    }
}
