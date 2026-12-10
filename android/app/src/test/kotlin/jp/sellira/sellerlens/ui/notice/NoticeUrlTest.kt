package jp.sellira.sellerlens.ui.notice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeUrlTest {
    @Test fun nullAndEmptyAreNotOpenable() {
        assertFalse(isOpenableNoticeUrl(null))
        assertFalse(isOpenableNoticeUrl(""))
    }

    @Test fun otherSchemesAreNotOpenable() {
        assertFalse(isOpenableNoticeUrl("javascript:alert(1)"))
        assertFalse(isOpenableNoticeUrl("ftp://x"))
    }

    @Test fun httpAndHttpsAreOpenable() {
        assertTrue(isOpenableNoticeUrl("https://x"))
        assertTrue(isOpenableNoticeUrl("http://x"))
    }

    /** 今の実装は大文字小文字を区別する(startsWith)。そのふるまいを固定する。 */
    @Test fun uppercaseSchemeIsNotOpenableInCurrentImplementation() {
        assertFalse(isOpenableNoticeUrl("HTTPS://x"))
    }
}
