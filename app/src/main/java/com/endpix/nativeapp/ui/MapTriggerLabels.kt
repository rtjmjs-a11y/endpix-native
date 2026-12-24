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
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** 标签文字最小字号(px), 缩放到极小时不再继续变小. */
private const val MIN_LABEL_TEXT_PX = 3f

/**
 * 地图编辑器: 已放置触发器的小字标签层.
 *
 * 只叠在画布之上, 不参与触摸(纯 Canvas, 无 pointerInput).
 * 视口参数 [MapInput.view] 每 50ms 轮询一次, 平移/缩放/拖动对象时标签跟随;
 * 关闭总开关、当前编辑层不是触发器层或没有可见触发器对象时整层不组合, 不做任何绘制.
 *
 * 标签画在每个触发器对象矩形内的左上角并允许向下延伸(全部行显示); 放大后显示所选字段,
 * 属性中的换行按实际换行绘制; 缩小屏幕时只显示触发器名称. 属性小字层
 * ([MapHub.showTriggerProps] 为 true 时显示的 TriggerPropsOverlay) 开启时
 * 本层直接不组合, 避免两套文字重叠.
 */
@Composable
fun TriggerLabelOverlay(modifier: Modifier = Modifier) {
    if (!MapViewPrefs.trigLabelsOn) return
    if (MapHub.showTriggerProps) return
    // 触发器标签仅在切换到触发器层时显示
    if (!MapHub.activeLayerIsTrigger()) return
    val tab = MapHub.activeTab() ?: return
    val tileW = tab.tileW
    val tileH = tab.tileH
    if (tileW <= 0 || tileH <= 0) return

    val objs = MapHub.triggerObjs
    val visMask = MapHub.visMask
    // 没有当前触发层上可见的触发器对象时不画(与触发工具是否选中无关)
    if (objs.none { it.layer == MapHub.activeLayer && ((visMask shr it.layer) and 1) == 1 }) return

    val showName = MapViewPrefs.trigShowName
    val showType = MapViewPrefs.trigShowType
    val showProps = MapViewPrefs.trigShowProps
    val showXY = MapViewPrefs.trigShowXY
    val showPos = MapViewPrefs.trigShowPos

    val posPrefix = i18n("位置", "Pos", "Posisi", "Поз.")
    val density = LocalDensity.current
    val cornerPx = with(density) { 2.dp.toPx() }

    val textPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ep.Text.toArgb()
        }
    }
    val bgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99000000.toInt()
            style = Paint.Style.FILL
        }
    }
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

        // 一格屏幕高度; 目标行高取一半 => 一格高的对象正好两行
        val cellScreenH = tileH * zoom
        val zoomedIn = cellScreenH >= MapHub.TRIGGER_PROPS_MIN_CELL_PX
        val lockLayer = MapHub.trigLockLayer
        val lockId = MapHub.trigLockId
        val normalColor = Ep.Text.toArgb()
        val grayColor = 0xFF8E96A3.toInt()
        // 放大后标签字号放大(0.65 格高); 缩小时只显示名称沿用 0.5 格高
        updateLabelTextSize(textPaint, fitCache,
            cellScreenH * if (zoomedIn) 0.65f else 0.5f)
        val lineH = fitCache[1]
        if (lineH <= 0f) return@Canvas
        val pad = max(1f, fitCache[2] * 0.15f)

        val nc = drawContext.canvas.nativeCanvas
        val sb = StringBuilder(64)
        val rect = RectF()
        val wrapped = ArrayList<String>(8)

        nc.save()
        nc.clipRect(0f, 0f, size.width, size.height)
        for (o in objs) {
            if (o.layer != MapHub.activeLayer) continue
            if (((visMask shr o.layer) and 1) == 0) continue

            // 对象矩形的屏幕坐标: canvasPx = 千分之一 tile / 1000 * tile 像素
            val sx = ((o.x / 1000f) * tileW - panX) * zoom + inL
            val sy = ((o.y / 1000f) * tileH - panY) * zoom + inT
            val objW = (o.w / 1000f) * tileW * zoom
            val objH = (o.h / 1000f) * tileH * zoom
            if (objW <= 0f || objH <= 0f) continue
            val objRight = sx + objW
            val objBottom = sy + objH
            // 整体在屏幕外时跳过
            if (objRight <= 0f || sx >= size.width || objBottom <= 0f || sy >= size.height) continue

            // 逻辑行: 字段之间两空格拼接; 属性里的换行保留为新的逻辑行
            val logical = ArrayList<StringBuilder>(8)
            fun appendPart(part: String) {
                if (part.isEmpty()) return
                if (logical.isEmpty()) logical.add(StringBuilder(part))
                else logical.last().append("  ").append(part)
            }
            fun addLine(part: String) { logical.add(StringBuilder(part)) }
            if (!zoomedIn) {
                // 缩小屏幕时只显示触发器名称
                val nm = o.name.trim()
                if (nm.isNotEmpty()) addLine(nm)
            } else {
                if (showName && o.name.isNotBlank()) appendPart(o.name)
                if (showType && o.type.isNotBlank()) appendPart(o.type)
                if (showProps && o.props.isNotBlank()) {
                    val norm = o.props.replace("\r\n", "\n").replace('\r', '\n')
                    val parts = norm.split('\n')
                    var first = 0
                    var last = parts.size
                    while (first < last && parts[first].trimEnd().isEmpty()) first++
                    while (last > first && parts[last - 1].trimEnd().isEmpty()) last--
                    for (i in first until last) {
                        val line = parts[i].trimEnd()
                        if (i == first) appendPart(line) else addLine(line)
                    }
                }
                if (showXY) appendPart("XY ${o.x / 1000},${o.y / 1000}")
                if (showPos) {
                    val px = (o.x / 1000.0 * tileW).roundToInt()
                    val py = (o.y / 1000.0 * tileH).roundToInt()
                    appendPart("$posPrefix $px,${py}px")
                }
            }
            if (logical.isEmpty()) continue

            // 按对象屏幕宽度逐字符折行; 空行保留为空白行
            wrapped.clear()
            val availW = (objW - pad * 2f).coerceAtLeast(1f)
            for (sbLine in logical) {
                val lineText = sbLine.toString()
                if (lineText.isNotEmpty()) wrapLabelLine(lineText, textPaint, availW, wrapped)
                else wrapped.add("")
            }
            if (wrapped.isEmpty()) continue

            var maxW = 0f
            for (lineText in wrapped) {
                val w = textPaint.measureText(lineText)
                if (w > maxW) maxW = w
            }

            // 触发器选择锁定: 非锁定触发器文字/底块变灰
            val grayed = lockId > 0 && !(o.layer == lockLayer && o.id == lockId)
            textPaint.color = if (grayed) grayColor else normalColor
            bgPaint.color = if (grayed) 0x66000000 else 0x99000000.toInt()
            // 全部行绘制: 允许向下超出对象矩形, 不截断(仅受外层屏幕裁剪)
            val bgW = maxW + pad * 2f
            val bgH = wrapped.size * lineH + pad
            rect.set(sx, sy, sx + bgW, sy + bgH)
            nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
            // 行盒顶部对齐对象顶边 (ascent 为负, 基线 = 顶边 - ascent)
            val fm = textPaint.fontMetrics
            var baseline = sy - fm.ascent
            val x = sx + pad
            for (lineText in wrapped) {
                if (lineText.isNotEmpty()) nc.drawText(lineText, x, baseline, textPaint)
                baseline += lineH
            }
        }
        nc.restore()
    }
}

/** 用两个空格拼接启用的字段; 空串已由调用方跳过. */
private fun appendLabelPart(sb: StringBuilder, part: String) {
    if (sb.isNotEmpty()) sb.append("  ")
    sb.append(part)
}

/**
 * 调整标签画笔的字号, 使行高 (descent - ascent) ≈ [targetLineH].
 * 与 MapTriggerPropsOverlay.updatePropTextSize 同款算法:
 * [cache]: [0]=上次目标行高, [1]=实际行高, [2]=字号; 目标未变时直接返回;
 * 先以目标行高作初始字号, 再按 目标/实测 比例迭代收敛; 最小字号 [MIN_LABEL_TEXT_PX].
 */
private fun updateLabelTextSize(paint: Paint, cache: FloatArray, targetLineH: Float) {
    if (cache[0] > 0f && cache[1] > 0f && abs(cache[0] - targetLineH) < 0.01f) return
    if (targetLineH <= 0f) return
    var ts = targetLineH.coerceAtLeast(MIN_LABEL_TEXT_PX)
    repeat(2) {
        paint.textSize = ts
        val fm = paint.fontMetrics
        val h = fm.descent - fm.ascent
        if (h > 0f) ts = (ts * (targetLineH / h)).coerceAtLeast(MIN_LABEL_TEXT_PX)
    }
    paint.textSize = ts
    var fm = paint.fontMetrics
    var lineH = fm.descent - fm.ascent
    if (lineH <= 0f) return
    // 防浮点误差让行高略大于目标, 导致整格高对象 floor 后只剩 1 行
    if (lineH > targetLineH && ts > MIN_LABEL_TEXT_PX) {
        ts = (ts * (targetLineH / lineH) * 0.999f).coerceAtLeast(MIN_LABEL_TEXT_PX)
        paint.textSize = ts
        fm = paint.fontMetrics
        lineH = fm.descent - fm.ascent
        if (lineH <= 0f) return
    }
    cache[0] = targetLineH
    cache[1] = lineH
    cache[2] = ts
}

/**
 * 按 [maxWidth] 逐字符把一行折成多行写入 [out];
 * 每行至少放一个字符 (单字符比可用宽度还宽时也照样放入).
 */
private fun wrapLabelLine(line: String, paint: Paint, maxWidth: Float, out: MutableList<String>) {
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
