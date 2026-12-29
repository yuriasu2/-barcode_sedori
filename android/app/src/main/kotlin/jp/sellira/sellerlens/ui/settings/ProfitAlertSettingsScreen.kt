package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ProfitAlertInput
import jp.sellira.sellerlens.models.ProfitAlertSettings
import jp.sellira.sellerlens.models.ProfitAlertTarget
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.ui.common.GroupedNumberTransformation
import jp.sellira.sellerlens.ui.ios.IosHeaderSpacingAfterFooter
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosMenu
import jp.sellira.sellerlens.ui.ios.IosMenuItem
import jp.sellira.sellerlens.ui.ios.IosRow
import jp.sellira.sellerlens.ui.ios.IosSection
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.IosTextFieldRow
import jp.sellira.sellerlens.ui.ios.IosToggleRow
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * 利益アラートの設定。設定タブの中の下位画面(iOS 版 ProfitAlertSettingsView)。
 * 「アラートを有効にする」が切のときは、ほかの行を無効の見た目にする(隠さない。値は残す)。
 */
@Composable
fun ProfitAlertSettingsScreen(settings: SettingsStore, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val alert by settings.profitAlert.collectAsStateWithLifecycle()
    val on = alert.enabled
    fun update(transform: (ProfitAlertSettings) -> ProfitAlertSettings) = settings.updateProfitAlert(transform)

    SettingsSubScreen(stringResource(R.string.profit_alert_title), onBack, modifier) {
        IosSection {
            AlertToggle(R.string.profit_alert_enable, alert.enabled, true) { v -> update { it.copy(enabled = v) } }
            AlertToggle(R.string.profit_alert_haptics, alert.hapticsEnabled, on) { v -> update { it.copy(hapticsEnabled = v) } }
        }
        IosSection(header = stringResource(R.string.profit_alert_section_rank)) {
            AlertToggle(R.string.profit_alert_rank_enable, alert.rankEnabled, on) { v -> update { it.copy(rankEnabled = v) } }
            NumberRow(R.string.profit_alert_rank_label, R.string.profit_alert_rank_suffix, alert.rankThreshold, on) { v -> update { it.copy(rankThreshold = v) } }
        }
        IosSection(header = stringResource(R.string.profit_alert_section_margin)) {
            AlertToggle(R.string.profit_alert_margin_enable, alert.marginEnabled, on) { v -> update { it.copy(marginEnabled = v) } }
            NumberRow(R.string.profit_alert_cost_label, null, alert.purchaseCost, on) { v -> update { it.copy(purchaseCost = v) } }
            NumberRow(R.string.profit_alert_margin_label, R.string.profit_alert_margin_suffix, alert.marginThreshold, on) { v -> update { it.copy(marginThreshold = v) } }
        }
        IosSection(
            header = stringResource(R.string.profit_alert_section_sellers),
            footer = stringResource(R.string.profit_alert_sellers_note),
            footerPhraseBreak = true,
        ) {
            AlertToggle(R.string.profit_alert_sellers_enable, alert.sellerCountEnabled, on) { v -> update { it.copy(sellerCountEnabled = v) } }
            NumberRow(R.string.profit_alert_sellers_new, R.string.profit_alert_sellers_suffix, alert.sellerCountNewThreshold, on) { v -> update { it.copy(sellerCountNewThreshold = v) } }
            NumberRow(R.string.profit_alert_sellers_used, R.string.profit_alert_sellers_suffix, alert.sellerCountUsedThreshold, on) { v -> update { it.copy(sellerCountUsedThreshold = v) } }
        }
        IosSection(
            header = stringResource(R.string.profit_alert_section_target), topSpacing = IosHeaderSpacingAfterFooter,
            footer = stringResource(R.string.profit_alert_target_note),
            footerPhraseBreak = true,
        ) {
            TargetRow(alert.targetCondition, on) { target -> update { it.copy(targetCondition = target) } }
        }
        IosSection(header = stringResource(R.string.profit_alert_section_premium), topSpacing = IosHeaderSpacingAfterFooter) {
            AlertToggle(R.string.profit_alert_list_price_enable, alert.listPriceEnabled, on) { v -> update { it.copy(listPriceEnabled = v) } }
        }
    }
}

/** 使えないときも、iOS と同じく文字は薄くしない(スイッチだけ薄くなる)。 */
@Composable
private fun AlertToggle(label: Int, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    IosToggleRow(stringResource(label), checked, onChange, enabled = enabled, dimsLabelWhenDisabled = false)
}

/** 対象コンディション(iOS の Picker と同じく、今の値と上下の山形。押すとメニュー)。 */
@Composable
private fun TargetRow(selected: ProfitAlertTarget, enabled: Boolean, onSelect: (ProfitAlertTarget) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val options = listOf(
        ProfitAlertTarget.NEW to R.string.profit_alert_target_new,
        ProfitAlertTarget.USED to R.string.profit_alert_target_used,
        ProfitAlertTarget.BOTH to R.string.profit_alert_target_both,
    )
    val colors = IosTheme.colors
    val valueColor = if (enabled) colors.secondaryLabel else colors.tertiaryLabel
    IosRow(
        label = stringResource(R.string.profit_alert_section_target),
        enabled = enabled,
        dimsWhenDisabled = false,
        onClick = { open = true },
        trailing = {
            IosText(stringResource(options.first { it.first == selected }.second), style = IosTheme.type.body, color = valueColor)
            Icon(IosIcons.ChevronUpDown, contentDescription = null, tint = valueColor)
            IosMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { (target, label) ->
                    IosMenuItem(
                        stringResource(label),
                        onClick = {
                            open = false
                            onSelect(target)
                        },
                        selected = target == selected,
                    )
                }
            }
        },
    )
}

/**
 * ラベル + 数値の入力欄(右寄せ、3桁区切り) + 単位。入力のたびに数字だけ・9桁までに整え、
 * フォーカスが外れたとき、キーボードの「完了」、画面を離れるときに確定して保存する(空なら直前の値のまま)。
 */
@Composable
private fun NumberRow(label: Int, suffix: Int?, value: Int, enabled: Boolean, onCommit: (Int) -> Unit) {
    var text by rememberSaveable(value) { mutableStateOf(value.toString()) }
    var hadFocus by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val currentText by rememberUpdatedState(text)
    val currentValue by rememberUpdatedState(value)
    val currentCommit by rememberUpdatedState(onCommit)

    fun commit() {
        val committed = ProfitAlertInput.commit(currentText, currentValue)
        text = committed.toString()
        if (committed != currentValue) currentCommit(committed)
    }
    // 入力中に画面を離れても確定する。
    DisposableEffect(Unit) { onDispose { if (hadFocus) commit() } }

    IosTextFieldRow(
        value = text,
        onValueChange = { text = ProfitAlertInput.sanitize(it) },
        label = stringResource(label),
        suffix = suffix?.let { stringResource(it) },
        enabled = enabled,
        visualTransformation = GroupedNumberTransformation,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        fieldModifier = Modifier.onFocusChanged {
            if (it.isFocused) {
                hadFocus = true
            } else if (hadFocus) {
                hadFocus = false
                commit()
            }
        },
    )
}
