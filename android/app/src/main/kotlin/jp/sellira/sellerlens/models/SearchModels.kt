package jp.sellira.sellerlens.models

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * バーコード種別。サーバーが自動判定して返す。
 * iOS は未知の値で読み取り失敗になるが、Android では検索全体を失敗にせず [UNRESOLVED] として読む。
 */
@Serializable(with = CodeTypeSerializer::class)
enum class CodeType(val wire: String) {
    ISBN("isbn"),
    JAN("jan"),
    UNRESOLVED("unresolved"),
}

object CodeTypeSerializer : KSerializer<CodeType> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("CodeType", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): CodeType {
        val value = decoder.decodeString()
        return CodeType.entries.firstOrNull { it.wire == value } ?: CodeType.UNRESOLVED
    }

    override fun serialize(encoder: Encoder, value: CodeType) = encoder.encodeString(value.wire)
}

/** GET /api/search?code= のポイント情報 */
@Serializable
data class SearchPoints(
    val cart: Int? = null,
    val new: Int? = null,
    val used: Int? = null,
)

/** GET /api/search?code= の価格情報 */
@Serializable
data class SearchPrices(
    val cart: Int? = null,
    val new: Int? = null,
    val used: Int? = null,
    val points: SearchPoints? = null,
)

/** GET /api/search の利益アラート用素材。旧サーバーではキーごと無いため null。 */
@Serializable
data class ProfitInputs(
    val listPrice: Int? = null,
    val sellerCounts: ConditionCounts? = null,
    val breakEven: ConditionBreakEven? = null,
) {
    @Serializable
    data class ConditionCounts(val new: Int? = null, val used: Int? = null)

    /** breakEven はサーバーが小数で返すため Double(iOS と同じ)。 */
    @Serializable
    data class ConditionBreakEven(val new: Double? = null, val used: Double? = null)
}

/** GET /api/search?code= レスポンス */
@Serializable
data class SearchResult(
    val codeType: CodeType,
    val asin: String? = null,
    val title: String? = null,
    val isbn13: String? = null,
    val imageUrl: String? = null,
    val salesRank: Int? = null,
    /** 発売日(ISO 日付文字列、例: "2019-05-30")。 */
    val releaseDate: String? = null,
    /** 型番(SP-API 経路のみ)。 */
    val modelNumber: String? = null,
    val prices: SearchPrices? = null,
    /** オファー取得元("spapi" 等)。 */
    val source: String? = null,
    /** SP-API 経路のみ同梱されるオファー一覧。 */
    val offers: OffersResult? = null,
    val profitInputs: ProfitInputs? = null,
    /** 無料枠ユニットの残量。Pro・SP-API 連携済みには付かない。 */
    val quota: QuotaInfo? = null,
    /** Keepa スロットルのデバッグ情報。サーバー側キー名は "_keepaDebug"。 */
    @SerialName("_keepaDebug") val keepaDebug: KeepaDebugInfo? = null,
    /** Keepa 経路のみ: 手数料概算用のカテゴリ情報。 */
    val feeInfo: FeeInfo? = null,
    /** Keepa 経路のみ: 送料込みの新品/中古最安値。 */
    val landedPrices: LandedPrices? = null,
)

/** Keepa スロットルの内部状態デバッグ情報(開発者向け)。 */
@Serializable
data class KeepaDebugInfo(
    val bypass: String? = null,
    val waitedMs: Int,
    val allowed: Boolean,
    val reason: String? = null,
    val snapshot: Snapshot? = null,
) {
    @Serializable
    data class Snapshot(
        val tokensEstimate: Double,
        val capacity: Int,
        val consumeRatePerMin: Int,
        val refillPerMin: Int,
    )
}

/** POST /api/keepa-throttle-demo/seed の応答(開発者向けデモモード)。 */
@Serializable
data class KeepaThrottleDemoSeedResult(
    val ok: Boolean,
    val snapshot: KeepaDebugInfo.Snapshot? = null,
)

/** POST /api/admin/quota-reset の応答(開発者向け)。 */
@Serializable
data class AdminQuotaResetResult(
    val ok: Boolean,
    val quota: QuotaInfo,
)

/**
 * 無料枠ユニットモデルの残量情報。/api/search・/api/graph-data・/api/quota が返す。
 * サーバーが状況により形の異なる JSON を返し得るため、全項目を省略可能にしている。
 */
@Serializable
data class QuotaInfo(
    val unitsRemaining: Int? = null,
    val baseRemaining: Int? = null,
    val unitsUsed: Int? = null,
    val adGrantsToday: Int? = null,
    val adAvailable: Boolean? = null,
    val capReached: Boolean? = null,
    val limit: Int? = null,
    /** Pro・deviceId 無し等、無制限のとき true。 */
    val unlimited: Boolean? = null,
    /** サーバー障害等で残量が不明のとき true。 */
    val unknown: Boolean? = null,
    /** 現在サーバーが適用している無料枠の設定値。GET /api/quota の応答にのみ含まれる。 */
    val limits: QuotaLimitsInfo? = null,
)

/** 無料枠ユニットモデルの3設定。 */
@Serializable
data class QuotaLimitsInfo(
    val baseDailyUnits: Int? = null,
    val unitsPerAd: Int? = null,
    val maxDailyUnits: Int? = null,
)

/** サーバーエラーレスポンス({"error": "..."} 形式にも対応できるよう緩めに定義)。 */
@Serializable
data class APIErrorResponse(
    val error: String? = null,
    val message: String? = null,
)

/** GET /api/spapi/test レスポンス */
@Serializable
data class SpApiTestResult(
    val ok: Boolean,
    val message: String? = null,
)

/** GET /api/keepa-test レスポンス */
@Serializable
data class KeepaTestResult(
    val ok: Boolean,
    val tokensLeft: Int? = null,
    val message: String? = null,
)
