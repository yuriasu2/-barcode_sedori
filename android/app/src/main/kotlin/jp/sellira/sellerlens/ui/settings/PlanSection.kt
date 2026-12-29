package jp.sellira.sellerlens.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import jp.sellira.sellerlens.billing.BillingMessages
import jp.sellira.sellerlens.ui.ios.IosButtonRow
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosNoteRow
import jp.sellira.sellerlens.ui.ios.IosRow
import jp.sellira.sellerlens.ui.ios.IosSection
import jp.sellira.sellerlens.ui.ios.IosSpinner
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.LocalIosRowPadding
import jp.sellira.sellerlens.ui.ios.iosAnnotated
import jp.sellira.sellerlens.ui.ios.iosDividerInset
import jp.sellira.sellerlens.ui.theme.IosTheme
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** 設定のいちばん上の「プラン」区画。現在のプラン・アップグレード・復元・定期購入の管理・コードの入力。 */
@Composable
internal fun PlanSection(container: AppContainer) {
    val context = LocalContext.current
    val isPro by container.entitlements.isPro.collectAsStateWithLifecycle()
    val ui by container.purchases.uiState.collectAsStateWithLifecycle()
    val viaCode by container.billing.viaCode.collectAsStateWithLifecycle()
    var showsCodeDialog by remember { mutableStateOf(false) }
    // Pro になったら閉じる: 閉じて開き直したあとに前の引き換えが成功すると、空のダイアログが残るため。
    // 表示の条件にはしない(無料に戻ったときに勝手に開くため)。
    LaunchedEffect(isPro) { if (isPro) showsCodeDialog = false }

    val colors = IosTheme.colors
    IosSection(header = stringResource(R.string.settings_section_plan), topSpacing = 0.dp) {
        if (isPro) {
            ProPlanRow()
        } else {
            IosRow(
                label = stringResource(R.string.settings_plan_current),
                trailing = {
                    IosText(stringResource(R.string.settings_plan_free), style = IosTheme.type.body, color = colors.secondaryLabel)
                },
            )
        }
        if (isPro && viaCode) IosNoteRow(stringResource(R.string.settings_plan_via_code))
        if (!isPro) {
            IosButtonRow(
                stringResource(R.string.settings_plan_upgrade),
                onClick = { container.paywall.show(AnalyticsEvent.PaywallTrigger.SETTINGS_UPGRADE_BUTTON) },
            )
        }
        if (ui.isPurchaseSyncPending) IosNoteRow(BillingMessages.PENDING_NOTE)
        IosRow(
            label = stringResource(if (ui.restoreInProgress) R.string.settings_plan_restoring else R.string.settings_plan_restore),
            labelColor = colors.tint,
            enabled = !ui.restoreInProgress,
            onClick = { container.appScope.launch { container.purchases.restore() } },
            trailing = if (ui.restoreInProgress) ({ IosSpinner() }) else null,
        )
        ui.restoreStatusMessage?.let { IosNoteRow(it) }
        ui.lastActionErrorMessage?.let { IosNoteRow(it, color = colors.red) }
        if (!isPro) {
            IosButtonRow(stringResource(R.string.settings_plan_code), onClick = { showsCodeDialog = true })
        }
        if (isPro && !viaCode) {
            IosButtonRow(stringResource(R.string.settings_plan_manage), onClick = { openManageSubscription(context) })
        }
    }
    // isPro で囲まない: 成功の途中で Pro に変わるので、囲むと閉じる前に消えて、開いた状態だけが残る。
    if (showsCodeDialog) {
        RedeemCodeDialog(
            // appScope で動かす: ダイアログを閉じても、設定タブを離れても、引き換えが途中で切れないように。
            onRedeem = { code -> container.appScope.async { container.billing.redeemCode(code) }.await() },
            onDismiss = { showsCodeDialog = false },
        )
    }
}

/** Pro のときの「現在のプラン」。iOS の Label と同じく、下の線は「Pro」の文字の左端から始まる。 */
@Composable
private fun ProPlanRow() {
    val colors = IosTheme.colors
    val padding = LocalIosRowPadding.current
    val pro = stringResource(R.string.settings_plan_pro)
    val style = IosTheme.type.body
    val measurer = rememberTextMeasurer()
    val proWidth = with(LocalDensity.current) { measurer.measure(iosAnnotated(pro, style), style).size.width.toDp() }
    var cardWidth by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    Box(
        Modifier
            .iosDividerInset((cardWidth - padding - proWidth).coerceAtLeast(padding))
            .onSizeChanged { cardWidth = with(density) { it.width.toDp() } },
    ) {
        IosRow(
            label = stringResource(R.string.settings_plan_current),
            modifier = Modifier.semantics(mergeDescendants = true) {},
            trailing = {
                Icon(IosIcons.CheckmarkSealFill, contentDescription = null, tint = colors.green, modifier = Modifier.padding(end = 6.dp))
                IosText(pro, style = style, color = colors.green)
            },
        )
    }
}

/** Google Play の定期購入の管理ページを開く。開けないときは何もしない。 */
private fun openManageSubscription(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(SupportLinks.MANAGE_SUBSCRIPTION_URL))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        // 開けるアプリが無い端末では何もしない。
    }
}
