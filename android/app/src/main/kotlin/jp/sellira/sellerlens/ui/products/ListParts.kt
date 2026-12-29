package jp.sellira.sellerlens.ui.products

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.ios.IosDivider
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosSearchField
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.IosTextButton
import jp.sellira.sellerlens.ui.ios.iosAnnotated
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 一覧の行の題は、iOS と同じく文節の切れ目で折り返す(API 33 以降)。 */
internal val RowTitleBreak = LineBreak(LineBreak.Strategy.Simple, LineBreak.Strictness.Strict, LineBreak.WordBreak.Phrase)

/** 素の一覧の区切り線(iOS の Divider。1px)。 */
@Composable
internal fun HairlineDivider(modifier: Modifier = Modifier, startPadding: Dp = 0.dp) {
    val line = with(LocalDensity.current) { 1.toDp() }
    Box(modifier.fillMaxWidth().padding(start = startPadding).height(line).background(IosTheme.colors.plainSeparator))
}

/** 0件の表示(アイコンと1行の文字を中央に)。 */
@Composable
internal fun EmptyState(icon: ImageVector, iconSize: Dp, text: String, modifier: Modifier) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, tint = IosTheme.colors.secondaryLabel, modifier = Modifier.size(iconSize))
            IosText(text, style = IosTheme.type.body, color = IosTheme.colors.secondaryLabel, textAlign = TextAlign.Center)
        }
    }
}

/** 検索欄と右の「選択」(入力中は「キャンセル」)。高さは 8 + 38 + 8。 */
@Composable
internal fun SearchRow(query: String, onQueryChange: (String) -> Unit, showsSelect: Boolean, onSelect: () -> Unit) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IosSearchField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = stringResource(R.string.products_search_placeholder),
            modifier = Modifier.weight(1f),
            fieldModifier = Modifier.onFocusChanged { focused = it.isFocused },
            clearDescription = stringResource(R.string.products_clear_query),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            contentPadding = 10.dp,
            iconSpacing = 6.dp,
        )
        // 入力中は「キャンセル」を出し、「選択」は隠す(右側を1ボタンにする。iOS と同じ)。
        if (focused) {
            IosTextButton(stringResource(R.string.search_cancel), onClick = {
                onQueryChange("")
                focusManager.clearFocus()
            }, modifier = Modifier.heightIn(max = 38.dp))
        } else if (showsSelect) {
            IosTextButton(stringResource(R.string.products_select), onClick = onSelect, modifier = Modifier.heightIn(max = 38.dp))
        }
    }
}

/**
 * 選択モードの上の行。左に戻る「‹」・すべて選択/全解除、右に [actions](削除など)を並べる。
 * [height] は行全体の高さ(iOS の実寸: 履歴 38、仕入れ 44)。
 */
@Composable
internal fun SelectionBar(
    allSelected: Boolean,
    onBack: () -> Unit,
    onToggleAll: () -> Unit,
    height: Dp,
    actions: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarButton(width = 13.dp, height = height, onClick = onBack) {
            Icon(
                IosIcons.ChevronLeft,
                contentDescription = stringResource(R.string.products_back),
                tint = IosTheme.colors.tint,
                modifier = Modifier.size(8.5.dp, 14.5.dp),
            )
        }
        IosTextButton(
            stringResource(if (allSelected) R.string.products_deselect_all else R.string.products_select_all),
            onClick = onToggleAll,
            modifier = Modifier.heightIn(max = height).padding(horizontal = 8.dp),
        )
        // 文字を大きくした小さい画面では右の操作が収まらないので、はみ出す分は横にスクロールして届くようにする。
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

/** 上の行のアイコンのボタン。見た目の幅 [width] の左右に 8 ずつ足して押せる範囲にする(隣との間は 16 になる)。 */
@Composable
internal fun BarButton(width: Dp, height: Dp, onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.size(width + 16.dp, height).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** ロックの印(iOS の LockIconView)。アイコンの右上に重ねる。 */
@Composable
internal fun LockBadge(size: Dp, x: Dp, y: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.lock_icon), contentDescription = null, modifier = modifier.offset(x, y).size(size))
}

internal data class FitItem(val text: String, val icon: ImageVector? = null, val style: TextStyle? = null)

private val ShrinkScales = (0..6).map { 1f - 0.05f * it }
private val IconGap = 3.dp

/** iOS の記号(SF Symbols)が絵の左右に持つ余白。アイコンの前と、アイコンと文字の間に足す。 */
internal val IconBearing = (4f / 3).dp

/**
 * 1行に収まらないとき、行全体の文字とアイコンを同じ割合で 0.7 倍まで縮める(iOS の minimumScaleFactor(0.7) と同じ)。
 * 0.7 倍でも収まらなければ、入りきらない項目を次の行へ送る(数字を「…」で切らない)。
 * 幅は [rememberTextMeasurer] で先に測るので、縮める過程で表示がちらつかない。
 */
@Composable
internal fun FitFlow(items: List<FitItem>, style: TextStyle, color: Color, spacing: Dp, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val maxPx = constraints.maxWidth.toFloat()
        val plan = remember(items, style, maxPx, density) {
            with(density) {
                fun widthOf(item: FitItem, scale: Float): Float {
                    val scaled = (item.style ?: style).scaled(scale)
                    val text = measurer.measure(iosAnnotated(item.text, scaled), scaled, softWrap = false, maxLines = 1).size.width
                    return text + if (item.icon != null) ((item.icon.defaultWidth + IconGap + IconBearing * 2) * scale).toPx() else 0f
                }
                val gap = spacing.toPx()
                val slack = 1.dp.toPx()
                val fitting = ShrinkScales.firstOrNull { scale ->
                    items.sumOf { widthOf(it, scale).toDouble() } + gap * (items.size - 1) + slack <= maxPx
                }
                if (fitting != null) {
                    fitting to listOf(items)
                } else {
                    val minScale = ShrinkScales.last()
                    val lines = mutableListOf<MutableList<FitItem>>()
                    var used = 0f
                    for (item in items) {
                        val w = widthOf(item, minScale)
                        if (lines.isEmpty() || used + gap + w + slack > maxPx) {
                            lines.add(mutableListOf(item))
                            used = w
                        } else {
                            lines.last().add(item)
                            used += gap + w
                        }
                    }
                    minScale to lines.toList()
                }
            }
        }
        val (scale, lines) = plan
        Column {
            for (line in lines) {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.CenterVertically) {
                    for (item in line) {
                        val scaled = (item.style ?: style).scaled(scale)
                        Row(horizontalArrangement = Arrangement.spacedBy((IconGap + IconBearing) * scale), verticalAlignment = Alignment.CenterVertically) {
                            item.icon?.let {
                                Icon(it, contentDescription = null, tint = color, modifier = Modifier.padding(start = IconBearing * scale).size(it.defaultWidth * scale, it.defaultHeight * scale))
                            }
                            IosText(item.text, style = scaled, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

private fun TextStyle.scaled(scale: Float): TextStyle =
    if (scale == 1f) this else copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)
