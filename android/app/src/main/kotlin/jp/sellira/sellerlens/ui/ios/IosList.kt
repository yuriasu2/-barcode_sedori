package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.ui.theme.IosTheme

/** カードの中の行の左右の余白。設定の一覧は 16、仕入れフォーム(シート)は 20。 */
val LocalIosRowPadding = compositionLocalOf { 16.dp }

/**
 * 設定系の画面の入れ物(灰色の背景、縦スクロール、下部タブとキーボードの分の余白)。中に [IosSection] を並べる。
 * LazyColumn を使う画面は、この代わりに item の中で [IosSection] を使う。
 */
@Composable
fun IosGroupedList(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    bottomPadding: Dp = LocalTabBarInset.current + 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(IosTheme.colors.groupedBackground)
            .imePadding()
            .verticalScroll(scrollState),
    ) {
        content()
        Spacer(Modifier.height(bottomPadding))
    }
}

/** 脚注のあるまとまりの次に見出しの無いまとまりを置くときの [IosSection] の topSpacing(脚注の下が iOS で 26.4 になる値)。 */
val IosTopSpacingAfterFooter = 24.3.dp

/** 脚注のあるまとまりの次に見出しのあるまとまりを置くときの [IosSection] の topSpacing(見出しの位置が iOS と合う値)。 */
val IosHeaderSpacingAfterFooter = 6.5.dp

/**
 * まとまり(見出し・白いカード・脚注)。カードの中の行の間には線が自動で入る(高さ 0 の行は数えない)。
 * 前のまとまりとの間は、見出しがあれば 17.7、無ければ 35。一覧の先頭で見出しがあるときは [topSpacing] に 0 を渡す。
 */
@Composable
fun IosSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    topSpacing: Dp = if (header != null) 17.7.dp else 35.dp,
    rowPadding: Dp = LocalIosRowPadding.current,
    footerPhraseBreak: Boolean = false,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth().padding(top = topSpacing)) {
        if (header != null) IosSectionHeader(header, rowPadding)
        CompositionLocalProvider(LocalIosRowPadding provides rowPadding) {
            IosCard(Modifier.padding(horizontal = 16.dp), content)
        }
        if (footer != null) IosSectionFooter(footer, rowPadding, footerPhraseBreak)
    }
}

@Composable
fun IosSectionHeader(text: String, rowPadding: Dp = LocalIosRowPadding.current) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .padding(start = 16.dp + rowPadding, end = 16.dp + rowPadding, top = 9.dp, bottom = 9.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        IosText(
            text,
            style = IosTheme.type.headline,
            color = IosTheme.colors.secondaryLabel,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
fun IosSectionFooter(text: String, rowPadding: Dp = LocalIosRowPadding.current, phraseBreak: Boolean = false) {
    IosText(
        text,
        // 脚注の行の高さはカードの中の注記(18)より詰まっている(実測 16)。
        style = IosTheme.type.footnote.copy(lineHeight = 16.sp).let { if (phraseBreak) it.copy(lineBreak = PhraseBreak) else it },
        color = IosTheme.colors.secondaryLabel,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp + rowPadding, end = 16.dp + rowPadding, top = 7.dp),
    )
}

/** カード内の行に、下の線の始まりの位置を伝える。行の Composable のいちばん外側の Modifier に付ける。 */
fun Modifier.iosDividerInset(start: Dp): Modifier = then(DividerInset(start))

private data class DividerInset(val start: Dp) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this@DividerInset
}

private class Line(val y: Int, val start: Float)

/** 角丸 26 の白いカード。子を縦に並べ、隣り合う行の間に 1dp の線を行の下端に重ねて描く。 */
@Composable
fun IosCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = IosTheme.colors
    val rowPadding = LocalIosRowPadding.current
    var lines by remember { mutableStateOf(emptyList<Line>()) }
    Layout(
        content = content,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(colors.card)
            .drawWithContent {
                drawContent()
                val thickness = 1.dp.toPx()
                val end = rowPadding.toPx()
                lines.forEach { line ->
                    val x = if (layoutDirection == LayoutDirection.Ltr) line.start else end
                    drawRect(colors.separator, Offset(x, line.y - thickness), Size(size.width - line.start - end, thickness))
                }
            },
    ) { measurables: List<Measurable>, constraints ->
        val child = constraints.copy(minHeight = 0, minWidth = constraints.maxWidth)
        val placeables = measurables.map { it.measure(child) }
        val height = placeables.sumOf { it.height }
        layout(constraints.maxWidth, height) {
            val visible = placeables.indices.filter { placeables[it].height > 0 }
            val next = ArrayList<Line>()
            var y = 0
            placeables.forEachIndexed { index, placeable ->
                placeable.placeRelative(0, y)
                y += placeable.height
                if (placeable.height > 0 && index != visible.lastOrNull()) {
                    val inset = (measurables[index].parentData as? DividerInset)?.start ?: rowPadding
                    next.add(Line(y, inset.toPx()))
                }
            }
            lines = next
        }
    }
}
