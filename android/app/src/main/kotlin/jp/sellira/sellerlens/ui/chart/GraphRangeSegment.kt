package jp.sellira.sellerlens.ui.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 1週間 / 1ヶ月 / 3ヶ月 / 1年 / 全期間 の5等分の切替。選択中は基調色の地に白文字、ほかは基調色の文字。 */
@Composable
fun GraphRangeSegment(selected: GraphRange, onSelect: (GraphRange) -> Unit, modifier: Modifier = Modifier) {
    val accent = IosTheme.colors.tint
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(IosTheme.colors.secondaryBackground)
            .border(1.dp, accent, shape)
            .selectableGroup(),
    ) {
        for (range in GraphRange.entries) {
            val isSelected = range == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(if (isSelected) accent else Color.Transparent)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(range) })
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                IosText(
                    range.label,
                    style = IosTheme.type.caption.copy(fontWeight = FontWeight.SemiBold, lineHeight = 14.333.sp),
                    color = if (isSelected) Color.White else accent,
                    maxLines = 1,
                )
            }
        }
    }
}
