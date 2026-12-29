package jp.sellira.sellerlens.ui.settings

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class SettingsRouteTest {
    @Test fun onlyLinkButtonsAndAmazonLinkDoNotRequirePro() {
        val free = listOf(SettingsRoute.LINK_BUTTONS, SettingsRoute.AMAZON_LINK)
        free.forEach { assertFalse(it.name, it.requiresPro) }
        SettingsRoute.entries.filter { it !in free }.forEach { assertTrue(it.name, it.requiresPro) }
    }

    @Test fun hasTheFourListingRoutes() {
        val names = SettingsRoute.entries.map { it.name }
        assertEquals(listOf("LINK_BUTTONS", "KEEPA_LINK", "PROFIT_ALERT", "LISTING_TEMPLATES", "SKU_FORMAT", "SHIPPING_PRESETS", "SUPPLIERS", "AMAZON_LINK"), names)
    }
}
