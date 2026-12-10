package jp.sellira.sellerlens.scanner

private fun isAsciiDigit(c: Char): Boolean = c in '0'..'9'

/** EAN-13 のチェックデジット検証(OCR の誤読対策)。数字は半角の 0〜9 だけ。 */
object Ean13Validator {
    /** 先頭12桁からチェックデジットを求める。12桁の半角数字でなければ null。 */
    fun checkDigit(body12: String): Int? {
        if (body12.length != 12 || !body12.all(::isAsciiDigit)) return null
        var sum = 0
        for (i in 0 until 12) {
            sum += (body12[i] - '0') * if (i % 2 == 0) 1 else 3
        }
        return (10 - sum % 10) % 10
    }

    fun isValid(code: String): Boolean {
        if (code.length != 13 || !code.all(::isAsciiDigit)) return false
        return checkDigit(code.substring(0, 12)) == code[12] - '0'
    }
}

/** ISBN-10 のチェックデジット検証と ISBN-13 への変換。 */
object Isbn10Validator {
    /** モジュラス11、ウェイト10〜2。チェック文字は大文字の X(=10)だけ。 */
    fun isValid(code: String): Boolean {
        if (code.length != 10) return false
        var sum = 0
        for (i in 0 until 9) {
            if (!isAsciiDigit(code[i])) return false
            sum += (code[i] - '0') * (10 - i)
        }
        val last = code[9]
        val check = when {
            last == 'X' -> 10
            isAsciiDigit(last) -> last - '0'
            else -> return false
        }
        return (sum + check) % 11 == 0
    }

    /** 978 を付け、EAN-13 のチェックデジットを計算し直す。前提: 妥当な ISBN-10。 */
    fun toIsbn13(isbn10: String): String {
        val body12 = "978" + isbn10.substring(0, 9)
        return body12 + Ean13Validator.checkDigit(body12)
    }
}
