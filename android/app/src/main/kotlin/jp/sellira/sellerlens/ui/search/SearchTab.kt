package jp.sellira.sellerlens.ui.search

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import jp.sellira.sellerlens.scanner.ScannerView

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.BuildConfig
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.store.BusyGuidance
import jp.sellira.sellerlens.store.PurchaseButtonState
import jp.sellira.sellerlens.billing.PurchaseHost
import androidx.compose.runtime.DisposableEffect
import jp.sellira.sellerlens.ui.ads.AdSlotView
import jp.sellira.sellerlens.ui.chart.GraphRangeSegment
import jp.sellira.sellerlens.ui.chart.PriceHistoryChart
import jp.sellira.sellerlens.ui.common.findActivity
import jp.sellira.sellerlens.ui.common.launchInAppReview
import jp.sellira.sellerlens.models.OfferDisplay
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.common.vibrateProfitAlert
import jp.sellira.sellerlens.ui.offers.OffersPanels
import jp.sellira.sellerlens.ui.products.ProductDetailScreen
import java.lang.ref.WeakReference
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import jp.sellira.sellerlens.ui.ios.IosAlert
import jp.sellira.sellerlens.ui.ios.IosAlertButton
import jp.sellira.sellerlens.ui.ios.IosAlertRole
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosSpinner
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.LocalTabBarInset
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * 検索タブ。上から 検索バー・カメラの場所(+切替・「あと◯秒」・枠切れ)・結果・グラフの場所。
 * 全体を1つの縦スクロールに入れる(キーボードが出ても検索バーが隠れず、横向きでも下まで届く)。
 * カメラの場所には [ScannerView] を置く(許可・枠切れ・前面かどうかで動かすかを決める)。
 * 結果カードの下にはグラフと期間切替を出す。
 */
@Composable
fun SearchTab(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val viewModel: SearchViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SearchViewModel(
                api = container.apiClient,
                history = container.history,
                quota = container.quota,
                cooldown = container.cooldown,
                entitlements = container.entitlements,
                settings = container.settings,
                analytics = container.analytics,
                review = container.review,
                paywall = container.paywall,
                rewardedAds = container.rewardedAds,
                rewardedUnitAvailable = container.rewardedUnitAvailable,
                adsAllowed = container.adsAllowed,
                hasLocalGraph = container.graphs::hasLocal,
                navigation = container.navigation,
                listingSettings = container.listingSettings,
            ) as T
        },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isQuotaExhausted by viewModel.isQuotaExhausted.collectAsStateWithLifecycle()
    val quotaState by container.quota.state.collectAsStateWithLifecycle()
    val showsRewardedAdOption by viewModel.showsRewardedAdOption.collectAsStateWithLifecycle()
    val showsAmazonLinkOption by viewModel.showsAmazonLinkOption.collectAsStateWithLifecycle()
    val showsCooldownHint by viewModel.showsCooldownHint.collectAsStateWithLifecycle()
    val busyGuidance by viewModel.busyGuidance.collectAsStateWithLifecycle()
    val showsGraph by viewModel.showsGraph.collectAsStateWithLifecycle()
    val showsGraphQuotaGuidance by viewModel.showsGraphQuotaGuidance.collectAsStateWithLifecycle()
    val isPro by container.entitlements.isPro.collectAsStateWithLifecycle()
    val paywallTrigger by container.paywall.trigger.collectAsStateWithLifecycle()
    val opensAmazonLink by container.navigation.opensAmazonLink.collectAsStateWithLifecycle()
    val purchaseForm by container.navigation.purchaseForm.collectAsStateWithLifecycle()
    val purchaseItems by container.purchaseList.items.collectAsStateWithLifecycle()
    val linkKinds by container.settings.linkButtons.collectAsStateWithLifecycle()
    val searchByModelNumber by container.settings.linkSearchByModelNumber.collectAsStateWithLifecycle()
    val affiliates by container.adsConfig.affiliates.collectAsStateWithLifecycle()
    val pendingDebugCode by container.navigation.pendingDebugSearchCode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var searchText by rememberSaveable { mutableStateOf("") }
    // 商品詳細を開いている間は中身を作り直すので、スクロール位置は外に持つ(戻ったときに元の位置へ戻す)。
    val scrollState = rememberScrollState()
    val detail = state.detailItem
    BackHandler(enabled = detail != null) { viewModel.closeDetail() }

    // カメラの許可。最初に表示したとき、許可が無ければプロセスにつき1回だけ OS のダイアログで求める。
    // 画面が前面に戻るたびに状態を読み直す(設定アプリで許可して戻ったら案内が消えてカメラが動く)。
    var hasCameraPermission by remember { mutableStateOf(isCameraGranted(context)) }
    var cameraRequestResolved by remember { mutableStateOf(viewModel.hasRequestedCameraPermission) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCameraPermission = granted
        cameraRequestResolved = true
    }
    LaunchedEffect(viewModel) {
        if (!hasCameraPermission && !viewModel.hasRequestedCameraPermission) {
            viewModel.markCameraPermissionRequested()
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // 起動時のレビュー依頼(1プロセスにつき1回だけ判定する。条件は ReviewPromptPolicy)。
    LaunchedEffect(viewModel) {
        val activity = context.findActivity() ?: return@LaunchedEffect
        if (viewModel.shouldRequestLaunchReview()) launchInAppReview(activity)
    }

    // 画面が前面に戻るたび(日付またぎ)に、無料枠と OCR の回数を翌日の分へ戻す。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onResume()
                hasCameraPermission = isCameraGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val view = LocalView.current
    LaunchedEffect(viewModel) {
        viewModel.hapticEvents.collect {
            val feedback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
            view.performHapticFeedback(feedback)
        }
    }

    // 利益アラートの振動(検索1回につき最大1回)。スキャン成功の短い振動とは別。
    LaunchedEffect(viewModel) {
        viewModel.alertHapticEvents.collect { vibrateProfitAlert(context) }
    }

    // デバッグ起動引数 debugSearchCode(自動確認用)。受け取ったら検索して null に戻す。
    LaunchedEffect(pendingDebugCode) {
        val code = pendingDebugCode
        if (BuildConfig.DEBUG && code != null) {
            container.navigation.setPendingDebugSearchCode(null)
            viewModel.submitManual(code)
        }
    }

    val ocrExhausted = !isPro && !quotaState.canUseOcrToday
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    // 枠切れが優先。許可を求めている最中(ダイアログ表示中)は案内を重ねない。
    val showsCameraPermission = !isQuotaExhausted && !hasCameraPermission && cameraRequestResolved
    var overlayContentPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val baseCameraHeight = with(density) { (windowHeightPx * 0.35f).toDp() }
    // 無料枠切れ・カメラの許可の案内を出している間だけ、中身(題 + ボタン + 余白)が収まる高さまで伸ばす。通常の幅・文字では
    // 今までの高さ(窓の 35%)のまま。カメラが映っているときは変えない。
    val cameraHeight = if (isQuotaExhausted || showsCameraPermission) {
        maxOf(baseCameraHeight, with(density) { overlayContentPx.toDp() })
    } else {
        baseCameraHeight
    }

    // 中身は状態バーと下部タブの裏まで続くので、末尾にタブの高さの余白を付ける。広告があるときは、広告を下部タブの上に置く。
    val statusInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)
    var adHeightPx by remember { mutableIntStateOf(0) }
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val tabInset = if (imeVisible) 0.dp else LocalTabBarInset.current

    // 上へ流れたカメラ映像が状態バーの下にある間は、状態バーの文字を白くする。
    val statusHeightPx = statusInsets.getTop(density)
    val cameraTopPx = with(density) { 38.dp.roundToPx() }
    val cameraBottomPx = cameraTopPx + with(density) { cameraHeight.roundToPx() }
    val cameraUnderStatusBar by remember(statusHeightPx, cameraTopPx, cameraBottomPx) {
        derivedStateOf { scrollState.value in (cameraTopPx + statusHeightPx / 2)..(cameraBottomPx - statusHeightPx / 2) }
    }
    val dark = IosTheme.colors.isDark
    val lightStatusIcons = cameraUnderStatusBar && detail == null
    DisposableEffect(lightStatusIcons, dark) {
        val window = context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (lightStatusIcons) controller?.isAppearanceLightStatusBars = false
        onDispose { if (lightStatusIcons) controller?.isAppearanceLightStatusBars = !dark }
    }

    Column(modifier = modifier.fillMaxSize().imePadding()) {
        if (detail != null) {
            // 検索タブの中身の代わりに商品詳細を出す(カメラも画面から外れて止まる)。広告は下に残す。
            Box(modifier = Modifier.weight(1f).fillMaxWidth().background(IosTheme.colors.groupedBackground).windowInsetsPadding(statusInsets)) {
                ProductDetailScreen(
                    detail, container, onBack = viewModel::closeDetail, modifier = Modifier.fillMaxSize(),
                    bottomInset = if (adHeightPx > 0) 0.dp else tabInset,
                )
            }
        } else {
            Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(scrollState)) {
                Spacer(Modifier.windowInsetsTopHeight(statusInsets))
                SearchBar(
                    text = searchText,
                    onTextChange = { searchText = it },
                    onSubmit = viewModel::submitManual,
                )

                Box(modifier = Modifier.fillMaxWidth().height(cameraHeight)) {
                    ScannerView(
                        isActive = hasCameraPermission && !isQuotaExhausted && paywallTrigger == null && !opensAmazonLink && purchaseForm == null && detail == null,
                        isOcrMode = state.scanMode == ScanMode.OCR,
                        onDetected = viewModel::onDetected,
                        modifier = Modifier.fillMaxSize(),
                    )
                    ScanModeToggle(
                        selected = state.scanMode,
                        ocrExhausted = ocrExhausted,
                        onSelect = viewModel::setScanMode,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                    CooldownPill(
                        notice = state.cooldownNotice,
                        hint = if (showsCooldownHint) stringResource(R.string.cooldown_hint_link) else null,
                        onExpire = viewModel::clearCooldownNotice,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    if (isQuotaExhausted) {
                        QuotaExhaustedOverlay(
                            onContentHeight = { overlayContentPx = it },
                            actions = buildList {
                                add(
                                    QuotaAction(
                                        title = stringResource(R.string.quota_upgrade_title),
                                        subtitle = stringResource(R.string.quota_upgrade_subtitle),
                                        icon = Icons.Filled.Star,
                                        emphasized = true,
                                        enabled = true,
                                        onClick = viewModel::showQuotaPaywall,
                                    ),
                                )
                                if (showsRewardedAdOption) {
                                    val processing = state.isProcessingRewardedAd
                                    add(
                                        QuotaAction(
                                            title = stringResource(if (processing) R.string.quota_rewarded_processing_title else R.string.quota_rewarded_title),
                                            subtitle = if (processing) stringResource(R.string.quota_rewarded_processing_subtitle) else null,
                                            icon = Icons.Filled.PlayArrow,
                                            emphasized = false,
                                            enabled = !processing,
                                            onClick = {
                                                // Activity は広告を出す直前にだけ取り出す。ViewModel には弱い参照だけを渡す。
                                                val activity = WeakReference(context.findActivity())
                                                viewModel.startRewardedAdFlow(PurchaseHost { requireNotNull(activity.get()) })
                                            },
                                        ),
                                    )
                                }
                                if (showsAmazonLinkOption) {
                                    add(
                                        QuotaAction(
                                            title = stringResource(R.string.quota_link_title),
                                            subtitle = stringResource(R.string.quota_link_subtitle),
                                            icon = IosIcons.Link,
                                            iconSize = 18.dp,
                                            emphasized = false,
                                            enabled = true,
                                            onClick = { container.navigation.setOpensAmazonLink(true) },
                                        ),
                                    )
                                }
                            },
                        )
                    } else if (showsCameraPermission) {
                        CameraPermissionOverlay(
                            onOpenSettings = { openAppSettings(context) },
                            onContentHeight = { overlayContentPx = it },
                        )
                    }
                }

                Column {
                    ResultArea(
                        state = state,
                        linkKinds = linkKinds,
                        searchByModelNumber = searchByModelNumber,
                        onRetry = viewModel::retryAfterBusy,
                        busyGuidance = busyGuidance,
                        onOpenAmazonLink = { container.navigation.setOpensAmazonLink(true) },
                        onOpenSettingsTab = { container.navigation.selectTab(3) },
                        onOpenLink = { openInBrowser(context, it) },
                        rakutenAffiliateId = affiliates["rakuten"],
                        purchaseState = container.purchaseEntry.buttonState(state.latestResult?.asin, isPro, purchaseItems),
                        onPurchaseTap = { state.latestResult?.let { container.purchaseEntry.onTap(it, state.latestScannedCode ?: "") } },
                    )
                    // 結果カードの下・グラフの上。連携済みなら全オファー、未連携なら見本つきのロック表示。
                    state.latestResult?.let { result ->
                        OffersPanels(
                            offers = result.offers,
                            locked = OfferDisplay.isLocked(result.offers, result.asin),
                            simpleNew = result.prices?.new,
                            simpleUsed = result.prices?.used,
                            fallbackCounts = result.profitInputs?.sellerCounts,
                            onTap = viewModel::onOffersTap,
                            isActionable = OfferDisplay.isTappable(result.offers, result.asin, result.source),
                        )
                    }
                }

                val graphAsin = state.latestResult?.asin
                if (showsGraph && graphAsin != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Spacer(Modifier.height(10.dp))
                        PriceHistoryChart(
                            asin = graphAsin,
                            range = state.graphRange,
                            graphs = container.graphs,
                            onQuotaExceeded = viewModel::onGraphQuotaExceeded,
                            onLoaded = { viewModel.onGraphLoaded(graphAsin) },
                        )
                        GraphRangeSegment(selected = state.graphRange, onSelect = viewModel::setGraphRange)
                    }
                } else if (showsGraphQuotaGuidance && graphAsin != null) {
                    GraphQuotaGuidanceButton(
                        dailyUnits = quotaState.baseDailyUnitsToday,
                        onClick = viewModel::onGraphQuotaGuidanceTap,
                    )
                }
                // スクロールの末尾は下部タブの分を空ける(広告があるときは広告の下で空ける)。
                if (adHeightPx == 0) Spacer(Modifier.height(tabInset))
            }
        }
        Box(Modifier.fillMaxWidth().onSizeChanged { adHeightPx = it.height }) { SearchAdSlot(container) }
        if (adHeightPx > 0) Spacer(Modifier.height(tabInset))
    }

    if (state.showsInvalidCodeAlert) {
        IosAlert(
            title = null,
            message = stringResource(R.string.search_invalid_code),
            buttons = listOf(IosAlertButton(stringResource(R.string.common_ok), onClick = viewModel::dismissInvalidCodeAlert)),
            onDismissRequest = viewModel::dismissInvalidCodeAlert,
        )
    }
    state.rewardedAdAlert?.let { alert ->
        IosAlert(
            title = stringResource(if (alert == RewardedAdAlert.NOT_READY) R.string.rewarded_not_ready_title else R.string.rewarded_delayed_title),
            message = stringResource(if (alert == RewardedAdAlert.NOT_READY) R.string.rewarded_not_ready_body else R.string.rewarded_delayed_body),
            buttons = listOf(IosAlertButton(stringResource(R.string.common_ok), onClick = viewModel::dismissRewardedAdAlert)),
            onDismissRequest = viewModel::dismissRewardedAdAlert,
        )
    }
    if (state.showsOcrLimitAlert) {
        IosAlert(
            title = stringResource(R.string.search_ocr_limit_title),
            message = stringResource(R.string.search_ocr_limit_body),
            buttons = listOf(
                IosAlertButton(stringResource(R.string.search_ocr_upgrade), onClick = viewModel::upgradeFromOcrLimitAlert),
                IosAlertButton(stringResource(R.string.common_close), role = IosAlertRole.Cancel, onClick = viewModel::dismissOcrLimitAlert),
            ),
            onDismissRequest = viewModel::dismissOcrLimitAlert,
        )
    }
}

/** キーボードが出ている間は広告を出さない(狭い画面で入力欄が潰れないように)。インセットの読みはここだけで行う。 */
@Composable
private fun SearchAdSlot(container: AppContainer) {
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    if (!imeVisible) AdSlotView(slotId = "search_ad", container = container)
}

private fun isCameraGranted(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** このアプリの詳細設定画面(ここから許可できる)を開く。 */
private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // 設定アプリが開けない端末では何もしない。
    }
}

/** 検索中 → 結果カード → 混雑カード → エラー文言 → 何も無し、の順に1つだけ出す。 */
@Composable
private fun ResultArea(
    state: SearchUiState,
    linkKinds: List<jp.sellira.sellerlens.models.LinkButtonKind>,
    searchByModelNumber: Boolean,
    onRetry: () -> Unit,
    busyGuidance: BusyGuidance,
    onOpenAmazonLink: () -> Unit,
    onOpenSettingsTab: () -> Unit,
    onOpenLink: (String) -> Unit,
    rakutenAffiliateId: String?,
    purchaseState: PurchaseButtonState,
    onPurchaseTap: () -> Unit,
) {
    val result = state.latestResult
    val busy = state.keepaBusyMessage
    val error = state.searchErrorMessage
    when {
        state.isSearching -> Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosTheme.colors.secondaryBackground, RoundedCornerShape(10.dp))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IosSpinner()
            IosText(stringResource(R.string.search_searching), style = IosTheme.type.body, color = IosTheme.colors.secondaryLabel)
        }
        result != null -> LatestResultCard(
            result = result,
            scannedCode = state.latestScannedCode ?: "",
            linkKinds = linkKinds,
            searchByModelNumber = searchByModelNumber,
            onOpenLink = onOpenLink,
            profitAlertTriggered = state.profitAlertTriggered,
            purchaseState = purchaseState,
            onPurchaseTap = onPurchaseTap,
            isListingRestricted = state.isListingRestricted,
            rakutenAffiliateId = rakutenAffiliateId,
        )
        busy != null -> KeepaBusyCard(
            message = busy,
            onRetry = onRetry,
            guidance = when (busyGuidance) {
                BusyGuidance.AMAZON_LINK -> stringResource(R.string.busy_guidance_link)
                BusyGuidance.KEEPA_KEY -> stringResource(R.string.busy_guidance_keepa_key)
                BusyGuidance.NONE -> null
            },
            onGuidance = when (busyGuidance) {
                BusyGuidance.AMAZON_LINK -> onOpenAmazonLink
                else -> onOpenSettingsTab
            },
        )
        error != null -> IosText(
            text = error,
            style = IosTheme.type.footnote,
            color = IosTheme.colors.red,
            modifier = Modifier
                .fillMaxWidth()
                .background(IosTheme.colors.secondaryBackground, RoundedCornerShape(10.dp))
                .padding(16.dp),
        )
    }
}

/** グラフ枠が尽きたときの Pro の案内(グラフの場所に全幅で出す)。 */
@Composable
private fun GraphQuotaGuidanceButton(dailyUnits: Int, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Image(painterResource(R.drawable.lock_icon), contentDescription = null, modifier = Modifier.size(16.dp))
        IosText(
            stringResource(R.string.graph_quota_guidance, dailyUnits),
            style = IosTheme.type.subheadline.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.weight(1f),
        )
        Icon(IosIcons.ChevronRightCaption, contentDescription = null)
    }
}
