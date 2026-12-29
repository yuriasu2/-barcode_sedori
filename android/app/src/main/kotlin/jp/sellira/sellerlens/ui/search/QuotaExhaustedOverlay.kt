package jp.sellira.sellerlens.ui.search

import androidx.compose.ui.text.style.LineBreak
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Icon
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
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 枠切れオーバーレイのボタン1つ。 */
data class QuotaAction(
    val title: String,
    val subtitle: String?,
    val icon: ImageVector,
    val emphasized: Boolean,
    val enabled: Boolean,
    val onClick: () -> Unit,
    val iconSize: Dp = 20.dp,
)

/** カメラの上に黒 75% を重ね、「本日の無料スキャンを使い切りました」と [actions] を並べる。下のカメラ・切替は押せなくなる。 */
@Composable
fun QuotaExhaustedOverlay(
    actions: List<QuotaAction>,
    modifier: Modifier = Modifier,
    /** 中身が収まるのに必要な高さ(px。余白を含む)。呼び出し側が領域をこの高さまで伸ばせるように知らせる。 */
    onContentHeight: (Int) -> Unit = {},
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.75f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}),
        contentAlignment = Alignment.Center,
    ) {
        // iOS と同じく中身はカメラ領域全体の中央(下の切替にも暗幕が掛かる)。収まらないときは縦にスクロールする。
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .onSizeChanged { onContentHeight(it.height) }
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IosText(
                text = stringResource(R.string.quota_exhausted_title),
                style = IosTheme.type.headline.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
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
    val colors = IosTheme.colors
    val container = if (action.emphasized) colors.tint else colors.secondaryBackground
    val content = if (action.emphasized) Color.White else colors.label
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(container)
            .clickable(enabled = action.enabled, onClick = action.onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // iOS のアイコンの欄は形によらず約 22pt。
        Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
            Icon(action.icon, contentDescription = null, tint = content, modifier = Modifier.size(action.iconSize))
        }
        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            IosText(action.title, style = IosTheme.type.subheadline.copy(fontWeight = FontWeight.Bold), color = content)
            if (action.subtitle != null) {
                IosText(
                    action.subtitle,
                    // iOS と同じく文の終わりが 1〜2 文字だけ次の行へ落ちないよう、文節で折り返す。
                    style = IosTheme.type.caption2.copy(
                        lineBreak = LineBreak(LineBreak.Strategy.Simple, LineBreak.Strictness.Strict, LineBreak.WordBreak.Phrase),
                    ),
                    color = if (action.emphasized) Color.White.copy(alpha = 0.85f) else colors.secondaryLabel,
                )
            }
        }
        Icon(IosIcons.ChevronRightCaption, contentDescription = null, tint = content)
    }
}
