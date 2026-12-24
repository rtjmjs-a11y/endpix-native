/**
 * 地图 Ground 层未填充区域红白交替闪烁叠层(纯显示, 不吃触摸).
 *
 * - 由 [MapHub.groundFlashRuns] / [MapHub.groundFlashSeq] 触发: 范围是扁平 [y,x0,x1] 横向段(地块坐标闭区间).
 * - 动画约 1.2s, 6 个交替时隙(红/白), 每个时隙内淡出并整体衰减, 即「红白交替淡化闪烁几下」.
 * - 每帧用 withFrameNanos 同步视口与动画相位, 相机缓冲移动/缩放时闪烁区域完美跟随不甩尾.
 * - 视口变换与 MapMarqueeOverlay 一致: 屏幕坐标 = (contentPx - pan) * zoom + inset.
 */
package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color

@Composable
fun MapGroundFlashOverlay(modifier: Modifier = Modifier) {
    val tab = MapHub.activeTab() ?: return
    val tw = tab.tileW
    val th = tab.tileH
    if (tw <= 0 || th <= 0) return
    val runs = MapHub.groundFlashRuns
    val seq = MapHub.groundFlashSeq
    if (runs == null || runs.size < 3 || seq <= 0) return

    var frame by remember { mutableStateOf<GroundFlashFrame?>(null) }
    LaunchedEffect(seq) {
        if (runs.size < 3) {
            frame = null
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        var t = 0f
        while (true) {
            withFrameNanos { now ->
                t = (now - start) / 1_200_000_000f
                if (t >= 1f) {
                    frame = null
                } else {
                    // 6 个交替时隙: 红/白/红/白/红/白; 时隙内淡出 + 整体轻微衰减
                    val slots = 6
                    val x = t * slots
                    val idx = x.toInt().coerceIn(0, slots - 1)
                    val frac = (x - idx).coerceIn(0f, 1f)
                    val slotFade = 1f - frac
                    val alpha = 0.68f * slotFade * (1f - 0.25f * t)
                    val v = try { MapInput.view?.invoke() } catch (_: Throwable) { null }
                    val nv = if (v != null && v.size >= 7) v.copyOf(7) else null
                    val rgb = if (idx % 2 == 0) 0xFFFF2D2D else 0xFFFFFFFF
                    frame = GroundFlashFrame(nv, rgb, alpha)
                }
            }
            if (t >= 1f) break
        }
    }

    Canvas(modifier.fillMaxSize()) {
        val f = frame ?: return@Canvas
        val v = f.view ?: return@Canvas
        if (f.alpha <= 0.004f) return@Canvas
        val zoom = v[0]
        if (zoom <= 0.0001f) return@Canvas
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val panX = v[1]
        val panY = v[2]
        val inL = v[5]
        val inT = v[6]
        val cellW = tw * zoom
        val cellH = th * zoom
        if (cellW <= 0f || cellH <= 0f) return@Canvas
        val color = Color(f.rgb).copy(alpha = f.alpha)
        var i = 0
        while (i + 2 < runs.size) {
            val ty = runs[i]
            val x0 = runs[i + 1]
            val x1 = runs[i + 2]
            i += 3
            val left = (x0 * tw - panX) * zoom + inL
            val top = (ty * th - panY) * zoom + inT
            val w = (x1 - x0 + 1) * cellW
            if (left + w <= 0f || left >= size.width || top + cellH <= 0f || top >= size.height) continue
            drawRect(color, Offset(left, top), Size(w, cellH))
        }
    }
}

private class GroundFlashFrame(
    val view: FloatArray?,
    val rgb: Long,
    val alpha: Float,
)
