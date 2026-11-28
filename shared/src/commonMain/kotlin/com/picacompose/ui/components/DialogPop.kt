package com.picacompose.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.PredictiveBackHandler
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay
import kotlin.coroutines.cancellation.CancellationException

internal class DialogPopState(
    val shrink: State<Float>,
    val entered: State<Float>,
    val enteredAlpha: State<Float>,
    val closing: MutableState<Boolean>,
    val dragged: MutableFloatState,
)

/** 弹窗进出场：打开时从 0.9 弹到 1 再淡入，关之前先把动画反过来播一遍。 */
class DialogPop internal constructor(private val state: DialogPopState) {

    /** 挂在弹窗里面那层 Surface 上：缩放 + 淡出全在这里画。 */
    val modifier: Modifier = Modifier.graphicsLayer {
        val scale = state.entered.value * (1f - 0.1f * state.shrink.value)
        scaleX = scale
        scaleY = scale
        alpha = state.enteredAlpha.value * (1f - state.shrink.value)
    }

    /** 点外面、按返回、点关闭按钮都走这里；等动画播完才真的关。 */
    fun dismiss() {
        if (!state.closing.value) state.closing.value = true
    }

    /**
     * 放在 `Dialog` 内容的最外层。
     *
     * 弹窗开着的时候，返回事件是先派给弹窗自己那个窗口的，页面层的回调根本收不到，所以这个
     * 必须注册在 `Dialog { }` 里面才会排到最前面。
     */
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun BackGesture() {
        PredictiveBackHandler(enabled = !state.closing.value) { progress ->
            try {
                progress.collect { event ->
                    state.dragged.value = event.progress.coerceIn(0f, 1f)
                }
                state.dragged.value = 0f
                state.closing.value = true
            } catch (cancelled: CancellationException) {
                state.dragged.value = 0f
                throw cancelled
            }
        }
    }
}

/**
 * 给 `AlertDialog` / 自绘 `Dialog` 加自然弹出动画，顺带接上预测性返回。
 *
 * ```kotlin
 * val pop = rememberDialogPop(onDismiss = { show = false })
 * Dialog(onDismissRequest = pop::dismiss) {
 *     pop.BackGesture()
 *     Surface(modifier = pop.modifier) { ... }
 * }
 * ```
 *
 * 自绘弹窗把 [DialogPop.modifier] 挂在里面那层 Surface 上，`Dialog.onDismissRequest` 用
 * [DialogPop.dismiss]，不然会直接消失、看不到收起的动画。
 *
 * 预测性返回只在系统给手势进度时才跟手（Android 13+ 的手势导航、Android 16 三键长按返回）；
 * 拿不到进度就退回原来的定时收起，行为不变。
 */
@Composable
fun rememberDialogPop(onDismiss: () -> Unit): DialogPop {
    val closing = remember { mutableStateOf(false) }
    val appeared = remember { mutableStateOf(false) }
    // 手势拖到哪就收到哪：0 表示还完整摊着，1 表示已经收没了。
    val dragged = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { appeared.value = true }

    // 跟手的时候要立刻响应，不能有动画滞后；收尾那一下才交给 160ms 补完。
    val shrink = animateFloatAsState(
        targetValue = if (closing.value) 1f else dragged.value,
        animationSpec = if (closing.value) tween(durationMillis = 160) else snap(),
        label = "dialogPopShrink",
    )
    val entered = animateFloatAsState(
        targetValue = if (appeared.value) 1f else 0.9f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "dialogPopScale",
    )
    val enteredAlpha = animateFloatAsState(
        targetValue = if (appeared.value) 1f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "dialogPopAlpha",
    )

    val latestDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(closing.value) {
        if (closing.value) {
            // 收起动画播完再从窗口里摘掉，不然弹窗是硬切没的。
            delay(180)
            latestDismiss()
        }
    }

    val state = remember { DialogPopState(shrink, entered, enteredAlpha, closing, dragged) }
    return remember { DialogPop(state) }
}
