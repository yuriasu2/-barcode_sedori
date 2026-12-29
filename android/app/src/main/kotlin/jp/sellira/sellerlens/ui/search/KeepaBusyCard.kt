package jp.sellira.sellerlens.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme

/** Keepa が混み合っているときのカード。メッセージと「再試行」、[guidance] があれば連携・キー設定への案内を出す。 */
@Composable
fun KeepaBusyCard(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    guidance: String? = null,
    onGuidance: () -> Unit = {},
) {
    val colors = IosTheme.colors
    val strong = IosTheme.type.subheadline.copy(fontWeight = FontWeight.SemiBold)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.secondaryBackground, RoundedCornerShape(10.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.History, contentDescription = null, tint = colors.orange, modifier = Modifier.size(18.dp))
            IosText(message, style = strong)
        }
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.tint)
                .clickable(role = Role.Button, onClick = onRetry)
                .heightIn(min = 34.dp)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            IosText(stringResource(R.string.search_retry), style = strong, color = Color.White)
        }
        if (guidance != null) {
            IosText(
                text = guidance,
                style = IosTheme.type.footnote,
                color = colors.tint,
                modifier = Modifier.clickable(role = Role.Button, onClick = onGuidance),
            )
        }
    }
}
