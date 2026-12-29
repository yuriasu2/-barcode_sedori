package jp.sellira.sellerlens.ui.settings

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosNoteRow
import jp.sellira.sellerlens.ui.ios.IosSection
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.IosToggleRow
import jp.sellira.sellerlens.ui.ios.LocalIosRowPadding
import jp.sellira.sellerlens.ui.ios.IosTopSpacingAfterFooter
import jp.sellira.sellerlens.ui.ios.iosDividerInset
import jp.sellira.sellerlens.ui.links.LinkButtonStyle
import jp.sellira.sellerlens.ui.theme.IosTheme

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

    val colors = IosTheme.colors
    val padding = LocalIosRowPadding.current
    SettingsSubScreen(stringResource(R.string.link_settings_title), onBack, modifier) {
        IosSection(
            header = stringResource(R.string.link_settings_header),
            footer = stringResource(R.string.link_settings_footer, selected.size),
            topSpacing = 0.dp,
            footerPhraseBreak = true,
        ) {
            LinkButtonKind.entries.forEach { kind ->
                val isSelected = kind in selected
                val enabled = selection.isEnabled(kind)
                Row(
                    modifier = Modifier
                        // 下の線は名前の左端から。
                        .iosDividerInset(padding + 32.dp)
                        .fillMaxWidth()
                        .clickable(enabled = enabled, role = Role.Button) {
                            selection.toggle(kind)?.let(settings::setLinkButtons)
                            selected = selection.selected
                            savedWires = selected.joinToString(",") { it.wire }
                        }
                        .heightIn(min = 53.9.dp)
                        // 選べない行は全体を薄くする。
                        .alpha(if (enabled) 1f else 0.5f)
                        .padding(horizontal = padding, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Swatch(kind)
                    Spacer(Modifier.width(8.dp))
                    IosText(kind.displayName, style = IosTheme.type.body, color = colors.label, modifier = Modifier.weight(1f))
                    if (isSelected) {
                        Spacer(Modifier.width(8.dp))
                        Icon(IosIcons.Checkmark, contentDescription = stringResource(R.string.link_settings_selected), tint = colors.tint)
                    }
                }
            }
        }
        IosSection(topSpacing = IosTopSpacingAfterFooter) {
            IosToggleRow(
                stringResource(R.string.link_settings_model_number),
                byModelNumber,
                { settings.setLinkSearchByModelNumber(it) },
            )
            IosNoteRow(stringResource(R.string.link_settings_model_number_note), extraEnd = 26.dp)
        }
    }
}

/** 結果カードのボタンの縮小見本(24dp、角丸6、地色のベタ塗り)。文字は字面が枠の中央に来るように置く。 */
@Composable
private fun Swatch(kind: LinkButtonKind) {
    val foreground = LinkButtonStyle.foreground(kind)
    val context = LocalContext.current
    val density = LocalDensity.current
    val label = kind.label
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(LinkButtonStyle.background(kind))
            // 読み上げは今までどおり、ボタンの短い文字を読む。
            .semantics { text = AnnotatedString(label) },
        contentAlignment = Alignment.Center,
    ) {
        if (kind == LinkButtonKind.PURCHASE) {
            Icon(IosIcons.CartBadgePlus, contentDescription = null, tint = foreground, modifier = Modifier.size(20.dp))
        } else {
            val paint = remember(kind, density) {
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    val base = if (label.all { it.code < 128 }) 13f else 11f
                    val scale = if (kind == LinkButtonKind.AMAZON || kind == LinkButtonKind.MERCARI) 1.3f else 1f
                    textSize = with(density) { (base * scale).sp.toPx() }
                    textAlign = Paint.Align.CENTER
                    typeface = when (kind) {
                        LinkButtonKind.YAHOO_SHOPPING -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
                        else -> ResourcesCompat.getFont(context, R.font.inter_bold)
                    }
                }
            }
            val argb = foreground.toArgb()
            Canvas(Modifier.size(24.dp)) {
                val bounds = Rect()
                paint.getTextBounds(label, 0, label.length, bounds)
                paint.color = argb
                drawContext.canvas.nativeCanvas.drawText(label, size.width / 2, size.height / 2 - bounds.exactCenterY(), paint)
            }
        }
    }
}
