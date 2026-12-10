package jp.sellira.sellerlens.ui.common

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * 利益アラートの振動(0.5 秒を 0.2 秒空けて 2 回)。スキャン成功の短い振動とは別。
 * 振動機能の無い端末や、振動を始められなかったときは何もしない。
 */
fun vibrateProfitAlert(context: Context) {
    try {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        if (vibrator == null || !vibrator.hasVibrator()) return
        vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 200, 500), -1))
    } catch (_: Exception) {
        // 振動を出せなくてもアラートの枠は出ているので、黙って何もしない。
    }
}
