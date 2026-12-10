package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ProfitAlertInput
import jp.sellira.sellerlens.models.ProfitAlertSettings
import jp.sellira.sellerlens.models.ProfitAlertTarget
import jp.sellira.sellerlens.store.SettingsStore

/**
 * 利益アラートの設定。設定タブの中の下位画面(iOS 版 ProfitAlertSettingsView)。
 * 「アラートを有効にする」が切のときは、ほかの行を無効の見た目にする(隠さない。値は残す)。
 */
@Composable
fun ProfitAlertSettingsScreen(settings: SettingsStore, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val alert by settings.profitAlert.collectAsStateWithLifecycle()
    val on = alert.enabled
    fun update(transform: (ProfitAlertSettings) -> ProfitAlertSettings) = settings.updateProfitAlert(transform)
    val focus = LocalFocusManager.current

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 戻る前にフォーカスを外し、入力中の値を確定させる。
            IconButton(onClick = {
                focus.clearFocus()
                onBack()
            }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.products_back))
            }
            Text(
                text = stringResource(R.string.profit_alert_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(end = 48.dp),
                textAlign = TextAlign.Center,
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            SettingsSwitchRow(stringResource(R.string.profit_alert_enable), alert.enabled, { v -> update { it.copy(enabled = v) } })
            SettingsSwitchRow(stringResource(R.string.profit_alert_haptics), alert.hapticsEnabled, { v -> update { it.copy(hapticsEnabled = v) } }, enabled = on)

            Section(R.string.profit_alert_section_rank)
            SettingsSwitchRow(stringResource(R.string.profit_alert_rank_enable), alert.rankEnabled, { v -> update { it.copy(rankEnabled = v) } }, enabled = on)
            NumberRow(R.string.profit_alert_rank_label, R.string.profit_alert_rank_suffix, alert.rankThreshold, on) { v -> update { it.copy(rankThreshold = v) } }

            Section(R.string.profit_alert_section_margin)
            SettingsSwitchRow(stringResource(R.string.profit_alert_margin_enable), alert.marginEnabled, { v -> update { it.copy(marginEnabled = v) } }, enabled = on)
            NumberRow(R.string.profit_alert_cost_label, null, alert.purchaseCost, on) { v -> update { it.copy(purchaseCost = v) } }
            NumberRow(R.string.profit_alert_margin_label, R.string.profit_alert_margin_suffix, alert.marginThreshold, on) { v -> update { it.copy(marginThreshold = v) } }

            Section(R.string.profit_alert_section_sellers)
            SettingsSwitchRow(stringResource(R.string.profit_alert_sellers_enable), alert.sellerCountEnabled, { v -> update { it.copy(sellerCountEnabled = v) } }, enabled = on)
            NumberRow(R.string.profit_alert_sellers_new, R.string.profit_alert_sellers_suffix, alert.sellerCountNewThreshold, on) { v -> update { it.copy(sellerCountNewThreshold = v) } }
            NumberRow(R.string.profit_alert_sellers_used, R.string.profit_alert_sellers_suffix, alert.sellerCountUsedThreshold, on) { v -> update { it.copy(sellerCountUsedThreshold = v) } }
            Note(R.string.profit_alert_sellers_note)

            Section(R.string.profit_alert_section_target)
            listOf(
                ProfitAlertTarget.NEW to R.string.profit_alert_target_new,
                ProfitAlertTarget.USED to R.string.profit_alert_target_used,
                ProfitAlertTarget.BOTH to R.string.profit_alert_target_both,
            ).forEach { (target, label) ->
                TargetRow(stringResource(label), alert.targetCondition == target, on) { update { it.copy(targetCondition = target) } }
            }
            Note(R.string.profit_alert_target_note)

            Section(R.string.profit_alert_section_premium)
            SettingsSwitchRow(stringResource(R.string.profit_alert_list_price_enable), alert.listPriceEnabled, { v -> update { it.copy(listPriceEnabled = v) } }, enabled = on)
        }
    }
}

@Composable
private fun Section(title: Int) {
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 24.dp, bottom = 4.dp),
    )
}

@Composable
private fun Note(text: Int) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun TargetRow(label: String, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
        )
    }
}

/**
 * ラベル + 数値の入力欄 + 単位。入力のたびに数字だけ・9桁までに整え、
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

    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = text,
            onValueChange = { text = ProfitAlertInput.sanitize(it) },
            enabled = enabled,
            singleLine = true,
            textStyle = TextStyle.Default.merge(MaterialTheme.typography.bodyLarge).copy(textAlign = TextAlign.End),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier
                .width(120.dp)
                .onFocusChanged {
                    if (it.isFocused) {
                        hadFocus = true
                    } else if (hadFocus) {
                        hadFocus = false
                        commit()
                    }
                },
        )
        // 単位の無い行も単位と同じ幅の空きを取り、入力欄の左端・右端をほかの行とそろえる(3文字の全角の単位はどれも同じ幅)。
        // 空きは見えず、読み上げにも出さない。
        Text(
            stringResource(suffix ?: R.string.profit_alert_margin_suffix),
            style = MaterialTheme.typography.bodyMedium,
            color = if (suffix != null) {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.38f)
            } else {
                Color.Transparent
            },
            modifier = if (suffix != null) Modifier else Modifier.clearAndSetSemantics { },
        )
    }
}
