package com.endpix.nativeapp.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 画笔/橡皮按钮的长按上下滑调大小手势(与地图图层长按切层同款原理):
 * - 短按松手: 触发 onClick(保留原工具点击/子菜单切换逻辑);
 * - 按住 longPressMs(默认 240ms): 触发 onLongStart 立即弹出对应子菜单并震动,
 *   随后手指上下滑动每 stepDp 调 1 档(上滑 +1 / 下滑 -1), 子菜单实时刷新;
 * - 松手: 触发 onLongEnd 收起子菜单(长按期间不会触发短按点击).
 */
@Composable
fun Modifier.longPressDragAdjust(
    enabled: Boolean = true,
    stepDp: Dp,
    longPressMs: Long = 240L,
    interactionSource: MutableInteractionSource? = null,
    onLongStart: () -> Unit,
    onStep: (Int) -> Unit,
    onLongEnd: () -> Unit,
    onClick: () -> Unit,
): Modifier {
    val enabledState = rememberUpdatedState(enabled)
    val startState = rememberUpdatedState(onLongStart)
    val stepState = rememberUpdatedState(onStep)
    val endState = rememberUpdatedState(onLongEnd)
    val clickState = rememberUpdatedState(onClick)
    val haptics = LocalHapticFeedback.current
    return this.pointerInput(Unit) {
        val stepPx = stepDp.toPx().coerceAtLeast(1f)
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val press = PressInteraction.Press(down.position)
                interactionSource?.tryEmit(press)
                var released = false
                fun releasePress() {
                    if (!released) {
                        released = true
                        interactionSource?.tryEmit(PressInteraction.Release(press))
                    }
                }
                if (!enabledState.value) {
                    try {
                        while (true) {
                            val ch = awaitPointerEvent().changes
                                .firstOrNull { it.id == down.id } ?: break
                            ch.consume()
                            if (!ch.pressed) break
                        }
                    } finally {
                        releasePress()
                    }
                    return@awaitEachGesture
                }
                var long = false
                var lastY = down.position.y
                var acc = 0f
                val timer = launch {
                    delay(longPressMs)
                    long = true
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    startState.value()
                }
                try {
                    while (true) {
                        val ch = awaitPointerEvent().changes
                            .firstOrNull { it.id == down.id } ?: break
                        ch.consume()
                        if (!ch.pressed) break
                        if (long) {
                            acc += ch.position.y - lastY
                            lastY = ch.position.y
                            // 上滑(负 dy) = 调大; 下滑 = 调小
                            while (acc <= -stepPx) {
                                acc += stepPx
                                stepState.value(1)
                            }
                            while (acc >= stepPx) {
                                acc -= stepPx
                                stepState.value(-1)
                            }
                        } else {
                            lastY = ch.position.y
                        }
                    }
                } finally {
                    timer.cancel()
                    releasePress()
                }
                if (long) {
                    endState.value()
                } else {
                    UiFeedback.button()
                    clickState.value()
                }
            }
        }
    }
}
