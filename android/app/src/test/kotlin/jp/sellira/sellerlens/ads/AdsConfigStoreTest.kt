package jp.sellira.sellerlens.ads

import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.models.AdAudience
import jp.sellira.sellerlens.models.AdSlot
import jp.sellira.sellerlens.models.AdsResponse
import jp.sellira.sellerlens.models.CustomAdSlot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdsConfigStoreTest {
    // 送信や取得の起動をその場で実行させ、実時間を待たない。
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val prefs = InMemoryKeyValueStore()
    private val sent = mutableListOf<Triple<String, String, String>>()

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun custom(id: String) = AdSlot.Custom(
        CustomAdSlot(
            id = id,
            imageUrl = "https://a/b.png",
            linkUrl = "https://sellira.jp/",
            width = 320.0,
            height = 50.0,
            fit = CustomAdSlot.Fit.FILL,
            audience = AdAudience.ALL,
        ),
    )

    private fun response(vararg slots: Pair<String, AdSlot?>) =
        AdsResponse(version = 1, slots = mapOf(*slots), affiliates = mapOf("rakuten" to "r1"))

    private fun store(
        prefs: InMemoryKeyValueStore = this.prefs,
        fetch: suspend () -> AdsResponse,
        sendEvent: suspend (String, String, String) -> Unit = { s, a, k -> sent += Triple(s, a, k) },
    ) = AdsConfigStore(fetch, sendEvent, prefs, scope)

    @Test
    fun cacheIsAppliedBeforeNetwork() = runBlocking {
        val first = store(fetch = { response("search_ad" to custom("c1")) })
        first.start()
        assertEquals(setOf("search_ad"), first.slots.value.keys)

        val gate = CompletableDeferred<AdsResponse>()
        val second = store(fetch = { gate.await() })
        second.start()
        // 通信がまだ終わっていなくても、保存してある設定が反映されている。
        assertEquals(setOf("search_ad"), second.slots.value.keys)
        assertEquals(mapOf("rakuten" to "r1"), second.affiliates.value)
        gate.cancel()
    }

    @Test
    fun refreshReplacesAndSaves() = runBlocking {
        prefs.put("ads.configCache", """{"version":1,"slots":{"search_ad":null},"affiliates":{}}""")
        val s = store(fetch = { response("products_bottom" to custom("c2")) })
        s.start()
        s.refresh()
        assertEquals(setOf("products_bottom"), s.slots.value.keys)
        assertNotNull(prefs.getString("ads.configCache"))

        // 作り直した Store は通信なしで同じ内容を持つ。
        val rebuilt = store(fetch = { throw IllegalStateException("no network") })
        rebuilt.start()
        assertEquals(setOf("products_bottom"), rebuilt.slots.value.keys)
        assertEquals(custom("c2"), rebuilt.slots.value["products_bottom"])
    }

    @Test
    fun fetchFailureKeepsCache() = runBlocking {
        val seed = store(fetch = { response("search_ad" to custom("c1")) })
        seed.start()

        val failing = store(fetch = { throw java.io.IOException("offline") })
        failing.start()
        failing.refresh()
        assertEquals(setOf("search_ad"), failing.slots.value.keys)

        // 保存が無ければ空のまま。
        val empty = store(prefs = InMemoryKeyValueStore(), fetch = { throw java.io.IOException("offline") })
        empty.start()
        empty.refresh()
        assertTrue(empty.slots.value.isEmpty())
    }

    @Test
    fun nullSlotsAreDropped() = runBlocking {
        val s = store(fetch = { response("search_ad" to null, "products_bottom" to custom("c2")) })
        s.start()
        s.refresh()
        assertEquals(setOf("products_bottom"), s.slots.value.keys)
    }

    @Test
    fun emptySlotsMeansNoAds() = runBlocking {
        val s = store(fetch = { AdsResponse(version = 1, slots = emptyMap()) })
        s.start()
        s.refresh()
        assertNull(AdsConfigStore.visibleSlot(s.slots.value, "search_ad", isPro = false))
    }

    @Test
    fun proSeesNoSlot() {
        val slots = mapOf("search_ad" to custom("c1"))
        assertNotNull(AdsConfigStore.visibleSlot(slots, "search_ad", isPro = false))
        assertNull(AdsConfigStore.visibleSlot(slots, "search_ad", isPro = true))
        assertNull(AdsConfigStore.visibleSlot(slots, "other", isPro = false))
    }

    @Test
    fun impressionIsSentOncePerAdId() {
        val s = store(fetch = { response() })
        repeat(3) { s.reportImpression("search_ad", "a1") }
        assertEquals(listOf(Triple("search_ad", "a1", "impression")), sent)
        s.reportImpression("products_bottom", "a2")
        assertEquals(2, sent.size)
        repeat(3) { s.reportClick("search_ad", "a1") }
        assertEquals(3, sent.count { it.third == "click" })
    }

    @Test
    fun eventFailureIsIgnored() {
        val s = store(fetch = { response() }, sendEvent = { _, _, _ -> throw java.io.IOException("x") })
        s.reportImpression("search_ad", "a1")
        s.reportClick("search_ad", "a1")
    }

    @Test
    fun renderableCustomAd() {
        fun c(url: String) = (custom("x") as AdSlot.Custom).slot.copy(imageUrl = url)
        assertTrue(AdsConfigStore.isRenderable(c("https://a/b.png")))
        assertTrue(AdsConfigStore.isRenderable(c("http://10.0.2.2:8787/img/test.png")))
        assertFalse(AdsConfigStore.isRenderable(c("not a url")))
        assertFalse(AdsConfigStore.isRenderable(c("")))
        assertFalse(AdsConfigStore.isRenderable(c("ftp://a/b")))
    }

    @Test
    fun corruptCacheIsIgnored() {
        prefs.put("ads.configCache", "{")
        val s = store(fetch = { response() })
        s.start()
        assertTrue(s.slots.value.isEmpty())
    }
}
