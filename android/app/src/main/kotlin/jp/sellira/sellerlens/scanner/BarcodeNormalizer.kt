package jp.sellira.sellerlens.scanner

enum class BarcodeSymbology { EAN_13, UPC_A, EAN_8 }

object BarcodeNormalizer {
    /**
     * 読み取ったバーコードを、検索に使う13桁にそろえる。使えなければ null。
     * UPC-A は先頭に 0 を付ける(iOS は UPC-A を先頭0付きの13桁で返すため)。
     * EAN-8 は8桁でチェックデジットが正しいときだけ、先頭に 00000 を付けた13桁にする(通らなければ null)。
     * EAN-13・UPC-A はチェックデジットを検算しない(読み取りエンジンを信頼する)。
     * 191/192 始まり(日本図書コードの2段目)は除く。
     */
    fun normalize(rawValue: String?, symbology: BarcodeSymbology): String? {
        if (rawValue.isNullOrEmpty() || !rawValue.all { it in '0'..'9' }) return null
        if (symbology == BarcodeSymbology.EAN_8) {
            return if (rawValue.length == 8) ProductCodeNormalizer.normalizeToEan13(rawValue) else null
        }
        val code = when (symbology) {
            BarcodeSymbology.EAN_13 -> rawValue
            BarcodeSymbology.UPC_A -> if (rawValue.length == 12) "0$rawValue" else return null
            BarcodeSymbology.EAN_8 -> return null
        }
        if (code.length != 13) return null
        if (code.startsWith("191") || code.startsWith("192")) return null
        return code
    }
}
