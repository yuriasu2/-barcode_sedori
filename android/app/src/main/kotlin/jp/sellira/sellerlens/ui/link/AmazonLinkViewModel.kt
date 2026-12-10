package jp.sellira.sellerlens.ui.link

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.link.AmazonLinkCoordinator
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.ui.search.SearchErrorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 連携の状態表示。再連携が必要なときは「連携済み」より優先する(iOS 版と同じ)。 */
enum class AmazonLinkStatus {
    RELINK_NEEDED, LINKED, UNLINKED;

    companion object {
        fun of(needsRelink: Boolean, usable: Boolean): AmazonLinkStatus = when {
            needsRelink -> RELINK_NEEDED
            usable -> LINKED
            else -> UNLINKED
        }
    }
}

/** 接続テストの結果ダイアログに出す内容。 */
data class ConnectionTestResult(val title: String, val message: String) {
    companion object {
        const val SUCCESS_TITLE = "接続成功"
        const val FAILURE_TITLE = "接続失敗"
    }
}

/** Amazon 連携画面の状態。ログイン URL の組み立ては [AmazonLinkCoordinator] に任せる。 */
class AmazonLinkViewModel(
    private val settings: SettingsStore,
    private val api: ApiClient,
    private val link: AmazonLinkCoordinator,
) : ViewModel() {

    val status: StateFlow<AmazonLinkStatus> =
        combine(settings.needsSpApiRelink, settings.spApiLinkUsable, AmazonLinkStatus::of)
            .stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                AmazonLinkStatus.of(settings.needsSpApiRelink.value, settings.spApiLinkUsable.value),
            )

    private val _isTesting = MutableStateFlow(false)
    val isTesting: StateFlow<Boolean> = _isTesting.asStateFlow()

    private val _testResult = MutableStateFlow<ConnectionTestResult?>(null)
    val testResult: StateFlow<ConnectionTestResult?> = _testResult.asStateFlow()

    /** ブラウザで開く URL。始められなければ null(理由は link.message に入る)。 */
    fun loginUrl(): String? = link.begin()

    /** ブラウザを開けなかったとき。 */
    fun onBrowserFailed() = link.failStart()

    /** 確認なしで連携を解除する(iOS と同じ)。出品者 ID は残る。 */
    fun unlink() {
        // 解除したあとに古い接続テストの結果が出ないよう、進行中のテストと結果の表示を取り消す。
        cancelTest()
        viewModelScope.launch { settings.clearSpapiLink() }
    }

    private val lock = Any()
    private var generation = 0
    private var testJob: Job? = null

    /** 接続テスト。テスト中の呼び出しは無視する。 */
    fun testConnection() {
        val myGeneration = synchronized(lock) {
            if (!_isTesting.compareAndSet(false, true)) return
            generation
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                val r = api.spapiTest()
                if (r.ok) {
                    ConnectionTestResult(SUCCESS_TITLE, SUCCESS_MESSAGE)
                } else {
                    ConnectionTestResult(FAILURE_TITLE, r.message ?: FAILURE_MESSAGE)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ConnectionTestResult(FAILURE_TITLE, SearchErrorText.message(e))
            }
            // 画面が閉じられて取り消された後の結果は書かない。
            synchronized(lock) {
                if (generation == myGeneration) {
                    _testResult.value = result
                    _isTesting.value = false
                    testJob = null
                }
            }
        }
        synchronized(lock) { testJob = job }
        job.start()
    }

    /** 画面が閉じられたとき: 進行中の接続テストを取り消し、結果と進行中の表示を初期化する。 */
    fun onScreenClosed() = cancelTest()

    private fun cancelTest() {
        synchronized(lock) {
            generation++
            testJob?.cancel()
            testJob = null
            _testResult.value = null
            _isTesting.value = false
        }
    }

    fun dismissTestResult() {
        _testResult.value = null
    }

    companion object {
        const val SUCCESS_TITLE = ConnectionTestResult.SUCCESS_TITLE
        const val SUCCESS_MESSAGE = "SP-APIに接続できました。"
        const val FAILURE_TITLE = ConnectionTestResult.FAILURE_TITLE
        const val FAILURE_MESSAGE = "SP-APIへの接続に失敗しました。"
    }
}
