package jp.sellira.sellerlens.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.CodeType
import jp.sellira.sellerlens.models.LinkButtonKind
import jp.sellira.sellerlens.models.SearchResult
import jp.sellira.sellerlens.ui.common.Formatters
import jp.sellira.sellerlens.ui.common.ProductImage
import jp.sellira.sellerlens.ui.links.LinkButtonsRow
import jp.sellira.sellerlens.ui.links.LinkUrlBuilder

private val NotFoundOrange = Color(0xFFF97316)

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
) {
    val unresolved = result.codeType == CodeType.UNRESOLVED
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        ProductImage(result.imageUrl)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (unresolved) {
                Text(stringResource(R.string.result_not_found), style = MaterialTheme.typography.bodyMedium, color = NotFoundOrange)
            } else {
                Text(
                    text = result.title ?: stringResource(R.string.result_title_unknown),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    CaptionLine(Icons.Filled.QrCodeScanner, scannedCode)
                    CaptionLine(Icons.AutoMirrored.Filled.ShowChart, Formatters.plainRank(result.salesRank))
                }
                if (!unresolved) {
                    val keyword = LinkUrlBuilder.searchKeyword(result.title, result.modelNumber, searchByModelNumber)
                    LinkButtonsRow(
                        kinds = linkKinds,
                        asin = result.asin,
                        keyword = keyword,
                        onOpenLink = onOpenLink,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun CaptionLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
