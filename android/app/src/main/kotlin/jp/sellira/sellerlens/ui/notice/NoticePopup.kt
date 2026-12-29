package jp.sellira.sellerlens.ui.notice

import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.iosLineBox
import jp.sellira.sellerlens.ui.theme.IosTheme
import jp.sellira.sellerlens.models.NoticeLevel
import jp.sellira.sellerlens.models.ServerNotice

private val InfoColor = Color(0xFF3B82F6)
internal val WarningColor = Color(0xFFF97316)

/** カードの最大幅。幅の広い画面で横に伸びないようにする(中央寄せ)。 */
private val MaxCardWidth = 400.dp

private fun NoticeLevel.accent(): Color = if (this == NoticeLevel.WARNING) WarningColor else InfoColor

/** URL 行を出してよいか。http:// か https:// で始まるものだけ(それ以外のスキームは出さない)。 */
internal fun isOpenableNoticeUrl(url: String?): Boolean =
    url != null && (url.startsWith("http://") || url.startsWith("https://"))

/**
 * 障害告知・お知らせのカード型ポップアップ(iOS 版 NoticePopupView と同じ構成)。
 *
 * Compose の [Dialog] で出すので、別ウィンドウとして下の画面(カメラ・検索欄・タブ)への操作を受けず、
 * TalkBack ではダイアログとして読まれる。暗幕(黒 40%)はウィンドウの dim で描くので、システムバーの裏まで覆う。
 * 暗幕を押しても閉じない(障害告知を誤タップで読まずに消さないため)。戻る操作と「閉じる」で閉じる。
 */
@Composable
fun NoticePopup(notice: ServerNotice, onOpenUrl: (String) -> Unit, onClose: () -> Unit) {
    val level = NoticeLevel.from(notice.level)
    val accent = level.accent()
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window?.setDimAmount(0.4f)
        }
        val visible = remember { MutableTransitionState(false).apply { targetState = true } }
        Box(
            modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(visibleState = visible, enter = fadeIn(tween(200))) {
                val colors = IosTheme.colors
                val shape = RoundedCornerShape(20.dp)
                Column(
                    modifier = Modifier
                        .widthIn(max = MaxCardWidth)
                        .shadow(20.dp, shape)
                        .clip(shape)
                        .background(colors.background)
                        // カードの余白を押しても後ろへ抜けないようにする。
                        .pointerInput(Unit) {}
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .background(Brush.linearGradient(listOf(accent, accent.darkened(0.18f))), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (level == NoticeLevel.WARNING) IosIcons.WarningTriangle else Icons.Filled.Campaign,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = if (level == NoticeLevel.WARNING) Modifier else Modifier.size(30.dp),
                            )
                        }
                        IosText(
                            text = notice.title,
                            style = IosTheme.type.title3.copy(fontWeight = FontWeight.Bold),
                            textAlign = TextAlign.Center,
                            color = colors.label,
                            modifier = Modifier.semantics { heading() },
                        )
                        // 長文でカードが画面外へはみ出さないよう、本文だけをスクロール枠に収める。
                        // iOS と同じく枠は本文が短くても 240(残りの高さが足りない端末では縮む)。
                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .height(240.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            IosText(
                                text = notice.body,
                                style = IosTheme.type.subheadline,
                                color = colors.secondaryLabel,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        val url = notice.url
                        if (url != null && isOpenableNoticeUrl(url)) {
                            // 押しても閉じない(ブラウザから戻ったとき、もう一度読み返せるように)。
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.label.copy(alpha = 0.06f))
                                    .clickable(role = Role.Button) { onOpenUrl(url) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(IosIcons.Link, contentDescription = null, tint = accent, modifier = Modifier.padding(horizontal = 1.25.dp).size(13.5.dp))
                                // 省略は URL の途中で行う(iOS と同じ)。
                                Text(
                                    text = url,
                                    style = IosTheme.type.footnote,
                                    color = accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.MiddleEllipsis,
                                    modifier = Modifier.weight(1f, fill = false).iosLineBox(IosTheme.type.footnote),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(accent)
                                .clickable(role = Role.Button, onClick = onClose)
                                .padding(vertical = 11.25.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            IosText(
                                text = stringResource(R.string.common_close),
                                style = IosTheme.type.body.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                            )
                        }
                }
            }
        }
    }
}

/** 明度(HSV の V)を [amount] だけ下げる。iOS の darkened と同じ。 */
private fun Color.darkened(amount: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    hsv[2] = (hsv[2] - amount).coerceAtLeast(0f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}
