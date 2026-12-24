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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/** 属性小字最小字号(px), 缩放到极小时不再继续变小. */
private const val MIN_PROP_TEXT_PX = 3f

/**
 * 地图编辑器: 触发器属性(props)小字预览层.
 *
 * 在每个可见层触发器对象的左上角绘制其 props 文本; 目标行高 = 一格屏幕高度 / 2.
 * 放大后(地块屏幕高度 >= [MapHub.TRIGGER_PROPS_MIN_CELL_PX])显示全部属性:
 * 保留换行、按对象宽度折行、不按对象高度截断/裁剪; 缩小时只显示触发器名称.
 * 纯 Canvas, 无 pointerInput; 视口参数 [MapInput.view] 每 50ms 轮询一次.
 * 关闭 [MapHub.showTriggerProps]、回放层打开、或当前编辑层不是触发器层时整层不组合, 不做任何绘制.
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
    // 可见层上没有任何触发器对象时不画
    if (objs.none { ((visMask shr it.layer) and 1) == 1 }) return

    // 描边先画(黑, alpha≈200)垫底, 填充后画(Ep.Text 近白)保证可读
    val strokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xC8000000.toInt()
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
    }
    val fillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ep.Text.toArgb()
            style = Paint.Style.FILL
        }
    }
    // 字号适配缓存: [0]=上次目标行高 [1]=实际行高 [2]=字号 (仅目标变化时重算)
    val fitCache = remember { FloatArray(3) }

    // 视口快照: 50ms 轮询, 避免 withFrameNanos 常驻高帧率重绘
    var view by remember { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            val v = try { MapInput.view?.invoke() } catch (_: Throwable) { null }
            view = if (v != null && v.size >= 7) v.copyOf(7) else null
            delay(50)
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

        // 一格屏幕高度; 目标行高取一半 => 一格高的对象正好两行
        val cellScreenH = tileH * zoom
        val zoomedIn = cellScreenH >= MapHub.TRIGGER_PROPS_MIN_CELL_PX
        // 放大显示属性时字号放大(0.7 格高); 缩小时只显示名称沿用 0.5 格高
        updatePropTextSize(fillPaint, strokePaint, fitCache,
            cellScreenH * if (zoomedIn) 0.70f else 0.5f)
        val lineH = fitCache[1]
        if (lineH <= 0f) return@Canvas
        val pad = max(1f, fitCache[2] * 0.15f)
        val fm = fillPaint.fontMetrics

        val nc = drawContext.canvas.nativeCanvas
        val srcLines = ArrayList<String>(8)
        val wrapped = ArrayList<String>(16)

        nc.save()
        nc.clipRect(0f, 0f, size.width, size.height)
        for (o in objs) {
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

            // 按对象屏幕宽度逐字符折行; 空行保留为空白行
            wrapped.clear()
            val availW = (objW - pad * 2f).coerceAtLeast(1f)
            for (line in srcLines) {
                if (line.isNotEmpty()) wrapPropLine(line, fillPaint, availW, wrapped)
                else wrapped.add("")
            }
            if (wrapped.isEmpty()) continue

            // 全部行都绘制(不按对象高度截断, 不裁剪到对象矩形; 仅受外层屏幕裁剪)
            val x = objLeft + pad
            // 行盒顶部对齐对象顶边 (ascent 为负, 基线 = 顶边 - ascent)
            var baseline = objTop - fm.ascent
            for (s in wrapped) {
                if (s.isNotEmpty()) {
                    nc.drawText(s, x, baseline, strokePaint)
                    nc.drawText(s, x, baseline, fillPaint)
                }
                baseline += lineH
            }
        }
        nc.restore()
    }
}

/**
 * 调整两个画笔的字号, 使行高 (descent - ascent) ≈ [targetLineH].
 * [cache]: [0]=上次目标行高, [1]=实际行高, [2]=字号; 目标未变时直接返回.
 * 先以目标行高作初始字号, 再按 目标/实测 比例迭代收敛; 最小字号 [MIN_PROP_TEXT_PX].
 */
private fun updatePropTextSize(fill: Paint, stroke: Paint, cache: FloatArray, targetLineH: Float) {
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
    // 防浮点误差让行高略大于目标, 导致整格高对象 floor 后只剩 1 行
    if (lineH > targetLineH && ts > MIN_PROP_TEXT_PX) {
        ts = (ts * (targetLineH / lineH) * 0.999f).coerceAtLeast(MIN_PROP_TEXT_PX)
        fill.textSize = ts
        fm = fill.fontMetrics
        lineH = fm.descent - fm.ascent
        if (lineH <= 0f) return
    }
    stroke.textSize = ts
    stroke.strokeWidth = max(1f, ts * 0.12f)
    cache[0] = targetLineH
    cache[1] = lineH
    cache[2] = ts
}

/**
 * 按 [maxWidth] 逐字符把一行折成多行写入 [out];
 * 每行至少放一个字符 (单字符比可用宽度还宽时也照样放入).
 */
private fun wrapPropLine(line: String, paint: Paint, maxWidth: Float, out: MutableList<String>) {
    val n = line.length
    if (n == 0) return
    if (paint.measureText(line) <= maxWidth) {
        out.add(line)
        return
    }
    var start = 0
    while (start < n) {
        var end = start + 1
        while (end < n && paint.measureText(line, start, end + 1) <= maxWidth) end++
        out.add(line.substring(start, end))
        start = end
    }
}
