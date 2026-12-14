package com.endpix.nativeapp.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * 地图 AUTO 标记: 已部署且具备平铺对象的瓦片, 在瓦片中心写 "AUTO",
 * 表明该地块可用于平铺处理(平铺化视图里不显示; 由原生按可见视口返回匹配格).
 */
@Composable
fun MapAutoOverlay(modifier: Modifier = Modifier) {
    if (!MapHub.visible || MapHub.scratchMode) return
    if (MapHub.tilingObjects.isEmpty()) return
    val tab = MapHub.activeTab() ?: return
    val tileW = tab.tileW
    val tileH = tab.tileH
    if (tileW <= 0 || tileH <= 0) return

    var view by remember { mutableStateOf<FloatArray?>(null) }
    var cells by remember { mutableStateOf<IntArray?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            val v = try { MapInput.view?.invoke() } catch (_: Throwable) { null }
            view = if (v != null && v.size >= 7) v.copyOf(7) else null
            cells = try { MapInput.autoCells?.invoke() } catch (_: Throwable) { null }
            delay(70)
        }
    }

    val density = LocalDensity.current
    val minPx = with(density) { 2.0.dp.toPx() }
    val maxPx = with(density) { 20.dp.toPx() }
    val strokePx = with(density) { 0.9.dp.toPx() }
    val fillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFD54A.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }
    val strokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE6000000.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
    }

    Canvas(modifier.fillMaxSize()) {
        val v = view ?: return@Canvas
        val list = cells ?: return@Canvas
        if (list.size < 3) return@Canvas
        val zoom = v[0]
        if (zoom <= 0.0001f) return@Canvas
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val panX = v[1]
        val panY = v[2]
        val inL = v[5]
        val inT = v[6]
        val tileScreenW = tileW * zoom
        val tileScreenH = tileH * zoom
        val fontPx = (minOf(tileScreenW, tileScreenH) * 0.42f).coerceIn(minPx, maxPx)
        fillPaint.textSize = fontPx
        strokePaint.textSize = fontPx
        strokePaint.strokeWidth = (fontPx * 0.14f).coerceAtLeast(strokePx)
        val fm = fillPaint.fontMetrics
        val baseOff = -(fm.ascent + fm.descent) * 0.5f
        val w = size.width
        val h = size.height
        val n = list[0].coerceAtMost((list.size - 1) / 2)
        val nc = drawContext.canvas.nativeCanvas
        nc.save()
        nc.clipRect(0f, 0f, w, h)
        for (i in 0 until n) {
            val tx = list[1 + i * 2]
            val ty = list[2 + i * 2]
            val sx = (tx * tileW - panX) * zoom + inL
            val sy = (ty * tileH - panY) * zoom + inT
            if (sx + tileScreenW < 0f || sx > w || sy + tileScreenH < 0f || sy > h) continue
            val cx = sx + tileScreenW * 0.5f
            val cy = sy + tileScreenH * 0.5f
            nc.drawText("AUTO", cx, cy + baseOff, strokePaint)
            nc.drawText("AUTO", cx, cy + baseOff, fillPaint)
        }
        nc.restore()
    }
}
