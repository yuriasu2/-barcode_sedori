package jp.sellira.sellerlens.ads

/**
 * アダプティブバナーへ渡す広告枠の幅(dp)を整える。レイアウトが決まる前の 0・負・非有限の値を SDK へ渡さない。
 * iOS の `AdaptiveBannerLayout` に合わせ、有限でない・1 未満は 1、ほかは小数を切り捨てる。
 */
object AdaptiveBannerLayout {
    fun widthDp(availableWidthDp: Float): Int {
        if (!availableWidthDp.isFinite()) return 1
        return maxOf(1, availableWidthDp.toInt())
    }
}
