package jp.sellira.sellerlens.ui.settings

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class SettingsRouteTest {
    @Test fun onlyLinkButtonsDoesNotRequirePro() {
        assertFalse(SettingsRoute.LINK_BUTTONS.requiresPro)
        SettingsRoute.entries.filter { it != SettingsRoute.LINK_BUTTONS }.forEach { assertTrue(it.name, it.requiresPro) }
    }

    @Test fun hasTheFourListingRoutes() {
        val names = SettingsRoute.entries.map { it.name }
        assertEquals(listOf("LINK_BUTTONS", "KEEPA_LINK", "PROFIT_ALERT", "LISTING_TEMPLATES", "SKU_FORMAT", "SHIPPING_PRESETS", "SUPPLIERS"), names)
    }
}
