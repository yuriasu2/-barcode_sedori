package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

/** iOS の DatePicker の日付・時刻の丸枠(高さ 36 のカプセル)。見た目だけ。押す動きは行の側で受ける。 */
@Composable
fun IosDatePill(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .heightIn(min = 36.dp)
            .background(IosTheme.colors.segmentTrack, CircleShape)
            .padding(horizontal = 11.5.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        IosText(text, style = IosTheme.type.body, color = IosTheme.colors.label, maxLines = 1)
    }
}
