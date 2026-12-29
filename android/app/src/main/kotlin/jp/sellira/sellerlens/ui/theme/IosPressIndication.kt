package jp.sellira.sellerlens.ui.theme

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.launch

/** 波紋の代わり。押している間だけ薄い色を重ねる(形は手前の clip に従う)。 */
data class IosPressIndication(private val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource, color)

    private class PressNode(
        private val source: InteractionSource,
        private val color: Color,
    ) : Modifier.Node(), DrawModifierNode {
        private var pressCount = 0

        override fun onAttach() {
            coroutineScope.launch {
                pressCount = 0
                source.interactions.collect {
                    when (it) {
                        is PressInteraction.Press -> pressCount++
                        is PressInteraction.Release, is PressInteraction.Cancel -> pressCount--
                        else -> return@collect
                    }
                    invalidateDraw()
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            if (pressCount > 0) drawRect(color)
        }
    }
}
