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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * 画布/地图边缘坐标标尺(纯绘制层).
 *
 * - 顶部基线 y=76dp(标签栏下方, 本机标签栏底边约 69dp)、左侧基线 x=64dp(左工具栏右侧),
 *   两条细线延伸到屏幕右/下边.
 * - 顶部刻度沿 X 画短竖线, 左侧刻度沿 Y 画短横线; 数字用原生 Canvas 文本 + 半透明黑底.
 * - 单位: 画布 = 像素; 地图 = 格(tileW/tileH).
 * - 间隔: RulerPrefs.step=0 自动 1/2/5×10^k; >0 固定值按 1/2/5/10/…× 放大到可读.
 * - 视口每 50ms 轮询一次(20Hz), 不用 withFrameNanos 120fps 常驻重绘.
 * - 纯 Canvas, 无 pointerInput/clickable, 不拦截触摸.
 */

/** 画布标尺: 2.5D/地图/回放/浏览器场景下整层不组合. */
@Composable
fun CanvasRulerOverlay(modifier: Modifier = Modifier) {
    if (!RulerPrefs.on) return
    // 2.5D 旋转后坐标轴不可信, 不画
    if (MinimapNavHub.mode25On) return
    // 地图/回放/浏览器标签各自占屏, 不叠画布标尺
    if (MapHub.visible) return
    if (ReplayHub.visible) return
    if (BrowserHub.visible) return
    RulerOverlay(viewProvider = CanvasInput.getView, mapMode = false, modifier = modifier)
}

/** 地图标尺: 单位 = 格; 没有活动地图/tileW<=0 时整层不组合. */
@Composable
fun MapRulerOverlay(modifier: Modifier = Modifier) {
    if (!RulerPrefs.on) return
    val tab = MapHub.activeTab() ?: return
    if (tab.tileW <= 0 || tab.tileH <= 0) return
    RulerOverlay(viewProvider = MapInput.view, mapMode = true, modifier = modifier)
}

/**
 * 共用标尺绘制.
 * [viewProvider] 返回 [zoom,panX,panY,vw,vh,inL,inT];
 * 变换: screen = (canvasPx - pan) * zoom + inset.
 */
@Composable
private fun RulerOverlay(
    viewProvider: (() -> FloatArray?)?,
    mapMode: Boolean,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val minGapPx = with(density) { 56.dp.toPx() }
    val topY = with(density) { 76.dp.toPx() }
    val leftX = with(density) { 64.dp.toPx() }
    val textPx = with(density) { 9.sp.toPx() }
    val padPx = with(density) { 2.dp.toPx() }
    val gapPx = with(density) { 3.dp.toPx() }
    val tickPx = with(density) { 2.dp.toPx() }
    val strokePx = with(density) { 1.dp.toPx() }
    val cornerPx = with(density) { 2.dp.toPx() }

    // 地图模式: 每格像素(X/Y 可不同); 画布模式 unitPx=1
    val tileW = if (mapMode) MapHub.activeTab()?.tileW ?: 0 else 1
    val tileH = if (mapMode) MapHub.activeTab()?.tileH ?: 0 else 1
    if (mapMode && (tileW <= 0 || tileH <= 0)) return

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
        val unitX = if (mapMode) tileW.toFloat() else 1f
        val unitY = if (mapMode) tileH.toFloat() else 1f
        if (!(unitX > 0f) || !(unitY > 0f)) return@Canvas

        val ppuX = zoom * unitX      // 每单位(像素/格)的屏幕像素
        val ppuY = zoom * unitY

        val nc = drawContext.canvas.nativeCanvas
        val fm = textPaint.fontMetrics
        val lineH = fm.descent - fm.ascent
        val boxH = lineH + padPx * 2f
        val rect = RectF()

        nc.save()
        nc.clipRect(0f, 0f, size.width, size.height)

        // ---- 基线: 顶部横线 + 左侧竖线 ----
        nc.drawLine(leftX, topY, size.width, topY, basePaint)
        nc.drawLine(leftX, topY, leftX, size.height, basePaint)

        // ---- X 轴(顶部) ----
        val stepX = pickRulerStep(RulerPrefs.step, ppuX, minGapPx).toDouble()
        if (stepX > 0.0) {
            val u0 = (((leftX - inL) / zoom) + panX).toDouble() / unitX
            val u1 = (((size.width - inL) / zoom) + panX).toDouble() / unitX
            var n = ceil(u0 / stepX).roundToLong()
            var count = 0
            while (count < 120) {
                val u = n * stepX
                if (u > u1 + 1e-6) break
                val sx = ((u * unitX - panX) * zoom + inL).toFloat()
                val label = formatRulerValue(u, stepX)
                val half = textPaint.measureText(label) * 0.5f
                // 与左上角/左侧标尺重叠的标签跳过(继续往后找, 不中断)
                if (sx >= leftX + half) {
                    val boxL = sx - half - padPx
                    val boxR = sx + half + padPx
                    if (boxR >= 0f && boxL <= size.width) {
                        // 刻度: 基线上下一共 4dp
                        nc.drawLine(sx, topY - tickPx, sx, topY + tickPx, tickPaint)
                        // 数字画在基线下方, 不遮住顶栏
                        val boxT = topY + gapPx
                        rect.set(boxL, boxT, boxR, boxT + boxH)
                        nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
                        nc.drawText(label, boxL + padPx, boxT + padPx - fm.ascent, textPaint)
                    }
                }
                n++
                count++
            }
        }

        // ---- Y 轴(左侧) ----
        val stepY = pickRulerStep(RulerPrefs.step, ppuY, minGapPx).toDouble()
        if (stepY > 0.0) {
            val u0 = (((topY - inT) / zoom) + panY).toDouble() / unitY
            val u1 = (((size.height - inT) / zoom) + panY).toDouble() / unitY
            var n = ceil(u0 / stepY).roundToLong()
            var count = 0
            while (count < 120) {
                val u = n * stepY
                if (u > u1 + 1e-6) break
                val sy = ((u * unitY - panY) * zoom + inT).toFloat()
                val label = formatRulerValue(u, stepY)
                val boxL = leftX + gapPx
                val boxR = boxL + textPaint.measureText(label) + padPx * 2f
                val boxT = sy - boxH * 0.5f
                // 完全出屏才跳过; 边缘处允许画一半
                if (boxT > size.height || boxT + boxH < 0f) {
                    n++
                    count++
                    continue
                }
                if (boxR <= size.width) {
                    nc.drawLine(leftX - tickPx, sy, leftX + tickPx, sy, tickPaint)
                    rect.set(boxL, boxT, boxR, boxT + boxH)
                    nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
                    nc.drawText(label, boxL + padPx, boxT + padPx - fm.ascent, textPaint)
                }
                n++
                count++
            }
        }

        nc.restore()
    }
}

/**
 * 选步长(单位: 像素/格).
 * 自动([fixed]<=0): 1/2/5×10^k 中第一个使 step*ppu >= [minGapPx] 的值;
 * 固定: 按 {1,2,5,10,20,50,100,200,500,1000}×fixed 放大到可读(仍是 fixed 的整数倍).
 */
private fun pickRulerStep(fixed: Int, ppu: Float, minGapPx: Float): Float {
    if (!(ppu > 0f)) return 1f
    val raw = minGapPx / ppu
    if (fixed <= 0) {
        if (!(raw > 0f) || raw.isInfinite()) return 1f
        val mag = 10.0.pow(floor(log10(raw.toDouble()))).toFloat()
        for (m in floatArrayOf(1f, 2f, 5f, 10f)) {
            val s = m * mag
            if (s >= raw) return s
        }
        return 10f * mag
    }
    val base = fixed.toFloat()
    val mults = intArrayOf(1, 2, 5, 10, 20, 50, 100, 200, 500, 1000)
    for (m in mults) {
        val s = base * m
        if (s * ppu >= minGapPx) return s
    }
    return base * 1000f
}

/** 数字格式: 整数步长直接整数; 亚像素步长(0.5/0.2/0.05…)按小数位输出. */
private fun formatRulerValue(value: Double, step: Double): String {
    if (abs(value) < step * 1e-4) return "0"
    if (step >= 1.0 - 1e-6) return value.roundToLong().toString()
    val decimals = ceil(-log10(step) - 1e-6).toInt().coerceIn(1, 6)
    return String.format(Locale.US, "%.${decimals}f", value)
}

/** 标尺间隔预设循环: 自动 → 10 → 20 → 50 → 100 → 200 → 500 → 1000 → 2000 → 自动. */
private val RULER_STEP_PRESETS = intArrayOf(0, 10, 20, 50, 100, 200, 500, 1000, 2000)

private fun nextRulerStep(cur: Int): Int {
    val i = RULER_STEP_PRESETS.indexOf(cur)
    return if (i < 0) 0 else RULER_STEP_PRESETS[(i + 1) % RULER_STEP_PRESETS.size]
}

/**
 * 「边缘标尺」设置行(画布调整设置 / 地图调整设置共用).
 * 扁平 Ep 风格: 一行总开关 + 一行间隔循环按钮; 单位说明写在末尾小字.
 */
@Composable
fun RulerSettingsRows() {
    val on = RulerPrefs.on
    val step = RulerPrefs.step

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
                    if (step <= 0) i18n("自动", "Auto", "Otomatis") else "$step",
                    color = if (on) Ep.Accent else Ep.Disabled,
                    fontSize = 9.5.sp, maxLines = 1, softWrap = false
                )
            }
        }
        Text(
            i18n(
                "间隔单位：画布为像素，地图为格；「自动」按缩放选 1/2/5×10 的整数倍。",
                "Interval unit: pixels on canvas, tiles on map. Auto picks 1/2/5×10 steps for the zoom.",
                "Satuan interval: piksel di kanvas, ubin di peta. Otomatis memilih langkah 1/2/5×10 sesuai zoom."
            ),
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}
