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

    @Test fun foreignJanAndExclusions() {
        assertExtract("3121040086841", "3121040086841")
        assertExtract("3121040086841", "JAN 3121040086841 ティファール")
        assertExtract("4901234567894", "4901234567894")
        assertExtract(null, "2000000000015")
        assertExtract(null, "1910000000018")
        assertExtract(null, "1923456789017")
        assertExtract(null, "9784567890120")
        assertExtract("9784567890120", "ISBN9784567890120")
        assertExtract("9784567890120", "ISBN978-4-567-89012-0")
        assertExtract(null, "3121040086842")
        assertExtract(null, "31210400868410")
        assertExtract(null, "531210400868410")
        assertExtract("3121040086841", "2000000000015/JAN3121040086841")
        assertExtract("3121040086841", "4580000000000/JAN3121040086841")
        assertExtract(null, "4-8-8-0-0-0-0")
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
