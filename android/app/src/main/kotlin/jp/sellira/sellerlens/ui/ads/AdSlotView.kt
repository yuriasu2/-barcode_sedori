package jp.sellira.sellerlens.ui.ads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.sellira.sellerlens.AppContainer
import jp.sellira.sellerlens.ads.AdsConfigStore
import jp.sellira.sellerlens.models.AdSlot

/**
 * サーバーの設定にしたがって広告を1枠ぶん置く。出さないとき(枠なし・Pro・購入の確認待ち・読めない画像)は何も置かず、高さも 0。
 * AdMob の枠は常にアダプティブバナー(`size` と `fixedHeight` は使わない)。
 */
@Composable
fun AdSlotView(
    slotId: String,
    container: AppContainer,
    modifier: Modifier = Modifier,
    fixedHeight: Dp? = null,
) {
    val slots by container.adsConfig.slots.collectAsStateWithLifecycle()
    // Pro のとき、および起動直後の購入の確認が済むまでは、枠ごと置かない。
    val adsAllowed by container.adsAllowed.collectAsStateWithLifecycle()
    val slot = AdsConfigStore.visibleSlot(slots, slotId, isPro = !adsAllowed) ?: return
    when (slot) {
        is AdSlot.Custom -> if (AdsConfigStore.isRenderable(slot.slot)) {
            CustomAdBanner(
                slotId = slotId,
                custom = slot.slot,
                adsConfig = container.adsConfig,
                modifier = modifier,
                fixedHeight = fixedHeight,
            )
        }
        // アプリ ID が無い(未設定のリリース)ときは何も置かない(空の枠を残さない)。
        is AdSlot.AdMob -> if (container.adsRuntime.isConfigured) {
            AdMobBanner(
                unitId = slot.slot.unitId,
                runtime = container.adsRuntime,
                modifier = modifier,
            )
        }
    }
}
