package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * 时间轴专用图标编号(扁平线性, 24×24 视口, 1.9px 圆头描边)。
 * 与 [EpIcon] 同一套画法/线宽, 但时间轴按钮需要自己的语义图标(帧/层/洋葱/重排...),
 * 单独放这里, 不占用 EpIcon 的编号空间。
 */
object TlIc {
    const val PLAY = 0
    const val PAUSE = 1
    const val FRAME_ADD = 2
    const val FRAME_COPY = 3
    const val FRAME_DEL = 4
    const val ONION = 5
    const val LAYER_ADD = 6
    const val LAYER_DEL = 7
    const val PLAY_BRUSH = 8
    const val REORDER = 9
    const val SWAP = 10
    const val LOOP = 11
    const val PAGE_PREV = 12
    const val PAGE_NEXT = 13
    const val CLOSE = 14
    const val EYE_ON = 15
    const val EYE_OFF = 16
    const val LOCK = 17
    const val UNLOCK = 18
    const val SETTINGS = 19
    const val SPEED = 20
    const val LAYER = 21
    const val FRAME = 22
    // ---- m4 新增: 图层窗口翻页 / 循环快捷 / 格子大小 ----
    const val PAGE_UP = 23
    const val PAGE_DOWN = 24
    const val LOOP_IN = 25      // 起点 = 当前帧
    const val LOOP_OUT = 26     // 终点 = 当前帧
    const val LOOP_ALL = 27     // 全部帧
    const val CELL = 28         // 格子大小(2×2 网格)
    const val CURRENT = 29      // 当前帧/层定位
    const val STRIP_NEXT = 30   // 工具条右滚
}

/** 时间轴图标: 按 24×24 视口绘制, 纯色扁平(无渐变/阴影)。 */
@Composable
fun TlIcon(kind: Int, tint: Color, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / 24f
        val sw = 1.9f * k
        val st = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun o(x: Float, y: Float) = Offset(x * k, y * k)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, o(x1, y1), o(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)
        fun path(build: Path.() -> Unit, close: Boolean = false, fill: Boolean = false) {
            val p = Path()
            p.build()
            if (close) p.close()
            if (fill) {
                drawPath(p, tint)
                drawPath(p, tint, style = st)   // 描一圈让尖角变圆头, 与线性图标同质感
            } else drawPath(p, tint, style = st)
        }
        fun rect(x: Float, y: Float, w: Float, h: Float, r: Float = 1.6f) =
            drawRoundRect(tint, topLeft = o(x, y), size = Size(w * k, h * k),
                cornerRadius = CornerRadius(r * k), style = st)
        fun dot(x: Float, y: Float, r: Float) = drawCircle(tint, r * k, o(x, y))
        // 菱形图层堆(顶面 + n 条下沿)
        fun stack(top: Float, rows: Int) {
            path({
                moveTo(11f * k, top * k); lineTo(19f * k, (top + 4f) * k)
                lineTo(11f * k, (top + 8f) * k); lineTo(3f * k, (top + 4f) * k)
            }, close = true)
            for (i in 0 until rows) {
                val y = top + 7.6f + i * 4f
                path({ moveTo(3f * k, y * k); lineTo(11f * k, (y + 4f) * k); lineTo(19f * k, y * k) })
            }
        }
        fun eye() {
            path({
                moveTo(3f * k, 12f * k)
                cubicTo(6f * k, 7.2f * k, 9.4f * k, 5.2f * k, 12f * k, 5.2f * k)
                cubicTo(14.6f * k, 5.2f * k, 18f * k, 7.2f * k, 21f * k, 12f * k)
                cubicTo(18f * k, 16.8f * k, 14.6f * k, 18.8f * k, 12f * k, 18.8f * k)
                cubicTo(9.4f * k, 18.8f * k, 6f * k, 16.8f * k, 3f * k, 12f * k)
            })
        }
        when (kind) {
            TlIc.PLAY -> path({
                moveTo(8f * k, 5f * k); lineTo(19f * k, 12f * k); lineTo(8f * k, 19f * k)
            }, close = true, fill = true)

            TlIc.PAUSE -> {
                drawRoundRect(tint, topLeft = o(6.5f, 5f), size = Size(4f * k, 14f * k),
                    cornerRadius = CornerRadius(1.2f * k))
                drawRoundRect(tint, topLeft = o(13.5f, 5f), size = Size(4f * k, 14f * k),
                    cornerRadius = CornerRadius(1.2f * k))
            }

            TlIc.FRAME_ADD -> {   // 帧格 + 右上加号
                rect(3.5f, 10f, 11f, 10.5f)
                line(14.8f, 6f, 21.2f, 6f); line(18f, 2.8f, 18f, 9.2f)
            }

            TlIc.FRAME_COPY -> {  // 两张叠放帧格
                rect(4f, 4.5f, 10.5f, 12f)
                rect(9.5f, 8.5f, 10.5f, 12f)
            }

            TlIc.FRAME_DEL -> {   // 帧格 + 右上叉(危险色)
                rect(3.5f, 10f, 11f, 10.5f)
                line(15f, 3.2f, 20.8f, 9f); line(20.8f, 3.2f, 15f, 9f)
            }

            TlIc.ONION -> {       // 实心当前帧 + 虚线上一帧(洋葱皮)
                val dash = PathEffect.dashPathEffect(floatArrayOf(2.6f * k, 2.4f * k), 0f)
                drawRoundRect(tint, topLeft = o(8f, 3.5f), size = Size(12f * k, 11f * k),
                    cornerRadius = CornerRadius(1.6f * k),
                    style = Stroke(width = sw, pathEffect = dash, cap = StrokeCap.Round))
                rect(4f, 9.5f, 12f, 11f)
            }

            TlIc.LAYER_ADD -> {   // 图层堆 + 右下加号
                stack(3.5f, 1)
                line(15.5f, 19f, 21.5f, 19f); line(18.5f, 16f, 18.5f, 22f)
            }

            TlIc.LAYER_DEL -> {   // 图层堆 + 右下减号
                stack(3.5f, 1)
                line(15.5f, 19f, 21.5f, 19f)
            }

            TlIc.LAYER -> stack(4f, 2)

            TlIc.PLAY_BRUSH -> {  // 播放三角 + 斜笔
                path({
                    moveTo(4f * k, 5.5f * k); lineTo(12.5f * k, 11f * k); lineTo(4f * k, 16.5f * k)
                }, close = true, fill = true)
                line(15.5f, 18.5f, 20.8f, 6.5f)
                dot(14.4f, 20.4f, 1.3f)
            }

            TlIc.REORDER -> {     // 列表 + 上下双向箭头(拖拽重排)
                line(4f, 7f, 11f, 7f); line(4f, 12f, 11f, 12f); line(4f, 17f, 11f, 17f)
                line(17.5f, 5f, 17.5f, 19f)
                line(14.5f, 8f, 17.5f, 5f); line(20.5f, 8f, 17.5f, 5f)
                line(14.5f, 16f, 17.5f, 19f); line(20.5f, 16f, 17.5f, 19f)
            }

            TlIc.SWAP -> {        // 上下两条反向箭头(交换)
                line(4f, 8.5f, 19f, 8.5f)
                line(15.5f, 5f, 19f, 8.5f); line(15.5f, 12f, 19f, 8.5f)
                line(20f, 15.5f, 5f, 15.5f)
                line(8.5f, 12f, 5f, 15.5f); line(8.5f, 19f, 5f, 15.5f)
            }

            TlIc.LOOP -> {        // 循环箭头
                drawArc(tint, -60f, 280f, false, topLeft = o(4.5f, 4.5f),
                    size = Size(15f * k, 15f * k), style = st)
                line(17f, 3.5f, 19.5f, 8f); line(19.5f, 8f, 14.8f, 8.6f)
            }

            TlIc.PAGE_PREV -> path({
                moveTo(14.5f * k, 5.5f * k); lineTo(8f * k, 12f * k); lineTo(14.5f * k, 18.5f * k)
            })

            TlIc.PAGE_NEXT -> path({
                moveTo(9.5f * k, 5.5f * k); lineTo(16f * k, 12f * k); lineTo(9.5f * k, 18.5f * k)
            })

            TlIc.CLOSE -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }

            TlIc.EYE_ON -> {
                eye()
                drawCircle(tint, 2.3f * k, o(12f, 12f), style = Stroke(1.6f * k))
            }

            TlIc.EYE_OFF -> {
                eye()
                line(4.5f, 19.5f, 19.5f, 4.5f)
            }

            TlIc.LOCK -> {
                rect(5f, 10.5f, 14f, 9f)
                drawArc(tint, 180f, 180f, false, topLeft = o(8f, 4.5f),
                    size = Size(8f * k, 12f * k), style = st)
                dot(12f, 14f, 1f)
                line(12f, 15f, 12f, 16.8f)
            }

            TlIc.UNLOCK -> {      // 锁梁悬空, 与锁体留明显缺口
                rect(4f, 12f, 13f, 8f)
                path({
                    moveTo(11f * k, 9f * k); lineTo(11f * k, 6.4f * k)
                    cubicTo(11f * k, 4.2f * k, 12.4f * k, 3f * k, 14.1f * k, 3f * k)
                    cubicTo(16f * k, 3f * k, 17.5f * k, 4.4f * k, 17.5f * k, 6.6f * k)
                    lineTo(17.5f * k, 9f * k)
                })
                dot(10.5f, 15f, 1f)
                line(10.5f, 16f, 10.5f, 17.4f)
            }

            TlIc.SETTINGS -> {    // 齿轮
                drawCircle(tint, 3.2f * k, o(12f, 12f), style = Stroke(1.8f * k))
                dot(12f, 12f, 1.1f)
                for (i in 0 until 8) {
                    val a = i * Math.PI.toFloat() / 4f
                    line(12f + cos(a) * 6.2f, 12f + sin(a) * 6.2f,
                        12f + cos(a) * 8.6f, 12f + sin(a) * 8.6f)
                }
            }

            TlIc.SPEED -> {       // 仪表: 半圆弧 + 指针
                drawArc(tint, 180f, 180f, false, topLeft = o(4f, 6.5f),
                    size = Size(16f * k, 16f * k), style = st)
                line(12f, 14.5f, 16.2f, 9.2f)
                dot(12f, 14.5f, 1.4f)
            }

            TlIc.FRAME -> {       // 单帧格(顶部一条片头线)
                rect(4f, 6f, 16f, 12f)
                line(4f, 10.2f, 20f, 10.2f)
            }

            TlIc.PAGE_UP -> path({
                moveTo(5.5f * k, 14.5f * k); lineTo(12f * k, 8f * k); lineTo(18.5f * k, 14.5f * k)
            })

            TlIc.PAGE_DOWN -> path({
                moveTo(5.5f * k, 9.5f * k); lineTo(12f * k, 16f * k); lineTo(18.5f * k, 9.5f * k)
            })

            TlIc.LOOP_IN -> {     // 左括号 + 指向它的箭头(起点=当前帧)
                line(5f, 4.5f, 5f, 19.5f)
                line(5f, 4.5f, 9f, 4.5f); line(5f, 19.5f, 9f, 19.5f)
                line(20f, 12f, 9.5f, 12f)
                line(13f, 8.5f, 9.5f, 12f); line(13f, 15.5f, 9.5f, 12f)
            }

            TlIc.LOOP_OUT -> {    // 右括号 + 指向它的箭头(终点=当前帧)
                line(19f, 4.5f, 19f, 19.5f)
                line(19f, 4.5f, 15f, 4.5f); line(19f, 19.5f, 15f, 19.5f)
                line(4f, 12f, 14.5f, 12f)
                line(11f, 8.5f, 14.5f, 12f); line(11f, 15.5f, 14.5f, 12f)
            }

            TlIc.LOOP_ALL -> {    // 左右括号 + 中间横条(全部帧)
                line(4.5f, 4.5f, 4.5f, 19.5f)
                line(4.5f, 4.5f, 8f, 4.5f); line(4.5f, 19.5f, 8f, 19.5f)
                line(19.5f, 4.5f, 19.5f, 19.5f)
                line(19.5f, 4.5f, 16f, 4.5f); line(19.5f, 19.5f, 16f, 19.5f)
                line(8.5f, 12f, 15.5f, 12f)
            }

            TlIc.CELL -> {        // 2×2 格子(格子大小)
                rect(4f, 4f, 7f, 7f); rect(13f, 4f, 7f, 7f)
                rect(4f, 13f, 7f, 7f); rect(13f, 13f, 7f, 7f)
            }

            TlIc.CURRENT -> {     // 准星: 定位到当前帧/层
                drawCircle(tint, 6.2f * k, o(12f, 12f), style = st)
                line(12f, 2.6f, 12f, 6f); line(12f, 18f, 12f, 21.4f)
                line(2.6f, 12f, 6f, 12f); line(18f, 12f, 21.4f, 12f)
                dot(12f, 12f, 1.5f)
            }

            TlIc.STRIP_NEXT -> {  // 双箭头: 工具条右滚
                path({ moveTo(6f * k, 6f * k); lineTo(12f * k, 12f * k); lineTo(6f * k, 18f * k) })
                path({ moveTo(13f * k, 6f * k); lineTo(19f * k, 12f * k); lineTo(13f * k, 18f * k) })
            }

            else -> rect(4f, 6f, 16f, 12f)
        }
    }
}
