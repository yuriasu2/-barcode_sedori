package jp.sellira.sellerlens.ui.ios

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.theme.IosTheme

private const val DISABLED_ALPHA = 0.3f

/** 直径 44 の丸いガラスのボタン(戻る「‹」、保存のチェックなど)。 */
@Composable
fun IosCircleButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    enabled: Boolean = true,
) {
    val color = tint.takeOrElse { IosTheme.colors.label }
    Box(
        modifier = modifier
            .size(44.dp)
            .iosGlass(CircleShape)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = if (enabled) color else color.copy(alpha = DISABLED_ALPHA))
    }
}

/** 高さ 44 のカプセルの文字ボタン(見出しの「キャンセル」など)。 */
@Composable
fun IosCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    enabled: Boolean = true,
) {
    val tint = color.takeOrElse { IosTheme.colors.label }
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .defaultMinSize(minWidth = 44.dp)
            .iosGlass(CircleShape)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        IosText(
            text,
            style = IosTheme.type.body,
            color = if (enabled) tint else tint.copy(alpha = DISABLED_ALPHA),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 下地の無い文字ボタン(「選択」「キャンセル」「全解除」など)。押せる範囲は高さ 44 以上。 */
@Composable
fun IosTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    enabled: Boolean = true,
) {
    val tint = color.takeOrElse { IosTheme.colors.tint }
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        IosText(
            text,
            style = IosTheme.type.body,
            color = if (enabled) tint else tint.copy(alpha = DISABLED_ALPHA),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
