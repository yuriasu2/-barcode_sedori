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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.products.ProductsTab
import jp.sellira.sellerlens.ui.purchase.PurchaseTab
import jp.sellira.sellerlens.ui.search.BlackCameraPlaceholder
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
        when (selected) {
            0 -> SearchTab(
                container = container,
                modifier = contentModifier,
                scanner = { BlackCameraPlaceholder(it) }, // カメラは Task 9 で入れる
                graph = {}, // グラフと期間切替は Task 10 で入れる
            )
            1 -> ProductsTab(contentModifier)
            2 -> PurchaseTab(contentModifier)
            else -> SettingsTab(container, contentModifier)
        }
    }
}
