package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 下部タブの項目。 */
class IosTabItem(val label: String, val icon: ImageVector)

/**
 * 画面の下に空けるべき高さ(画面の下端から下部タブの上端まで)。タブを隠している間はナビゲーションバーの高さ。
 * タブの下まで内容を流す画面は、スクロールの末尾にこの分の余白を足す。
 */
val LocalTabBarInset = compositionLocalOf { 0.dp }

/** 下部タブを隠す要求の数。[HideIosTabBar] から使う。 */
@Stable
class IosTabBarState {
    private var requests by mutableIntStateOf(0)
    val isHidden: Boolean get() = requests > 0

    internal fun add(delta: Int) {
        requests += delta
    }

    private var alerts by mutableIntStateOf(0)

    /** 確認ダイアログを出している間(iOS は選択中のタブの色が灰色になる)。 */
    val isDimmed: Boolean get() = alerts > 0

    internal fun addAlert(delta: Int) {
        alerts += delta
    }
}

val LocalIosTabBarState = staticCompositionLocalOf { IosTabBarState() }

/** [hidden] の間、下部タブを隠す(選択モードなど)。呼んだ画面が消えれば自動で戻る。 */
@Composable
fun HideIosTabBar(hidden: Boolean) {
    val state = LocalIosTabBarState.current
    DisposableEffect(state, hidden) {
        if (hidden) state.add(1)
        onDispose { if (hidden) state.add(-1) }
    }
}

private val BarHeight = 62.dp
private val BarSideMargin = 21.dp
private val BarBottomMargin = 21.dp
private val ButtonNavGap = 8.dp
/** これより高いナビゲーションバーはボタン操作(ジェスチャー操作は 16〜32dp)。 */
private val GestureNavMax = 34.dp

/** 画面の下端からタブの下端までの距離。 */
@Composable
private fun tabBarBottomMargin(): Dp {
    val nav = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    return if (nav > GestureNavMax) nav + ButtonNavGap else BarBottomMargin
}

/** 下部タブを出しているときに [LocalTabBarInset] へ入れる高さ。 */
@Composable
fun iosTabBarInsetHeight(): Dp = tabBarBottomMargin() + BarHeight

/** 浮いたカプセルの下部タブ。画面の下端に重ねて置く(余白とナビゲーションバーは自分で避ける)。 */
@Composable
fun IosTabBar(items: List<IosTabItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = IosTheme.colors
    val dimmed = LocalIosTabBarState.current.isDimmed
    // 後ろの暗幕が掛かった後で iOS と同じ灰色になる値。
    val dimmedTint = if (colors.isDark) Color(0xFF6E6E73) else Color(0xFFB4B4B4)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(start = BarSideMargin, end = BarSideMargin, bottom = tabBarBottomMargin())
            .height(BarHeight)
            // タブの下の影と縁は iOS ではごく薄い。
            .iosGlass(CircleShape, shadowAlpha = if (colors.isDark) 0.25f else 0.08f, borderWidth = 0.33.dp)
            .selectableGroup(),
    ) {
        // 下地は隣と 13dp 重なる(402dp 幅で 98dp ずつ)。
        val itemWidth = (maxWidth - 8.dp + 13.dp * (items.size - 1)) / items.size
        val step = itemWidth - 13.dp
        // 下地は先にまとめて描く(重なった隣の項目に隠れないように)。
        Box(
            Modifier
                .offset(x = 4.dp + step * selected, y = 4.dp)
                .size(itemWidth, 54.dp)
                .background(colors.glassSelected, CircleShape),
        )
        items.forEachIndexed { index, item ->
            val isSelected = index == selected
            val color = when {
                // iOS は暗幕の下で、選んでいないタブも黒より少し薄い。
                !isSelected -> if (dimmed && !colors.isDark) Color(0xFF3E3E3E) else colors.label
                dimmed -> dimmedTint
                else -> colors.tint
            }
            Box(
                modifier = Modifier
                    .offset(x = 4.dp + step * index, y = 4.dp)
                    .size(itemWidth, 54.dp)
                    .clip(CircleShape)
                    .selectable(
                        selected = isSelected,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(index) },
                    ),
                contentAlignment = Alignment.TopCenter,
            ) {
                Icon(item.icon, contentDescription = null, tint = color, modifier = Modifier.offset(y = 5.dp).size(30.dp))
                // iOS のタブの文字は文字サイズの設定で大きくならないので dp で指定する。
                val fontSize = with(LocalDensity.current) { 10.dp.toSp() }
                val lineHeight = with(LocalDensity.current) { 12.dp.toSp() }
                val style = IosTheme.type.caption2.copy(fontSize = fontSize, lineHeight = lineHeight, fontWeight = FontWeight.Medium)
                Text(
                    text = iosAnnotated(item.label, style),
                    color = color,
                    style = style,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.offset(y = 34.dp).width(itemWidth).iosOriginalText(item.label),
                )
            }
        }
    }
}

/** すりガラスの代わり。ほぼ不透明な面に、細い縁と柔らかい影。 */
@Composable
fun Modifier.iosGlass(
    shape: androidx.compose.ui.graphics.Shape,
    shadowAlpha: Float = if (IosTheme.colors.isDark) 0.5f else 0.35f,
    borderWidth: Dp = 0.67.dp,
): Modifier {
    val colors = IosTheme.colors
    val shadowColor = Color.Black.copy(alpha = shadowAlpha)
    return this
        .shadow(elevation = 10.dp, shape = shape, clip = false, ambientColor = shadowColor, spotColor = shadowColor)
        .background(colors.glass, shape)
        // iOS の縁の光り方: 明るい画面は左右が濃く、暗い画面は上下だけが明るい。
        .border(
            borderWidth,
            if (colors.isDark) {
                Brush.verticalGradient(0f to Color(0xFF404040), 0.3f to Color.Transparent, 0.7f to Color.Transparent, 1f to Color(0xFF404040))
            } else {
                Brush.horizontalGradient(0f to Color(0xFFBDBDBF), 0.12f to Color(0xFFE4E4E6), 0.88f to Color(0xFFE4E4E6), 1f to Color(0xFFBDBDBF))
            },
            shape,
        )
}
