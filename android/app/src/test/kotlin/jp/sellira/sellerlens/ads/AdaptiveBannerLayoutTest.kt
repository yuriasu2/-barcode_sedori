package jp.sellira.sellerlens.ads

import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveBannerLayoutTest {
    @Test
    fun normalWidthsAreTruncated() {
        assertEquals(320, AdaptiveBannerLayout.widthDp(320f))
        assertEquals(414, AdaptiveBannerLayout.widthDp(414f))
        assertEquals(411, AdaptiveBannerLayout.widthDp(411.4f))
    }

    @Test
    fun tooSmallOrNonFiniteBecomesOne() {
        assertEquals(1, AdaptiveBannerLayout.widthDp(0f))
        assertEquals(1, AdaptiveBannerLayout.widthDp(-5f))
        assertEquals(1, AdaptiveBannerLayout.widthDp(0.5f))
        assertEquals(1, AdaptiveBannerLayout.widthDp(Float.NaN))
        assertEquals(1, AdaptiveBannerLayout.widthDp(Float.POSITIVE_INFINITY))
        assertEquals(1, AdaptiveBannerLayout.widthDp(Float.NEGATIVE_INFINITY))
    }
}
