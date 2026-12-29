package jp.sellira.sellerlens.debuggallery

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.ios.*
import jp.sellira.sellerlens.ui.theme.IosTheme
import jp.sellira.sellerlens.ui.theme.SellerLensTheme

/**
 * 共通部品を並べた確認用の画面(デバッグビルドだけ)。起動引数 page で選ぶ:
 * settings / alertSettings / alert / alertOne / list / sheet / misc。iOS の実画面(状態バー 62pt)と重ねて比べられるように、中身は上から 62dp で始める。
 */
class IosGalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val page = intent.getStringExtra("page") ?: "settings"
        setContent {
            SellerLensTheme { Gallery(page) }
        }
    }
}

@Composable
private fun Gallery(page: String) {
    val inset = iosTabBarInsetHeight()
    var tab by remember {
        mutableIntStateOf(if (page == "list") 2 else if (page == "misc") 0 else 3)
    }
    CompositionLocalProvider(LocalTabBarInset provides inset) {
        val grouped = page != "list" && page != "misc"
        Surface(
            Modifier.fillMaxSize(),
            color = if (grouped) IosTheme.colors.groupedBackground else IosTheme.colors.background,
            contentColor = IosTheme.colors.label,
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().padding(top = 62.dp)) {
                    when (page) {
                        "alertSettings" -> AlertSettingsPage()
                        "list" -> ListPage()
                        "misc" -> MiscPage()
                        else -> SettingsPage()
                    }
                }
                IosTabBar(
                    items = listOf(
                        IosTabItem("検索", IosIcons.BarcodeViewfinder),
                        IosTabItem("履歴", IosIcons.ShippingBoxFill),
                        IosTabItem("仕入れ", IosIcons.CartFill),
                        IosTabItem("設定", IosIcons.GearFill),
                    ),
                    selected = tab,
                    onSelect = { tab = it },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
        if (page == "alert") {
            IosAlert(
                title = "検索履歴を削除しますか？",
                message = "履歴データを全て削除します。この操作は取り消せません。実行しますか？",
                buttons = listOf(
                    IosAlertButton("削除する", IosAlertRole.Destructive) {},
                    IosAlertButton("キャンセル", IosAlertRole.Cancel) {},
                ),
                onDismissRequest = {},
            )
        }
        if (page == "alertOne") {
            IosAlert(compact = true, title = "選択した1件を削除しますか?", buttons = listOf(IosAlertButton("削除", IosAlertRole.Destructive) {}), onDismissRequest = {})
        }
        if (page == "sheet") SheetPage()
        if (page == "type") TypePage()
    }
}

@Composable
private fun SettingsPage() {
    var vibration by remember { mutableStateOf(true) }
    IosGroupedList {
        IosSection(header = "プラン", topSpacing = 0.dp) {
            IosRow(
                "現在のプラン",
                trailing = {
                    Icon(IosIcons.CheckmarkSealFill, contentDescription = null, tint = IosTheme.colors.green, modifier = Modifier.padding(end = 4.dp))
                    Text("Pro", style = IosTheme.type.body, color = IosTheme.colors.green)
                },
            )
            IosButtonRow("購入を復元", onClick = {})
        }
        IosSection(header = "連携") {
            IosNavRow("Amazon連携", onClick = {})
            IosNavRow("Keepa連携", onClick = {})
        }
        IosSection(header = "検索") {
            IosNavRow("リンクボタン設定", onClick = {})
            IosNavRow("アラート設定", onClick = {})
            IosToggleRow("バイブレーション", vibration, { vibration = it })
            IosButtonRow("検索履歴を削除", onClick = {}, color = IosTheme.colors.red)
            IosNoteRow("5,000件以降の履歴は古い順に削除されます")
        }
        IosSection(header = "出品") {
            IosNavRow("出品説明文テンプレート", onClick = {})
            IosNavRow("SKUフォーマット", onClick = {})
            IosToggleRow("FBAを利用", false, {})
        }
    }
}

@Composable
private fun AlertSettingsPage() {
    var rank by remember { mutableStateOf("100,000") }
    Column {
        IosNavBar("アラート設定", onBack = {}, backDescription = "戻る")
        IosGroupedList {
            IosSection {
                IosToggleRow("アラートを有効にする", false, {})
                IosToggleRow("バイブレーションを有効にする", true, {}, enabled = false)
            }
            IosSection(header = "ランキング") {
                IosToggleRow("ランキングを必要条件", false, {}, enabled = false)
                IosTextFieldRow(rank, { rank = it }, label = "順位", suffix = "位以内")
            }
            IosSection(header = "粗利益") {
                IosToggleRow("粗利益を必要条件", false, {}, enabled = false)
                IosTextFieldRow("0", {}, label = "仕入れ額(円)")
                IosTextFieldRow("300", {}, label = "粗利額", suffix = "円以上")
            }
            IosSection(header = "出品者数", footer = "0を指定した側は判定しない") {
                IosToggleRow("出品者数を必要条件", false, {}, enabled = false)
                IosTextFieldRow("10", {}, label = "新品", suffix = "人以下")
                IosTextFieldRow("", {}, label = "中古", placeholder = "0", suffix = "人以下")
            }
        }
    }
}

@Composable
private fun ListPage() {
    var segment by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    Column {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IosSearchField(query, { query = it }, "タイトル、月/日、JANで検索", Modifier.weight(1f), clearDescription = "消す")
            Spacer(Modifier.width(8.dp))
            IosTextButton("選択", onClick = {})
        }
        // 検索欄の行は文字ボタンに合わせて 44 の高さになるので、その分(3)を引く。
        IosSegmentedControl(listOf("未出品", "出品済み"), segment, { segment = it }, Modifier.padding(start = 16.dp, end = 16.dp, top = 5.dp))
        Spacer(Modifier.height(16.dp))
        IosDivider(startPadding = 78.dp, endPadding = 16.dp)
    }
}

@Composable
private fun SheetPage() {
    var open by remember { mutableStateOf(true) }
    if (!open) return
    IosSheet(onDismissRequest = { open = false }) {
        IosNavBar(
            "仕入れ内容",
            modifier = Modifier.sheetDragHandle().padding(top = 16.dp),
            leading = { IosCapsuleButton("キャンセル", onClick = { dismiss() }) },
            trailing = { IosCircleButton(IosIcons.Checkmark, "保存", onClick = {}, tint = IosTheme.colors.green) },
            showsDivider = true,
        )
        IosGroupedList(Modifier.weight(1f).imePadding(), bottomPadding = 35.dp) {
            var quantity by remember { mutableIntStateOf(1) }
            var memo by remember { mutableStateOf("") }
            IosSection(header = "出品内容") {
                IosRow("出品価格", trailing = { Text("1,780円", style = IosTheme.type.body) })
                IosTextFieldRow("", {}, label = "仕入れ価格", placeholder = "仕入れ価格", suffix = "円", suffixColor = IosTheme.colors.label, suffixSpacing = 0.dp)
                IosRow(
                    "コンディション",
                    trailing = {
                        Text("非常に良い", style = IosTheme.type.body, color = IosTheme.colors.secondaryLabel)
                        Icon(IosIcons.ChevronUpDown, contentDescription = null, tint = IosTheme.colors.secondaryLabel)
                    },
                    onClick = {},
                )
                IosRow(
                    "数量: $quantity",
                    trailing = { IosStepper({ quantity-- }, { quantity++ }, "減らす", "増やす", decrementEnabled = quantity > 1) },
                )
                IosToggleRow("FBAを利用", false, {})
            }
            IosSection(header = "仕入れ情報") {
                IosRow("仕入先", trailing = { Text("未選択", style = IosTheme.type.body, color = IosTheme.colors.secondaryLabel) }, showsChevron = true)
                IosTextFieldRow(memo, { memo = it }, placeholder = "メモ")
            }
        }
    }
}

@Composable
private fun MiscPage() {
    var menu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf("新品") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        val icons = listOf(
            IosIcons.BarcodeViewfinder, IosIcons.ShippingBoxFill, IosIcons.ShippingBox, IosIcons.CartFill,
            IosIcons.CartBadgePlus, IosIcons.GearFill, IosIcons.ChartLineUptrend, IosIcons.BarcodeSmall,
            IosIcons.Magnifier, IosIcons.ChevronRight, IosIcons.ChevronLeft, IosIcons.ChevronUpDown,
            IosIcons.Checkmark, IosIcons.CheckmarkCircleFill, IosIcons.CheckmarkSealFill, IosIcons.Trash,
            IosIcons.TableCells, IosIcons.Certificate, IosIcons.PlusCircle, IosIcons.Plus, IosIcons.Lock,
            IosIcons.Bolt, IosIcons.Warning, IosIcons.ArrowUpRight,
        )
        icons.chunked(6).forEach { row ->
            Row {
                row.forEach {
                    Box(Modifier.width(60.dp).height(48.dp), contentAlignment = Alignment.Center) {
                        Icon(it, contentDescription = null, tint = IosTheme.colors.tint)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("太字の確認 Regular 400 仕入れ履歴", style = IosTheme.type.body)
        Text("太字の確認 SemiBold 600 仕入れ履歴", style = IosTheme.type.headline)
        Text("太字の確認 Bold 700 仕入れ履歴", style = IosTheme.type.title2)
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IosSpinner()
            Spacer(Modifier.width(16.dp))
            IosCapsuleButton("キャンセル", onClick = {})
            Spacer(Modifier.width(16.dp))
            IosCircleButton(IosIcons.Checkmark, "保存", onClick = {}, tint = IosTheme.colors.green)
            Spacer(Modifier.width(16.dp))
            Box(Modifier.background(IosTheme.colors.background)) {
                IosTextButton("メニュー: $selected", onClick = { menu = true })
                IosMenu(menu, { menu = false }) {
                    listOf("新品", "ほぼ新品", "非常に良い", "良い", "可").forEach {
                        IosMenuItem(it, onClick = { selected = it; menu = false }, selected = it == selected)
                    }
                }
            }
        }
    }
}
