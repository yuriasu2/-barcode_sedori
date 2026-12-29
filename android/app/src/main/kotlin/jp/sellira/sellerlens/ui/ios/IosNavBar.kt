package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * 画面の見出し(高さ 54)。状態バーは呼び出し側で避ける。中身は上の 44 に置く。
 * [onBack] があれば左に丸い「‹」([backDescription] は読み上げ用)。[leading] は [onBack] が無いときの左の中身。
 */
@Composable
fun IosNavBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backDescription: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    showsDivider: Boolean = false,
    containerColor: Color = Color.Unspecified,
) {
    val colors = IosTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .background(containerColor.takeOrElse { colors.groupedBackground }),
    ) {
        Layout(
            modifier = Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 16.dp),
            content = {
                Box(Modifier.layoutId("leading")) {
                    if (onBack != null) {
                        IosCircleButton(IosIcons.ChevronLeft, backDescription, onClick = onBack)
                    } else {
                        leading?.invoke()
                    }
                }
                Box(Modifier.layoutId("trailing")) { trailing?.invoke() }
                IosText(
                    title,
                    style = IosTheme.type.headline,
                    color = colors.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.layoutId("title").semantics { heading() },
                )
            },
        ) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val byId = measurables.associateBy { it.layoutId }
            val start = byId.getValue("leading").measure(loose)
            val end = byId.getValue("trailing").measure(loose.copy(maxWidth = (constraints.maxWidth - start.width).coerceAtLeast(0)))
            // 題は中央。中央では左右のボタンに重なるときは、空いている側へ寄せる。
            val gap = 8.dp.roundToPx()
            val left = if (start.width > 0) start.width + gap else 0
            val right = if (end.width > 0) end.width + gap else 0
            val title = byId.getValue("title").measure(
                Constraints(maxWidth = (constraints.maxWidth - left - right).coerceAtLeast(0), maxHeight = constraints.maxHeight),
            )
            val height = constraints.maxHeight
            layout(constraints.maxWidth, height) {
                start.placeRelative(0, Alignment.CenterVertically.align(start.height, height))
                end.placeRelative(constraints.maxWidth - end.width, Alignment.CenterVertically.align(end.height, height))
                val centered = (constraints.maxWidth - title.width) / 2
                title.placeRelative(centered.coerceAtMost(constraints.maxWidth - right - title.width).coerceAtLeast(left), Alignment.CenterVertically.align(title.height, height))
            }
        }
        if (showsDivider) IosDivider(Modifier.align(Alignment.BottomCenter))
    }
}
