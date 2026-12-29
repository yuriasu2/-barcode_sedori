package jp.sellira.sellerlens.ui.ios

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 8本の線の読み込み中の表示。 */
@Composable
fun IosSpinner(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = Color.Unspecified) {
    val tint = color.takeOrElse { if (IosTheme.colors.isDark) Color(0xFFEBEBF5) else Color(0xFF3C3C43) }
    val phase by rememberInfiniteTransition(label = "spinner").animateFloat(
        initialValue = 0f,
        targetValue = 8f,
        animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Restart),
        label = "spinnerPhase",
    )
    Canvas(modifier.size(size).progressSemantics()) {
        val width = this.size.width * 0.13f
        val outer = this.size.height / 2 - width / 2
        val step = phase.toInt()
        for (i in 0 until 8) {
            // 先頭がいちばん濃く、後ろへ薄くなる。
            val age = (step - i + 8) % 8
            rotate(i * 45f) {
                drawLine(
                    color = tint.copy(alpha = 0.6f - age * 0.06f),
                    start = Offset(center.x, center.y - outer),
                    end = Offset(center.x, center.y - outer * 0.48f),
                    strokeWidth = width,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
