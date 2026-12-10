package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.api.apiJson
import jp.sellira.sellerlens.models.ScanHistoryItem
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * [ScanHistoryItem] を100件単位の JSON ファイル(chunk-00000001.json …)へ保存する永続化層。
 * iOS の HistoryChunkStorage と同じ仕様。1ファイルは新しいものが先頭、読むときは連番の降順。
 * 壊れたチャンクは読み飛ばす。スレッド安全のため全操作を直列にする。
 */
class HistoryChunkStorage(
    private val directory: File,
    private val maxItems: Int = 5000,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    /** 次に読むべき、より古い位置。チャンクが疎になってもオフセットまで持つので記録が欠けない。 */
    data class Cursor(val sequence: Int, val offset: Int)

    data class Page(val items: List<ScanHistoryItem>, val nextCursor: Cursor?, val totalCount: Int)

    private class Chunk(val sequence: Int, val file: File)

    private val limit = maxOf(1, maxItems)
    private val serializer = ListSerializer(ScanHistoryItem.serializer())

    /** 有効な件数の控え。append のたびに全チャンクを読み直さないために持つ。 */
    private var cachedTotal: Int? = null

    /** 指定ページを新しい順で読む。[after] が null なら最新ページから。 */
    @Synchronized
    fun loadPage(limit: Int, after: Cursor? = null): Page {
        val pageLimit = maxOf(1, limit)
        val chunks = chunks(descending = true)
        // 件数を数えるついでに読んだ中身を使い回す(ページ取得で同じファイルを2度読まない)。
        val contents = HashMap<Int, List<ScanHistoryItem>>()
        var total = 0
        for (c in chunks) {
            val items = read(c) ?: continue
            contents[c.sequence] = items
            total += items.size
        }
        cachedTotal = total

        val items = ArrayList<ScanHistoryItem>()
        var next: Cursor? = null
        for (c in chunks) {
            val offset = when {
                after == null -> 0
                c.sequence > after.sequence -> continue
                c.sequence == after.sequence -> after.offset
                else -> 0
            }
            val chunkItems = contents[c.sequence] ?: continue
            if (offset >= chunkItems.size) continue
            val end = minOf(chunkItems.size, offset + (pageLimit - items.size))
            items.addAll(chunkItems.subList(offset, end))
            if (items.size >= pageLimit) {
                next = if (end < chunkItems.size) {
                    Cursor(c.sequence, end)
                } else {
                    chunks.firstOrNull { it.sequence < c.sequence }?.let { Cursor(it.sequence, 0) }
                }
                break
            }
        }
        return Page(items, next, total)
    }

    /** 最新チャンクへ1件追加する。再書き込みは最大100件のチャンク1つだけ。 */
    @Synchronized
    fun append(item: ScanHistoryItem) {
        val chunks = chunks(descending = true)
        val current = cachedTotal ?: countValid(chunks)
        val newest = chunks.firstOrNull()
        val newestItems = newest?.let { read(it) }
        if (newest != null && newestItems != null && newestItems.size < CHUNK_SIZE) {
            write(listOf(item) + newestItems, newest.file)
        } else {
            val sequence = (chunks.maxOfOrNull { it.sequence } ?: 0) + 1
            write(listOf(item), chunkFile(sequence))
        }
        cachedTotal = current + 1
        trimOldestIfNeeded()
    }

    /** 指定 ID の履歴を、未ロードの古いチャンクも含めて更新する。見つかれば true。 */
    @Synchronized
    fun update(id: String, transform: (ScanHistoryItem) -> ScanHistoryItem): Boolean {
        for (c in chunks(descending = true)) {
            val items = read(c) ?: continue
            val index = items.indexOfFirst { it.id == id }
            if (index < 0) continue
            val updated = items.toMutableList()
            updated[index] = transform(items[index])
            write(updated, c.file)
            return true
        }
        return false
    }

    /** 指定 ID の履歴を削除する。空になったチャンクのファイルは消すが、詰め直しはしない。 */
    @Synchronized
    fun remove(ids: Set<String>) {
        if (ids.isEmpty()) return
        val chunks = chunks(descending = true)
        val existing = cachedTotal ?: countValid(chunks)
        var removed = 0
        for (c in chunks) {
            val items = read(c) ?: continue
            val kept = items.filter { it.id !in ids }
            if (kept.size == items.size) continue
            removed += items.size - kept.size
            if (kept.isEmpty()) c.file.delete() else write(kept, c.file)
        }
        cachedTotal = maxOf(0, existing - removed)
    }

    @Synchronized
    fun clear() {
        directory.deleteRecursively()
        cachedTotal = 0
    }

    /** 全チャンクを検索する。空(空白のみ)なら全件を新しい順で返す。 */
    @Synchronized
    fun search(query: String): List<ScanHistoryItem> {
        val normalized = query.trim()
        if (normalized.isEmpty()) return allItems()
        val lower = normalized.lowercase()
        val dateFormat = DateTimeFormatter.ofPattern("M/d", Locale.JAPAN).withZone(zone)
        val matches = ArrayList<ScanHistoryItem>()
        for (c in chunks(descending = true)) {
            val items = read(c) ?: continue
            for (item in items) {
                val hit = item.title?.lowercase()?.contains(lower) == true ||
                    (item.isbn13 ?: item.scannedCode).lowercase().contains(lower) ||
                    dateFormat.format(java.time.Instant.ofEpochMilli(item.scannedAt)).contains(normalized)
                if (hit) matches.add(item)
            }
        }
        return matches
    }

    /** 読めるチャンクの全件を新しい順で返す。 */
    @Synchronized
    internal fun allItems(): List<ScanHistoryItem> {
        val result = ArrayList<ScanHistoryItem>()
        for (c in chunks(descending = true)) read(c)?.let { result.addAll(it) }
        cachedTotal = result.size
        return result
    }

    /** seedDummyItems 専用。リリースでは呼ばれない。[newestFirst](新しい順)で保存内容をまるごと置き換える。 */
    @Synchronized
    internal fun replace(newestFirst: List<ScanHistoryItem>) {
        clear()
        val limited = newestFirst.take(limit)
        if (limited.isEmpty()) return
        val groups = limited.chunked(CHUNK_SIZE)
        groups.forEachIndexed { index, group -> write(group, chunkFile(groups.size - index)) }
        cachedTotal = limited.size
    }

    private fun trimOldestIfNeeded() {
        var remaining = (cachedTotal ?: return) - limit
        while (remaining > 0) {
            val oldest = chunks(descending = false).firstOrNull { c -> read(c)?.isNotEmpty() == true } ?: break
            val items = read(oldest) ?: break
            val kept = items.dropLast(1)
            if (kept.isEmpty()) oldest.file.delete() else write(kept, oldest.file)
            remaining--
            cachedTotal = maxOf(0, (cachedTotal ?: 0) - 1)
        }
    }

    private fun chunks(descending: Boolean): List<Chunk> {
        val files = directory.listFiles() ?: return emptyList()
        val list = files.mapNotNull { f ->
            val name = f.name
            if (!name.startsWith("chunk-") || !name.endsWith(".json")) return@mapNotNull null
            val number = name.removePrefix("chunk-").removeSuffix(".json")
            if (number.isEmpty() || !number.all { it in '0'..'9' }) return@mapNotNull null
            val sequence = number.toIntOrNull() ?: return@mapNotNull null
            if (sequence > 0) Chunk(sequence, f) else null
        }
        return if (descending) list.sortedByDescending { it.sequence } else list.sortedBy { it.sequence }
    }

    private fun countValid(chunks: List<Chunk>): Int = chunks.sumOf { read(it)?.size ?: 0 }

    private fun chunkFile(sequence: Int) = File(directory, "chunk-%08d.json".format(sequence))

    /** 壊れた・読めないチャンクは null(呼び出し側で読み飛ばす)。 */
    private fun read(chunk: Chunk): List<ScanHistoryItem>? = try {
        apiJson.decodeFromString(serializer, chunk.file.readText(StandardCharsets.UTF_8))
    } catch (_: Exception) {
        null
    }

    /** 一時ファイルに書いてから名前を付け替える。途中で落ちても壊れたチャンクを残さない。 */
    private fun write(items: List<ScanHistoryItem>, target: File) {
        directory.mkdirs()
        val tmp = File(directory, target.name + ".tmp")
        tmp.writeText(apiJson.encodeToString(serializer, items), StandardCharsets.UTF_8)
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    companion object {
        const val CHUNK_SIZE = 100
    }
}
