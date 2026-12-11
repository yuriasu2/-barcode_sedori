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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.link.AmazonLinkMessages
import jp.sellira.sellerlens.ui.common.findActivity
import jp.sellira.sellerlens.ui.common.launchInAppReview
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.link.AmazonLinkScreen
import jp.sellira.sellerlens.ui.notice.NoticePopup
import jp.sellira.sellerlens.ui.paywall.PaywallScreen
import jp.sellira.sellerlens.ui.products.ProductsTab
import jp.sellira.sellerlens.ui.purchase.BulkListingProgressOverlay
import jp.sellira.sellerlens.ui.purchase.BulkListingResultDialog
import jp.sellira.sellerlens.ui.purchase.PurchaseFormScreen
import jp.sellira.sellerlens.ui.purchase.PurchaseFormStoreOwner
import jp.sellira.sellerlens.ui.purchase.PurchaseTab
import jp.sellira.sellerlens.ui.search.SearchTab
import jp.sellira.sellerlens.ui.settings.SettingsTab
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val FOCUS_RELEASE_DELAY_MS = 150L
private const val REVIEW_PROMPT_DELAY_MS = 800L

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
    val opensAmazonLink by navigation.opensAmazonLink.collectAsStateWithLifecycle()
    val purchaseForm by navigation.purchaseForm.collectAsStateWithLifecycle()
    val formStoreOwner: PurchaseFormStoreOwner = viewModel()
    val linkMessage by container.amazonLink.message.collectAsStateWithLifecycle()
    val adsAllowed by container.adsAllowed.collectAsStateWithLifecycle()
    val isPro by container.entitlements.isPro.collectAsStateWithLifecycle()
    val bulkProgress by container.bulkListing.progress.collectAsStateWithLifecycle()
    val bulkResult by container.bulkListing.result.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val saveableStateHolder = rememberSaveableStateHolder()

    // 起動後に1回だけ告知を取得する(2回目以降は NoticeStore が無視するので、画面の作り直しで増えない)。
    LaunchedEffect(Unit) { container.notices.start() }
    LaunchedEffect(Unit) { container.review.recordLaunch() }
    // 購入の通知の購読・購入状態の確認・商品情報の取得は1回だけ(start は2回目以降を無視する)。
    LaunchedEffect(Unit) { container.purchases.start() }
    // 広告の設定は起動後に1回だけ取得する(start は2回目以降を無視する)。
    LaunchedEffect(Unit) { container.adsConfig.start() }
    // 広告 SDK の初期化は、広告を動かしてよいとき(Pro でなく、起動直後の購入の確認が済んだ後)だけ。
    LaunchedEffect(adsAllowed) { if (adsAllowed) container.adsRuntime.ensureInitialized() }
    // Pro になったら、開いているペイウォール(承認待ちの支払いの完了、Play ストア側での契約)を閉じる。
    LaunchedEffect(isPro) { if (isPro) container.paywall.dismiss() }

    // フォームが閉じたら、その ViewModel(入力・通信)を捨てる。画面の作り直し(回転・暗い画面など)では閉じないので残る。
    // 入力欄にフォーカスがあるままフォームを閉じると、下の検索タブの入力欄にフォーカスとキーボードが移るので、閉じたあとに外す。
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 「フォームが開いていて、閉じた」ときだけ外す(起動直後や画面の作り直しでは、検索欄の入力を邪魔しない)。
    val formWasOpen = remember { booleanArrayOf(false) }
    LaunchedEffect(purchaseForm == null) {
        if (purchaseForm == null) {
            formStoreOwner.clearForm()
            if (formWasOpen[0]) {
                formWasOpen[0] = false
                delay(FOCUS_RELEASE_DELAY_MS)
                focusManager.clearFocus(force = true)
                keyboard?.hide()
            }
        } else {
            formWasOpen[0] = true
        }
    }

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

    // Amazon 連携画面も画面全体を覆う別ウィンドウ(検索タブのカメラは止まる)。閉じると進行中の連携は取り消す。
    if (opensAmazonLink) {
        AmazonLinkScreen(
            container = container,
            onClose = {
                container.amazonLink.cancel()
                navigation.setOpensAmazonLink(false)
            },
        )
    }

    // 仕入れ内容のフォームも画面全体を覆う別ウィンドウ(検索タブのカメラは止まる)。
    purchaseForm?.let { request ->
        PurchaseFormScreen(
            container = container,
            request = request,
            storeOwner = formStoreOwner,
            onClose = navigation::closePurchaseForm,
        )
    }

    // 一括出品の進行と結果。どのタブにいても出す。進行中は閉じられない全画面の重ね(戻るボタン・外側のタップでも閉じない)。
    bulkProgress?.let { BulkListingProgressOverlay(it) }
    bulkResult?.let { result ->
        BulkListingResultDialog(
            result = result,
            onOk = {
                if (container.bulkListing.acknowledgeResult()) {
                    // 全件成功のときだけ、少し待ってからレビュー依頼を試す(表示するかは Play の判断)。
                    val activity = context.findActivity()
                    scope.launch {
                        delay(REVIEW_PROMPT_DELAY_MS)
                        if (activity != null && container.review.consumeEligibility()) launchInAppReview(activity)
                    }
                }
            },
        )
    }

    // 連携の結果。連携画面が閉じていても(アプリが終了させられた後の戻りでも)出す。
    linkMessage?.let { message ->
        AlertDialog(
            onDismissRequest = container.amazonLink::consumeMessage,
            title = { Text(AmazonLinkMessages.TITLE) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = container.amazonLink::consumeMessage) { Text(stringResource(R.string.amazon_link_ok)) }
            },
        )
    }

    // 下部タブより前面(別ウィンドウのダイアログ)に重ねる。出ている間、下の画面は操作できない。
    notice?.let { n ->
        NoticePopup(
            notice = n,
            onOpenUrl = { openInBrowser(context, it) },
            onClose = { container.notices.markShown() },
        )
    }
}
