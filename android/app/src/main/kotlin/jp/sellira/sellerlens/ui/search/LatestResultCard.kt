package jp.sellira.sellerlens.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.products.IconBearing
import jp.sellira.sellerlens.ui.theme.IosTheme
import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.models.SearchResult
import jp.sellira.sellerlens.store.PurchaseButtonState
import jp.sellira.sellerlens.ui.common.Formatters
import jp.sellira.sellerlens.ui.common.ProductImage
import jp.sellira.sellerlens.ui.links.LinkButtonsRow
import jp.sellira.sellerlens.ui.links.LinkUrlBuilder
import jp.sellira.sellerlens.ui.theme.alertFrame
import androidx.compose.foundation.layout.padding

/**
 * 最新の検索結果のカード。画像(80dp)・タイトル(2行まで)・コード・順位・リンクボタン。
 * 見つからない結果(UNRESOLVED)はタイトルの代わりに「見つかりません」を出し、リンクボタンを出さない。
 */
@Composable
fun LatestResultCard(
    result: SearchResult,
    scannedCode: String,
    linkKinds: List<LinkButtonKind>,
    searchByModelNumber: Boolean,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** 利益アラートが発火したとき、カードを緑の枠で囲む(文言やアイコンは出さない)。 */
    profitAlertTriggered: Boolean = false,
    /** 「仕」ボタンの状態と、押したときの動き。HIDDEN なら「仕」は出さない。 */
    purchaseState: PurchaseButtonState = PurchaseButtonState.HIDDEN,
    onPurchaseTap: () -> Unit = {},
    /** 出品に許可申請が要る商品か。true なら商品名の右に警告のバッジを出す。 */
    isListingRestricted: Boolean = false,
    /** 楽天市場のリンクに使うアフィリエイト ID(広告設定)。null なら通常の検索ページ。 */
    rakutenAffiliateId: String? = null,
) {
    val unresolved = result.codeType == CodeType.UNRESOLVED
    val colors = IosTheme.colors
    Row(
        // 利益アラートの枠は中身に重ねる(iOS と同じく余白は足さない)。
        modifier = modifier.fillMaxWidth().then(if (profitAlertTriggered) Modifier.alertFrame() else Modifier),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ProductImage(result.imageUrl)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (unresolved) {
                IosText(stringResource(R.string.result_not_found), style = IosTheme.type.subheadline, color = colors.orange)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    IosText(
                        text = result.title ?: stringResource(R.string.result_title_unknown),
                        modifier = Modifier.weight(1f),
                        // iOS の日本語2行の行送り(19)に合わせる。
                        style = IosTheme.type.subheadline.copy(fontWeight = FontWeight.Medium, lineHeight = 19.sp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // 重みの無い子は先に測られるので、商品名に押し出されない。
                    if (isListingRestricted) ListingRestrictedBadge()
                }
            }
            val keyword = if (unresolved) null else LinkUrlBuilder.searchKeyword(result.title, result.modelNumber, searchByModelNumber)
            val buttonCount = if (unresolved) 0 else visibleLinkCount(linkKinds, result.asin, keyword, purchaseState)
            CaptionAndLinks(buttonCount = buttonCount) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    CaptionLine(IosIcons.BarcodeSmall, scannedCode)
                    val rank = result.salesRank
                    // iOS は順位を3桁区切りで出す(順位が無いときは「ランキング圏外」)。
                    CaptionLine(IosIcons.ChartLineUptrend, if (rank != null) Formatters.groupedRank(rank) else Formatters.plainRank(null))
                }
                if (buttonCount > 0) {
                    LinkButtonsRow(
                        kinds = linkKinds,
                        asin = result.asin,
                        keyword = keyword,
                        onOpenLink = onOpenLink,
                        purchaseState = purchaseState,
                        onPurchaseTap = onPurchaseTap,
                        rakutenAffiliateId = rakutenAffiliateId,
                    )
                }
            }
        }
    }
}

/** 出品制限あり(出品許可申請が必要)の警告バッジ。三角(18dp)の下に「出品制限」。読み上げは子をまとめて1つ。 */
@Composable
private fun ListingRestrictedBadge() {
    val description = stringResource(R.string.result_listing_restricted_description)
    Column(
        modifier = Modifier
            .padding(end = 4.dp)
            .clearAndSetSemantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(IosIcons.WarningTriangle, contentDescription = null, tint = IosTheme.colors.orange, modifier = Modifier.size(19.dp, 17.3.dp))
        IosText(
            text = stringResource(R.string.result_listing_restricted),
            style = IosTheme.type.caption2.copy(fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold),
            color = IosTheme.colors.orange,
            maxLines = 1,
        )
    }
}

/** 表示されるリンクボタンの数(「仕」は [purchaseState] が HIDDEN でなければ数える)。 */
internal fun visibleLinkCount(kinds: List<LinkButtonKind>, asin: String?, keyword: String?, purchaseState: PurchaseButtonState): Int =
    kinds.count { LinkUrlBuilder.isVisible(it, asin, keyword, purchaseState != PurchaseButtonState.HIDDEN) }

/**
 * リンクボタン1つの最小の幅。横幅 360dp や 320dp の端末でも、4つを縮めて情報の横に収める(iOS と同じく横に並べる)。
 * これを下回るのは文字をかなり大きくしたときだけで、押しにくくなるのでボタンの列を情報の下の行へ回す。
 */
internal val MinButtonWidth = 20.dp
/** 下の行へ回したときのボタン1つの幅(高さ 34dp に近い形を保つ)。 */
private val StackedButtonWidth = 40.dp
private val ButtonSpacing = 6.dp
private val CaptionLinksGap = 10.dp

/**
 * ボタンの列を情報の横に置けるか。[availablePx] が、ボタン [buttonCount] 個を最小幅 [minButtonPx] と
 * 間隔 [spacingPx] で並べた幅以上なら true(境目は含む)。足りなければ下の行へ回す。
 */
internal fun linksFitBeside(availablePx: Int, buttonCount: Int, minButtonPx: Int, spacingPx: Int): Boolean =
    availablePx >= buttonCount * minButtonPx + (buttonCount - 1) * spacingPx

/**
 * 情報(コードと順位)とリンクボタンの列を並べる。横に並べてボタンが [MinButtonWidth] を下回る幅しか
 * 残らないとき(とても大きい文字)は、ボタンの列を情報の下の行へ回し、ボタンが縦長に潰れないようにする。
 * 横に並べるときは、残りの幅をボタンで等分する。
 */
@Composable
private fun CaptionAndLinks(buttonCount: Int, content: @Composable () -> Unit) {
    Layout(content = content) { measurables, constraints ->
        val caption = measurables[0].measure(Constraints(maxWidth = constraints.maxWidth))
        if (measurables.size < 2 || buttonCount == 0) {
            return@Layout layout(caption.width, caption.height) { caption.placeRelative(0, 0) }
        }
        val spacing = ButtonSpacing.roundToPx()
        val gap = CaptionLinksGap.roundToPx()
        val available = constraints.maxWidth - caption.width - gap
        if (linksFitBeside(available, buttonCount, MinButtonWidth.roundToPx(), spacing)) {
            val links = measurables[1].measure(Constraints.fixedWidth(available))
            val height = maxOf(caption.height, links.height)
            layout(constraints.maxWidth, height) {
                caption.placeRelative(0, (height - caption.height) / 2)
                links.placeRelative(caption.width + gap, (height - links.height) / 2)
            }
        } else {
            val width = minOf(constraints.maxWidth, buttonCount * StackedButtonWidth.roundToPx() + (buttonCount - 1) * spacing)
            val links = measurables[1].measure(Constraints.fixedWidth(width))
            val rowGap = 6.dp.roundToPx()
            layout(constraints.maxWidth, caption.height + rowGap + links.height) {
                caption.placeRelative(0, 0)
                links.placeRelative(0, caption.height + rowGap)
            }
        }
    }
}

@Composable
private fun CaptionLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    val color = IosTheme.colors.secondaryLabel
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp + IconBearing), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.padding(start = IconBearing))
        IosText(text, style = IosTheme.type.caption.copy(lineHeight = 14.333.sp), color = color, maxLines = 1)
    }
}
