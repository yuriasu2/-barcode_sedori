package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.ios.IosGroupedList
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosNavBar
import jp.sellira.sellerlens.ui.ios.IosRowMinHeight
import jp.sellira.sellerlens.ui.ios.IosSwipeToDelete
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.LocalIosRowPadding
import jp.sellira.sellerlens.ui.ios.bandBehindStatusBar
import jp.sellira.sellerlens.ui.ios.iosBarBand
import jp.sellira.sellerlens.ui.ios.iosDividerInset
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * 設定の下位画面(iOS の push した Form)。見出し(丸い戻るボタン + 中央の題)と灰色の一覧。
 * 戻る前にフォーカスを外し、入力中の値を確定させる。
 */
@Composable
internal fun SettingsSubScreen(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val focus = LocalFocusManager.current
    val scrolled by remember(scrollState) { derivedStateOf { scrollState.value > 0 } }
    val band = if (scrolled) iosBarBand(IosTheme.colors.isDark) else null
    Column(modifier = modifier.fillMaxSize().background(IosTheme.colors.groupedBackground)) {
        IosNavBar(
            title = title,
            onBack = {
                focus.clearFocus()
                onBack()
            },
            backDescription = stringResource(R.string.products_back),
            trailing = trailing,
            modifier = Modifier.bandBehindStatusBar(band),
            band = band,
        )
        IosGroupedList(modifier = Modifier.weight(1f), scrollState = scrollState, content = content)
    }
}

/** Pro 限定の行(鍵の絵 + 文言 + 黒い「>」)。行全体が押せる。下の線は文言の左端から。 */
@Composable
internal fun LockedSettingsRow(title: String, onClick: () -> Unit) {
    val padding = LocalIosRowPadding.current
    Row(
        modifier = Modifier
            .iosDividerInset(padding + 22.dp)
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = IosRowMinHeight)
            .padding(horizontal = padding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(R.drawable.lock_icon), contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        IosText(title, style = IosTheme.type.body, color = IosTheme.colors.label, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(6.dp))
        Icon(IosIcons.ChevronRight, contentDescription = null, tint = IosTheme.colors.label, modifier = Modifier.size(6.dp, 11.dp))
    }
}

/** 左へ払うと赤い「削除」が出る設定の一覧の行([IosSwipeToDelete] の文字だけの形に、区切り線の左端を足す)。 */
@Composable
internal fun SwipeToDeleteRow(
    deleteLabel: String,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    dividerInset: Dp = LocalIosRowPadding.current,
    content: @Composable () -> Unit,
) {
    IosSwipeToDelete(deleteLabel, onDelete, Modifier.iosDividerInset(dividerInset).then(modifier), content = content)
}
