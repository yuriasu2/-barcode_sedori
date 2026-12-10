package jp.sellira.sellerlens.ui

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.notice.NoticePopup
import jp.sellira.sellerlens.ui.paywall.PaywallScreen
import jp.sellira.sellerlens.ui.products.ProductsTab
import jp.sellira.sellerlens.ui.purchase.PurchaseTab
import jp.sellira.sellerlens.ui.search.SearchTab
import jp.sellira.sellerlens.ui.settings.SettingsTab

private class TabItem(val labelRes: Int, val icon: ImageVector, val selectedIcon: ImageVector)

/** 左から 検索・履歴・仕入れ・設定(番号 0〜3)。iOS 版 RootTabView と同じ並び。 */
private val Tabs = listOf(
    TabItem(R.string.tab_search, Icons.Outlined.QrCodeScanner, Icons.Filled.QrCodeScanner),
    TabItem(R.string.tab_products, Icons.Outlined.Inventory2, Icons.Filled.Inventory2),
    TabItem(R.string.tab_purchase, Icons.Outlined.ShoppingCart, Icons.Filled.ShoppingCart),
    TabItem(R.string.tab_settings, Icons.Outlined.Settings, Icons.Filled.Settings),
)

@Composable
fun RootScreen(container: AppContainer) {
    val navigation = container.navigation
    val selected by navigation.selectedTab.collectAsStateWithLifecycle()
    val notice by container.notices.pending.collectAsStateWithLifecycle()
    val paywallTrigger by container.paywall.trigger.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val saveableStateHolder = rememberSaveableStateHolder()

    // 起動後に1回だけ告知を取得する(2回目以降は NoticeStore が無視するので、画面の作り直しで増えない)。
    LaunchedEffect(Unit) { container.notices.start() }
    LaunchedEffect(Unit) { container.review.recordLaunch() }
    // 購入の通知の購読・購入状態の確認・商品情報の取得は1回だけ(start は2回目以降を無視する)。
    LaunchedEffect(Unit) { container.purchases.start() }
    // 広告の設定は起動後に1回だけ取得する(start は2回目以降を無視する)。
    LaunchedEffect(Unit) { container.adsConfig.start() }
    // 広告 SDK の初期化は、Pro でないときだけ(Pro の利用者では広告 SDK を動かさない)。
    LaunchedEffect(Unit) { if (!container.entitlements.isPro.value) container.adsRuntime.ensureInitialized() }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tabs.forEachIndexed { index, tab ->
                    val isSelected = index == selected
                    NavigationBarItem(
                        selected = isSelected,
                        onClick = { navigation.selectTab(index) },
                        icon = {
                            Icon(
                                imageVector = if (isSelected) tab.selectedIcon else tab.icon,
                                contentDescription = null,
                            )
                        },
                        label = { Text(stringResource(tab.labelRes)) },
                        alwaysShowLabel = true,
                    )
                }
            }
        },
    ) { innerPadding ->
        val contentModifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)
        // タブを切り替えると前のタブは破棄されるので、rememberSaveable の状態(検索欄の入力、設定の下位画面など)を
        // タブごとに保存して、戻ったときに復元する。
        saveableStateHolder.SaveableStateProvider(key = selected) {
            when (selected) {
                0 -> SearchTab(container = container, modifier = contentModifier)
                1 -> ProductsTab(container, contentModifier)
                2 -> PurchaseTab(container, contentModifier)
                else -> SettingsTab(container, contentModifier)
            }
        }
    }

    // ペイウォールは画面全体を覆う別ウィンドウ。出ている間、下の画面は操作できない(検索タブのカメラも止まる)。
    if (paywallTrigger != null) PaywallScreen(container)

    // 下部タブより前面(別ウィンドウのダイアログ)に重ねる。出ている間、下の画面は操作できない。
    notice?.let { n ->
        NoticePopup(
            notice = n,
            onOpenUrl = { openInBrowser(context, it) },
            onClose = { container.notices.markShown() },
        )
    }
}
