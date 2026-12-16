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
import androidx.compose.ui.graphics.drawscope.Stroke

/** 框选工具(工具 10)选区叠层: 显示地块矩形选区(不修改地图数据, 不吃触摸). */
@Composable
fun MapMarqueeOverlay(modifier: Modifier = Modifier) {
    if (MapHub.tool != 10) return
    val tab = MapHub.activeTab() ?: return
    if (tab.tileW <= 0 || tab.tileH <= 0) return
    val buf = remember { IntArray(5) }
    var frame by remember { mutableStateOf<MarqueeFrame?>(null) }
    LaunchedEffect(Unit) {
        var last: MarqueeFrame? = null
        while (true) {
            withFrameNanos { }
            val st = try {
                MapInput.marqueeState?.invoke(buf)
                buf
            } catch (_: Throwable) { null }
            val has = st != null && st[0] == 1
            val v = if (has) try { MapInput.view?.invoke() } catch (_: Throwable) { null } else null
            val f = if (has && v != null && v.size >= 7) {
                val x0 = st!![1].coerceAtMost(st[3])
                val y0 = st[2].coerceAtMost(st[4])
                val x1 = maxOf(st[1], st[3])
                val y1 = maxOf(st[2], st[4])
                MarqueeFrame(v.copyOf(7), x0, y0, x1, y1)
            } else null
            if (f != last) {
                last = f
                frame = f
            }
        }
    }
    Canvas(modifier.fillMaxSize()) {
        val f = frame ?: return@Canvas
        val v = f.view
        val zoom = v[0]
        if (zoom <= 0.0001f || size.width <= 0f || size.height <= 0f) return@Canvas
        val panX = v[1]
        val panY = v[2]
        val inL = v[5]
        val inT = v[6]
        fun sx(tx: Int): Float = (tx * tab.tileW - panX) * zoom + inL
        fun sy(ty: Int): Float = (ty * tab.tileH - panY) * zoom + inT
        val left = sx(f.x0)
        val top = sy(f.y0)
        val w = sx(f.x1 + 1) - left
        val h = sy(f.y1 + 1) - top
        if (w <= 0f || h <= 0f) return@Canvas
        drawRect(Ep.Accent.copy(alpha = 0.22f), Offset(left, top), Size(w, h))
        drawRect(Ep.Accent, Offset(left, top), Size(w, h), style = Stroke(2f))
    }
}

private class MarqueeFrame(
    val view: FloatArray,
    val x0: Int, val y0: Int, val x1: Int, val y1: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (other !is MarqueeFrame) return false
        if (x0 != other.x0 || y0 != other.y0 || x1 != other.x1 || y1 != other.y1) return false
        if (view.size != other.view.size) return false
        for (i in view.indices) if (view[i] != other.view[i]) return false
        return true
    }
    override fun hashCode(): Int = x0 * 31 + y0 * 131 + x1 * 17 + y1
}
