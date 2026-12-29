package jp.sellira.sellerlens.ui.link

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.ios.IosAlert
import jp.sellira.sellerlens.ui.ios.IosAlertButton
import jp.sellira.sellerlens.ui.ios.IosButtonRow
import jp.sellira.sellerlens.ui.ios.IosCapsuleButton
import jp.sellira.sellerlens.ui.ios.IosGroupedList
import jp.sellira.sellerlens.ui.ios.IosIcons
import jp.sellira.sellerlens.ui.ios.IosNavBar
import jp.sellira.sellerlens.ui.ios.IosNoteRow
import jp.sellira.sellerlens.ui.ios.IosRow
import jp.sellira.sellerlens.ui.ios.IosSection
import jp.sellira.sellerlens.ui.ios.IosSheet
import jp.sellira.sellerlens.ui.ios.IosSpinner
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.ios.LocalIosRowPadding
import jp.sellira.sellerlens.ui.ios.iosBarBand
import jp.sellira.sellerlens.ui.ios.iosDividerInset
import jp.sellira.sellerlens.ui.settings.SettingsSubScreen
import jp.sellira.sellerlens.ui.theme.IosTheme

private val LOGIN_BUTTON_HEIGHT = 44.dp
private val Indigo = Color(0xFF6155F5)

/** 公式素材 login-with-amazon.png(195x46)の縦横比。 */
private const val LOGIN_BUTTON_ASPECT = 195f / 46f

/**
 * Amazon 連携画面。検索タブなどから開くときは下からのシート(iOS 版 RootTabView と同じく大きい題と「閉じる」)。
 * 閉じる操作(戻る・「閉じる」・引き下げ)は [onClose] に任せる。結果の案内(連携の完了・失敗)は RootScreen のダイアログが出す。
 */
@Composable
fun AmazonLinkScreen(container: AppContainer, onClose: () -> Unit) {
    IosSheet(onDismissRequest = onClose) {
        val scrollState = rememberScrollState()
        val scrolled by remember(scrollState) { derivedStateOf { scrollState.value > 0 } }
        val band = if (scrolled) iosBarBand(IosTheme.colors.isDark) else null
        IosNavBar(
            title = "",
            modifier = Modifier.background(band?.color ?: Color.Transparent).padding(top = 16.dp).sheetDragHandle(),
            band = band,
            leading = { IosCapsuleButton(stringResource(R.string.amazon_link_close), onClick = { dismiss() }) },
        )
        IosGroupedList(modifier = Modifier.weight(1f), scrollState = scrollState, bottomPadding = 35.dp) {
            IosText(
                stringResource(R.string.amazon_link_title),
                style = IosTheme.type.title.copy(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold),
                color = IosTheme.colors.label,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).semantics { heading() },
            )
            AmazonLinkSections(container, firstSpacing = 0.dp)
        }
    }
}

/** 設定タブの「Amazon連携」の行から進む下位の画面(iOS 版と同じく、下部タブは出たまま)。 */
@Composable
fun AmazonLinkSubScreen(container: AppContainer, onBack: () -> Unit, modifier: Modifier = Modifier) {
    SettingsSubScreen(stringResource(R.string.amazon_link_title), onBack, modifier) {
        AmazonLinkSections(container)
    }
}

/** 連携の操作のカードと、連携でできることのカード。接続テストの結果のダイアログもここで出す。 */
@Composable
private fun AmazonLinkSections(container: AppContainer, firstSpacing: Dp = 35.dp) {
    val viewModel: AmazonLinkViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                AmazonLinkViewModel(container.settings, container.apiClient, container.amazonLink) as T
        },
    )
    val status by viewModel.status.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTesting.collectAsStateWithLifecycle()
    val testResult by viewModel.testResult.collectAsStateWithLifecycle()
    val usable by container.settings.spApiLinkUsable.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = IosTheme.colors
    val padding = LocalIosRowPadding.current

    // 閉じる経路によらず、画面が消えたら接続テストの状態を捨てる。
    DisposableEffect(Unit) { onDispose { viewModel.onScreenClosed() } }

    IosSection(topSpacing = firstSpacing) {
        IosNoteRow(stringResource(R.string.amazon_link_intro), phraseBreak = true)

        Row(
            modifier = Modifier
                // iOS と同じく、下の線は状態の文字の左端から。
                .iosDividerInset(padding + LOGIN_BUTTON_HEIGHT * LOGIN_BUTTON_ASPECT + 12.dp)
                .fillMaxWidth()
                .padding(horizontal = padding, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Amazon 公式のボタン素材。色・形を加工しない(ブランド規約)。
            Image(
                painter = painterResource(R.drawable.login_with_amazon),
                contentDescription = stringResource(R.string.amazon_link_login_description),
                modifier = Modifier
                    .height(LOGIN_BUTTON_HEIGHT)
                    .aspectRatio(LOGIN_BUTTON_ASPECT)
                    .clickable(role = Role.Button) {
                        val url = viewModel.loginUrl()
                        if (url != null && !openInBrowser(context, url)) viewModel.onBrowserFailed()
                    },
            )
            Spacer(Modifier.width(12.dp))
            val (text, color) = when (status) {
                AmazonLinkStatus.RELINK_NEEDED -> R.string.amazon_link_status_relink to colors.orange
                AmazonLinkStatus.LINKED -> R.string.amazon_link_status_linked to colors.tint
                AmazonLinkStatus.UNLINKED -> R.string.amazon_link_status_unlinked to colors.secondaryLabel
            }
            IosText(
                text = stringResource(text),
                style = IosTheme.type.subheadline.copy(fontWeight = FontWeight.SemiBold),
                color = color,
            )
        }

        if (status == AmazonLinkStatus.RELINK_NEEDED) {
            IosNoteRow(stringResource(R.string.amazon_link_relink_note), color = colors.orange)
        }

        if (usable) {
            IosButtonRow(stringResource(R.string.amazon_link_unlink), onClick = viewModel::unlink, color = colors.red)
        }

        IosRow(
            label = stringResource(R.string.amazon_link_test),
            labelColor = if (isTesting) colors.tertiaryLabel else colors.tint,
            dimsWhenDisabled = false,
            enabled = !isTesting,
            onClick = viewModel::testConnection,
            trailing = if (isTesting) ({ IosSpinner() }) else null,
        )
    }

    // 見出しは付けない。「特典」という言い方は、連携すると有料機能が開くという誤解を招くため使わない。
    IosSection {
        BenefitBlock(
            icon = IosIcons.Bolt,
            iconColor = colors.orange,
            title = stringResource(R.string.amazon_link_speed_title),
            detail = stringResource(R.string.amazon_link_speed_detail),
        )
        BenefitBlock(
            icon = IosIcons.ShippingBoxFill,
            iconColor = Indigo,
            title = stringResource(R.string.amazon_link_features_title),
            detail = stringResource(R.string.amazon_link_features_detail),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    R.string.amazon_link_feature_restriction,
                    R.string.amazon_link_feature_listing,
                    R.string.amazon_link_feature_offers,
                ).forEach { FeatureLine(stringResource(it)) }
            }
        }
    }

    testResult?.let { result ->
        IosAlert(
            title = result.title,
            message = result.message,
            buttons = listOf(IosAlertButton(stringResource(R.string.amazon_link_ok), onClick = viewModel::dismissTestResult)),
            onDismissRequest = viewModel::dismissTestResult,
        )
    }
}

@Composable
private fun BenefitBlock(
    icon: ImageVector,
    iconColor: Color,
    title: String,
    detail: String,
    extra: @Composable () -> Unit = {},
) {
    val colors = IosTheme.colors
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = LocalIosRowPadding.current, vertical = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // 稲妻は iOS と同じ細い幅(左右の余白つき)、箱は 22dp。
            val iconModifier = if (icon == IosIcons.Bolt) {
                Modifier.padding(start = (7f / 3).dp, end = 2.5.dp).size(icon.defaultWidth, icon.defaultHeight)
            } else {
                Modifier.size(22.dp)
            }
            Icon(icon, contentDescription = null, tint = iconColor, modifier = iconModifier)
            IosText(
                title,
                style = IosTheme.type.body.copy(fontWeight = FontWeight.SemiBold),
                color = colors.label,
                modifier = Modifier.weight(1f),
            )
        }
        // iOS の和文は約1%広い。折り返しの位置を合わせるため右を少し狭める。
        IosText(detail, style = IosTheme.type.subheadline, color = colors.secondaryLabel, modifier = Modifier.padding(end = 9.dp))
        extra()
    }
}

@Composable
private fun FeatureLine(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Icon(IosIcons.CheckmarkThin, contentDescription = null, tint = IosTheme.colors.green, modifier = Modifier.padding(top = 2.dp).size(14.dp))
        IosText(text, style = IosTheme.type.subheadline, color = IosTheme.colors.label, modifier = Modifier.weight(1f))
    }
}
