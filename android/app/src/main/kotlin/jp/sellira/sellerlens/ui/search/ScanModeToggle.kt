package jp.sellira.sellerlens.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .border(
                        border = BorderStroke(if (isSelected) 1.5.dp else 0.dp, Color.White),
                        shape = RoundedCornerShape(8.dp),
                    )
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(if (mode == ScanMode.BARCODE) R.string.scan_mode_barcode else R.string.scan_mode_ocr),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (locked) {
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = stringResource(R.string.scan_mode_locked),
                            tint = Color.White,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
            }
        }
    }
}
