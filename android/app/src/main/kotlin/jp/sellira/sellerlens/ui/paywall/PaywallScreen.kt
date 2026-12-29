package jp.sellira.sellerlens.ui.paywall

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.billing.BillingMessages
import jp.sellira.sellerlens.billing.PurchaseHost
import jp.sellira.sellerlens.ui.common.findActivity
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.ios.IosAlert
import jp.sellira.sellerlens.ui.ios.IosAlertButton
import jp.sellira.sellerlens.ui.ios.IosCapsuleButton
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosNavBar
import jp.sellira.sellerlens.ui.ios.IosSheet
import jp.sellira.sellerlens.ui.ios.IosSpinner
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.settings.SupportLinks
import jp.sellira.sellerlens.ui.theme.IosTheme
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

    val colors = IosTheme.colors
    IosSheet(onDismissRequest = close, containerColor = colors.background) {
        IosNavBar(
            title = stringResource(R.string.paywall_title),
            modifier = Modifier.padding(top = 16.dp).sheetDragHandle(),
            leading = { IosCapsuleButton(stringResource(R.string.common_close), onClick = { dismiss() }) },
            containerColor = colors.background,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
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
            PaywallCopy.trialNote(product)?.let { Note(it, IosTheme.type.caption) }
            if (ui.isPurchaseSyncPending) Note(BillingMessages.PENDING_NOTE, IosTheme.type.footnote)

            // 復元中は文字の代わりに小さい進行表示を出す(高さは変えない)。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 20.dp)
                    .clickable(enabled = !ui.restoreInProgress && !ui.purchaseInProgress, role = Role.Button) {
                        container.appScope.launch { if (purchases.restore()) currentClose() }
                    },
                contentAlignment = Alignment.Center,
            ) {
                IosText(
                    stringResource(R.string.paywall_restore),
                    style = IosTheme.type.subheadline,
                    color = colors.tint,
                    modifier = Modifier.alpha(if (ui.restoreInProgress) 0f else 1f),
                )
                if (ui.restoreInProgress) IosSpinner(size = 18.dp)
            }
            ui.restoreStatusMessage?.let { Note(it, IosTheme.type.footnote) }

            Note(PaywallCopy.renewalNote(product), IosTheme.type.caption2)
            LinkText(stringResource(R.string.paywall_privacy)) { openInBrowser(context, SupportLinks.PRIVACY_POLICY_URL) }
            // 商品が読めないときの理由と直し方(iOS と同じく末尾)。
            if (product == null) {
                ProductUnavailable(
                    isLoading = ui.isLoadingProduct,
                    onReload = { container.appScope.launch { purchases.loadProduct() } },
                )
            }
        }

        ui.lastActionErrorMessage?.let { message ->
            IosAlert(
                title = stringResource(R.string.paywall_error_title),
                message = message,
                buttons = listOf(IosAlertButton(stringResource(R.string.common_ok), onClick = purchases::clearActionError)),
                onDismissRequest = purchases::clearActionError,
            )
        }
    }
}

@Composable
private fun Heading() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        IosText(
            stringResource(R.string.paywall_heading),
            style = IosTheme.type.title2,
            color = IosTheme.colors.label,
            modifier = Modifier.semantics { heading() },
        )
        IosText(stringResource(R.string.paywall_subheading), style = IosTheme.type.subheadline, color = IosTheme.colors.secondaryLabel)
    }
}

@Composable
private fun Benefits(items: List<String>) {
    val colors = IosTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.secondaryBackground, RoundedCornerShape(12.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for (item in items) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Icon(
                    IosIcons.CheckmarkCircleFill,
                    contentDescription = null,
                    tint = colors.green,
                    modifier = Modifier.padding(top = 2.dp).size(17.5.dp),
                )
                IosText(item, style = IosTheme.type.subheadline, color = colors.label, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** 1行目(請求額)をこの画面でいちばん目立たせ、無料体験の行は小さくする。処理中は中身を進行表示に置き換える(大きさは変えない)。 */
@Composable
private fun PurchaseButton(title: String, trialLine: String?, inProgress: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // 使えないときは全体を薄くする(処理中は主色のまま進行表示を載せる)。
            .alpha(if (enabled || inProgress) 1f else 0.5f)
            .clip(RoundedCornerShape(12.dp))
            .background(IosTheme.colors.tint)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.alpha(if (inProgress) 0f else 1f),
        ) {
            IosText(title, style = IosTheme.type.headline, color = Color.White, textAlign = TextAlign.Center)
            if (trialLine != null) {
                IosText(trialLine, style = IosTheme.type.subheadline, color = Color.White, textAlign = TextAlign.Center)
            }
        }
        if (inProgress) IosSpinner(color = Color.White)
    }
}

@Composable
private fun Note(text: String, style: TextStyle, color: Color = IosTheme.colors.secondaryLabel) {
    IosText(text, style = style, color = color, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun LinkText(text: String, onClick: () -> Unit) {
    IosText(
        text,
        style = IosTheme.type.caption2,
        color = IosTheme.colors.tint,
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

@Composable
private fun ProductUnavailable(isLoading: Boolean, onReload: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Note(stringResource(R.string.paywall_product_failed), IosTheme.type.caption2, color = IosTheme.colors.orange)
        if (isLoading) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                IosSpinner(size = 16.dp)
                IosText(
                    stringResource(R.string.paywall_product_loading),
                    style = IosTheme.type.caption2,
                    color = IosTheme.colors.secondaryLabel,
                )
            }
        } else {
            LinkText(stringResource(R.string.paywall_product_reload), onReload)
        }
    }
}
