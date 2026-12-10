package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.models.ServerNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * サーバーの障害告知・お知らせを起動後に1回だけ取得し、未読ならポップアップ表示用に保持する(iOS 版 NoticeStore と同じ)。
 *
 * 告知の本文は保存しない(既読の id だけを保存する)。取得に失敗したら何もしない。
 * 告知の中身(タイトル・本文・URL)はログに出さず、分析基盤にも送らない。
 */
class NoticeStore(
    private val api: ApiClient,
    private val prefs: KeyValueStore,
    private val scope: CoroutineScope,
    private val displayDelayMillis: Long = 2000,
    private val presentationDelay: suspend (Long) -> Unit = { delay(it) },
    private val onNoticeFetched: () -> Unit = {},
) {
    private val _pending = MutableStateFlow<ServerNotice?>(null)

    /** 表示すべき告知。無い・取得に失敗・既読のときは null。 */
    val pending: StateFlow<ServerNotice?> = _pending.asStateFlow()

    private val started = AtomicBoolean(false)

    /** 取得と判定が終わるまで続く処理。テストが完了を待つための入口。 */
    @Volatile
    internal var fetchJob: Job? = null
        private set

    /** 1プロセスにつき1回だけ取得する。2回目以降(画面の作り直しを含む)は何もしない。 */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        fetchJob = scope.launch { refresh() }
    }

    private suspend fun refresh() {
        val notice = try {
            api.fetchNotice()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // 取得失敗は黙って何もしない
        } ?: return
        if (notice.id == prefs.getString(LAST_SHOWN_ID_KEY)) return
        // 障害を知らせた直後にレビュー依頼を出さないよう、表示を待たず取得できた時点で知らせる。
        onNoticeFetched()
        // 表示だけ遅らせる。起動直後は他のダイアログと重ならないよう間を空ける。
        presentationDelay(displayDelayMillis)
        _pending.value = notice
    }

    /** 閉じたときに呼ぶ。表示した告知の id を既読として保存し、[pending] を空にする。 */
    fun markShown() {
        val notice = _pending.value ?: return
        prefs.put(LAST_SHOWN_ID_KEY, notice.id)
        _pending.value = null
    }

    companion object {
        const val LAST_SHOWN_ID_KEY = "notice.lastShownId"
    }
}
