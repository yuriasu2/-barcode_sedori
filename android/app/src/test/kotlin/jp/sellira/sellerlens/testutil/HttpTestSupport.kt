package jp.sellira.sellerlens.testutil

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * テストの後片付け用。進行中の呼び出しを取り消し、OkHttp のスレッドが全て終わるまで待つ。
 * `Dispatchers.resetMain()` より前に呼ぶ(OkHttp のスレッドが Dispatchers.Main を読んでいる最中に
 * 差し替えると "Dispatchers.Main is used concurrently with setting it" になるため)。
 * 待ち時間は上限(5秒)であって固定の待ちではない。
 */
fun OkHttpClient.shutdownForTest() {
    dispatcher.cancelAll()
    dispatcher.executorService.shutdown()
    check(dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)) { "OkHttp のスレッドが終わらない" }
}

/** OkHttp の実行中・待機中の呼び出しが無くなるまで待つ(固定時間の sleep ではなく、完了の通知で待つ)。 */
fun OkHttpClient.awaitIdle() {
    val latch = CountDownLatch(1)
    dispatcher.idleCallback = Runnable { latch.countDown() }
    if (dispatcher.runningCallsCount() + dispatcher.queuedCallsCount() == 0) return
    check(latch.await(5, TimeUnit.SECONDS)) { "OkHttp の呼び出しが終わらない" }
}

/**
 * 応答を順に返す MockWebServer の Dispatcher。`gated = true` の応答は、要求が届いたことを知らせたあと
 * [release] が呼ばれるまで返さない(応答待ちの状態を実時間に頼らず作る)。
 */
class GatedDispatcher : Dispatcher() {
    private class Item(val response: MockResponse, val gated: Boolean)

    private val items = LinkedBlockingQueue<Item>()
    private val arrivals = LinkedBlockingQueue<Unit>()
    private val gate = CountDownLatch(1)

    fun enqueue(response: MockResponse, gated: Boolean = false) {
        items.put(Item(response, gated))
    }

    /** gated の要求が届くのを待つ。 */
    fun awaitArrival() {
        checkNotNull(arrivals.poll(5, TimeUnit.SECONDS)) { "要求が届かない" }
    }

    /** 止めている応答を全て返す。 */
    fun release() = gate.countDown()

    override fun dispatch(request: RecordedRequest): MockResponse {
        val item = checkNotNull(items.poll()) { "応答が積まれていない" }
        if (item.gated) {
            arrivals.put(Unit)
            gate.await(10, TimeUnit.SECONDS)
        }
        return item.response
    }
}
