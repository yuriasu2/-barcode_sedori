package jp.sellira.sellerlens.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.store.GraphArchive
import jp.sellira.sellerlens.store.GraphRepository
import jp.sellira.sellerlens.store.ScanHistoryStore
import jp.sellira.sellerlens.store.ScanQuotaStore
import jp.sellira.sellerlens.store.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 設定タブの状態。履歴の削除、サーバー URL の編集と接続テスト(デバッグビルドのみ使う)を扱う。 */
class SettingsViewModel(
    private val settings: SettingsStore,
    private val api: ApiClient,
    private val history: ScanHistoryStore,
    private val graphArchive: GraphArchive,
    private val graphs: GraphRepository,
    private val quota: ScanQuotaStore,
    /** デバッグビルドだけ値が入る(local.properties の debug.adminToken)。画面・ログ・例外に出さない。 */
    private val adminToken: String,
    val isDebug: Boolean,
) : ViewModel() {

    /** iOS 版 SettingsViewModel.connectionState に当たる。 */
    sealed interface ConnectionState {
        data object Idle : ConnectionState
        data object Testing : ConnectionState
        data object Success : ConnectionState
        data class Failure(val message: String) : ConnectionState
    }

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    /** 成功・失敗の文言。実行前・実行中は null。 */
    val connectionMessage: StateFlow<String?> = _connectionState
        .map { state ->
            when (state) {
                ConnectionState.Success -> SUCCESS_MESSAGE
                is ConnectionState.Failure -> state.message
                ConnectionState.Idle, ConnectionState.Testing -> null
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val serverURLString: StateFlow<String> = settings.serverURLString

    private val lock = Any()
    private var generation = 0
    private var testJob: Job? = null

    fun setServerURLString(value: String) {
        // Compose が同じ文字列を再送しても、実行中の確認や結果を消さない。
        if (value == settings.serverURLString.value) return
        settings.setServerURLString(value)
        // URL を変えたら、実行中の確認を取り消して Idle に戻す(古い URL への結果を新しい URL の下に出さない)。
        synchronized(lock) {
            generation++
            testJob?.cancel()
            testJob = null
            _connectionState.value = ConnectionState.Idle
        }
    }

    /** GET /health で疎通を確認する。実行中に呼ばれたら無視する。 */
    fun testConnection() {
        val myGeneration = synchronized(lock) {
            if (_connectionState.value == ConnectionState.Testing) return
            _connectionState.value = ConnectionState.Testing
            generation
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                api.testConnection()
                ConnectionState.Success
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ConnectionState.Failure(e.message ?: e.toString())
            }
            // 取り消された(URL が変わった)確認の結果は、取り消しと同時に届いても書かない。
            synchronized(lock) {
                if (generation == myGeneration) {
                    _connectionState.value = result
                    testJob = null
                }
            }
        }
        val stillCurrent = synchronized(lock) {
            (generation == myGeneration).also { if (it) testJob = job }
        }
        if (stillCurrent) job.start() else job.cancel()
    }

    /** 履歴、保存したグラフ、グラフのメモリキャッシュを消す(iOS 版の「検索履歴を削除」と同じ)。 */
    fun clearHistory() {
        viewModelScope.launch {
            history.clear()
            graphArchive.removeAll()
            graphs.clearMemoryCache()
        }
    }

    /** デバッグビルド専用: ダミーの履歴を5,000件生成する。 */
    fun seedDummyHistory() {
        if (!isDebug) return
        viewModelScope.launch { history.seedDummyItems(DUMMY_COUNT) }
    }

    private val _quotaResetResultText = MutableStateFlow<String?>(null)
    val quotaResetResultText: StateFlow<String?> = _quotaResetResultText

    private val _isResettingQuota = MutableStateFlow(false)
    /** 要求の途中は true。ボタンを押せなくして二重送信を防ぐ。 */
    val isResettingQuota: StateFlow<Boolean> = _isResettingQuota

    val canResetQuota: Boolean get() = adminToken.isNotBlank()

    /** デバッグビルド専用: 今のサーバーの無料枠を戻す。失敗の文言にエラーの中身(トークンを含みうる)を出さない。 */
    fun resetQuota() {
        if (!isDebug || !canResetQuota) return
        if (!_isResettingQuota.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val result = api.resetQuota(adminToken)
                quota.apply(result)
                _quotaResetResultText.value = "リセットしました(残り${result.unitsRemaining ?: 0}回)"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _quotaResetResultText.value = FAILURE_MESSAGE
            } finally {
                _isResettingQuota.value = false
            }
        }
    }

    companion object {
        const val FAILURE_MESSAGE = "失敗しました"
        const val DUMMY_COUNT = ScanHistoryStore.MAX_ITEMS
        const val SUCCESS_MESSAGE = "サーバーに接続できました。"
    }
}
