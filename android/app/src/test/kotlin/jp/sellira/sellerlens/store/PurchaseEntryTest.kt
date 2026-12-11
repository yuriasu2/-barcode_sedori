package jp.sellira.sellerlens.store

import java.io.File
import java.time.ZoneId
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.RecordingSink
import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.FeeInfo
import jp.sellira.sellerlens.models.LandedPrices
import jp.sellira.sellerlens.models.Offer
import jp.sellira.sellerlens.models.OffersResult
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.models.SearchResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PurchaseEntryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val sink = RecordingSink()
    private val prefs = InMemoryKeyValueStore()
    private val analytics = Analytics(sink)
    private val review = ReviewPromptController(prefs, "1.0.0", nowMs = { 1_800_000_000_000L }, today = { "2026-12-11" })
    private val navigation = AppNavigation()
    private val paywall = PaywallController(analytics, review)
    private var pro = true

    private fun newStore(load: Boolean = true): PurchaseListStore {
        val store = PurchaseListStore(File(tmp.root, "purchase_list"), prefs, analytics, review, UnconfinedTestDispatcher(), ZoneId.of("Asia/Tokyo"))
        if (load) runBlocking { store.load() }
        return store
    }

    private fun entry(store: PurchaseListStore) = PurchaseEntry(
        store, navigation, paywall, isPro = { pro }, newId = { "draft-1" }, nowMs = { 1_800_000_000_000L },
    )

    private val offers = OffersResult(new = listOf(Offer(landed = 2000)), used = listOf(Offer(landed = 1200)))

    private fun result(asin: String? = "B000TEST01") = SearchResult(
        codeType = CodeType.JAN, asin = asin, title = "テスト商品", offers = offers,
        feeInfo = FeeInfo(referralFeePercent = 10.0, hasClosingFee = false),
        landedPrices = LandedPrices(new = 1900, used = 1100),
    )

    private fun history(asin: String? = "B000TEST01") = ScanHistoryItem(
        id = "h1", scannedAt = 1L, scannedCode = "4901234567894", codeType = CodeType.JAN, asin = asin, title = "履歴の商品",
    )

    private fun item(asin: String) = PurchaseListItem(id = "p-$asin", addedAt = 1_800_000_000_000L, asin = asin)

    @Test
    fun buttonStateCoversAllFourCases() {
        val e = entry(newStore())
        val items = listOf(item("B000TEST01"))
        assertEquals(PurchaseButtonState.HIDDEN, e.buttonState(null, true, items))
        assertEquals(PurchaseButtonState.HIDDEN, e.buttonState("", true, items))
        assertEquals(PurchaseButtonState.HIDDEN, e.buttonState("  ", true, items))
        assertEquals(PurchaseButtonState.HIDDEN, e.buttonState("  ", false, items))
        assertEquals(PurchaseButtonState.LOCKED, e.buttonState("B000TEST02", false, items))
        assertEquals(PurchaseButtonState.ADDED, e.buttonState("B000TEST01", true, items))
        assertEquals(PurchaseButtonState.AVAILABLE, e.buttonState("B000TEST02", true, items))
    }

    @Test
    fun listedItemWithSameAsinIsAdded() {
        val e = entry(newStore())
        val listed = item("B000TEST01").copy(isListed = true, listedSku = "S")
        assertEquals(PurchaseButtonState.ADDED, e.buttonState("B000TEST01", true, listOf(listed)))
    }

    @Test
    fun nonProTapShowsPaywallAndDoesNotOpenForm() {
        pro = false
        entry(newStore()).onTap(result(), "4901234567894")
        assertEquals(listOf("paywall_shown" to mapOf<String, Any>("trigger" to "purchase_list_lock")), sink.events)
        assertNull(navigation.purchaseForm.value)
    }

    @Test
    fun nonProTapShowsPaywallEvenBeforeListIsLoaded() {
        pro = false
        entry(newStore(load = false)).onTap(result(), "4901234567894")
        assertEquals(1, sink.events.count { it.first == "paywall_shown" })
        assertNull(navigation.purchaseForm.value)
    }

    @Test
    fun proTapBeforeListIsLoadedDoesNothing() {
        val store = newStore(load = false)
        entry(store).onTap(result(), "4901234567894")
        entry(store).onTap(history())
        assertNull(navigation.purchaseForm.value)
        assertTrue(sink.events.isEmpty())
    }

    @Test
    fun proTapOpensNewFormWithDraftFromResult() {
        entry(newStore()).onTap(result(), "4901234567894")
        val request = navigation.purchaseForm.value as PurchaseFormRequest.New
        val draft = request.draft
        assertEquals("draft-1", draft.id)
        assertEquals("B000TEST01", draft.asin)
        assertEquals("4901234567894", draft.scannedCode)
        assertEquals(1_800_000_000_000L, draft.addedAt)
        assertEquals(offers, draft.offersResult)
        assertEquals(FeeInfo(referralFeePercent = 10.0, hasClosingFee = false), draft.feeInfo)
        assertEquals(LandedPrices(new = 1900, used = 1100), draft.landedPrices)
        assertTrue(sink.events.none { it.first == "paywall_shown" })
    }

    @Test
    fun proTapOnAddedItemDoesNothing() {
        val store = newStore()
        runBlocking { store.add(item("B000TEST01")) }
        sink.events.clear()
        entry(store).onTap(result(), "4901234567894")
        entry(store).onTap(history())
        assertNull(navigation.purchaseForm.value)
        assertTrue(sink.events.isEmpty())
    }

    @Test
    fun resultWithoutAsinDoesNothing() {
        entry(newStore()).onTap(result(asin = null), "4901234567894")
        entry(newStore()).onTap(result(asin = "  "), "4901234567894")
        assertNull(navigation.purchaseForm.value)
    }

    @Test
    fun historyTapFollowsSameRules() {
        val e = entry(newStore())
        e.onTap(history())
        val request = navigation.purchaseForm.value as PurchaseFormRequest.New
        assertEquals("B000TEST01", request.draft.asin)
        assertEquals("履歴の商品", request.draft.title)
        assertNull(request.draft.feeInfo)
        navigation.closePurchaseForm()

        e.onTap(history(asin = null))
        assertNull(navigation.purchaseForm.value)

        pro = false
        e.onTap(history())
        assertNull(navigation.purchaseForm.value)
        assertEquals(1, sink.events.count { it.first == "paywall_shown" })
        assertNotNull(paywall.trigger.value)
    }
}
