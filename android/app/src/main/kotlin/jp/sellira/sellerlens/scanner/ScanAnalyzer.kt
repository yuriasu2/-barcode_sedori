package jp.sellira.sellerlens.scanner

import android.graphics.Matrix
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.mlkit.vision.MlKitAnalyzer
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import jp.sellira.sellerlens.BuildConfig
import java.util.concurrent.Executor

/** 検出した1件。[box] は PreviewView 基準の座標(取れなかったときは null)。 */
class DetectedCode(val code: String, val box: Rect?)

/**
 * バーコード用と OCR 用の2つの [MlKitAnalyzer] を持つ解析器。カメラへは1度だけ渡し、モードの切替は
 * [isOcrMode] の書き換えだけで行う(解析器を作り直すと座標変換の行列が届かず、次のレイアウト変更まで
 * 全フレームが捨てられるため)。選ばれていない側の検出器は動かさない。
 * [onFound] は [callbackExecutor](メイン)で、検出した件と、それが OCR の結果かどうかを受ける。
 * 検出した値・認識した文字列はログに出さない。
 *
 * 「同時に1件」は CameraX の既定(KEEP_ONLY_LATEST)が、前の画像が閉じるまで次を渡さないことで保証される。
 */
class ScanAnalyzer(
    callbackExecutor: Executor,
    initialOcrMode: Boolean,
    private val onFound: (found: List<DetectedCode>, isOcr: Boolean) -> Unit,
    nowMillis: () -> Long = SystemClock::elapsedRealtime,
) : ImageAnalysis.Analyzer {

    @Volatile
    var isOcrMode: Boolean = initialOcrMode

    @Volatile
    private var closed = false

    private val throttle = FrameThrottle(OCR_INTERVAL_MILLIS, nowMillis)
    private val debugLog = if (BuildConfig.DEBUG) DebugResultLog(nowMillis) else null

    private val barcodeScanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_UPC_A, Barcode.FORMAT_EAN_8)
            .build(),
    )
    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private val barcodeAnalyzer = MlKitAnalyzer(
        listOf(barcodeScanner),
        ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED,
        callbackExecutor,
    ) { result ->
        debugLog?.count("BARCODE")
        if (closed || isOcrMode) return@MlKitAnalyzer
        val barcodes = result.getValue(barcodeScanner) ?: return@MlKitAnalyzer
        val found = barcodes.mapNotNull { barcode ->
            val symbology = when (barcode.format) {
                Barcode.FORMAT_EAN_13 -> BarcodeSymbology.EAN_13
                Barcode.FORMAT_UPC_A -> BarcodeSymbology.UPC_A
                Barcode.FORMAT_EAN_8 -> BarcodeSymbology.EAN_8
                else -> return@mapNotNull null
            }
            BarcodeNormalizer.normalize(barcode.rawValue, symbology)
                ?.let { DetectedCode(it, barcode.boundingBox) }
        }
        if (found.isNotEmpty()) onFound(found, false)
    }

    /** 文字認識(ラテン文字・同梱版)。行の順に調べ、最初にコードが取れた行で確定する。 */
    private val ocrAnalyzer = MlKitAnalyzer(
        listOf(textRecognizer),
        ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED,
        callbackExecutor,
    ) { result ->
        debugLog?.count("OCR")
        if (closed || !isOcrMode) return@MlKitAnalyzer
        val text = result.getValue(textRecognizer) ?: return@MlKitAnalyzer
        for (block in text.textBlocks) {
            for (line in block.lines) {
                val code = OcrCodeExtractor.extractCode(line.text) ?: continue
                onFound(listOf(DetectedCode(code, line.boundingBox)), true)
                return@MlKitAnalyzer
            }
        }
    }

    override fun analyze(image: ImageProxy) {
        if (closed) {
            image.close()
            return
        }
        val ocr = isOcrMode
        // OCR は 0.3 秒に1回まで。捨てるフレームは自分で閉じる。
        if (ocr && !throttle.tryAcquire()) {
            image.close()
            return
        }
        try {
            (if (ocr) ocrAnalyzer else barcodeAnalyzer).analyze(image)
        } catch (e: RuntimeException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "analyze failed: ${e.javaClass.name}")
            image.close()
        }
    }

    override fun getDefaultTargetResolution(): Size? = barcodeAnalyzer.defaultTargetResolution

    override fun getTargetCoordinateSystem(): Int = ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED

    /** 行列は両方へ渡す(どちらのモードでも、切替の直後から座標変換が効くように)。 */
    override fun updateTransform(matrix: Matrix?) {
        barcodeAnalyzer.updateTransform(matrix)
        ocrAnalyzer.updateTransform(matrix)
    }

    /** 以降のフレームを処理せず、両方の ML Kit クライアントを閉じる。 */
    fun close() {
        closed = true
        barcodeScanner.close()
        textRecognizer.close()
    }

    /** デバッグビルドだけ。結果コールバックの回数(件数のみ)を、1秒に1回までログに出す。 */
    private class DebugResultLog(private val nowMillis: () -> Long) {
        private var barcode = 0
        private var ocr = 0
        private var lastLogged = 0L

        fun count(mode: String) {
            if (mode == "OCR") ocr++ else barcode++
            val now = nowMillis()
            if (now - lastLogged >= 1000) {
                lastLogged = now
                Log.d(TAG, "mode=$mode results=${if (mode == "OCR") ocr else barcode}")
            }
        }
    }

    private companion object {
        const val TAG = "ScanAnalyzer"
        const val OCR_INTERVAL_MILLIS = 300L
    }
}
