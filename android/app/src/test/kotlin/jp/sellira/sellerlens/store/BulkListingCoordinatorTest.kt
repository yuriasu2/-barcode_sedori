package jp.sellira.sellerlens.store

import java.io.File
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.api.ApiError
import jp.sellira.sellerlens.api.ListingErrorText
import jp.sellira.sellerlens.fakes.InMemoryKeyValueStore
import jp.sellira.sellerlens.fakes.InMemorySecureStore
import jp.sellira.sellerlens.fakes.RecordingSink
import jp.sellira.sellerlens.models.DangerousGoodsDeclaration
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.ListingSubmissionResult
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.models.SkuGenerator
import jp.sellira.sellerlens.testutil.SettledMain
import jp.sellira.sellerlens.testutil.resetMainForTest
import jp.sellira.sellerlens.testutil.shutdownForTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class BulkListingCoordinatorTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Tokyo")
    private val main = SettledMain()
    private lateinit var server: MockWebServer
    private lateinit var http: OkHttpClient
    private lateinit var dir: File
    private lateinit var store: PurchaseListStore
    private lateinit var listing: ListingSettingsStore
    private val storePrefs = InMemoryKeyValueStore()
    private val settingsPrefs = InMemoryKeyValueStore()
    private val coordSink = RecordingSink()
    private lateinit var review: ReviewPromptController
    private var pro = true
    private var linked = true

    /** 届いた要求の順("R:ASIN" = 出品制限、"S:ASIN" = 出品)。 */
    private val events = CopyOnWriteArrayList<String>()
    private val submitBodies = CopyOnWriteArrayList<JsonObject>()
    private val restrictionConditions = CopyOnWriteArrayList<String>()
    private val progressAtRestrictions = CopyOnWriteArrayList<BulkListingCoordinator.Progress?>()
    private lateinit var coordinator: BulkListingCoordinator
    private lateinit var coordinatorSettings: SettingsStore

    @Volatile private var restrictionsHandler: (String) -> MockResponse = { json("""{"restricted":false}""") }
    @Volatile private var submitHandler: (String, JsonObject) -> MockResponse = { _, _ -> json(ACCEPTED) }

    @Before
    fun setUp() {
        main.install()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/listings/restrictions" -> {
                    val asin = request.url.queryParameter("asin").orEmpty()
                    restrictionConditions += request.url.queryParameter("condition").orEmpty()
                    progressAtRestrictions += if (::coordinator.isInitialized) coordinator.progress.value else null
                    events += "R:$asin"
                    restrictionsHandler(asin)
                }
                "/api/listings" -> {
                    val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
                    val asin = body.getValue("asin").jsonPrimitive.content
                    submitBodies += body
                    events += "S:$asin"
                    submitHandler(asin, body)
                }
                else -> MockResponse.Builder().code(404).build()
            }
        }
        server.start()
        http = ApiClient.defaultHttpClient()
        dir = File(tmp.root, "purchase_list")
        review = ReviewPromptController(storePrefs, "1.0")
        store = PurchaseListStore(
            dir, storePrefs, Analytics(RecordingSink()), review, UnconfinedTestDispatcher(), zone,
        )
        listing = ListingSettingsStore(settingsPrefs)
        runBlocking { store.load() }
    }

    @After
    fun tearDown() {
        dir.setWritable(true)
        http.shutdownForTest()
        try {
            server.close()
        } catch (_: Exception) {
        }
        resetMainForTest()
    }

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()

    private fun newCoordinator(
        submitTimeoutMs: Long = 60_000,
        proNow: () -> Boolean = { pro },
        nowMs: () -> Long = { NOW },
    ): BulkListingCoordinator {
        val secure = InMemorySecureStore()
        val prefs = InMemoryKeyValueStore()
        if (linked) {
            secure.set("spapi.refreshToken", "fake-token")
            secure.set("spapi.sellerId", "FAKESELLER")
            prefs.put("settings.spapiLinkEnabled", true)
        }
        val settings = SettingsStore(prefs, secure, isDebug = true, io = Dispatchers.Unconfined)
        settings.setServerURLString(server.url("/").toString())
        coordinatorSettings = settings
        val api = ApiClient(settings, deviceId = "test-device", http = http, submitReadTimeoutMs = submitTimeoutMs)
        coordinator = BulkListingCoordinator(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
            purchaseList = store, listingSettings = listing, settings = settings, isPro = proNow, api = api,
            analytics = Analytics(coordSink), review = review, nowMs = nowMs, zone = zone,
        )
        return coordinator
    }

    private fun item(
        id: String,
        price: Int? = 1000,
        title: String? = "商品$id",
        sku: String? = null,
        quantity: Int? = null,
        note: String? = null,
        condition: ListingConditionType? = null,
        useFba: Boolean? = null,
        isListed: Boolean = false,
        listedSku: String? = null,
        dgHazmat: String? = null,
        dgBatteries: String? = null,
    ) = PurchaseListItem(
        id = id, addedAt = 1_800_000_000_000L, asin = "B0$id", title = title, scannedCode = "4901234567894",
        price = price, sku = sku, quantity = quantity, conditionNote = note, condition = condition, useFba = useFba,
        isListed = isListed, listedSku = listedSku, dgHazmat = dgHazmat, dgBatteries = dgBatteries,
    )

    /** 渡した順が上から並ぶ。 */
    private fun seed(vararg items: PurchaseListItem) = runBlocking { store.addAll(items.toList()) }

    private fun byId(id: String): PurchaseListItem = store.items.value.first { it.id == id }

    private fun runAll(c: BulkListingCoordinator, vararg ids: String): BulkListingCoordinator.Result {
        assertTrue(c.start(ids.toList()))
        main.settleUntil(http) { c.result.value != null }
        return c.result.value!!
    }

    private fun restrictedFor(id: String) = "R:B0$id"
    private fun submitFor(id: String) = "S:B0$id"

    // ---- 正常系 ----

    @Test
    fun listsInGivenOrderAndMarksAccepted() {
        seed(item("a"), item("b"), item("c"))
        val c = newCoordinator()
        val result = runAll(c, "c", "a", "b")
        assertEquals(
            listOf(restrictedFor("c"), submitFor("c"), restrictedFor("a"), submitFor("a"), restrictedFor("b"), submitFor("b")),
            events.toList(),
        )
        assertEquals(BulkListingCoordinator.Result(3, emptyList(), 0, aborted = false), result)
        for (id in listOf("a", "b", "c")) {
            val saved = byId(id)
            assertTrue(saved.isListed)
            assertNotNull(saved.listedSku)
            assertEquals(NOW, saved.listedAt)
        }
        // 各件の先頭で 1 進む。
        assertEquals(listOf(1, 2, 3), progressAtRestrictions.map { it!!.current })
        assertEquals(listOf(3, 3, 3), progressAtRestrictions.map { it!!.total })
        assertNull(c.progress.value)
        assertTrue(result.isFullSuccess)
        assertEquals("出品が完了しました", result.title)
    }

    @Test
    fun requestBodyComesFromSavedItem() {
        listing.setUseFbaDefault(true)
        seed(
            item(
                "a", price = 1500, quantity = 3, note = "保存した説明", sku = "MY-SKU-1",
                condition = ListingConditionType.NEW_NEW, useFba = false,
            ),
            item("b", price = 800),
            item("c", price = 900, useFba = true, condition = ListingConditionType.USED_ACCEPTABLE),
        )
        val result = runAll(newCoordinator(), "a", "b", "c")
        assertEquals(3, result.successCount)
        val a = submitBodies[0]
        assertEquals("B0a", a.getValue("asin").jsonPrimitive.content)
        assertEquals("MY-SKU-1", a.getValue("sku").jsonPrimitive.content)
        assertEquals("new_new", a.getValue("conditionType").jsonPrimitive.content)
        assertEquals(1500, a.getValue("price").jsonPrimitive.int)
        assertEquals(3, a.getValue("quantity").jsonPrimitive.int)
        assertEquals("保存した説明", a.getValue("conditionNote").jsonPrimitive.content)
        assertEquals("DEFAULT", a.getValue("fulfillmentChannel").jsonPrimitive.content)
        // 値が無い項目: 数量 1・テンプレート・「良い」・設定の FBA 既定(入)
        val b = submitBodies[1]
        assertEquals("used_good", b.getValue("conditionType").jsonPrimitive.content)
        assertEquals(1, b.getValue("quantity").jsonPrimitive.int)
        assertEquals(listing.template(ListingConditionType.USED_GOOD), b.getValue("conditionNote").jsonPrimitive.content)
        assertEquals("AMAZON_JP", b.getValue("fulfillmentChannel").jsonPrimitive.content)
        assertEquals(800, b.getValue("price").jsonPrimitive.int)
        assertEquals(listOf("new_new", "used_good", "used_acceptable"), restrictionConditions.toList())
        assertEquals("AMAZON_JP", submitBodies[2].getValue("fulfillmentChannel").jsonPrimitive.content)
        // 出品に使った SKU がそのまま出品済みの印として残る。
        assertEquals(b.getValue("sku").jsonPrimitive.content, byId("b").listedSku)
    }

    // ---- 危険物・電池 ----

    private fun dgOf(body: JsonObject) = body["dangerousGoods"]?.jsonObject

    @Test
    fun fbaWithDangerousGoodsFailsWithoutCallingServerAndContinues() {
        seed(item("a", useFba = true, dgBatteries = "required"), item("b", useFba = true, dgHazmat = "applicable"), item("c", useFba = true))
        val result = runAll(newCoordinator(), "a", "b", "c")
        assertEquals(listOf(restrictedFor("c"), submitFor("c")), events.toList())
        assertEquals(1, result.successCount)
        assertFalse(result.aborted)
        assertEquals(
            listOf(
                BulkListingCoordinator.Failure("商品a", DangerousGoodsDeclaration.UNSUPPORTED_MESSAGE),
                BulkListingCoordinator.Failure("商品b", DangerousGoodsDeclaration.UNSUPPORTED_MESSAGE),
            ),
            result.failures,
        )
        // SKU は記録しない(使用済みに数えない)。
        assertNull(byId("a").sku)
        assertNull(byId("a").unconfirmedSubmitSku)
    }

    @Test
    fun fbaWithoutDangerousGoodsSendsNone() {
        seed(item("a", useFba = true, dgHazmat = "none", dgBatteries = "none"))
        runAll(newCoordinator(), "a")
        val dg = dgOf(submitBodies[0])!!
        assertEquals("none", dg.getValue("hazmat").jsonPrimitive.content)
        assertEquals("none", dg.getValue("batteries").jsonPrimitive.content)
    }

    @Test
    fun selfShippingOmitsDangerousGoodsEvenIfSavedAsPresent() {
        seed(item("a", useFba = false, dgBatteries = "required"))
        val result = runAll(newCoordinator(), "a")
        assertEquals(1, result.successCount)
        assertNull(dgOf(submitBodies[0]))
    }

    @Test
    fun serverDangerousGoodsUnsupportedFailsWithMessageAndContinues() {
        seed(item("a", useFba = true), item("b", useFba = true))
        submitHandler = { asin, _ ->
            if (asin == "B0a") json("""{"error":"dangerous_goods_unsupported","message":"案内文(サーバー)"}""", 422) else json(ACCEPTED)
        }
        val result = runAll(newCoordinator(), "a", "b")
        assertFalse(result.aborted)
        assertEquals(1, result.successCount)
        assertEquals(listOf(BulkListingCoordinator.Failure("商品a", "案内文(サーバー)")), result.failures)
        assertTrue(byId("b").isListed)
        // 届いていないと分かるので、未確認の印は残さない。
        assertNull(byId("a").unconfirmedSubmitSku)
    }

    @Test
    fun legacyItemWithoutDangerousGoodsFieldsSendsNoneForFba() {
        seed(item("a", useFba = true, dgHazmat = null, dgBatteries = null))
        runAll(newCoordinator(), "a")
        assertEquals(
            DangerousGoodsDeclaration.NONE,
            dgOf(submitBodies[0]).let { DangerousGoodsDeclaration(it!!.getValue("hazmat").jsonPrimitive.content, it.getValue("batteries").jsonPrimitive.content) },
        )
    }

    @Test
    fun skipsMissingAndAlreadyListedSilently() {
        seed(item("a"), item("b", isListed = true, listedSku = "OLD-1"))
        val result = runAll(newCoordinator(), "zzz", "b", "a")
        assertEquals(listOf(restrictedFor("a"), submitFor("a")), events.toList())
        assertEquals(1, result.successCount)
        assertTrue(result.failures.isEmpty())
        assertEquals("OLD-1", byId("b").listedSku)
    }

    // ---- 項目ごとの失敗(次へ進む) ----

    @Test
    fun restrictedItemFailsWithServerMessage() {
        seed(item("a"), item("b"), item("c"))
        restrictionsHandler = { asin ->
            when (asin) {
                "B0a" -> json("""{"restricted":true,"message":"この商品は出品の許可が必要です。"}""")
                "B0b" -> json("""{"restricted":true}""")
                else -> json("""{"restricted":false}""")
            }
        }
        val result = runAll(newCoordinator(), "a", "b", "c")
        assertEquals(1, result.successCount)
        assertEquals(
            listOf(
                BulkListingCoordinator.Failure("商品a", "この商品は出品の許可が必要です。"),
                BulkListingCoordinator.Failure("商品b", "出品制限があります。"),
            ),
            result.failures,
        )
        assertFalse(result.aborted)
        assertEquals(listOf(restrictedFor("a"), restrictedFor("b"), restrictedFor("c"), submitFor("c")), events.toList())
        assertFalse(byId("a").isListed)
        assertFalse(result.isFullSuccess)
    }

    @Test
    fun restrictionCheckFailureOfOneItemContinuesWithPrefix() {
        seed(item("a"), item("b"))
        restrictionsHandler = { asin -> if (asin == "B0a") json("""{"error":"x"}""", 500) else json("""{"restricted":false}""") }
        val result = runAll(newCoordinator(), "a", "b")
        assertEquals(1, result.successCount)
        val expected = "出品制限チェックに失敗しました: " + ListingErrorText.message(ApiError.Http(500, """{"error":"x"}"""), false)
        assertEquals(listOf(BulkListingCoordinator.Failure("商品a", expected)), result.failures)
        assertFalse(result.aborted)
    }

    @Test
    fun priceMissingOrZeroFails() {
        seed(item("a", price = null), item("b", price = 0), item("c", price = -5))
        val result = runAll(newCoordinator(), "a", "b", "c")
        val reason = "価格が未設定です。商品をタップして仕入れフォームで設定してください。"
        assertEquals(3, result.failures.size)
        assertTrue(result.failures.all { it.reason == reason })
        assertEquals(listOf(restrictedFor("a"), restrictedFor("b"), restrictedFor("c")), events.toList())
    }

    @Test
    fun titleFallsBackToAsin() {
        seed(item("a", price = null, title = null))
        val result = runAll(newCoordinator(), "a")
        assertEquals("B0a", result.failures.single().title)
    }

    @Test
    fun emptyOrInvalidSkuFails() {
        listing.setSkuFormat(emptyList())
        seed(item("a"), item("b", sku = "X".repeat(41)), item("c", sku = "日本語 SKU"))
        val result = runAll(newCoordinator(), "a", "b", "c")
        assertEquals("SKUが未設定です。商品をタップして仕入れフォームで設定してください。", result.failures[0].reason)
        val invalid = "SKUに使えない文字があるか、40文字を超えています。商品をタップして仕入れフォームで直してください。"
        assertEquals(invalid, result.failures[1].reason)
        assertEquals(invalid, result.failures[2].reason)
        assertEquals(3, result.failures.size)
        assertTrue(events.none { it.startsWith("S:") })
        // 40 文字ちょうどは通る。
        assertTrue(SkuGenerator.isValidForListing("X".repeat(40)))
    }

    @Test
    fun duplicateSkuWithinRunAndAgainstListed() {
        seed(
            item("a", sku = "DUP-1"), item("b", sku = "DUP-1"), item("d", sku = "LISTED-1"),
            item("c", isListed = true, listedSku = "LISTED-1"),
        )
        val result = runAll(newCoordinator(), "a", "b", "d")
        assertEquals(1, result.successCount)
        assertEquals(
            listOf(
                BulkListingCoordinator.Failure("商品b", "SKUが重複しています(同時に出品する他の商品と同じSKU)"),
                BulkListingCoordinator.Failure("商品d", "SKUが重複しています(出品済みの商品と同じSKU)"),
            ),
            result.failures,
        )
        assertEquals(listOf(restrictedFor("a"), submitFor("a"), restrictedFor("b"), restrictedFor("d")), events.toList())
    }

    @Test
    fun duplicateCheckOffSendsBoth() {
        listing.setPreventDuplicateSku(false)
        seed(
            item("a", sku = "DUP-1"), item("b", sku = "DUP-1"), item("d", sku = "LISTED-1"),
            item("c", isListed = true, listedSku = "LISTED-1"),
        )
        val result = runAll(newCoordinator(), "a", "b", "d")
        assertEquals(3, result.successCount)
        assertTrue(result.failures.isEmpty())
    }

    @Test
    fun generatedSkuIsPersistedBeforeSubmit() {
        seed(item("a"))
        val seenWhileSubmitting = CopyOnWriteArrayList<String?>()
        submitHandler = { _, _ ->
            seenWhileSubmitting += store.items.value.first { it.id == "a" }.sku
            json("""{"error":"listing_failed","message":"x"}""", 502)
        }
        val result = runAll(newCoordinator(), "a")
        val sentSku = submitBodies.single().getValue("sku").jsonPrimitive.content
        assertEquals(listOf<String?>(sentSku), seenWhileSubmitting.toList())
        assertEquals(sentSku, byId("a").sku)
        assertFalse(byId("a").isListed)
        assertEquals(1, result.failures.size)
    }

    @Test
    fun skuPersistFailureSkipsSubmit() {
        seed(item("a"))
        dir.setWritable(false)
        assumeFalse("この環境ではディレクトリを書き込み禁止にできない", dir.canWrite())
        val result = runAll(newCoordinator(), "a")
        dir.setWritable(true)
        assertEquals(
            listOf(
                BulkListingCoordinator.Failure(
                    "商品a", "SKUを端末に保存できませんでした。端末の空き容量を確認して、もう一度お試しください。",
                ),
            ),
            result.failures,
        )
        assertEquals(0, result.successCount)
        assertFalse(events.contains(submitFor("a")))
        assertNull(byId("a").sku)
    }

    @Test
    fun invalidResponseFailsWithIssuesText() {
        seed(item("a"))
        submitHandler = { _, _ -> json("""{"status":"INVALID","issues":[{"message":"価格が不正です"},{"message":"数量が不正です"}]}""") }
        val result = runAll(newCoordinator(), "a")
        assertEquals(listOf(BulkListingCoordinator.Failure("商品a", "価格が不正です\n数量が不正です")), result.failures)
        assertEquals(ListingSubmissionResult(status = "INVALID").issuesText.isNotEmpty(), true)
        assertFalse(byId("a").isListed)
    }

    @Test
    fun itemErrorContinues() {
        seed(item("a"), item("b"), item("c"))
        submitHandler = { asin, _ ->
            when (asin) {
                "B0a" -> json("""{"error":"listing_failed","message":"Amazon側の理由"}""", 502)
                "B0b" -> json("""{"error":"bad_request","message":"入力が不正です"}""", 400)
                else -> json(ACCEPTED)
            }
        }
        val result = runAll(newCoordinator(), "a", "b", "c")
        assertEquals(1, result.successCount)
        assertFalse(result.aborted)
        assertEquals(0, result.notRunCount)
        assertEquals(
            listOf(
                BulkListingCoordinator.Failure(
                    "商品a",
                    ListingErrorText.message(ApiError.Http(502, """{"error":"listing_failed","message":"Amazon側の理由"}"""), true),
                ),
                BulkListingCoordinator.Failure(
                    "商品b",
                    ListingErrorText.message(ApiError.Http(400, """{"error":"bad_request","message":"入力が不正です"}"""), true),
                ),
            ),
            result.failures,
        )
        assertTrue(byId("c").isListed)
    }

    // ---- 中断 ----

    @Test
    fun networkErrorAborts() {
        seed(item("a"), item("b"), item("c"))
        submitHandler = { asin, _ ->
            if (asin == "B0b") MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() else json(ACCEPTED)
        }
        val result = runAll(newCoordinator(), "a", "b", "c")
        assertEquals(1, result.successCount)
        assertEquals(1, result.failures.size)
        assertEquals("商品b", result.failures.single().title)
        assertEquals(1, result.notRunCount)
        assertTrue(result.aborted)
        // 要求は届いている(応答の途中で切れた)ので、出品できたか分からないと伝える。
        assertEquals(ListingErrorText.RESULT_UNKNOWN_DISCONNECTED, result.failures.single().reason)
        assertEquals("出品を中断しました", result.title)
        assertFalse(result.isFullSuccess)
        assertFalse(events.any { it.endsWith("B0c") })
        assertTrue(result.summaryText.contains("通信または認証のエラーのため、残り1件は実行していません。"))
        assertFalse(byId("b").isListed)
    }

    @Test
    fun networkErrorOnLastItemAbortsWithoutNotRunLine() {
        seed(item("a"), item("b"))
        submitHandler = { asin, _ ->
            if (asin == "B0b") MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() else json(ACCEPTED)
        }
        val result = runAll(newCoordinator(), "a", "b")
        assertEquals(0, result.notRunCount)
        assertTrue(result.aborted)
        assertEquals("出品を中断しました", result.title)
        assertFalse(result.summaryText.contains("残り"))
        assertEquals(1, result.failures.size)
    }

    @Test
    fun connectionRefusedOnSubmitKeepsPlainFailureText() {
        seed(item("a"), item("b"))
        // 制限の確認を通したあと、出品の前にサーバーへ届かなくする(何も送っていない)。
        restrictionsHandler = { _ ->
            coordinatorSettings.setServerURLString("http://127.0.0.1:1/")
            json("""{"restricted":false}""")
        }
        val result = runAll(newCoordinator(), "a", "b")
        assertTrue(result.aborted)
        assertEquals(1, result.notRunCount)
        assertEquals("サーバーに接続できませんでした。", result.failures.single().reason)
        assertTrue(events.none { it.startsWith("S:") })
        assertFalse(byId("a").isListed)
    }

    @Test
    fun authErrorsAbort() {
        // 制限の確認が 403(Pro でない)。
        seed(item("a"), item("b"))
        restrictionsHandler = { json("""{"error":"plan_required","message":"この機能はProプランでご利用いただけます。"}""", 403) }
        val first = runAll(newCoordinator(), "a", "b")
        assertTrue(first.aborted)
        assertEquals(1, first.notRunCount)
        assertEquals(
            listOf(BulkListingCoordinator.Failure("商品a", "この機能はProプランでご利用いただけます。")),
            first.failures,
        )
        assertEquals(listOf(restrictedFor("a")), events.toList())
    }

    @Test
    fun submitUnauthorizedAbortsWithoutResending() {
        seed(item("a"), item("b"))
        submitHandler = { _, _ -> json("""{"error":"unauthorized","message":"認証に失敗しました。"}""", 401) }
        val result = runAll(newCoordinator(), "a", "b")
        assertTrue(result.aborted)
        assertEquals(1, result.notRunCount)
        assertEquals(listOf(restrictedFor("a"), submitFor("a")), events.toList())
        assertEquals("認証に失敗しました。", result.failures.single().reason)
    }

    @Test
    fun timeoutOnSubmitReportsUnknownAndKeepsUnlisted() {
        seed(item("a"), item("b"))
        submitHandler = { _, _ -> MockResponse.Builder().code(200).body(ACCEPTED).headersDelay(3, TimeUnit.SECONDS).build() }
        val result = runAll(newCoordinator(submitTimeoutMs = 300), "a", "b")
        assertEquals(ListingErrorText.RESULT_UNKNOWN, result.failures.single().reason)
        assertTrue(result.aborted)
        assertEquals(1, result.notRunCount)
        assertFalse(byId("a").isListed)
        assertEquals(submitBodies.single().getValue("sku").jsonPrimitive.content, byId("a").sku)
        assertEquals(submitBodies.single().getValue("sku").jsonPrimitive.content, byId("a").unconfirmedSubmitSku)
    }

    @Test
    fun rerunAfterAbortDoesNotDuplicate() {
        seed(item("a"), item("b"), item("c"))
        var attemptsOfB = 0
        submitHandler = { asin, _ ->
            if (asin == "B0b" && attemptsOfB++ == 0) MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
            else json(ACCEPTED)
        }
        val c = newCoordinator()
        val first = runAll(c, "a", "b", "c")
        assertTrue(first.aborted)
        val skuOfBFirst = submitBodies.first { it.getValue("asin").jsonPrimitive.content == "B0b" }.getValue("sku").jsonPrimitive.content
        c.acknowledgeResult()
        events.clear()
        submitBodies.clear()

        val second = runAll(c, "a", "b", "c")
        assertEquals(2, second.successCount)
        assertFalse(second.aborted)
        // a は出品済みなので何も送らない。b は前回と同じ SKU。
        assertEquals(listOf(restrictedFor("b"), submitFor("b"), restrictedFor("c"), submitFor("c")), events.toList())
        assertEquals(skuOfBFirst, submitBodies[0].getValue("sku").jsonPrimitive.content)
        assertEquals(skuOfBFirst, byId("b").listedSku)
    }

    // ---- 実行中の変化・保存の失敗 ----

    @Test
    fun itemDeletedDuringRunIsSkipped() {
        seed(item("a"), item("b"))
        restrictionsHandler = { asin ->
            if (asin == "B0a") runBlocking { store.remove(setOf("b")) }
            json("""{"restricted":false}""")
        }
        val result = runAll(newCoordinator(), "a", "b")
        assertEquals(1, result.successCount)
        assertTrue(result.failures.isEmpty())
        assertEquals(listOf(restrictedFor("a"), submitFor("a")), events.toList())
    }

    @Test
    fun markListedFailureIsReported() {
        seed(item("a", sku = "HAS-SKU"))
        dir.setWritable(false)
        val canStillWrite = dir.canWrite()
        dir.setWritable(true)
        assumeFalse("この環境ではディレクトリを書き込み禁止にできない", canStillWrite)
        submitHandler = { _, _ ->
            dir.setWritable(false)
            json(ACCEPTED)
        }
        val result = runAll(newCoordinator(), "a")
        dir.setWritable(true)
        assertEquals(0, result.successCount)
        assertEquals(
            listOf(BulkListingCoordinator.Failure("商品a", "出品は受理されましたが、端末への保存に失敗しました。")),
            result.failures,
        )
        assertFalse(byId("a").isListed)
    }

    @Test
    fun skuChangedAfterSnapshotIsNotSent() {
        seed(item("a"), item("b"))
        // 制限の確認の通信中に、別の操作(仕入れフォームなど)で SKU が入る。
        restrictionsHandler = { asin ->
            if (asin == "B0a") runBlocking { store.update("a") { it.copy(sku = "CHANGED-1") } }
            json("""{"restricted":false}""")
        }
        val result = runAll(newCoordinator(), "a", "b")
        assertEquals(1, result.successCount)
        assertEquals(
            listOf(BulkListingCoordinator.Failure("商品a", "商品の内容が変更されました。もう一度出品してください。")),
            result.failures,
        )
        assertFalse(result.aborted)
        assertFalse(events.contains(submitFor("a")))
        assertEquals("CHANGED-1", byId("a").sku)
        assertTrue(byId("b").isListed)
    }

    @Test
    fun itemRemovedBeforeRereadIsSkippedWhenSkuAlreadyExists() {
        // 元から SKU がある項目: SKU の保存(update)は通らず、読み直しの分岐で消えていることに気づく。
        seed(item("a", sku = "HAS-SKU"), item("b"))
        restrictionsHandler = { asin ->
            if (asin == "B0a") runBlocking { store.remove(setOf("a")) }
            json("""{"restricted":false}""")
        }
        val result = runAll(newCoordinator(), "a", "b")
        assertEquals(1, result.successCount)
        assertTrue(result.failures.isEmpty())
        assertFalse(events.contains(submitFor("a")))
    }

    @Test
    fun unexpectedExceptionAbortsWithResultInsteadOfCrashing() {
        seed(item("a"), item("b"), item("c"))
        var calls = 0
        // 保存の時刻を取る呼び出しで想定外の例外を投げさせる(2 件目)。
        val c = newCoordinator(nowMs = { if (++calls == 2) throw IllegalStateException("SECRET-asin-B0b") else NOW })
        val result = runAll(c, "a", "b", "c")
        assertEquals(1, result.successCount)
        // 出品の POST を送ったあと(受理された後の保存の途中)なので、「失敗」ではなく「確認できていません」と伝える。
        assertEquals(
            listOf(BulkListingCoordinator.Failure("商品b", UNEXPECTED_AFTER_SEND)),
            result.failures,
        )
        assertFalse(byId("b").isListed)
        assertNotNull(byId("b").sku)
        assertEquals(byId("b").sku, byId("b").unconfirmedSubmitSku)
        assertTrue(result.aborted)
        assertEquals(1, result.notRunCount)
        assertFalse(result.summaryText.contains("SECRET"))
        assertFalse(events.any { it.endsWith("B0c") })
        assertNull(c.progress.value)
        // 結果を閉じれば、次を始められる。
        c.acknowledgeResult()
        assertTrue(c.canStart)
    }

    /** 武装すると、ディスク書き込み用の切り替えで想定外の例外を投げる(SKU の保存 = 出品の POST の前に起こすため)。 */
    private class ArmedDispatcher : kotlinx.coroutines.CoroutineDispatcher() {
        @Volatile var armed = false
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            if (armed) throw IllegalStateException("SECRET-sku")
            block.run()
        }
    }

    @Test
    fun unexpectedExceptionBeforeSubmitIsPlainFailureAndAborts() {
        val io = ArmedDispatcher()
        store = PurchaseListStore(File(tmp.root, "armed_list"), storePrefs, Analytics(RecordingSink()), review, io, zone)
        runBlocking { store.load() }
        seed(item("a"), item("b"))
        io.armed = true
        val result = runAll(newCoordinator(), "a", "b")
        assertEquals(listOf(BulkListingCoordinator.Failure("商品a", "予期しないエラーが発生しました。")), result.failures)
        assertTrue(result.aborted)
        assertEquals(1, result.notRunCount)
        assertFalse(events.any { it.startsWith("S:") })
        assertFalse(result.summaryText.contains("SECRET"))
    }

    // ---- 出品結果が未確認の印 ----

    private fun sentSku(index: Int = 0) = submitBodies[index].getValue("sku").jsonPrimitive.content

    @Test
    fun marksUnconfirmedBeforeSubmit() {
        seed(item("a"), item("b", sku = "MY-B"))
        val seen = CopyOnWriteArrayList<Pair<String, String?>>()
        submitHandler = { asin, body ->
            val id = asin.removePrefix("B0")
            seen += body.getValue("sku").jsonPrimitive.content to store.items.value.first { it.id == id }.unconfirmedSubmitSku
            json(ACCEPTED)
        }
        runAll(newCoordinator(), "a", "b")
        assertEquals(2, seen.size)
        for ((sent, marker) in seen) assertEquals(sent, marker)
        assertEquals("MY-B", seen[1].first)
    }

    @Test
    fun acceptedClearsUnconfirmedAndMarksListed() {
        seed(item("a"))
        val result = runAll(newCoordinator(), "a")
        assertEquals(1, result.successCount)
        val a = byId("a")
        assertTrue(a.isListed)
        assertEquals(sentSku(), a.listedSku)
        assertNull(a.unconfirmedSubmitSku)
    }

    @Test
    fun invalidResponseClearsUnconfirmed() {
        seed(item("a"), item("b", sku = "MY-B"))
        submitHandler = { _, _ -> json("""{"status":"invalid","issues":[{"message":"価格が不正です"}]}""") }
        val result = runAll(newCoordinator(), "a", "b")
        assertEquals(2, result.failures.size)
        assertEquals("価格が不正です", result.failures[0].reason)
        for (id in listOf("a", "b")) {
            assertFalse(byId(id).isListed)
            assertNull(byId(id).unconfirmedSubmitSku)
        }
        assertEquals(sentSku(0), byId("a").sku)
        assertEquals("MY-B", byId("b").sku)
    }

    @Test
    fun unknownStatusKeepsUnconfirmed() {
        seed(item("a"), item("b"))
        submitHandler = { asin, _ -> if (asin == "B0a") json("""{"status":"WHATEVER"}""") else json("""{"submissionId":"x"}""") }
        val result = runAll(newCoordinator(), "a", "b")
        assertEquals(2, result.failures.size)
        assertEquals(sentSku(0), byId("a").unconfirmedSubmitSku)
        assertEquals(sentSku(1), byId("b").unconfirmedSubmitSku)
        assertFalse(byId("a").isListed)
    }

    @Test
    fun timeoutKeepsUnconfirmed() {
        seed(item("a", sku = "MY-A"))
        submitHandler = { _, _ -> MockResponse.Builder().code(200).body(ACCEPTED).headersDelay(3, TimeUnit.SECONDS).build() }
        runAll(newCoordinator(submitTimeoutMs = 300), "a")
        assertFalse(byId("a").isListed)
        assertEquals("MY-A", byId("a").unconfirmedSubmitSku)
    }

    @Test
    fun disconnectAfterSendKeepsUnconfirmed() {
        seed(item("a"))
        submitHandler = { _, _ -> MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() }
        val result = runAll(newCoordinator(), "a")
        assertEquals(ListingErrorText.RESULT_UNKNOWN_DISCONNECTED, result.failures.single().reason)
        assertEquals(sentSku(), byId("a").unconfirmedSubmitSku)
    }

    @Test
    fun connectionRefusedOnSubmitClearsUnconfirmed() {
        seed(item("a"))
        restrictionsHandler = { _ ->
            coordinatorSettings.setServerURLString("http://127.0.0.1:1/")
            json("""{"restricted":false}""")
        }
        val result = runAll(newCoordinator(), "a")
        assertTrue(result.aborted)
        assertNotNull(byId("a").sku)
        assertNull(byId("a").unconfirmedSubmitSku)
    }

    @Test
    fun http502KeepsUnconfirmed() {
        seed(item("a"))
        submitHandler = { _, _ -> json("""{"error":"listing_failed","message":"Amazon側の理由"}""", 502) }
        val result = runAll(newCoordinator(), "a")
        assertEquals("Amazonでの処理に失敗しました(Amazon側の理由)", result.failures.single().reason)
        assertEquals(sentSku(), byId("a").unconfirmedSubmitSku)
    }

    @Test
    fun http400And401And503ClearUnconfirmed() {
        seed(item("a"), item("b"), item("c"), item("d"), item("e"))
        val statuses = mapOf("B0a" to 400, "B0b" to 401, "B0c" to 503, "B0d" to 403, "B0e" to 429)
        submitHandler = { asin, _ -> json("""{"error":"x","message":"理由"}""", statuses.getValue(asin)) }
        val c = newCoordinator()
        for (id in listOf("a", "b", "c", "d", "e")) {
            runAll(c, id)
            c.acknowledgeResult()
        }
        for (id in listOf("a", "b", "c", "d", "e")) {
            assertNotNull(byId(id).sku)
            assertNull(id, byId(id).unconfirmedSubmitSku)
            assertFalse(byId(id).isListed)
        }
    }

    @Test
    fun nonJsonGatewayStatusKeepsUnconfirmedAndAborts() {
        seed(item("a"), item("b"))
        submitHandler = { _, _ -> json("<html>Service Unavailable</html>", 503) }
        val result = runAll(newCoordinator(), "a", "b")
        assertTrue(result.aborted)
        assertEquals(
            "サーバーエラーが発生しました(503)。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。",
            result.failures.single().reason,
        )
        assertEquals(sentSku(0), byId("a").unconfirmedSubmitSku)
        assertEquals(1, result.notRunCount)
    }

    @Test
    fun resubmitWithDifferentSkuIsBlockedAndKeepsMarker() {
        seed(item("a", sku = "B-SKU").copy(unconfirmedSubmitSku = "A-SKU"), item("b"))
        val result = runAll(newCoordinator(), "a", "b")
        assertEquals(
            BulkListingCoordinator.Failure("商品a", "前回の出品結果を確認できていません。SKUを前回の値に戻してから、もう一度出品してください。"),
            result.failures.single(),
        )
        assertFalse(result.aborted)
        assertEquals(1, result.successCount)
        assertTrue(events.none { it == submitFor("a") })
        assertEquals("A-SKU", byId("a").unconfirmedSubmitSku)
        assertEquals("B-SKU", byId("a").sku)
        assertTrue(byId("b").isListed)
    }

    @Test
    fun markerSetByAnotherOperationIsNotOverwritten() {
        seed(item("a", sku = "B-SKU"))
        // 制限の確認の通信中に、別の操作で前回の印(別の SKU)が付く。
        restrictionsHandler = { _ ->
            runBlocking { store.update("a") { it.copy(unconfirmedSubmitSku = "A-SKU") } }
            json("""{"restricted":false}""")
        }
        val result = runAll(newCoordinator(), "a")
        assertEquals("商品の内容が変更されました。もう一度出品してください。", result.failures.single().reason)
        assertTrue(events.none { it.startsWith("S:") })
        assertEquals("A-SKU", byId("a").unconfirmedSubmitSku)
    }

    @Test
    fun duplicateOfAnotherUnconfirmedMarkerIsBlockedOnlyWhenPreventing() {
        seed(item("a", sku = "DUP-1").copy(unconfirmedSubmitSku = "DUP-1"), item("b", sku = "DUP-1"))
        val result = runAll(newCoordinator(), "b")
        assertEquals("SKUが重複しています(出品結果が未確認の商品と同じSKU)", result.failures.single().reason)
        assertTrue(events.none { it.startsWith("S:") })
        listing.setPreventDuplicateSku(false)
        val c = newCoordinator()
        val off = runAll(c.also { it.acknowledgeResult() }, "b")
        assertEquals(1, off.successCount)
    }

    @Test
    fun http500ReportsUnknownAndKeeps() {
        seed(item("a"), item("b"))
        submitHandler = { asin, _ -> if (asin == "B0a") json("""{"error":"x","message":"内部"}""", 500) else json(ACCEPTED) }
        val result = runAll(newCoordinator(), "a", "b")
        assertFalse(result.aborted)
        assertEquals(
            "サーバーエラーが発生しました(500)。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。",
            result.failures.single().reason,
        )
        assertEquals(sentSku(0), byId("a").unconfirmedSubmitSku)
        assertTrue(byId("b").isListed)
    }

    @Test
    fun undecodable200ReportsUnknownAndKeeps() {
        seed(item("a"))
        submitHandler = { _, _ -> json("<html>not json</html>") }
        val result = runAll(newCoordinator(), "a")
        assertEquals(ListingErrorText.RESULT_UNKNOWN_BAD_RESPONSE, result.failures.single().reason)
        assertEquals(sentSku(), byId("a").unconfirmedSubmitSku)
        assertFalse(byId("a").isListed)
    }

    @Test
    fun markerSaveFailureDoesNotSubmit() {
        seed(item("a", sku = "MY-A"), item("b", sku = "MY-B"))
        dir.setWritable(false)
        assumeFalse("この環境ではディレクトリを書き込み禁止にできない", dir.canWrite())
        val result = runAll(newCoordinator(), "a", "b")
        dir.setWritable(true)
        val reason = "SKUを端末に保存できませんでした。端末の空き容量を確認して、もう一度お試しください。"
        assertEquals(listOf(BulkListingCoordinator.Failure("商品a", reason), BulkListingCoordinator.Failure("商品b", reason)), result.failures)
        assertFalse(result.aborted)
        assertTrue(events.none { it.startsWith("S:") })
        assertNull(byId("a").unconfirmedSubmitSku)
    }

    @Test
    fun rerunAfterUnknownUsesSameSkuAndClears() {
        seed(item("a"))
        var attempts = 0
        submitHandler = { _, _ ->
            if (attempts++ == 0) MockResponse.Builder().code(200).body(ACCEPTED).headersDelay(3, TimeUnit.SECONDS).build() else json(ACCEPTED)
        }
        val c = newCoordinator(submitTimeoutMs = 300)
        runAll(c, "a")
        val first = sentSku(0)
        assertEquals(first, byId("a").unconfirmedSubmitSku)
        c.acknowledgeResult()
        val second = runAll(c, "a")
        assertEquals(1, second.successCount)
        assertEquals(first, sentSku(1))
        assertEquals(first, byId("a").listedSku)
        assertNull(byId("a").unconfirmedSubmitSku)
    }

    // ---- 始める条件 ----

    @Test
    fun startGuards() {
        seed(item("a"), item("b"))
        // 空のリスト。
        val c = newCoordinator()
        assertFalse(c.start(emptyList()))
        assertTrue(c.canStart)
        // 実行中の 2 回目。
        assertTrue(c.start(listOf("a")))
        assertFalse(c.canStart)
        assertFalse(c.start(listOf("b")))
        main.settleUntil(http) { c.result.value != null }
        assertEquals(listOf(restrictedFor("a"), submitFor("a")), events.toList())
        // 結果の表示中。
        assertFalse(c.canStart)
        assertFalse(c.start(listOf("b")))
        assertEquals(2, events.size)
        // 閉じれば始められる。
        c.acknowledgeResult()
        assertTrue(c.canStart)
        events.clear()
        // Pro でない。
        pro = false
        val notPro = newCoordinator()
        assertFalse(notPro.canStart)
        assertFalse(notPro.start(listOf("b")))
        // 出品できる状態でない。
        pro = true
        linked = false
        val notLinked = newCoordinator()
        assertFalse(notLinked.canStart)
        assertFalse(notLinked.start(listOf("b")))
        main.settle(http)
        assertTrue(events.isEmpty())
    }

    // ---- 結果の確認と計測 ----

    @Test
    fun acknowledgeRecordsOnlyFullSuccess() {
        val countKey = "review.bulkListingSuccessCount"
        // 全件成功。
        seed(item("a"), item("b"))
        val c = newCoordinator()
        runAll(c, "a", "b")
        assertTrue(c.acknowledgeResult())
        assertNull(c.result.value)
        assertEquals(listOf("bulk_listing_succeeded" to mapOf<String, Any>("count" to 2)), coordSink.events.toList())
        assertEquals(1, storePrefs.getInt(countKey))

        // 失敗あり。
        seed(item("f", price = null))
        runAll(c, "f")
        assertFalse(c.acknowledgeResult())
        assertNull(c.result.value)

        // 中断。
        seed(item("g"))
        restrictionsHandler = { json("""{"error":"x","message":"y"}""", 503) }
        val aborted = runAll(c, "g")
        assertTrue(aborted.aborted)
        assertFalse(c.acknowledgeResult())
        restrictionsHandler = { json("""{"restricted":false}""") }

        // 全件飛ばし(成功 0)。
        val skipped = runAll(c, "a")
        assertEquals(BulkListingCoordinator.Result(0, emptyList(), 0, false), skipped)
        assertFalse(skipped.isFullSuccess)
        assertFalse(c.acknowledgeResult())
        assertNull(c.result.value)

        assertEquals(1, coordSink.events.size)
        assertEquals(1, storePrefs.getInt(countKey))
    }

    @Test
    fun analyticsCarryOnlyCount() {
        seed(item("a", sku = "SECRET-SKU-9", title = "秘密の商品名", price = 4321))
        val c = newCoordinator()
        runAll(c, "a")
        c.acknowledgeResult()
        val event = coordSink.events.single()
        assertEquals("bulk_listing_succeeded", event.first)
        assertEquals(setOf("count"), event.second.keys)
        val dump = event.toString()
        for (secret in listOf("B0a", "SECRET-SKU-9", "秘密の商品名", "4321")) assertFalse(dump.contains(secret))
    }

    @Test
    fun summaryTextFormat() {
        assertEquals("成功2件・失敗0件", BulkListingCoordinator.Result(2, emptyList(), 0, false).summaryText)
        val failures = listOf(BulkListingCoordinator.Failure("題A", "理由A"), BulkListingCoordinator.Failure("題B", "理由B"))
        assertEquals(
            "成功1件・失敗2件\n\n題A: 理由A\n題B: 理由B",
            BulkListingCoordinator.Result(1, failures, 0, false).summaryText,
        )
        assertEquals(
            "成功0件・失敗1件\n通信または認証のエラーのため、残り3件は実行していません。\n\n題A: 理由A",
            BulkListingCoordinator.Result(0, failures.take(1), 3, true).summaryText,
        )
        assertEquals(
            "成功0件・失敗1件\n\n題A: 理由A",
            BulkListingCoordinator.Result(0, failures.take(1), 0, true).summaryText,
        )
        assertEquals("出品が完了しました", BulkListingCoordinator.Result(1, emptyList(), 0, false).title)
        assertEquals("出品を中断しました", BulkListingCoordinator.Result(1, emptyList(), 0, true).title)
    }

    private companion object {
        const val NOW = 1_800_000_500_000L
        const val UNEXPECTED_AFTER_SEND =
            "予期しないエラーが発生しました。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。"
        const val ACCEPTED = """{"status":"ACCEPTED","submissionId":"s1"}"""
    }
}
