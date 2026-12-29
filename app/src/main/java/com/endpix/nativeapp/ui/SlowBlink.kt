/**
 * 缓慢呼吸闪烁(白色外框提示「正在使用取色器」), 地图地块槽与画布色板共用.
 *
 * 为什么不用 rememberInfiniteTransition / animateFloatAsState:
 * 真机上系统「动画时长比例」(animator_duration_scale) 可能为 0, Compose 动画不会推进,
 * 提示会完全不动. 这里用 [withFrameNanos] 逐帧自己算相位(与 MapGroundFlashOverlay / EpMenuBg 同一套),
 * 不依赖系统动画时长, 只要界面还在出帧就一定会闪.
 *
 * 用法: 状态只在绘制阶段读取([androidx.compose.ui.draw.drawWithContent] 的 lambda 里读 [FloatState.floatValue]),
 * 每帧只触发重绘, 不重组整棵子树; active=false 时循环停掉并回到静态 alpha(不占帧).
 */
package com.endpix.nativeapp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos

/** 缓慢闪烁默认周期: 亮→暗→亮 一个来回 1.4s. */
const val SLOW_BLINK_PERIOD_MS: Long = 1400L

/** 闪烁最暗时的不透明度(最亮为 1f). */
const val SLOW_BLINK_MIN_ALPHA: Float = 0.15f

/**
 * 缓慢呼吸闪烁的 alpha 状态.
 *
 * - [active]=true: 每帧推进相位, alpha 在 [min]..[max] 之间按余弦曲线平滑呼吸(最亮→最暗→最亮, 无跳变).
 * - [active]=false: 循环立即停掉, alpha 回到 [max](调用方此时通常不再画闪烁框, 恢复静态白边).
 *
 * 返回值请只在绘制阶段读取, 避免每帧重组.
 */
@Composable
fun rememberSlowBlinkPhase(
    active: Boolean,
    periodMs: Long = SLOW_BLINK_PERIOD_MS,
    min: Float = SLOW_BLINK_MIN_ALPHA,
    max: Float = 1f,
): FloatState {
    val alpha = remember { mutableFloatStateOf(max) }
    LaunchedEffect(active, periodMs) {
        if (!active) {
            alpha.floatValue = max
            return@LaunchedEffect
        }
        val periodNs = periodMs.coerceAtLeast(200L) * 1_000_000L
        val span = (max - min).coerceAtLeast(0f)
        var t0 = 0L
        while (true) {
            withFrameNanos { now ->
                if (t0 == 0L) t0 = now
                val p = ((now - t0).coerceAtLeast(0L) % periodNs).toFloat() / periodNs.toFloat()
                // 余弦呼吸: p=0 最亮 → p=0.5 最暗 → p=1 回到最亮, 首尾相接无跳变
                val k = (1f + cos(p * 2f * PI.toFloat())) * 0.5f
                alpha.floatValue = (min + span * k).coerceIn(0f, 1f)
            }
        }
    }
    return alpha
}

/**
 * 画一圈贴外缘的白色圆角外框(位置与 `Modifier.border(width, …, RoundedCornerShape(radius))` 一致),
 * 透明度由调用方每帧给出(见 [rememberSlowBlinkPhase]). 画在内容之上, 只占外缘 [width] 像素环.
 */
fun DrawScope.drawSlowBlinkFrame(
    alpha: Float,
    width: Dp = 2.dp,
    radius: Dp = 2.dp,
    color: Color = Color.White,
) {
    val a = alpha.coerceIn(0f, 1f)
    if (a <= 0f) return
    val w = width.toPx()
    if (w <= 0f || size.width <= w || size.height <= w) return
    val r = (radius.toPx() - w * 0.5f).coerceAtLeast(0f)
    drawRoundRect(
        color = color.copy(alpha = a),
        topLeft = Offset(w * 0.5f, w * 0.5f),
        size = Size(size.width - w, size.height - w),
        cornerRadius = CornerRadius(r, r),
        style = Stroke(w),
    )
}
