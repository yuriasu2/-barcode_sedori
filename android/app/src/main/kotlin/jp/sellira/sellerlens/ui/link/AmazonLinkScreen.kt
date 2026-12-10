package jp.sellira.sellerlens.ui.link

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.ui.common.openInBrowser
import jp.sellira.sellerlens.ui.notice.WarningColor

/** 公式素材 login-with-amazon.png(195x46)の縦横比。 */
private const val LOGIN_BUTTON_ASPECT = 195f / 46f

/**
 * Amazon 連携画面。ペイウォールと同じく画面全体を覆う [Dialog] で出す。閉じる操作(戻る・「閉じる」)は
 * [onClose] に任せる。結果の案内(連携の完了・失敗)は RootScreen のダイアログが出す。
 */
@Composable
fun AmazonLinkScreen(container: AppContainer, onClose: () -> Unit) {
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

    // 閉じる経路(戻る・「閉じる」・onDismissRequest)によらず、画面が消えたら接続テストの状態を捨てる。
    DisposableEffect(Unit) { onDispose { viewModel.onScreenClosed() } }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val view = LocalView.current
        val dark = isSystemInDarkTheme()
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            window.setDimAmount(0f)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.amazon_link_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onClose) { Text(stringResource(R.string.amazon_link_close)) }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.amazon_link_intro),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        // Amazon 公式のボタン素材。色・形を加工しない(ブランド規約)。
                        Image(
                            painter = painterResource(R.drawable.login_with_amazon),
                            contentDescription = stringResource(R.string.amazon_link_login_description),
                            modifier = Modifier
                                .height(44.dp)
                                .aspectRatio(LOGIN_BUTTON_ASPECT)
                                .clickable(role = Role.Button) {
                                    val url = viewModel.loginUrl()
                                    if (url != null && !openInBrowser(context, url)) viewModel.onBrowserFailed()
                                },
                        )
                        val (text, color) = when (status) {
                            AmazonLinkStatus.RELINK_NEEDED -> R.string.amazon_link_status_relink to WarningColor
                            AmazonLinkStatus.LINKED -> R.string.amazon_link_status_linked to MaterialTheme.colorScheme.primary
                            AmazonLinkStatus.UNLINKED -> R.string.amazon_link_status_unlinked to MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(
                            text = stringResource(text),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = color,
                        )
                    }

                    if (status == AmazonLinkStatus.RELINK_NEEDED) {
                        Text(
                            text = stringResource(R.string.amazon_link_relink_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = WarningColor,
                        )
                    }

                    if (usable) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Button, onClick = viewModel::unlink),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.amazon_link_unlink),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(enabled = !isTesting, role = Role.Button, onClick = viewModel::testConnection),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.amazon_link_test),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = if (isTesting) 0.38f else 1f),
                            modifier = Modifier.weight(1f),
                        )
                        if (isTesting) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }

                    HorizontalDivider()

                    // 見出しは付けない。「特典」という言い方は、連携すると有料機能が開くという誤解を招くため使わない。
                    BenefitBlock(
                        icon = Icons.Filled.Bolt,
                        iconColor = WarningColor,
                        title = stringResource(R.string.amazon_link_speed_title),
                        detail = stringResource(R.string.amazon_link_speed_detail),
                    )
                    BenefitBlock(
                        icon = Icons.Filled.Inventory2,
                        iconColor = Color(0xFF5856D6),
                        title = stringResource(R.string.amazon_link_features_title),
                        detail = stringResource(R.string.amazon_link_features_detail),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
                            listOf(
                                R.string.amazon_link_feature_restriction,
                                R.string.amazon_link_feature_listing,
                                R.string.amazon_link_feature_offers,
                            ).forEach { FeatureLine(stringResource(it)) }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }

        testResult?.let { result ->
            AlertDialog(
                onDismissRequest = viewModel::dismissTestResult,
                title = { Text(result.title) },
                text = { Text(result.message) },
                confirmButton = {
                    TextButton(onClick = viewModel::dismissTestResult) { Text(stringResource(R.string.amazon_link_ok)) }
                },
            )
        }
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, tint = iconColor)
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        extra()
    }
}

@Composable
private fun FeatureLine(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Filled.Check, contentDescription = null, tint = Color(0xFF34C759), modifier = Modifier.size(18.dp).padding(top = 2.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
    }
}
