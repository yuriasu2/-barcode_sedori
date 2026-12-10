package jp.sellira.sellerlens

import android.app.Application
import android.content.Context
import android.provider.Settings
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.store.AppNavigation
import jp.sellira.sellerlens.store.DataStoreKeyValueStore
import jp.sellira.sellerlens.store.DeviceIdentifier
import jp.sellira.sellerlens.store.EntitlementStore
import jp.sellira.sellerlens.store.GraphArchive
import jp.sellira.sellerlens.store.GraphRepository
import jp.sellira.sellerlens.store.HistoryChunkStorage
import jp.sellira.sellerlens.store.KeystoreSecureStore
import jp.sellira.sellerlens.store.NoticeStore
import jp.sellira.sellerlens.store.ReviewPromptController
import jp.sellira.sellerlens.store.ScanHistoryStore
import jp.sellira.sellerlens.store.ScanQuotaStore
import jp.sellira.sellerlens.store.SearchCooldownStore
import jp.sellira.sellerlens.store.SecureStore
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.store.SharedPrefsFallbackIdStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    val entitlements: EntitlementStore = EntitlementStore()

    val quota: ScanQuotaStore = ScanQuotaStore(prefs)

    val cooldown: SearchCooldownStore = SearchCooldownStore()

    val apiClient: ApiClient = ApiClient(
        settings,
        deviceIdentifier.current,
        isProCached = { entitlements.isPro.value },
    )

    val navigation: AppNavigation = AppNavigation()

    val history: ScanHistoryStore = ScanHistoryStore(HistoryChunkStorage(File(appContext.filesDir, "scan_history")))

    val graphArchive: GraphArchive = GraphArchive(File(appContext.filesDir, "graphs-v2"))

    val graphs: GraphRepository = GraphRepository(apiClient, graphArchive, quota)

    val review: ReviewPromptController = ReviewPromptController(prefs, BuildConfig.VERSION_NAME)

    val notices: NoticeStore = NoticeStore(apiClient, prefs, appScope, onNoticeFetched = review::recordNegativeEvent)

    init {
        appScope.launch { history.load() }
    }

    private companion object {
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
