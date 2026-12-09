package jp.sellira.sellerlens

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import jp.sellira.sellerlens.ui.RootScreen
import jp.sellira.sellerlens.ui.theme.SellerLensTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as SellerLensApp).container

        // デバッグビルドだけ、起動インテントの debugTab(0〜3)でタブを選ぶ(iOS の起動引数 -debugTab に当たる。
        // エミュレータでの自動確認用)。リリースビルドでは読まない。
        if (BuildConfig.DEBUG && savedInstanceState == null && intent.hasExtra(EXTRA_DEBUG_TAB)) {
            container.navigation.selectTab(intent.getIntExtra(EXTRA_DEBUG_TAB, 0))
        }

        setContent {
            SellerLensTheme {
                RootScreen(container)
            }
        }
    }

    private companion object {
        const val EXTRA_DEBUG_TAB = "debugTab"
    }
}
