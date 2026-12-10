package jp.sellira.sellerlens.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrialPeriodTextTest {
    @Test
    fun trialPeriods() {
        assertEquals("7日間", trialPeriodText("P7D"))
        assertEquals("7日間", trialPeriodText("P1W"))
        assertEquals("14日間", trialPeriodText("P2W"))
        assertEquals("3日間", trialPeriodText("P3D"))
        assertEquals("1か月間", trialPeriodText("P1M"))
        assertEquals("1年間", trialPeriodText("P1Y"))
        assertNull(trialPeriodText("PT5M"))
        assertNull(trialPeriodText(""))
        assertNull(trialPeriodText(null))
        assertNull(trialPeriodText("P1W2D"))
    }
}
