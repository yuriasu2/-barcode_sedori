package jp.sellira.sellerlens.models

import jp.sellira.sellerlens.api.apiJson
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsDecodingTest {
    private inline fun <reified T> assertDecodeFails(json: String) {
        try {
            val decoded = apiJson.decodeFromString<T>(json)
            fail("読み取りに失敗するはず: $decoded")
        } catch (_: SerializationException) {
            // 期待どおり
        }
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/fixtures/$name")) { "fixture $name が無い" }
            .bufferedReader().use { it.readText() }

    @Test
    fun decodesKeepaRouteSearch() {
        val r = apiJson.decodeFromString<SearchResult>(fixture("search-keepa.json"))
        assertEquals(CodeType.ISBN, r.codeType)
        assertEquals("B000000001", r.asin)
        assertEquals(12345, r.salesRank)
        assertEquals(1500, r.prices?.new)
        assertNull(r.prices?.cart)
        assertNull(r.prices?.points?.cart)
        assertEquals(15.0, r.feeInfo?.referralFeePercent ?: -1.0, 0.0)
        assertEquals(true, r.feeInfo?.hasClosingFee)
        assertEquals(1850, r.landedPrices?.new)
        assertEquals(1150, r.landedPrices?.used)
        assertEquals(1980, r.profitInputs?.listPrice)
        assertEquals(5, r.profitInputs?.sellerCounts?.new)
        assertEquals(1210.5, r.profitInputs?.breakEven?.new ?: -1.0, 0.0)
        assertNull(r.profitInputs?.breakEven?.used)
        assertEquals(2, r.quota?.unitsRemaining)
        assertEquals(true, r.quota?.adAvailable)
        assertNull(r.offers)
        assertNull(r.modelNumber)
        assertNull(r.keepaDebug)
        assertEquals("keepa", r.source)
    }

    @Test
    fun decodesSpapiRouteSearch() {
        val r = apiJson.decodeFromString<SearchResult>(fixture("search-spapi.json"))
        assertEquals(CodeType.JAN, r.codeType)
        assertEquals("TEST-1234", r.modelNumber)
        assertEquals("spapi", r.offers?.source)
        assertEquals(1700, r.offers?.referencePrice)
        val offer = r.offers?.new?.single()
        assertEquals("new", offer?.condition)
        assertEquals(true, offer?.isBuyBox)
        assertEquals(false, offer?.isAmazon)
        assertNull(offer?.sameCount)
        assertEquals(350, r.offers?.used?.single()?.shipping)
        assertEquals(1300.0, r.profitInputs?.breakEven?.used ?: -1.0, 0.0)
        assertNull(r.feeInfo)
        assertNull(r.landedPrices)
        assertNull(r.quota)
    }

    @Test
    fun decodesKeepaDebugFromUnderscoreKey() {
        val json = """
            {"codeType":"jan","_keepaDebug":{"bypass":"cache","waitedMs":0,"allowed":true,"reason":null,
             "snapshot":{"tokensEstimate":12.5,"capacity":60,"consumeRatePerMin":3,"refillPerMin":5}}}
        """.trimIndent()
        val r = apiJson.decodeFromString<SearchResult>(json)
        val d = checkNotNull(r.keepaDebug)
        assertEquals("cache", d.bypass)
        assertEquals(0, d.waitedMs)
        assertTrue(d.allowed)
        assertEquals(12.5, d.snapshot?.tokensEstimate ?: -1.0, 0.0)
        assertEquals(60, d.snapshot?.capacity)
        // GraphData側の _keepaDebug も同じ
        val g = apiJson.decodeFromString<GraphData>(
            """{"series":{"amazon":[],"new":[],"used":[],"rank":[]},
                "_keepaDebug":{"waitedMs":10,"allowed":false,"reason":"exhausted"}}""",
        )
        assertEquals("exhausted", g.keepaDebug?.reason)
    }

    @Test
    fun unknownFieldsAreIgnored() { // Review Focus 4
        val json = """
            {"codeType":"jan","asin":"B000000009","futureField":{"a":1},
             "prices":{"new":100,"extra":true,"points":{"new":1,"zzz":2}},
             "quota":{"unitsRemaining":1,"newThing":"x"}}
        """.trimIndent()
        val r = apiJson.decodeFromString<SearchResult>(json)
        assertEquals("B000000009", r.asin)
        assertEquals(100, r.prices?.new)
        assertEquals(1, r.quota?.unitsRemaining)
    }

    @Test
    fun missingOptionalFieldsBecomeNull() { // Review Focus 4
        val r = apiJson.decodeFromString<SearchResult>("""{"codeType":"unresolved"}""")
        assertEquals(CodeType.UNRESOLVED, r.codeType)
        assertNull(r.asin)
        assertNull(r.title)
        assertNull(r.salesRank)
        assertNull(r.prices)
        assertNull(r.offers)
        assertNull(r.profitInputs)
        assertNull(r.quota)
        assertNull(r.keepaDebug)
        assertNull(r.feeInfo)
        assertNull(r.landedPrices)
    }

    @Test
    fun codeTypeIsRequiredLikeIos() {
        assertDecodeFails<SearchResult>("""{"asin":"B000000009"}""")
    }

    @Test
    fun unknownCodeTypeBecomesUnresolved() { // Review Focus 4
        val r = apiJson.decodeFromString<SearchResult>("""{"codeType":"instore-v9","asin":"B000000009"}""")
        assertEquals(CodeType.UNRESOLVED, r.codeType)
        assertEquals("B000000009", r.asin)
        assertEquals(CodeType.ISBN, apiJson.decodeFromString<SearchResult>("""{"codeType":"isbn"}""").codeType)
        assertEquals(CodeType.JAN, apiJson.decodeFromString<SearchResult>("""{"codeType":"jan"}""").codeType)
    }

    @Test
    fun quotaInfoDecodesEveryShape() {
        val pro = apiJson.decodeFromString<QuotaInfo>("""{"unlimited":true,"reason":"pro"}""")
        assertEquals(true, pro.unlimited)
        assertNull(pro.unitsRemaining)

        val normal = apiJson.decodeFromString<QuotaInfo>(
            """{"unitsRemaining":0,"baseRemaining":0,"unitsUsed":3,"adGrantsToday":1,"adAvailable":false,
                "capReached":true,"limit":3,
                "limits":{"baseDailyUnits":3,"unitsPerAd":1,"maxDailyUnits":10}}""",
        )
        assertEquals(0, normal.unitsRemaining)
        assertEquals(true, normal.capReached)
        assertEquals(10, normal.limits?.maxDailyUnits)
        assertEquals(1, normal.limits?.unitsPerAd)

        val unknown = apiJson.decodeFromString<QuotaInfo>("""{"unknown":true}""")
        assertEquals(true, unknown.unknown)

        val empty = apiJson.decodeFromString<QuotaInfo>("{}")
        assertNull(empty.unitsRemaining)
        assertNull(empty.unlimited)
        assertNull(empty.unknown)
        assertNull(empty.limits)
    }

    @Test
    fun adsSlotsAllowNullAndBothTypes() {
        val ads = apiJson.decodeFromString<AdsResponse>(fixture("ads.json"))
        assertEquals(3, ads.version)
        assertEquals(3, ads.slots.size)
        val admob = ads.slots["banner_home"] as AdSlot.AdMob
        assertEquals("ca-app-pub-0000000000000000/0000000000", admob.slot.unitId)
        assertEquals(AdMobSlot.SizeKind.ADAPTIVE, admob.slot.size)
        assertEquals(AdAudience.ALL, admob.slot.audience)
        val custom = ads.slots["banner_result"] as AdSlot.Custom
        assertEquals("ad-001", custom.slot.id)
        assertEquals(320.0, custom.slot.width, 0.0)
        assertEquals(CustomAdSlot.Fit.FILL, custom.slot.fit)
        assertEquals(AdAudience.FREE, custom.slot.audience)
        assertTrue(ads.slots.containsKey("banner_off"))
        assertNull(ads.slots["banner_off"])
        assertEquals("0000.00000000.00000000.00000000", ads.affiliates["rakuten"])

        val noAffiliates = apiJson.decodeFromString<AdsResponse>("""{"version":0,"slots":{}}""")
        assertTrue(noAffiliates.affiliates.isEmpty())
        val nullAffiliates = apiJson.decodeFromString<AdsResponse>("""{"version":0,"slots":{},"affiliates":null}""")
        assertTrue(nullAffiliates.affiliates.isEmpty())
    }

    @Test
    fun unknownAdTypeFailsDecoding() {
        assertDecodeFails<AdsResponse>("""{"version":1,"slots":{"s":{"type":"video","id":"x"}}}""")
        assertDecodeFails<AdsResponse>("""{"version":1,"slots":{"s":{"id":"x"}}}""")
    }

    @Test
    fun unknownEnumValuesInAdsFailDecodingLikeIos() {
        // iOS の enum(Codable) は未知の rawValue で読み取り失敗になる。Android も同じ。
        assertDecodeFails<AdsResponse>("""{"version":1,"slots":{"s":{"type":"admob","unitId":"u","size":"huge","audience":"all"}}}""")
        assertDecodeFails<AdsResponse>("""{"version":1,"slots":{"s":{"type":"admob","unitId":"u","size":"banner","audience":"pro"}}}""")
    }

    @Test
    fun decodesGraphDataAndNotice() {
        val g = apiJson.decodeFromString<GraphData>(fixture("graph-data.json"))
        assertEquals(2, g.series.amazon.size)
        assertEquals(-1.0, g.series.amazon[1][1], 0.0)
        assertEquals(1400.5, g.series.new[0][1], 0.0)
        assertEquals(1, g.series.newCount.size)
        assertTrue(g.series.collectibleCount.isEmpty())
        assertEquals(1, g.quota?.unitsRemaining)
        assertNull(g.keepaDebug)

        // 旧サーバー: newCount 等のキーが無い(または null)でも読める
        val old = apiJson.decodeFromString<GraphData>(
            """{"series":{"amazon":[],"new":[],"used":[],"rank":[],"newCount":null}}""",
        )
        assertTrue(old.series.newCount.isEmpty())
        assertTrue(old.series.usedCount.isEmpty())
        assertNull(old.quota)
        // amazon 等の必須系列が無ければ iOS 同様に失敗
        assertDecodeFails<GraphData>("""{"series":{"new":[],"used":[],"rank":[]}}""")

        val n = apiJson.decodeFromString<NoticeResponse>(fixture("notice.json")).notice
        assertEquals("notice-001", n?.id)
        assertEquals("warning", n?.level)
        assertNull(n?.url)
        assertNull(apiJson.decodeFromString<NoticeResponse>("""{"notice":null}""").notice)
        assertNull(apiJson.decodeFromString<NoticeResponse>("{}").notice)
        assertNull(apiJson.decodeFromString<ServerNotice>("""{"id":"a","title":"t","body":"b"}""").level)
    }

    @Test
    fun feeInfoAndLandedPricesTolerateMissingFields() {
        val f = apiJson.decodeFromString<FeeInfo>("{}")
        assertNull(f.referralFeePercent)
        assertNull(f.hasClosingFee)
        val l = apiJson.decodeFromString<LandedPrices>("""{"new":100}""")
        assertEquals(100, l.new)
        assertNull(l.used)
    }

    @Test
    fun fractionalNumberInIntFieldFailsLikeIos() {
        // iOS の JSONDecoder も Int 項目に小数(1500.5)が来ると読み取り失敗にする。
        assertDecodeFails<SearchResult>("""{"codeType":"jan","salesRank":1500.5}""")
    }
}
