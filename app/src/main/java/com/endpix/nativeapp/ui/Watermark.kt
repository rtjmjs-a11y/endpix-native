package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface

// 水印/个性签名配置(旧项目: 水印 -30° 平铺, 签名四角带背景板)
data class WatermarkSettings(
    val wmOn: Boolean = false,
    val wmText: String = "Endpix",
    val wmAlpha: Int = 20,              // 5..30 %
    val wmColor: Int = 0xFFFFFFFF.toInt(),
    val wmSize: Int = 28,               // px(旧项目默认 28)
    val sigOn: Boolean = false,
    // 品牌签名 = 图标 + 最多两行文本(默认取当前"世纪工艺"水印内容)
    val sigText: String = i18n("Century Craftsmanship\n世纪工艺"),
    val sigSize: Int = 14,              // px(旧项目默认 14)
    val sigCorner: Int = 3,             // 0左上 1右上 2左下 3右下
    val sigBg: Int = 0xB21A1A1A.toInt(),// ARGB: 旧项目 #1A1A1A × 70%
    val sigIconPath: String = "",       // 自定义图标(空=内置品牌线稿)
    val sigPortrait: Boolean = true,    // 竖屏右下角是否显示品牌签名(横屏/导出不受影响)
    val sigDate: Boolean = true,        // 横屏/导出签名底板内是否显示日期(横屏左下角菜单可切换)
    val sigDistPct: Int = 0,            // 签名向屏幕中心收拢的距离 0..100%(0=贴角, 100=居中)
)

fun cornerName(c: Int): String = when (c) {
    0 -> i18n("左上")
    1 -> i18n("右上")
    2 -> i18n("左下")
    else -> i18n("右下")
}

/**
 * 导出水印文字平铺(-30°): W/H 为输出像素尺寸, sizePx 为文字像素大小。
 * 导出烘焙和导出对话框预览共用, 保证预览与成品一致。
 */
fun drawExportWatermarkText(
    cv: android.graphics.Canvas, W: Float, H: Float,
    textRaw: String, alphaPct: Int, sizePx: Float, color: Int,
    padScale: Float = 1f,
    densityPct: Int = 100,
) {
    if (W <= 0f || H <= 0f || sizePx <= 0f) return
    val alpha = (alphaPct.coerceIn(0, 100) * 255 / 100)
    if (alpha <= 0) return
    val density = (densityPct.coerceIn(20, 300) / 100f)
    val text = textRaw.ifBlank { "Endpix" }
    val lines = text.lines()
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        this.alpha = alpha
        textSize = sizePx
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    var maxW = 0f
    for (ln in lines) maxW = maxOf(maxW, p.measureText(ln))
    val lineH = p.textSize * 1.1f
    val blockH = lineH * lines.size
    val cellW = maxW + 80f * padScale / density
    val cellH = blockH + 70f * padScale / density
    val cols = maxOf(2, (W / cellW).toInt())
    val rows = maxOf(2, (H / cellH).toInt())
    val stepX = W / cols
    val stepY = H / rows
    for (row in 0 until rows) for (col in 0 until cols) {
        val cx = stepX * (col + 0.5f)
        val cy = stepY * (row + 0.5f)
        val save = cv.save()
        cv.rotate(-30f, cx, cy)
        var ty = cy - blockH * 0.5f - p.fontMetrics.ascent
        for (ln in lines) {
            cv.drawText(ln, cx, ty, p)
            ty += lineH
        }
        cv.restoreToCount(save)
    }
}

// 品牌图标(icon_v18.svg, viewBox 512×512, artwork translate(3.25,0)) → Android Canvas:
// 竖屏水印/签名/导出共用
private val brandIconOrbitOval = RectF(40f, 96f, 360f, 416f)
private val brandIconStrokePath: android.graphics.Path = android.graphics.Path().apply {
    // orbit 圆弧(r=160, 圆心 200,256) + 虚线圆点只描边
    moveTo(346.17f, 321.08f); arcTo(brandIconOrbitOval, 24f, 66.37f, false)
    moveTo(61.44f, 336.00f); arcTo(brandIconOrbitOval, 150f, 60f, false)
    moveTo(198.98f, 96.00f); arcTo(brandIconOrbitOval, -90.36f, 23.92f, false)
    moveTo(295.06f, 127.30f); arcTo(brandIconOrbitOval, -53.55f, 29.55f, false)
    addCircle(280.00f, 117.44f, 18f, android.graphics.Path.Direction.CW)
    // 几何折线 + 描边三角
    moveTo(78f, 56f); lineTo(278f, 256f)
    moveTo(78f, 456f); lineTo(278f, 256f)
    moveTo(78f, 56f); lineTo(200.22f, 333.78f)
    moveTo(78f, 456f); lineTo(200.22f, 178.22f)
    moveTo(78f, 56f); lineTo(129.80f, 107.80f); lineTo(107.50f, 123.05f); close()
    moveTo(78f, 456f); lineTo(129.80f, 404.20f); lineTo(107.50f, 388.95f); close()
    moveTo(200.22f, 178.22f); lineTo(434.17f, 256f); lineTo(200.22f, 333.78f)
    moveTo(278f, 256f); lineTo(434.17f, 256f)
}
private val brandIconFillPath: android.graphics.Path = android.graphics.Path().apply {
    // 实心圆点
    addCircle(346.17f, 321.08f, 13f, android.graphics.Path.Direction.CW)
    addCircle(198.98f, 416.00f, 13f, android.graphics.Path.Direction.CW)
    addCircle(61.44f, 336.00f, 13f, android.graphics.Path.Direction.CW)
    addCircle(61.44f, 176.00f, 13f, android.graphics.Path.Direction.CW)
    addCircle(198.98f, 96.00f, 13f, android.graphics.Path.Direction.CW)
    addCircle(346.17f, 190.92f, 13f, android.graphics.Path.Direction.CW)
    // 实心三角
    moveTo(78f, 56f); lineTo(129.80f, 107.80f); lineTo(107.50f, 123.05f); close()
    moveTo(78f, 456f); lineTo(129.80f, 404.20f); lineTo(107.50f, 388.95f); close()
}
fun drawBrandIconNative(cv: android.graphics.Canvas, left: Float, top: Float, size: Float, alpha: Int) {
    if (size <= 0f) return
    val k = size / 512f
    val save = cv.save()
    cv.translate(left + 3.25f * k, top)
    cv.scale(k, k)
    val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        this.alpha = alpha
        style = Paint.Style.FILL
    }
    val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        this.alpha = alpha
        style = Paint.Style.STROKE
        strokeWidth = 12f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    cv.drawPath(brandIconFillPath, fp)
    cv.drawPath(brandIconStrokePath, sp)
    cv.restoreToCount(save)
}

// 品牌签名(图标 + 最多两行文本 + 日期) → Android Canvas: 横屏覆盖 / 导出共用
// 日期只到天(时分秒不再显示), 且放在签名底板内部, 不再是没有背景的悬浮小字
fun currentStamp(): String =
    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
        .format(java.util.Date())

fun drawSignatureNative(
    cv: android.graphics.Canvas,
    s: WatermarkSettings,
    icon: android.graphics.Bitmap?,
    x0: Float, y0: Float, x1: Float, y1: Float,
    scale: Float = 1f,
    timestamp: String? = null,
    stripeBandPx: Float = 6f * 2.625f * scale,
    stripePhase: Float = 0f,
) {
    val lines = s.sigText.ifEmpty { i18n("Century Craftsmanship\n世纪工艺") }
        .replace("\r", "").split("\n").filter { it.isNotEmpty() }.take(2)
    if (lines.isEmpty()) return
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        alpha = 242
        textSize = (s.sigSize.coerceIn(8, 48) * scale).toFloat()
        typeface = Typeface.DEFAULT
        textAlign = Paint.Align.LEFT
    }
    val fm = p.fontMetrics
    val lineH = (fm.descent - fm.ascent) * 1.15f
    var maxW = 0f
    for (ln in lines) maxW = maxOf(maxW, p.measureText(ln))
    val blockH = lineH * lines.size
    val iconH = blockH
    val iconW = iconH
    val gap = iconH * 0.22f
    val padX = 8f * scale
    val padY = 4f * scale
    // 日期(只到天)放进签名底板: 底板高度多留一行, 不再画在底板外面的悬浮小字
    val tsSize = if (s.sigDate && !timestamp.isNullOrBlank())
        (s.sigSize * 0.62f * scale).coerceAtLeast(7f) else 0f
    val dateH = if (tsSize > 0f) tsSize * 1.35f else 0f
    // 日期区与签名主体之间留分界条: divGap 中间画一条细分界线隔开两者
    val divGap = if (tsSize > 0f && !timestamp.isNullOrBlank()) 6f * scale else 0f
    val bw = iconW + gap + maxW + padX * 2
    val bh = blockH + padY * 2 + divGap + dateH
    val margin = 16f * scale
    var left = if (s.sigCorner == 1 || s.sigCorner == 3) x1 - margin - bw else x0 + margin
    var top = when (s.sigCorner) {
        0, 1 -> y0 + margin
        2 -> y1 - 72f * scale - bh
        else -> y1 - margin - bh
    }
    // 向屏幕中心收拢: 0% 贴角, 100% 签名中心正好在屏幕中心
    val distPct = (s.sigDistPct.coerceIn(0, 100)) / 100f
    if (distPct > 0f) {
        val cx = (x0 + x1) * 0.5f
        val cy = (y0 + y1) * 0.5f
        left += (cx - (left + bw * 0.5f)) * distPct
        top += (cy - (top + bh * 0.5f)) * distPct
    }
    // 旧项目签名底色不透明度固定 70%, 设置里只调 RGB; 叠加与子菜单一致的 45° 斜带背景
    drawSignaturePlateNative(
        cv, RectF(left, top, left + bw, top + bh), 2f * scale,
        (s.sigBg and 0x00FFFFFF) or 0xB2000000.toInt(),
        stripeBandPx, stripePhase
    )
    // 日期与签名主体分界线
    if (divGap > 0f) {
        val sepY = top + padY + blockH + divGap * 0.5f
        val sep = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            alpha = 80
            strokeWidth = 1f * scale
        }
        cv.drawLine(left + padX, sepY, left + bw - padX, sepY, sep)
    }
    val iconLeft = left + padX
    val iconTop = top + padY
    if (icon != null) {
        val ratio = icon.width.toFloat() / icon.height.coerceAtLeast(1)
        var dw = iconW
        var dh = iconH
        if (ratio >= 1f) dh = iconW / ratio else dw = iconH * ratio
        val dl = iconLeft + (iconW - dw) * 0.5f
        val dt = iconTop + (iconH - dh) * 0.5f
        val ip = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
        cv.drawBitmap(icon, null, RectF(dl, dt, dl + dw, dt + dh), ip)
    } else {
        drawBrandIconNative(cv, iconLeft, iconTop, iconH, 242)
    }
    var ty = top + padY - fm.ascent
    val tx = iconLeft + iconW + gap
    for (ln in lines) {
        cv.drawText(ln, tx, ty, p)
        ty += lineH
    }
    // 日期画在签名底板内部右下角(有背景), 只显示到天
    if (!timestamp.isNullOrBlank() && tsSize > 0f) {
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            alpha = 190
            textSize = tsSize
            typeface = Typeface.DEFAULT
            textAlign = Paint.Align.RIGHT
        }
        val maxTw = bw - padX * 2
        val tw = tp.measureText(timestamp)
        if (tw > maxTw) tp.textSize = tsSize * maxTw / tw
        val baseline = top + padY + blockH + divGap + tsSize * 1.05f
        cv.drawText(timestamp, left + bw - padX, baseline, tp)
    }
}

// 签名底板: 底色圆角矩形 + 与子菜单同款 45° 斜带(黑 70%/50% 交替, 条宽 6dp, 相位可滚动)
private fun drawSignaturePlateNative(
    cv: android.graphics.Canvas,
    rect: RectF,
    radius: Float,
    baseColor: Int,
    bandPx: Float,
    phase: Float,
) {
    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = baseColor
        style = Paint.Style.FILL
    }
    cv.drawRoundRect(rect, radius, radius, bg)
    if (bandPx <= 0f || rect.width() <= 0f || rect.height() <= 0f) return
    val save = cv.save()
    val clip = android.graphics.Path()
    clip.addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW)
    cv.clipPath(clip)
    cv.translate(rect.left, rect.top)
    val w = rect.width()
    val h = rect.height()
    val sa = kotlin.math.sin(Math.PI / 4.0).toFloat()
    val ca = kotlin.math.cos(Math.PI / 4.0).toFloat()
    val period = bandPx * 2f
    val cMax = w * sa + h * ca
    val shift = phase * period
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeWidth = bandPx
        color = 0xFF000000.toInt()
    }
    var k = -6
    var c = k * bandPx + shift
    while (c < cMax + period) {
        // 比子菜单更淡的黑色斜带(35%/15%), 保留签名自定义底色可见
        p.alpha = if ((k and 1) == 0) 90 else 38
        val pts = ArrayList<Float>(8)
        fun add(x: Float, y: Float) {
            if (x >= -0.5f && x <= w + 0.5f && y >= -0.5f && y <= h + 0.5f) {
                pts.add(x); pts.add(y)
            }
        }
        if (ca > 1e-5f) { add(0f, c / ca); add(w, (c - w * sa) / ca) }
        if (sa > 1e-5f) { add(c / sa, 0f); add((c - h * ca) / sa, h) }
        if (pts.size >= 4) {
            var best = -1f
            var ax = pts[0]; var ay = pts[1]; var bx = pts[2]; var by = pts[3]
            var i = 0
            while (i < pts.size) {
                var j = i + 2
                while (j < pts.size) {
                    val dx = pts[i] - pts[j]
                    val dy = pts[i + 1] - pts[j + 1]
                    val d = dx * dx + dy * dy
                    if (d > best) {
                        best = d
                        ax = pts[i]; ay = pts[i + 1]; bx = pts[j]; by = pts[j + 1]
                    }
                    j += 2
                }
                i += 2
            }
            cv.drawLine(ax, ay, bx, by, p)
        }
        k++
        c += bandPx
    }
    cv.restoreToCount(save)
}

/** 竖屏品牌签名底板: 与子菜单同款滚动斜带背景(底色仍用签名背景颜色). */
@Composable
fun Modifier.epSignatureBg(baseColor: Int, shape: Shape): Modifier {
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val periodNs = 900_000_000L
        var t0 = 0L
        while (true) {
            withFrameNanos { now ->
                if (t0 == 0L) t0 = now
                phase.floatValue = ((now - t0) % periodNs).toFloat() / periodNs
            }
        }
    }
    return this.clip(shape).drawBehind {
        val native = drawContext.canvas.nativeCanvas
        drawSignaturePlateNative(
            native, RectF(0f, 0f, size.width, size.height), 2.dp.toPx(),
            baseColor, 6.dp.toPx(), phase.floatValue
        )
    }
}

// 画布区域屏幕矩形来自引擎 stats: cv=x0,y0,x1,y1
@Composable
fun WatermarkOverlay(
    rect: IntArray,
    s: WatermarkSettings,
    sigIcon: android.graphics.Bitmap? = null,
    modifier: Modifier = Modifier,
) {
    if ((!s.wmOn && !s.sigOn) || rect.size < 4) return
    // 横屏/截图签名底板内显示日期(只到天, 不显示时分秒)
    val tsFmt = androidx.compose.runtime.remember {
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
    }
    val tsState = androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(tsFmt.format(java.util.Date()))
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            tsState.value = tsFmt.format(java.util.Date())
        }
    }
    // 签名底板斜带与子菜单同款滚动(900ms 一组, withFrameNanos 推进相位)
    val stripePhase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(s.sigOn) {
        if (!s.sigOn) return@LaunchedEffect
        val periodNs = 900_000_000L
        var t0 = 0L
        while (true) {
            withFrameNanos { now ->
                if (t0 == 0L) t0 = now
                stripePhase.floatValue = ((now - t0) % periodNs).toFloat() / periodNs
            }
        }
    }
    val bandPx = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.toPx() }
    Canvas(modifier.fillMaxSize()) {
        val sigPhase = stripePhase.floatValue
        val x0 = rect[0].toFloat()
        val y0 = rect[1].toFloat()
        val x1 = rect[2].toFloat()
        val y1 = rect[3].toFloat()
        if (x1 <= x0 || y1 <= y0) return@Canvas
        val native = drawContext.canvas.nativeCanvas
        clipRect(x0, y0, x1, y1) {
            if (s.wmOn) {
                val text = s.wmText.ifBlank { "Endpix" }
                val lines = text.split("\n")
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = s.wmColor
                    alpha = (s.wmAlpha.coerceIn(0, 100) * 255 / 100)
                    textSize = s.wmSize.coerceIn(12, 72).toFloat()
                    typeface = Typeface.DEFAULT_BOLD
                    textAlign = Paint.Align.CENTER
                }
                var maxW = 0f
                for (ln in lines) maxW = maxOf(maxW, p.measureText(ln))
                val lineH = p.textSize * 1.1f
                val blockH = lineH * lines.size
                val cellW = maxW + 80f
                val cellH = blockH + 70f
                val cols = maxOf(2, ((x1 - x0) / cellW).toInt())
                val rows = maxOf(2, ((y1 - y0) / cellH).toInt())
                val stepX = (x1 - x0) / cols
                val stepY = (y1 - y0) / rows
                for (row in 0 until rows) for (col in 0 until cols) {
                    val cx = x0 + stepX * (col + 0.5f)
                    val cy = y0 + stepY * (row + 0.5f)
                    val save = native.save()
                    native.rotate(-30f, cx, cy)
                    var ty = cy - blockH * 0.5f - p.fontMetrics.ascent
                    for (ln in lines) {
                        native.drawText(ln, cx, ty, p)
                        ty += lineH
                    }
                    native.restoreToCount(save)
                }
            }
            if (s.sigOn) {
                drawSignatureNative(native, s, sigIcon, x0, y0, x1, y1,
                    timestamp = tsState.value, stripeBandPx = bandPx, stripePhase = sigPhase)
            }
        }
    }
}
