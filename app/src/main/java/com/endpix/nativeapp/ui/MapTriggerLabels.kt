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
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * 地图编辑器: 已放置触发器的小字标签层.
 *
 * 只叠在画布之上, 不参与触摸(纯 Canvas, 无 pointerInput).
 * 视口参数 [MapInput.view] 每 50ms 轮询一次, 平移/缩放/拖动对象时标签跟随;
 * 关闭总开关或没有可见触发器对象时整层不组合, 不做任何绘制.
 */
@Composable
fun TriggerLabelOverlay(modifier: Modifier = Modifier) {
    if (!MapViewPrefs.trigLabelsOn) return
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

    val posPrefix = i18n("位置", "Pos", "Posisi")
    val density = LocalDensity.current
    val textPx = with(density) { 9.sp.toPx() }
    val padPx = with(density) { 2.dp.toPx() }
    val gapPx = with(density) { 2.dp.toPx() }
    val cornerPx = with(density) { 2.dp.toPx() }

    val textPaint = remember(textPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ep.Text.toArgb()
            textSize = textPx
        }
    }
    val bgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99000000.toInt()
            style = Paint.Style.FILL
        }
    }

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

        val nc = drawContext.canvas.nativeCanvas
        val sb = StringBuilder(64)
        val rect = RectF()
        val fm = textPaint.fontMetrics
        val lineH = fm.descent - fm.ascent
        val labelH = lineH + padPx * 2f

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

            // 对象左上角的屏幕坐标: canvasPx = 千分之一 tile / 1000 * tile 像素
            val sx = ((o.x / 1000f) * tileW - panX) * zoom + inL
            val sy = ((o.y / 1000f) * tileH - panY) * zoom + inT
            val textW = textPaint.measureText(sb, 0, sb.length)
            val boxW = textW + padPx * 2f

            // 整块标签都在屏幕外时跳过, 避免无意义绘制
            if (sx + boxW < 0f || sx > size.width) continue

            // 默认画在对象上方 2dp; 上方超出屏幕顶部时改画在对象内部顶端
            var top = sy - gapPx - labelH
            if (top < 0f) top = sy
            if (top > size.height || top + labelH < 0f) continue

            rect.set(sx, top, sx + boxW, top + labelH)
            nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
            val baseline = top + padPx - fm.ascent
            nc.drawText(sb, 0, sb.length, rect.left + padPx, baseline, textPaint)
        }
        nc.restore()
    }
}

/** 用两个空格拼接启用的字段; 空串已由调用方跳过. */
private fun appendLabelPart(sb: StringBuilder, part: String) {
    if (sb.isNotEmpty()) sb.append("  ")
    sb.append(part)
}
