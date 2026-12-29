package jp.sellira.sellerlens.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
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
import jp.sellira.sellerlens.store.ScanHistoryStore
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.ui.ads.AdSlotView
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.ios.IosAlert
import jp.sellira.sellerlens.ui.ios.IosAlertButton
import jp.sellira.sellerlens.ui.ios.IosAlertRole
import jp.sellira.sellerlens.ui.ios.IosButtonRow
import jp.sellira.sellerlens.ui.ios.IosGroupedList
import jp.sellira.sellerlens.ui.ios.IosNavRow
import jp.sellira.sellerlens.ui.ios.IosNoteRow
import jp.sellira.sellerlens.ui.ios.IosRow
import jp.sellira.sellerlens.ui.ios.IosSection
import jp.sellira.sellerlens.ui.ios.IosSpinner
import jp.sellira.sellerlens.ui.ios.IosTextFieldRow
import jp.sellira.sellerlens.ui.ios.IosToggleRow
import jp.sellira.sellerlens.ui.link.AmazonLinkSubScreen
import jp.sellira.sellerlens.ui.theme.IosTheme
import java.text.NumberFormat
import java.util.Locale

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
    BackHandler(enabled = route != null) {
        if (route == SettingsRoute.AMAZON_LINK) container.amazonLink.cancel()
        route = null
    }
    // Pro でなくなったら(購入状態の更新など)Pro 限定の画面(Keepa連携・アラート設定・出品の設定)は閉じる。
    val isPro by container.entitlements.isPro.collectAsStateWithLifecycle()
    LaunchedEffect(isPro) {
        if (!isPro && route?.requiresPro == true) route = null
    }
    when (route) {
        SettingsRoute.AMAZON_LINK ->
            AmazonLinkSubScreen(
                container,
                onBack = {
                    // シートを閉じるときと同じく、進行中の連携は取り消す。
                    container.amazonLink.cancel()
                    route = null
                },
                modifier = modifier,
            )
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
    LINK_BUTTONS, KEEPA_LINK, PROFIT_ALERT, LISTING_TEMPLATES, SKU_FORMAT, SHIPPING_PRESETS, SUPPLIERS, AMAZON_LINK;

    /** Pro でなくなったら閉じる画面か。 */
    val requiresPro: Boolean get() = this != LINK_BUTTONS && this != AMAZON_LINK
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
        IosGroupedList(modifier = Modifier.weight(1f), scrollState = scrollState) {
            PlanSection(container)

            IosSection(header = stringResource(R.string.settings_section_link)) {
                IosNavRow(stringResource(R.string.settings_amazon_link), onClick = { onOpen(SettingsRoute.AMAZON_LINK) })
                if (isPro) {
                    IosNavRow(stringResource(R.string.settings_keepa_link), onClick = { onOpen(SettingsRoute.KEEPA_LINK) })
                } else {
                    LockedSettingsRow(
                        stringResource(R.string.settings_keepa_link_locked),
                        onClick = { container.paywall.show(AnalyticsEvent.PaywallTrigger.KEEPA_LINK_LOCK) },
                    )
                }
            }

            IosSection(header = stringResource(R.string.settings_section_search)) {
                IosNavRow(stringResource(R.string.settings_link_buttons), onClick = { onOpen(SettingsRoute.LINK_BUTTONS) })
                if (isPro) {
                    IosNavRow(stringResource(R.string.settings_profit_alert), onClick = { onOpen(SettingsRoute.PROFIT_ALERT) })
                } else {
                    LockedSettingsRow(
                        stringResource(R.string.settings_profit_alert_locked),
                        onClick = { container.paywall.show(AnalyticsEvent.PaywallTrigger.PROFIT_ALERT_LOCK) },
                    )
                }
                IosToggleRow(
                    stringResource(R.string.settings_haptics),
                    haptics,
                    { container.settings.setScanSuccessHapticsEnabled(it) },
                )
                IosButtonRow(
                    stringResource(R.string.settings_clear_history),
                    onClick = { showsClearConfirm = true },
                    color = IosTheme.colors.red,
                )
                IosNoteRow(stringResource(R.string.settings_history_limit_note, NumberFormat.getIntegerInstance(Locale.JAPAN).format(ScanHistoryStore.MAX_ITEMS)))
            }

            ListingSection(container, isPro, onOpen)

            IosSection(header = stringResource(R.string.settings_section_support)) {
                IosButtonRow(stringResource(R.string.settings_news), onClick = { openInBrowser(context, SupportLinks.NEWS_URL) })
                IosButtonRow(stringResource(R.string.settings_review), onClick = { openStorePage(context) })
                IosButtonRow(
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
            }

            // 開発用の区画は iOS と同じく末尾。コンパイル時定数で囲み、リリースでは R8 が取り除けるようにする。
            if (BuildConfig.DEBUG) {
                ServerSection(viewModel)
                DebugToolsSection(viewModel, container)
            }
        }
    }

    if (showsClearConfirm) {
        IosAlert(
            title = stringResource(R.string.settings_clear_history_title),
            message = stringResource(R.string.settings_clear_history_message),
            buttons = listOf(
                IosAlertButton(stringResource(R.string.settings_clear_history_confirm), IosAlertRole.Destructive) {
                    showsClearConfirm = false
                    viewModel.clearHistory()
                },
                IosAlertButton(stringResource(R.string.settings_cancel), IosAlertRole.Cancel) { showsClearConfirm = false },
            ),
            onDismissRequest = { showsClearConfirm = false },
        )
    }
}

/** 「出品」節。Pro は 6 行、無料は鍵つきの 1 行(押すとペイウォール)。 */
@Composable
private fun ListingSection(container: AppContainer, isPro: Boolean, onOpen: (SettingsRoute) -> Unit) {
    val store = container.listingSettings
    IosSection(header = stringResource(R.string.settings_section_listing)) {
        if (!isPro) {
            LockedSettingsRow(
                stringResource(R.string.settings_listing_locked),
                onClick = { container.paywall.show(AnalyticsEvent.PaywallTrigger.LISTING_LOCK) },
            )
        } else {
            val useFba by store.useFbaDefault.collectAsStateWithLifecycle()
            val subtract by store.subtractShippingFromLowest.collectAsStateWithLifecycle()
            IosNavRow(stringResource(R.string.settings_listing_templates), onClick = { onOpen(SettingsRoute.LISTING_TEMPLATES) })
            IosNavRow(stringResource(R.string.settings_listing_sku_format), onClick = { onOpen(SettingsRoute.SKU_FORMAT) })
            IosToggleRow(stringResource(R.string.settings_listing_use_fba), useFba, { store.setUseFbaDefault(it) })
            IosToggleRow(stringResource(R.string.settings_listing_subtract_shipping), subtract, { store.setSubtractShippingFromLowest(it) })
            IosNoteRow(stringResource(R.string.settings_listing_subtract_shipping_note))
            IosNavRow(stringResource(R.string.settings_listing_shipping), onClick = { onOpen(SettingsRoute.SHIPPING_PRESETS) })
            IosNavRow(stringResource(R.string.settings_listing_suppliers), onClick = { onOpen(SettingsRoute.SUPPLIERS) })
        }
    }
}

/** デバッグビルドだけ表示する。リリースビルドでは呼ばれない(iOS の `#if DEBUG` に当たる)。 */
@Composable
private fun ServerSection(viewModel: SettingsViewModel) {
    val url by viewModel.serverURLString.collectAsStateWithLifecycle()
    val state by viewModel.connectionState.collectAsStateWithLifecycle()
    val message by viewModel.connectionMessage.collectAsStateWithLifecycle()
    val testing = state == SettingsViewModel.ConnectionState.Testing
    val colors = IosTheme.colors

    IosSection(header = stringResource(R.string.settings_section_server)) {
        val urlLabel = stringResource(R.string.settings_server_url_label)
        IosTextFieldRow(
            value = url,
            onValueChange = viewModel::setServerURLString,
            placeholder = SettingsStore.DEFAULT_SERVER_URL,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
            fieldModifier = Modifier.semantics { contentDescription = urlLabel },
        )
        IosRow(
            label = stringResource(R.string.settings_connection_test),
            labelColor = colors.tint,
            enabled = !testing,
            onClick = viewModel::testConnection,
            trailing = if (testing) ({ IosSpinner() }) else null,
        )
        message?.let { text ->
            IosNoteRow(
                text,
                color = if (state is SettingsViewModel.ConnectionState.Failure) colors.red else colors.tint,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        IosNoteRow(stringResource(R.string.settings_server_footnote, SettingsStore.DEFAULT_SERVER_URL))
    }
}

/** デバッグビルドだけ表示する。Pro の強制と無料枠のリセット、ダミー履歴(iOS の「開発者向け」に当たる)。 */
@Composable
private fun DebugToolsSection(viewModel: SettingsViewModel, container: AppContainer) {
    val forcePro by container.entitlements.debugForcePro.collectAsStateWithLifecycle()
    val resultText by viewModel.quotaResetResultText.collectAsStateWithLifecycle()
    val resetting by viewModel.isResettingQuota.collectAsStateWithLifecycle()
    val canReset = viewModel.canResetQuota

    IosSection(header = stringResource(R.string.settings_section_debug)) {
        IosToggleRow(
            stringResource(R.string.settings_debug_force_pro),
            forcePro,
            { container.entitlements.setDebugForcePro(it) },
        )
        IosNoteRow(stringResource(R.string.settings_debug_force_pro_note))
        IosButtonRow(
            stringResource(R.string.settings_debug_reset_quota),
            onClick = viewModel::resetQuota,
            color = IosTheme.colors.red,
            enabled = canReset && !resetting,
        )
        if (!canReset) IosNoteRow(stringResource(R.string.settings_debug_reset_quota_disabled_note))
        resultText?.let { IosNoteRow(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        IosButtonRow(
            stringResource(R.string.settings_seed_dummy, NumberFormat.getIntegerInstance(Locale.JAPAN).format(SettingsViewModel.DUMMY_COUNT)),
            onClick = viewModel::seedDummyHistory,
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
