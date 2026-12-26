/**
 * 地图 Ground 层未填充区域红白交替闪烁叠层(纯显示, 不吃触摸).
 *
 * - 由 [MapHub.groundFlashRuns] / [MapHub.groundFlashSeq] 触发: 范围是扁平 [y,x0,x1] 横向段(地块坐标闭区间).
 * - 慢速闪烁: 每个红/白时隙 900ms, 时隙内淡出; 单次闪烁 6 个时隙(5.4s)后结束.
 * - 图层面板开启「Ground 未满闪烁」([MapHub.groundFlashEnabled]) 时持续循环红白交替闪烁;
 *   runs 会随地块增删/补填实时更新且不重置闪烁相位; 期间标签栏点击只移动视角(不改 runs/seq), 闪烁不中断.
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
    val persistent = MapHub.groundFlashEnabled
    if (runs == null || runs.size < 3 || seq <= 0) return

    var frame by remember { mutableStateOf<GroundFlashFrame?>(null) }
    // 持续模式不随 runs/seq 重启相位; 单次模式每次聚焦重新计时
    LaunchedEffect(if (persistent) 0 else seq, persistent) {
        if (runs.size < 3) {
            frame = null
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        // 慢速闪烁: 每 900ms 切换红/白并在这段时间内淡出
        val slotNs = 900_000_000L
        val oneShotSlots = 6
        var done = false
        while (!done) {
            withFrameNanos { now ->
                val elapsed = (now - start).coerceAtLeast(0L)
                val slot = (elapsed / slotNs).toInt().coerceAtLeast(0)
                if (!persistent && slot >= oneShotSlots) {
                    frame = null
                    done = true
                } else {
                    val frac = ((elapsed % slotNs).toFloat() / slotNs.toFloat()).coerceIn(0f, 1f)
                    val slotFade = 1f - frac
                    val overall = if (persistent) 1f
                                  else (1f - 0.25f * (slot.toFloat() / oneShotSlots.toFloat()))
                    val alpha = 0.68f * slotFade * overall
                    val v = try { MapInput.view?.invoke() } catch (_: Throwable) { null }
                    val nv = if (v != null && v.size >= 7) v.copyOf(7) else null
                    val rgb = if (slot % 2 == 0) 0xFFFF2D2D else 0xFFFFFFFF
                    frame = GroundFlashFrame(nv, rgb, alpha)
                }
            }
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
