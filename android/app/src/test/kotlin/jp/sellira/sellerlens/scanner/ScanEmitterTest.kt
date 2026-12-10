package jp.sellira.sellerlens.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanEmitterTest {
    private var remaining = 0
    private val emitted = mutableListOf<String>()
    private val cooldowns = mutableListOf<Int>()
    private val emitter = ScanEmitter(
        remainingSeconds = { remaining },
        onCooldown = { cooldowns += it },
        onEmit = { emitted += it },
    )

    @Test
    fun dedupesAndRespectsCooldown() {
        emitter.offer("A")
        assertEquals(listOf("A"), emitted)

        // 同じコードは無言で捨てる
        emitter.offer("A")
        emitter.offer("A")
        assertEquals(listOf("A"), emitted)
        assertTrue(cooldowns.isEmpty())

        remaining = 3
        emitter.offer("B")
        assertEquals(listOf("A"), emitted)
        assertEquals(listOf(3), cooldowns)

        // 直前のコードは A のまま(クールダウンで弾いた B では更新しない)
        emitter.offer("A")
        assertEquals(listOf(3), cooldowns)
        assertEquals(listOf("A"), emitted)

        remaining = 0
        emitter.offer("B")
        assertEquals(listOf("A", "B"), emitted)

        emitter.offer("B")
        assertEquals(listOf("A", "B"), emitted)

        emitter.reset()
        emitter.offer("B")
        assertEquals(listOf("A", "B", "B"), emitted)
    }
}
