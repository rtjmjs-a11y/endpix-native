package com.endpix.nativeapp.ui

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.Indication
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role

/**
 * 按钮音效→震动统一出口:
 *  - 只有点击真实按钮/子菜单按钮(epClickable)才震动, 面板空白处不震;
 *  - 滑动条震动按进度从小到大幅度渐进;
 *  - 总开关跟随设置里的 sfxOn(按钮音效).
 */
object UiFeedback {
    @Volatile var enabled: Boolean = true
    private var vibrator: Vibrator? = null
    private var lastButtonMs = 0L
    private var lastSliderMs = 0L
    private var lastSliderFrac = -1f
    private var lastSliderAmp = -1

    fun init(ctx: Context) {
        try {
            val app = ctx.applicationContext
            vibrator = if (Build.VERSION.SDK_INT >= 31) {
                (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                    ?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Throwable) { vibrator = null }
    }

    /** 按钮/子菜单项点击: 短促轻震. */
    fun button() {
        if (!enabled) return
        val now = SystemClock.uptimeMillis()
        if (now - lastButtonMs < 35L) return
        lastButtonMs = now
        vibrate(20L, 110)
    }

    /** 滑动条拖动: 震动幅度随进度 0→1 从弱到强渐进. */
    fun slider(frac: Float) {
        if (!enabled) return
        val f = frac.coerceIn(0f, 1f)
        val amp = (42 + 188 * f).toInt().coerceIn(1, 255)
        val now = SystemClock.uptimeMillis()
        if (now - lastSliderMs < 34L) return
        if (lastSliderFrac >= 0f && kotlin.math.abs(f - lastSliderFrac) < 0.012f) return
        if (lastSliderAmp > 0 && kotlin.math.abs(amp - lastSliderAmp) < 5) return
        lastSliderMs = now
        lastSliderFrac = f
        lastSliderAmp = amp
        vibrate(15L, amp)
    }

    fun sliderReset() {
        lastSliderFrac = -1f
        lastSliderAmp = -1
    }

    private fun vibrate(ms: Long, amp: Int) {
        if (!enabled) return
        val v = vibrator ?: return
        try {
            if (!v.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= 26) {
                val a = if (v.hasAmplitudeControl()) amp.coerceIn(1, 255)
                        else VibrationEffect.DEFAULT_AMPLITUDE
                v.vibrate(VibrationEffect.createOneShot(ms, a))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(ms)
            }
        } catch (_: Throwable) { }
    }
}

/** 长按撤销/重做按钮连续执行开关(画布/地图共用, 设置里可关). */
object UndoRepeatPrefs {
    var on by mutableStateOf(true)
    var persist: ((Boolean) -> Unit)? = null
    fun set(v: Boolean) {
        if (v == on) return
        on = v
        persist?.invoke(v)
    }
}

/**
 * 撤销/重做按钮手势: 短按→单次执行; 长按(420ms)→先执行一次, 之后每 140ms 连续执行直到松手;
 * 关闭连续开关后长按等同短按(松手执行一次). 真实按压触发按钮震动.
 */
@Composable
fun Modifier.holdRepeatClick(enabled: Boolean, onClick: () -> Unit): Modifier {
    val enabledState = rememberUpdatedState(enabled)
    val actionState = rememberUpdatedState(onClick)
    return this.pointerInput(Unit) {
        kotlinx.coroutines.coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                var long = false
                val job = if (enabledState.value) launch {
                    delay(420)
                    long = true
                    UiFeedback.button()
                    actionState.value()
                    while (true) {
                        delay(140)
                        actionState.value()
                    }
                } else null
                try {
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        ch.consume()
                        if (!ch.pressed) break
                    }
                } finally {
                    job?.cancel()
                }
                if (!long) {
                    UiFeedback.button()
                    actionState.value()
                }
            }
        }
    }
}

/**
 * 替代 Modifier.clickable: 保留原签名/行为, 并在真实点击时触发按钮震动.
 * 面板空白遮罩等空 clickable 仍用原生 clickable 不震.
 */

/** 支持长按的 epClickable: 点击/长按都触发按钮震动. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.epClickableLong(
    interactionSource: MutableInteractionSource? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
): Modifier = this.combinedClickable(
    interactionSource = interactionSource,
    indication = null,
    enabled = enabled,
    onClick = {
        if (enabled) {
            UiFeedback.button()
            onClick()
        }
    },
    onLongClick = {
        if (enabled) {
            UiFeedback.button()
            onLongClick()
        }
    },
)

fun Modifier.epClickable(
    interactionSource: MutableInteractionSource? = null,
    indication: Indication? = null,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier = this.clickable(
    interactionSource = interactionSource,
    indication = indication,
    enabled = enabled,
    onClickLabel = onClickLabel,
    role = role,
) {
    if (enabled) UiFeedback.button()
    onClick()
}
