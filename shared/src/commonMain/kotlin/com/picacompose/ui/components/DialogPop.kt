package com.picacompose.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.PredictiveBackHandler
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay
import kotlin.coroutines.cancellation.CancellationException

/** 弹窗进出场：打开时从 0.9 弹到 1 再淡入，关之前先把动画反过来播一遍。 */
class DialogPop internal constructor(
    val modifier: Modifier,
    private val close: () -> Unit,
) {
    /** 点外面、按返回、点关闭按钮都走这里；等动画播完才真的关。 */
    fun dismiss() = close()
}

/**
 * 给 `AlertDialog` / 自绘 `Dialog` 加自然弹出动画，顺带接上预测性返回。
 *
 * ```kotlin
 * val pop = rememberDialogPop(onDismiss = { show = false })
 * PicaAlertDialog(onDismissRequest = pop::dismiss, modifier = pop.modifier, ...)
 * ```
 *
 * 自绘弹窗把 [DialogPop.modifier] 挂在里面那层 Surface 上，`Dialog.onDismissRequest` 用
 * [DialogPop.dismiss]，不然会直接消失、看不到收起的动画。
 *
 * 预测性返回只在系统给手势进度时才跟手（Android 13+ 的手势导航，三键返回是直接一下到底）；
 * 拿不到进度就退回原来的定时收起，行为不变。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun rememberDialogPop(onDismiss: () -> Unit): DialogPop {
    var closing by remember { mutableStateOf(false) }
    var appeared by remember { mutableStateOf(false) }
    // 手势拖到哪就收到哪：0 表示还完整摊着，1 表示已经收没了。
    var dragged by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { appeared = true }

    // 跟手的时候要立刻响应，不能有动画滞后；收尾那一下才交给 160ms 补完。
    val shrink = animateFloatAsState(
        targetValue = if (closing) 1f else dragged,
        animationSpec = if (closing) tween(durationMillis = 160) else snap(),
        label = "dialogPopShrink",
    )
    val entered = animateFloatAsState(
        targetValue = if (appeared) 1f else 0.9f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "dialogPopScale",
    )
    val enteredAlpha = animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "dialogPopAlpha",
    )
    val modifier = remember(entered, enteredAlpha, shrink) {
        Modifier.graphicsLayer {
            val scale = entered.value * (1f - 0.1f * shrink.value)
            scaleX = scale
            scaleY = scale
            alpha = enteredAlpha.value * (1f - shrink.value)
        }
    }

    val latestDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(closing) {
        if (closing) {
            // 收起动画播完再从窗口里摘掉，不然弹窗是硬切没的。
            delay(180)
            latestDismiss()
        }
    }

    PredictiveBackHandler(enabled = !closing) { progress ->
        try {
            progress.collect { event -> dragged = event.progress.coerceIn(0f, 1f) }
            // 手势走完：交给收起动画收尾，别再跟手。
            dragged = 0f
            closing = true
        } catch (cancelled: CancellationException) {
            // 手指退回去了，弹窗也该原样弹回来。
            dragged = 0f
            throw cancelled
        }
    }

    return remember(modifier) {
        DialogPop(modifier, close = { closing = true })
    }
}
