package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.ShippingPreset
import jp.sellira.sellerlens.models.SkuComponent
import jp.sellira.sellerlens.models.SkuGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListingSettingsStoreTest {
    private val prefs = InMemoryKeyValueStore()
    private var counter = 0
    private fun store() = ListingSettingsStore(prefs) { "id-${counter++}" }

    @Test fun defaults() {
        val s = store()
        assertEquals("新品・未使用品です。丁寧に梱包してお届けします。", s.template(ListingConditionType.NEW_NEW))
        assertEquals(
            "使用感がほとんど無い美品です。目立った傷・汚れはありません。丁寧に梱包してお届けします。",
            s.template(ListingConditionType.USED_LIKE_NEW),
        )
        assertEquals(
            "使用感は少なく良好な状態です。目立つ傷・汚れはありません。丁寧に梱包してお届けします。",
            s.template(ListingConditionType.USED_VERY_GOOD),
        )
        assertEquals(
            "通常の使用感がありますが、問題なくお使いいただけます。検品のうえ丁寧に梱包してお届けします。",
            s.template(ListingConditionType.USED_GOOD),
        )
        assertEquals(
            "使用感・傷みがありますが、使用には支障ありません。状態をご了承のうえご購入ください。",
            s.template(ListingConditionType.USED_ACCEPTABLE),
        )
        assertEquals(ListingConditionType.entries.toSet(), s.templates.value.keys)
        assertEquals(SkuGenerator.DEFAULT_FORMAT, s.skuFormat.value)
        assertTrue(s.preventDuplicateSku.value)
        assertFalse(s.useFbaDefault.value)
        assertFalse(s.subtractShippingFromLowest.value)
        for (kind in ShippingKind.entries) {
            assertEquals(emptyList<ShippingPreset>(), s.presets(kind).value.presets)
            assertNull(s.presets(kind).value.selectedId)
            assertEquals(0, s.presets(kind).value.selectedAmount)
        }
        assertEquals(emptyList<String>(), s.suppliers.value)
        assertNull(s.lastCondition.value)
        assertNull(s.lastSupplier)
        assertNull(s.lastPurchasePrice)
    }

    @Test fun keysMatchIos() {
        val s = store()
        s.setTemplate(ListingConditionType.NEW_NEW, "a")
        s.setTemplate(ListingConditionType.USED_LIKE_NEW, "b")
        s.setTemplate(ListingConditionType.USED_VERY_GOOD, "c")
        s.setTemplate(ListingConditionType.USED_GOOD, "d")
        s.setTemplate(ListingConditionType.USED_ACCEPTABLE, "e")
        assertEquals("a", prefs.getString("settings.listing.template.new"))
        assertEquals("b", prefs.getString("settings.listing.template.likeNew"))
        assertEquals("c", prefs.getString("settings.listing.template.veryGood"))
        assertEquals("d", prefs.getString("settings.listing.template.good"))
        assertEquals("e", prefs.getString("settings.listing.template.acceptable"))
        s.setSkuFormat(listOf(SkuComponent.Day))
        s.setPreventDuplicateSku(false)
        s.setLastCondition(ListingConditionType.USED_GOOD)
        s.setUseFbaDefault(true)
        s.setSubtractShippingFromLowest(true)
        s.addSupplier("A店")
        s.setLastSupplier("A店")
        s.setLastPurchasePrice(300)
        assertNotNull(prefs.getString("settings.listing.skuFormat"))
        assertEquals(false, prefs.getBoolean("settings.preventDuplicateSku"))
        assertEquals("used_good", prefs.getString("settings.listing.lastCondition"))
        assertEquals(true, prefs.getBoolean("purchase.useFbaDefault"))
        assertEquals(true, prefs.getBoolean("purchase.subtractShippingFromLowest"))
        assertNotNull(prefs.getString("purchase.suppliers"))
        assertEquals("A店", prefs.getString("purchase.lastSupplier"))
        assertEquals(300, prefs.getInt("purchase.lastPurchasePrice"))
        s.addPreset(ShippingKind.INCOME, "x", "1")
        s.addPreset(ShippingKind.COST, "y", "2")
        assertNotNull(prefs.getString("purchase.shippingIncomePresets"))
        assertNotNull(prefs.getString("purchase.shippingIncomeSelectedId"))
        assertNotNull(prefs.getString("purchase.shippingCostPresets"))
        assertNotNull(prefs.getString("purchase.shippingCostSelectedId"))
    }

    @Test fun everythingSurvivesRecreate() {
        val s = store()
        for (c in ListingConditionType.entries) s.setTemplate(c, "T-${c.wire}")
        s.setSkuFormat(listOf(SkuComponent.Text("Z-"), SkuComponent.Year2, SkuComponent.ProductCode, SkuComponent.Quantity))
        s.setPreventDuplicateSku(false)
        s.setLastCondition(ListingConditionType.USED_ACCEPTABLE)
        s.setUseFbaDefault(true)
        s.setSubtractShippingFromLowest(true)
        s.addPreset(ShippingKind.INCOME, "ゆうパケット", "180")
        s.addPreset(ShippingKind.INCOME, "宅配", "700")
        s.addPreset(ShippingKind.COST, "ネコポス", "210")
        s.addSupplier("A店")
        s.addSupplier("B店")
        s.setLastSupplier("B店")
        s.setLastPurchasePrice(0)

        val r = store()
        for (c in ListingConditionType.entries) assertEquals("T-${c.wire}", r.template(c))
        assertEquals(listOf(SkuComponent.Text("Z-"), SkuComponent.Year2, SkuComponent.ProductCode, SkuComponent.Quantity), r.skuFormat.value)
        assertFalse(r.preventDuplicateSku.value)
        assertEquals(ListingConditionType.USED_ACCEPTABLE, r.lastCondition.value)
        assertTrue(r.useFbaDefault.value)
        assertTrue(r.subtractShippingFromLowest.value)
        assertEquals(listOf("ゆうパケット", "宅配"), r.presets(ShippingKind.INCOME).value.presets.map { it.name })
        assertEquals(180, r.presets(ShippingKind.INCOME).value.selectedAmount)
        assertEquals(listOf("ネコポス"), r.presets(ShippingKind.COST).value.presets.map { it.name })
        assertEquals(210, r.presets(ShippingKind.COST).value.selectedAmount)
        assertEquals(listOf("A店", "B店"), r.suppliers.value)
        assertEquals("B店", r.lastSupplier)
        assertEquals(0, r.lastPurchasePrice)
    }

    @Test fun addPresetValidatesAndSelectsFirstOnly() {
        val s = store()
        val bad = s.addPreset(ShippingKind.INCOME, "  ", "abc")
        assertNotNull(bad.name)
        assertNotNull(bad.amount)
        assertTrue(s.presets(ShippingKind.INCOME).value.presets.isEmpty())

        val ok = s.addPreset(ShippingKind.INCOME, " 宅配 ", "700")
        assertNull(ok.name)
        assertNull(ok.amount)
        val first = s.presets(ShippingKind.INCOME).value
        assertEquals(listOf("宅配"), first.presets.map { it.name })
        assertEquals(first.presets[0].id, first.selectedId)
        assertEquals(700, first.selectedAmount)

        val dup = s.addPreset(ShippingKind.INCOME, "宅配", "1")
        assertNotNull(dup.name)
        assertEquals(1, s.presets(ShippingKind.INCOME).value.presets.size)

        s.addPreset(ShippingKind.INCOME, "メール便", "0")
        val two = s.presets(ShippingKind.INCOME).value
        assertEquals(2, two.presets.size)
        assertEquals(first.presets[0].id, two.selectedId)
        assertEquals(700, two.selectedAmount)

        // 種類ごとに別。同じ名前を両方に足せる。
        assertNull(s.addPreset(ShippingKind.COST, "宅配", "500").name)
        assertEquals(500, s.presets(ShippingKind.COST).value.selectedAmount)
        assertEquals(700, s.presets(ShippingKind.INCOME).value.selectedAmount)
    }

    @Test fun removePresetResetsSelectionButNeverPicksAnother() {
        val s = store()
        s.addPreset(ShippingKind.COST, "a", "100")
        s.addPreset(ShippingKind.COST, "b", "200")
        val (a, b) = s.presets(ShippingKind.COST).value.presets
        s.removePreset(ShippingKind.COST, b.id)
        assertEquals(a.id, s.presets(ShippingKind.COST).value.selectedId)
        s.addPreset(ShippingKind.COST, "c", "300")
        s.removePreset(ShippingKind.COST, a.id)
        val after = s.presets(ShippingKind.COST).value
        assertEquals(listOf("c"), after.presets.map { it.name })
        assertNull(after.selectedId)
        assertEquals(0, after.selectedAmount)
        assertNull(store().presets(ShippingKind.COST).value.selectedId)
    }

    @Test fun selectAndSetAmount() {
        val s = store()
        s.addPreset(ShippingKind.INCOME, "a", "100")
        s.addPreset(ShippingKind.INCOME, "b", "200")
        val (a, b) = s.presets(ShippingKind.INCOME).value.presets
        s.selectPreset(ShippingKind.INCOME, b.id)
        assertEquals(200, s.presets(ShippingKind.INCOME).value.selectedAmount)
        s.setPresetAmount(ShippingKind.INCOME, b.id, 250)
        val now = s.presets(ShippingKind.INCOME).value
        assertEquals(listOf(ShippingPreset(a.id, "a", 100), ShippingPreset(b.id, "b", 250)), now.presets)
        assertEquals(250, now.selectedAmount)
        assertEquals(250, store().presets(ShippingKind.INCOME).value.selectedAmount)
    }

    @Test fun suppliers() {
        val s = store()
        assertTrue(s.addSupplier("  A店 "))
        assertEquals(listOf("A店"), s.suppliers.value)
        assertFalse(s.addSupplier("A店"))
        assertFalse(s.addSupplier("   "))
        assertFalse(s.addSupplier(""))
        assertTrue(s.addSupplier("a店"))
        assertEquals(listOf("A店", "a店"), s.suppliers.value)
        s.removeSupplier("A店")
        assertEquals(listOf("a店"), s.suppliers.value)
        assertEquals(listOf("a店"), store().suppliers.value)
    }

    @Test fun lastPurchasePriceNullRemovesKeyAndZeroStays() {
        val s = store()
        s.setLastPurchasePrice(0)
        assertEquals(0, s.lastPurchasePrice)
        assertEquals(0, prefs.getInt("purchase.lastPurchasePrice"))
        s.setLastPurchasePrice(null)
        assertNull(s.lastPurchasePrice)
        assertNull(prefs.getInt("purchase.lastPurchasePrice"))
    }

    @Test fun brokenJsonFallsBackToDefaults() {
        prefs.put("purchase.shippingIncomePresets", "{oops")
        prefs.put("purchase.shippingCostPresets", "[1,2")
        prefs.put("purchase.suppliers", "not json")
        prefs.put("settings.listing.skuFormat", "[{\"type\":\"nope\"}]")
        val s = store()
        assertTrue(s.presets(ShippingKind.INCOME).value.presets.isEmpty())
        assertTrue(s.presets(ShippingKind.COST).value.presets.isEmpty())
        assertTrue(s.suppliers.value.isEmpty())
        assertEquals(SkuGenerator.DEFAULT_FORMAT, s.skuFormat.value)
        // 壊れた状態からでも足せる
        assertTrue(s.addSupplier("A店"))
        assertNull(s.addPreset(ShippingKind.INCOME, "x", "1").name)
    }

    @Test fun emptySkuFormatStaysEmpty() {
        store().setSkuFormat(emptyList())
        assertEquals(emptyList<SkuComponent>(), store().skuFormat.value)
    }
}
