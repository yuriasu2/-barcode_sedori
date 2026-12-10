package jp.sellira.sellerlens.ui.paywall

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.billing.BillingMessages
import jp.sellira.sellerlens.billing.PurchaseHost
import jp.sellira.sellerlens.ui.common.findActivity
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.notice.WarningColor
import jp.sellira.sellerlens.ui.settings.SupportLinks
import kotlinx.coroutines.launch

/**
 * ペイウォール。画面全体を覆う [Dialog] で出し、下の画面は操作できない。戻る操作・「閉じる」・購入成功・復元成功の
 * どれでも [AppContainer.paywall] の dismiss を通して閉じ、前回のエラーが次に残らないよう clearActionError する。
 */
@Composable
fun PaywallScreen(container: AppContainer) {
    val purchases = container.purchases
    val ui by purchases.uiState.collectAsStateWithLifecycle()
    val quota by container.quota.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val product = ui.product

    val close = {
        container.paywall.dismiss()
        purchases.clearActionError()
    }
    val currentClose by rememberUpdatedState(close)

    // 表示のたび、商品情報が無くて読み込み中でなければ取りに行く。
    LaunchedEffect(Unit) {
        val s = purchases.uiState.value
        if (s.product == null && !s.isLoadingProduct) purchases.loadProduct()
    }

    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // 端末の端(ステータスバー・操作バーの裏)まで背景を描き、下の画面の暗幕は消す。中身はバーの分だけ内側に置く。
        val view = LocalView.current
        val dark = isSystemInDarkTheme()
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            window.setDimAmount(0f)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
                TopBar(onClose = close)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Heading()
                    Benefits(PaywallCopy.benefits(quota.baseDailyUnitsToday))

                    PurchaseButton(
                        title = PaywallCopy.purchaseButtonTitle(product),
                        trialLine = PaywallCopy.trialLine(product),
                        inProgress = ui.purchaseInProgress,
                        enabled = ui.canStartPurchase,
                        onClick = {
                            // Activity は購入の直前にだけ取り出す(ViewModel やシングルトンに持たない)。
                            val host = PurchaseHost { requireNotNull(context.findActivity()) }
                            container.appScope.launch { if (purchases.purchase(host)) currentClose() }
                        },
                    )
                    // 無効なボタンの近くに理由と直し方を出す。
                    if (product == null) {
                        ProductUnavailable(
                            isLoading = ui.isLoadingProduct,
                            onReload = { container.appScope.launch { purchases.loadProduct() } },
                        )
                    }
                    PaywallCopy.trialNote(product)?.let { Note(it) }
                    if (ui.isPurchaseSyncPending) Note(BillingMessages.PENDING_NOTE, color = WarningColor)

                    TextButton(
                        onClick = { container.appScope.launch { if (purchases.restore()) currentClose() } },
                        enabled = !ui.restoreInProgress && !ui.purchaseInProgress,
                    ) {
                        // 復元中は文字の代わりに小さい進行表示を出す(ボタンの高さは変えない)。
                        Box(contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.paywall_restore), modifier = Modifier.alpha(if (ui.restoreInProgress) 0f else 1f))
                            if (ui.restoreInProgress) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        }
                    }
                    ui.restoreStatusMessage?.let { Note(it) }

                    Note(PaywallCopy.renewalNote(product))
                    TextButton(onClick = { openInBrowser(context, SupportLinks.PRIVACY_POLICY_URL) }) {
                        Text(stringResource(R.string.paywall_privacy))
                    }
                }
            }
        }
    }

    ui.lastActionErrorMessage?.let { message ->
        AlertDialog(
            onDismissRequest = purchases::clearActionError,
            title = { Text(stringResource(R.string.paywall_error_title)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = purchases::clearActionError) { Text(stringResource(R.string.common_ok)) } },
        )
    }
}

@Composable
private fun TopBar(onClose: () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterStart).padding(start = 4.dp)) {
            Text(stringResource(R.string.common_close))
        }
        Text(
            text = stringResource(R.string.paywall_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

@Composable
private fun Heading() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.paywall_heading),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.paywall_subheading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Benefits(items: List<String>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for (item in items) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 1.dp).size(20.dp),
                )
                Text(item, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** 1行目(請求額)をこの画面でいちばん目立たせ、無料体験の行は小さくする。処理中は中身を進行表示に置き換える(大きさは変えない)。 */
@Composable
private fun PurchaseButton(title: String, trialLine: String?, inProgress: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
            // 処理中も主色のまま進行表示を載せる。
            disabledContainerColor = if (inProgress) MaterialTheme.colorScheme.primary else ButtonDefaults.buttonColors().disabledContainerColor,
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.alpha(if (inProgress) 0f else 1f),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                if (trialLine != null) {
                    Text(trialLine, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
            }
            if (inProgress) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

@Composable
private fun Note(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ProductUnavailable(isLoading: Boolean, onReload: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Note(stringResource(R.string.paywall_product_failed))
        if (isLoading) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    stringResource(R.string.paywall_product_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            TextButton(onClick = onReload) { Text(stringResource(R.string.paywall_product_reload)) }
        }
    }
}
