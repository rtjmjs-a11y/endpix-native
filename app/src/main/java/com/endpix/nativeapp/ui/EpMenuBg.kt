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
        .clip(shape)
        .background(Ep.Panel.copy(alpha = 0.84f))
        .drawBehind {
            val p = phase.floatValue
            val rad = Math.toRadians(45.0)
            val sa = sin(rad).toFloat()
            val ca = cos(rad).toFloat()
            val band = 6.dp.toPx()
            val period = 12.dp.toPx()
            val w = size.width
            val h = size.height
            val cMax = w * sa + h * ca
            var c = -period + p * period
            var i = 0
            // 纯灰; 60/100 交替
            val gray = Color(0xFF808080)
            while (c < cMax + period) {
                val a = if ((i and 1) == 0) 0.6f else 1f
                drawStripe(c, band, sa, ca, w, h, gray.copy(alpha = a))
                c += period
                i++
            }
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
