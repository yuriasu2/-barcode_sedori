package jp.sellira.sellerlens.models

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** 結果カードのリンクボタンの種類。iOS 版 LinkButtonKind と同じ(保存値 `wire` も同じ)。 */
enum class LinkButtonKind(val wire: String, val label: String, val displayName: String) {
    PURCHASE("purchase", "仕", "仕入れリストへ追加"),
    AMAZON("amazon", "a", "Amazon"),
    MERCARI("mercari", "m", "メルカリ"),
    KAKAKU("kakaku", "価", "価格.com"),
    RAKUTEN("rakuten", "R", "楽天市場"),
    YAHOO_SHOPPING("yahooShopping", "Y!", "Yahoo!ショッピング"),
    YAHOO_AUCTION("yahooAuction", "ヤ", "ヤフオク"),
    RAKUMA("rakuma", "R", "ラクマ"),
    KEEPA("keepa", "K", "Keepa"),
    ;

    companion object {
        /** 表示するボタンの数(設定で選ぶ個数)。 */
        private const val SELECTION_SIZE = 4

        val DEFAULT: List<LinkButtonKind> = listOf(PURCHASE, AMAZON, MERCARI, RAKUTEN)

        /** 保存値を読む。null・壊れた JSON・未知の値・4個でない・重複のときは [DEFAULT]。 */
        fun decodeList(stored: String?): List<LinkButtonKind> {
            if (stored == null) return DEFAULT
            val array = try {
                Json.parseToJsonElement(stored) as? JsonArray
            } catch (e: Exception) {
                null
            } ?: return DEFAULT
            val kinds = array.map { element ->
                val primitive = element as? JsonPrimitive
                if (primitive == null || !primitive.isString) return DEFAULT
                entries.firstOrNull { it.wire == primitive.content } ?: return DEFAULT
            }
            return if (kinds.size == SELECTION_SIZE && kinds.toSet().size == SELECTION_SIZE) kinds else DEFAULT
        }

        fun encodeList(kinds: List<LinkButtonKind>): String =
            Json.encodeToString(ListSerializer(String.serializer()), kinds.map { it.wire })

        /** 保存してよい並びか(4個・重複なし)。 */
        internal fun isValidSelection(kinds: List<LinkButtonKind>): Boolean =
            kinds.size == SELECTION_SIZE && kinds.toSet().size == SELECTION_SIZE
    }
}
