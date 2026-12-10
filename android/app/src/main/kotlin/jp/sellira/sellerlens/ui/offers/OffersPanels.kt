package jp.sellira.sellerlens.ui.offers

import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ProfitInputs
import jp.sellira.sellerlens.models.Offer
import jp.sellira.sellerlens.models.OfferDisplay
import jp.sellira.sellerlens.models.OffersResult

/** 新品=青(#3B82F6)、中古=オレンジ(#F97316)。iOS の OffersPanelColors と同じ。 */
private val NewBlue = Color(0xFF3B82F6)
private val UsedOrange = Color(0xFFF97316)

private val PanelShape = RoundedCornerShape(14.dp)
private const val MAX_VISIBLE_ROWS = 5
private val RowSpacing = 4.dp
private val RowLineHeight = 16.sp

/** 明度を 0.18 落とした色(グラデーションの終端。iOS の darkened(0.18))。 */
private fun Color.darkened(amount: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    hsv[2] = (hsv[2] - amount).coerceAtLeast(0f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/**
 * 新品・中古の2枚のオファーのパネル(iOS の OffersPanelView)。
 * 状態の優先順: [locked](簡易価格 + 見本 + 案内) → オファーあり(全件・最大5行分の高さで中をスクロール) →
 * 0 件(簡易価格か「オファーがありません」)。
 * [isActionable] が true のときだけパネルが押せて、ボタンとして読み上げられる([onTap] が何もしない場所では false にする)。
 */
@Composable
fun OffersPanels(
    offers: OffersResult?,
    locked: Boolean,
    simpleNew: Int?,
    simpleUsed: Int?,
    fallbackCounts: ProfitInputs.ConditionCounts?,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    isActionable: Boolean = true,
) {
    val shippingKnown = offers?.source == "spapi"
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OffersPanel(
            title = OfferDisplay.panelTitle(
                stringResource(R.string.offers_new),
                OfferDisplay.sellerCount(offers?.newCount, offers?.new, fallbackCounts?.new),
            ),
            color = NewBlue,
            offers = offers?.new.orEmpty(),
            locked = locked,
            simplePrice = simpleNew,
            simpleLabel = stringResource(R.string.offers_new),
            shippingKnown = shippingKnown,
            isActionable = isActionable,
            onTap = onTap,
            modifier = Modifier.weight(1f),
        )
        OffersPanel(
            title = OfferDisplay.panelTitle(
                stringResource(R.string.offers_used),
                OfferDisplay.sellerCount(offers?.usedCount, offers?.used, fallbackCounts?.used),
            ),
            color = UsedOrange,
            offers = offers?.used.orEmpty(),
            locked = locked,
            simplePrice = simpleUsed,
            simpleLabel = stringResource(R.string.offers_used),
            shippingKnown = shippingKnown,
            isActionable = isActionable,
            onTap = onTap,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun OffersPanel(
    title: String,
    color: Color,
    offers: List<Offer>,
    locked: Boolean,
    simplePrice: Int?,
    simpleLabel: String,
    shippingKnown: Boolean,
    isActionable: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sorted = if (locked) emptyList() else OfferDisplay.sorted(offers)
    val scrollState = rememberScrollState()
    // 折り返しで溢れた場合も含め、中身が高さの上限を超えているか(測定前は Int.MAX_VALUE なので除く)。
    val overflows = !locked && scrollState.maxValue in 1 until Int.MAX_VALUE
    val hasMore = overflows && scrollState.canScrollForward
    val tapModifier = if (isActionable) {
        // 押せる領域は 48dp 以上(パネルは見出し + 本文で常にそれ以上の高さ)。
        Modifier.clickable(role = Role.Button, onClick = onTap)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .shadow(8.dp, PanelShape, ambientColor = color.copy(alpha = 0.35f), spotColor = color.copy(alpha = 0.35f))
            .clip(PanelShape)
            .background(Brush.linearGradient(listOf(color, color.darkened(0.18f))))
            .then(tapModifier)
            .heightIn(min = 48.dp),
    ) {
        Column {
            Text(
                text = title,
                style = TextStyle(fontSize = 12.sp, lineHeight = RowLineHeight, fontWeight = FontWeight.Bold, color = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
            // ▼ を出すときは、その分だけ下の余白を足す(最後の行と重ならないように)。
            Column(
                modifier = Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = if (overflows) 14.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(RowSpacing),
            ) {
                when {
                    locked -> {
                        SimplePriceRow(simpleLabel, simplePrice)
                        LockedTeaser()
                    }
                    sorted.isNotEmpty() -> OfferRows(sorted, shippingKnown, scrollState)
                    simplePrice != null -> SimplePriceRow(simpleLabel, simplePrice)
                    else -> Text(
                        text = stringResource(R.string.offers_empty),
                        style = TextStyle(fontSize = 11.sp, color = Color.White.copy(alpha = 0.85f)),
                    )
                }
            }
        }
        if (hasMore) {
            // 続きがあることを示す▼(押せず、読み上げもしない)。
            Text(
                text = "▼",
                style = TextStyle(
                    fontSize = 9.sp,
                    color = Color.White,
                    shadow = Shadow(Color.Black.copy(alpha = 0.35f), blurRadius = 4f),
                ),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp).clearAndSetSemantics {},
            )
        }
    }
}

private val LabelStyle = TextStyle(fontSize = 11.sp, lineHeight = RowLineHeight, color = Color.White)
private val PriceStyle = TextStyle(fontSize = 12.sp, lineHeight = RowLineHeight, fontWeight = FontWeight.Bold, color = Color.White)

/**
 * 左にラベル、右寄せで価格の1行。この順に試す: (1) 価格を自然な大きさ(12sp)でラベルと同じ行に置く、
 * (2) 収まらなければ価格を 9sp まで縮めて同じ行に収める、(3) それでも入らない行だけ価格を次の行へ折り返して右寄せ
 * (折り返した価格は 12sp。価格だけで入らないときは 11sp まで縮め、最後は省略記号)。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LabelPriceRow(label: String, labelStyle: TextStyle, price: String, rowHeight: Dp) {
    val gapPx = with(LocalDensity.current) { 4.dp.roundToPx() }
    val rowPx = with(LocalDensity.current) { rowHeight.roundToPx() }
    Layout(
        content = {
            Text(label, style = labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // 測定用(自然な幅)。12sp と、縮めた下限の 9sp。
            Text(price, style = PriceStyle, maxLines = 1, softWrap = false)
            Text(price, style = PriceStyle.copy(fontSize = 9.sp), maxLines = 1, softWrap = false)
            // 同じ行で縮める価格(9〜12sp)。
            Text(
                price, style = PriceStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp),
            )
            // 折り返した行で、価格だけで入らないときの価格(11〜12sp)。
            Text(
                price, style = PriceStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 12.sp),
            )
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val label = measurables[0].measure(Constraints(maxWidth = width))
        val natural = measurables[1].measure(Constraints())
        val smallest = measurables[2].measure(Constraints())
        val room = width - label.width - gapPx
        val sameLine = smallest.width <= room
        val price = when {
            natural.width <= room -> natural
            sameLine -> measurables[3].measure(Constraints(maxWidth = room))
            natural.width <= width -> natural
            else -> measurables[4].measure(Constraints(maxWidth = width))
        }
        val height = if (sameLine) rowPx else rowPx * 2
        layout(width, height) {
            label.placeRelative(0, (rowPx - label.height) / 2)
            val priceRow = if (sameLine) 0 else rowPx
            price.placeRelative(width - price.width, priceRow + (rowPx - price.height) / 2)
        }
    }
}

@Composable
private fun SimplePriceRow(label: String, price: Int?) {
    if (price == null) return
    val rowHeight = with(LocalDensity.current) { RowLineHeight.toDp() }
    LabelPriceRow(label, PriceStyle, "¥$price", rowHeight)
}

/** ロック中の見本(実データではない)。読み上げの対象から外し、ぼかす。案内文だけが読まれる。 */
@Composable
private fun LockedTeaser() {
    val dummy = listOf(
        stringResource(R.string.offers_dummy_condition_1) to stringResource(R.string.offers_dummy_price_1),
        stringResource(R.string.offers_dummy_condition_2) to stringResource(R.string.offers_dummy_price_2),
        stringResource(R.string.offers_dummy_condition_3) to stringResource(R.string.offers_dummy_price_3),
    )
    // Android 12 以上はぼかし。それ未満は blur が効かないので薄くする(不透明度 0.25)。
    val teaserModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(4.dp) else Modifier.alpha(0.25f)
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            modifier = teaserModifier.clearAndSetSemantics {},
            verticalArrangement = Arrangement.spacedBy(RowSpacing),
        ) {
            dummy.forEach { (condition, price) ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = condition,
                        style = TextStyle(fontSize = 11.sp, lineHeight = RowLineHeight, color = Color.White),
                        maxLines = 1,
                    )
                    Text(
                        text = price,
                        style = TextStyle(fontSize = 12.sp, lineHeight = RowLineHeight, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.End),
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        // 鍵のアイコンは置かない(文言だけで伝わり、鍵は有料機能と誤解されやすいため。iOS と同じ)。
        Text(
            text = stringResource(R.string.offers_locked_note),
            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center),
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** オファーの全件。高さは最大5行(折り返さない行)分で、超えたら中でスクロールする。行のキーは位置(同内容のオファーが2件あっても落ちない)。 */
@Composable
private fun OfferRows(sorted: List<Offer>, shippingKnown: Boolean, scrollState: ScrollState) {
    val rowHeight = with(LocalDensity.current) { RowLineHeight.toDp() }
    val maxHeight = rowHeight * MAX_VISIBLE_ROWS + RowSpacing * (MAX_VISIBLE_ROWS - 1)
    Column(
        modifier = Modifier.heightIn(max = maxHeight).verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(RowSpacing),
    ) {
        sorted.forEachIndexed { index, offer ->
            key(index) {
                LabelPriceRow(
                    label = OfferDisplay.panelConditionLabel(offer),
                    labelStyle = LabelStyle,
                    price = OfferDisplay.panelPriceLabel(offer, shippingKnown),
                    rowHeight = rowHeight,
                )
            }
        }
    }
}
