package jp.sellira.sellerlens.ui.purchase

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.store.BulkListingCoordinator
import jp.sellira.sellerlens.ui.ios.IosAlert
import jp.sellira.sellerlens.ui.ios.IosAlertButton
import jp.sellira.sellerlens.ui.ios.IosSpinner
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.products.RowTitleBreak
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 新品パネルの青(iOS の OffersPanelColors.newBlue)。 */
private val DialogBlue = Color(0xFF3B82F6)

@Composable
private fun DialogDim(amount: Float) {
    val view = LocalView.current
    SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(amount) }
}

/**
 * 画面中央のカード型の確認(iOS の CenteredDialogContainer)。丸い青地のアイコン・題・本文・塗りのボタン・文字だけのボタン。
 * カードの外を押すか戻る操作は取り消し。
 */
@Composable
internal fun CardDialog(
    icon: ImageVector,
    iconSize: Dp,
    title: String,
    message: String,
    confirm: String,
    cancel: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogDim(0.4f)
        val colors = IosTheme.colors
        val shape = RoundedCornerShape(20.dp)
        Box(
            // カードの左右の余白も外側として扱う。
            modifier = Modifier.fillMaxWidth().pointerInput(onCancel) { detectTapGestures { onCancel() } }.padding(horizontal = 32.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(20.dp, shape)
                    .clip(shape)
                    .background(colors.background)
                    .pointerInput(Unit) { detectTapGestures {} }
                    .semantics { paneTitle = title }
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .background(Brush.linearGradient(listOf(DialogBlue, lerp(DialogBlue, Color.Black, 0.18f))), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(iconSize))
                }
                IosText(
                    title,
                    style = IosTheme.type.title3.copy(fontWeight = FontWeight.Bold),
                    color = colors.label,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                IosText(message, style = IosTheme.type.subheadline.copy(lineBreak = RowTitleBreak), color = colors.secondaryLabel, textAlign = TextAlign.Center)
                CardButton(confirm, Color.White, FontWeight.SemiBold, Modifier.background(DialogBlue), onConfirm)
                CardButton(cancel, colors.secondaryLabel, FontWeight.Normal, Modifier, onCancel)
            }
        }
    }
}

@Composable
private fun CardButton(text: String, color: Color, weight: FontWeight, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 46.dp)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        IosText(text, style = IosTheme.type.body.copy(fontWeight = weight), color = color, textAlign = TextAlign.Center)
    }
}

/**
 * 一括出品の進行。閉じられない全画面の重ね(戻るボタンでも外側のタップでも閉じない)。
 * 別ウィンドウなので、出ている間は下の画面(下部タブを含む)を操作できない。
 */
@Composable
fun BulkListingProgressOverlay(progress: BulkListingCoordinator.Progress) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        // 暗幕はウィンドウの減光で出す(状態バーとナビゲーションバーの下まで同じ濃さになる)。
        DialogDim(0.35f)
        val colors = IosTheme.colors
        val shape = RoundedCornerShape(12.dp)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.shadow(8.dp, shape).background(colors.background, shape).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IosSpinner()
                IosText(
                    stringResource(R.string.purchase_bulk_list_progress, progress.current, progress.total),
                    style = IosTheme.type.body,
                    color = colors.label,
                )
            }
        }
    }
}

/** 一括出品の結果。本文は縦にスクロールでき、閉じるのは「OK」だけ(失敗の一覧を見落として閉じないため)。 */
@Composable
fun BulkListingResultDialog(result: BulkListingCoordinator.Result, onOk: () -> Unit) {
    IosAlert(
        title = result.title,
        message = result.summaryText,
        buttons = listOf(IosAlertButton(stringResource(R.string.common_ok), onClick = onOk)),
        onDismissRequest = {},
        dismissOnBackPress = false,
        dismissOnClickOutside = false,
    )
}
