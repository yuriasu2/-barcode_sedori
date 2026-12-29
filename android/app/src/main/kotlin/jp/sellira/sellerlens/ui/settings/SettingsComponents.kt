package jp.sellira.sellerlens.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.ios.IosGroupedList
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosNavBar
import jp.sellira.sellerlens.ui.ios.IosRowMinHeight
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.LocalIosRowPadding
import jp.sellira.sellerlens.ui.ios.iosDividerInset
import jp.sellira.sellerlens.ui.theme.IosTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 設定の下位画面(iOS の push した Form)。見出し(丸い戻るボタン + 中央の題)と灰色の一覧。
 * 戻る前にフォーカスを外し、入力中の値を確定させる。
 */
@Composable
internal fun SettingsSubScreen(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val focus = LocalFocusManager.current
    Column(modifier = modifier.fillMaxSize().background(IosTheme.colors.groupedBackground)) {
        IosNavBar(
            title = title,
            onBack = {
                focus.clearFocus()
                onBack()
            },
            backDescription = stringResource(R.string.products_back),
            trailing = trailing,
        )
        IosGroupedList(modifier = Modifier.weight(1f), scrollState = scrollState, content = content)
    }
}

/** Pro 限定の行(鍵の絵 + 文言 + 黒い「>」)。行全体が押せる。下の線は文言の左端から。 */
@Composable
internal fun LockedSettingsRow(title: String, onClick: () -> Unit) {
    val padding = LocalIosRowPadding.current
    Row(
        modifier = Modifier
            .iosDividerInset(padding + 22.dp)
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = IosRowMinHeight)
            .padding(horizontal = padding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(R.drawable.lock_icon), contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        IosText(title, style = IosTheme.type.body, color = IosTheme.colors.label, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(6.dp))
        Icon(IosIcons.ChevronRight, contentDescription = null, tint = IosTheme.colors.label, modifier = Modifier.size(6.dp, 11.dp))
    }
}

private val DeleteWidth = 80.dp

/**
 * 左へ払うと赤い「削除」が出る行(iOS の一覧のスワイプ削除)。半分より先まで払うとそのまま削除する。
 * 読み上げでは行の操作として「削除」を選べる。[content] の行は自分で背景を持たない。
 */
@Composable
internal fun SwipeToDeleteRow(
    deleteLabel: String,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    dividerInset: Dp = LocalIosRowPadding.current,
    content: @Composable () -> Unit,
) {
    val colors = IosTheme.colors
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val reveal = with(LocalDensity.current) { DeleteWidth.toPx() }
    val width = remember { intArrayOf(1) }
    Box(
        modifier = Modifier
            .iosDividerInset(dividerInset)
            .then(modifier)
            .fillMaxWidth()
            .clipToBounds()
            .semantics {
                customActions = listOf(CustomAccessibilityAction(deleteLabel) { onDelete(); true })
            }
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { delta ->
                    scope.launch { offset.snapTo((offset.value + delta).coerceIn(-width[0].toFloat(), 0f)) }
                },
                onDragStopped = {
                    when {
                        offset.value < -width[0] * 0.55f -> {
                            offset.snapTo(0f)
                            onDelete()
                        }
                        offset.value < -reveal / 2 -> offset.animateTo(-reveal, tween(150))
                        else -> offset.animateTo(0f, tween(150))
                    }
                },
            ),
    ) {
        Box(Modifier.matchParentSize()) {
            if (offset.value < 0f) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .width(with(LocalDensity.current) { (-offset.value).toDp() })
                        .fillMaxHeight()
                        .background(colors.red)
                        .clickable(role = Role.Button) {
                            scope.launch { offset.snapTo(0f) }
                            onDelete()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    IosText(deleteLabel, style = IosTheme.type.body, color = Color.White, maxLines = 1)
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .onSizeChanged { width[0] = it.width },
        ) {
            content()
        }
    }
}
