package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import jp.sellira.sellerlens.ui.theme.IosTheme

/** iOS の短い日本語の説明と同じく、文節の切れ目で折り返す。 */
internal val PhraseBreak = LineBreak(LineBreak.Strategy.Simple, LineBreak.Strictness.Strict, LineBreak.WordBreak.Phrase)

enum class IosAlertRole { Default, Cancel, Destructive }

/** 確認ダイアログのボタン。 */
class IosAlertButton(
    val text: String,
    val role: IosAlertRole = IosAlertRole.Default,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * 確認ダイアログ(幅 320、角丸 34、後ろを 20% 暗く)。ボタンは2つなら横並び(左がキャンセル)、1つは横いっぱい、
 * 3つ以上は縦(キャンセルが最後)。[content] は本文とボタンの間(入力欄など)。
 * 戻る操作・外側タップで閉じるかは [dismissOnBackPress]・[dismissOnClickOutside]。
 * [title] が無いときは、iOS の題だけの警告と同じく [message] を本文の大きさ・label の色で出す。
 * [messagePhraseBreak] は [title] が無いときの本文を文節で折るか。長い文節があると1語だけの行ができる文では false。
 * [compact] は iOS の confirmationDialog の形(幅 241、題は標準の太さ、後ろを暗くしない。仕入れの削除確認など)。
 */
@Composable
fun IosAlert(
    title: String?,
    buttons: List<IosAlertButton>,
    onDismissRequest: () -> Unit,
    message: String? = null,
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    compact: Boolean = false,
    messagePhraseBreak: Boolean = true,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(if (compact) 0f else 0.2f) }
        val colors = IosTheme.colors
        // 出している間は、下部タブの選択中の色を灰色にする(confirmationDialog は iOS でも変わらない)。
        val tabBar = LocalIosTabBarState.current
        DisposableEffect(tabBar, compact) {
            if (!compact) tabBar.addAlert(1)
            onDispose { if (!compact) tabBar.addAlert(-1) }
        }
        val shape = RoundedCornerShape(34.dp)
        Column(
            modifier = Modifier
                // 狭い画面でも左右に 20 は空ける。
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = if (compact) 241.dp else 320.dp)
                .fillMaxWidth()
                .then(if (compact) Modifier.shadow(12.dp, shape) else Modifier)
                .clip(shape)
                .background(if (!compact) colors.alertBackground else if (colors.isDark) colors.glass else colors.card)
                .border(0.67.dp, colors.glassBorder, shape)
                .then(if (title != null) Modifier.semantics { paneTitle = title } else Modifier),
        ) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().padding(start = 30.dp, end = 30.dp, top = 22.dp)) {
                    if (title != null) {
                        // iOS と同じく題は文節で折り返す(API 33 以降)。
                    val titleStyle = if (compact) IosTheme.type.body else IosTheme.type.headline
                    IosText(title, style = titleStyle.copy(lineBreak = PhraseBreak), color = colors.label, modifier = Modifier.semantics { heading() })
                    }
                    if (message != null) {
                        if (title != null) {
                            Spacer(Modifier.height(5.dp))
                            IosText(message, style = IosTheme.type.subheadline, color = colors.secondaryLabel)
                        } else {
                            val body = IosTheme.type.body
                            IosText(message, style = if (messagePhraseBreak) body.copy(lineBreak = PhraseBreak) else body, color = colors.label)
                        }
                    }
                }
                if (content != null) {
                    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), content = content)
                }
            }
            val bottom = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = when {
                compact -> 17.dp
                title == null -> 18.dp
                else -> 20.dp
            }, bottom = 16.dp)
            if (buttons.size == 2 && !compact) {
                val ordered = buttons.sortedBy { it.role != IosAlertRole.Cancel }
                Row(bottom.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ordered.forEach { AlertButton(it, compact, Modifier.weight(1f).fillMaxHeight()) }
                }
            } else {
                val ordered = buttons.sortedBy { it.role == IosAlertRole.Cancel }
                Column(bottom, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ordered.forEach { AlertButton(it, compact, Modifier.fillMaxWidth()) }
                }
            }
        }
    }
}

@Composable
private fun AlertButton(button: IosAlertButton, compact: Boolean, modifier: Modifier) {
    val colors = IosTheme.colors
    val color = if (button.role == IosAlertRole.Destructive) colors.red else colors.label
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(if (compact && !colors.isDark) Color(0xFFE0E0E0) else colors.alertButton)
            .clickable(enabled = button.enabled, role = Role.Button, onClick = button.onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        IosText(
            button.text,
            // iOS のボタンの文字は題より細い(500)
            style = (if (compact) IosTheme.type.body else IosTheme.type.headline).copy(fontWeight = FontWeight.Medium),
            color = if (button.enabled) color else color.copy(alpha = 0.3f),
            textAlign = TextAlign.Center,
        )
    }
}
