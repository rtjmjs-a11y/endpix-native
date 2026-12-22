package com.endpix.nativeapp.ui

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    if (!RulerPrefs.canvasOn) return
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
        step = RulerPrefs.canvasStep,
        outward = RulerPrefs.canvasOut,
        modifier = modifier
    )
}

/** 地图标尺: 单位 = 格; 没有活动地图/tileW<=0 时整层不组合. 草稿地图视图按草稿地图自己的尺寸画. */
@Composable
fun MapRulerOverlay(modifier: Modifier = Modifier) {
    if (!RulerPrefs.mapOn) return
    val tab = MapHub.activeTab() ?: return
    if (tab.tileW <= 0 || tab.tileH <= 0) return
    if (tab.wTiles <= 0 || tab.hTiles <= 0) return
    val scratch = MapHub.scratchMode
    val contentW = if (scratch) MapHub.scratchW else tab.wTiles
    val contentH = if (scratch) MapHub.scratchH else tab.hTiles
    RulerOverlay(
        viewProvider = MapInput.view,
        unitW = tab.tileW.toFloat(), unitH = tab.tileH.toFloat(),
        contentW = contentW, contentH = contentH,
        step = RulerPrefs.mapStep,
        outward = RulerPrefs.mapOut,
        modifier = modifier
    )
}

/**
 * 共用标尺绘制.
 * [viewProvider] 返回 [zoom,panX,panY,vw,vh,inL,inT];
 * 变换: screen = (canvasPx - pan) * zoom + inset; 单位换算见 [unitW]/[unitH].
 * [outward]=true 时数字画在内容外侧(上边缘之上/左边缘之左).
 */
@Composable
private fun RulerOverlay(
    viewProvider: (() -> FloatArray?)?,
    unitW: Float,
    unitH: Float,
    contentW: Int,
    contentH: Int,
    step: Int,
    outward: Boolean,
    modifier: Modifier,
) {
    // 旧持久化值可能是 0, 回退到 100
    val stepUse = if (step > 0) step else 100
    if (contentW <= 0 || contentH <= 0 || unitW <= 0f || unitH <= 0f) return

    val density = LocalDensity.current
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

    // 视口快照: 每帧从原生读一次(与地图/画布渲染同帧), 只为真正变化的参数重建状态,
    // 平移/缩放时数字贴着内容走, 不再有 50ms 轮询的滞后和抖动.
    var view by remember { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(Unit) {
        var last = FloatArray(7)
        var hasLast = false
        while (true) {
            withFrameNanos { }
            val v = try { viewProvider?.invoke() } catch (_: Throwable) { null }
            if (v != null && v.size >= 7) {
                var changed = !hasLast
                for (i in 0 until 7) {
                    if (v[i] != last[i]) { last[i] = v[i]; changed = true }
                }
                if (changed) {
                    hasLast = true
                    view = v.copyOf(7)
                }
            } else if (hasLast) {
                hasLast = false
                view = null
            }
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
        // 内容左上角(0,0)和右下角的屏幕坐标: 标尺贴着内容边缘画
        val ox = -panX * zoom + inL
        val oy = -panY * zoom + inT
        val edgeR = ox + contentW * ppuX
        val edgeB = oy + contentH * ppuY

        val nc = drawContext.canvas.nativeCanvas
        val fm = textPaint.fontMetrics
        val lineH = fm.descent - fm.ascent
        val boxH = lineH + padPx * 2f
        val rect = RectF()

        nc.save()
        nc.clipRect(0f, 0f, size.width, size.height)
        var topZeroDrawn = false

        // ---- X 轴: 沿内容上边缘 y=oy; 边缘不在屏幕内则整轴不画 ----
        if (oy >= 0f && oy <= size.height) {
            nc.drawLine(ox, oy, edgeR, oy, basePaint)
            val nMax = (contentW / stepUse).toLong()
            // 屏幕左缘对应的内容值, 从它附近开始找 step 整数倍
            val uAtLeft = ((0f - inL) / zoom + panX) / unitW
            var n = floor(uAtLeft.toDouble() / stepUse.toDouble()).toLong().coerceAtLeast(0L)
            var drawn = 0
            var lastRight = Float.NEGATIVE_INFINITY
            // 向内 = 数字在上边缘下方(内容里); 向外 = 上边缘上方(内容外)
            // 向外标签会被顶部标签栏/屏幕顶挡住时, 自动画到内容内侧(下方), 保证完整显示
            val topSafe = with(density) { 76.dp.toPx() }
            val useOutX = outward && (oy - gapPx - boxH) >= topSafe
            val boxT = if (useOutX) oy - gapPx - boxH else oy + gapPx
            while (n <= nMax && drawn < 120) {
                val value = n * stepUse
                val sx = (ox.toDouble() + value.toDouble() * ppuX.toDouble()).toFloat()
                if (sx > size.width) break
                if (sx >= 0f) {
                    val label = value.toString()
                    val half = textPaint.measureText(label) * 0.5f
                    var boxL = sx - half - padPx
                    var boxR = sx + half + padPx
                    // 贴屏幕左右边缘的标签夹回屏内, 保证 0 等贴边数字完整显示
                    if (boxL < 0f) { boxR += -boxL; boxL = 0f }
                    if (boxR > size.width) { boxL -= (boxR - size.width); boxR = size.width }
                    if (boxL < 0f) boxL = 0f
                    // 只画内容范围内、屏幕可见且不与上一标签重叠的值; 向外时上方放不下就跳过
                    if (boxR >= 0f && boxL <= size.width && boxT + boxH >= 0f &&
                        boxL >= lastRight + labelGapPx) {
                        if (useOutX) nc.drawLine(sx, oy - tickPx, sx, oy, tickPaint)
                        else nc.drawLine(sx, oy, sx, oy + tickPx, tickPaint)
                        rect.set(boxL, boxT, boxR, boxT + boxH)
                        nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
                        nc.drawText(label, boxL + padPx, boxT + padPx - fm.ascent, textPaint)
                        lastRight = boxR
                        drawn++
                        if (n == 0L) topZeroDrawn = true
                    }
                }
                n++
            }
        }

        // ---- Y 轴: 沿内容左边缘 x=ox; 边缘不在屏幕内则整轴不画 ----
        if (ox >= 0f && ox <= size.width) {
            nc.drawLine(ox, oy, ox, edgeB, basePaint)
            val nMax = (contentH / stepUse).toLong()
            val uAtTop = ((0f - inT) / zoom + panY) / unitH
            var n = floor(uAtTop.toDouble() / stepUse.toDouble()).toLong().coerceAtLeast(0L)
            var drawn = 0
            var lastBottom = Float.NEGATIVE_INFINITY
            while (n <= nMax && drawn < 120) {
                val value = n * stepUse
                val sy = (oy.toDouble() + value.toDouble() * ppuY.toDouble()).toFloat()
                if (sy > size.height) break
                // 顶部轴已经画过 0 时, 左侧不再重复画 0
                if (n == 0L && topZeroDrawn) { n++; continue }
                if (sy >= 0f) {
                    val label = value.toString()
                    val textW = textPaint.measureText(label)
                    // 向内 = 数字在左边缘右侧(内容里); 向外 = 左边缘左侧(内容外)
                    // 向外标签会被左侧工具栏/屏幕左缘挡住时, 自动画到内容内侧(右边), 保证完整显示
                    val railSafe = with(density) { 56.dp.toPx() }
                    val outL = ox - gapPx - textW - padPx * 2f
                    val useOut = outward && outL >= railSafe
                    val boxL = if (useOut) outL else ox + gapPx
                    val boxR = boxL + textW + padPx * 2f
                    var boxT = sy - boxH * 0.5f
                    if (boxT < 0f) boxT = 0f
                    if (boxT + boxH > size.height) boxT = size.height - boxH
                    // 向外时左边放不下就跳过该值; 向内时右边超出屏幕则停止
                    if (useOut && boxL < 0f) { n++; continue }
                    if (!useOut && boxR > size.width) break
                    if (boxT + boxH >= 0f && boxT <= size.height &&
                        boxT >= lastBottom + labelGapPx) {
                        if (useOut) nc.drawLine(ox - tickPx, sy, ox, sy, tickPaint)
                        else nc.drawLine(ox, sy, ox + tickPx, sy, tickPaint)
                        rect.set(boxL, boxT, boxR, boxT + boxH)
                        nc.drawRoundRect(rect, cornerPx, cornerPx, bgPaint)
                        nc.drawText(label, boxL + padPx, boxT + padPx - fm.ascent, textPaint)
                        lastBottom = boxT + boxH
                        drawn++
                    }
                }
                n++
            }
        }

        nc.restore()
    }
}

/**
 * 「坐标标尺」设置(画布调整设置 / 地图调整设置共用).
 * 画布和地图各自独立保存: 开关 / 间隔(可手动输入) / 向内或向外.
 * [isMap]=true 时单位显示为格, 否则为像素.
 */
@Composable
fun RulerSettingsRows(isMap: Boolean) {
    val on = RulerPrefs.on(isMap)
    val step = RulerPrefs.step(isMap)
    val out = RulerPrefs.outward(isMap)
    val unit = if (isMap) i18n("格", "tiles", "ubin", "плитка") else i18n("像素", "px", "piksel", "пикселей")

    Column(Modifier.fillMaxWidth()) {
        Text(
            i18n("坐标标尺", "Coordinate ruler", "Penggaris koordinat", "Координатная линейка"),
            color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
        )
        Spacer(Modifier.height(2.dp))
        // 开关
        Row(
            Modifier.fillMaxWidth().height(30.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("显示标尺", "Show ruler", "Tampilkan penggaris", "Показать линейку"),
                color = Ep.Text, fontSize = 10.sp, maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            MapSettingSwitch(on) { RulerPrefs.changeOn(isMap, !on) }
        }
        // 间隔(手动输入)
        Row(
            Modifier.fillMaxWidth().height(30.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("间隔", "Interval", "Interval", "Интервал"),
                color = if (on) Ep.Text else Ep.Sub, fontSize = 10.sp, maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            RulerStepInput(step, on) { RulerPrefs.changeStep(isMap, it) }
            Spacer(Modifier.width(4.dp))
            Text(unit, color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1)
        }
        // 向内 / 向外
        Row(
            Modifier.fillMaxWidth().height(30.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("方向", "Direction", "Arah", "Направление"),
                color = if (on) Ep.Text else Ep.Sub, fontSize = 10.sp, maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            RulerDirChip(i18n("向内", "Inside", "Dalam", "Внутри"), !out, on) {
                RulerPrefs.changeOutward(isMap, false)
            }
            Spacer(Modifier.width(4.dp))
            RulerDirChip(i18n("向外", "Outside", "Luar", "Снаружи"), out, on) {
                RulerPrefs.changeOutward(isMap, true)
            }
        }
        Text(
            i18n("从左上角 0 点起算；间隔可直接输入 1–100000。",
                "Origin at top-left (0); interval can be typed (1–100000).",
                "Titik asal kiri atas (0); interval dapat diketik (1–100000).", "Начало координат вверху слева (0); интервал можно ввести (1–100000)."),
            color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 11.5.sp,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

/** 标尺间隔输入框: 只收数字, 边输入边生效(1..100000). */
@Composable
private fun RulerStepInput(value: Int, enabled: Boolean, onValue: (Int) -> Unit) {
    var txt by remember { mutableStateOf(value.toString()) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value) {
        if (!focused && txt != value.toString()) txt = value.toString()
    }
    Box(
        Modifier.width(62.dp).height(24.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        BasicTextField(
            value = txt,
            onValueChange = { s ->
                val d = s.filter { it.isDigit() }.take(6)
                txt = d
                val v = d.toIntOrNull()
                if (v != null && v in 1..100000) onValue(v)
            },
            singleLine = true,
            enabled = enabled,
            textStyle = TextStyle(
                color = if (enabled) Ep.Text else Ep.Disabled, fontSize = 10.sp
            ),
            cursorBrush = SolidColor(Ep.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
        )
    }
}

/** 向内/向外 小按钮. */
@Composable
private fun RulerDirChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(24.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (selected) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (!enabled) Ep.Disabled else if (selected) Color.Black else Ep.Text,
            fontSize = 9.sp, maxLines = 1, softWrap = false
        )
    }
}
