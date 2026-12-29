package jp.sellira.sellerlens.debuggallery

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme

/** 字幅の確認用。1行ごとの幅(dp)を logcat の IosType に出す。 */
@Composable
fun TypePage() {
    val type = IosTheme.type
    val density = LocalDensity.current.density
    val samples = listOf(
        "購入を復元", "バイブレーション", "Amazon連携", "Keepa連携", "5,000件以降の履歴は古い順に削除されます",
        "検索日:12/29 13:57", "新品:¥2680(出品者12人)", "450ml 真空断熱", "仕入れ額 (円)", "出品説明文テンプレート",
        "アラートを有効にする", "Amazon", "0123456789", "履歴データを全て削除します。この操作は",
        "Proで使えるようになります", "（円）「価格」、月/日、JANで検索",
        "円（円）円", "円「価」円", "円。」円", "円）「円", "（円）", "円、円", "円。円",
        "スキャン・検索が無制限(無料は1日5回まで)", "OCR(ISBN/JAN文字認識)スキャンが無制限", "Keepa価格推移グラフが無制限",
        "オファー一覧(送料込・最安順)をフル表示", "Amazon出品制限警告の表示(Amazon連携時)", "アプリから出品登録(Amazon連携時)",
        "仕入れリスト・利益アラートが使い放題", "タイトル、月/日、JANで検索",
    )
    val styles = listOf(
        "17/400" to type.body, "17/600" to type.headline, "17/700" to type.body.copy(fontWeight = FontWeight.Bold),
        "15/400" to type.subheadline, "13/400" to type.footnote, "12/400" to type.caption,
        "10/600" to type.caption.copy(fontSize = type.caption.fontSize * 10 / 12, fontWeight = FontWeight.SemiBold),
    )
    Column(Modifier.fillMaxSize().background(IosTheme.colors.card).padding(start = 16.dp, top = 40.dp)) {
        samples.forEach { text ->
            IosText(text, type.body, color = IosTheme.colors.label, maxLines = 1)
        }
        listOf(type.body, type.headline, type.body.copy(fontWeight = FontWeight.Bold)).forEach {
            IosText("購入を復元 検索履歴を削除", it, color = IosTheme.colors.label)
        }
        // 画面には出さずに幅だけ測る。
        Column(Modifier.padding(top = 2000.dp)) {
            styles.forEach { (name, style) ->
                samples.forEach { text ->
                    IosText(text, style, maxLines = 1, onTextLayout = { Log.i("IosType", "$name\t${it.size.width / density}\t$text") })
                }
            }
        }
    }
}
