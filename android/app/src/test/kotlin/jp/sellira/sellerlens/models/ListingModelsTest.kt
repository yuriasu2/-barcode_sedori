package jp.sellira.sellerlens.models

import jp.sellira.sellerlens.api.apiJson
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.Json

class ListingModelsTest {
    @Test fun fromWire() {
        for (c in ListingConditionType.entries) assertEquals(c, ListingConditionType.fromWire(c.wire))
        assertNull(ListingConditionType.fromWire("mint"))
        assertNull(ListingConditionType.fromWire(null))
    }

    @Test fun entriesOrderAndNew() {
        assertEquals(listOf("新品", "ほぼ新品", "非常に良い", "良い", "可"), ListingConditionType.entries.map { it.displayName })
        assertEquals(listOf(true, false, false, false, false), ListingConditionType.entries.map { it.isNew })
    }

    @Test fun isAccepted() {
        assertTrue(ListingSubmissionResult(status = "ACCEPTED").isAccepted)
        assertTrue(ListingSubmissionResult(status = "accepted").isAccepted)
        assertFalse(ListingSubmissionResult(status = "INVALID").isAccepted)
        assertFalse(ListingSubmissionResult(status = null).isAccepted)
    }

    @Test fun issuesText() {
        val r = ListingSubmissionResult("INVALID", null, listOf(ListingIssue(message = "a"), ListingIssue(message = null), ListingIssue(message = "b")))
        assertEquals("a\nb", r.issuesText)
        val expected = "出品が受理されませんでした(status: INVALID)"
        assertEquals(expected, ListingSubmissionResult("INVALID").issuesText)
        assertEquals(expected, ListingSubmissionResult("INVALID", null, listOf(ListingIssue())).issuesText)
        assertEquals("出品が受理されませんでした(status: 不明)", ListingSubmissionResult().issuesText)
    }

    @Test fun requestJsonKeysAndRedactedToString() {
        val req = ListingSubmissionRequest("B000SECRET", "SKU-SECRET", "used_good", 1234, 1, "note-secret", "DEFAULT")
        val json = apiJson.encodeToString(ListingSubmissionRequest.serializer(), req)
        val keys = Json.parseToJsonElement(json).jsonObject.keys.toList()
        assertEquals(listOf("asin", "sku", "conditionType", "price", "quantity", "conditionNote", "fulfillmentChannel"), keys)
        val s = req.toString()
        for (secret in listOf("B000SECRET", "SKU-SECRET", "1234", "note-secret")) assertFalse(s.contains(secret))
    }
}
