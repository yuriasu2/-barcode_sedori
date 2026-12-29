package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.api.apiJson
import jp.sellira.sellerlens.models.GraphData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * 価格推移グラフ([GraphData])を ASIN ごとの個別ファイル(`{asin}.json`)として保存する
 * (iOS の GraphArchive と同じ仕様)。履歴に同梱すると起動時の読み込みが件数に比例して重くなるため、
 * 開いたときだけ読む。取り直せるデータなので、保存先はバックアップ対象から外してある
 * (data_extraction_rules.xml / full_backup_content.xml)。
 *
 * 保存済み ASIN の集合は最初に使うときに1回だけディレクトリから読み、以後はメモリで持つ。
 * 入出力は [io] 上で [Mutex] により1つずつ行う。失敗(ディスクフル等)は握りつぶす(表示は続けられる)。
 */
class GraphArchive(
    private val directory: File,
    private val maxFiles: Int = 5000,
    private val pruneSlack: Int = 200,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** 保存してあるグラフと、それを保存した時刻(ファイルの更新日時。エポックミリ秒)。 */
    class Saved(val data: GraphData, val storedAt: Long)

    private val _stored = MutableSharedFlow<String>(extraBufferCapacity = 64)

    /** 保存が終わった ASIN。履歴行が先に表示されても、保存後にミニグラフを読み直せるようにする。 */
    val stored: SharedFlow<String> = _stored.asSharedFlow()

    private val mutex = Mutex()
    private val index = mutableSetOf<String>()
    private var indexLoaded = false

    suspend fun hasData(asin: String): Boolean = locked {
        loadIndexIfNeeded()
        asin in index
    } ?: false

    /** 保存済みのグラフを読む。読み取れないファイル(壊れている・形が古い)は削除して null。 */
    suspend fun saved(asin: String): Saved? = locked {
        val file = fileFor(asin) ?: return@locked null
        loadIndexIfNeeded()
        if (asin !in index) return@locked null
        val text = try {
            file.readText()
        } catch (_: java.io.IOException) {
            index.remove(asin)
            return@locked null
        }
        try {
            Saved(apiJson.decodeFromString(GraphData.serializer(), text), file.lastModified())
        } catch (_: Exception) {
            file.delete()
            index.remove(asin)
            null
        }
    }

    /**
     * 一覧用。直近1年のランキング系列だけを返す。ファイルが無い(読めない)ときは null。
     * 索引は使わない(初回の一覧読み込みでディレクトリ走査をしないため)。
     */
    suspend fun yearlyRank(asin: String, endingAtSeconds: Double): List<List<Double>>? = locked {
        val file = fileFor(asin) ?: return@locked null
        val graph = try {
            apiJson.decodeFromString(GraphData.serializer(), file.readText())
        } catch (_: Exception) {
            return@locked null
        }
        val start = Instant.ofEpochSecond(endingAtSeconds.toLong())
            .atZone(ZoneId.systemDefault()).minusYears(1).toEpochSecond().toDouble()
        graph.series.rank.filter {
            it.size >= 2 && it[0].isFinite() && it[1].isFinite() && it[0] >= start && it[0] <= endingAtSeconds
        }
    }

    /** グラフを保存する(既存は上書き)。ASIN が不正なら何もしない。 */
    suspend fun store(data: GraphData, asin: String) {
        val saved = locked {
            val file = fileFor(asin) ?: return@locked false
            val encoded = apiJson.encodeToString(GraphData.serializer(), data)
            directory.mkdirs()
            val temp = File(directory, "$asin.json.tmp")
            temp.writeText(encoded)
            if (!temp.renameTo(file)) {
                temp.delete()
                return@locked false
            }
            loadIndexIfNeeded()
            index.add(asin)
            pruneIfNeeded()
            true
        }
        if (saved == true) _stored.tryEmit(asin)
    }

    /** 保存済みのグラフを全部消す(検索履歴の全削除に合わせて呼ぶ)。 */
    suspend fun removeAll() {
        locked {
            directory.deleteRecursively()
            directory.mkdirs()
            index.clear()
            indexLoaded = true
        }
    }

    private suspend fun <T> locked(block: () -> T): T? = mutex.withLock {
        withContext(io) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /** ASIN が空、または `/` か `.` を含むときは null(ディレクトリを抜けられないようにする)。 */
    private fun fileFor(asin: String): File? =
        if (asin.isEmpty() || '/' in asin || '.' in asin) null else File(directory, "$asin.json")

    private fun loadIndexIfNeeded() {
        if (indexLoaded) return
        indexLoaded = true
        directory.list()?.filter { it.endsWith(".json") }?.forEach { index.add(it.removeSuffix(".json")) }
    }

    /** [maxFiles] + [pruneSlack] を超えたら、更新日時の古い順に [maxFiles] まで消す。 */
    private fun pruneIfNeeded() {
        if (index.size <= maxFiles + pruneSlack) return
        val files = directory.listFiles { f -> f.name.endsWith(".json") } ?: return
        // 更新日時は先に1回だけ取る(比較のたびに取るとファイル数 × log 回の stat になる)。
        val dated = files.map { it to it.lastModified() }.sortedBy { it.second }
        for ((file, _) in dated.take(maxOf(0, dated.size - maxFiles))) {
            file.delete()
            index.remove(file.name.removeSuffix(".json"))
        }
    }
}
