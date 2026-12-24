package com.endpix.nativeapp.ui

import android.graphics.Paint
import android.graphics.RectF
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
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max

/** 属性小字最小字号(px), 缩放到极小时不再继续变小. */
private const val MIN_PROP_TEXT_PX = 3f
/**
 * 属性块(最多按 5 行计)在地图像素内的最大高度.
 * 固定按地图像素计, 不随屏幕缩放调整相对大小: 5 行 + 上下内边距共 20 地图像素.
 */
private const val PROP_BLOCK_MAX_MAP_PX = 20f
private const val PROP_BLOCK_LINES = 5f
private const val PROP_BLOCK_PAD_MAP_PX = 1f
private const val PROP_LINE_MAP_PX =
    (PROP_BLOCK_MAX_MAP_PX - 2f * PROP_BLOCK_PAD_MAP_PX) / PROP_BLOCK_LINES

/**
 * 地图编辑器: 触发器属性(props)小字预览层.
 *
 * 每个可见层触发器对象在左上角画成**一块**统一的圆角底块 + 属性文字:
 * - 固定地图像素字号: 按 5 行(含内边距)共 20 地图像素换算, 不随缩放调整相对大小;
 * - 每条属性(a=b)保持独立一行, 不再按对象宽度自动折行/拆开;
 * - 放大后显示全部属性, 缩小时只显示触发器名称;
 * - 视口/触发器对象位置逐帧同步, 拖动/平移/缩放时文字完美跟随不甩尾.
 * 纯 Canvas, 无 pointerInput.
 */
@Composable
fun TriggerPropsOverlay(modifier: Modifier = Modifier) {
    if (!MapHub.showTriggerProps || ReplayHub.visible) return
    // 触发器内容仅在切换到触发器层时显示
    if (!MapHub.activeLayerIsTrigger()) return
    val tab = MapHub.activeTab() ?: return
    val tileW = tab.tileW
    val tileH = tab.tileH
    if (tileW <= 0 || tileH <= 0) return

    val objs = MapHub.triggerObjs
    val visMask = MapHub.visMask
    // 当前触发层上没有任何可见触发器对象时不画
    if (objs.none { it.layer == MapHub.activeLayer && ((visMask shr it.layer) and 1) == 1 }) return

    val fillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ep.Text.toArgb()
            style = Paint.Style.FILL
        }
    }
    val bgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99000000.toInt()
            style = Paint.Style.FILL
        }
    }
    val cornerPx = with(LocalDensity.current) { 2.dp.toPx() }
    // 字号适配缓存: [0]=上次目标行高 [1]=实际行高 [2]=字号 (仅目标变化时重算)
    val fitCache = remember { FloatArray(3) }

    // 视口快照: 每帧同步一次, 仅值变化时写状态(降低空闲重组), 拖动/缩放零跟随延迟
    var view by remember { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            try { MapInput.objSync?.invoke() } catch (_: Throwable) { }
            val v = try { MapInput.view?.invoke() } catch (_: Throwable) { null }
            if (v != null && v.size >= 7) {
                val nv = v.copyOf(7)
                val cur = view
                if (cur == null || !cur.contentEquals(nv)) view = nv
            } else if (view != null) {
                view = null
            }
        }
    }

    Canvas(modifier.fillMaxSize()) {
        val v = view ?: return@Canvas
        if (v.size < 7) return@Canvas
        val zoom = v[0]
        if (zoom <= 0.0001f) return@Canvas
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val panX = v[1]
        val panY = v[2]
        val inL = v[5]
        val inT = v[6]

        val cellScreenH = tileH * zoom
        val zoomedIn = cellScreenH >= MapHub.TRIGGER_PROPS_MIN_CELL_PX
        val lockLayer = MapHub.trigLockLayer
        val lockId = MapHub.trigLockId
        val normalColor = Ep.Text.toArgb()
        val grayColor = 0xFF8E96A3.toInt()
        // 放大后: 固定每行 3.6 地图像素 + 上下各 1 地图像素内边距 = 5 行共 20 地图像素,
        // 文字块的地图像素尺寸固定, 不随缩放调整相对大小; 缩小时只显示名称沿用 0.5 格高.
        val targetLineH = if (zoomedIn) PROP_LINE_MAP_PX * zoom else cellScreenH * 0.5f
        updatePropTextSize(fillPaint, fitCache, targetLineH)
        val lineH = fitCache[1]
        if (lineH <= 0f) return@Canvas
        val pad = if (zoomedIn) PROP_BLOCK_PAD_MAP_PX * zoom
                  else max(1f, fitCache[2] * 0.15f)
        val fm = fillPaint.fontMetrics

        val nc = drawContext.canvas.nativeCanvas
        val srcLines = ArrayList<String>(8)
        val rect = RectF()

        nc.save()
        nc.clipRect(0f, 0f, size.width, size.height)
        for (o in objs) {
            if (o.layer != MapHub.activeLayer) continue
            if (((visMask shr o.layer) and 1) == 0) continue

            // 千分之一 tile 坐标 -> 屏幕像素 (与 TriggerLabelOverlay 同式)
            val objLeft = ((o.x / 1000f) * tileW - panX) * zoom + inL
            val objTop = ((o.y / 1000f) * tileH - panY) * zoom + inT
            val objW = (o.w / 1000f) * tileW * zoom
            val objH = (o.h / 1000f) * tileH * zoom
            if (objW <= 0f || objH <= 0f) continue
            val objRight = objLeft + objW
            val objBottom = objTop + objH
            // 整体在屏幕外时跳过
            if (objRight <= 0f || objLeft >= size.width || objBottom <= 0f || objTop >= size.height) continue

            srcLines.clear()
            if (!zoomedIn) {
                // 缩小屏幕时只显示触发器名称
                val onlyName = o.name.trim().ifBlank { o.type.trim() }
                if (onlyName.isEmpty()) continue
                srcLines.add(onlyName)
            } else {
                // 放大后显示完整属性: 保留换行(不把换行压成空格), 去掉首尾空行, 中间空行保留
                if (o.props.isNotEmpty()) {
                    val norm = o.props.replace("\r\n", "\n").replace('\r', '\n')
                    val parts = norm.split('\n')
                    var first = 0
                    var last = parts.size
                    while (first < last && parts[first].trimEnd().isEmpty()) first++
                    while (last > first && parts[last - 1].trimEnd().isEmpty()) last--
                    for (i in first until last) srcLines.add(parts[i].trimEnd())
                }
                if (srcLines.isEmpty()) {
                    val fallback = when {
                        o.name.isNotBlank() -> o.name.trim()
                        o.type.isNotBlank() -> o.type.trim()
                        else -> ""
                    }
                    if (fallback.isEmpty()) continue
                    srcLines.add(fallback)
                }
            }
            if (srcLines.isEmpty()) continue

            // 触发器选择锁定: 非锁定触发器文字/底块变灰
            val grayed = lockId > 0 && !(o.layer == lockLayer && o.id == lockId)
            fillPaint.color = if (grayed) grayColor else normalColor
            bgPaint.color = if (grayed) 0x66000000 else 0x99000000.toInt()
            // 不自动换行: 每条属性(a=b)保持一行; 整块统一按最宽行定宽 + 统一背景底块
            var maxW = 0f
            for (s in srcLines) {
                if (s.isNotEmpty()) {
                    val w = fillPaint.measureText(s)
                    if (w > maxW) maxW = w
                }
            }
            val bgW = maxW + pad * 2f
            val bgH = srcLines.size * lineH + pad * 2f
            rect.set(objLeft, objTop, objLeft + bgW, objTop + bgH)
            nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
            // 行盒顶部对齐对象顶边 (ascent 为负, 基线 = 顶边 + 内边距 - ascent)
            val x = objLeft + pad
            var baseline = objTop + pad - fm.ascent
            for (s in srcLines) {
                if (s.isNotEmpty()) nc.drawText(s, x, baseline, fillPaint)
                baseline += lineH
            }
        }
        nc.restore()
    }
}

/**
 * 调整画笔的字号, 使行高 (descent - ascent) ≈ [targetLineH].
 * [cache]: [0]=上次目标行高, [1]=实际行高, [2]=字号; 目标未变时直接返回.
 * 先以目标行高作初始字号, 再按 目标/实测 比例迭代收敛; 最小字号 [MIN_PROP_TEXT_PX].
 */
private fun updatePropTextSize(fill: Paint, cache: FloatArray, targetLineH: Float) {
    if (cache[0] > 0f && cache[1] > 0f && abs(cache[0] - targetLineH) < 0.01f) return
    if (targetLineH <= 0f) return
    var ts = targetLineH.coerceAtLeast(MIN_PROP_TEXT_PX)
    repeat(2) {
        fill.textSize = ts
        val fm = fill.fontMetrics
        val h = fm.descent - fm.ascent
        if (h > 0f) ts = (ts * (targetLineH / h)).coerceAtLeast(MIN_PROP_TEXT_PX)
    }
    fill.textSize = ts
    var fm = fill.fontMetrics
    var lineH = fm.descent - fm.ascent
    if (lineH <= 0f) return
    // 防浮点误差让行高略大于目标
    if (lineH > targetLineH && ts > MIN_PROP_TEXT_PX) {
        ts = (ts * (targetLineH / lineH) * 0.999f).coerceAtLeast(MIN_PROP_TEXT_PX)
        fill.textSize = ts
        fm = fill.fontMetrics
        lineH = fm.descent - fm.ascent
        if (lineH <= 0f) return
    }
    cache[0] = targetLineH
    cache[1] = lineH
    cache[2] = ts
}
