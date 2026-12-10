package jp.sellira.sellerlens.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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
import androidx.compose.runtime.DisposableEffect
import jp.sellira.sellerlens.ui.chart.GraphRangeSegment
import jp.sellira.sellerlens.ui.chart.PriceHistoryChart
import jp.sellira.sellerlens.ui.common.openInBrowser

/**
 * 検索タブ。上から 検索バー・カメラの場所(+切替・「あと◯秒」・枠切れ)・結果・グラフの場所。
 * 全体を1つの縦スクロールに入れる(キーボードが出ても検索バーが隠れず、横向きでも下まで届く)。
 * [scanner] はカメラの場所(Task 9)。結果カードの下にはグラフと期間切替を出す。
 */
@Composable
fun SearchTab(
    container: AppContainer,
    modifier: Modifier = Modifier,
    scanner: @Composable (Modifier) -> Unit,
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
            ) as T
        },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isQuotaExhausted by viewModel.isQuotaExhausted.collectAsStateWithLifecycle()
    val quotaState by container.quota.state.collectAsStateWithLifecycle()
    val showsGraph by viewModel.showsGraph.collectAsStateWithLifecycle()
    val isPro by container.entitlements.isPro.collectAsStateWithLifecycle()
    val linkKinds by container.settings.linkButtons.collectAsStateWithLifecycle()
    val searchByModelNumber by container.settings.linkSearchByModelNumber.collectAsStateWithLifecycle()
    val pendingDebugCode by container.navigation.pendingDebugSearchCode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var searchText by remember { mutableStateOf("") }

    // 画面が前面に戻るたび(日付またぎ)に、無料枠と OCR の回数を翌日の分へ戻す。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) viewModel.onResume() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val haptic = LocalHapticFeedback.current
    LaunchedEffect(viewModel) {
        viewModel.hapticEvents.collect { haptic.performHapticFeedback(HapticFeedbackType.Confirm) }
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
    val cameraHeight = with(LocalDensity.current) { (windowHeightPx * 0.35f).toDp() }

    Column(modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding()) {
        SearchBar(
            text = searchText,
            onTextChange = { searchText = it },
            onSubmit = viewModel::submitManual,
        )

        Box(modifier = Modifier.fillMaxWidth().height(cameraHeight)) {
            scanner(Modifier.fillMaxSize())
            ScanModeToggle(
                selected = state.scanMode,
                ocrExhausted = ocrExhausted,
                onSelect = viewModel::setScanMode,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            CooldownPill(
                notice = state.cooldownNotice,
                hint = null,
                onExpire = viewModel::clearCooldownNotice,
                modifier = Modifier.align(Alignment.Center),
            )
            if (isQuotaExhausted) {
                QuotaExhaustedOverlay(actions = emptyList())
            }
        }

        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            ResultArea(
                state = state,
                linkKinds = linkKinds,
                searchByModelNumber = searchByModelNumber,
                onRetry = viewModel::retryAfterBusy,
                onOpenLink = { openInBrowser(context, it) },
            )
        }

        val graphAsin = state.latestResult?.asin
        if (showsGraph && graphAsin != null) {
            Column(
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PriceHistoryChart(
                    asin = graphAsin,
                    range = state.graphRange,
                    graphs = container.graphs,
                    onQuotaExceeded = viewModel::onGraphQuotaExceeded,
                )
                GraphRangeSegment(selected = state.graphRange, onSelect = viewModel::setGraphRange)
            }
        }
    }

    if (state.showsInvalidCodeAlert) {
        AlertDialog(
            onDismissRequest = viewModel::dismissInvalidCodeAlert,
            text = { Text(stringResource(R.string.search_invalid_code)) },
            confirmButton = { TextButton(onClick = viewModel::dismissInvalidCodeAlert) { Text(stringResource(R.string.common_ok)) } },
        )
    }
    if (state.showsOcrLimitAlert) {
        AlertDialog(
            onDismissRequest = viewModel::dismissOcrLimitAlert,
            text = { Text(stringResource(R.string.search_ocr_limit)) },
            // 「アップグレード」は段階3で足す。
            confirmButton = { TextButton(onClick = viewModel::dismissOcrLimitAlert) { Text(stringResource(R.string.common_close)) } },
        )
    }
}

/** 検索中 → 結果カード → 混雑カード → エラー文言 → 何も無し、の順に1つだけ出す。 */
@Composable
private fun ResultArea(
    state: SearchUiState,
    linkKinds: List<jp.sellira.sellerlens.models.LinkButtonKind>,
    searchByModelNumber: Boolean,
    onRetry: () -> Unit,
    onOpenLink: (String) -> Unit,
) {
    val result = state.latestResult
    val busy = state.keepaBusyMessage
    val error = state.searchErrorMessage
    when {
        state.isSearching -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp))
                .padding(16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.search_searching), modifier = Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
        }
        result != null -> LatestResultCard(
            result = result,
            scannedCode = state.latestScannedCode ?: "",
            linkKinds = linkKinds,
            searchByModelNumber = searchByModelNumber,
            onOpenLink = onOpenLink,
        )
        busy != null -> KeepaBusyCard(message = busy, onRetry = onRetry)
        error != null -> Text(
            text = error,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp))
                .padding(16.dp),
        )
    }
}

/** カメラが入るまでの黒い箱(Task 9 が差し替える)。 */
@Composable
fun BlackCameraPlaceholder(modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black))
}
