package jp.sellira.sellerlens.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import jp.sellira.sellerlens.ui.ios.IosAlert
import jp.sellira.sellerlens.ui.ios.IosAlertButton
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosTabBar
import jp.sellira.sellerlens.ui.ios.IosTabBarState
import jp.sellira.sellerlens.ui.ios.IosTabItem
import jp.sellira.sellerlens.ui.ios.LocalIosTabBarState
import jp.sellira.sellerlens.ui.ios.LocalTabBarInset
import jp.sellira.sellerlens.ui.ios.iosTabBarInsetHeight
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
import jp.sellira.sellerlens.ui.theme.IosTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val FOCUS_RELEASE_DELAY_MS = 150L
private const val REVIEW_PROMPT_DELAY_MS = 800L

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

    val tabs = listOf(
        IosTabItem(stringResource(R.string.tab_search), IosIcons.BarcodeViewfinder),
        IosTabItem(stringResource(R.string.tab_products), IosIcons.ShippingBoxFill),
        IosTabItem(stringResource(R.string.tab_purchase), IosIcons.CartFill),
        IosTabItem(stringResource(R.string.tab_settings), IosIcons.GearFill),
    )
    val tabBarState = remember { IosTabBarState() }
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val tabBarInset = if (tabBarState.isHidden) {
        with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    } else {
        iosTabBarInsetHeight()
    }

    // 内容は下部タブの下まで描けるように、タブは上に重ねる。
    CompositionLocalProvider(LocalTabBarInset provides tabBarInset, LocalIosTabBarState provides tabBarState) {
        Surface(modifier = Modifier.fillMaxSize(), color = IosTheme.colors.background, contentColor = IosTheme.colors.label) {
            Box(Modifier.fillMaxSize()) {
                // まだ下部タブの下まで流す形にしていない画面は、タブの高さの分を下に空ける。
                val contentModifier = Modifier
                    .windowInsetsPadding(
                        WindowInsets.systemBars.union(WindowInsets.displayCutout)
                            .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    )
                    .padding(bottom = tabBarInset)
                    .consumeWindowInsets(PaddingValues(bottom = tabBarInset))
                // タブを切り替えると前のタブは破棄されるので、rememberSaveable の状態(検索欄の入力、設定の下位画面など)を
                // タブごとに保存して、戻ったときに復元する。
                saveableStateHolder.SaveableStateProvider(key = selected) {
                    when (selected) {
                        // 検索タブは状態バーと下部タブの下まで流れるので、左右の余白だけを渡す。
                        0 -> SearchTab(
                            container = container,
                            modifier = Modifier.windowInsetsPadding(
                                WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
                            ),
                        )
                        1 -> ProductsTab(container, contentModifier)
                        2 -> PurchaseTab(container, contentModifier)
                        // 設定タブは下部タブの下まで流す(末尾の余白は画面の中で付ける)。状態バーの裏も一覧と同じ灰色。
                        else -> SettingsTab(
                            container,
                            Modifier
                                .background(IosTheme.colors.groupedBackground)
                                .windowInsetsPadding(
                                    WindowInsets.systemBars.union(WindowInsets.displayCutout)
                                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                                ),
                        )
                    }
                }
                if (!tabBarState.isHidden && !imeVisible) {
                    IosTabBar(tabs, selected, navigation::selectTab, Modifier.align(Alignment.BottomCenter))
                }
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
        IosAlert(
            title = AmazonLinkMessages.TITLE,
            message = message,
            buttons = listOf(IosAlertButton(stringResource(R.string.amazon_link_ok), onClick = container.amazonLink::consumeMessage)),
            onDismissRequest = container.amazonLink::consumeMessage,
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
