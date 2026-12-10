package jp.sellira.sellerlens.link

import jp.sellira.sellerlens.store.SecretValue
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 復号した Amazon 連携の値。`toString` は値を伏せる。 */
data class SpApiCredentials(val refreshToken: String, val sellerId: String) {
    override fun toString(): String = "SpApiCredentials(...)"
}

/** 連携の戻り URL(`barcodesedori://spapi-auth?v=2&epk=…&iv=…&ct=…`)の解析結果。 */
sealed interface SpApiAuthCallback {
    /** スキームか authority が違う(userinfo・ポート付きも含む)。 */
    data object NotOurs : SpApiAuthCallback

    /** 自分宛てだが受け付けない形。 */
    data object Rejected : SpApiAuthCallback

    class Encrypted(val epk: ByteArray, val iv: ByteArray, val ct: ByteArray) : SpApiAuthCallback {
        override fun toString(): String = "Encrypted(...)"
    }

    companion object {
        private const val SCHEME = "barcodesedori"
        private const val HOST = "spapi-auth"
        private val ALLOWED = setOf("v", "epk", "iv", "ct")

        fun parse(url: String): SpApiAuthCallback {
            val uri = try {
                URI(url)
            } catch (_: Exception) {
                return NotOurs
            }
            if (uri.scheme?.lowercase() != SCHEME || uri.rawAuthority?.lowercase() != HOST) return NotOurs

            val query = uri.rawQuery ?: return Rejected
            val params = HashMap<String, String>()
            for (part in query.split('&')) {
                val eq = part.indexOf('=')
                if (eq <= 0) return Rejected
                val name = part.substring(0, eq)
                if (name !in ALLOWED || params.put(name, part.substring(eq + 1)) != null) return Rejected
            }
            if (params["v"] != "2") return Rejected
            val epk = SpApiAuthCrypto.base64UrlDecode(params["epk"] ?: return Rejected) ?: return Rejected
            val iv = SpApiAuthCrypto.base64UrlDecode(params["iv"] ?: return Rejected) ?: return Rejected
            val ct = SpApiAuthCrypto.base64UrlDecode(params["ct"] ?: return Rejected) ?: return Rejected
            if (epk.size != 65 || epk[0].toInt() != 0x04) return Rejected
            if (iv.size != 12) return Rejected
            if (ct.size !in 17..4096) return Rejected
            return Encrypted(epk, iv, ct)
        }

        fun credentials(plaintext: ByteArray): SpApiCredentials? {
            val obj = try {
                Json.parseToJsonElement(String(plaintext, Charsets.UTF_8)) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: return null
            fun field(name: String): String? {
                val p = obj[name] as? JsonPrimitive ?: return null
                if (!p.isString) return null
                return SecretValue.normalize(p.content)
            }
            val token = field("refresh_token") ?: return null
            val seller = field("selling_partner_id") ?: return null
            return SpApiCredentials(token, seller)
        }
    }
}
