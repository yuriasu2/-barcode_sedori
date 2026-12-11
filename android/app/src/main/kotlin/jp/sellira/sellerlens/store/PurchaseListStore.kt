package jp.sellira.sellerlens.store

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.ZoneId
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import jp.sellira.sellerlens.api.apiJson
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.models.SkuGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer

/**
 * 仕入れリストの保存(iOS の PurchaseListStore と同じ内容)。`directory/items.json` に全件を1ファイルで持つ。
 * すべての変更は1つの [Mutex] で直列にし、ファイルの読み書きは [io] で行う。
 * 保存に失敗したときはメモリも枝番のカウンタも変えず、失敗を返す。
 * JSON として解釈できないファイルは `items.corrupt-<epochMs>.json` へ退避してから空で始める(上書きしない)。
 * 退避できなかったとき、およびファイルを読み取れなかったとき(JSON の不正ではない)は、ファイルを守るため以後の保存をすべて失敗にする。
 */
class PurchaseListStore(
    private val directory: File,
    private val prefs: KeyValueStore,
    private val analytics: Analytics,
    private val review: ReviewPromptController,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val _items = MutableStateFlow<List<PurchaseListItem>>(emptyList())

    /** 新しく足したものが先頭。 */
    val items: StateFlow<List<PurchaseListItem>> = _items.asStateFlow()

    private val _isLoaded = MutableStateFlow(false)
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    /** 読み込みで起きた問題。プロセスの間は変わらない。問題が無ければ null。 */
    enum class LoadIssue {
        /** 壊れたファイルを別名に退避して、空で始めた。 */
        QUARANTINED,

        /** ファイルを読み出せず(退避もせず)、以後の保存を止めている。 */
        READ_FAILED,
    }

    private val _loadIssue = MutableStateFlow<LoadIssue?>(null)
    val loadIssue: StateFlow<LoadIssue?> = _loadIssue.asStateFlow()

    private val _loadNoticePending = MutableStateFlow(false)

    /** [loadIssue] があり、まだ利用者が案内を閉じていない間 true。 */
    val loadNoticePending: StateFlow<Boolean> = _loadNoticePending.asStateFlow()

    fun acknowledgeLoadNotice() {
        _loadNoticePending.value = false
    }

    private val mutex = Mutex()
    private var loaded = false

    /** 壊れたファイルを退避できなかったとき true。以後の保存を止める。 */
    private var saveBlocked = false

    private val serializer = ListSerializer(PurchaseListItem.serializer())
    private val file get() = File(directory, FILE_NAME)

    suspend fun load() = mutex.withLock { ensureLoaded() }

    /** 枝番を付けて先頭に入れ、保存する。保存できたときだけメモリに反映し、計測とレビュー用の回数を記録して、入れた項目を返す。失敗は null。 */
    suspend fun add(draft: PurchaseListItem): PurchaseListItem? = addDrafts(listOf(draft)).firstOrNull()

    /** 渡した順に先頭へ入れる(渡した順が上から並ぶ)。1 回の書き込みで保存し、入った件数を返す。失敗は 0。 */
    suspend fun addAll(drafts: List<PurchaseListItem>): Int = addDrafts(drafts).size

    private suspend fun addDrafts(drafts: List<PurchaseListItem>): List<PurchaseListItem> {
        if (drafts.isEmpty()) return emptyList()
        return mutex.withLock {
            ensureLoaded()
            val assigned = ArrayList<PurchaseListItem>(drafts.size)
            var counterDate = prefs.getString(SEQ_DATE_KEY)
            var counterSequence = prefs.getInt(SEQ_LAST_KEY) ?: 0
            for (draft in drafts) {
                val today = SkuGenerator.dateString(draft.addedAt, zone)
                val sequence = nextSequence(today, counterDate, counterSequence, _items.value + assigned)
                assigned += draft.copy(skuSequence = sequence, skuSequenceDate = today)
                counterDate = today
                counterSequence = sequence
            }
            val next = assigned + _items.value
            val finalDate = counterDate
            val finalSequence = counterSequence
            val saved = commit(next) {
                prefs.put(SEQ_DATE_KEY, finalDate)
                prefs.put(SEQ_LAST_KEY, finalSequence)
                repeat(assigned.size) {
                    analytics.capture(AnalyticsEvent.PurchaseListAdded)
                    review.recordPurchaseListAdd()
                }
            }
            if (!saved) return@withLock emptyList()
            assigned
        }
    }

    /** 番号を進めずに「次の番号」を返す。 */
    fun peekNextSequence(addedAtMs: Long): Int =
        nextSequence(
            SkuGenerator.dateString(addedAtMs, zone),
            prefs.getString(SEQ_DATE_KEY),
            prefs.getInt(SEQ_LAST_KEY) ?: 0,
            _items.value,
        )

    /** カウンタと、実データ(同じ日の項目)の最大の大きいほう + 1。カウンタが消えても番号が重ならない。 */
    private fun nextSequence(today: String, counterDate: String?, counterSequence: Int, existing: List<PurchaseListItem>): Int {
        val fromItems = existing.filter { it.skuSequenceDate == today }.maxOfOrNull { it.skuSequence ?: 0 } ?: 0
        val fromCounter = if (counterDate == today) counterSequence else 0
        return SkuGenerator.nextSequence(today, maxOf(fromItems, fromCounter), today)
    }

    suspend fun update(id: String, transform: (PurchaseListItem) -> PurchaseListItem): Boolean = mutex.withLock {
        ensureLoaded()
        val current = _items.value
        if (current.none { it.id == id }) return@withLock false
        replaceAll(current.map { if (it.id == id) transform(it) else it })
    }

    /** 保存できたとき(変える項目が無いときも)true。保存に失敗したら false。 */
    suspend fun updateCondition(ids: Set<String>, condition: ListingConditionType): Boolean = mutex.withLock {
        ensureLoaded()
        val current = _items.value
        if (current.none { it.id in ids }) return@withLock true
        replaceAll(current.map { if (it.id in ids) it.copy(condition = condition) else it })
    }

    /** 保存できたとき(消す項目が無いときも)true。保存に失敗したら false。 */
    suspend fun remove(ids: Set<String>): Boolean = mutex.withLock {
        ensureLoaded()
        val current = _items.value
        if (current.none { it.id in ids }) return@withLock true
        replaceAll(current.filter { it.id !in ids })
    }

    suspend fun markListed(id: String, sku: String, nowMs: Long): Boolean =
        update(id) { it.copy(isListed = true, listedSku = sku, listedAt = nowMs, unconfirmedSubmitSku = null) }

    /** 出品済みかどうかは区別しない。 */
    fun contains(asin: String): Boolean = _items.value.any { it.asin == asin }

    /** mutex の中で呼ぶ。保存できたときだけメモリを置き換える。 */
    private suspend fun replaceAll(next: List<PurchaseListItem>): Boolean = commit(next) {}

    /**
     * 「ファイルへの書き込み → メモリへの反映 → [afterSaved](カウンタ・計測など)」を、呼び出し側が
     * 取り消されても最後まで実行する。途中で止まると、ディスクだけが新しくなり、次の保存で変更が消える。
     * mutex を取ったあと・ここへ入る前の取り消しは、何も変えずに取り消しとして扱われる。
     */
    private suspend fun commit(next: List<PurchaseListItem>, afterSaved: () -> Unit): Boolean =
        withContext(NonCancellable) {
            if (!persist(next)) return@withContext false
            _items.value = next
            afterSaved()
            true
        }

    /** mutex の中で呼ぶ。まだ読んでいなければ読む(読む前の変更で既存のファイルを潰さないため)。 */
    private suspend fun ensureLoaded() {
        if (loaded) return
        val result = withContext(io) { readFromDisk() }
        _items.value = result.items
        saveBlocked = result.issue == LoadIssue.READ_FAILED
        _loadIssue.value = result.issue
        _loadNoticePending.value = result.issue != null
        loaded = true
        _isLoaded.value = true
    }

    private class ReadResult(val items: List<PurchaseListItem>, val issue: LoadIssue?)

    private fun readFromDisk(): ReadResult {
        val source = file
        if (!source.exists()) return ReadResult(emptyList(), null)
        // 読み取り自体の失敗(一時的な入出力エラーなど)は、中身の不正とは限らない。退避せず、触らず、保存を止める。
        val text = try {
            source.readText(StandardCharsets.UTF_8)
        } catch (_: Exception) {
            return ReadResult(emptyList(), LoadIssue.READ_FAILED)
        }
        try {
            return ReadResult(apiJson.decodeFromString(serializer, text), null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            return ReadResult(emptyList(), LoadIssue.READ_FAILED)
        } catch (_: Exception) {
            // JSON として解釈できない(想定外の例外も含む)。上書きしないよう別名へ退避する。
        }
        return try {
            val aside = File(directory, "items.corrupt-${System.currentTimeMillis()}.json")
            Files.move(source.toPath(), aside.toPath())
            ReadResult(emptyList(), LoadIssue.QUARANTINED)
        } catch (_: Exception) {
            ReadResult(emptyList(), LoadIssue.READ_FAILED)
        }
    }

    /** 一時ファイルに書いてから置き換える。失敗(または保存停止中)は false。mutex の中で呼ぶ。 */
    private suspend fun persist(list: List<PurchaseListItem>): Boolean {
        if (saveBlocked) return false
        return withContext(io) {
            try {
                if (!directory.isDirectory && !directory.mkdirs()) return@withContext false
                val tmp = File(directory, "$FILE_NAME.tmp")
                // 名前の付け替えより先に、中身をディスクへ確定させる(電源断で空のファイルが残らないように)。
                FileOutputStream(tmp).use { out ->
                    out.write(apiJson.encodeToString(serializer, list).toByteArray(StandardCharsets.UTF_8))
                    out.flush()
                    out.fd.sync()
                }
                try {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (e: Exception) {
                    tmp.delete()
                    throw e
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private companion object {
        const val FILE_NAME = "items.json"
        const val SEQ_DATE_KEY = "purchaseList.skuSeqLastDate"
        const val SEQ_LAST_KEY = "purchaseList.skuSeqLastSequence"
    }
}
