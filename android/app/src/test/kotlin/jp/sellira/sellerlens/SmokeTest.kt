package jp.sellira.sellerlens

import org.junit.Assert.assertEquals
import org.junit.Test

class SmokeTest {
    @Test fun applicationIdIsFixed() {
        assertEquals("jp.sellira.sellerlens", BuildConfig.APPLICATION_ID)
        assertEquals("1.0.0", BuildConfig.VERSION_NAME)
        assertEquals(1, BuildConfig.VERSION_CODE)
    }
}
