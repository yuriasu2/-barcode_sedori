package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.models.LinkButtonKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * アプリの設定。iOS 版 SettingsStore の該当項目と同じ挙動。
 * 秘密値(SP-API の refresh token、セラーID、Keepa キー)は [SecureStore] にだけ保存し、
 * ログには出さない。
 */
class SettingsStore(
    private val prefs: KeyValueStore,
    private val secure: SecureStore,
    private val isDebug: Boolean,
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

    fun setSpapiLinkEnabled(value: Boolean) {
        _spapiLinkEnabled.value = value
        prefs.put(SPAPI_LINK_ENABLED_KEY, value)
    }

    fun setSpapiRefreshToken(value: String) {
        _spapiRefreshToken.value = value
        saveSecret(REFRESH_TOKEN_KEY, value)
    }

    fun setSpapiSellerId(value: String) {
        _spapiSellerId.value = value
        saveSecret(SELLER_ID_KEY, value)
    }

    fun setKeepaApiKey(value: String) {
        _keepaApiKey.value = value
        saveSecret(KEEPA_KEY, value)
    }

    val isSpApiLinkUsable: Boolean
        get() = _spapiLinkEnabled.value && _spapiRefreshToken.value.isNotBlank()

    val isKeepaKeyUsable: Boolean
        get() = _keepaApiKey.value.isNotBlank()

    /** iOS と同じく、メモリ上の値を先に更新し、保存は成否を問わず(失敗しても例外にしない)行う。 */
    private fun saveSecret(key: String, value: String) {
        if (value.isEmpty()) secure.delete(key) else secure.set(key, value)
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
