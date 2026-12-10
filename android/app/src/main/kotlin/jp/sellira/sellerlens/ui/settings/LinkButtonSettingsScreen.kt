package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.ui.links.LinkButtonStyle

/** リンクボタン設定。設定タブの中の下位画面(iOS 版 LinkButtonSettingsView)。 */
@Composable
fun LinkButtonSettingsScreen(settings: SettingsStore, onBack: () -> Unit, modifier: Modifier = Modifier) {
    // 編集中の選択は画面の中だけに持ち、ちょうど4つになった瞬間だけ保存する。
    // 画面の回転で作り直されても編集中の選択が残るよう、選択の並びは wire 名のカンマ区切りで rememberSaveable に持つ。
    var savedWires by rememberSaveable { mutableStateOf(settings.linkButtons.value.joinToString(",") { it.wire }) }
    val selection = remember {
        LinkButtonSelection(savedWires.split(",").mapNotNull { w -> LinkButtonKind.entries.firstOrNull { it.wire == w } })
    }
    var selected by remember { mutableStateOf(selection.selected) }
    val byModelNumber by settings.linkSearchByModelNumber.collectAsStateWithLifecycle()

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.products_back))
            }
            Text(
                text = stringResource(R.string.link_settings_title),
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
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.link_settings_header),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            LinkButtonKind.entries.forEach { kind ->
                val isSelected = kind in selected
                val enabled = selection.isEnabled(kind)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(enabled = enabled) {
                            selection.toggle(kind)?.let(settings::setLinkButtons)
                            selected = selection.selected
                            savedWires = selected.joinToString(",") { it.wire }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Swatch(kind)
                    Text(
                        text = kind.displayName,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                        modifier = Modifier.weight(1f),
                    )
                    if (isSelected) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = stringResource(R.string.link_settings_selected),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Text(
                text = stringResource(R.string.link_settings_footer, selected.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = byModelNumber,
                        role = Role.Switch,
                        onValueChange = { settings.setLinkSearchByModelNumber(it) },
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.link_settings_model_number),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = byModelNumber, onCheckedChange = null)
            }
            Text(
                text = stringResource(R.string.link_settings_model_number_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
            )
        }
    }
}

/** 結果カードのボタンの縮小見本(24dp、角丸6、地色のベタ塗り)。 */
@Composable
private fun Swatch(kind: LinkButtonKind) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(LinkButtonStyle.background(kind)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = kind.label,
            color = LinkButtonStyle.foreground(kind),
            fontSize = (LinkButtonStyle.fontSizeSp(kind) * SWATCH_SCALE).sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** 結果カードのボタンより小さく描くための倍率(24dp の枠に収める)。 */
private const val SWATCH_SCALE = 0.65f
