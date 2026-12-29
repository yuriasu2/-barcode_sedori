package jp.sellira.sellerlens.ui.ios

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.em

// 日本語を iOS(ヒラギノ + SF)と同じ送り幅で組むための調整。
// 数値は macOS の CoreText(iOS と同じ組版)で測ったもの。文字列そのものは変えない。

/** 同じ見た目の調整をする文字の連なり。[end] は含まない。 */
data class IosSegment(
    val start: Int,
    val end: Int,
    /** 和文(かな・漢字・全角記号)なら true。 */
    val japanese: Boolean,
    /** 最後の1文字の後ろに、和欧の間のすき間を足す。 */
    val gapAfter: Boolean = false,
    /** 全角の括弧・約物を詰める量(和文の em。負の値)。 */
    val tighten: Float = 0f,
)

private const val JA_SCALE = 0.9235f // iOS の和文の送りは 17pt で 15.70pt
private const val GAP = 0.125f // 和欧の間(17pt で 2.125pt)
private const val BRACKET_TIGHTEN = -0.14f // 行の中の全角括弧は 0.86 文字分
private const val PAIR_TIGHTEN = -0.45f // 約物が続くときに前の文字をさらに詰める

private const val COMMA_TIGHTEN = -0.07f // 欧文の前の「、」
private const val OPENERS = "（「『【〔"
private const val CLOSERS = "）」』】〕"
private const val STOPS = "、。，．"

private fun isJapanese(c: Int) = c in 0x3000..0x30FF || c in 0x31F0..0x31FF || c in 0x3400..0x9FFF ||
    c in 0xF900..0xFAFF || c in 0xFF00..0xFFEF || c in 0x20000..0x3FFFF

private fun isKanji(c: Int) = c in 0x3400..0x9FFF || c in 0xF900..0xFAFF || c in 0x20000..0x3FFFF || c == '々'.code

/** 和欧の間が空く側の和文(約物は含まない)。 */
private fun isIdeograph(c: Int) = isJapanese(c) && !(c in 0x3000..0x3004) && !(c in 0x3008..0x301B) &&
    c.toChar().let { it !in STOPS && it !in OPENERS && it !in CLOSERS && it !in "！？：；｛｝" }

private fun isWestern(c: Int) = !isJapanese(c) && (Character.isLetterOrDigit(c) || (c < 0x80 && c.toChar() in "%+/{|}~@") || c == '±'.code || c == '÷'.code)

private fun needsGap(before: Int, after: Int): Boolean = when {
    // iOS は日付の「月」「日」の前後には空けない。
    before == '月'.code || before == '日'.code || after == '月'.code || after == '日'.code -> false
    isIdeograph(before) -> isWestern(after) || after == '('.code || (isKanji(before) && (after == '¥'.code || after == '×'.code))
    isIdeograph(after) -> isWestern(before) || before == ')'.code || (isKanji(after) && (before == '¥'.code || before == '×'.code))
    else -> false
}

private fun tightening(c: Int, next: Int): Float {
    if (c > 0xFFFF) return 0f
    val ch = c.toChar()
    val bracket = ch in OPENERS || ch in CLOSERS
    var value = if (bracket) BRACKET_TIGHTEN else 0f
    if ((ch in CLOSERS || ch in STOPS) && next in 0..0xFFFF && next.toChar().let { it in OPENERS || it in CLOSERS || it in STOPS }) {
        value += PAIR_TIGHTEN
    }
    if (ch == '、' && next >= 0 && isWestern(next)) value += COMMA_TIGHTEN
    return value
}

/** 文字列を、和文と欧文の連なり・すき間の位置で分ける。サロゲートペアは分けない。 */
fun iosSegments(text: String): List<IosSegment> {
    val result = mutableListOf<IosSegment>()
    var index = 0
    var start = 0
    var runJapanese = false
    var runTighten = 0f
    while (index < text.length) {
        val c = text.codePointAt(index)
        val nextIndex = index + Character.charCount(c)
        val next = if (nextIndex < text.length) text.codePointAt(nextIndex) else -1
        val japanese = isJapanese(c)
        val tighten = tightening(c, next)
        if (index > start && (japanese != runJapanese || tighten != runTighten)) {
            result += IosSegment(start, index, runJapanese, tighten = runTighten)
            start = index
        }
        runJapanese = japanese
        runTighten = tighten
        val gap = next >= 0 && needsGap(c, next)
        if (gap) {
            // すき間は最後の1文字だけに足すので、その文字を別の連なりにする。
            if (index > start) result += IosSegment(start, index, japanese, tighten = tighten)
            result += IosSegment(index, nextIndex, japanese, gapAfter = true, tighten = tighten)
            start = nextIndex
        }
        index = nextIndex
    }
    if (start < text.length) result += IosSegment(start, text.length, runJapanese, tighten = runTighten)
    return result
}

/** 端末の和文書体は 600 だとヒラギノの 600 より細く出るので、墨の量が揃うように足す。 */
private fun japaneseWeight(weight: FontWeight): FontWeight = if (weight == FontWeight.SemiBold) FontWeight(630) else weight

/** Inter を SF の幅に合わせる字間(em)。大きさと太さで変わる。 */
private fun westernTracking(size: Float, weight: FontWeight): Float {
    val points = listOf(10f to 0.015f, 12f to 0.003f, 13f to -0.003f, 15f to -0.013f, 17f to -0.022f, 22f to -0.030f)
    val upper = points.indexOfFirst { it.first >= size }
    val regular = when (upper) {
        -1 -> points.last().second
        0 -> points.first().second
        else -> {
            val (x0, y0) = points[upper - 1]
            val (x1, y1) = points[upper]
            y0 + (y1 - y0) * (size - x0) / (x1 - x0)
        }
    }
    return regular + when {
        weight.weight >= 700 -> 0.012f
        weight.weight >= 600 -> 0.007f
        weight.weight >= 500 -> 0.0055f
        else -> 0f
    }
}

/**
 * [style] で表示する文字列に、iOS と同じ組み方になる SpanStyle を付ける。色などの元の装飾は残る。
 * [IosText] は内側でこれを使う。素の Text や AnnotatedString を組むときに呼ぶ。
 */
fun iosAnnotated(text: AnnotatedString, style: TextStyle): AnnotatedString {
    val baseSize = if (style.fontSize.isSp) style.fontSize.value else 17f
    val baseWeight = style.fontWeight ?: FontWeight.Normal
    // 元の装飾で太さが変わる所は、そこで分けて太さを決める。
    val weights = text.spanStyles.filter { it.item.fontWeight != null }
    val cuts = weights.flatMap { listOf(it.start, it.end) }.distinct().sorted()
    return buildAnnotatedString {
        append(text)
        iosSegments(text.text).forEach { segment ->
            val edges = listOf(segment.start) + cuts.filter { it > segment.start && it < segment.end } + segment.end
            edges.zipWithNext().forEach { (from, to) ->
                val weight = weights.lastOrNull { from >= it.start && from < it.end }?.item?.fontWeight ?: baseWeight
                val gap = if (segment.gapAfter && to == segment.end) GAP else 0f
                val span = if (segment.japanese) {
                    SpanStyle(
                        fontSize = JA_SCALE.em,
                        fontWeight = japaneseWeight(weight),
                        fontFeatureSettings = "'kern' 0, 'chws' 0, 'palt' 0, 'halt' 0",
                        letterSpacing = (segment.tighten + gap / JA_SCALE).em,
                    )
                } else {
                    SpanStyle(letterSpacing = (westernTracking(baseSize, weight) + gap).em)
                }
                addStyle(span, from, to)
            }
        }
    }
}

fun iosAnnotated(text: String, style: TextStyle): AnnotatedString = iosAnnotated(AnnotatedString(text), style)

/** 入力欄の文字も同じ組み方にする。文字の位置の対応は [inner] のまま。 */
fun iosVisualTransformation(style: TextStyle, inner: VisualTransformation = VisualTransformation.None): VisualTransformation =
    VisualTransformation { text ->
        val result = inner.filter(text)
        TransformedText(iosAnnotated(result.text, style), result.offsetMapping)
    }
