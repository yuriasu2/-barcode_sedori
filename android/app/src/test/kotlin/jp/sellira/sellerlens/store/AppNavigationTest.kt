package jp.sellira.sellerlens.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
