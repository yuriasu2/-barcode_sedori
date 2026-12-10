package jp.sellira.sellerlens.link

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import jp.sellira.sellerlens.MainActivity
import jp.sellira.sellerlens.SellerLensApp
import kotlinx.coroutines.launch

/**
 * Amazon 連携の戻り(barcodesedori://spapi-auth)だけを受ける、画面の無い Activity。
 * 戻りの処理を始め、同じタスクの MainActivity を前へ出して(上の Custom Tabs を閉じて)すぐ終わる。
 * 戻りの URL は MainActivity へ渡さず、ログにも出さない。
 */
class LinkCallbackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as SellerLensApp).container
        intent?.dataString?.let { url ->
            container.appScope.launch { container.amazonLink.handleCallback(url) }
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
