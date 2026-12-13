/**
 * 地图编辑器「图形」工具(工具 id 3)的拖动预览层.
 *
 * 手指按下后由原生引擎在 [MapInput.shapeState] 里维护 [active, x0, y0, x1, y1](地块坐标),
 * 松手时才真正落笔; 本层只负责把「将要画出的地块」半透明地叠在画布上, 不改任何数据.
 *
 * - 视口来自 [MapInput.view]([zoom, panX, panY, vw, vh, inL, inT], 画布像素), 与
 *   MapMinimapPanel 反解视口用的是同一套变换: canvas = (screen - in) / zoom + pan,
 *   所以地块左上角的屏幕坐标 = (tx*tileW - panX) * zoom + inL.
 * - 每帧用 withFrameNanos 主动推帧(本机 rememberInfiniteTransition 不驱动帧,
 *   与 ui/EpMenuBg.kt 同款); 只有 active/端点/视口真的变化时才发布新快照,
 *   静止时不触发重组/重绘.
 * - 纯 Canvas 绘制层: 没有 pointerInput/clickable, 永远不吃触摸; 不裁剪,
 *   地图内容在它下面, 浮层在其上.
 * - 栅格化规则(直线/矩形/椭圆)与 app/src/main/cpp/engine/engine.cpp 的
 *   mapShapeForEachCell() 一一对应, 引擎侧改了必须同步本文件.
 */
package com.endpix.nativeapp.ui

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 图形工具(工具 id 3)的拖动预览层: 半透明地画出松手后要落笔的地块.
 *
 * 只在 [MapHub.tool] == 3 时组合; 纯 Canvas, 无 pointerInput, 不吃触摸.
 * 整体规则见文件头注释.
 */
@Composable
fun MapShapeOverlay(modifier: Modifier = Modifier) {
    // 不是图形工具 → 整层不组合, 不轮询也不绘制
    if (MapHub.tool != 3) return
    // 没有活动地图 / 地块尺寸非法 → 不画
    val tab = MapHub.activeTab() ?: return
    if (tab.tileW <= 0 || tab.tileH <= 0) return
    if (tab.wTiles <= 0 || tab.hTiles <= 0) return
    val shapeType = MapHub.shapeType.coerceIn(0, 4)
    val shapeFill = MapHub.shapeFill

    // 复用的轮询缓冲, 避免每帧向 JNI 分配 IntArray
    val buf = remember { IntArray(5) }
    // 套索/多边形顶点缓冲: [0]=n, 之后成对坐标(x,y)
    val ptsBuf = remember { IntArray(4097) }
    // 当前预览快照; 只有内容变化时才整体替换(默认 false/null = 什么都不画)
    var frame by remember { mutableStateOf(ShapeFrame(false, 0, 0, 0, 0, null)) }

    LaunchedEffect(Unit) {
        var last: ShapeFrame? = null
        while (true) {
            withFrameNanos { }
            // 原生预览态: 未注入/引擎未就绪/抛异常时一律按「未拖动」处理
            val provider = MapInput.shapeState
            val st = if (provider != null) {
                try {
                    provider(buf)
                    buf
                } catch (_: Throwable) {
                    null
                }
            } else null
            val active = st != null && st[0] == 1
            // 只有拖动中才需要视口; 松手后不再调原生, 避免空转
            val v = if (active) {
                try {
                    MapInput.view?.invoke()
                } catch (_: Throwable) {
                    null
                }
            } else null
            val view = if (v != null && v.size >= 7) v else null
            // 套索/多边形: 顶点列表也逐帧取(最多 2048 个点).
            // 注意要在循环里读 MapHub.shapeType: LaunchedEffect(Unit) 只在首次组合时捕获,
            // 用外层变量会一直停在进入组合时的旧类型(选套索后拿不到顶点).
            val pts: IntArray? = if (active && MapHub.shapeType >= 3) {
                val n = try {
                    MapInput.shapePoints?.invoke(ptsBuf) ?: 0
                } catch (_: Throwable) {
                    0
                }
                if (n >= 1) {
                    val pairs = minOf(n, 2048)
                    ptsBuf.copyOfRange(1, 1 + pairs * 2)
                } else null
            } else null

            val x0 = st?.get(1) ?: 0
            val y0 = st?.get(2) ?: 0
            val x1 = st?.get(3) ?: 0
            val y1 = st?.get(4) ?: 0

            val prev = last
            if (prev != null && prev.active == active && prev.x0 == x0 && prev.y0 == y0 &&
                prev.x1 == x1 && prev.y1 == y1 && sameView(prev.view, view) &&
                samePts(prev.pts, pts)
            ) {
                continue
            }
            val next = ShapeFrame(active, x0, y0, x1, y1, view?.copyOf(7), pts)
            last = next
            frame = next
        }
    }

    Canvas(modifier.fillMaxSize()) {
        val f = frame
        if (!f.active) return@Canvas
        val v = f.view ?: return@Canvas
        if (v.size < 7) return@Canvas
        val zoom = v[0]
        if (zoom <= 0.0001f) return@Canvas
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        if (tab.tileW <= 0 || tab.tileH <= 0) return@Canvas
        if (tab.wTiles <= 0 || tab.hTiles <= 0) return@Canvas

        val panX = v[1]
        val panY = v[2]
        val inL = v[5]
        val inT = v[6]
        val cellW = tab.tileW * zoom                   // 单格屏幕宽(px)
        val cellH = tab.tileH * zoom                   // 单格屏幕高(px)
        val maxTx = tab.wTiles - 1
        val maxTy = tab.hTiles - 1

        val fillColor = Ep.Accent.copy(alpha = 0.32f)
        val borderColor = Color.White.copy(alpha = 0.55f)
        val border = Stroke(1f)                        // 1px 细边框

        // 地块坐标 → 屏幕像素(与 MapMinimapPanel 反解视口互逆)
        fun sx(tx: Int): Float = (tx * tab.tileW - panX) * zoom + inL
        fun sy(ty: Int): Float = (ty * tab.tileH - panY) * zoom + inT

        // 单格: 半透明填充 + 1px 白边
        fun cell(tx: Int, ty: Int) {
            if (tx < 0 || ty < 0 || tx > maxTx || ty > maxTy) return
            val left = sx(tx)
            val top = sy(ty)
            drawRect(fillColor, Offset(left, top), Size(cellW, cellH))
            drawRect(borderColor, Offset(left, top), Size(cellW, cellH), style = border)
        }

        // 端点兜底: 引擎拖动时已夹到地图内, 这里再夹一次, 越界(-1 初值)也不会崩
        val ex0 = f.x0.coerceIn(0, maxTx)
        val ey0 = f.y0.coerceIn(0, maxTy)
        val ex1 = f.x1.coerceIn(0, maxTx)
        val ey1 = f.y1.coerceIn(0, maxTy)

        // ---- 栅格化规则必须与 app/src/main/cpp/engine/engine.cpp 的
        //      mapShapeForEachCell() 完全一致(直线 Bresenham 两端包含 / 矩形外接框
        //      (空心只画四边) / 椭圆同参数逐行端点或整行跨度). 引擎改了这里必须同步. ----
        when (shapeType) {
            0 -> {
                // 直线: Bresenham, 两端包含
                var x = ex0
                var y = ey0
                val dx = abs(ex1 - ex0)
                val stepX = if (ex0 < ex1) 1 else -1
                val dy = -abs(ey1 - ey0)
                val stepY = if (ey0 < ey1) 1 else -1
                var err = dx + dy
                while (true) {
                    cell(x, y)
                    if (x == ex1 && y == ey1) break
                    val e2 = 2 * err
                    if (e2 >= dy) {
                        err += dy
                        x += stepX
                    }
                    if (e2 <= dx) {
                        err += dx
                        y += stepY
                    }
                }
            }

            1 -> {
                // 矩形: 外接框; 填充 = 一整块, 空心 = 只画四边
                val lx = minOf(ex0, ex1)
                val rx = maxOf(ex0, ex1)
                val ty = minOf(ey0, ey1)
                val by = maxOf(ey0, ey1)
                if (shapeFill) {
                    // 填充: 一个大矩形代替逐格, 只画 1px 外框
                    val left = sx(lx)
                    val top = sy(ty)
                    val w = (rx - lx + 1) * cellW
                    val h = (by - ty + 1) * cellH
                    drawRect(fillColor, Offset(left, top), Size(w, h))
                    drawRect(borderColor, Offset(left, top), Size(w, h), style = border)
                } else {
                    for (x in lx..rx) {
                        cell(x, ty)
                        if (by != ty) cell(x, by)
                    }
                    for (y in ty + 1 until by) {
                        cell(lx, y)
                        if (rx != lx) cell(rx, y)
                    }
                }
            }

            3, 4 -> {
                // 套索/多边形: 折线 + (点位≥3 时)闭合边与扫描线填充预览,
                // 扫描线与 engine.cpp 的 mapShapeFillPolygon() 同规则(半开区间/行采样)
                val pts = f.pts
                val n = if (pts == null) 0 else pts.size / 2
                if (n >= 1) {
                    val lineColor = Ep.Accent.copy(alpha = 0.9f)
                    fun cx(i: Int): Float = sx(pts!![i * 2]) + cellW * 0.5f
                    fun cy(i: Int): Float = sy(pts!![i * 2 + 1]) + cellH * 0.5f
                    for (i in 0 until n - 1) {
                        drawLine(lineColor, Offset(cx(i), cy(i)), Offset(cx(i + 1), cy(i + 1)),
                            strokeWidth = 2f)
                    }
                    if (n >= 3) {
                        drawLine(lineColor, Offset(cx(n - 1), cy(n - 1)), Offset(cx(0), cy(0)),
                            strokeWidth = 2f)
                        var minY = pts!![1]
                        var maxY = pts[1]
                        for (i in 1 until n) {
                            minY = minOf(minY, pts[i * 2 + 1])
                            maxY = maxOf(maxY, pts[i * 2 + 1])
                        }
                        val ys = FloatArray(n)
                        for (y in maxOf(0, minY)..minOf(maxTy, maxY)) {
                            var cnt = 0
                            for (i in 0 until n) {
                                val j = (i + 1) % n
                                val y1 = pts[i * 2 + 1]
                                val y2 = pts[j * 2 + 1]
                                if (y1 == y2) continue
                                val lo = minOf(y1, y2)
                                val hi = maxOf(y1, y2)
                                if (y < lo || y >= hi) continue
                                val t = (y - y1).toFloat() / (y2 - y1).toFloat()
                                ys[cnt++] = pts[i * 2] + t * (pts[j * 2] - pts[i * 2])
                            }
                            if (cnt < 2) continue
                            ys.sort(0, cnt)
                            var k = 0
                            while (k + 1 < cnt) {
                                val xa = ceil(ys[k]).toInt().coerceAtLeast(0)
                                val xb = floor(ys[k + 1]).toInt().coerceAtMost(maxTx)
                                if (xa <= xb) {
                                    val left = sx(xa)
                                    val top = sy(y)
                                    drawRect(fillColor, Offset(left, top),
                                        Size(sx(xb + 1) - left, cellH))
                                }
                                k += 2
                            }
                        }
                    }
                }
            }

            2 -> {
                // 椭圆: 外接框中心/半径; 拖不满一格画单格; 空心 = 逐行两端, 填充 = 整行跨度
                val lx = minOf(ex0, ex1)
                val rx = maxOf(ex0, ex1)
                val ty = minOf(ey0, ey1)
                val by = maxOf(ey0, ey1)
                val ccx = (lx + rx) * 0.5
                val ccy = (ty + by) * 0.5
                val rx2 = (rx - lx) * 0.5 + 0.5     // 以格中心为半径, 至少半格
                val ry2 = (by - ty) * 0.5 + 0.5
                if (rx2 < 0.75 || ry2 < 0.75) {
                    cell(lx, ty)                    // 拖不满一格: 单格
                } else {
                    val centerX = ccx.roundToInt()
                    for (y in ty..by) {
                        val ny = (y - ccy) / ry2
                        val t = 1.0 - ny * ny
                        if (t < 0.0) continue
                        val half = floor(rx2 * sqrt(t) + 0.25).toInt()
                        val xa = maxOf(lx, centerX - half)
                        val xb = minOf(rx, centerX + half)
                        if (xa > xb) continue
                        if (shapeFill) {
                            // 填充: 一行一个跨度矩形, 不画逐格边线
                            val left = sx(xa)
                            val right = sx(xb + 1)
                            val top = sy(y)
                            drawRect(fillColor, Offset(left, top), Size(right - left, cellH))
                        } else {
                            cell(xa, y)
                            if (xb != xa) cell(xb, y)
                        }
                    }
                    if (shapeFill) {
                        // 整块只在外接框上描 1px 边
                        val left = sx(lx)
                        val top = sy(ty)
                        val w = (rx - lx + 1) * cellW
                        val h = (by - ty + 1) * cellH
                        drawRect(borderColor, Offset(left, top), Size(w, h), style = border)
                    }
                }
            }
        }
    }
}

/** 一帧预览快照(整体替换, 便于和上一帧做内容比较). */
private class ShapeFrame(
    val active: Boolean,
    val x0: Int,
    val y0: Int,
    val x1: Int,
    val y1: Int,
    val view: FloatArray?,   // [zoom, panX, panY, vw, vh, inL, inT]
    val pts: IntArray? = null,   // 套索/多边形顶点(成对)
)

/** 顶点数组逐元素比较(数量不同即不等). */
private fun samePts(a: IntArray?, b: IntArray?): Boolean {
    if (a == null || b == null) return a == null && b == null
    if (a.size != b.size) return false
    for (i in a.indices) {
        if (a[i] != b[i]) return false
    }
    return true
}

/** 只比较前 7 个分量; 视口数据每次都是原生新分配的数组, 不能用引用相等. */
private fun sameView(a: FloatArray?, b: FloatArray?): Boolean {
    if (a == null || b == null) return a == null && b == null
    if (a.size < 7 || b.size < 7) return false
    for (i in 0 until 7) {
        if (a[i] != b[i]) return false
    }
    return true
}
