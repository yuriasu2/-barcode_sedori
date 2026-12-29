package jp.sellira.sellerlens.ui.ios

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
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

private const val NO_BREAK_SPACE = '\u00A0'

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

/** 文字列を、和文と欧文の連なりに分ける。サロゲートペアは分けない。 */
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
            result += IosSegment(start, index, runJapanese, runTighten)
            start = index
        }
        runJapanese = japanese
        runTighten = tighten
        index = nextIndex
    }
    if (start < text.length) result += IosSegment(start, text.length, runJapanese, runTighten)
    return result
}

/** 和欧の間のすき間を入れる位置(元の文字列の添字。その文字の前に入れる)。 */
fun iosGapPositions(text: String): List<Int> {
    val result = mutableListOf<Int>()
    var index = 0
    while (index < text.length) {
        val c = text.codePointAt(index)
        val nextIndex = index + Character.charCount(c)
        if (nextIndex < text.length && needsGap(c, text.codePointAt(nextIndex))) result += nextIndex
        index = nextIndex
    }
    return result
}

/** この2文字の間では、もともと行を折り返さない(折り返せる空白を入れると iOS にない折り返しが増える)。 */
private fun keepsTogether(before: Int, after: Int): Boolean =
    after.toChar() in "%/|}ー・々ぁぃぅぇぉっゃゅょァィゥェォッャュョ" || before.toChar() in "¥+±{)" ||
        // 数と助数詞(「4つ」「5,000件」)、閉じ括弧と続く助詞(「など)は」)は iOS でも離れない。
        (before.toChar().isDigit() && after.toChar() in COUNTERS)

private const val COUNTERS = "つ件円個回秒日人位分時月年本冊点桁"

/**
 * すき間の空白を差し込んだ表示用の文字列。元の装飾の範囲は差し込んだ分だけずらす。
 * `letterSpacing` は端末によって文字の前後に半分ずつ入り、すき間の位置がずれるので使わない。
 */
internal fun iosWithGaps(text: AnnotatedString): Pair<AnnotatedString, List<Int>> {
    val positions = iosGapPositions(text.text)
    if (positions.isEmpty()) return text to emptyList()
    val source = text.text
    val inserted = mutableListOf<Int>()
    val display = StringBuilder()
    var from = 0
    for (position in positions) {
        display.append(source, from, position)
        inserted += display.length
        val keep = keepsTogether(source.codePointBefore(position), source.codePointAt(position))
        display.append(if (keep) NO_BREAK_SPACE else ' ')
        from = position
    }
    display.append(source, from, source.length)
    fun start(index: Int) = index + positions.count { it <= index }
    fun end(index: Int) = index + positions.count { it < index }
    val result = buildAnnotatedString {
        append(display.toString())
        text.spanStyles.forEach { addStyle(it.item, start(it.start), end(it.end)) }
        text.paragraphStyles.forEach { addStyle(it.item, start(it.start), end(it.end)) }
        text.getStringAnnotations(0, source.length).forEach { addStringAnnotation(it.tag, it.item, start(it.start), end(it.end)) }
        text.getLinkAnnotations(0, source.length).forEach { range ->
            when (val link = range.item) {
                is LinkAnnotation.Url -> addLink(link, start(range.start), end(range.end))
                is LinkAnnotation.Clickable -> addLink(link, start(range.start), end(range.end))
            }
        }
    }
    return result to inserted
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

/** Inter の空白の幅(em)。太さで変わる。 */
private fun interSpaceWidth(weight: FontWeight): Float = when {
    weight.weight >= 700 -> 0.2319f
    weight.weight >= 600 -> 0.2482f
    weight.weight >= 500 -> 0.2649f
    else -> 0.2813f
}

/** 文字の並びを変えずに、字の大きさ・太さ・字間だけを付ける。 */
private fun iosSpans(text: AnnotatedString, style: TextStyle): AnnotatedString {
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
                val span = if (segment.japanese) {
                    SpanStyle(
                        fontSize = JA_SCALE.em,
                        fontWeight = japaneseWeight(weight),
                        fontFeatureSettings = "'kern' 0, 'chws' 0, 'palt' 0, 'halt' 0",
                        letterSpacing = segment.tighten.em,
                    )
                } else {
                    SpanStyle(letterSpacing = westernTracking(baseSize, weight).em)
                }
                addStyle(span, from, to)
            }
        }
    }
}

/**
 * [style] で表示する文字列を、iOS と同じ組み方にする。色などの元の装飾は残る。
 * 和欧の間に空白を差し込むので、素の Text に渡すときは読み上げ用に [iosOriginalText] も付ける。
 * [IosText] はこの両方を行う。返る文字列の添字は元の文字列とずれる。
 */
fun iosAnnotated(text: AnnotatedString, style: TextStyle): AnnotatedString {
    val (display, inserted) = iosWithGaps(text)
    val spanned = iosSpans(display, style)
    if (inserted.isEmpty()) return spanned
    val baseWeight = style.fontWeight ?: FontWeight.Normal
    val weights = text.spanStyles.filter { it.item.fontWeight != null }
    return buildAnnotatedString {
        append(spanned)
        inserted.forEachIndexed { order, at ->
            val original = at - order
            val weight = weights.lastOrNull { original > it.start && original <= it.end }?.item?.fontWeight ?: baseWeight
            // 幅がちょうど 0.125em になる大きさの空白。
            addStyle(SpanStyle(fontSize = (GAP / interSpaceWidth(weight)).em, letterSpacing = 0.em), at, at + 1)
        }
    }
}

fun iosAnnotated(text: String, style: TextStyle): AnnotatedString = iosAnnotated(AnnotatedString(text), style)

/** 表示用に空白を差し込んでも、読み上げと文字列の検索には元の文字列が出るようにする。 */
fun Modifier.iosOriginalText(text: String): Modifier = semantics { this.text = AnnotatedString(text) }

/**
 * 入力欄の文字も同じ字の大きさ・太さにする。文字の位置の対応を [inner] のまま保つため、
 * 和欧の間のすき間は入れない。
 */
fun iosVisualTransformation(style: TextStyle, inner: VisualTransformation = VisualTransformation.None): VisualTransformation =
    VisualTransformation { text ->
        val result = inner.filter(text)
        TransformedText(iosSpans(result.text, style), result.offsetMapping)
    }
