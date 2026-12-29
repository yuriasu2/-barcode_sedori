package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 中身が下に入ったときの見出しの帯の色と、下端の細い線の色。 */
class IosBarBand(val color: Color, val line: Color)

/** [elevated] はシートの中(IosElevatedColors)。ぼかしは入れず、同じ見え方の単色にする。 */
fun iosBarBand(dark: Boolean, elevated: Boolean = false): IosBarBand = when {
    !dark -> IosBarBand(Color(0xFFF9F9FE), Color(0xFFE1E2E6))
    elevated -> IosBarBand(Color(0xFF242426), Color(0xFF3A3A3D))
    else -> IosBarBand(Color(0xFF080808), Color(0xFF222121))
}

/** 帯を状態バーの裏まで塗る。呼び出し元の上で状態バーを避けている画面の見出しに付ける。[band] が null なら何もしない。 */
@Composable
fun Modifier.bandBehindStatusBar(band: IosBarBand?): Modifier {
    val top = WindowInsets.statusBars.union(WindowInsets.displayCutout).getTop(LocalDensity.current)
    return if (band == null) this else drawBehind {
        drawRect(band.color, Offset(0f, -top.toFloat()), Size(size.width, top.toFloat()))
    }
}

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
    band: IosBarBand? = null,
) {
    val colors = IosTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .background(band?.color ?: containerColor.takeOrElse { colors.groupedBackground }),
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
        if (band != null) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(0.34.dp).background(band.line))
        } else if (showsDivider) {
            IosDivider(Modifier.align(Alignment.BottomCenter))
        }
    }
}
