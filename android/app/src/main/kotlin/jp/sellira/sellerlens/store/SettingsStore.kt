package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.models.ProfitAlertSettings
import jp.sellira.sellerlens.models.ProfitAlertTarget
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

    private val _profitAlert = MutableStateFlow(loadProfitAlert())
    val profitAlert: StateFlow<ProfitAlertSettings> = _profitAlert.asStateFlow()

    private fun loadProfitAlert(): ProfitAlertSettings {
        val d = ProfitAlertSettings()
        return ProfitAlertSettings(
            enabled = prefs.getBoolean(PA_ENABLED) ?: d.enabled,
            hapticsEnabled = prefs.getBoolean(PA_HAPTICS) ?: d.hapticsEnabled,
            marginEnabled = prefs.getBoolean(PA_MARGIN_ENABLED) ?: d.marginEnabled,
            marginThreshold = prefs.getInt(PA_MARGIN_THRESHOLD) ?: d.marginThreshold,
            purchaseCost = prefs.getInt(PA_PURCHASE_COST) ?: d.purchaseCost,
            targetCondition = ProfitAlertTarget.fromWire(prefs.getString(PA_TARGET)),
            rankEnabled = prefs.getBoolean(PA_RANK_ENABLED) ?: d.rankEnabled,
            rankThreshold = prefs.getInt(PA_RANK_THRESHOLD) ?: d.rankThreshold,
            sellerCountEnabled = prefs.getBoolean(PA_SELLER_ENABLED) ?: d.sellerCountEnabled,
            sellerCountNewThreshold = prefs.getInt(PA_SELLER_NEW) ?: d.sellerCountNewThreshold,
            sellerCountUsedThreshold = prefs.getInt(PA_SELLER_USED) ?: d.sellerCountUsedThreshold,
            listPriceEnabled = prefs.getBoolean(PA_LIST_PRICE_ENABLED) ?: d.listPriceEnabled,
        )
    }

    /** 利益アラートの設定を書き換えて保存する。変わった項目だけを書く。メインスレッドから呼ぶ。 */
    fun updateProfitAlert(transform: (ProfitAlertSettings) -> ProfitAlertSettings) {
        val old = _profitAlert.value
        val new = transform(old)
        if (new == old) return
        _profitAlert.value = new
        if (new.enabled != old.enabled) prefs.put(PA_ENABLED, new.enabled)
        if (new.hapticsEnabled != old.hapticsEnabled) prefs.put(PA_HAPTICS, new.hapticsEnabled)
        if (new.marginEnabled != old.marginEnabled) prefs.put(PA_MARGIN_ENABLED, new.marginEnabled)
        if (new.marginThreshold != old.marginThreshold) prefs.put(PA_MARGIN_THRESHOLD, new.marginThreshold)
        if (new.purchaseCost != old.purchaseCost) prefs.put(PA_PURCHASE_COST, new.purchaseCost)
        if (new.targetCondition != old.targetCondition) prefs.put(PA_TARGET, new.targetCondition.wire)
        if (new.rankEnabled != old.rankEnabled) prefs.put(PA_RANK_ENABLED, new.rankEnabled)
        if (new.rankThreshold != old.rankThreshold) prefs.put(PA_RANK_THRESHOLD, new.rankThreshold)
        if (new.sellerCountEnabled != old.sellerCountEnabled) prefs.put(PA_SELLER_ENABLED, new.sellerCountEnabled)
        if (new.sellerCountNewThreshold != old.sellerCountNewThreshold) prefs.put(PA_SELLER_NEW, new.sellerCountNewThreshold)
        if (new.sellerCountUsedThreshold != old.sellerCountUsedThreshold) prefs.put(PA_SELLER_USED, new.sellerCountUsedThreshold)
        if (new.listPriceEnabled != old.listPriceEnabled) prefs.put(PA_LIST_PRICE_ENABLED, new.listPriceEnabled)
    }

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

    /** 連携が有効 かつ トークンあり かつ 出品者 ID(前後の空白を除く)あり。出品できる状態。 */
    val isListingReady: Boolean
        get() = isSpApiLinkUsable && _spapiSellerId.value.isNotBlank()

    private val _listingReady = MutableStateFlow(isListingReady)
    val listingReady: StateFlow<Boolean> = _listingReady.asStateFlow()

    private val _keepaKeyUsable = MutableStateFlow(isKeepaKeyUsable)
    val keepaKeyUsable: StateFlow<Boolean> = _keepaKeyUsable.asStateFlow()

    private val _needsSpApiRelink = MutableStateFlow(computeNeedsRelink())
    val needsSpApiRelink: StateFlow<Boolean> = _needsSpApiRelink.asStateFlow()

    /**
     * トークン → 出品者 ID → 有効フラグの順に保存し、全部書けたときだけメモリの値を更新する。
     * 出品者 ID が書けなかったらトークンを消す(トークンだけ残る半端な連携を作らない)。
     * 利用者の保存操作なので、鍵が使えないと確定したときは保存の作り直しを許す(背景の保存は許さない)。
     * 保存のあとは3つの秘密値を保存先から読み直してメモリに反映し、書いた値が残っていなければ失敗を返す。
     */
    suspend fun saveSpapiLink(refreshToken: String, sellerId: String): SecretSaveResult = writeMutex.withLock {
        saveSpapiLinkLocked(refreshToken, sellerId)
    }

    private suspend fun saveSpapiLinkLocked(refreshToken: String, sellerId: String): SecretSaveResult {
        val token = SecretValue.normalize(refreshToken) ?: return SecretSaveResult.INVALID_CHARACTERS
        val seller = SecretValue.normalize(sellerId) ?: return SecretSaveResult.INVALID_CHARACTERS
        val written = withContext(io) {
            // 利用者が今まさに保存している操作なので、鍵が使えないと確定したときは作り直してよい。
            if (!secure.set(REFRESH_TOKEN_KEY, token, recreateOnDeadKey = true)) return@withContext false
            if (!secure.set(SELLER_ID_KEY, seller, recreateOnDeadKey = true)) {
                secure.delete(REFRESH_TOKEN_KEY)
                return@withContext false
            }
            prefs.put(SPAPI_LINK_ENABLED_KEY, true)
            true
        }
        if (written) {
            _spapiRefreshToken.value = token
            _spapiSellerId.value = seller
            _spapiLinkEnabled.value = true
            refreshDerived()
        }
        // 保存の途中で鍵の作り直しが起きると、書いたばかりの値や、保存していない側も保存先から消える。
        // 成否にかかわらず3つとも保存先から読み直してメモリを合わせ、残っていなければ失敗として返す。
        syncSecretsFromStorage()
        val intact = written && _spapiRefreshToken.value == token && _spapiSellerId.value == seller
        return if (intact) SecretSaveResult.SAVED else SecretSaveResult.STORAGE_FAILED
    }

    /** 連携トークン・出品者 ID・Keepa キーを保存先から読み直し、メモリと食い違うものを保存先に合わせる。writeMutex の中で呼ぶ。 */
    private suspend fun syncSecretsFromStorage() {
        val stored = withContext(io) {
            Triple(secure.get(REFRESH_TOKEN_KEY) ?: "", secure.get(SELLER_ID_KEY) ?: "", secure.get(KEEPA_KEY) ?: "")
        }
        _spapiRefreshToken.value = stored.first
        _spapiSellerId.value = stored.second
        _keepaApiKey.value = stored.third
        refreshDerived()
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
        val written = withContext(io) { secure.set(KEEPA_KEY, key, recreateOnDeadKey = true) }
        if (written) {
            _keepaApiKey.value = key
            refreshDerived()
        }
        // 鍵の作り直しが起きると、保存した値も、連携トークン・出品者 ID も保存先から消えうる。3つとも読み直して合わせる。
        syncSecretsFromStorage()
        if (written && _keepaApiKey.value == key) SecretSaveResult.SAVED else SecretSaveResult.STORAGE_FAILED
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
        _listingReady.value = isListingReady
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
        // 利益アラート(キー名は iOS と同じ。新品の出品者数の基準だけ iOS が `sellerCountThreshold`)。
        private const val PA_ENABLED = "settings.profitAlert.enabled"
        private const val PA_HAPTICS = "settings.profitAlert.hapticsEnabled"
        private const val PA_MARGIN_ENABLED = "settings.profitAlert.marginEnabled"
        private const val PA_MARGIN_THRESHOLD = "settings.profitAlert.marginThreshold"
        private const val PA_PURCHASE_COST = "settings.profitAlert.purchaseCost"
        private const val PA_TARGET = "settings.profitAlert.targetCondition"
        private const val PA_RANK_ENABLED = "settings.profitAlert.rankEnabled"
        private const val PA_RANK_THRESHOLD = "settings.profitAlert.rankThreshold"
        private const val PA_SELLER_ENABLED = "settings.profitAlert.sellerCountEnabled"
        private const val PA_SELLER_NEW = "settings.profitAlert.sellerCountThreshold"
        private const val PA_SELLER_USED = "settings.profitAlert.sellerCountUsedThreshold"
        private const val PA_LIST_PRICE_ENABLED = "settings.profitAlert.listPriceEnabled"
        private const val REFRESH_TOKEN_KEY = "spapi.refreshToken"
        private const val SELLER_ID_KEY = "spapi.sellerId"
        private const val KEEPA_KEY = "keepa.apiKey"
    }
}
