package jp.sellira.sellerlens.scanner

/**
 * 8桁(EAN-8)・12桁(UPC-A)・13桁(EAN-13)の商品コードを、検索に使う13桁にそろえる。
 * 半角数字だけを受け付け、13桁にしたものをチェックデジットで検算して通らなければ null。
 * 8桁は先頭に 00000、12桁は先頭に 0 を付ける(付けても検算の結果は元の規格と同じ)。
 */
object ProductCodeNormalizer {
    fun normalizeToEan13(raw: String): String? {
        if (raw.isEmpty() || !raw.all { it in '0'..'9' }) return null
        val code = when (raw.length) {
            8 -> "00000$raw"
            12 -> "0$raw"
            13 -> raw
            else -> return null
        }
        return if (Ean13Validator.isValid(code)) code else null
    }
}
