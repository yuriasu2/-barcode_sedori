package jp.sellira.sellerlens.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportLinksTest {
    @Test fun 問い合わせURLの値が符号化される() {
        assertEquals(
            "https://sellira.jp/contact/?app_version=1.0.0&build=1&os=Android%2016&device=Pixel%209%20Pro&plan=free&spapi=unlinked",
            SupportLinks.contactUrl("1.0.0", "1", "Android 16", "Pixel 9 Pro", isPro = false, spApiLinked = false),
        )
        assertTrue(
            SupportLinks.contactUrl("1.0.0", "1", "Android 16", "A&B", isPro = true, spApiLinked = true)
                .endsWith("device=A%26B&plan=pro&spapi=linked"),
        )
    }
}
