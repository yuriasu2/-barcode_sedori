package jp.sellira.sellerlens.testutil

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient

/**
 * 通信を伴うテスト用の Main。`StandardTestDispatcher` を Main に据え、Main への切り替えの回数を数える。
 * [settle] は、進行中の通信が終わり、その結果が反映されて Main への切り替えがもう増えなくなるまで進める
 * (固定回数でも実時間の sleep でもない)。後片付けは `http.shutdownForTest()` → サーバー停止 → [resetMainForTest]。
 */
@OptIn(ExperimentalCoroutinesApi::class, InternalCoroutinesApi::class)
class SettledMain {
    private val count = AtomicInteger()
    val testDispatcher: TestDispatcher = StandardTestDispatcher()
    val scheduler: TestCoroutineScheduler get() = testDispatcher.scheduler

    private class Counting(private val inner: TestDispatcher, private val count: AtomicInteger) :
        CoroutineDispatcher(), Delay by (inner as Delay) {
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            count.incrementAndGet()
            inner.dispatch(context, block)
        }
    }

    fun install() {
        count.set(0)
        Dispatchers.setMain(Counting(testDispatcher, count))
    }

    fun settle(http: OkHttpClient) {
        scheduler.runCurrent()
        http.awaitIdle()
        repeat(200) {
            val before = count.get()
            scheduler.runCurrent()
            drainBackgroundDispatchers()
            if (count.get() == before) return
        }
        error("反映が終わらない")
    }

    /**
     * 条件が満たされるまで [settle] を繰り返す(通信が連なる処理用)。待ちは実時間の上限(20 秒)だけで、
     * 固定時間の sleep は使わない。
     */
    fun settleUntil(http: OkHttpClient, done: () -> Boolean) {
        val deadline = System.nanoTime() + 20_000_000_000L
        while (true) {
            settle(http)
            if (done()) return
            check(System.nanoTime() < deadline) { "条件が満たされない" }
        }
    }
}
