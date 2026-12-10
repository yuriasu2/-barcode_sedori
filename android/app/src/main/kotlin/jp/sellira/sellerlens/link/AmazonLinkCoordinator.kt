package jp.sellira.sellerlens.link

import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import jp.sellira.sellerlens.store.SecretSaveResult
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.store.isLocalDebugServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object AmazonLinkMessages {
    const val TITLE = "Amazon連携"
    const val START_FAILED = "Amazon連携を開始できませんでした。もう一度お試しください。"
    const val RESULT_INVALID = "Amazonからの認可結果を確認できませんでした。もう一度お試しください。"
    const val SAVE_FAILED = "連携の情報をこの端末に保存できませんでした。もう一度お試しください。"
    const val COMPLETED = "SP-API連携が完了しました。"
}

/**
 * Amazon 連携の開始(ログイン URL の組み立て)と戻り(検証・復号・保存)の調整役。
 * 進行中の鍵は1つだけ持ち、メモリ上だけに置く。戻りが来たら成否にかかわらず捨てる(1回限り)。
 */
class AmazonLinkCoordinator(
    private val settings: SettingsStore,
    private val analytics: Analytics,
    private val serverUrl: () -> String,
    private val isDebug: Boolean,
    private val elapsedMs: () -> Long,
    private val newKeyPair: () -> SpApiAuthCrypto.AppKeyPair = SpApiAuthCrypto::generateKeyPair,
) {
    private class Flow(val keyPair: SpApiAuthCrypto.AppKeyPair, val startedAt: Long)

    private val lock = Any()
    private var pending: Flow? = null

    private val _message = MutableStateFlow<String?>(null)

    /** 結果ダイアログに出す1件。 */
    val message: StateFlow<String?> = _message.asStateFlow()

    fun consumeMessage() {
        _message.value = null
    }

    /** 開く URL を返す。始められなければ null を返し、message に START_FAILED を入れる。前の流れの鍵は捨てる。 */
    fun begin(): String? {
        synchronized(lock) { pending = null }
        val base = serverUrl().trim()
        val url = base.toHttpUrlOrNull()
        val allowed = url != null && (url.isHttps || (isDebug && isLocalDebugServer(base)))
        if (!allowed) {
            _message.value = AmazonLinkMessages.START_FAILED
            return null
        }
        val keyPair = try {
            newKeyPair()
        } catch (_: Exception) {
            _message.value = AmazonLinkMessages.START_FAILED
            return null
        }
        val login = url!!.newBuilder()
            .encodedPath("/oauth/login")
            .query(null)
            .fragment(null)
            .addQueryParameter("platform", "android")
            .addQueryParameter("pk", SpApiAuthCrypto.base64UrlEncode(keyPair.publicKeyRaw))
            .build()
        synchronized(lock) { pending = Flow(keyPair, elapsedMs()) }
        return login.toString()
    }

    /** 自分宛ての URL なら true。進行中の鍵は、成否にかかわらずここで捨てる。 */
    suspend fun handleCallback(url: String): Boolean {
        val parsed = SpApiAuthCallback.parse(url)
        if (parsed === SpApiAuthCallback.NotOurs) return false
        // 取り出しと破棄は不可分に行う(同時に2回来ても鍵を使えるのは1回だけ)。
        val flow = synchronized(lock) { pending.also { pending = null } }
        val credentials = if (flow != null && parsed is SpApiAuthCallback.Encrypted &&
            elapsedMs() - flow.startedAt <= FLOW_TTL_MS
        ) {
            SpApiAuthCrypto.decrypt(flow.keyPair, parsed.epk, parsed.iv, parsed.ct)
                ?.let { SpApiAuthCallback.credentials(it) }
        } else {
            null
        }
        if (credentials == null) {
            // 直前の成功の案内がまだ読まれていないとき(遅れて届いた2回目の戻り)は、上書きせず無視する。
            if (flow == null && _message.value == AmazonLinkMessages.COMPLETED) return true
            _message.value = AmazonLinkMessages.RESULT_INVALID
            return true
        }
        when (settings.saveSpapiLink(credentials.refreshToken, credentials.sellerId)) {
            SecretSaveResult.SAVED -> {
                analytics.capture(AnalyticsEvent.AmazonLinkCompleted)
                _message.value = AmazonLinkMessages.COMPLETED
            }
            SecretSaveResult.INVALID_CHARACTERS -> _message.value = AmazonLinkMessages.RESULT_INVALID
            SecretSaveResult.STORAGE_FAILED -> _message.value = AmazonLinkMessages.SAVE_FAILED
        }
        return true
    }

    /** 進行中の鍵を捨てる。 */
    fun cancel() {
        synchronized(lock) { pending = null }
    }

    /** ブラウザを開けなかったとき: 鍵を捨て、message に START_FAILED を入れる。 */
    fun failStart() {
        cancel()
        _message.value = AmazonLinkMessages.START_FAILED
    }

    companion object {
        const val FLOW_TTL_MS = 600_000L
    }
}
