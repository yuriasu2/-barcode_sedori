package jp.sellira.sellerlens.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.sellira.sellerlens.R

/**
 * カメラ映像の下端に重ねる「バーコード / OCR」の切替。黒 35% の帯で、文字は常に白、選択中は白い枠で囲む。
 * OCR が今日の上限に達していれば鍵のアイコンを添える(押すと上限のダイアログ)。
 */
@Composable
fun ScanModeToggle(
    selected: ScanMode,
    ocrExhausted: Boolean,
    onSelect: (ScanMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.35f))) {
        for (mode in ScanMode.entries) {
            val isSelected = mode == selected
            val locked = mode == ScanMode.OCR && ocrExhausted
            Box(
                modifier = Modifier
                    .weight(1f)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(mode) })
                    .drawWithContent {
                        drawContent()
                        // iOS の stroke は内側の四角(左右6・上下4)の線の上に中心が来る。
                        if (isSelected) {
                            drawRoundRect(
                                color = Color.White,
                                topLeft = Offset(6.dp.toPx(), 4.dp.toPx()),
                                size = Size(size.width - 12.dp.toPx(), size.height - 8.dp.toPx()),
                                cornerRadius = CornerRadius(8.dp.toPx()),
                                style = Stroke(1.5.dp.toPx()),
                            )
                        }
                    }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IosText(
                        text = stringResource(if (mode == ScanMode.BARCODE) R.string.scan_mode_barcode else R.string.scan_mode_ocr),
                        style = IosTheme.type.subheadline.copy(fontWeight = FontWeight.Bold, lineHeight = 18.sp),
                        color = Color.White,
                    )
                    if (locked) {
                        Image(
                            painterResource(R.drawable.lock_icon),
                            contentDescription = stringResource(R.string.scan_mode_locked),
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
            }
        }
    }
}
