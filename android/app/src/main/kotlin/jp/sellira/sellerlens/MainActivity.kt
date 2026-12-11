package jp.sellira.sellerlens

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import jp.sellira.sellerlens.store.isLocalDebugServer
import jp.sellira.sellerlens.ui.RootScreen
import jp.sellira.sellerlens.ui.common.LegacyInitialFocus
import jp.sellira.sellerlens.ui.theme.SellerLensTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as SellerLensApp).container
        container.analytics.captureAppLaunchedOnce()

        // デバッグビルドだけ、起動インテントの debugTab(0〜3)でタブを選ぶ(iOS の起動引数 -debugTab に当たる。
        // エミュレータでの自動確認用)。リリースビルドでは読まない。
        if (BuildConfig.DEBUG && savedInstanceState == null && intent.hasExtra(EXTRA_DEBUG_TAB)) {
            container.navigation.selectTab(intent.getIntExtra(EXTRA_DEBUG_TAB, 0))
        }

        if (BuildConfig.DEBUG && savedInstanceState == null) handleDebugSearchExtras(container)

        setContent {
            SellerLensTheme {
                RootScreen(container)
            }
        }
        // Android 8・8.1 だけ(API 28 以上では何もしない)。入力欄が勝手に入力状態になるのを防ぐ。
        LegacyInitialFocus.install(window)
    }

    /**
     * デバッグビルドだけ。debugFakeBilling(偽の課金の種類。次の起動から効く)と debugForcePro(Pro の強制)も受ける。
     * debugServerUrl があれば先にサーバー URL として保存し、debugSearchCode は
     * 検索タブへ渡す(iOS の -debugSearchCode に当たる)。自動操作で本番へ検索を送らないよう、
     * サーバー URL が開発機(10.0.2.2・localhost・127.0.0.1)でないときは debugSearchCode を無視する。
     */
    private fun handleDebugSearchExtras(container: AppContainer) {
        intent.getStringExtra(EXTRA_DEBUG_SERVER_URL)?.let { container.settings.setServerURLString(it) }
        intent.getStringExtra(EXTRA_DEBUG_FAKE_BILLING)?.let { container.setDebugFakeBilling(it) }
        if (intent.hasExtra(EXTRA_DEBUG_FORCE_PRO)) {
            container.entitlements.setDebugForcePro(intent.getBooleanExtra(EXTRA_DEBUG_FORCE_PRO, false))
        }
        val code = intent.getStringExtra(EXTRA_DEBUG_SEARCH_CODE) ?: return
        if (!isLocalDebugServer(container.settings.serverURLString.value)) return
        container.navigation.setPendingDebugSearchCode(code)
    }

    override fun onStart() {
        super.onStart()
        (application as SellerLensApp).container.purchases.onForeground()
    }

    private companion object {
        const val EXTRA_DEBUG_TAB = "debugTab"
        const val EXTRA_DEBUG_SERVER_URL = "debugServerUrl"
        const val EXTRA_DEBUG_SEARCH_CODE = "debugSearchCode"
        const val EXTRA_DEBUG_FAKE_BILLING = "debugFakeBilling"
        const val EXTRA_DEBUG_FORCE_PRO = "debugForcePro"
    }
}
