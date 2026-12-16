package com.endpix.nativeapp.ui

import android.graphics.Paint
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
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 平铺化: 给平铺到地图上的地块格显示「颜色 + 方向」标记(按当前启用的平铺衔接对象的 13 块角色).
 *  - 中间: 绿色 + 中
 *  - 四边: 蓝色 + ↑ → ↓ ←
 *  - 外八角: 橙色 + ↖ ↗ ↙ ↘
 *  - 内四角: 紫色 + ↖ ↗ ↙ ↘
 * 只绘制在平铺化画布上, 不吃触摸; 草稿/对象变化自动刷新.
 */
private val ROLE_COLORS = arrayOf(
    Color(0xFF43A047), // 0 中间
    Color(0xFF2196F3), // 1 上边
    Color(0xFF2196F3), // 2 右边
    Color(0xFF2196F3), // 3 下边
    Color(0xFF2196F3), // 4 左边
    Color(0xFFFF9800), // 5 左上外角
    Color(0xFFFF9800), // 6 右上外角
    Color(0xFFFF9800), // 7 左下外角
    Color(0xFFFF9800), // 8 右下外角
    Color(0xFFE040FB), // 9 左上内角
    Color(0xFFE040FB), // 10 右上内角
    Color(0xFFE040FB), // 11 左下内角
    Color(0xFFE040FB), // 12 右下内角
)
private val ROLE_GLYPHS = arrayOf(
    "中", "↑", "→", "↓", "←",
    "↖", "↗", "↙", "↘",
    "↖", "↗", "↙", "↘",
)

@Composable
fun MapTilingBlockOverlay(modifier: Modifier = Modifier) {
    if (MapHub.draftKind != 1 || MapHub.enabledTilingId <= 0) return
    val tab = MapHub.activeTab() ?: return
    if (tab.tileW <= 0 || tab.tileH <= 0) return
    val obj = MapHub.tilingObjects.firstOrNull { it.id == MapHub.enabledTilingId } ?: return
    val ids = obj.tileIds
    if (ids.size < 9) return
    // tileId -> roleIdx (0..12)
    val roleByTile = remember(ids) {
        val m = HashMap<Int, Int>()
        fun put(idx: Int, role: Int) {
            val id = ids.getOrNull(idx) ?: return
            if (id > 0 && !m.containsKey(id)) m[id] = role
        }
        put(4, 0)
        put(1, 1); put(5, 2); put(7, 3); put(3, 4)
        put(0, 5); put(2, 6); put(6, 7); put(8, 8)
        put(12, 9); put(14, 10); put(18, 11); put(20, 12)
        m
    }

    // 扁平 [x0,y0,roleIdx, x1,y1,roleIdx, ...]
    var cells by remember { mutableStateOf(IntArray(0)) }
    var viewFrame by remember { mutableStateOf<FloatArray?>(null) }

    LaunchedEffect(MapHub.enabledTilingId, MapHub.activeId, ids, MapHub.scratchW, MapHub.scratchH) {
        var last = IntArray(0)
        while (true) {
            val g = try {
                withContext(Dispatchers.IO) { MapInput.draftGrid?.invoke() }
            } catch (_: Throwable) { null }
            val next = if (g != null) extractRoleCells(g, roleByTile) else IntArray(0)
            if (!next.contentEquals(last)) {
                last = next
                cells = next
            }
            delay(300)
        }
    }
    // 有地块标记时逐帧跟随视口平移/缩放
    LaunchedEffect(cells.isEmpty()) {
        if (cells.isEmpty()) {
            viewFrame = null
            return@LaunchedEffect
        }
        var lastV: FloatArray? = null
        while (true) {
            withFrameNanos { }
            val v = try { MapInput.view?.invoke() } catch (_: Throwable) { null }
            if (v != null && v.size >= 7) {
                val ok = lastV != null && lastV!!.size >= 7 &&
                    lastV!![0] == v[0] && lastV!![1] == v[1] && lastV!![2] == v[2] &&
                    lastV!![5] == v[5] && lastV!![6] == v[6]
                if (!ok) {
                    val copy = v.copyOf(7)
                    lastV = copy
                    viewFrame = copy
                }
            }
        }
    }

    val cellArr = cells
    if (cellArr.size < 3) return
    val v = viewFrame ?: return
    val zoom = v[0]
    if (zoom <= 0.0001f) return
    val panX = v[1]
    val panY = v[2]
    val inL = v[5]
    val inT = v[6]
    val tileW = tab.tileW
    val tileH = tab.tileH
    val fillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }
    val strokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xDD000000.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
    }
    Canvas(modifier.fillMaxSize()) {
        if (cellArr.size < 3) return@Canvas
        val cellW = tileW * zoom
        val cellH = tileH * zoom
        if (cellW <= 0f || cellH <= 0f) return@Canvas
        val borderW = 1.5.dp.toPx()
        val fontPx = minOf(cellW, cellH) * 0.55f
        fillPaint.textSize = fontPx
        strokePaint.textSize = fontPx
        strokePaint.strokeWidth = (fontPx * 0.16f).coerceAtLeast(1.5f)
        val fm = fillPaint.fontMetrics
        val textOff = -(fm.ascent + fm.descent) * 0.5f
        val showGlyph = cellW >= 16f && cellH >= 16f
        val nc = drawContext.canvas.nativeCanvas
        for (i in 0 until cellArr.size step 3) {
            val tx = cellArr[i]
            val ty = cellArr[i + 1]
            val role = cellArr[i + 2].coerceIn(0, ROLE_COLORS.size - 1)
            val left = (tx * tileW - panX) * zoom + inL
            val top = (ty * tileH - panY) * zoom + inT
            if (left > size.width || top > size.height ||
                left + cellW < 0f || top + cellH < 0f) continue
            val color = ROLE_COLORS[role]
            drawRect(color.copy(alpha = 0.40f), Offset(left, top), Size(cellW, cellH))
            drawRect(color.copy(alpha = 0.85f), Offset(left, top), Size(cellW, cellH), style = Stroke(borderW))
            if (showGlyph) {
                val cx = left + cellW * 0.5f
                val cy = top + cellH * 0.5f + textOff
                val glyph = ROLE_GLYPHS[role]
                nc.drawText(glyph, cx, cy, strokePaint)
                nc.drawText(glyph, cx, cy, fillPaint)
            }
        }
    }
}

/** 从稀疏草稿快照 [w,h,count, idx,id,...] 提取属于当前平铺对象角色的格子 [x,y,roleIdx,...]. */
private fun extractRoleCells(grid: IntArray, roleByTile: Map<Int, Int>): IntArray {
    if (grid.size < 3 || roleByTile.isEmpty()) return IntArray(0)
    val w = grid[0]
    val h = grid[1]
    if (w <= 0 || h <= 0) return IntArray(0)
    val count = grid[2].coerceIn(0, ((grid.size - 3) / 2).coerceAtLeast(0))
    if (count <= 0) return IntArray(0)
    val out = ArrayList<Int>(count * 3)
    for (k in 0 until count) {
        val idx = grid[3 + k * 2]
        val id = grid[4 + k * 2]
        val role = roleByTile[id] ?: continue
        if (idx < 0 || idx >= w * h) continue
        out.add(idx % w)
        out.add(idx / w)
        out.add(role)
    }
    if (out.isEmpty()) return IntArray(0)
    return IntArray(out.size) { out[it] }
}
