package jp.sellira.sellerlens.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugServerGuardTest {
    @Test
    fun productionUrlsAreRejected() {
        assertFalse(isLocalDebugServer("https://api.sellira.jp"))
        assertFalse(isLocalDebugServer("https://api.sellira.jp/"))
        assertFalse(isLocalDebugServer("HTTPS://API.SELLIRA.JP"))
    }

    @Test
    fun localHostsAreAccepted() {
        assertTrue(isLocalDebugServer("http://10.0.2.2:8787"))
        assertTrue(isLocalDebugServer("http://10.0.2.2:8787/"))
        assertTrue(isLocalDebugServer("http://localhost:8787"))
        assertTrue(isLocalDebugServer("http://127.0.0.1:8787"))
        assertTrue(isLocalDebugServer("HTTP://LOCALHOST/path"))
        assertTrue(isLocalDebugServer("http://10.0.2.2"))
    }

    @Test
    fun lookalikeAndInvalidAreRejected() {
        assertFalse(isLocalDebugServer("http://10.0.2.20:8787"))
        assertFalse(isLocalDebugServer("http://10.0.2.2.example.com"))
        assertFalse(isLocalDebugServer("ftp://10.0.2.2"))
        assertFalse(isLocalDebugServer(""))
        assertFalse(isLocalDebugServer("not a url"))
    }
}
