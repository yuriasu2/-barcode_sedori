package jp.sellira.sellerlens.ui.common

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/** 数字だけの入力欄を、iOS の `format: .number` と同じ3桁区切りで見せる。値は変えない。 */
object GroupedNumberTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.length <= 3 || raw.any { !it.isDigit() }) return TransformedText(text, OffsetMapping.Identity)
        val grouped = StringBuilder()
        // toShown[i] = 元の i 文字目の前のカーソルが、表示の何文字目の前か。
        val toShown = IntArray(raw.length + 1)
        raw.forEachIndexed { i, c ->
            if (i > 0 && (raw.length - i) % 3 == 0) grouped.append(',')
            toShown[i] = grouped.length
            grouped.append(c)
        }
        toShown[raw.length] = grouped.length
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = toShown[offset.coerceIn(0, raw.length)]
            override fun transformedToOriginal(offset: Int): Int = toShown.indexOfLast { it <= offset }.coerceAtLeast(0)
        }
        return TransformedText(AnnotatedString(grouped.toString()), mapping)
    }
}
