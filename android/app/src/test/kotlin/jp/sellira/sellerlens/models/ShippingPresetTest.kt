package jp.sellira.sellerlens.models

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull

class ShippingPresetTest {
    private val presets = listOf(ShippingPreset("a", "ゆうパケット", 230), ShippingPreset("b", "宅急便", 800))

    @Test fun selectedAmount() {
        assertEquals(800, ShippingPresetList(presets, "b").selectedAmount)
        assertEquals(0, ShippingPresetList(presets, null).selectedAmount)
        assertEquals(0, ShippingPresetList(presets, "zzz").selectedAmount)
    }

    @Test fun validateName() {
        val blank = ShippingPresetInput.validate("   ", "100", listOf("x"))
        assertEquals("名前が入力されていません", blank.name)
        assertNull(blank.amount)
        assertEquals("同じ名前が既に登録されています", ShippingPresetInput.validate(" x ", "100", listOf("x")).name)
        // 空名前のときは重複を調べない
        assertEquals("名前が入力されていません", ShippingPresetInput.validate("", "1", listOf("")).name)
    }

    @Test fun validateAmount() {
        for (bad in listOf("", "abc", "1.5", "-5")) {
            assertEquals(bad, "金額が入力されていません", ShippingPresetInput.validate("n", bad, emptyList()).amount)
        }
        assertNull(ShippingPresetInput.validate("n", "0", emptyList()).amount)
        val both = ShippingPresetInput.validate("", "x", emptyList())
        assertNotNull(both.name); assertNotNull(both.amount)
        val ok = ShippingPresetInput.validate("n", "300", emptyList())
        assertNull(ok.name); assertNull(ok.amount)
    }
}
