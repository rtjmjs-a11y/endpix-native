package com.endpix.nativeapp.ui

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.clickable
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

/**
 * 替代 Modifier.clickable: 保留原签名/行为, 并在真实点击时触发按钮震动.
 * 面板空白遮罩等空 clickable 仍用原生 clickable 不震.
 */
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
