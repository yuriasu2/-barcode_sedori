package jp.sellira.sellerlens.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrCodeExtractorTest {
    private fun assertExtract(expected: String?, raw: String) =
        assertEquals("入力: $raw", expected, OcrCodeExtractor.extractCode(raw))

    @Test fun isbn13WithHint() {
        assertExtract("9784101092058", "ISBN978-4-10-109205-8")
        assertExtract("9784101092058", "978-4-10-109205-8")
        assertExtract("9784101092058", "isbn 9784101092058")
    }

    @Test fun bareIsbn13IsRejected() {
        assertExtract(null, "9784101092058")
    }

    @Test fun jan() {
        assertExtract("4901234567894", "4901234567894")
        assertExtract("4901234567894", "4 9012　34567 894")
        assertExtract("4901234567894", "JAN 4901234567894 ¥1,200")
        assertExtract(null, "4901234567895")
    }

    @Test fun isbn10() {
        assertExtract("9784101092058", "ISBN4-10-109205-2")
        assertExtract("9784101092058", "4101092052")
        assertExtract(null, "14101092052")
        assertExtract(null, "410109205X")
    }

    @Test fun invalidChecksumAndEmpty() {
        assertExtract(null, "ISBN978-4-10-109205-9")
        assertExtract(null, "")
    }

    @Test fun containsHyphenated() {
        assertTrue(OcrCodeExtractor.containsHyphenated("9784101092058", "978-4-10-109205-8"))
        assertTrue(OcrCodeExtractor.containsHyphenated("9784101092058", "978-4101092058"))
        assertFalse(OcrCodeExtractor.containsHyphenated("9784101092058", "9784101092058"))
        assertFalse(OcrCodeExtractor.containsHyphenated("9784101092058", "ISBN9784101092058"))
    }
}
