package jp.sellira.sellerlens.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.store.SecretSaveResult
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.ui.link.ConnectionTestResult
import jp.sellira.sellerlens.ui.search.SearchErrorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Keepa 連携画面の状態。入力中のキーはこの ViewModel の [UiState.input] だけが持つ(画面の
 * savedInstanceState には載せない)。確定は「保存」で行い、入力しただけでは保存しない。
 */
class KeepaLinkViewModel(
    private val settings: SettingsStore,
    private val api: ApiClient,
) : ViewModel() {

    data class UiState(
        val input: String,
        val hasSavedKey: Boolean,
        val isDirty: Boolean,
        val errorText: String? = null,
        val savedNotice: Boolean = false,
        val isTesting: Boolean = false,
        val testResult: ConnectionTestResult? = null,
    ) {
        // input は平文のキー。ログや例外の文言に出ないよう、値も長さも出さない。
        override fun toString(): String =
            "UiState(input=<hidden>, hasSavedKey=$hasSavedKey, isDirty=$isDirty, errorText=$errorText, " +
                "savedNotice=$savedNotice, isTesting=$isTesting, testResult=$testResult)"
    }

    private data class Local(
        val input: String,
        val errorText: String? = null,
        val savedNotice: Boolean = false,
        val isTesting: Boolean = false,
        val testResult: ConnectionTestResult? = null,
    ) {
        override fun toString(): String =
            "Local(input=<hidden>, errorText=$errorText, savedNotice=$savedNotice, isTesting=$isTesting, testResult=$testResult)"
    }

    private val local = MutableStateFlow(Local(input = settings.keepaApiKey.value))

    val uiState: StateFlow<UiState> = combine(local, settings.keepaApiKey, ::toUiState)
        .stateIn(viewModelScope, SharingStarted.Eagerly, toUiState(local.value, settings.keepaApiKey.value))

    private fun toUiState(l: Local, saved: String) = UiState(
        input = l.input,
        hasSavedKey = saved.isNotEmpty(),
        isDirty = l.input != saved,
        errorText = l.errorText,
        savedNotice = l.savedNotice,
        isTesting = l.isTesting,
        testResult = l.testResult,
    )

    fun onInputChange(text: String) {
        local.value = local.value.copy(input = text, errorText = null, savedNotice = false)
    }

    /** 入力を保存する。空(空白のみを含む)の入力はキーの削除として扱う。 */
    fun save() {
        val raw = local.value.input
        viewModelScope.launch {
            // 接続テストを取り消すのは、キーが実際に変わった分岐だけ(拒否されたときは進行中のテストも結果も残す)。
            if (raw.isBlank()) {
                settings.clearKeepaApiKey()
                cancelTest()
                local.value = local.value.copy(input = "", errorText = null, savedNotice = false)
                return@launch
            }
            when (settings.saveKeepaApiKey(raw)) {
                SecretSaveResult.SAVED -> {
                    cancelTest()
                    local.value = local.value.copy(
                        input = settings.keepaApiKey.value, errorText = null, savedNotice = true,
                    )
                }
                SecretSaveResult.INVALID_CHARACTERS -> local.value = local.value.copy(
                    errorText = INVALID_CHARACTERS_MESSAGE, savedNotice = false,
                )
                SecretSaveResult.STORAGE_FAILED -> local.value = local.value.copy(
                    errorText = STORAGE_FAILED_MESSAGE, savedNotice = false,
                )
            }
        }
    }

    /** 確認なしで保存済みのキーと入力を消す(入力し直せば戻せるため)。 */
    fun delete() {
        viewModelScope.launch {
            settings.clearKeepaApiKey()
            cancelTest()
            local.value = local.value.copy(input = "", errorText = null, savedNotice = false)
        }
    }

    private val lock = Any()
    private var generation = 0
    private var testJob: Job? = null

    /** 接続テスト。テスト中の呼び出しは無視する。 */
    fun testConnection() {
        val myGeneration = synchronized(lock) {
            if (local.value.isTesting) return
            local.value = local.value.copy(isTesting = true)
            generation
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                val r = api.keepaTest()
                if (r.ok) {
                    val tokens = r.tokensLeft
                    ConnectionTestResult(
                        ConnectionTestResult.SUCCESS_TITLE,
                        if (tokens != null) "残トークン数: $tokens" else SUCCESS_MESSAGE,
                    )
                } else {
                    ConnectionTestResult(ConnectionTestResult.FAILURE_TITLE, r.message ?: FAILURE_MESSAGE)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ConnectionTestResult(ConnectionTestResult.FAILURE_TITLE, SearchErrorText.message(e))
            }
            // 画面が閉じられて(またはキーが変わって)取り消された後の結果は書かない。
            synchronized(lock) {
                if (generation == myGeneration) {
                    local.value = local.value.copy(isTesting = false, testResult = result)
                    testJob = null
                }
            }
        }
        synchronized(lock) { testJob = job }
        job.start()
    }

    fun dismissTestResult() {
        local.value = local.value.copy(testResult = null)
    }

    /** 画面が閉じられたとき: 進行中の接続テストを取り消し、表示の状態を初期化し、入力を保存済みの値に戻す。 */
    fun onScreenClosed() {
        cancelTest()
        local.value = Local(input = settings.keepaApiKey.value)
    }

    private fun cancelTest() {
        synchronized(lock) {
            generation++
            testJob?.cancel()
            testJob = null
            local.value = local.value.copy(isTesting = false, testResult = null)
        }
    }

    companion object {
        const val SUCCESS_MESSAGE = "Keepaに接続できました。"
        const val FAILURE_MESSAGE = "Keepaへの接続に失敗しました。"
        const val INVALID_CHARACTERS_MESSAGE = "APIキーに使えない文字が含まれています。"
        const val STORAGE_FAILED_MESSAGE = "APIキーをこの端末に保存できませんでした。もう一度お試しください。"
    }
}
