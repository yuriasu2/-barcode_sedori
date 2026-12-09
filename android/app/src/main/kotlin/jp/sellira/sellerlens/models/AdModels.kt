package jp.sellira.sellerlens.models

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * GET /api/ads の応答全体。slots の値は null があり得る(その枠は非表示)。
 * affiliates は旧サーバーでキーが無い場合に備え、既定を空にする。
 */
@Serializable
data class AdsResponse(
    val version: Int,
    val slots: Map<String, AdSlot?>,
    val affiliates: Map<String, String> = emptyMap(),
)

/** 広告の表示対象。 */
@Serializable
enum class AdAudience {
    @SerialName("all") ALL,
    @SerialName("free") FREE,
}

/** 広告枠1件の設定。type フィールドで admob / custom を判別する。未知の type は読み取り失敗(iOS と同じ)。 */
@Serializable(with = AdSlotSerializer::class)
sealed class AdSlot {
    data class AdMob(val slot: AdMobSlot) : AdSlot()
    data class Custom(val slot: CustomAdSlot) : AdSlot()
}

/** AdMob バナー枠。 */
@Serializable
data class AdMobSlot(
    val unitId: String,
    val size: SizeKind,
    val audience: AdAudience,
) {
    @Serializable
    enum class SizeKind {
        @SerialName("adaptive") ADAPTIVE,
        @SerialName("banner") BANNER,
        @SerialName("largeBanner") LARGE_BANNER,
        @SerialName("mediumRectangle") MEDIUM_RECTANGLE,
    }
}

/** 自社/ASP のカスタム画像バナー枠。 */
@Serializable
data class CustomAdSlot(
    /** 計測用の広告識別子。 */
    val id: String,
    val imageUrl: String,
    val linkUrl: String,
    val width: Double,
    val height: Double,
    val fit: Fit,
    val audience: AdAudience,
) {
    /** native=画像実寸で中央寄せ、fill=幅いっぱいでアスペクト維持。 */
    @Serializable
    enum class Fit {
        @SerialName("native") NATIVE,
        @SerialName("fill") FILL,
    }
}

object AdSlotSerializer : KSerializer<AdSlot> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("AdSlot")

    override fun deserialize(decoder: Decoder): AdSlot {
        val jsonDecoder = decoder as? JsonDecoder ?: throw SerializationException("JSON 以外は未対応です")
        val obj = jsonDecoder.decodeJsonElement() as? JsonObject
            ?: throw SerializationException("広告枠がオブジェクトではありません")
        val type = (obj["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw SerializationException("広告枠に type がありません")
        return when (type) {
            "admob" -> AdSlot.AdMob(jsonDecoder.json.decodeFromJsonElement(AdMobSlot.serializer(), obj))
            "custom" -> AdSlot.Custom(jsonDecoder.json.decodeFromJsonElement(CustomAdSlot.serializer(), obj))
            else -> throw SerializationException("未知の広告type: $type")
        }
    }

    override fun serialize(encoder: Encoder, value: AdSlot) {
        val jsonEncoder = encoder as? JsonEncoder ?: throw SerializationException("JSON 以外は未対応です")
        val json = jsonEncoder.json
        val (type, body) = when (value) {
            is AdSlot.AdMob -> "admob" to json.encodeToJsonElement(AdMobSlot.serializer(), value.slot)
            is AdSlot.Custom -> "custom" to json.encodeToJsonElement(CustomAdSlot.serializer(), value.slot)
        }
        jsonEncoder.encodeJsonElement(
            buildJsonObject {
                put("type", type)
                (body as? JsonObject)?.forEach { (k, v) -> put(k, v) }
            },
        )
    }
}
