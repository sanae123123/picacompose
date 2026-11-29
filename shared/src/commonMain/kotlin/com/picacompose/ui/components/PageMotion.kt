package com.picacompose.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 二级页的「容器变形」动画：点按钮 / 卡片时，那一块从原地长成整屏页面；返回时再缩回原处。
 *
 * 用法：外层套一个 [SharedTransitionLayout]，源（按钮、卡片）和目标（整页）用**同一个 key**
 * 各挂一次 [overlayBounds]，再把源和目标放进同一个 AnimatedContent 的两个 state 里，
 * 变形就自己串起来了。页面本体会铺满整屏，所以顺手把底部栏也盖住。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SharedTransitionScope.overlayBounds(
    key: String,
    animatedVisibilityScope: AnimatedVisibilityScope,
): Modifier = Modifier.sharedBounds(
    sharedContentState = rememberSharedContentState(key = key),
    animatedVisibilityScope = animatedVisibilityScope,
    // 进出都用同一条时长固定的曲线：关闭时页面才能一路缩回原处，而不在中途被掐断。
    boundsTransform = { _, _ -> tween(durationMillis = 320, easing = FastOutSlowInEasing) },
)

/** 页面缩小到的比例：只是轻微一缩，够看出「页面上浮了一层」就行。 */
private const val PAGE_SCALE = 0.96f

/** 上下挪的距离＝屏高除以这个数。80 差不多一二十像素，几乎只有「沉了一下」的观感。 */
private const val PAGE_SHIFT_DIVISOR = 80f

/**
 * 配合 [overlayBounds] 用的进出动画。
 *
 * 变形本身由 sharedBounds 负责，这里再叠一层很轻的淡入淡出 + 缩放 + 上下小位移：
 * 新页从略小、略低的位置浮到位，旧页反过来缩一点沉下去，像卡片被推到底下。
 * 三个都压得很浅，和变形撞上了也看不太出来。
 */
fun overlayPageFade(): ContentTransform =
    fadeIn(tween(durationMillis = 260, delayMillis = 80)) +
        scaleIn(
            animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
            initialScale = PAGE_SCALE,
        ) +
        slideInVertically(
            animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
            initialOffsetY = { height -> (height / PAGE_SHIFT_DIVISOR).toInt() },
        ) togetherWith
        // 退出这一侧要活到变形跑完（320ms）：原来 90ms 就撤掉，页面还没缩回去就没了。
        fadeOut(tween(durationMillis = 320)) +
        scaleOut(
            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
            targetScale = PAGE_SCALE,
        ) +
        slideOutVertically(
            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
            targetOffsetY = { height -> (height / PAGE_SHIFT_DIVISOR).toInt() },
        )
