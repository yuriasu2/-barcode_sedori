package jp.sellira.sellerlens.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** 通常の設定値(秘密値以外)の保存先。読み取りは同期で、書いた直後に読める。 */
interface KeyValueStore {
    fun getString(key: String): String?

    fun getBoolean(key: String): Boolean?

    fun getInt(key: String): Int?

    /** `value` は String / Boolean / Int のいずれか。`null` なら削除する。 */
    fun put(key: String, value: Any?)
}

/** DataStore のファイル `settings` は1プロセスに1つだけ作れるので、ここで1回だけ宣言する。 */
private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * DataStore(Preferences)を裏に持つ [KeyValueStore]。生成時に保存済みの値を1回だけ同期で読み込み
 * (ディスクI/Oが起きるので、メインスレッドでの生成は起動時の1回に留める)、以後はメモリ上の写しから読む。
 * 書き込みはメモリへ即時反映し、ディスクへは `put` の呼び出し順どおりに1本のキュー経由で書く。
 *
 * アプリ内でこのクラスを生成するのは1回だけにすること(同じファイルを開く DataStore は
 * 1プロセスに1つしか作れない)。
 */
class DataStoreKeyValueStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    scope: CoroutineScope,
) : KeyValueStore {
    constructor(context: Context, scope: CoroutineScope) :
        this(context.applicationContext.settingsDataStore, scope)

    private sealed interface Op {
        class Write(val key: String, val value: Any?) : Op

        class Flush(val done: CompletableDeferred<Unit>) : Op
    }

    private val cache = ConcurrentHashMap<String, Any>()
    private val lock = Any()
    private val queue = Channel<Op>(Channel.UNLIMITED)

    init {
        val initial = try {
            runBlocking { dataStore.data.first() }.asMap().mapKeys { it.key.name }
        } catch (e: Exception) {
            emptyMap() // 読めない保存データは空として始める(次の書き込みで置き換わる)
        }
        cache.putAll(initial)
        scope.launch {
            for (op in queue) {
                when (op) {
                    is Op.Write -> write(op)
                    is Op.Flush -> op.done.complete(Unit)
                }
            }
        }
    }

    override fun getString(key: String): String? = cache[key] as? String

    override fun getBoolean(key: String): Boolean? = cache[key] as? Boolean

    override fun getInt(key: String): Int? = cache[key] as? Int

    override fun put(key: String, value: Any?) {
        require(value == null || value is String || value is Boolean || value is Int) {
            "未対応の型: ${value?.javaClass?.name}"
        }
        // メモリへの反映とキューへの追加を不可分にし、並行する put でも最後にメモリへ入った値が最後にディスクへ書かれる
        synchronized(lock) {
            if (value == null) cache.remove(key) else cache[key] = value
            queue.trySend(Op.Write(key, value))
        }
    }

    /** これまでの `put` がすべてディスクへ書かれる(または失敗する)まで待つ。テスト用。 */
    internal suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        queue.send(Op.Flush(done))
        done.await()
    }

    private suspend fun write(op: Op.Write) {
        try {
            dataStore.edit { prefs ->
                // 同名キーが別の型で残っていても置き換えられるよう、先に消す
                prefs.asMap().keys.firstOrNull { it.name == op.key }?.let { prefs.remove(it) }
                when (val v = op.value) {
                    null -> Unit
                    is String -> prefs[stringPreferencesKey(op.key)] = v
                    is Boolean -> prefs[booleanPreferencesKey(op.key)] = v
                    is Int -> prefs[intPreferencesKey(op.key)] = v
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // ディスクへの書き込み失敗でアプリを落とさない。メモリ上の値は残り、後続の書き込みは続ける。
        }
    }
}
