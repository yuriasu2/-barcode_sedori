package jp.sellira.sellerlens.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.store.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 設定タブの状態。サーバー URL の編集と接続テスト(デバッグビルドのみ使う)を扱う。 */
class SettingsViewModel(
    private val settings: SettingsStore,
    private val api: ApiClient,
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

    fun setServerURLString(value: String) {
        settings.setServerURLString(value)
        // URL を変えたら以前の結果は無効。実行中(Testing)の確認は止めない。
        _connectionState.update { if (it == ConnectionState.Testing) it else ConnectionState.Idle }
    }

    /** GET /health で疎通を確認する。実行中に呼ばれたら無視する。 */
    fun testConnection() {
        while (true) {
            val current = _connectionState.value
            if (current == ConnectionState.Testing) return
            if (_connectionState.compareAndSet(current, ConnectionState.Testing)) break
        }
        viewModelScope.launch {
            _connectionState.value = try {
                api.testConnection()
                ConnectionState.Success
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ConnectionState.Failure(e.message ?: e.toString())
            }
        }
    }

    companion object {
        const val SUCCESS_MESSAGE = "サーバーに接続できました。"
    }
}
