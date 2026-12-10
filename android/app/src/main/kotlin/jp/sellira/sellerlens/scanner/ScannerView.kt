package jp.sellira.sellerlens.scanner

import android.os.SystemClock
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

/** 緑の枠 1 回分。同じ位置でも新しい検出なら表示を延ばせるよう、値ではなく参照で区別する。 */
private class Highlight(val boxes: List<android.graphics.Rect>, val expandDp: Int)

private val HighlightGreen = Color(0xFF34C759)
private const val HIGHLIGHT_MILLIS = 600L

/**
 * 背面カメラの映像(枠いっぱいに拡大して切り抜く)と、バーコード/OCR の検出。
 * [isActive] かつ画面が前面(RESUMED)のときだけカメラを動かし、外れたら止める。
 * ピンチでのズームは無効、タップでピント合わせは有効。[onDetected] はメインスレッドで呼ぶ。
 * 検出した値はログに出さない。
 */
@Composable
fun ScannerView(
    isActive: Boolean,
    isOcrMode: Boolean,
    onDetected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    val running = isActive && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val currentOnDetected by rememberUpdatedState(onDetected)
    var highlight by remember { mutableStateOf<Highlight?>(null) }

    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            isPinchToZoomEnabled = false
            isTapToFocusEnabled = true
        }
    }

    // 解析スレッド(1本)。画面を離れるときに止める。結果は MlKitAnalyzer がメインへ渡す。
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }

    // モードごとに解析器を作り直す。切り替えるとき・離れるときに古い方を確実に閉じる。
    DisposableEffect(controller, isOcrMode) {
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val onFound: (List<DetectedCode>) -> Unit = { found ->
            highlight = Highlight(found.mapNotNull { it.box }, if (isOcrMode) 6 else 0)
            for (item in found) currentOnDetected(item.code)
        }
        val analyzer = if (isOcrMode) {
            ScanAnalyzer.ocr(mainExecutor, SystemClock::elapsedRealtime, onFound)
        } else {
            ScanAnalyzer.barcode(mainExecutor, onFound)
        }
        controller.setImageAnalysisAnalyzer(analysisExecutor, analyzer)
        onDispose {
            controller.clearImageAnalysisAnalyzer()
            analyzer.close()
            highlight = null
        }
    }

    // カメラを動かす条件を外れたら止める(カメラを掴みっぱなしにしない)。
    DisposableEffect(controller, running, lifecycleOwner) {
        if (running) controller.bindToLifecycle(lifecycleOwner)
        onDispose { controller.unbind() }
    }

    LaunchedEffect(highlight) {
        if (highlight != null) {
            delay(HIGHLIGHT_MILLIS)
            highlight = null
        }
    }

    // 拡大して切り抜く映像が枠の外へはみ出さないよう、枠で切る。
    Box(modifier.clipToBounds()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PreviewView(ctx).apply {
                    // スクロールする画面に入るので、SurfaceView ではなく TextureView を使う。
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    this.controller = controller
                }
            },
            onRelease = { it.controller = null },
        )
        Canvas(Modifier.fillMaxSize()) {
            val current = highlight ?: return@Canvas
            val expand = current.expandDp.dp.toPx()
            for (box in current.boxes) {
                drawRoundRect(
                    color = HighlightGreen,
                    topLeft = Offset(box.left - expand, box.top - expand),
                    size = Size(box.width() + expand * 2, box.height() + expand * 2),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = Stroke(width = 3.dp.toPx()),
                )
            }
        }
    }
}
