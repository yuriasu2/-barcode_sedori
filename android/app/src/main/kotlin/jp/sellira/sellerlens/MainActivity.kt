package jp.sellira.sellerlens

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import jp.sellira.sellerlens.store.isLocalDebugServer
import jp.sellira.sellerlens.ui.RootScreen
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
    }

    /**
     * デバッグビルドだけ。debugServerUrl があれば先にサーバー URL として保存し、debugSearchCode は
     * 検索タブへ渡す(iOS の -debugSearchCode に当たる)。自動操作で本番へ検索を送らないよう、
     * サーバー URL が開発機(10.0.2.2・localhost・127.0.0.1)でないときは debugSearchCode を無視する。
     */
    private fun handleDebugSearchExtras(container: AppContainer) {
        intent.getStringExtra(EXTRA_DEBUG_SERVER_URL)?.let { container.settings.setServerURLString(it) }
        val code = intent.getStringExtra(EXTRA_DEBUG_SEARCH_CODE) ?: return
        if (!isLocalDebugServer(container.settings.serverURLString.value)) return
        container.navigation.setPendingDebugSearchCode(code)
    }

    private companion object {
        const val EXTRA_DEBUG_TAB = "debugTab"
        const val EXTRA_DEBUG_SERVER_URL = "debugServerUrl"
        const val EXTRA_DEBUG_SEARCH_CODE = "debugSearchCode"
    }
}
