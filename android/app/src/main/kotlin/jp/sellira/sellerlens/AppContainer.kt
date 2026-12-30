package jp.sellira.sellerlens

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import jp.sellira.sellerlens.ads.AdsConfigStore
import jp.sellira.sellerlens.ads.AdsRuntime
import jp.sellira.sellerlens.ads.GoogleRewardedAds
import jp.sellira.sellerlens.ads.RewardedAds
import jp.sellira.sellerlens.ads.rewardedUnitId
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.billing.BillingApi
import jp.sellira.sellerlens.billing.BillingClient
import jp.sellira.sellerlens.billing.DebugFakeBillingGateway
import jp.sellira.sellerlens.billing.FakeBillingMode
import jp.sellira.sellerlens.billing.GooglePlayBillingGateway
import jp.sellira.sellerlens.billing.PlayBillingGateway
import jp.sellira.sellerlens.billing.PurchaseCoordinator
import jp.sellira.sellerlens.link.AmazonLinkCoordinator
import jp.sellira.sellerlens.store.AppNavigation
import jp.sellira.sellerlens.store.BulkListingCoordinator
import jp.sellira.sellerlens.store.DataStoreKeyValueStore
import jp.sellira.sellerlens.store.DeviceIdentifier
import jp.sellira.sellerlens.store.EntitlementStore
import jp.sellira.sellerlens.store.GraphArchive
import jp.sellira.sellerlens.store.GraphRepository
import jp.sellira.sellerlens.store.SearchPolicy
import jp.sellira.sellerlens.store.HistoryChunkStorage
import jp.sellira.sellerlens.store.KeystoreSecureStore
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.store.PurchaseEntry
import jp.sellira.sellerlens.store.PurchaseListStore
import jp.sellira.sellerlens.store.NoticeStore
import jp.sellira.sellerlens.store.PaywallController
import jp.sellira.sellerlens.store.ReviewPromptController
import jp.sellira.sellerlens.store.ScanHistoryStore
import jp.sellira.sellerlens.store.ScanQuotaStore
import jp.sellira.sellerlens.store.SearchCooldownStore
import jp.sellira.sellerlens.store.SecureStore
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.store.SharedPrefsFallbackIdStore
import jp.sellira.sellerlens.store.isLocalDebugServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * アプリ全体で共有するオブジェクトの置き場。プロセスにつき1つだけ作る([SellerLensApp.onCreate])。
 *
 * iOS 版のシングルトンと同じく、起動時にメインスレッドで同期的に構築する。
 * 設定の読み込み(DataStore と Keystore)でディスク I/O が走るが、最初の画面が保存済みの設定を
 * 確実に表示できるようにするため、非同期にはしない。
 * [DataStoreKeyValueStore] はプロセスに1つしか作れないので、このクラスを2回作ってはいけない。
 * 後の段階で必要になるものはここへ足していく。
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /** 画面より長生きする処理(履歴の読み込みなど)用。 */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 行動計測。キーが無いリリースビルドでは何も送らず、デバッグビルドは本番へ送らない。 */
    val analytics: Analytics = Analytics.create(
        app = appContext as Application,
        apiKey = BuildConfig.POSTHOG_API_KEY,
        debugHost = BuildConfig.POSTHOG_DEBUG_HOST,
        isDebug = BuildConfig.DEBUG,
    )

    val deviceIdentifier: DeviceIdentifier = DeviceIdentifier(readAndroidId(appContext), SharedPrefsFallbackIdStore(appContext))

    val secureStore: SecureStore = KeystoreSecureStore(appContext)

    private val prefs = DataStoreKeyValueStore(appContext, dataStoreScope)

    val settings: SettingsStore = SettingsStore(
        prefs = prefs,
        secure = secureStore,
        isDebug = BuildConfig.DEBUG,
    )

    // 課金の通信と保存は「今のサーバー URL」を毎回読む(debugServerUrl は AppContainer の生成より後に保存されるため)。
    private val billingApi: BillingApi = BillingApi(baseUrl = { settings.serverURLString.value })

    /** 本物(Google Play)か、デバッグ用の偽か。生成時に決まる(debugFakeBilling の変更は次の起動から効く)。 */
    private val billingGateway: PlayBillingGateway = chooseBillingGateway()

    val billing: BillingClient = BillingClient(
        api = billingApi,
        secure = secureStore,
        serverUrl = { settings.serverURLString.value },
        purchases = billingGateway::queryPurchase,
    )

    val entitlements: EntitlementStore = EntitlementStore(
        initialServerPro = billing.pro.value,
        prefs = prefs,
        isDebug = BuildConfig.DEBUG,
    )

    val quota: ScanQuotaStore = ScanQuotaStore(prefs)

    val cooldown: SearchCooldownStore = SearchCooldownStore()

    val apiClient: ApiClient = ApiClient(
        settings,
        deviceIdentifier.current,
        authorizer = billing,
        isProCached = { entitlements.isPro.value },
    )

    /** Amazon 連携の開始と戻りの処理。 */
    val amazonLink: AmazonLinkCoordinator = AmazonLinkCoordinator(
        settings = settings,
        analytics = analytics,
        serverUrl = { settings.serverURLString.value },
        isDebug = BuildConfig.DEBUG,
        elapsedMs = SystemClock::elapsedRealtime,
    )

    /** 広告の配信設定と自社広告の計測。`start()` は RootScreen から。 */
    val adsConfig: AdsConfigStore = AdsConfigStore(apiClient::fetchAds, apiClient::sendAdEvent, prefs, appScope)

    /** 広告 SDK の初期化。Pro の利用者では RootScreen からも呼ばない(広告を読み込む側が必要なときに初期化する)。 */
    val adsRuntime: AdsRuntime = AdsRuntime(appContext, BuildConfig.ADMOB_APP_ID, appScope)

    /** リワード広告(動画を見るとスキャン枠が増える)。アプリ ID 未設定のビルドでは無効で、SDK に触れない。 */
    val rewardedAds: RewardedAds = GoogleRewardedAds(
        runtime = adsRuntime,
        slots = { adsConfig.slots.value },
        deviceId = deviceIdentifier.current,
        isDebug = BuildConfig.DEBUG,
        scope = appScope,
    )

    /** リワードのユニット ID が使えるか。リリース版は広告の設定が届くまで無いので、届いたら true に変わる。 */
    val rewardedUnitAvailable: StateFlow<Boolean> = adsConfig.slots
        .map { rewardedUnitId(it, BuildConfig.DEBUG) != null }
        .distinctUntilChanged()
        .stateIn(appScope, SharingStarted.Eagerly, rewardedUnitId(adsConfig.slots.value, BuildConfig.DEBUG) != null)

    val navigation: AppNavigation = AppNavigation()

    val history: ScanHistoryStore = ScanHistoryStore(HistoryChunkStorage(File(appContext.filesDir, "scan_history")))

    val graphArchive: GraphArchive = GraphArchive(File(appContext.filesDir, "graphs-v2"))

    val graphs: GraphRepository = GraphRepository(
        apiClient, graphArchive, quota,
        fetchDelayMs = { isRetry ->
            SearchPolicy.graphFetchDelayMs(
                entitlements.isPro.value, settings.isSpApiLinkUsable, settings.isKeepaKeyUsable,
                cooldown.msSincePreviousScan, isRetry,
            )
        },
    )

    val review: ReviewPromptController = ReviewPromptController(prefs, BuildConfig.VERSION_NAME)

    /** 出品まわりの設定(説明文テンプレート・SKU 書式・送料プリセット・仕入先など)。 */
    val listingSettings: ListingSettingsStore = ListingSettingsStore(prefs)

    /** 仕入れリスト。端末内の `purchase_list/items.json` に保存する。 */
    val purchaseList: PurchaseListStore = PurchaseListStore(File(appContext.filesDir, "purchase_list"), prefs, analytics, review)

    /** 仕入れリストの一括出品。アプリ全体のスコープで走るので、タブの切り替えや画面の作り直しで止まらない。 */
    val bulkListing: BulkListingCoordinator = BulkListingCoordinator(
        scope = appScope,
        purchaseList = purchaseList,
        listingSettings = listingSettings,
        settings = settings,
        isPro = { entitlements.isPro.value },
        api = apiClient,
        analytics = analytics,
        review = review,
    )

    /** ペイウォールを出すかどうか。RootScreen が見て、検索・設定などが show する。 */
    val paywall: PaywallController = PaywallController(analytics, review, onShow = { purchases.clearMessages() })

    /** 「仕」ボタンの状態の判定と、押したときの動き(ペイウォール・仕入れフォーム)。 */
    val purchaseEntry: PurchaseEntry = PurchaseEntry(purchaseList, navigation, paywall, isPro = { entitlements.isPro.value })

    val notices: NoticeStore = NoticeStore(apiClient, prefs, appScope, onNoticeFetched = review::recordNegativeEvent)

    /** 購入・復元・購入状態の再確認。`start()` は RootScreen から、`onForeground()` は MainActivity.onStart から。 */
    val purchases: PurchaseCoordinator = PurchaseCoordinator(
        verifier = billing,
        gateway = billingGateway,
        analytics = analytics,
        scope = appScope,
        isDebug = BuildConfig.DEBUG,
    )

    /**
     * 広告を動かしてよいか(広告 SDK の初期化・広告枠・リワードの先読み)。Pro でなく、起動直後の購入の確認が済んでいる(上限 3 秒)とき。
     * 再インストール直後の Pro の利用者に広告を出さないため、確認が済むまで待つ。
     */
    val adsAllowed: StateFlow<Boolean> = combine(entitlements.isPro, purchases.initialCheckDone) { pro, done -> !pro && done }
        .distinctUntilChanged()
        .stateIn(appScope, SharingStarted.Eagerly, !entitlements.isPro.value && purchases.initialCheckDone.value)

    init {
        appScope.launch { history.load() }
        appScope.launch { purchaseList.load() }
        // Pro かどうかはサーバーが返した pro だけで決める(billing.pro の変化をそのまま権利へ流す)。
        appScope.launch { billing.pro.collect { entitlements.setServerPro(it) } }
    }

    /**
     * デバッグビルドだけ。起動 extra `debugFakeBilling`(trial / notrial / unavailable / pending / cancel / off)を
     * 保存する。次の起動から効く(どの実装を使うかは生成時に決まるため)。
     */
    fun setDebugFakeBilling(value: String) {
        if (!BuildConfig.DEBUG) return
        if (value == "off") {
            prefs.put(KEY_DEBUG_FAKE_BILLING, null)
        } else {
            FakeBillingMode.fromExtra(value)?.let { prefs.put(KEY_DEBUG_FAKE_BILLING, it.name) }
        }
    }

    private fun chooseBillingGateway(): PlayBillingGateway {
        if (BuildConfig.DEBUG && isLocalDebugServer(settings.serverURLString.value)) {
            FakeBillingMode.fromStored(prefs.getString(KEY_DEBUG_FAKE_BILLING))
                ?.let { return DebugFakeBillingGateway({ settings.serverURLString.value }, it) }
        }
        return GooglePlayBillingGateway(appContext)
    }

    private companion object {
        const val KEY_DEBUG_FAKE_BILLING = "debug.fakeBilling"

        // 生の ANDROID_ID は端末の外へ出さない(deriveDeviceId でハッシュ化した値だけをサーバーへ送る)ので、
        // HardwareIds の警告(広告・解析用の識別子としての利用を避ける趣旨)には当たらない。
        @Suppress("HardwareIds")
        fun readAndroidId(context: Context): String? = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Exception) {
            null
        }
    }
}
