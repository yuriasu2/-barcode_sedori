package jp.sellira.sellerlens.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import jp.sellira.sellerlens.billing.BillingMessages
import jp.sellira.sellerlens.ui.theme.AlertGreen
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

    SectionTitle(stringResource(R.string.settings_section_plan))
    SettingsRow(stringResource(R.string.settings_plan_current)) {
        if (isPro) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = AlertGreen, modifier = Modifier.size(18.dp))
                Text(
                    stringResource(R.string.settings_plan_pro),
                    style = MaterialTheme.typography.bodyLarge,
                    color = AlertGreen,
                    fontWeight = FontWeight.Bold,
                )
            }
        } else {
            Text(
                stringResource(R.string.settings_plan_free),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (isPro && viaCode) PlanNote(stringResource(R.string.settings_plan_via_code))
    if (!isPro) {
        SettingsRow(
            stringResource(R.string.settings_plan_upgrade),
            onClick = { container.paywall.show(AnalyticsEvent.PaywallTrigger.SETTINGS_UPGRADE_BUTTON) },
            color = MaterialTheme.colorScheme.primary,
        ) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (ui.isPurchaseSyncPending) PlanNote(BillingMessages.PENDING_NOTE)
    SettingsRow(
        title = stringResource(if (ui.restoreInProgress) R.string.settings_plan_restoring else R.string.settings_plan_restore),
        onClick = if (ui.restoreInProgress) null else ({ container.appScope.launch { container.purchases.restore() } }),
    ) {
        if (ui.restoreInProgress) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
    }
    ui.restoreStatusMessage?.let { PlanNote(it) }
    ui.lastActionErrorMessage?.let { PlanNote(it, color = MaterialTheme.colorScheme.error) }
    if (!isPro) {
        SettingsRow(
            stringResource(R.string.settings_plan_code),
            onClick = { showsCodeDialog = true },
        ) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (isPro && !viaCode) {
        SettingsRow(
            stringResource(R.string.settings_plan_manage),
            onClick = { openManageSubscription(context) },
        ) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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

@Composable
private fun PlanNote(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        modifier = Modifier.padding(bottom = 4.dp),
    )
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
