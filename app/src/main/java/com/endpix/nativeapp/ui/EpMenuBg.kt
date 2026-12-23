package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * 子菜单统一背景: 半透明面板 + 45° 纯灰斜带(透明度 60/100 交替), 斜带持续滚动(警戒线效果).
 * 斜带画在面板底色之上、内容之下; 圆角由 clip 裁掉.
 */
@Composable
fun Modifier.epMenuBackground(shape: Shape = RoundedCornerShape(4.dp)): Modifier {
    // 用 withFrameNanos 自己推进相位(与标尺同一套, 本机验证可靠);
    // 相位只在绘制 lambda 里读取 → 每帧只重绘条纹, 不重组整棵菜单.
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
    return this
        .epSoftShadow(shape, elevation = 18.dp, strong = true)
        .epBottomGradientShadow(shape, offset = 10.dp, alpha = 0.82f)
        .clip(shape)
        .background(Ep.Panel.copy(alpha = 0.86f))
        .drawBehind {
            val p = phase.floatValue
            val rad = Math.toRadians(45.0)
            val sa = sin(rad).toFloat()
            val ca = cos(rad).toFloat()
            val band = 6.dp.toPx()
            val period = band * 2f          // 60/100 两条为一组, 位移一整组才无缝
            val w = size.width
            val h = size.height
            val cMax = w * sa + h * ca
            val shift = p * period
            // 固定的 k 序列 → 斜带位置随 shift 连续移动; 相位回卷时 k 平移 2(同奇偶),
            // 图案完全重合, 不会出现"跳一下/倒退".
            var k = -6
            var c = k * band + shift
            val black = Color(0xFF000000)
            while (c < cMax + period) {
                val a = if ((k and 1) == 0) 0.7f else 0.5f
                drawStripe(c, band, sa, ca, w, h, black.copy(alpha = a))
                k++
                c += band
            }
            // 渐变阴影层: 顶部细高光 → 中部透明 → 底部压暗, 让面板在深色背景上仍有体积
            drawRect(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color.White.copy(alpha = 0.09f),
                        0.3f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.34f),
                    )
                )
            )
        }
}

/** 画一条 45° 斜带: x*sinA + y*cosA = c, 取矩形内的最长线段. */
private fun DrawScope.drawStripe(
    c: Float, width: Float, sa: Float, ca: Float, w: Float, h: Float, color: Color,
) {
    val pts = ArrayList<Offset>(4)
    fun add(x: Float, y: Float) {
        if (x >= -0.5f && x <= w + 0.5f && y >= -0.5f && y <= h + 0.5f) pts.add(Offset(x, y))
    }
    if (ca > 1e-5f) {
        add(0f, c / ca)
        add(w, (c - w * sa) / ca)
    }
    if (sa > 1e-5f) {
        add(c / sa, 0f)
        add((c - h * ca) / sa, h)
    }
    if (pts.size < 2) return
    var best = -1f
    var p0 = pts[0]
    var p1 = pts[1]
    for (i in pts.indices) {
        for (j in i + 1 until pts.size) {
            val d = (pts[i] - pts[j]).getDistanceSquared()
            if (d > best) { best = d; p0 = pts[i]; p1 = pts[j] }
        }
    }
    drawLine(color, p0, p1, strokeWidth = width, cap = StrokeCap.Butt)
}
