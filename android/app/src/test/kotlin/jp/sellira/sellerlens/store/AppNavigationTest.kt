package jp.sellira.sellerlens.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavigationTest {
    private val nav = AppNavigation()

    @Test
    fun startsOnSearchTab() {
        assertEquals(0, nav.selectedTab.value)
    }

    @Test
    fun selectsEachTabInRange() {
        for (i in 0..3) {
            nav.selectTab(i)
            assertEquals(i, nav.selectedTab.value)
        }
    }

    @Test
    fun ignoresOutOfRangeTab() {
        nav.selectTab(2)
        nav.selectTab(4)
        nav.selectTab(-1)
        assertEquals(2, nav.selectedTab.value)
    }

    @Test
    fun opensAmazonLinkDefaultsToFalseAndCanBeChanged() {
        assertFalse(nav.opensAmazonLink.value)
        nav.setOpensAmazonLink(true)
        assertTrue(nav.opensAmazonLink.value)
    }

    @Test
    fun pendingDebugSearchCodeStartsNullAndCanBeSetAndCleared() {
        assertNull(nav.pendingDebugSearchCode.value)
        nav.setPendingDebugSearchCode("4901234567894")
        assertEquals("4901234567894", nav.pendingDebugSearchCode.value)
        nav.setPendingDebugSearchCode(null)
        assertNull(nav.pendingDebugSearchCode.value)
    }

    @Test
    fun purchaseFormOpensOnceAndCloses() {
        assertNull(nav.purchaseForm.value)
        val first = PurchaseFormRequest.Edit("a")
        nav.openPurchaseForm(first)
        assertEquals(first, nav.purchaseForm.value)
        nav.openPurchaseForm(PurchaseFormRequest.Edit("b"))
        assertEquals(first, nav.purchaseForm.value)
        nav.closePurchaseForm()
        assertNull(nav.purchaseForm.value)
        nav.openPurchaseForm(PurchaseFormRequest.Edit("b"))
        assertEquals(PurchaseFormRequest.Edit("b"), nav.purchaseForm.value)
    }
}
