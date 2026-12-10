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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import jp.sellira.sellerlens.R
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
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.widthIn(max = MaxCardWidth).shadow(20.dp, RoundedCornerShape(20.dp)),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(56.dp).background(accent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (level == NoticeLevel.WARNING) Icons.Filled.Warning else Icons.Filled.Campaign,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                        Text(
                            text = notice.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.semantics { heading() },
                        )
                        // 長文でカードが画面外へはみ出さないよう、本文だけをスクロール枠に収める。
                        // 残りの高さが足りない端末(文字を大きくした小さな画面)ではさらに縮む。
                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .heightIn(max = 240.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Text(
                                text = notice.body,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f), RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) { onOpenUrl(url) }
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Link, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                                Text(
                                    text = url,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.MiddleEllipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(accent, RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button, onClick = onClose)
                                .heightIn(min = 48.dp)
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.common_close),
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}
