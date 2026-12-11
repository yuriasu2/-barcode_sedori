package jp.sellira.sellerlens.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import jp.sellira.sellerlens.store.ScanHistoryStore
import jp.sellira.sellerlens.ui.ads.AdSlotView
import jp.sellira.sellerlens.ui.common.openInBrowser
import java.text.NumberFormat
import java.util.Locale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.BuildConfig
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import jp.sellira.sellerlens.store.SettingsStore

@Composable
fun SettingsTab(container: AppContainer, modifier: Modifier = Modifier) {
    val viewModel: SettingsViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SettingsViewModel(
                    container.settings, container.apiClient, container.history,
                    container.graphArchive, container.graphs, container.quota,
                    BuildConfig.DEBUG_ADMIN_TOKEN, BuildConfig.DEBUG,
                ) as T
        },
    )
    var route by rememberSaveable { mutableStateOf<SettingsRoute?>(null) }
    // 一覧のスクロール位置は、下位の画面との切り替えの外で持つ(戻ったとき元の位置に戻す)。
    val listScroll = rememberScrollState()
    // 下位の画面は設定タブの中で切り替える。戻る操作で1段ずつ閉じる。
    BackHandler(enabled = route != null) { route = null }
    // Pro でなくなったら(購入状態の更新など)Pro 限定の画面(Keepa連携・アラート設定・出品の設定)は閉じる。
    val isPro by container.entitlements.isPro.collectAsStateWithLifecycle()
    LaunchedEffect(isPro) {
        if (!isPro && route?.requiresPro == true) route = null
    }
    when (route) {
        SettingsRoute.LINK_BUTTONS ->
            LinkButtonSettingsScreen(container.settings, onBack = { route = null }, modifier = modifier)
        SettingsRoute.KEEPA_LINK ->
            KeepaLinkScreen(container, onBack = { route = null }, modifier = modifier)
        SettingsRoute.PROFIT_ALERT ->
            ProfitAlertSettingsScreen(container.settings, onBack = { route = null }, modifier = modifier)
        SettingsRoute.LISTING_TEMPLATES ->
            ListingTemplateSettingsScreen(container.listingSettings, onBack = { route = null }, modifier = modifier)
        SettingsRoute.SKU_FORMAT ->
            SkuFormatSettingsScreen(container.listingSettings, onBack = { route = null }, modifier = modifier)
        SettingsRoute.SHIPPING_PRESETS ->
            ShippingPresetSettingsScreen(container.listingSettings, onBack = { route = null }, modifier = modifier)
        SettingsRoute.SUPPLIERS ->
            SupplierSettingsScreen(container.listingSettings, onBack = { route = null }, modifier = modifier)
        null -> SettingsContent(viewModel, container, listScroll, onOpen = { route = it }, modifier = modifier)
    }
}

/** 設定タブの下位の画面。null が設定の一覧。 */
enum class SettingsRoute {
    LINK_BUTTONS, KEEPA_LINK, PROFIT_ALERT, LISTING_TEMPLATES, SKU_FORMAT, SHIPPING_PRESETS, SUPPLIERS;

    /** Pro でなくなったら閉じる画面か。 */
    val requiresPro: Boolean get() = this != LINK_BUTTONS
}

@Composable
private fun SettingsContent(
    viewModel: SettingsViewModel,
    container: AppContainer,
    scrollState: androidx.compose.foundation.ScrollState,
    onOpen: (SettingsRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics by container.settings.scanSuccessHapticsEnabled.collectAsStateWithLifecycle()
    val isPro by container.entitlements.isPro.collectAsStateWithLifecycle()
    var showsClearConfirm by rememberSaveable { mutableStateOf(false) }

    // 広告枠(settings_bottom)はいちばん上、スクロールの外に置く。
    Column(modifier = modifier.fillMaxSize()) {
        AdSlotView(slotId = "settings_bottom", container = container, fixedHeight = 50.dp)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .imePadding()
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 24.dp, bottom = 16.dp),
            )

            PlanSection(container)
            Spacer(Modifier.height(24.dp))

            // コンパイル時定数で囲み、リリースでは ServerSection を R8 が取り除けるようにする。
            if (BuildConfig.DEBUG) {
                ServerSection(viewModel)
                FilledTonalButton(
                    onClick = viewModel::seedDummyHistory,
                    modifier = Modifier.padding(top = 12.dp),
                ) {
                    Text(stringResource(R.string.settings_seed_dummy, NumberFormat.getIntegerInstance(Locale.JAPAN).format(SettingsViewModel.DUMMY_COUNT)))
                }
                Spacer(Modifier.height(24.dp))
                DebugToolsSection(viewModel, container)
                Spacer(Modifier.height(24.dp))
            }

            SectionTitle(stringResource(R.string.settings_section_link))
            SettingsRow(stringResource(R.string.settings_amazon_link), onClick = { container.navigation.setOpensAmazonLink(true) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (isPro) {
                SettingsRow(stringResource(R.string.settings_keepa_link), onClick = { onOpen(SettingsRoute.KEEPA_LINK) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LockedSettingsRow(
                    stringResource(R.string.settings_keepa_link_locked),
                    onClick = { container.paywall.show(AnalyticsEvent.PaywallTrigger.KEEPA_LINK_LOCK) },
                )
            }
            Spacer(Modifier.height(24.dp))

            SectionTitle(stringResource(R.string.settings_section_search))
            SettingsRow(stringResource(R.string.settings_link_buttons), onClick = { onOpen(SettingsRoute.LINK_BUTTONS) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (isPro) {
                SettingsRow(stringResource(R.string.settings_profit_alert), onClick = { onOpen(SettingsRoute.PROFIT_ALERT) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LockedSettingsRow(
                    stringResource(R.string.settings_profit_alert_locked),
                    onClick = { container.paywall.show(AnalyticsEvent.PaywallTrigger.PROFIT_ALERT_LOCK) },
                )
            }
            SettingsSwitchRow(
                title = stringResource(R.string.settings_haptics),
                checked = haptics,
                onCheckedChange = { container.settings.setScanSuccessHapticsEnabled(it) },
            )
            SettingsRow(
                stringResource(R.string.settings_clear_history),
                onClick = { showsClearConfirm = true },
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                text = stringResource(R.string.settings_history_limit_note, ScanHistoryStore.MAX_ITEMS.toString()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(24.dp))

            ListingSection(container, isPro, onOpen)
            Spacer(Modifier.height(24.dp))

            SectionTitle(stringResource(R.string.settings_section_support))
            SettingsRow(stringResource(R.string.settings_news), onClick = { openInBrowser(context, SupportLinks.NEWS_URL) })
            SettingsRow(stringResource(R.string.settings_review), onClick = { openStorePage(context) })
            SettingsRow(
                stringResource(R.string.settings_contact),
                onClick = {
                    openInBrowser(
                        context,
                        SupportLinks.contactUrl(
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE.toString(),
                            "Android " + Build.VERSION.RELEASE,
                            Build.MODEL,
                            isPro,
                            container.settings.isSpApiLinkUsable,
                        ),
                    )
                },
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showsClearConfirm) {
        AlertDialog(
            onDismissRequest = { showsClearConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_history_title)) },
            text = { Text(stringResource(R.string.settings_clear_history_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showsClearConfirm = false
                    viewModel.clearHistory()
                }) { Text(stringResource(R.string.settings_clear_history_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showsClearConfirm = false }) { Text(stringResource(R.string.settings_cancel)) }
            },
        )
    }
}

@Composable
internal fun SettingsRow(
    title: String,
    onClick: (() -> Unit)? = null,
    color: Color = MaterialTheme.colorScheme.onSurface,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = color, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** Pro 限定の行。鍵のアイコン + 文言 + 右向きの矢印。行全体が押せる。 */
@Composable
internal fun LockedSettingsRow(title: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 行全体をスイッチとして扱う(TalkBack がスイッチの状態を読む)。 */
@Composable
internal fun SettingsSwitchRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(bottom = 8.dp),
    )
}

/** 設定の下位画面の見出し(戻るボタン + タイトル)。戻る前にフォーカスを外し、入力中の値を確定させる。 */
@Composable
internal fun SettingsScreenHeader(title: String, onBack: () -> Unit) {
    val focus = LocalFocusManager.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = {
            focus.clearFocus()
            onBack()
        }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.products_back))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).padding(end = 48.dp),
            textAlign = TextAlign.Center,
        )
    }
}

/** 「出品」節。Pro は 6 行、無料は鍵つきの 1 行(押すとペイウォール)。 */
@Composable
private fun ListingSection(container: AppContainer, isPro: Boolean, onOpen: (SettingsRoute) -> Unit) {
    val store = container.listingSettings
    SectionTitle(stringResource(R.string.settings_section_listing))
    if (!isPro) {
        LockedSettingsRow(
            stringResource(R.string.settings_listing_locked),
            onClick = { container.paywall.show(AnalyticsEvent.PaywallTrigger.LISTING_LOCK) },
        )
        return
    }
    val useFba by store.useFbaDefault.collectAsStateWithLifecycle()
    val subtract by store.subtractShippingFromLowest.collectAsStateWithLifecycle()
    @Composable
    fun Arrow() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsRow(stringResource(R.string.settings_listing_templates), onClick = { onOpen(SettingsRoute.LISTING_TEMPLATES) }) { Arrow() }
    SettingsRow(stringResource(R.string.settings_listing_sku_format), onClick = { onOpen(SettingsRoute.SKU_FORMAT) }) { Arrow() }
    SettingsSwitchRow(stringResource(R.string.settings_listing_use_fba), useFba, { store.setUseFbaDefault(it) })
    SettingsSwitchRow(stringResource(R.string.settings_listing_subtract_shipping), subtract, { store.setSubtractShippingFromLowest(it) })
    Text(
        text = stringResource(R.string.settings_listing_subtract_shipping_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
    SettingsRow(stringResource(R.string.settings_listing_shipping), onClick = { onOpen(SettingsRoute.SHIPPING_PRESETS) }) { Arrow() }
    SettingsRow(stringResource(R.string.settings_listing_suppliers), onClick = { onOpen(SettingsRoute.SUPPLIERS) }) { Arrow() }
}

/** デバッグビルドだけ表示する。リリースビルドでは呼ばれない(iOS の `#if DEBUG` に当たる)。 */
@Composable
private fun ServerSection(viewModel: SettingsViewModel) {
    val url by viewModel.serverURLString.collectAsStateWithLifecycle()
    val state by viewModel.connectionState.collectAsStateWithLifecycle()
    val message by viewModel.connectionMessage.collectAsStateWithLifecycle()
    val testing = state == SettingsViewModel.ConnectionState.Testing

    SectionTitle(stringResource(R.string.settings_section_server))
    OutlinedTextField(
        value = url,
        onValueChange = viewModel::setServerURLString,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.settings_server_url_label)) },
        placeholder = { Text(SettingsStore.DEFAULT_SERVER_URL) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
        ),
    )
    Row(
        modifier = Modifier.padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(onClick = viewModel::testConnection, enabled = !testing) {
            Text(stringResource(R.string.settings_connection_test))
        }
        if (testing) {
            Spacer(Modifier.width(12.dp))
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
    message?.let { text ->
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (state is SettingsViewModel.ConnectionState.Failure) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.primary
            },
            modifier = Modifier
                .padding(top = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    Text(
        text = stringResource(R.string.settings_server_footnote, SettingsStore.DEFAULT_SERVER_URL),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp),
    )
}

/** デバッグビルドだけ表示する。Pro の強制と無料枠のリセット(iOS の「開発者向け」に当たる)。 */
@Composable
private fun DebugToolsSection(viewModel: SettingsViewModel, container: AppContainer) {
    val forcePro by container.entitlements.debugForcePro.collectAsStateWithLifecycle()
    val resultText by viewModel.quotaResetResultText.collectAsStateWithLifecycle()
    val resetting by viewModel.isResettingQuota.collectAsStateWithLifecycle()
    val canReset = viewModel.canResetQuota

    SectionTitle(stringResource(R.string.settings_section_debug))
    SettingsSwitchRow(
        title = stringResource(R.string.settings_debug_force_pro),
        checked = forcePro,
        onCheckedChange = { container.entitlements.setDebugForcePro(it) },
    )
    Text(
        text = stringResource(R.string.settings_debug_force_pro_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
    SettingsRow(
        stringResource(R.string.settings_debug_reset_quota),
        onClick = if (canReset && !resetting) viewModel::resetQuota else null,
        color = MaterialTheme.colorScheme.error.copy(alpha = if (canReset && !resetting) 1f else 0.38f),
    )
    if (!canReset) {
        Text(
            text = stringResource(R.string.settings_debug_reset_quota_disabled_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    resultText?.let { text ->
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * Play ストアの掲載ページを開く(アプリ内レビューのダイアログではない)。Play ストアのアプリで開けなければ
 * 既定のブラウザなどで開き直し、それも開けなければ何もしない。
 */
private fun openStorePage(context: Context) {
    val base = Intent(Intent.ACTION_VIEW, Uri.parse(SupportLinks.STORE_PAGE_URL))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(Intent(base).setPackage("com.android.vending"))
    } catch (_: ActivityNotFoundException) {
        try {
            context.startActivity(Intent(base).setPackage(null))
        } catch (_: Exception) {
            // 開けるアプリが無い端末では何もしない。
        }
    } catch (_: Exception) {
        // 開けない場合は何もしない。
    }
}
