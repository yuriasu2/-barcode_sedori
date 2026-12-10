package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.models.LinkButtonKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class SecretSaveResult { SAVED, INVALID_CHARACTERS, STORAGE_FAILED }

object SecretValue {
    /** 前後の空白と改行を除く。残りが空、または 0x21〜0x7E 以外を含めば null。 */
    fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.all { it.code in 0x21..0x7E }) trimmed else null
    }
}

/**
 * アプリの設定。iOS 版 SettingsStore の該当項目と同じ挙動。
 * 秘密値(SP-API の refresh token、セラーID、Keepa キー)は [SecureStore] にだけ保存し、
 * ログには出さない。
 */
class SettingsStore(
    private val prefs: KeyValueStore,
    private val secure: SecureStore,
    private val isDebug: Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _serverURLString = MutableStateFlow(
        if (isDebug) prefs.getString(SERVER_URL_KEY) ?: DEFAULT_SERVER_URL else DEFAULT_SERVER_URL,
    )
    val serverURLString: StateFlow<String> = _serverURLString.asStateFlow()

    private val _spapiLinkEnabled = MutableStateFlow(prefs.getBoolean(SPAPI_LINK_ENABLED_KEY) ?: false)
    val spapiLinkEnabled: StateFlow<Boolean> = _spapiLinkEnabled.asStateFlow()

    private val _spapiRefreshToken = MutableStateFlow(secure.get(REFRESH_TOKEN_KEY) ?: "")
    val spapiRefreshToken: StateFlow<String> = _spapiRefreshToken.asStateFlow()

    private val _spapiSellerId = MutableStateFlow(secure.get(SELLER_ID_KEY) ?: "")
    val spapiSellerId: StateFlow<String> = _spapiSellerId.asStateFlow()

    private val _keepaApiKey = MutableStateFlow(secure.get(KEEPA_KEY) ?: "")
    val keepaApiKey: StateFlow<String> = _keepaApiKey.asStateFlow()

    private val _linkButtons = MutableStateFlow(LinkButtonKind.decodeList(prefs.getString(LINK_BUTTONS_KEY)))
    val linkButtons: StateFlow<List<LinkButtonKind>> = _linkButtons.asStateFlow()

    private val _linkSearchByModelNumber = MutableStateFlow(prefs.getBoolean(LINK_SEARCH_BY_MODEL_NUMBER_KEY) ?: false)
    val linkSearchByModelNumber: StateFlow<Boolean> = _linkSearchByModelNumber.asStateFlow()

    private val _scanSuccessHapticsEnabled = MutableStateFlow(prefs.getBoolean(SCAN_SUCCESS_HAPTICS_KEY) ?: true)
    val scanSuccessHapticsEnabled: StateFlow<Boolean> = _scanSuccessHapticsEnabled.asStateFlow()

    /** リリースビルドでは常に本番サーバー(設定しても変わらない)。 */
    fun setServerURLString(value: String) {
        if (!isDebug) return
        _serverURLString.value = value
        prefs.put(SERVER_URL_KEY, value)
    }

    /** 4個・重複なしのときだけ保存する。それ以外は無視(iOS と同じ)。 */
    fun setLinkButtons(kinds: List<LinkButtonKind>) {
        if (!LinkButtonKind.isValidSelection(kinds)) return
        _linkButtons.value = kinds
        prefs.put(LINK_BUTTONS_KEY, LinkButtonKind.encodeList(kinds))
    }

    fun setLinkSearchByModelNumber(value: Boolean) {
        _linkSearchByModelNumber.value = value
        prefs.put(LINK_SEARCH_BY_MODEL_NUMBER_KEY, value)
    }

    fun setScanSuccessHapticsEnabled(value: Boolean) {
        _scanSuccessHapticsEnabled.value = value
        prefs.put(SCAN_SUCCESS_HAPTICS_KEY, value)
    }

    val isSpApiLinkUsable: Boolean
        get() = _spapiLinkEnabled.value && _spapiRefreshToken.value.isNotBlank()

    val isKeepaKeyUsable: Boolean
        get() = _keepaApiKey.value.isNotBlank()

    /** 保存とメモリ更新の間に別の保存・解除が割り込まないよう、4つの書き込み関数を直列にする。 */
    private val writeMutex = Mutex()

    private val _spApiLinkUsable = MutableStateFlow(isSpApiLinkUsable)
    val spApiLinkUsable: StateFlow<Boolean> = _spApiLinkUsable.asStateFlow()

    private val _keepaKeyUsable = MutableStateFlow(isKeepaKeyUsable)
    val keepaKeyUsable: StateFlow<Boolean> = _keepaKeyUsable.asStateFlow()

    private val _needsSpApiRelink = MutableStateFlow(computeNeedsRelink())
    val needsSpApiRelink: StateFlow<Boolean> = _needsSpApiRelink.asStateFlow()

    /**
     * トークン → 出品者 ID → 有効フラグの順に保存し、全部書けたときだけメモリの値を更新する。
     * 出品者 ID が書けなかったらトークンを消す(トークンだけ残る半端な連携を作らない)。
     */
    suspend fun saveSpapiLink(refreshToken: String, sellerId: String): SecretSaveResult = writeMutex.withLock {
        saveSpapiLinkLocked(refreshToken, sellerId)
    }

    private suspend fun saveSpapiLinkLocked(refreshToken: String, sellerId: String): SecretSaveResult {
        val token = SecretValue.normalize(refreshToken) ?: return SecretSaveResult.INVALID_CHARACTERS
        val seller = SecretValue.normalize(sellerId) ?: return SecretSaveResult.INVALID_CHARACTERS
        var tokenRolledBack = false
        val saved = withContext(io) {
            if (!secure.set(REFRESH_TOKEN_KEY, token)) return@withContext false
            if (!secure.set(SELLER_ID_KEY, seller)) {
                secure.delete(REFRESH_TOKEN_KEY)
                tokenRolledBack = true
                return@withContext false
            }
            prefs.put(SPAPI_LINK_ENABLED_KEY, true)
            true
        }
        if (!saved) {
            // 先にトークンが書けて ID が書けなかった経路では、保存先のトークンは消えている。メモリも合わせる。
            if (tokenRolledBack) {
                _spapiRefreshToken.value = ""
                refreshDerived()
            }
            return SecretSaveResult.STORAGE_FAILED
        }
        _spapiRefreshToken.value = token
        _spapiSellerId.value = seller
        _spapiLinkEnabled.value = true
        refreshDerived()
        return SecretSaveResult.SAVED
    }

    /** トークンを消して連携を無効にする。出品者 ID は残す(再連携の手間を減らすため)。 */
    suspend fun clearSpapiLink() = writeMutex.withLock {
        withContext(io) {
            secure.delete(REFRESH_TOKEN_KEY)
            prefs.put(SPAPI_LINK_ENABLED_KEY, false)
        }
        _spapiRefreshToken.value = ""
        _spapiLinkEnabled.value = false
        refreshDerived()
    }

    suspend fun saveKeepaApiKey(value: String): SecretSaveResult = writeMutex.withLock {
        val key = SecretValue.normalize(value) ?: return@withLock SecretSaveResult.INVALID_CHARACTERS
        if (!withContext(io) { secure.set(KEEPA_KEY, key) }) return@withLock SecretSaveResult.STORAGE_FAILED
        _keepaApiKey.value = key
        refreshDerived()
        SecretSaveResult.SAVED
    }

    suspend fun clearKeepaApiKey() = writeMutex.withLock {
        withContext(io) { secure.delete(KEEPA_KEY) }
        _keepaApiKey.value = ""
        refreshDerived()
    }

    private fun computeNeedsRelink(): Boolean {
        val hasToken = _spapiRefreshToken.value.isNotBlank()
        return (_spapiLinkEnabled.value && !hasToken) || (hasToken && _spapiSellerId.value.isBlank())
    }

    private fun refreshDerived() {
        _spApiLinkUsable.value = isSpApiLinkUsable
        _keepaKeyUsable.value = isKeepaKeyUsable
        _needsSpApiRelink.value = computeNeedsRelink()
    }

    companion object {
        const val DEFAULT_SERVER_URL = "https://api.sellira.jp"
        private const val SERVER_URL_KEY = "settings.serverURL"
        private const val SPAPI_LINK_ENABLED_KEY = "settings.spapiLinkEnabled"
        private const val LINK_BUTTONS_KEY = "settings.linkButtons"
        private const val LINK_SEARCH_BY_MODEL_NUMBER_KEY = "settings.linkSearchByModelNumber"
        private const val SCAN_SUCCESS_HAPTICS_KEY = "settings.scanSuccessHapticsEnabled"
        private const val REFRESH_TOKEN_KEY = "spapi.refreshToken"
        private const val SELLER_ID_KEY = "spapi.sellerId"
        private const val KEEPA_KEY = "keepa.apiKey"
    }
}
