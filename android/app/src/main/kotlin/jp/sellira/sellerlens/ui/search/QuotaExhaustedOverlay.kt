package jp.sellira.sellerlens.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R

/** 枠切れオーバーレイのボタン1つ。 */
data class QuotaAction(
    val title: String,
    val subtitle: String?,
    val icon: ImageVector,
    val emphasized: Boolean,
    val enabled: Boolean,
    val onClick: () -> Unit,
)

/** カメラの上に黒 75% を重ね、「本日の無料スキャンを使い切りました」と [actions] を並べる。下のカメラ・切替は押せなくなる。 */
@Composable
fun QuotaExhaustedOverlay(
    actions: List<QuotaAction>,
    modifier: Modifier = Modifier,
    bottomReserved: Dp = 0.dp,
    /** 中身が収まるのに必要な高さ(px。余白を含み、[bottomReserved] は含まない)。呼び出し側が領域をこの高さまで伸ばせるように知らせる。 */
    onContentHeight: (Int) -> Unit = {},
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.75f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}),
        contentAlignment = Alignment.Center,
    ) {
        // 中身は下の切替([bottomReserved])より上に収める。収まらないときはその範囲で縦にスクロールする。
        Column(
            modifier = Modifier
                .padding(bottom = bottomReserved)
                .verticalScroll(rememberScrollState())
                .onSizeChanged { onContentHeight(it.height) }
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.quota_exhausted_title),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (action in actions) QuotaActionButton(action)
            }
        }
    }
}

@Composable
private fun QuotaActionButton(action: QuotaAction) {
    val container = if (action.emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    val content = if (action.emphasized) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(container, RoundedCornerShape(10.dp))
            .clickable(enabled = action.enabled, onClick = action.onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(action.icon, contentDescription = null, tint = content)
        Column(Modifier.weight(1f)) {
            Text(action.title, color = content, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (action.subtitle != null) {
                Text(action.subtitle, color = content.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = content)
    }
}
