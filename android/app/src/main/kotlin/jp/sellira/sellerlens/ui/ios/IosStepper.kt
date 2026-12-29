package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 増減ボタン(93×32 の「−|+」)。[decrementDescription]・[incrementDescription] は読み上げ用。 */
@Composable
fun IosStepper(
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    decrementDescription: String,
    incrementDescription: String,
    modifier: Modifier = Modifier,
    decrementEnabled: Boolean = true,
    incrementEnabled: Boolean = true,
) {
    val colors = IosTheme.colors
    Box(modifier.size(93.dp, 32.dp).clip(CircleShape).background(colors.segmentTrack), contentAlignment = Alignment.Center) {
        Row(Modifier.height(32.dp)) {
            StepperHalf(plus = false, decrementEnabled, decrementDescription, onDecrement, Modifier.weight(1f))
            StepperHalf(plus = true, incrementEnabled, incrementDescription, onIncrement, Modifier.weight(1f))
        }
        Box(Modifier.width(1.dp).height(24.dp).background(colors.tertiaryLabel.copy(alpha = 0.2f)))
    }
}

@Composable
private fun StepperHalf(plus: Boolean, enabled: Boolean, description: String, onClick: () -> Unit, modifier: Modifier) {
    val colors = IosTheme.colors
    val color = if (enabled) colors.label else colors.tertiaryLabel
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(14.5.dp, 2.dp).background(color, CircleShape))
        if (plus) Box(Modifier.size(2.dp, 14.5.dp).background(color, CircleShape))
    }
}
