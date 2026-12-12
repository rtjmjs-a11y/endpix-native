package com.endpix.nativeapp.ui

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.floor

/**
 * 画布/地图边缘坐标标尺(纯绘制层).
 *
 * 标尺固定画在屏幕左上边缘(顶部基线 y=76dp、左侧基线 x=64dp, 在标签栏/左工具栏之外),
 * 数值仍是内容坐标(原点 = 画布/地图左上角): sx = (v*unitW - panX)*zoom + inL.
 * - 只画 0..内容宽/高 内、且当前屏幕可见区间内的数字; 固定 RulerPrefs.step 的整数倍.
 * - 低缩放下与上一个已画标签重叠的直接跳过(值仍是 step 的整数倍, 不改进隔).
 * - 0 = 内容原点: 略出屏/贴角时也画, 标签框夹到标尺起点内侧.
 * - 单位: 画布 = 像素(canvasW/H); 地图 = 格(wTiles/hTiles, tileW/H 像素).
 * - 视口每 50ms 轮询一次(20Hz); 纯 Canvas, 无 pointerInput/clickable, 不拦截触摸.
 */

/** 画布标尺: 内容尺寸由 [canvasW]/[canvasH](画布像素) 传入. */
@Composable
fun CanvasRulerOverlay(
    canvasW: Int = 0,
    canvasH: Int = 0,
    modifier: Modifier = Modifier,
) {
    if (!RulerPrefs.on) return
    // 2.5D 旋转后坐标轴不可信, 不画
    if (MinimapNavHub.mode25On) return
    // 地图/回放/浏览器标签各自占屏, 不叠画布标尺
    if (MapHub.visible) return
    if (ReplayHub.visible) return
    if (BrowserHub.visible) return
    RulerOverlay(
        viewProvider = CanvasInput.getView,
        unitW = 1f, unitH = 1f,
        contentW = canvasW, contentH = canvasH,
        modifier = modifier
    )
}

/** 地图标尺: 单位 = 格; 没有活动地图/tileW<=0 时整层不组合. */
@Composable
fun MapRulerOverlay(modifier: Modifier = Modifier) {
    if (!RulerPrefs.on) return
    val tab = MapHub.activeTab() ?: return
    if (tab.tileW <= 0 || tab.tileH <= 0) return
    if (tab.wTiles <= 0 || tab.hTiles <= 0) return
    RulerOverlay(
        viewProvider = MapInput.view,
        unitW = tab.tileW.toFloat(), unitH = tab.tileH.toFloat(),
        contentW = tab.wTiles, contentH = tab.hTiles,
        modifier = modifier
    )
}

/**
 * 共用标尺绘制.
 * [viewProvider] 返回 [zoom,panX,panY,vw,vh,inL,inT];
 * 变换: screen = (canvasPx - pan) * zoom + inset; 单位换算见 [unitW]/[unitH].
 */
@Composable
private fun RulerOverlay(
    viewProvider: (() -> FloatArray?)?,
    unitW: Float,
    unitH: Float,
    contentW: Int,
    contentH: Int,
    modifier: Modifier,
) {
    // 固定间隔; 旧持久化值可能是 0, 回退到预设首项(100), 与设置行显示保持一致
    val step = if (RulerPrefs.step > 0) RulerPrefs.step else 100
    if (contentW <= 0 || contentH <= 0 || unitW <= 0f || unitH <= 0f) return

    val density = LocalDensity.current
    val topY = with(density) { 76.dp.toPx() }     // 顶部基线: 标签栏下方
    val leftX = with(density) { 64.dp.toPx() }    // 左侧基线: 左工具栏右侧
    val textPx = with(density) { 9.sp.toPx() }
    val padPx = with(density) { 2.dp.toPx() }
    val gapPx = with(density) { 3.dp.toPx() }
    val labelGapPx = with(density) { 3.dp.toPx() }
    val tickPx = with(density) { 2.dp.toPx() }
    val strokePx = with(density) { 1.dp.toPx() }
    val cornerPx = with(density) { 2.dp.toPx() }

    val textColor = Ep.Text.toArgb()
    val tickColor = Ep.Sub.toArgb()
    val baseColor = Ep.Sub.copy(alpha = 0.35f).toArgb()

    val textPaint = remember(textPx, textColor) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = textPx
        }
    }
    val tickPaint = remember(strokePx, tickColor) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tickColor
            strokeWidth = strokePx
            style = Paint.Style.STROKE
        }
    }
    val basePaint = remember(strokePx, baseColor) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = baseColor
            strokeWidth = strokePx
            style = Paint.Style.STROKE
        }
    }
    val bgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99000000.toInt()
            style = Paint.Style.FILL
        }
    }

    // 视口快照: 50ms 轮询(20Hz), 平移/缩放时标尺跟随
    var view by remember { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            val v = try { viewProvider?.invoke() } catch (_: Throwable) { null }
            view = if (v != null && v.size >= 7) v.copyOf(7) else null
            delay(50)
        }
    }

    Canvas(modifier.fillMaxSize()) {
        val v = view ?: return@Canvas
        if (v.size < 7) return@Canvas
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val zoom = v[0]
        if (!(zoom > 0.0001f)) return@Canvas
        val panX = v[1]
        val panY = v[2]
        val inL = v[5]
        val inT = v[6]

        val ppuX = zoom * unitW          // 每单位(像素/格)的屏幕像素
        val ppuY = zoom * unitH
        // 内容原点(左上角 0,0)的屏幕坐标, 只用于把数值换算成屏幕位置
        val ox = -panX * zoom + inL
        val oy = -panY * zoom + inT

        val nc = drawContext.canvas.nativeCanvas
        val fm = textPaint.fontMetrics
        val lineH = fm.descent - fm.ascent
        val boxH = lineH + padPx * 2f
        val rect = RectF()
        val stepD = step.toDouble()

        nc.save()
        nc.clipRect(0f, 0f, size.width, size.height)

        // ---- 顶部标尺: 固定屏幕基线 y=topY; 数值 = 内容坐标 ----
        nc.drawLine(leftX, topY, size.width, topY, basePaint)
        val nMaxX = (contentW / step).toLong()
        // 基线起点(x=leftX)对应的内容值, 从它开始找 step 的整数倍
        val uAtXStart = ((leftX - inL) / zoom + panX) / unitW
        var n = floor(uAtXStart.toDouble() / stepD).toLong().coerceAtLeast(0L)
        var drawnX = 0
        var lastRight = Float.NEGATIVE_INFINITY
        var topZeroDrawn = false
        while (n <= nMaxX && drawnX < 120) {
            val value = n * step
            val sx = (ox.toDouble() + value.toDouble() * ppuX.toDouble()).toFloat()
            if (sx > size.width) break
            val label = value.toString()
            val half = textPaint.measureText(label) * 0.5f
            val boxW = half * 2f + padPx * 2f
            val boxT = topY + gapPx
            if (n == 0L) {
                // 内容原点: 贴角/略出屏也画, 标签框夹到基线起点右侧
                val boxL = maxOf(sx - half - padPx, leftX)
                // 0 只有在真实位置确实落在可见区间(允许半个标签在屏边)时才画;
                // 内容原点远在屏幕外时不能把 0 硬贴到标尺起点
                if (sx >= -(half + padPx) && sx <= size.width &&
                    boxL + boxW <= size.width) {
                    if (sx >= leftX) nc.drawLine(sx, topY - tickPx, sx, topY + tickPx, tickPaint)
                    rect.set(boxL, boxT, boxL + boxW, boxT + boxH)
                    nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
                    nc.drawText(label, boxL + padPx, boxT + padPx - fm.ascent, textPaint)
                    lastRight = boxL + boxW
                    drawnX++
                    topZeroDrawn = true
                }
            } else {
                val boxL = sx - half - padPx
                val boxR = boxL + boxW
                // 与左上角/左侧标尺重叠的跳过; 与上一个已画标签重叠的跳过
                if (sx >= leftX + half && boxL >= lastRight + labelGapPx) {
                    nc.drawLine(sx, topY - tickPx, sx, topY + tickPx, tickPaint)
                    rect.set(boxL, boxT, boxR, boxT + boxH)
                    nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
                    nc.drawText(label, boxL + padPx, boxT + padPx - fm.ascent, textPaint)
                    lastRight = boxR
                    drawnX++
                }
            }
            n++
        }

        // ---- 左侧标尺: 固定屏幕基线 x=leftX; 数值 = 内容坐标 ----
        nc.drawLine(leftX, topY, leftX, size.height, basePaint)
        val nMaxY = (contentH / step).toLong()
        // 基线起点(y=topY)对应的内容值
        val uAtYStart = ((topY - inT) / zoom + panY) / unitH
        var m = floor(uAtYStart.toDouble() / stepD).toLong().coerceAtLeast(0L)
        var drawnY = 0
        var lastBottom = Float.NEGATIVE_INFINITY
        val yBoxL = leftX + gapPx
        while (m <= nMaxY && drawnY < 120) {
            val value = m * step
            val sy = (oy.toDouble() + value.toDouble() * ppuY.toDouble()).toFloat()
            if (sy > size.height) break
            val label = value.toString()
            val boxR = yBoxL + textPaint.measureText(label) + padPx * 2f
            if (boxR > size.width) break
            if (m == 0L) {
                // 内容原点: 只在真实位置可见时画; 顶部已画过 0 就不重复
                val boxT = maxOf(sy - boxH * 0.5f, topY)
                if (!topZeroDrawn && sy >= -boxH * 0.5f && sy <= size.height &&
                    boxT + boxH <= size.height) {
                    if (sy >= topY) nc.drawLine(leftX - tickPx, sy, leftX + tickPx, sy, tickPaint)
                    rect.set(yBoxL, boxT, boxR, boxT + boxH)
                    nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
                    nc.drawText(label, yBoxL + padPx, boxT + padPx - fm.ascent, textPaint)
                    lastBottom = boxT + boxH
                    drawnY++
                }
            } else {
                val boxT = sy - boxH * 0.5f
                // 基线以上(顶栏区)不画; 与上一个已画标签重叠的跳过
                if (sy >= topY + boxH * 0.5f && boxT >= lastBottom + labelGapPx) {
                    nc.drawLine(leftX - tickPx, sy, leftX + tickPx, sy, tickPaint)
                    rect.set(yBoxL, boxT, boxR, boxT + boxH)
                    nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
                    nc.drawText(label, yBoxL + padPx, boxT + padPx - fm.ascent, textPaint)
                    lastBottom = boxT + boxH
                    drawnY++
                }
            }
            m++
        }

        nc.restore()
    }
}

/** 标尺间隔预设循环: 100 → 200 → 500 → 1000 → 2000 → 100. */
private val RULER_STEP_PRESETS = intArrayOf(100, 200, 500, 1000, 2000)

private fun nextRulerStep(cur: Int): Int {
    val i = RULER_STEP_PRESETS.indexOf(cur)
    return if (i < 0) RULER_STEP_PRESETS[0] else RULER_STEP_PRESETS[(i + 1) % RULER_STEP_PRESETS.size]
}

/**
 * 「边缘标尺」设置行(画布调整设置 / 地图调整设置共用).
 * 扁平 Ep 风格: 一行总开关 + 一行间隔循环按钮; 单位说明写在末尾小字.
 */
@Composable
fun RulerSettingsRows() {
    val on = RulerPrefs.on
    val step = RulerPrefs.step
    val shown = if (step > 0) step else RULER_STEP_PRESETS[0]

    Column(Modifier.fillMaxWidth()) {
        Text(
            i18n("边缘标尺", "Edge ruler", "Penggaris tepi"),
            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1
        )
        Spacer(Modifier.height(3.dp))
        Row(
            Modifier.fillMaxWidth().height(26.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("坐标标尺", "Coordinate ruler", "Penggaris koordinat"),
                color = Ep.Text, fontSize = 9.5.sp, maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            MapSettingSwitch(on) { RulerPrefs.changeOn(!on) }
        }
        Row(
            Modifier.fillMaxWidth().height(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("标尺间隔", "Ruler interval", "Interval penggaris"),
                color = Ep.Text, fontSize = 9.5.sp, maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            Box(
                Modifier.height(20.dp)
                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .clickable(interactionSource = null, indication = null) {
                        RulerPrefs.changeStep(nextRulerStep(step))
                    }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "$shown",
                    color = if (on) Ep.Accent else Ep.Disabled,
                    fontSize = 9.5.sp, maxLines = 1, softWrap = false
                )
            }
        }
        Text(
            i18n(
                "按设置的间隔绘制（如 100）；单位：画布为像素，地图为格。",
                "Drawn at the set interval (e.g. 100). Unit: pixels on canvas, tiles on map.",
                "Digambar pada interval yang diatur (mis. 100). Satuan: piksel di kanvas, ubin di peta."
            ),
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}
