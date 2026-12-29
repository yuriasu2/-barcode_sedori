package jp.sellira.sellerlens.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R
import kotlinx.coroutines.delay

/**
 * 「あと◯秒」の表示(黒 60%・角丸14・白文字)。通知が変わるたびに出し、`remaining + 0.1` 秒で [onExpire] を呼んで消す。
 * [hint] があれば下に小さく添える(段階1では null)。通知が null のときは何も出さない。
 */
@Composable
fun CooldownPill(notice: CooldownNotice?, hint: String?, onExpire: () -> Unit, modifier: Modifier = Modifier) {
    if (notice == null) return
    val currentOnExpire by rememberUpdatedState(onExpire)
    LaunchedEffect(notice.id) {
        delay(notice.remaining * 1000L + 100L)
        currentOnExpire()
    }
    Column(
        modifier = modifier
            .widthIn(min = 96.dp)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IosText(
            text = stringResource(R.string.cooldown_remaining, notice.remaining),
            style = IosTheme.type.subheadline.copy(fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold),
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        if (!hint.isNullOrEmpty()) {
            IosText(
                text = hint,
                style = IosTheme.type.caption.copy(lineHeight = 15.sp),
                color = Color.White.copy(alpha = 0.85f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
