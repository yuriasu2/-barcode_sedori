package jp.sellira.sellerlens.ui.ads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ads.AdsConfigStore
import jp.sellira.sellerlens.models.CustomAdSlot
import jp.sellira.sellerlens.ui.common.openInBrowser

/**
 * 自社/ASP の画像バナー。画像そのままを出す(枠線・影・角丸・札なし)。読み込み中・失敗時は透明のまま高さを保つ。
 * 表示されたら表示を1回(同じ広告IDは1プロセスで1回)、押したらクリックを送ってからリンク先を開く。
 */
@Composable
fun CustomAdBanner(
    slotId: String,
    custom: CustomAdSlot,
    adsConfig: AdsConfigStore,
    modifier: Modifier = Modifier,
    fixedHeight: Dp? = null,
) {
    val context = LocalContext.current
    // バナーが画面の構成に入った時点で数える(画像の読み込み完了やスクロール位置は見ない)。
    LaunchedEffect(slotId, custom.id) { adsConfig.reportImpression(slotId, custom.id) }

    val widthModifier = when (custom.fit) {
        CustomAdSlot.Fit.NATIVE -> Modifier.fillMaxWidth().widthIn(max = custom.width.dp)
        CustomAdSlot.Fit.FILL -> Modifier.fillMaxWidth()
    }
    Box(
        modifier = modifier.fillMaxWidth().height(fixedHeight ?: custom.height.dp),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = custom.imageUrl,
            contentDescription = stringResource(R.string.ad_description),
            contentScale = ContentScale.Fit,
            modifier = widthModifier
                .fillMaxHeight()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                ) {
                    // 開ける URL のときだけ、クリックを送ってから開く(開けないなら何も送らず何も開かない)。
                    if (AdsConfigStore.isHttpUrl(custom.linkUrl)) {
                        adsConfig.reportClick(slotId, custom.id)
                        openInBrowser(context, custom.linkUrl)
                    }
                },
        )
    }
}
