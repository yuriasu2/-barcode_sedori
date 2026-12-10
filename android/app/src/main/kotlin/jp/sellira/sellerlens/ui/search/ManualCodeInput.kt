package jp.sellira.sellerlens.ui.search

import jp.sellira.sellerlens.scanner.Isbn10Validator

sealed interface ManualCodeInput {
    data object Empty : ManualCodeInput
    data object Invalid : ManualCodeInput
    data class Search(val code: String) : ManualCodeInput
}

/**
 * 手入力のコードを判定する。13桁の半角数字はそのまま検索(検算しない)。
 * 10桁は大文字にしてから ISBN-10 として検証し、妥当なら13桁に直す。
 */
fun parseManualCode(text: String): ManualCodeInput {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return ManualCodeInput.Empty
    if (trimmed.length == 13 && trimmed.all { it in '0'..'9' }) return ManualCodeInput.Search(trimmed)
    val upper = trimmed.uppercase()
    if (upper.length == 10 && Isbn10Validator.isValid(upper)) {
        return ManualCodeInput.Search(Isbn10Validator.toIsbn13(upper))
    }
    return ManualCodeInput.Invalid
}
