package jp.sellira.sellerlens.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductCodeNormalizerTest {
    private fun n(raw: String) = ProductCodeNormalizer.normalizeToEan13(raw)

    @Test fun ean8() {
        assertEquals("0000045990120", n("45990120"))
        assertNull(n("45990121"))
    }

    @Test fun upcA() {
        assertEquals("0036000291452", n("036000291452"))
        assertNull(n("036000291453"))
    }

    @Test fun ean13() {
        assertEquals("3121040086841", n("3121040086841"))
        assertNull(n("3121040086842"))
    }

    @Test fun invalidShapes() {
        assertNull(n("1234567"))
        assertNull(n("123456789012345"))
        assertNull(n("4599012a"))
        assertNull(n(""))
    }
}
