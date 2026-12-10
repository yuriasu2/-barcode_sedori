package jp.sellira.sellerlens.models

import jp.sellira.sellerlens.api.apiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ScanHistoryItemTest {
    private fun fixture(name: String): SearchResult =
        apiJson.decodeFromString(
            checkNotNull(javaClass.getResourceAsStream("/fixtures/$name")) { "fixture $name が無い" }
                .bufferedReader().use { it.readText() },
        )

    @Test
    fun spapiResultKeepsOffers() {
        val result = fixture("search-spapi.json")
        val item = ScanHistoryItem.from("4901234567894", result)
        assertNotNull(item.offersResult)
        assertEquals(result.offers, item.offersResult)
        assertEquals(1500, item.offersResult?.new?.single()?.landed)
    }

    @Test
    fun keepaResultHasNoOffers() {
        assertNull(ScanHistoryItem.from("4901234567894", fixture("search-keepa.json")).offersResult)
    }

    @Test
    fun itemWithOffersRoundTrips() {
        val item = ScanHistoryItem.from("4901234567894", fixture("search-spapi.json"), id = "id-1", scannedAt = 123L)
        val json = apiJson.encodeToString(ScanHistoryItem.serializer(), item)
        assertEquals(item, apiJson.decodeFromString(ScanHistoryItem.serializer(), json))
    }

    @Test
    fun oldJsonWithoutOffersResultStillReads() {
        val old = """{"id":"x","scannedAt":1,"scannedCode":"4901234567894","codeType":"jan","asin":"B000000001","title":"t"}"""
        val item = apiJson.decodeFromString(ScanHistoryItem.serializer(), old)
        assertNull(item.offersResult)
        assertEquals("B000000001", item.asin)
    }
}
