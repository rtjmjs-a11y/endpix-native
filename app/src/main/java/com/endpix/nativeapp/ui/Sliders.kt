package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 全局统一滑动条: 圆角轨道 + 已选填充 + 圆形滑块(外圈留缝) + 中心点。
 * 取代 material3.Slider 的默认样式; 点/拖都跟手, 松手回调 onChangeFinished。
 * 轨道两端各留 knobR 的边距, 值 0/1 时滑块不会越出控件。
 */
@Composable
fun EpSlider(
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    height: Dp = 24.dp,
    trackHeight: Dp = 5.dp,
    knobRadius: Dp = 7.dp,
    onChangeFinished: (() -> Unit)? = null,
) {
    val onLatest = androidx.compose.runtime.rememberUpdatedState(onChange)
    val finishLatest = androidx.compose.runtime.rememberUpdatedState(onChangeFinished)
    val lo = valueRange.start
    val hi = valueRange.endInclusive
    val span = (hi - lo).takeIf { it != 0f } ?: 1f
    Box(
        modifier.height(height).then(
            if (!enabled) Modifier
            else Modifier.pointerInput(lo, hi) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val knob = knobRadius.toPx().coerceAtMost(w * 0.4f)
                    val usable = (w - 2f * knob).coerceAtLeast(1f)
                    fun apply(px: Float) {
                        val t = ((px - knob) / usable).coerceIn(0f, 1f)
                        UiFeedback.slider(t)
                        onLatest.value(lo + t * span)
                    }
                    apply(down.position.x)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        apply(ch.position.x)
                        ev.changes.forEach { it.consume() }
                    }
                    UiFeedback.sliderReset()
                    finishLatest.value?.invoke()
                }
            }
        )
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cy = size.height / 2f
            val th = trackHeight.toPx()
            val kr = knobRadius.toPx().coerceAtMost(size.width * 0.4f)
            val t = ((value.coerceIn(lo, hi) - lo) / span).coerceIn(0f, 1f)
            val x0 = kr
            val x1 = size.width - kr
            val kx = x0 + (x1 - x0) * t
            val alpha = if (enabled) 1f else 0.45f
            drawRoundRect(Ep.Panel2.copy(alpha = alpha), Offset(x0, cy - th / 2f),
                Size(x1 - x0, th), CornerRadius(th / 2f))
            drawRoundRect(Ep.Accent.copy(alpha = alpha), Offset(x0, cy - th / 2f),
                Size((kx - x0).coerceAtLeast(th), th), CornerRadius(th / 2f))
            drawCircle(Ep.Panel.copy(alpha = alpha), kr + 1.5f, Offset(kx, cy))
            drawCircle(Ep.Accent.copy(alpha = alpha), kr, Offset(kx, cy))
            drawCircle(Ep.Bg.copy(alpha = alpha), kr * 0.42f, Offset(kx, cy))
        }
    }
}

/** 带左标签 + 右数值的滑条行(与导入对话框同款) */
@Composable
fun EpSliderRow(
    label: String,
    value: Float,
    valueText: String,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    labelWidth: Dp = 46.dp,
    valueWidth: Dp = 44.dp,
    height: Dp = 24.dp,
    onChangeFinished: (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth().height(height), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 9.5.sp, maxLines = 1,
            modifier = Modifier.width(labelWidth))
        EpSlider(
            value = value, onChange = onChange, valueRange = valueRange,
            enabled = enabled, height = height, onChangeFinished = onChangeFinished,
            modifier = Modifier.weight(1f)
        )
        Text(valueText, color = Ep.Text, fontSize = 9.5.sp, maxLines = 1,
            textAlign = TextAlign.End, modifier = Modifier.width(valueWidth))
    }
}
