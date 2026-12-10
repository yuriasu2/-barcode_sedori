package jp.sellira.sellerlens.ui.ads

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.libraries.ads.mobile.sdk.banner.AdSize
import com.google.android.libraries.ads.mobile.sdk.banner.AdView
import com.google.android.libraries.ads.mobile.sdk.banner.BannerAd
import com.google.android.libraries.ads.mobile.sdk.banner.BannerAdRequest
import com.google.android.libraries.ads.mobile.sdk.common.AdLoadCallback
import com.google.android.libraries.ads.mobile.sdk.common.LoadAdError
import jp.sellira.sellerlens.ads.AdaptiveBannerLayout
import jp.sellira.sellerlens.ads.AdsRuntime

/** プレビューなど SDK を動かさない場面で確保する高さ(アダプティブバナーの標準的な高さ)。 */
private const val PLACEHOLDER_HEIGHT_DP = 50

/**
 * AdMob のアダプティブバナー。枠の幅からバナーの大きさを決め、読み込む前からその高さを確保する(跳ねない)。
 * `unitId` か幅が変わったら作り直す。読み込みは初期化の後に1回。読み込めなかったときは何も出さず、高さはそのまま。
 */
@Composable
fun AdMobBanner(
    unitId: String,
    runtime: AdsRuntime,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val inspecting = LocalInspectionMode.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val widthDp = AdaptiveBannerLayout.widthDp(maxWidth.value)
        key(unitId, widthDp) {
            if (inspecting) {
                Box(Modifier.fillMaxWidth().height(PLACEHOLDER_HEIGHT_DP.dp))
            } else {
                // 現在の向きに合わせた、固定の高さのアダプティブバナー(高さは最大でも約 90dp)。
                // 新しい getLargeAnchoredAdaptiveBannerAdSize は高さが最大 150dp になり、検索タブのカメラを潰すので使わない。
                @Suppress("DEPRECATION")
                val adSize = remember(widthDp) {
                    AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, widthDp)
                }
                val adView = remember { AdView(context) }
                Box(
                    modifier = Modifier.fillMaxWidth().height(adSize.height.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AndroidView(factory = { adView }, modifier = Modifier.wrapContentSize())
                }
                LaunchedEffect(Unit) {
                    // 初期化に失敗したときは読み込まない。
                    if (!runtime.awaitInitialized()) return@LaunchedEffect
                    adView.loadAd(
                        BannerAdRequest.Builder(unitId, adSize).build(),
                        object : AdLoadCallback<BannerAd> {
                            override fun onAdLoaded(ad: BannerAd) = Unit
                            override fun onAdFailedToLoad(adError: LoadAdError) = Unit
                        },
                    )
                }
                DisposableEffect(Unit) { onDispose { adView.destroy() } }
            }
        }
    }
}
