package jp.sellira.sellerlens.ui.ios

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val DeleteWidth = 80.dp

/**
 * 左へ引くと赤い削除ボタンが出る行(iOS の swipeActions)。少し引いて離すとボタンが残り、大きく引いて離すとそのまま削除する。
 * ボタンは [icon] が無ければ文字だけ(設定の一覧)、あれば印と文字の2段(仕入れの一覧)。
 * [actionLabel] は赤い部分と読み上げの操作の名前。[enabled] が false の間は引けない。[content] の行は自分で背景を持たない。
 */
@Composable
internal fun IosSwipeToDelete(
    label: String,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String = label,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = IosTheme.colors
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val reveal = with(LocalDensity.current) { DeleteWidth.toPx() }
    val width = remember { intArrayOf(1) }
    LaunchedEffect(enabled) { if (!enabled) offset.snapTo(0f) }
    Box(
        modifier
            .fillMaxWidth()
            .clipToBounds()
            .semantics {
                if (enabled) customActions = listOf(CustomAccessibilityAction(actionLabel) { onDelete(); true })
            }
            .draggable(
                orientation = Orientation.Horizontal,
                enabled = enabled,
                state = rememberDraggableState { delta ->
                    scope.launch { offset.snapTo((offset.value + delta).coerceIn(-width[0].toFloat(), 0f)) }
                },
                onDragStopped = {
                    when {
                        offset.value < -width[0] * 0.55f -> {
                            // 消えるのは一覧が更新されたとき。保存に失敗しても行は元の位置に残る。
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
                Column(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .width(with(LocalDensity.current) { (-offset.value).toDp() })
                        .fillMaxHeight()
                        .background(colors.red)
                        .clickable(role = Role.Button) {
                            scope.launch { offset.snapTo(0f) }
                            onDelete()
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                ) {
                    if (icon != null) Icon(icon, contentDescription = actionLabel, tint = Color.White, modifier = Modifier.size(24.dp))
                    IosText(label, style = if (icon != null) IosTheme.type.subheadline else IosTheme.type.body, color = Color.White, maxLines = 1)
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
