package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.api.ApiError
import jp.sellira.sellerlens.models.GraphData
import kotlinx.coroutines.CancellationException

/**
 * グラフの読み込み順(iOS の PriceHistoryChartView と同じ): メモリ → 保存ファイル → 通信。
 * メモリのキャッシュは [CACHE_TTL_MS] で期限切れにし(古い価格を現在の価格として見せない)、
 * [cacheMax] 件を超えたら最も長く使われていないものから捨てる。
 * iOS にある「連携済みのとき取得前に5秒待つ」処理は、Amazon 連携を入れる段階で足す。
 */
class GraphRepository(
    private val api: ApiClient,
    private val archive: GraphArchive,
    private val quota: ScanQuotaStore,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val cacheMax: Int = 500,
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
        if (nowMillis() - entry.storedAt >= CACHE_TTL_MS) {
            entries.remove(asin)
            return null
        }
        entry.data
    }

    suspend fun hasLocal(asin: String): Boolean = cached(asin) != null || archive.hasData(asin)

    suspend fun load(asin: String, allowsRemoteFetch: Boolean): Result {
        cached(asin)?.let { return Result.Loaded(it) }
        archive.data(asin)?.let {
            remember(asin, it)
            return Result.Loaded(it)
        }
        if (!allowsRemoteFetch) return Result.Failed(null)
        return try {
            val data = api.graphData(asin)
            // 先にメモリへ入れてから無料枠を反映する(枠が 0 になった直後でも、いま取れたグラフは見せ続けられる)。
            remember(asin, data)
            archive.store(data, asin)
            quota.apply(data.quota)
            Result.Loaded(data)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError.QuotaExceeded) {
            quota.apply(e.quota)
            Result.QuotaExceeded
        } catch (e: ApiError.KeepaBusy) {
            Result.Failed(e.message)
        } catch (_: Exception) {
            Result.Failed(null)
        }
    }

    /** 検索履歴の全削除に合わせて呼ぶ。 */
    fun clearMemoryCache() = synchronized(entries) { entries.clear() }

    private fun remember(asin: String, data: GraphData) = synchronized(entries) {
        entries[asin] = Entry(data, nowMillis())
        while (entries.size > cacheMax) {
            val oldest = entries.keys.first()
            entries.remove(oldest)
        }
    }

    companion object {
        const val CACHE_TTL_MS = 3_600_000L
    }
}
