package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 1dp の線。素のリストの行の間は `color = IosTheme.colors.plainSeparator`。色は半透明で、下の地に重ねて iOS の色になる。 */
@Composable
fun IosDivider(modifier: Modifier = Modifier, startPadding: Dp = 0.dp, endPadding: Dp = 0.dp, color: Color = Color.Unspecified) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(start = startPadding, end = endPadding)
            .height(1.dp)
            .background(color.takeOrElse { IosTheme.colors.separator }),
    )
}
