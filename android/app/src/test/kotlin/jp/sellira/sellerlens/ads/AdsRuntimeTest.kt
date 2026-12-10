package jp.sellira.sellerlens.ads

import android.content.Context
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AdsRuntimeTest {
    // Context は抽象クラスで、単体テストの android.jar は中身が無い。偽の初期化は中身を使わないので、コンストラクタを通さず作る。
    private val context: Context = run {
        val f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = f.get(null) as sun.misc.Unsafe
        unsafe.allocateInstance(android.content.ContextWrapper::class.java) as Context
    }

    private class Fake {
        val calls = AtomicInteger()
        val callbacks = mutableListOf<() -> Unit>()
        var throwing = false
        fun init(@Suppress("UNUSED_PARAMETER") c: Context, @Suppress("UNUSED_PARAMETER") id: String, onDone: () -> Unit) {
            calls.incrementAndGet()
            if (throwing) throw IllegalStateException("boom")
            synchronized(callbacks) { callbacks += onDone }
        }
        fun fire() = synchronized(callbacks) { callbacks.toList() }.forEach { it() }
    }

    private fun TestScopeRuntime(
        scope: CoroutineScope,
        fake: Fake,
        appId: String = "test-app-id",
    ) = AdsRuntime(
        appContext = context,
        appId = appId,
        scope = scope,
        initTimeoutMs = TIMEOUT,
        ioDispatcher = Dispatchers.Unconfined,
        initialize = fake::init,
    )

    @Test
    fun concurrentEnsureInitializesOnce() {
        val fake = Fake()
        val runtime = TestScopeRuntime(CoroutineScope(SupervisorJob()), fake)
        val start = CountDownLatch(1)
        val threads = List(8) {
            Thread { start.await(); repeat(50) { runtime.ensureInitialized() } }.also { it.start() }
        }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(1, fake.calls.get())
    }

    @Test
    fun awaitReturnsTrueAfterCallback() = runTest {
        val fake = Fake()
        val runtime = TestScopeRuntime(CoroutineScope(SupervisorJob()), fake)
        val waiter = async { runtime.awaitInitialized() }
        runCurrent()
        fake.fire()
        assertTrue(waiter.await())
        assertTrue(runtime.awaitInitialized())
        assertEquals(1, fake.calls.get())
    }

    @Test
    fun timeoutReturnsFalseWithoutReinitializing() = runTest {
        val fake = Fake()
        val runtime = TestScopeRuntime(CoroutineScope(SupervisorJob()), fake)
        val first = async { runtime.awaitInitialized() }
        advanceTimeBy(TIMEOUT + 1)
        runCurrent()
        assertFalse(first.await())
        val before = testScheduler.currentTime
        assertFalse(runtime.awaitInitialized())
        assertEquals("2回目は待たない", before, testScheduler.currentTime)
        assertEquals(1, fake.calls.get())
    }

    @Test
    fun lateCallbackAfterTimeoutMakesItTrue() = runTest {
        val fake = Fake()
        val runtime = TestScopeRuntime(CoroutineScope(SupervisorJob()), fake)
        val first = async { runtime.awaitInitialized() }
        advanceTimeBy(TIMEOUT + 1)
        runCurrent()
        assertFalse(first.await())
        fake.fire()
        assertTrue(runtime.awaitInitialized())
        assertEquals(1, fake.calls.get())
    }

    @Test
    fun exceptionReturnsFalseAndRetriesAtMostThreeTimes() = runTest {
        val fake = Fake().apply { throwing = true }
        val runtime = TestScopeRuntime(CoroutineScope(SupervisorJob()), fake)
        repeat(6) { assertFalse(runtime.awaitInitialized()) }
        runtime.ensureInitialized()
        assertEquals(3, fake.calls.get())
    }

    @Test
    fun emptyAppIdNeverInitializes() = runTest {
        val fake = Fake()
        val runtime = TestScopeRuntime(CoroutineScope(SupervisorJob()), fake, appId = "")
        assertFalse(runtime.isConfigured)
        runtime.ensureInitialized()
        assertFalse(runtime.awaitInitialized())
        assertEquals(0, fake.calls.get())
    }

    @Test
    fun cancellationLeavesNoWaiter() = runTest {
        val fake = Fake()
        val runtime = TestScopeRuntime(CoroutineScope(SupervisorJob()), fake)
        val cancelled = launch { runtime.awaitInitialized() }
        val other = async { runtime.awaitInitialized() }
        runCurrent()
        cancelled.cancelAndJoin()
        fake.fire()
        assertTrue(other.await())
        assertTrue(runtime.awaitInitialized())
        assertEquals(1, fake.calls.get())
    }

    private companion object {
        const val TIMEOUT = 30_000L
    }
}
