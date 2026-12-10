package jp.sellira.sellerlens.scanner

import android.graphics.Matrix
import android.graphics.Rect
import android.util.Size
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.mlkit.vision.MlKitAnalyzer
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** 検出した1件。[box] は PreviewView 基準の座標(取れなかったときは null)。 */
class DetectedCode(val code: String, val box: Rect?)

/**
 * バーコード用または OCR 用の解析器。1つの解析器は片方のモードだけを動かす(モードを切り替えるときは
 * 古い解析器を [close] して作り直す)。[onFound] は [callbackExecutor](メイン)で呼ばれる。
 * 検出した値・認識した文字列はログに出さない。
 */
class ScanAnalyzer private constructor(
    private val delegate: MlKitAnalyzer,
    private val throttle: FrameThrottle?,
    private val inFlight: AtomicBoolean,
    private val closeDetector: () -> Unit,
) : ImageAnalysis.Analyzer {

    @Volatile
    private var closed = false

    override fun analyze(image: ImageProxy) {
        if (closed) {
            image.close()
            return
        }
        if (throttle != null) {
            // OCR: 0.3 秒に1回まで、同時に1件だけ。
            if (inFlight.get() || !throttle.tryAcquire()) {
                image.close()
                return
            }
            inFlight.set(true)
        }
        try {
            delegate.analyze(image)
        } catch (e: RuntimeException) {
            inFlight.set(false)
            image.close()
        }
    }

    override fun getDefaultTargetResolution(): Size? = delegate.defaultTargetResolution

    override fun getTargetCoordinateSystem(): Int = delegate.targetCoordinateSystem

    override fun updateTransform(matrix: Matrix?) = delegate.updateTransform(matrix)

    /** 以降のフレームを処理せず、ML Kit のクライアントを閉じる。 */
    fun close() {
        closed = true
        closeDetector()
    }

    companion object {
        private const val OCR_INTERVAL_MILLIS = 300L

        /** EAN-13 と UPC-A だけを読む。正規化に通ったコードごとに [onFound] を呼ぶ。 */
        fun barcode(callbackExecutor: Executor, onFound: (List<DetectedCode>) -> Unit): ScanAnalyzer {
            val options = BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_UPC_A)
                .build()
            val scanner = BarcodeScanning.getClient(options)
            lateinit var self: ScanAnalyzer
            val delegate = MlKitAnalyzer(
                listOf(scanner),
                ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED,
                callbackExecutor,
            ) { result ->
                if (self.closed) return@MlKitAnalyzer
                val barcodes = result.getValue(scanner) ?: return@MlKitAnalyzer
                val found = barcodes.mapNotNull { barcode ->
                    val symbology = when (barcode.format) {
                        Barcode.FORMAT_EAN_13 -> BarcodeSymbology.EAN_13
                        Barcode.FORMAT_UPC_A -> BarcodeSymbology.UPC_A
                        else -> return@mapNotNull null
                    }
                    BarcodeNormalizer.normalize(barcode.rawValue, symbology)
                        ?.let { DetectedCode(it, barcode.boundingBox) }
                }
                if (found.isNotEmpty()) onFound(found)
            }
            self = ScanAnalyzer(delegate, null, AtomicBoolean(false)) { scanner.close() }
            return self
        }

        /** 文字認識(ラテン文字・同梱版)。行の順に調べ、最初にコードが取れた行で確定する。 */
        fun ocr(
            callbackExecutor: Executor,
            nowMillis: () -> Long,
            onFound: (List<DetectedCode>) -> Unit,
        ): ScanAnalyzer {
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val inFlight = AtomicBoolean(false)
            lateinit var self: ScanAnalyzer
            val delegate = MlKitAnalyzer(
                listOf(recognizer),
                ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED,
                callbackExecutor,
            ) { result ->
                inFlight.set(false)
                if (self.closed) return@MlKitAnalyzer
                val text = result.getValue(recognizer) ?: return@MlKitAnalyzer
                for (block in text.textBlocks) {
                    for (line in block.lines) {
                        val code = OcrCodeExtractor.extractCode(line.text) ?: continue
                        onFound(listOf(DetectedCode(code, line.boundingBox)))
                        return@MlKitAnalyzer
                    }
                }
            }
            self = ScanAnalyzer(delegate, FrameThrottle(OCR_INTERVAL_MILLIS, nowMillis), inFlight) { recognizer.close() }
            return self
        }
    }
}
