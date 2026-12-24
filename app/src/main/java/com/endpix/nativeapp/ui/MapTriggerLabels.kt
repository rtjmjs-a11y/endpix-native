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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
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
 * 标签画在每个触发器对象矩形内的左上角, 并按对象矩形裁剪; 属性小字层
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
    // 没有可见层上的触发器对象时不画(与触发工具是否选中无关)
    if (objs.none { ((visMask shr it.layer) and 1) == 1 }) return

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

    // 视口快照: 50ms 轮询, 避免 withFrameNanos 120fps 常驻重绘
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
        updateLabelTextSize(textPaint, fitCache, cellScreenH * 0.5f)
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
            if (((visMask shr o.layer) and 1) == 0) continue

            sb.setLength(0)
            if (showName && o.name.isNotBlank()) appendLabelPart(sb, o.name)
            if (showType && o.type.isNotBlank()) appendLabelPart(sb, o.type)
            if (showProps && o.props.isNotBlank()) {
                appendLabelPart(sb, o.props.replace('\n', ' ').replace('\r', ' '))
            }
            if (showXY) appendLabelPart(sb, "XY ${o.x / 1000},${o.y / 1000}")
            if (showPos) {
                val px = (o.x / 1000.0 * tileW).roundToInt()
                val py = (o.y / 1000.0 * tileH).roundToInt()
                appendLabelPart(sb, "$posPrefix $px,${py}px")
            }
            if (sb.isEmpty()) continue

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

            // 按对象屏幕宽度逐字符折行
            wrapped.clear()
            wrapLabelLine(sb.toString(), textPaint, objW - pad * 2f, wrapped)
            if (wrapped.isEmpty()) continue

            // 高度最多容纳 floor(objH / lineH) 行 (至少 1 行; 一格高对象 => 2 行)
            val maxLines = floor(objH / lineH).toInt().coerceAtLeast(1)
            val count = minOf(maxLines, wrapped.size)
            var maxW = 0f
            for (i in 0 until count) {
                val w = textPaint.measureText(wrapped[i])
                if (w > maxW) maxW = w
            }

            // 逐对象裁剪到自身矩形, 文字不越出对象边界
            nc.save()
            nc.clipRect(sx + 0.5f, sy + 0.5f, objRight, objBottom)
            // 背景仅在对象左上角内部, 宽高不超过对象矩形
            val bgW = minOf(objW, maxW + pad * 2f)
            val bgH = minOf(objH, count * lineH + pad)
            rect.set(sx, sy, sx + bgW, sy + bgH)
            nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
            // 行盒顶部对齐对象顶边 (ascent 为负, 基线 = 顶边 - ascent)
            val fm = textPaint.fontMetrics
            var baseline = sy - fm.ascent
            val x = sx + pad
            for (i in 0 until count) {
                nc.drawText(wrapped[i], x, baseline, textPaint)
                baseline += lineH
            }
            nc.restore()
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
