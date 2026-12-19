package jp.sellira.sellerlens.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarcodeNormalizerTest {
    @Test fun acceptsEan13() {
        assertEquals("4901234567894", BarcodeNormalizer.normalize("4901234567894", BarcodeSymbology.EAN_13))
        assertEquals("9784101092058", BarcodeNormalizer.normalize("9784101092058", BarcodeSymbology.EAN_13))
    }

    @Test fun upcAGetsLeadingZero() {
        assertEquals("0049000028911", BarcodeNormalizer.normalize("049000028911", BarcodeSymbology.UPC_A))
    }

    @Test fun ignoresBookSecondRow() {
        assertNull(BarcodeNormalizer.normalize("1920123456789", BarcodeSymbology.EAN_13))
        assertNull(BarcodeNormalizer.normalize("1910123456789", BarcodeSymbology.EAN_13))
    }

    @Test fun rejectsMalformed() {
        assertNull(BarcodeNormalizer.normalize(null, BarcodeSymbology.EAN_13))
        assertNull(BarcodeNormalizer.normalize("", BarcodeSymbology.EAN_13))
        assertNull(BarcodeNormalizer.normalize("49012345", BarcodeSymbology.EAN_13)) // 桁数違い
        assertNull(BarcodeNormalizer.normalize("04900002891", BarcodeSymbology.UPC_A)) // 11桁
    }

    @Test fun doesNotVerifyCheckDigit() {
        assertEquals("4901234567895", BarcodeNormalizer.normalize("4901234567895", BarcodeSymbology.EAN_13))
    }

    @Test fun ean8IsVerifiedAndPadded() {
        assertEquals("0000045990120", BarcodeNormalizer.normalize("45990120", BarcodeSymbology.EAN_8))
        assertNull(BarcodeNormalizer.normalize("45990121", BarcodeSymbology.EAN_8))
        assertNull(BarcodeNormalizer.normalize("4599012", BarcodeSymbology.EAN_8))
        assertNull(BarcodeNormalizer.normalize("459901200", BarcodeSymbology.EAN_8))
    }
}
