package jp.sellira.sellerlens.ui.ios

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Test

class IosJapaneseTest {
    /** すき間の入る位置を「|」で示す。 */
    private fun gaps(text: String): String {
        val positions = iosGapPositions(text).toSet()
        return buildString {
            text.forEachIndexed { i, c ->
                if (i in positions) append('|')
                append(c)
            }
        }
    }

    @Test
    fun emptyTextHasNoSegments() {
        assertEquals(emptyList<IosSegment>(), iosSegments(""))
    }

    @Test
    fun gapsBetweenJapaneseAndWestern() {
        assertEquals("Amazon|連携", gaps("Amazon連携"))
        assertEquals("5,000|件", gaps("5,000件"))
        assertEquals("出品者|12|人", gaps("出品者12人"))
        assertEquals("月/日、JAN|で", gaps("月/日、JANで"))
        assertEquals("12月29日", gaps("12月29日"))
    }

    @Test
    fun noGapNextToSpaceOrPunctuation() {
        assertEquals("450ml 真空", gaps("450ml 真空"))
        assertEquals("検索日:12/29", gaps("検索日:12/29"))
        assertEquals("「A」。B", gaps("「A」。B"))
        assertEquals("あ-あ", gaps("あ-あ"))
    }

    @Test
    fun parenthesesAndYen() {
        // 半角の括弧は外側だけ空く。
        assertEquals("額|(円)", gaps("額(円)"))
        assertEquals("(あ)|あ", gaps("(あ)あ"))
        // ¥ は漢字との間だけ空く。
        assertEquals("額|¥100", gaps("額¥100"))
        assertEquals("は¥100", gaps("は¥100"))
    }

    @Test
    fun segmentsSplitByScript() {
        assertEquals(
            listOf(IosSegment(0, 2, japanese = true), IosSegment(2, 4, japanese = false)),
            iosSegments("日本 A"),
        )
    }

    @Test
    fun surrogatePairsAreNotSplit() {
        val segments = iosSegments("A𠮷B😀")
        assertEquals(listOf(1, 3), iosGapPositions("A𠮷B😀"))
        assertEquals(listOf(0 to 1, 1 to 3, 3 to 6), segments.map { it.start to it.end })
    }

    @Test
    fun fullWidthBracketsAreTightened() {
        assertEquals(-0.14f, iosSegments("円（円")[1].tighten, 0.001f)
        assertEquals(-0.45f, iosSegments("。」").first().tighten, 0.001f)
        assertEquals(0f, iosSegments("。あ").first().tighten, 0.001f)
        assertEquals(-0.07f, iosSegments("、J").first().tighten, 0.001f)
    }

    @Test
    fun spacesAreInsertedOnlyInDisplayText() {
        val (display, inserted) = iosWithGaps(AnnotatedString("5,000件をProで"))
        assertEquals("5,000\u00A0件を Pro で", display.text)
        assertEquals(listOf(5, 8, 12), inserted)
    }

    @Test
    fun noBreakSpaceWhereLineMustNotBreak() {
        assertEquals("額 ¥\u00A0円", iosWithGaps(AnnotatedString("額¥円")).first.text)
        assertEquals("率\u00A0%", iosWithGaps(AnnotatedString("率%")).first.text)
        // 数と助数詞、閉じ括弧と助詞の間。
        assertEquals("4\u00A0つ", iosWithGaps(AnnotatedString("4つ")).first.text)
        assertEquals("(書籍など)\u00A0は", iosWithGaps(AnnotatedString("(書籍など)は")).first.text)
    }

    @Test
    fun existingStylesFollowTheInsertedSpaces() {
        val source = buildAnnotatedString {
            append("価格A円")
            addStyle(SpanStyle(fontWeight = FontWeight.Bold), 2, 3)
            addStringAnnotation("tag", "x", 3, 4)
        }
        val (display, _) = iosWithGaps(source)
        assertEquals("価格 A 円", display.text)
        val span = display.spanStyles.single()
        assertEquals("A", display.text.substring(span.start, span.end))
        val note = display.getStringAnnotations(0, display.length).single()
        assertEquals("円", display.text.substring(note.start, note.end))
    }
}
