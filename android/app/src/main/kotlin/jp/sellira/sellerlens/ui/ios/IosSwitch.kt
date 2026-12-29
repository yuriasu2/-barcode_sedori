package jp.sellira.sellerlens.ui.ios

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * iOS のスイッチ(63×28、つまみ 37×24 のカプセル)。[onCheckedChange] が null なら見た目だけ(行が切り替えを受ける)。
 */
@Composable
fun IosSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = IosTheme.colors
    val track by animateColorAsState(if (checked) colors.green else colors.switchOff, label = "switchTrack")
    val thumb by animateDpAsState(if (checked) 24.dp else 2.dp, label = "switchThumb")
    Box(
        modifier = modifier
            .then(
                if (onCheckedChange != null) {
                    Modifier
                        .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange, interactionSource = null, indication = null)
                        // 押せる範囲は高さ 44。
                        .padding(vertical = 8.dp)
                } else {
                    Modifier
                },
            )
            .alpha(if (enabled) 1f else 0.5f)
            .size(63.dp, 28.dp)
            .background(track, CircleShape),
    ) {
        Box(Modifier.offset { IntOffset(thumb.roundToPx(), 2.dp.roundToPx()) }.size(37.dp, 24.dp).background(Color.White, CircleShape))
    }
}
