package jp.sellira.sellerlens.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

class ManualCodeInputTest {
    @Test fun empty() {
        assertEquals(ManualCodeInput.Empty, parseManualCode("  \n"))
    }

    @Test fun thirteenDigitsAreSearchedWithoutChecksum() {
        assertEquals(ManualCodeInput.Search("4901234567894"), parseManualCode(" 4901234567894 "))
        assertEquals(ManualCodeInput.Search("4901234567895"), parseManualCode("4901234567895"))
    }

    @Test fun isbn10IsConverted() {
        assertEquals(ManualCodeInput.Search("9784101092058"), parseManualCode("4101092052"))
        assertEquals(ManualCodeInput.Search("9784000000086"), parseManualCode("400000008x"))
    }

    @Test fun ean8AndUpcAreNormalized() {
        assertEquals(ManualCodeInput.Search("0000045990120"), parseManualCode("45990120"))
        assertEquals(ManualCodeInput.Invalid, parseManualCode("45990121"))
        assertEquals(ManualCodeInput.Search("0036000291452"), parseManualCode("036000291452"))
        assertEquals(ManualCodeInput.Invalid, parseManualCode("036000291453"))
    }

    @Test fun otherInputIsInvalid() {
        assertEquals(ManualCodeInput.Invalid, parseManualCode("490123456789"))
        assertEquals(ManualCodeInput.Invalid, parseManualCode("978-4-10-109205-8"))
        assertEquals(ManualCodeInput.Invalid, parseManualCode("B012345678"))
        assertEquals(ManualCodeInput.Invalid, parseManualCode("４９０１２３４５６７８９４"))
    }
}
