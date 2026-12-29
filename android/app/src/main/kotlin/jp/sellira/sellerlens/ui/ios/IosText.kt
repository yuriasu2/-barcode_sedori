package jp.sellira.sellerlens.ui.ios

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.isSpecified
import kotlin.math.ceil

/**
 * 高さが「行数 × 行高」になる Text。日本語は端末の書体に落ちるので、そのままの Text だと
 * 端末の書体の高さ(1.45em)まで広がり、iOS より行がずれる。はみ出した分を上下から均等に削る。
 * [onTextLayout] の文字の添字は、和欧の間の空白を差し込んだ表示用の文字列のもの([text] とはずれる)。
 */
@Composable
fun IosText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    Text(
        text = iosAnnotated(text, style),
        style = style,
        color = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } },
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = { onTextLayout?.invoke(it) },
        modifier = modifier.iosOriginalText(text).iosLineBox(style),
    )
}

/** [IosText] の高さの調整だけを使う(AnnotatedString の Text などに付ける)。 */
fun Modifier.iosLineBox(style: TextStyle): Modifier = if (!style.lineHeight.isSpecified) {
    this
} else {
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val line = ceil(style.lineHeight.toPx()).toInt()
        // はみ出しは行高の 1/4 より小さい。丸めの差で余りが大きくなったときは削らない(行が欠けないように)。
        val rest = if (line > 0 && placeable.height > line) placeable.height % line else 0
        val extra = if (rest <= line / 4) rest else 0
        layout(placeable.width, placeable.height - extra) { placeable.place(0, -(extra / 2)) }
    }
}
