package jp.sellira.sellerlens.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeValidatorsTest {
    @Test fun ean13CheckDigit() {
        assertEquals(4, Ean13Validator.checkDigit("490123456789"))
        assertEquals(8, Ean13Validator.checkDigit("978410109205"))
        assertNull(Ean13Validator.checkDigit("49012345678")) // 11桁
        assertNull(Ean13Validator.checkDigit("49012345678A"))
    }

    @Test fun ean13IsValid() {
        assertTrue(Ean13Validator.isValid("4901234567894"))
        assertTrue(Ean13Validator.isValid("9784101092058"))
        assertTrue(Ean13Validator.isValid("0000000000000"))
        assertFalse(Ean13Validator.isValid("4901234567895"))
        assertFalse(Ean13Validator.isValid("978410109205")) // 12桁
        assertFalse(Ean13Validator.isValid("49012345678A4"))
        assertFalse(Ean13Validator.isValid("４９０１２３４５６７８９４")) // 全角数字
    }

    @Test fun isbn10IsValid() {
        assertTrue(Isbn10Validator.isValid("4101092052"))
        assertTrue(Isbn10Validator.isValid("4003101014"))
        assertTrue(Isbn10Validator.isValid("400000008X"))
        assertFalse(Isbn10Validator.isValid("4101092053"))
        assertFalse(Isbn10Validator.isValid("410109205X"))
        assertFalse(Isbn10Validator.isValid("40000000X0"))
        assertFalse(Isbn10Validator.isValid("400000008x")) // 小文字
        assertFalse(Isbn10Validator.isValid("410109205")) // 9桁
    }

    @Test fun isbn10ToIsbn13() {
        assertEquals("9784101092058", Isbn10Validator.toIsbn13("4101092052"))
        assertEquals("9784003101018", Isbn10Validator.toIsbn13("4003101014"))
        assertEquals("9784062748612", Isbn10Validator.toIsbn13("4062748614"))
        assertEquals("9784000000086", Isbn10Validator.toIsbn13("400000008X"))
    }
}
