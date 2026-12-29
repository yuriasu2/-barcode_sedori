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
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.LineBreak
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * カメラの許可が無いときに、カメラの上へ重ねる案内(黒 75% の背景)。下のカメラ・切替は押せなくなる。
 * 出す条件は呼び出し側が決める(枠切れが優先)。
 */
@Composable
fun CameraPermissionOverlay(
    onOpenSettings: () -> Unit,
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
        Column(
            // 高さの制限なしで測るために縦スクロールにする(伸ばした後は動かない)。
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .onSizeChanged { onContentHeight(it.height) }
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(IosIcons.CameraFill, contentDescription = null, tint = Color.White)
            IosText(
                text = stringResource(R.string.camera_permission_title),
                style = IosTheme.type.headline.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            IosText(
                text = stringResource(R.string.camera_permission_message),
                // iOS と同じく文節で折り返す(API 33 以降)。
                style = IosTheme.type.subheadline.copy(
                    lineBreak = LineBreak(LineBreak.Strategy.Simple, LineBreak.Strictness.Strict, LineBreak.WordBreak.Phrase),
                ),
                color = Color.White.copy(alpha = 0.85f),
                textAlign = TextAlign.Center,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(IosTheme.colors.tint)
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(IosIcons.Gear, contentDescription = null, tint = Color.White)
                IosText(
                    text = stringResource(R.string.camera_permission_open_settings),
                    style = IosTheme.type.subheadline.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    modifier = Modifier.weight(1f),
                )
                Icon(IosIcons.ChevronRightCaption, contentDescription = null, tint = Color.White)
            }
        }
    }
}
