package jp.sellira.sellerlens.ui.common

import android.app.Activity
import com.google.android.play.core.ktx.launchReview
import com.google.android.play.core.ktx.requestReview
import com.google.android.play.core.review.ReviewManagerFactory
import kotlinx.coroutines.CancellationException

/**
 * Google Play のアプリ内レビューを依頼する。実際に表示するかは Play の判断(表示されないこともある)。
 * Play ストアが無い端末などで失敗しても何もしない。設定の「レビューを書く」など、ボタンからは呼ばない。
 */
suspend fun launchInAppReview(activity: Activity) {
    try {
        val manager = ReviewManagerFactory.create(activity)
        val info = manager.requestReview()
        manager.launchReview(activity, info)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // 依頼の失敗は利用者に見せない。
    }
}
