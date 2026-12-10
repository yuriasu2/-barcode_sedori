package jp.sellira.sellerlens.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R
import java.time.ZoneId

private const val MinValueScale = 0.7f

/**
 * 商品の画像・タイトルと、JAN/ASIN・ランク/参考価格・発売日/[dateLabel] の6項目の表
 * (iOS の ProductSummaryHeader と同じ。仕入れ内容の画面でも使う想定で、右下のラベルと日付を引数で受ける)。
 * 値が無ければ「-」。[jan] は呼び出し側で `isbn13 ?: scannedCode` を解決して渡す。
 */
@Composable
fun ProductSummaryHeader(
    imageUrl: String?,
    title: String?,
    jan: String?,
    asin: String?,
    salesRank: Int?,
    listPrice: Int?,
    releaseDate: String?,
    dateLabel: String,
    dateMillis: Long?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProductImage(imageUrl, Modifier.size(88.dp), placeholderPadding = 24.dp)
                Text(
                    text = title ?: stringResource(R.string.result_title_unknown),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider()
            SummaryRow(stringResource(R.string.summary_jan), jan ?: "-", stringResource(R.string.summary_asin), asin ?: "-")
            HorizontalDivider()
            SummaryRow(
                stringResource(R.string.summary_rank), Formatters.groupedRank(salesRank),
                stringResource(R.string.summary_list_price), Formatters.listPrice(listPrice),
            )
            HorizontalDivider()
            SummaryRow(
                stringResource(R.string.summary_release_date), Formatters.releaseDate(releaseDate),
                dateLabel, Formatters.date(dateMillis, ZoneId.systemDefault()),
            )
        }
    }
}

@Composable
private fun SummaryRow(leftLabel: String, leftValue: String, rightLabel: String, rightValue: String) {
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        SummaryCell(leftLabel, leftValue, Modifier.weight(1f))
        VerticalDivider(Modifier.fillMaxHeight())
        SummaryCell(rightLabel, rightValue, Modifier.weight(1f))
    }
}

@Composable
private fun SummaryCell(label: String, value: String, modifier: Modifier) {
    Row(
        modifier = modifier.heightIn(min = 36.dp).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        ShrinkToFitText(value, Modifier.weight(1f))
    }
}

/** 右寄せ・1行。幅に収まらないときは [MinValueScale] まで文字を小さくし、それでも収まらなければ末尾を省略する(ASIN や JAN を欠けさせないため)。 */
@Composable
private fun ShrinkToFitText(text: String, modifier: Modifier) {
    var scale by remember(text) { mutableFloatStateOf(1f) }
    Text(
        text = text,
        modifier = modifier,
        fontSize = (13f * scale).sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        textAlign = androidx.compose.ui.text.style.TextAlign.End,
        onTextLayout = { layout ->
            if (layout.hasVisualOverflow && scale > MinValueScale) scale = (scale - 0.05f).coerceAtLeast(MinValueScale)
        },
    )
}
