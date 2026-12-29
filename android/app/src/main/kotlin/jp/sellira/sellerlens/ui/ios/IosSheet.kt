package jp.sellira.sellerlens.ui.ios

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import jp.sellira.sellerlens.ui.common.LegacyInitialFocusEffect
import jp.sellira.sellerlens.ui.theme.IosTheme
import kotlin.math.max
import kotlinx.coroutines.launch

/** [IosSheet] の中身で使える操作。 */
interface IosSheetScope : ColumnScope {
    /** 下へ下げる動きのあとで閉じる(onDismissRequest を呼ぶ)。 */
    fun dismiss()

    /** 見出しに付ける。下へ引くと閉じる(dismissible のときだけ)。 */
    fun Modifier.sheetDragHandle(): Modifier
}

/**
 * 下から出るシート。画面全体の Dialog の中に、状態バーの下から描く(上の角 38、後ろを 20% 暗く)。
 * 下の端はナビゲーションバーの分だけ内側に置く。キーボードは中身の側で imePadding する
 * (仕入れフォームと同じく、スクロールの枠に付ける)。
 * [dismissible] が false なら、戻る操作・引き下げでは閉じない。
 * [underNavigationBar] が true なら下の端まで中身を描く(下のナビゲーションバーの余白は中身の側で付ける)。
 */
@Composable
fun IosSheet(
    onDismissRequest: () -> Unit,
    dismissible: Boolean = true,
    containerColor: Color = Color.Unspecified,
    underNavigationBar: Boolean = false,
    content: @Composable IosSheetScope.() -> Unit,
) {
    val currentDismiss by rememberUpdatedState(onDismissRequest)
    val scope = rememberCoroutineScope()
    // 0 = 出きった状態、1 = 画面の下。画面の作り直しでは出し直しの動きをしない。
    var shown by rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val hidden = remember { Animatable(if (shown) 0f else 1f) }
    var height by remember { mutableFloatStateOf(1f) }
    val close: () -> Unit = {
        scope.launch {
            hidden.animateTo(1f, tween(220))
            currentDismiss()
            // 閉じるのを呼び出し側が断ったときは戻す。
            hidden.animateTo(0f, tween(220))
        }
    }
    Dialog(
        onDismissRequest = { if (dismissible) close() },
        properties = DialogProperties(
            dismissOnBackPress = dismissible,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // Android 8・8.1 だけ。開いた時点で入力欄が勝手に入力状態になるのを防ぐ。
        LegacyInitialFocusEffect()
        LaunchedEffect(Unit) {
            shown = true
            hidden.animateTo(0f, tween(300))
        }
        val view = LocalView.current
        val dark = isSystemInDarkTheme()
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            window.setDimAmount(0f)
            window.setWindowAnimations(0)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        val colors = IosTheme.colors
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(Color.Black.copy(alpha = 0.2f * (1f - hidden.value))) }
                // 暗い部分のタップは下の画面に通さない。
                .pointerInput(Unit) {},
        ) {
            val minTop = with(LocalDensity.current) { 24.dp.roundToPx() }
            val top = max(WindowInsets.statusBars.union(WindowInsets.displayCutout).getTop(LocalDensity.current), minTop)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets(0, top, 0, 0))
                    .fillMaxSize()
                    .onSizeChanged { height = it.height.toFloat() }
                    .graphicsLayer { translationY = hidden.value * size.height }
                    .clip(RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp))
                    .background(containerColor.takeOrElse { colors.groupedBackground })
                    .windowInsetsPadding(
                        WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                            .only(if (underNavigationBar) WindowInsetsSides.Horizontal else WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ),
            ) {
                val velocityLimit = with(LocalDensity.current) { 800.dp.toPx() }
                val dragState = rememberDraggableState { delta ->
                    scope.launch { hidden.snapTo((hidden.value + delta / height).coerceIn(0f, 1f)) }
                }
                val column = this
                val sheetScope = object : IosSheetScope, ColumnScope by column {
                    override fun dismiss() = close()

                    override fun Modifier.sheetDragHandle(): Modifier = draggable(
                        state = dragState,
                        orientation = Orientation.Vertical,
                        enabled = dismissible,
                        onDragStopped = { velocity ->
                            if (hidden.value > 0.25f || velocity > velocityLimit) close() else hidden.animateTo(0f, tween(200))
                        },
                    )
                }
                CompositionLocalProvider(LocalIosRowPadding provides 20.dp) { sheetScope.content() }
            }
        }
    }
}
