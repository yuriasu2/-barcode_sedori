package jp.sellira.sellerlens.scanner

/** OCR で読んだ文字列から、検算に通るコード(13桁、または ISBN-10 を直した13桁)を取り出す。 */
object OcrCodeExtractor {
    private val isbn13Regex = Regex("97[89]\\d{10}")
    private val janRegex = Regex("(?<!\\d)\\d{13}(?!\\d)")
    private val isbn10Regex = Regex("(?<!\\d)4\\d{8}[0-9X](?!\\d)")

    /**
     * 13桁(ISBN-13): 検算に通り、ISBN の語を含むかハイフン区切りのときだけ採用する
     * (バーコード下の裸の13桁は、2段目の誤読と区別できないため)。
     * 13桁(JAN): 13桁ちょうどの数字で検算に通れば、先頭を問わず(海外メーカーの 3 始まりなども)、
     * 裸の連続でも採用する。行の中の全マッチを順に見て、最初に通ったものを返す。
     * ただし 2 始まり(店内コード)、191・192 始まり(本の2段目)、978・979(ISBN)は除く。
     * 10桁(ISBN-10): 4 始まりで検算に通れば採用し、13桁に直して返す。
     * ISBN 段と ISBN-10 段は最初の1件しか見ない。
     */
    fun extractCode(raw: String): String? {
        val noSpace = raw.uppercase().replace(" ", "").replace("　", "")
        val hasIsbnPrefix = noSpace.contains("ISBN")
        val cleaned = noSpace.replace("-", "")

        isbn13Regex.find(cleaned)?.value?.let { code ->
            if (Ean13Validator.isValid(code) && (hasIsbnPrefix || containsHyphenated(code, noSpace))) {
                return code
            }
        }
        janRegex.findAll(cleaned).map { it.value }.firstOrNull { code ->
            !isExcludedFromJan(code) && Ean13Validator.isValid(code)
        }?.let { return it }
        isbn10Regex.find(cleaned)?.value?.let { code10 ->
            if (Isbn10Validator.isValid(code10)) return Isbn10Validator.toIsbn13(code10)
        }
        return null
    }

    private fun isExcludedFromJan(code: String): Boolean =
        code.startsWith("2") || code.startsWith("191") || code.startsWith("192") ||
            code.startsWith("978") || code.startsWith("979")

    /** text 中に、code の数字列が「ハイフンを1つ以上挟んだ形」で出てくるか。 */
    internal fun containsHyphenated(code: String, text: String): Boolean {
        val pattern = code.map { Regex.escape(it.toString()) }.joinToString("-?")
        return Regex(pattern).findAll(text).any { it.value.contains('-') }
    }
}
