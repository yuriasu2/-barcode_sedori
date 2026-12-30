package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.api.ApiError
import jp.sellira.sellerlens.models.GraphData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * グラフの読み込み順(iOS の PriceHistoryChartView と同じ): メモリ → 保存ファイル → 通信。
 * メモリと保存ファイルは、サーバーから受け取った時刻から [CACHE_TTL_MS] で期限切れにする
 * (8月に決めた「古い価格を見せない」が、後から足した期限なしの保存ファイルで効かなくなっていたため)。
 * サーバー側も6時間保存するので、表示する価格は最も古くて約30時間前のもの。
 * 期限切れでも、通信に失敗したときと通信しない読み込み(履歴の商品詳細)では保存ファイルを返す。
 * メモリは [cacheMax] 件を超えたら最も長く使われていないものから捨てる。
 * 通信の直前だけ [fetchDelayMs] 分(連携済みの連続スキャンのとき)待つ。待っている間に取り消されたら通信しない
 * (別の商品へ切り替えた分の枠を使わないため)。メモリ・保存ファイルにあるときは待たない。
 */
class GraphRepository(
    private val api: ApiClient,
    private val archive: GraphArchive,
    private val quota: ScanQuotaStore,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val cacheMax: Int = 500,
    /** 通信の前に待つ時間(ミリ秒)。呼ぶたびに今の連携状態から求める。 */
    private val fetchDelayMs: (isRetry: Boolean) -> Long = { 0L },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    sealed interface Result {
        data class Loaded(val data: GraphData) : Result

        /** 取得できなかった。[busyMessage] は Keepa 混雑のときだけ入る。 */
        data class Failed(val busyMessage: String?) : Result

        data object QuotaExceeded : Result
    }

    private class Entry(val data: GraphData, val storedAt: Long)

    // アクセス順(最後に使ったものが末尾)。先頭が最も長く使われていないもの。
    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)

    /** メモリだけを見る。期限切れは捨てる。 */
    fun cached(asin: String): GraphData? = synchronized(entries) {
        val entry = entries[asin] ?: return null
        if (!isFresh(entry.storedAt)) {
            entries.remove(asin)
            return null
        }
        entry.data
    }

    suspend fun hasLocal(asin: String): Boolean = cached(asin) != null || archive.hasData(asin)

    /**
     * 読み込む。[allowsRemoteFetch] が false なら、保存ファイルは何日前のものでも返す。
     * [isRetry] は「タップして再読み込み」からの呼び出しで、[fetchDelayMs] にそのまま渡す。
     * 通信したときは、残量の反映(`quota.apply`)から戻りまでの間に中断(suspend)を足さない。
     * `SearchViewModel.onGraphLoaded` が、この順序(反映 → 戻り)に頼っている。
     */
    suspend fun load(asin: String, allowsRemoteFetch: Boolean, isRetry: Boolean = false): Result {
        cached(asin)?.let { return Result.Loaded(it) }
        // 期限切れの分は、通信に失敗したときのために持っておく。
        val saved = archive.saved(asin)
        if (saved != null && (!allowsRemoteFetch || isFresh(saved.storedAt))) {
            remember(asin, saved.data, saved.storedAt)
            return Result.Loaded(saved.data)
        }
        if (!allowsRemoteFetch) return Result.Failed(null)
        val fallback = saved?.let { Result.Loaded(it.data) }
        return try {
            val wait = fetchDelayMs(isRetry)
            if (wait > 0) pause(wait)
            val data = api.graphData(asin)
            // 先にメモリへ入れてから無料枠を反映する(枠が 0 になった直後でも、いま取れたグラフは見せ続けられる)。
            remember(asin, data, nowMillis())
            archive.store(data, asin)
            quota.apply(data.quota)
            Result.Loaded(data)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError.QuotaExceeded) {
            quota.apply(e.quota)
            fallback ?: Result.QuotaExceeded
        } catch (e: ApiError.KeepaBusy) {
            fallback ?: Result.Failed(e.message)
        } catch (_: Exception) {
            fallback ?: Result.Failed(null)
        }
    }

    /** 検索履歴の全削除に合わせて呼ぶ。 */
    fun clearMemoryCache() = synchronized(entries) { entries.clear() }

    /** 時計が戻されて経過が負になったときも期限切れにする。 */
    private fun isFresh(storedAt: Long): Boolean = nowMillis() - storedAt in 0 until CACHE_TTL_MS

    private fun remember(asin: String, data: GraphData, storedAt: Long) = synchronized(entries) {
        entries[asin] = Entry(data, storedAt)
        while (entries.size > cacheMax) {
            val oldest = entries.keys.first()
            entries.remove(oldest)
        }
    }

    companion object {
        const val CACHE_TTL_MS = 86_400_000L
    }
}
