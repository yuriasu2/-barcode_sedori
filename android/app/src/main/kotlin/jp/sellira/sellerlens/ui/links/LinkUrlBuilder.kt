package jp.sellira.sellerlens.ui.links

import jp.sellira.sellerlens.models.LinkButtonKind
import java.nio.charset.Charset

/**
 * リンクボタンの URL 組み立て。iOS 版 ResultCardActionButtons と同じ宛先。
 * 検索語は、半角英数字と `- . _ ~` 以外をすべて `%XX` にする(iOS は `&` `+` などを素通しにして
 * 検索語が途中で切れるため、Android は切れない側に直している)。
 */
object LinkUrlBuilder {
    private val SHIFT_JIS: Charset = Charset.forName("windows-31j")

    /** 型番優先の設定が ON で型番が空白だけでないときは型番(原文のまま)、それ以外はタイトル。 */
    fun searchKeyword(title: String?, modelNumber: String?, byModelNumber: Boolean): String? {
        if (byModelNumber && modelNumber != null && modelNumber.isNotBlank()) return modelNumber
        return title
    }

    /**
     * [LinkButtonKind.PURCHASE] と、ASIN・検索語が足りないときは null。
     * [rakutenAffiliateId] は楽天市場だけに使い、前後の空白を除いて空でなければアフィリエイトのリンクにする。
     */
    fun url(kind: LinkButtonKind, asin: String?, keyword: String?, rakutenAffiliateId: String? = null): String? = when (kind) {
        LinkButtonKind.PURCHASE -> null
        LinkButtonKind.AMAZON -> asin?.let { "https://www.amazon.co.jp/dp/$it/ref=olp-opf-redir?aod=1" }
        LinkButtonKind.KEEPA -> asin?.let { "https://keepa.com/#!product/5-$it" }
        LinkButtonKind.MERCARI -> keyword?.let { "https://jp.mercari.com/search?keyword=${encode(it, Charsets.UTF_8)}" }
        LinkButtonKind.RAKUTEN -> keyword?.let { rakutenUrl(it, rakutenAffiliateId) }
        LinkButtonKind.YAHOO_SHOPPING -> keyword?.let { "https://shopping.yahoo.co.jp/search?p=${encode(it, Charsets.UTF_8)}" }
        LinkButtonKind.YAHOO_AUCTION -> keyword?.let { "https://auctions.yahoo.co.jp/search/search?p=${encode(it, Charsets.UTF_8)}" }
        LinkButtonKind.RAKUMA -> keyword?.let { "https://fril.jp/s?query=${encode(it, Charsets.UTF_8)}" }
        LinkButtonKind.KAKAKU -> keyword?.let { "https://kakaku.com/search_results/${encode(it, SHIFT_JIS)}/" }
    }

    private fun rakutenUrl(keyword: String, affiliateId: String?): String {
        val searchUrl = "https://search.rakuten.co.jp/search/mall/${encode(keyword, Charsets.UTF_8)}/"
        val id = affiliateId?.trim()
        if (id.isNullOrEmpty()) return searchUrl
        val target = encode(searchUrl, Charsets.UTF_8)
        return "https://hb.afl.rakuten.co.jp/hgc/$id/?pc=$target&m=$target"
    }

    /** 押せるボタンか。仕入れは [purchaseEnabled] が true で ASIN があるときだけ。 */
    fun isVisible(kind: LinkButtonKind, asin: String?, keyword: String?, purchaseEnabled: Boolean): Boolean = when (kind) {
        LinkButtonKind.PURCHASE -> purchaseEnabled && asin != null
        LinkButtonKind.AMAZON, LinkButtonKind.KEEPA -> asin != null
        else -> keyword != null
    }

    /** 変換できない文字は Java の標準どおり `?`(→ `%3F`)になる。 */
    private fun encode(text: String, charset: Charset): String {
        val sb = StringBuilder()
        for (byte in text.toByteArray(charset)) {
            val b = byte.toInt() and 0xFF
            val unreserved = b in 0x30..0x39 || b in 0x41..0x5A || b in 0x61..0x7A ||
                b == 0x2D || b == 0x2E || b == 0x5F || b == 0x7E
            if (unreserved) sb.append(b.toChar()) else sb.append('%').append("%02X".format(b))
        }
        return sb.toString()
    }
}
