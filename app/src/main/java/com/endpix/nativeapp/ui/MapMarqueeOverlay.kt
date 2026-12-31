/**
 * 地图编辑器「框选」工具(工具 id 10)的叠层: 选区显示(基础矩形/套索) + 「上次裁剪」粘贴幽灵预览.
 *
 * - 只在 [MapHub.tool] == 10 时渲染; 纯 Canvas, 没有 pointerInput/clickable, 永远不吃触摸.
 * - 每帧用 withFrameNanos 主动推帧(本机 rememberInfiniteTransition 不驱动帧, 与 MapShapeOverlay 同款):
 *   [MapInput.marqueeState] 输出 [has, x0, y0, x1, y1, mode];
 *   套索模式且有选区时再取 [MapInput.selPoints] 顶点;
 *   [MapInput.pasteState] 输出 [active, gx, gy](gx/gy=剪贴板左上角地块坐标, -1=尚未落指).
 *   只有快照内容真的变化时才发布新状态, 静止时不触发重组/重绘.
 * - 视口变换与 MapShapeOverlay 一致: 地块左上角屏幕坐标 = (tx*tileW - panX) * zoom + inL.
 * - 套索扫描线填充与 engine.cpp 的 mapShapeFillPolygon() 同规则(y 行中心采样/半开区间),
 *   与 ui/MapShapeOverlay.kt 的套索预览一致.
 * - 粘贴幽灵按当前图集(最近邻 / 0.72 alpha)绘制剪贴板里的非空格; 只遍历可见且在地图范围内的格子,
 *   避免大剪贴板每帧画上万次. 剪贴板来自本图独立的 [MapHub.currentClip].
 * - 单位类地块(图集空图像, 属性含 unit/team)额外按 [RwUnitCatalog] 真实单位精灵绘制到幽灵上,
 *   跟随 [MapHub.showUnitVolume] 切换整体图像/单格显示; 裁剪/复制单位地块后浮起即可看到单位图像.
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 框选选区/上次裁剪粘贴幽灵叠层(不修改地图数据, 不吃触摸).
 * 与画布选区一致: 选区/粘贴放置态独立于当前工具, 切到「移动」等工具后仍保持显示.
 */
@Composable
fun MapMarqueeOverlay(modifier: Modifier = Modifier) {
    val tab = MapHub.activeTab() ?: return
    if (tab.tileW <= 0 || tab.tileH <= 0) return
    if (tab.wTiles <= 0 || tab.hTiles <= 0) return

    // 本图剪贴板(按地图标签+草稿工作区隔离); clipRev/activeId/draftKind 变化时重组并重新读取
    val clip = remember(MapHub.clipRev, MapHub.activeId, MapHub.draftKind) { MapHub.currentClip() }
    // 地图瓦片集(幽灵预览用)
    val bmp = MapHub.tileset
    val img = remember(bmp) { bmp?.asImageBitmap() }
    val tsCols = MapHub.tsCols
    val tsRows = MapHub.tsRows
    val tsTileW = MapHub.tsTileW
    val tsTileH = MapHub.tsTileH
    val tsMargin = MapHub.tsMargin.coerceAtLeast(0)
    val tsSpacing = MapHub.tsSpacing.coerceAtLeast(0)
    val ctx = LocalContext.current
    val showUnitVolume = MapHub.showUnitVolume
    // 剪贴板里单位地块 -> 真实单位图像(空图像单位地块在幽灵里也要显示单位图像, 不能只画图集空块)
    var clipUnits by remember { mutableStateOf<Map<Int, ClipUnitDraw>>(emptyMap()) }
    LaunchedEffect(clip, RwUnitHub.rev, MapHub.activeId, MapHub.draftKind) {
        val c = clip
        if (c == null || c.layers.isEmpty()) {
            clipUnits = emptyMap()
            return@LaunchedEffect
        }
        val ents = HashMap<Int, Pair<String, Int>>()
        for (ly in c.layers) {
            for (id in ly.ids) {
                if (id > 0 && !ents.containsKey(id)) {
                    val ent = try { MapHub.unitTileEntity(id) } catch (_: Throwable) { null }
                    if (ent != null) ents[id] = ent
                }
            }
        }
        if (ents.isEmpty()) {
            clipUnits = emptyMap()
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) {
            val out = HashMap<Int, ClipUnitDraw>()
            for ((id, ent) in ents) {
                val spec = try { RwUnitCatalog.find(ctx, ent.first) } catch (_: Throwable) { null } ?: continue
                val bmp = try { RwUnitCatalog.sprite(ctx, spec, ent.second) } catch (_: Throwable) { null } ?: continue
                out[id] = ClipUnitDraw(
                    image = bmp.asImageBitmap(),
                    offX = spec.mapOffsetX,
                    offY = spec.mapOffsetY,
                )
            }
            out
        }
        clipUnits = loaded
    }

    // 复用的轮询缓冲, 避免每帧向 JNI 分配数组
    val buf6 = remember { IntArray(6) }
    val ptsBuf = remember { IntArray(4097) }
    val pbuf3 = remember { IntArray(3) }
    // 当前快照: 只有内容变化时才整体替换(默认 null = 什么都不画)
    var selFrame by remember { mutableStateOf<MarqueeFrame?>(null) }
    var pasteFrame by remember { mutableStateOf<PasteFrame?>(null) }

    LaunchedEffect(Unit) {
        var lastSel: MarqueeFrame? = null
        var lastPaste: PasteFrame? = null
        while (true) {
            withFrameNanos { }
            // ---- 选区状态: [has, x0, y0, x1, y1, mode] ----
            val mProv = MapInput.marqueeState
            val mOk = if (mProv != null) {
                try {
                    mProv(buf6)
                    true
                } catch (_: Throwable) {
                    false
                }
            } else false
            val has = mOk && buf6[0] == 1
            val mode = if (has && buf6[5] == 1) 1 else 0
            val rx0 = if (has) buf6[1] else 0
            val ry0 = if (has) buf6[2] else 0
            val rx1 = if (has) buf6[3] else 0
            val ry1 = if (has) buf6[4] else 0

            // ---- 粘贴放置态: [active, gx, gy] ----
            val pProv = MapInput.pasteState
            val pOk = if (pProv != null) {
                try {
                    pProv(pbuf3)
                    true
                } catch (_: Throwable) {
                    false
                }
            } else false
            val pasteActive = pOk && pbuf3[0] == 1
            val gx = if (pasteActive) pbuf3[1] else -1
            val gy = if (pasteActive) pbuf3[2] else -1

            // 有选区或粘贴放置态才需要视口; 都没有时不再调原生, 避免空转
            val v: FloatArray? = if (has || pasteActive) {
                try {
                    MapInput.view?.invoke()
                } catch (_: Throwable) {
                    null
                }
            } else null
            val viewOk = v != null && v.size >= 7

            // ---- 套索顶点: 仅套索模式且有选区时取(最多 2048 个点) ----
            var ptsLen = 0
            if (has && mode == 1) {
                val n = try {
                    MapInput.selPoints?.invoke(ptsBuf) ?: 0
                } catch (_: Throwable) {
                    0
                }
                val pairs = n.coerceIn(0, 2048)
                ptsLen = pairs * 2
            }

            // ---- 选区快照: 仅在内容变化时替换(比较在分配之前做, 避免每帧 copyOfRange) ----
            val ax0 = minOf(rx0, rx1)
            val ay0 = minOf(ry0, ry1)
            val ax1 = maxOf(rx0, rx1)
            val ay1 = maxOf(ry0, ry1)
            val nextSel: MarqueeFrame? = if (has && viewOk) {
                val prev = lastSel
                val same = prev != null &&
                    prev.x0 == ax0 && prev.y0 == ay0 && prev.x1 == ax1 && prev.y1 == ay1 &&
                    prev.mode == mode && sameMarqueeView(prev.view, v) &&
                    if (ptsLen == 0) prev.pts == null
                    else samePtsPrefix(prev.pts, ptsBuf, ptsLen)
                if (same) prev
                else MarqueeFrame(
                    v!!.copyOf(7), ax0, ay0, ax1, ay1, mode,
                    if (ptsLen > 0) ptsBuf.copyOfRange(1, 1 + ptsLen) else null
                )
            } else null
            if (nextSel !== lastSel) {
                lastSel = nextSel
                selFrame = nextSel
            }

            // ---- 粘贴幽灵快照 ----
            val nextPaste: PasteFrame? = if (pasteActive && viewOk) {
                val prev = lastPaste
                if (prev != null && prev.gx == gx && prev.gy == gy && sameMarqueeView(prev.view, v)) {
                    prev
                } else {
                    PasteFrame(v!!.copyOf(7), gx, gy)
                }
            } else null
            if (nextPaste !== lastPaste) {
                lastPaste = nextPaste
                pasteFrame = nextPaste
            }
        }
    }

    Canvas(modifier.fillMaxSize()) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val mapW = tab.wTiles
        val mapH = tab.hTiles
        if (mapW <= 0 || mapH <= 0) return@Canvas
        val maxTx = mapW - 1
        val maxTy = mapH - 1

        // ---------- 选区显示 ----------
        val sf = selFrame
        if (sf != null) {
            val v = sf.view
            val zoom = v[0]
            if (zoom > 0.0001f) {
                val panX = v[1]
                val panY = v[2]
                val inL = v[5]
                val inT = v[6]
                fun sx(tx: Int): Float = (tx * tab.tileW - panX) * zoom + inL
                fun sy(ty: Int): Float = (ty * tab.tileH - panY) * zoom + inT
                val cellW = tab.tileW * zoom
                val cellH = tab.tileH * zoom
                val fillColor = Ep.Accent.copy(alpha = 0.22f)
                val pts = if (sf.mode == 1) sf.pts else null
                val n = if (pts != null) pts.size / 2 else 0
                if (pts != null && n >= 1) {
                    // 套索: 顶点坐标夹到地图范围; 折线 2px Ep.Accent
                    // n>=3 闭合 + 扫描线填充; n=1/2 只画折线
                    fun px(i: Int): Int = pts[i * 2].coerceIn(0, maxTx)
                    fun py(i: Int): Int = pts[i * 2 + 1].coerceIn(0, maxTy)
                    fun cx(i: Int): Float = sx(px(i)) + cellW * 0.5f
                    fun cy(i: Int): Float = sy(py(i)) + cellH * 0.5f
                    val lineColor = Ep.Accent.copy(alpha = 0.9f)
                    for (i in 0 until n - 1) {
                        drawLine(
                            lineColor, Offset(cx(i), cy(i)), Offset(cx(i + 1), cy(i + 1)),
                            strokeWidth = 2f
                        )
                    }
                    if (n >= 3) {
                        drawLine(
                            lineColor, Offset(cx(n - 1), cy(n - 1)), Offset(cx(0), cy(0)),
                            strokeWidth = 2f
                        )
                        // 与 engine.cpp 的 mapShapeFillPolygon() 同规则:
                        // y 行中心采样 / 半开区间, 逐行排序交点后成对画跨度
                        var minY = py(0)
                        var maxY = minY
                        for (i in 1 until n) {
                            val y = py(i)
                            if (y < minY) minY = y
                            if (y > maxY) maxY = y
                        }
                        val ys = FloatArray(n)
                        for (y in minY..maxY) {
                            var cnt = 0
                            for (i in 0 until n) {
                                val j = (i + 1) % n
                                val y1 = py(i)
                                val y2 = py(j)
                                if (y1 == y2) continue
                                val lo = minOf(y1, y2)
                                val hi = maxOf(y1, y2)
                                if (y < lo || y >= hi) continue
                                val t = (y - y1).toFloat() / (y2 - y1).toFloat()
                                ys[cnt++] = px(i) + t * (px(j) - px(i))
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
                                    drawRect(fillColor, Offset(left, top), Size(sx(xb + 1) - left, cellH))
                                }
                                k += 2
                            }
                        }
                    }
                } else {
                    // 基础框选(或套索顶点已清空的退化情况): 外接矩形(沿用原实现)
                    val left = sx(sf.x0)
                    val top = sy(sf.y0)
                    val w = sx(sf.x1 + 1) - left
                    val h = sy(sf.y1 + 1) - top
                    if (w > 0f && h > 0f) {
                        drawRect(fillColor, Offset(left, top), Size(w, h))
                        drawRect(Ep.Accent, Offset(left, top), Size(w, h), style = Stroke(2f))
                    }
                }
            }
        }

        // ---------- 「上次裁剪」粘贴幽灵 ----------
        val pf = pasteFrame
        val c = clip
        if (pf != null && pf.gx >= 0 && pf.gy >= 0 && c != null &&
            c.w > 0 && c.h > 0 && c.layers.isNotEmpty()
        ) {
            val v = pf.view
            val zoom = v[0]
            if (zoom > 0.0001f) {
                val panX = v[1]
                val panY = v[2]
                val inL = v[5]
                val inT = v[6]
                fun sx(tx: Int): Float = (tx * tab.tileW - panX) * zoom + inL
                fun sy(ty: Int): Float = (ty * tab.tileH - panY) * zoom + inT
                val cellW = tab.tileW * zoom
                val cellH = tab.tileH * zoom
                val dstW = cellW.roundToInt().coerceAtLeast(1)
                val dstH = cellH.roundToInt().coerceAtLeast(1)
                val gx = pf.gx
                val gy = pf.gy

                // 剪贴板与地图范围求交(越界部分不画)
                val clipX0 = gx.coerceIn(0, mapW)
                val clipX1 = (gx + c.w).coerceIn(0, mapW)
                val clipY0 = gy.coerceIn(0, mapH)
                val clipY1 = (gy + c.h).coerceIn(0, mapH)
                if (clipX1 > clipX0 && clipY1 > clipY0) {
                    val gl = sx(clipX0)
                    val gt = sy(clipY0)
                    val gw = sx(clipX1) - gl
                    val gh = sy(clipY1) - gt
                    // 半透明底: 让整个剪贴板落点范围一目了然
                    drawRect(Ep.Accent.copy(alpha = 0.12f), Offset(gl, gt), Size(gw, gh))

                    // 由屏幕视口反解可见地块范围, 只遍历可见且在地图/剪贴板内的格子
                    val visTx0 = floor((panX + (0f - inL) / zoom).toDouble() / tab.tileW).toInt() - 1
                    val visTx1 = ceil((panX + (size.width - inL) / zoom).toDouble() / tab.tileW).toInt() + 1
                    val visTy0 = floor((panY + (0f - inT) / zoom).toDouble() / tab.tileH).toInt() - 1
                    val visTy1 = ceil((panY + (size.height - inT) / zoom).toDouble() / tab.tileH).toInt() + 1
                    val xStart = maxOf(0, visTx0 - gx)
                    val xEnd = minOf(c.w - 1, visTx1 - gx, mapW - 1 - gx)
                    val yStart = maxOf(0, visTy0 - gy)
                    val yEnd = minOf(c.h - 1, visTy1 - gy, mapH - 1 - gy)

                    val im = img
                    val bm = bmp
                    // 全部层剪贴板: 按层号从小到大(底→顶)依次叠画, 与地图图层绘制顺序一致
                    val entries = if (c.layers.size > 1) c.layers.sortedBy { it.layer } else c.layers
                    for (ly in entries) {
                        val ids = ly.ids
                        if (ids.size < c.w * c.h) continue
                        for (y in yStart..yEnd) {
                            val rowOff = y * c.w
                            for (x in xStart..xEnd) {
                                val id = ids[rowOff + x]
                                if (id == 0) continue
                                val left = sx(gx + x)
                                val top = sy(gy + y)
                                var drawn = false
                                if (im != null && bm != null && tsCols > 0 && tsRows > 0 &&
                                    tsTileW > 0 && tsTileH > 0
                                ) {
                                    val zero = id - 1
                                    if (zero >= 0) {
                                        val col = zero % tsCols
                                        val row = zero / tsCols
                                        val srcX = tsMargin + col * (tsTileW + tsSpacing)
                                        val srcY = tsMargin + row * (tsTileH + tsSpacing)
                                        if (row < tsRows && srcX >= 0 && srcY >= 0 &&
                                            srcX + tsTileW <= bm.width && srcY + tsTileH <= bm.height
                                        ) {
                                            drawImage(
                                                image = im,
                                                srcOffset = IntOffset(srcX, srcY),
                                                srcSize = IntSize(tsTileW, tsTileH),
                                                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                                                dstSize = IntSize(dstW, dstH),
                                                alpha = 0.72f,
                                                filterQuality = FilterQuality.None
                                            )
                                            drawn = true
                                        }
                                    }
                                }
                                if (!drawn) {
                                    // 无图集/图集越界: 退回半透明小方框
                                    drawRect(Ep.Accent.copy(alpha = 0.35f), Offset(left, top), Size(cellW, cellH))
                                }
                                // 单位类地块: 图集是空图像, 在幽灵上叠画真实单位精灵(与地图单位叠层同比例)
                                val u = clipUnits[id]
                                if (u != null) {
                                    val uim = u.image
                                    val bw = uim.width.coerceAtLeast(1)
                                    val bh = uim.height.coerceAtLeast(1)
                                    if (showUnitVolume) {
                                        val cx = left + u.offX * zoom
                                        val cy = top + u.offY * zoom
                                        val dw = (bw * zoom).roundToInt().coerceAtLeast(1)
                                        val dh = (bh * zoom).roundToInt().coerceAtLeast(1)
                                        drawImage(
                                            image = uim,
                                            dstOffset = IntOffset(
                                                (cx - dw * 0.5f).roundToInt(),
                                                (cy - dh * 0.5f).roundToInt()
                                            ),
                                            dstSize = IntSize(dw, dh),
                                            alpha = 0.85f,
                                            filterQuality = FilterQuality.None
                                        )
                                    } else {
                                        val maxSide = minOf(cellW, cellH) * 0.9f
                                        if (maxSide >= 1f) {
                                            val sc = minOf(maxSide / bw.toFloat(), maxSide / bh.toFloat())
                                            val dw = (bw * sc).roundToInt().coerceAtLeast(1)
                                            val dh = (bh * sc).roundToInt().coerceAtLeast(1)
                                            drawImage(
                                                image = uim,
                                                dstOffset = IntOffset(
                                                    (left + (cellW - dw) * 0.5f).roundToInt(),
                                                    (top + (cellH - dh) * 0.5f).roundToInt()
                                                ),
                                                dstSize = IntSize(dw, dh),
                                                alpha = 0.85f,
                                                filterQuality = FilterQuality.None
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // 2px 外框: 落点一目了然
                    drawRect(Ep.Accent, Offset(gl, gt), Size(gw, gh), style = Stroke(2f))
                }
            }
        }
    }
}

/** 一帧选区快照(整体替换, 便于和上一帧做内容比较). */
private class MarqueeFrame(
    val view: FloatArray,                // [zoom, panX, panY, vw, vh, inL, inT]
    val x0: Int, val y0: Int, val x1: Int, val y1: Int,   // 已排序的外接框(地块坐标)
    val mode: Int,                       // 0=基础框选(矩形) 1=套索框选
    val pts: IntArray?,                  // 套索顶点(成对 x,y; 无则 null)
) {
    override fun equals(other: Any?): Boolean {
        if (other !is MarqueeFrame) return false
        if (x0 != other.x0 || y0 != other.y0 || x1 != other.x1 || y1 != other.y1) return false
        if (mode != other.mode) return false
        if (view.size != other.view.size) return false
        for (i in view.indices) if (view[i] != other.view[i]) return false
        val a = pts
        val b = other.pts
        if (a == null || b == null) return a == null && b == null
        if (a.size != b.size) return false
        for (i in a.indices) if (a[i] != b[i]) return false
        return true
    }

    override fun hashCode(): Int {
        var h = x0 * 31 + y0 * 131 + x1 * 17 + y1
        h = h * 31 + mode
        for (f in view) h = h * 31 + f.toBits()
        pts?.let { for (v in it) h = h * 31 + v }
        return h
    }
}

/** 一帧粘贴幽灵快照(gx/gy=剪贴板左上角地块坐标). */
private class PasteFrame(
    val view: FloatArray,                // [zoom, panX, panY, vw, vh, inL, inT]
    val gx: Int, val gy: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (other !is PasteFrame) return false
        if (gx != other.gx || gy != other.gy) return false
        if (view.size != other.view.size) return false
        for (i in view.indices) if (view[i] != other.view[i]) return false
        return true
    }

    override fun hashCode(): Int {
        var h = gx * 31 + gy
        for (f in view) h = h * 31 + f.toBits()
        return h
    }
}

/** 只比较前 7 个视口分量(原生每次返回新数组, 不能用引用相等). */
private fun sameMarqueeView(a: FloatArray?, b: FloatArray?): Boolean {
    if (a == null || b == null) return a == null && b == null
    if (a.size < 7 || b.size < 7) return false
    for (i in 0 until 7) if (a[i] != b[i]) return false
    return true
}

/** 比较已保存的顶点数组与轮询缓冲 ptsBuf[1..] 的前 len 个分量(避免每帧 copyOfRange). */
private fun samePtsPrefix(a: IntArray?, buf: IntArray, len: Int): Boolean {
    if (a == null || a.size != len) return false
    for (i in 0 until len) if (a[i] != buf[1 + i]) return false
    return true
}

/** 剪贴板单位地块的幽灵精灵(空图像单位地块在粘贴预览中显示真实单位图像). */
private class ClipUnitDraw(
    val image: ImageBitmap,
    val offX: Float,
    val offY: Float,
)
