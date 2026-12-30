package jp.sellira.sellerlens.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import jp.sellira.sellerlens.ads.RewardedAds
import jp.sellira.sellerlens.ads.RewardedResult
import jp.sellira.sellerlens.ads.waitForAdGrant
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.api.ApiError
import jp.sellira.sellerlens.billing.PurchaseHost
import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.OfferDisplay
import jp.sellira.sellerlens.models.ProfitAlertEvaluator
import jp.sellira.sellerlens.models.ScanHistoryItem
import jp.sellira.sellerlens.models.SearchResult
import jp.sellira.sellerlens.scanner.ScanEmitter
import jp.sellira.sellerlens.store.EntitlementStore
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.store.PaywallController
import jp.sellira.sellerlens.store.ReviewPromptController
import jp.sellira.sellerlens.store.ScanHistoryStore
import jp.sellira.sellerlens.store.ScanQuotaStore
import jp.sellira.sellerlens.store.AppNavigation
import jp.sellira.sellerlens.store.BusyGuidance
import jp.sellira.sellerlens.store.SearchCooldownStore
import jp.sellira.sellerlens.store.SearchPolicy
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.ui.chart.GraphRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ScanMode(val label: String) { BARCODE("バーコード"), OCR("OCR") }

enum class SearchSource { BARCODE, OCR, MANUAL }

/** リワード広告の流れで出す案内。NOT_READY は広告を出せなかったとき、GRANT_DELAYED は見終えたのに枠が増えなかったとき。 */
enum class RewardedAdAlert { NOT_READY, GRANT_DELAYED }

data class CooldownNotice(val id: Long, val remaining: Int)

data class SearchUiState(
    val scanMode: ScanMode = ScanMode.BARCODE,
    val latestResult: SearchResult? = null,
    val latestScannedCode: String? = null,
    val isSearching: Boolean = false,
    val searchErrorMessage: String? = null,
    val keepaBusyMessage: String? = null,
    val lastSearchQuotaExceeded: Boolean = false,
    val lastGraphQuotaExceeded: Boolean = false,
    val cooldownNotice: CooldownNotice? = null,
    val showsOcrLimitAlert: Boolean = false,
    val showsInvalidCodeAlert: Boolean = false,
    val graphRange: GraphRange = GraphRange.THREE_MONTHS,
    val isProcessingRewardedAd: Boolean = false,
    val rewardedAdAlert: RewardedAdAlert? = null,
    /** 検索結果の商品のグラフが端末にあるか(検索成功の直後に調べる。グラフを取得できたら true にする)。 */
    val hasLocalGraph: Boolean = false,
    /** 開いている商品詳細(オファーのパネルを押したとき)。非 null の間は検索タブの中身の代わりに商品詳細を出す。 */
    val detailItem: ScanHistoryItem? = null,
    /** 表示中の結果が利益アラートの条件を満たしたか(Pro のときだけ判定する)。 */
    val profitAlertTriggered: Boolean = false,
    /** 表示中の商品が、利用者の Amazon アカウントでは出品に許可申請が要るか(Pro・出品できる状態のときだけ確かめる)。 */
    val isListingRestricted: Boolean = false,
)

/**
 * 検索タブの進行(iOS の SearchTabView の検索まわりと同じ順序)。
 * [onDetected] と [submitManual] などの入口はメインスレッドから呼ぶ。
 * Amazon 連携・Keepa キーの有無は [SettingsStore] の値で判定する(連携済みなら無料枠なし・待ち時間 1 秒)。
 */
class SearchViewModel(
    private val api: ApiClient,
    private val history: ScanHistoryStore,
    private val quota: ScanQuotaStore,
    private val cooldown: SearchCooldownStore,
    private val entitlements: EntitlementStore,
    private val settings: SettingsStore,
    private val analytics: Analytics,
    private val review: ReviewPromptController,
    private val paywall: PaywallController,
    private val rewardedAds: RewardedAds,
    /** リワードのユニット ID が使える状態か(広告の設定が届くと true に変わる)。 */
    private val rewardedUnitAvailable: StateFlow<Boolean>,
    private val adGrantNowMs: () -> Long = System::currentTimeMillis,
    private val adGrantPause: suspend (Long) -> Unit = { delay(it) },
    /** 広告を動かしてよいか(Pro でなく、起動直後の購入の確認が済んでいる)。リワードの先読みだけに使う。 */
    private val adsAllowed: StateFlow<Boolean> = MutableStateFlow(true),
    /** 検索結果の ASIN のグラフが端末(メモリ・保存ファイル)にあるか。あれば通信せずに描けるので、残量に関わらず出す。 */
    private val hasLocalGraph: suspend (String) -> Boolean = { false },
    /** ロック中のオファーのパネルを押したときに Amazon 連携の画面を開く。 */
    private val navigation: AppNavigation,
    /** 出品制限の確認に使うコンディション(最後に選んだもの)。 */
    private val listingSettings: ListingSettingsStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState

    val isQuotaExhausted: StateFlow<Boolean> = combine(
        quota.state, entitlements.isPro, settings.spApiLinkUsable, _uiState,
    ) { q, isPro, linked, ui -> !SearchPolicy.isSearchUnlimited(isPro, linked) && !q.canScanToday && !ui.isSearching }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, computeExhausted())

    /** 無料枠切れの表示に「動画を見て…」を出すか。上限に達した日は出さない。 */
    val showsRewardedAdOption: StateFlow<Boolean> = combine(quota.state, rewardedUnitAvailable, ::rewardedOption)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, rewardedOption(quota.state.value, rewardedUnitAvailable.value))

    /** 無料枠切れの表示の3つ目のボタン(Amazon 連携)を出すか。連携していないときだけ。 */
    val showsAmazonLinkOption: StateFlow<Boolean> = settings.spApiLinkUsable.map { !it }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, !settings.isSpApiLinkUsable)

    /** 待ち時間の注記を出すか。共有の Keepa の枠を使う検索のときだけ。 */
    val showsCooldownHint: StateFlow<Boolean> = combine(
        entitlements.isPro, settings.spApiLinkUsable, settings.keepaKeyUsable, SearchPolicy::consumesSharedKeepaToken,
    ).distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, consumesSharedNow())

    /** 混雑カードに添える案内。 */
    val busyGuidance: StateFlow<BusyGuidance> = combine(
        entitlements.isPro, settings.spApiLinkUsable, settings.keepaKeyUsable, SearchPolicy::busyGuidance,
    ).distinctUntilChanged().stateIn(
        viewModelScope, SharingStarted.Eagerly,
        SearchPolicy.busyGuidance(entitlements.isPro.value, settings.isSpApiLinkUsable, settings.isKeepaKeyUsable),
    )

    val showsGraph: StateFlow<Boolean> = combine(
        entitlements.isPro, settings.spApiLinkUsable, quota.state, _uiState,
    ) { isPro, linked, q, ui -> graphShown(isPro, linked, q.canScanToday, ui) }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope, SharingStarted.Eagerly,
            graphShown(entitlements.isPro.value, settings.isSpApiLinkUsable, quota.state.value.canScanToday, _uiState.value),
        )

    /** グラフが出ないときの Pro の案内(連携済みの無料利用者の、グラフ枠切れ)を出すか。 */
    val showsGraphQuotaGuidance: StateFlow<Boolean> = combine(
        showsGraph, entitlements.isPro, settings.spApiLinkUsable, SearchPolicy::showsGraphQuotaGuidance,
    ).distinctUntilChanged().stateIn(
        viewModelScope, SharingStarted.Eagerly,
        SearchPolicy.showsGraphQuotaGuidance(showsGraph.value, entitlements.isPro.value, settings.isSpApiLinkUsable),
    )

    private val _hapticEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val hapticEvents: SharedFlow<Unit> = _hapticEvents.asSharedFlow()

    /** 利益アラートの振動。発火した検索1回につき1件(振動の設定が切なら出さない)。 */
    private val _alertHapticEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val alertHapticEvents: SharedFlow<Unit> = _alertHapticEvents.asSharedFlow()

    private val emitter = ScanEmitter(
        remainingSeconds = ::cooldownRemaining,
        onCooldown = ::showCooldown,
        onEmit = ::onEmit,
    )

    /**
     * カメラの許可を自動で求めたか(プロセスにつき1回)。画面の回転や Activity の作り直しで再び求めないため、
     * Activity に属するこの ViewModel に持つ。メインスレッド専用。
     */
    var hasRequestedCameraPermission: Boolean = false
        private set

    fun markCameraPermissionRequested() {
        hasRequestedCameraPermission = true
    }

    private val lock = Any()
    private var generation = 0

    /** 出品制限の確認の世代。検索を始めるたび・結果を差し替えるたびに進め、古い応答を捨てる。[lock] で守る。 */
    private var restrictionGeneration = 0
    private var noticeId = 0L

    /** 直近の検索の入力元。混雑のあとの再試行で、同じ入力元として数えるために持つ。メインスレッド専用。 */
    private var lastSearchSource = SearchSource.MANUAL

    /** 表示中の結果に対応する履歴の項目(商品詳細に渡す。履歴へ保存したものと同じ id)。[lock] で守る。 */
    private var latestItem: ScanHistoryItem? = null

    init {
        // 枠が尽きたら、枠を使う OCR をやめてバーコードへ戻す。
        viewModelScope.launch {
            isQuotaExhausted.collect { exhausted ->
                if (exhausted && _uiState.value.scanMode == ScanMode.OCR) applyScanMode(ScanMode.BARCODE)
            }
        }
        // 枠切れの表示が出てから読み込むと、ボタンを押してから数秒待たされる。残りが1以下になったら先に読んでおく(Pro は読まない)。
        viewModelScope.launch {
            combine(quota.state, entitlements.isPro, showsRewardedAdOption, adsAllowed) { q, isPro, option, allowed ->
                !isPro && allowed && q.unitsRemaining <= 1 && option
            }.distinctUntilChanged().collect { if (it) rewardedAds.preload() }
        }
    }

    private fun rewardedOption(q: ScanQuotaStore.State, unitAvailable: Boolean): Boolean =
        rewardedAds.isEnabled && q.adAvailable && !q.capReached && unitAvailable

    private fun computeExhausted(): Boolean =
        !SearchPolicy.isSearchUnlimited(entitlements.isPro.value, settings.isSpApiLinkUsable) &&
            !quota.state.value.canScanToday

    private fun graphShown(isPro: Boolean, linked: Boolean, canScanToday: Boolean, ui: SearchUiState): Boolean =
        SearchPolicy.showsGraph(
            isPro = isPro,
            quotaExceeded = ui.lastSearchQuotaExceeded || ui.lastGraphQuotaExceeded,
            hasLocalGraph = ui.hasLocalGraph,
            spApiLinkUsable = linked,
            canScanToday = canScanToday,
        )

    private fun consumesSharedNow(): Boolean = SearchPolicy.consumesSharedKeepaToken(
        entitlements.isPro.value, settings.isSpApiLinkUsable, settings.isKeepaKeyUsable,
    )

    private fun cooldownRemaining(): Int =
        cooldown.remainingSeconds(SearchPolicy.cooldownSeconds(consumesSharedNow()))

    private fun showCooldown(remaining: Int) {
        _uiState.update { it.copy(cooldownNotice = CooldownNotice(++noticeId, remaining)) }
    }

    /** スキャナーから毎フレーム届きうる(正規化済みのコード)。 */
    fun onDetected(code: String) {
        emitter.offer(code)
    }

    private fun onEmit(code: String) {
        _uiState.update { it.copy(cooldownNotice = null) }
        if (settings.scanSuccessHapticsEnabled.value) _hapticEvents.tryEmit(Unit)
        val source = if (_uiState.value.scanMode == ScanMode.OCR) SearchSource.OCR else SearchSource.BARCODE
        if (source == SearchSource.OCR && !entitlements.isPro.value) {
            // アプリを開いたまま日付が変わった場合に備える。ここでは判定だけで、記録は商品が見つかってから。
            quota.resetForNewDayIfNeeded()
            if (!quota.state.value.canUseOcrToday) {
                _uiState.update { it.copy(showsOcrLimitAlert = true) }
                return
            }
        }
        attemptSearch(code, source)
    }

    fun submitManual(text: String) {
        when (val parsed = parseManualCode(text)) {
            ManualCodeInput.Empty -> Unit
            ManualCodeInput.Invalid -> _uiState.update { it.copy(showsInvalidCodeAlert = true) }
            is ManualCodeInput.Search -> attemptSearch(parsed.code, SearchSource.MANUAL)
        }
    }

    /** 入口の判定(スキャン・手入力で共通)。通れば検索を始める。 */
    private fun attemptSearch(code: String, source: SearchSource) {
        // アプリを開いたまま日付が変わった場合に備える。
        quota.resetForNewDayIfNeeded()
        val unlimited = SearchPolicy.isSearchUnlimited(entitlements.isPro.value, settings.isSpApiLinkUsable)
        if (!unlimited && !quota.state.value.canScanToday) {
            refreshQuotaIfExhausted()
            // 枠切れの表示だけでなく、入力した操作に対してペイウォールで案内する。
            review.recordNegativeEvent()
            analytics.capture(AnalyticsEvent.QuotaExhausted)
            paywall.show(AnalyticsEvent.PaywallTrigger.SEARCH_QUOTA_GUARD)
            return
        }
        val remaining = cooldownRemaining()
        if (remaining > 0) {
            showCooldown(remaining)
            return
        }
        cooldown.markSearched()
        if (!unlimited) quota.consumeLocally()
        startSearch(code, source)
    }

    /** 混雑のあとの再試行。入口の判定を通らず、クールダウンも枠の消費もしない。 */
    fun retryAfterBusy() {
        val code = _uiState.value.latestScannedCode ?: return
        startSearch(code, lastSearchSource)
    }

    private fun startSearch(code: String, source: SearchSource) {
        lastSearchSource = source
        cooldown.markScanStarted()
        val myGeneration = synchronized(lock) {
            _uiState.update {
                it.copy(
                    latestResult = null,
                    searchErrorMessage = null,
                    keepaBusyMessage = null,
                    lastSearchQuotaExceeded = false,
                    lastGraphQuotaExceeded = false,
                    isSearching = true,
                    latestScannedCode = code,
                    hasLocalGraph = false,
                    detailItem = null,
                    profitAlertTriggered = false,
                    isListingRestricted = false,
                )
            }
            latestItem = null
            ++restrictionGeneration
            ++generation
        }
        viewModelScope.launch {
            // ApiClient が連携ヘッダーを付ける条件と同じ値を、送る時点で控える(失敗の文言の出し分けに使う)。
            val sentWithLink = settings.isSpApiLinkUsable
            val result = try {
                api.search(code)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                review.recordNegativeEvent()
                analytics.capture(AnalyticsEvent.SearchFailed(e.toFailureReason()))
                handleFailure(e, myGeneration, sentWithLink)
                // 枠切れはサーバーの応答の残量で合わせ済み。それ以外の失敗で端末側だけ尽きたなら取り直す。
                val serverCountedQuota = e is ApiError.QuotaExceeded || (e is ApiError.Http && e.status == 429)
                if (!serverCountedQuota) refreshQuotaIfExhausted()
                return@launch
            }
            quota.apply(result.quota)
            analytics.capture(AnalyticsEvent.SearchSucceeded(source.toOrigin()))
            review.recordSearchSucceeded()
            // グラフが端末にあるかは、結果を出す前に調べる(結果と同時に決まっていないと、残量が無いときに
            // 一瞬グラフが出て、通信してしまう)。保存ファイルの確認が失敗しても検索は成功させる。
            val local = try {
                result.asin?.let { hasLocalGraph(it) } ?: false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            // 利益アラートは Pro だけ判定する(無料は設定が残っていても発火しない)。判定しなければ null。
            val alertSettings = settings.profitAlert.value
            val verdict = if (entitlements.isPro.value) ProfitAlertEvaluator.evaluate(alertSettings, result) else null
            // 履歴の項目は先に作る(商品詳細へ渡すものと保存するものを同じ id にするため)。
            val item = if (result.codeType != CodeType.UNRESOLVED) {
                ScanHistoryItem.from(code, result, profitAlertTriggered = verdict?.isTriggered)
            } else {
                null
            }
            // 結果の表示を履歴の書き込み(全チャンクの読み直しを伴う)で待たせない。
            var restrictionTicket: Int? = null
            synchronized(lock) {
                // 鍵の表示が結果と同時に変わるよう、表示より先に記録する。後の検索に追い越されても、成功した検索は数える。
                if (ScanQuotaStore.shouldCountOcrUse(
                        isOcr = source == SearchSource.OCR, isPro = entitlements.isPro.value, asin = result.asin,
                    )
                ) {
                    quota.recordOcrUse()
                }
                if (generation == myGeneration) {
                    restrictionTicket = ++restrictionGeneration
                    latestItem = item
                    // 振動は結果の表示と同時(検索1回につき最大1回)。テストが状態を見た時点で届いているよう、先に出す。
                    if (verdict?.isTriggered == true && alertSettings.hapticsEnabled) _alertHapticEvents.tryEmit(Unit)
                    _uiState.update {
                        it.copy(
                            latestResult = result,
                            isSearching = false,
                            hasLocalGraph = local,
                            profitAlertTriggered = verdict?.isTriggered == true,
                        )
                    }
                }
            }
            // 出品制限の確認は検索の流れとは別に始める(結果・履歴・アラートを待たせない)。
            val ticket = restrictionTicket
            val asin = result.asin
            if (ticket != null && asin != null && item != null) startRestrictionCheck(asin, ticket)
            if (item != null) history.add(item)
        }
    }

    /** Pro かつ出品できる状態のときだけ、出品制限を確かめる。失敗は何も出さない(やり直さない)。応答の中身は記録しない。 */
    private fun startRestrictionCheck(asin: String, ticket: Int) {
        if (!entitlements.isPro.value || !settings.listingReady.value) return
        val condition = listingSettings.lastCondition.value ?: ListingConditionType.NEW_NEW
        viewModelScope.launch {
            val restricted = try {
                api.listingRestrictions(asin, condition).restricted
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!restricted) return@launch
            synchronized(lock) {
                if (restrictionGeneration == ticket) _uiState.update { it.copy(isListingRestricted = true) }
            }
        }
    }

    /** 進行中の取り直し。テストが完了を待つために internal。 */
    internal var quotaRefreshJob: Job? = null
        private set

    /**
     * 端末側の残量だけが尽きた状態(通信に失敗しても消費は戻さない)から抜けるため、サーバーの残量を取り直す。
     * 無制限のとき・残量があるとき・取り直しが進行中のときは何もしない。失敗は黙って無視する。
     */
    private fun refreshQuotaIfExhausted() {
        if (!computeExhausted()) return
        // リワードの処理中は、付与を待つ側が残量を取り直す。遅れて届いた古い応答で残量を戻さない。
        if (_uiState.value.isProcessingRewardedAd) return
        // 検索の通信中に取り直すと、検索の応答より新しい値で残量を上書きしかねない。
        if (_uiState.value.isSearching) return
        if (quotaRefreshJob?.isActive == true) return
        quotaRefreshJob = viewModelScope.launch {
            try {
                quota.apply(api.quota())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 取り直せなくても検索の失敗の表示は出ているので、何も出さない。
            }
        }
    }

    private fun handleFailure(error: Exception, myGeneration: Int, sentWithLink: Boolean) {
        // 古い検索の失敗でも、サーバーが返した残量は取り込む。
        if (error is ApiError.QuotaExceeded) quota.apply(error.quota)
        synchronized(lock) {
            if (generation != myGeneration) return
            _uiState.update {
                when {
                    error is ApiError.KeepaBusy -> it.copy(
                        keepaBusyMessage = error.message,
                        isSearching = false,
                    )
                    error is ApiError.QuotaExceeded -> it.copy(
                        lastSearchQuotaExceeded = true,
                        isSearching = false,
                    )
                    error is ApiError.Http && error.status == 429 -> it.copy(
                        lastSearchQuotaExceeded = true,
                        searchErrorMessage = SearchErrorText.message(error, sentWithLink),
                        isSearching = false,
                    )
                    else -> it.copy(
                        searchErrorMessage = SearchErrorText.message(error, sentWithLink),
                        isSearching = false,
                    )
                }
            }
        }
    }

    fun setScanMode(mode: ScanMode) {
        if (mode == ScanMode.OCR) {
            quota.resetForNewDayIfNeeded()
            if (!entitlements.isPro.value && !quota.state.value.canUseOcrToday) {
                _uiState.update { it.copy(showsOcrLimitAlert = true) }
                return
            }
        }
        applyScanMode(mode)
    }

    private fun applyScanMode(mode: ScanMode) {
        if (_uiState.value.scanMode == mode) return
        _uiState.update { it.copy(scanMode = mode) }
        emitter.reset()
    }

    fun onGraphQuotaExceeded() {
        _uiState.update { it.copy(lastGraphQuotaExceeded = true) }
    }

    /**
     * グラフを取得できた。取得で残量が 0 になっても、いま取れたグラフを案内に差し替えないよう、端末にあるものとして扱う。
     * 呼び出し側は、残量の反映と同じ一続きの処理(中断なし)でこれを呼ぶ。
     */
    fun onGraphLoaded(asin: String) {
        if (_uiState.value.latestResult?.asin != asin) return
        _uiState.update { it.copy(hasLocalGraph = true) }
    }

    /**
     * オファーのパネルを押した。ロック中(Keepa 経路)は Amazon 連携の画面を開き、
     * SP-API 経路の結果なら商品詳細を開く(それ以外は何もしない)。
     */
    fun onOffersTap() {
        val result = _uiState.value.latestResult ?: return
        if (!OfferDisplay.isTappable(result.offers, result.asin, result.source)) return
        if (OfferDisplay.isLocked(result.offers, result.asin)) {
            navigation.setOpensAmazonLink(true)
            return
        }
        val item = synchronized(lock) { latestItem } ?: return
        _uiState.update { it.copy(detailItem = item) }
    }

    fun closeDetail() {
        _uiState.update { it.copy(detailItem = null) }
    }

    /** グラフ枠切れの案内ボタン。 */
    fun onGraphQuotaGuidanceTap() {
        paywall.show(AnalyticsEvent.PaywallTrigger.GRAPH_QUOTA_EXHAUSTED)
    }

    fun setGraphRange(range: GraphRange) {
        _uiState.update { it.copy(graphRange = range) }
    }

    fun dismissOcrLimitAlert() {
        _uiState.update { it.copy(showsOcrLimitAlert = false) }
    }

    /** OCR 上限のダイアログの「アップグレード」。ダイアログを閉じてペイウォールを出す。 */
    fun upgradeFromOcrLimitAlert() {
        dismissOcrLimitAlert()
        paywall.show(AnalyticsEvent.PaywallTrigger.OCR_LIMIT_ALERT)
    }

    /** 無料枠切れの表示の「Proにアップグレード」。 */
    fun showQuotaPaywall() {
        paywall.show(AnalyticsEvent.PaywallTrigger.SCAN_QUOTA_OVERLAY)
    }

    /**
     * 「動画を見てスキャンを続ける」。広告を出し、見終えたら枠の付与(サーバーが行う)が残量に反映されるのを待つ。
     * 処理中の連打は無視する。メインスレッドから呼ぶ。
     */
    fun startRewardedAdFlow(host: PurchaseHost) {
        if (_uiState.value.isProcessingRewardedAd) return
        review.recordNegativeEvent()
        // iOS と同じく、広告を出す前に送る(実際に見たかどうかとは無関係)。
        analytics.capture(AnalyticsEvent.RewardedAdWatched)
        _uiState.update { it.copy(isProcessingRewardedAd = true) }
        // 広告の画面が閉じると onResume の取り直しが先に残量を更新しうるので、基準は表示の前に読む。
        val before = quota.state.value.unitsRemaining
        viewModelScope.launch {
            var refreshAfter = false
            try {
                refreshAfter = runRewardedAdFlow(host, before)
            } finally {
                _uiState.update { it.copy(isProcessingRewardedAd = false) }
            }
            if (refreshAfter) refreshQuotaOnce()
        }
    }

    /** 残量を1回だけ取り直す。失敗は無視し、何も表示しない。 */
    private suspend fun refreshQuotaOnce() {
        try {
            quota.apply(api.quota())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** 広告の流れの本体。表示まで行って報酬なしで戻ったとき(報酬の通知が閉じた後に来た場合に備え)true を返し、呼び出し側が残量を1回取り直す。 */
    private suspend fun runRewardedAdFlow(host: PurchaseHost, before: Int): Boolean {
        val result = try {
            rewardedAds.show(host)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            RewardedResult(earnedReward = false, didPresent = false)
        }
        if (!result.earnedReward) {
            // 表示まで行って途中で閉じたときは何も出さない。
            if (!result.didPresent) {
                _uiState.update { it.copy(rewardedAdAlert = RewardedAdAlert.NOT_READY) }
                return false
            }
            return true
        }
        // すでに増えていれば(別経路の取り直しが先に終わった)問い合わせを待たずに成功。
        if (quota.state.value.unitsRemaining > before) return false
        val granted = waitForAdGrant(
            before = before,
            fetchQuota = api::quota,
            apply = quota::apply,
            unitsRemaining = { quota.state.value.unitsRemaining },
            nowMs = adGrantNowMs,
            pause = adGrantPause,
        )
        if (!granted) _uiState.update { it.copy(rewardedAdAlert = RewardedAdAlert.GRANT_DELAYED) }
        return false
    }

    fun dismissRewardedAdAlert() {
        _uiState.update { it.copy(rewardedAdAlert = null) }
    }

    fun dismissInvalidCodeAlert() {
        _uiState.update { it.copy(showsInvalidCodeAlert = false) }
    }

    fun clearCooldownNotice() {
        _uiState.update { it.copy(cooldownNotice = null) }
    }

    /**
     * 起動時のレビュー依頼を出してよいか。1プロセスで最初の1回だけ判定し、少し待って、
     * 検索中・結果の表示中・無料枠切れの表示中なら出さない(枠切れのときは依頼の権利を消費しない)。
     */
    suspend fun shouldRequestLaunchReview(delayMs: Long = 2_500): Boolean {
        if (!review.shouldCheckLaunchTrigger()) return false
        delay(delayMs)
        val ui = _uiState.value
        if (ui.isSearching || ui.latestResult != null) return false
        if (isQuotaExhausted.value) return false
        return review.consumeEligibility()
    }

    fun onResume() {
        quota.resetForNewDayIfNeeded()
        refreshQuotaIfExhausted()
    }
}

/** 入力元を計測の値へ。計測の型が画面の型に依存しないよう、変換はこちらに置く。 */
private fun SearchSource.toOrigin(): AnalyticsEvent.SearchOrigin = when (this) {
    SearchSource.BARCODE -> AnalyticsEvent.SearchOrigin.BARCODE
    SearchSource.OCR -> AnalyticsEvent.SearchOrigin.OCR
    SearchSource.MANUAL -> AnalyticsEvent.SearchOrigin.MANUAL
}

/** 失敗の分類(iOS と同じ)。network は 429 の旧形式にだけ使い、通信断などは other。エラーの文言は送らない。 */
private fun Exception.toFailureReason(): AnalyticsEvent.SearchFailureReason = when {
    this is ApiError.KeepaBusy -> AnalyticsEvent.SearchFailureReason.KEEPA_BUSY
    this is ApiError.QuotaExceeded -> AnalyticsEvent.SearchFailureReason.QUOTA_EXCEEDED
    this is ApiError.Http && status == 429 -> AnalyticsEvent.SearchFailureReason.NETWORK
    else -> AnalyticsEvent.SearchFailureReason.OTHER
}
