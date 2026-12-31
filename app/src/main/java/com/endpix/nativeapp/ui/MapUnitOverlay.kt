package com.endpix.nativeapp.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 地图 Units 层「Base64 空图像单位地块」的真实实体叠层(纯 Canvas 显示, 不吃任何触摸).
 *
 * - 单位地块在图集里是全透明空图像, 地图上看不到实体; 这里按 TSX `unit`/`team` 属性
 *   把 APK 里的真实实体精灵(已按队伍色着色)画回对应格子, 让单位/建筑在地图里可见并正确落位.
 * - 数据来源: [MapHub.unitsLayerIndex] 找 Units 层 → 收集当前地图 props 里含 unit/customUnit 且
 *   [MapHub.isUnitEntityTile] 的 tileId → [MapInput.findTiles] 取这些 id 在 Units 层的格子坐标(IO 协程, ~120ms 一次).
 * - 精灵与 spec 都放 IO 线程加载并按 `name|team` 缓存; 只有位置/属性/视口变化时才发布新快照.
 * - 视口变换与 MapMarqueeOverlay / MapGroundFlashOverlay 一致:
 *   屏幕坐标 = (地图像素 - pan) * zoom + inset.
 * - **位置/大小与游戏一致**: 精灵中心精确落在 RW 游戏生成点(地图像素 `tx*tileW+offX, ty*tileH+offY`),
 *   不夹进所在格; 按**原图像素 × 视口缩放**绘制(与游戏画面同比例, 含完整图层/队伍色/阴影),
 *   最近邻(FilterQuality.None)保持像素锐利.
 * - 生成点另画一个极小的队伍色十字标记(带深色描边), 让「加载单位的位置」可见.
 * - 单位/建筑都只占一个地面格: 每格画一个很淡的队伍色锚框; 建筑另画极淡的施工占地虚线框.
 * - **幽灵(虚影)**: [MapHub.unitGhostActive] 为 true 时在目标格画半透明精灵(中心同样精确落在生成点)、
 *   目标格高亮框 + 淡填充、建筑施工占地虚线框、生成点标记与 `x=.. y=..` 位置标签;
 *   精灵在 IO 线程加载并按 `tileId|name|team` 缓存, 拖动换格只改位置不重复加载.
 */
@Composable
fun MapUnitOverlay(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    if (!MapHub.visible) return
    if (MapHub.draftKind != 0) return
    val unitsIdx = MapHub.unitsLayerIndex()
    if (unitsIdx < 0) return
    val showVolume = MapHub.showUnitVolume
    val tab = MapHub.activeTab()
    val tileW = (tab?.tileW ?: MapHub.tsTileW).coerceAtLeast(1)
    val tileH = (tab?.tileH ?: MapHub.tsTileH).coerceAtLeast(1)

    var frame by remember { mutableStateOf<UnitOverlayFrame?>(null) }

    LaunchedEffect(unitsIdx, MapHub.activeId, tileW, tileH, RwUnitHub.rev) {
        val cache = HashMap<String, ImageBitmap?>()
        var items: List<UnitDrawItem> = emptyList()
        var itemsSig = ""
        var lastView: FloatArray? = null
        var lastQueryNs = 0L
        var ghostSettleNs = 0L
        // 初始先对齐当前撤销/重做计数, 避免启动首帧误判为「刚撤销」而在主线程解码精灵
        var lastUndoRev = -1
        try { MapInput.undoRev?.invoke()?.let { lastUndoRev = it } } catch (_: Throwable) { }
        while (true) {
            val now = withFrameNanos { it }
            // 撤销/重做后立即同步刷新单位列表(否则 120ms 轮询间隔里单位会残留/闪一下):
            // 先读撤销/重做计数摘要, 变化时在当前帧直接查询(引擎队列里撤销请求先入队, 查询一定看到撤销后的地图)
            var undoRev = lastUndoRev
            try { MapInput.undoRev?.invoke()?.let { undoRev = it } } catch (_: Throwable) { }
            val undoChanged = lastUndoRev >= 0 && undoRev != lastUndoRev
            if (undoRev != lastUndoRev) lastUndoRev = undoRev
            // 数据低频轮询(120ms), 视口每帧跟随
            if (undoChanged || now - lastQueryNs >= 120_000_000L) {
                lastQueryNs = now
                val res = if (undoChanged) {
                    try { queryUnitItems(ctx, unitsIdx, cache) } catch (_: Throwable) { null }
                } else {
                    withContext(Dispatchers.IO) {
                        try { queryUnitItems(ctx, unitsIdx, cache) } catch (_: Throwable) { null }
                    }
                }
                if (res != null) {
                    items = res
                    itemsSig = unitItemsSignature(res)
                }
            }
            // 松手落位后幽灵保持到新单位真正进入 items(否则幽灵先消失、真实叠层稍后才出现 = 闪一下)
            if (MapHub.unitGhostActive && !MapHub.unitGhostDragging) {
                val gtx = MapHub.unitGhostTx
                val gty = MapHub.unitGhostTy
                val gid = MapHub.unitGhostTileId
                if (items.any { it.tx == gtx && it.ty == gty && it.tileId == gid }) {
                    MapHub.hideUnitGhost()
                    ghostSettleNs = 0L
                } else if (ghostSettleNs == 0L) {
                    ghostSettleNs = now
                } else if (now - ghostSettleNs > 900_000_000L) {
                    // 兜底: 图层被锁/落点无效等导致没放进地图, 超时隐藏幽灵
                    MapHub.hideUnitGhost()
                    ghostSettleNs = 0L
                }
            } else {
                ghostSettleNs = 0L
            }
            val v = try { MapInput.view?.invoke() } catch (_: Throwable) { null }
            val nv = if (v != null && v.size >= 7) v.copyOf(7) else null
            val viewChanged = if (nv == null) lastView != null
                             else (lastView == null || !sameView(nv, lastView))
            if (viewChanged || itemsSig != (frame?.itemsSig ?: "")) {
                lastView = nv
                frame = UnitOverlayFrame(nv, items, itemsSig, tileW, tileH)
            }
        }
    }

    // 幽灵精灵: 首次激活 / tileId(名称/队伍) 变化时在 IO 线程加载并缓存; 拖动换格只改位置不重复加载.
    // 命中缓存时在组合阶段直接取用, 新一次按住的第一帧就有精灵(不再先空一帧再出现).
    val ghostCache = remember { HashMap<String, UnitGhostSprite>() }
    var ghostKey by remember { mutableStateOf("") }
    var ghost by remember { mutableStateOf<UnitGhostSprite?>(null) }
    val ghostKeyNow = if (MapHub.unitGhostActive && MapHub.unitGhostDragging) {
        val tid = MapHub.unitGhostTileId
        MapHub.unitTileEntity(tid)?.let { "$tid|${it.first}|${it.second}|${RwUnitHub.rev}" }
    } else if (MapHub.unitGhostActive) {
        // 松手后保持落位确认: 仍按同一 key 取已加载精灵
        val tid = MapHub.unitGhostTileId
        MapHub.unitTileEntity(tid)?.let { "$tid|${it.first}|${it.second}|${RwUnitHub.rev}" }
    } else null
    val ghostForDraw: UnitGhostSprite? = when {
        ghostKeyNow == null -> null
        ghostKeyNow == ghostKey -> ghost
        else -> ghostCache[ghostKeyNow]
    }
    LaunchedEffect(ghostKeyNow) {
        val key = ghostKeyNow ?: return@LaunchedEffect
        ghostCache[key]?.let {
            ghostKey = key
            ghost = it
            return@LaunchedEffect
        }
        val tid = MapHub.unitGhostTileId
        val ent = MapHub.unitTileEntity(tid) ?: return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            val spec = try { RwUnitCatalog.find(ctx, ent.first) } catch (_: Throwable) { null }
                ?: return@withContext null
            val bmp = try { RwUnitCatalog.sprite(ctx, spec, ent.second) } catch (_: Throwable) { null }
                ?: return@withContext null
            UnitGhostSprite(
                image = bmp.asImageBitmap(),
                team = ent.second,
                isBuilding = spec.isBuilding,
                footprint = spec.footprint,
                cfoot = spec.constructionFootprint,
                offX = spec.mapOffsetX,
                offY = spec.mapOffsetY,
            )
        }
        if (loaded != null) {
            if (ghostCache.size >= 24) ghostCache.clear()
            ghostCache[key] = loaded
        }
        ghostKey = key
        ghost = loaded
    }

    val badgePaints = remember { RwTeamBadgePaints() }
    val labelText = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val labelBg = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val density = LocalDensity.current
    val strokePx = with(density) { 1.dp.toPx() }
    val ghostStrokePx = with(density) { 1.5.dp.toPx() }
    val labelFontPx = with(density) { 10.5.sp.toPx() }
    val labelRadiusPx = with(density) { 4.dp.toPx() }

    Canvas(modifier.fillMaxSize()) {
        val f = frame ?: return@Canvas
        val v = f.view ?: return@Canvas
        val zoom = v[0]
        if (zoom <= 0.0001f) return@Canvas
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val panX = v[1]
        val panY = v[2]
        val inL = v[5]
        val inT = v[6]
        val cellW = f.tileW * zoom
        val cellH = f.tileH * zoom
        if (cellW <= 0f || cellH <= 0f) return@Canvas
        val dash = PathEffect.dashPathEffect(
            floatArrayOf(strokePx * 4f, strokePx * 4f), 0f
        )
        val nc = drawContext.canvas.nativeCanvas

        // 格子左上角(屏幕坐标)
        fun cellLeftOf(tx: Int): Float = (tx * f.tileW - panX) * zoom + inL
        fun cellTopOf(ty: Int): Float = (ty * f.tileH - panY) * zoom + inT
        // RW 游戏生成点(地图 px = tx*tileW + offX) → 屏幕坐标
        fun spawnXOf(tx: Int, offX: Float): Float = (tx * f.tileW + offX - panX) * zoom + inL
        fun spawnYOf(ty: Int, offY: Float): Float = (ty * f.tileH + offY - panY) * zoom + inT

        // 与 RW 游戏一致: 完整实体精灵按原图像素 × 当前视口缩放绘制(1× 时 1 像素 = 1 地图像素),
        // 以游戏生成点为中心; 最近邻保持像素锐利, 阴影/全部图层已烘在 sprite 内
        fun drawSpriteAt(img: ImageBitmap, cx: Float, cy: Float, alpha: Float) {
            val bw = img.width.coerceAtLeast(1)
            val bh = img.height.coerceAtLeast(1)
            val dw = (bw * zoom).roundToInt().coerceAtLeast(1)
            val dh = (bh * zoom).roundToInt().coerceAtLeast(1)
            drawImage(
                img,
                dstOffset = IntOffset(
                    (cx - dw * 0.5f).roundToInt(),
                    (cy - dh * 0.5f).roundToInt()
                ),
                dstSize = IntSize(dw, dh),
                alpha = alpha,
                filterQuality = FilterQuality.None
            )
        }

        // 单格显示模式: 整张精灵等比缩进所在单格(最长边 <= 0.9 格), 居中; 最近邻保持像素锐利
        fun drawSpriteInCell(img: ImageBitmap, cellLeft: Float, cellTop: Float, alpha: Float) {
            val bw = img.width.coerceAtLeast(1)
            val bh = img.height.coerceAtLeast(1)
            val maxSide = min(cellW, cellH) * 0.9f
            if (maxSide < 1f) return
            val sc = minOf(maxSide / bw.toFloat(), maxSide / bh.toFloat())
            val dw = (bw * sc).roundToInt().coerceAtLeast(1)
            val dh = (bh * sc).roundToInt().coerceAtLeast(1)
            drawImage(
                img,
                dstOffset = IntOffset(
                    (cellLeft + (cellW - dw) * 0.5f).roundToInt(),
                    (cellTop + (cellH - dh) * 0.5f).roundToInt()
                ),
                dstSize = IntSize(dw, dh),
                alpha = alpha,
                filterQuality = FilterQuality.None
            )
        }

        // 精确生成点上的极小队伍色十字(带深色描边)
        fun drawSpawnMark(cx: Float, cy: Float, color: Color) {
            val half = (strokePx * 2.5f).coerceIn(2f, 4f)
            val darkW = (strokePx * 2f).coerceAtLeast(2f)
            val lightW = strokePx.coerceAtLeast(1f)
            drawLine(
                Color.Black.copy(alpha = 0.8f), Offset(cx - half, cy), Offset(cx + half, cy),
                strokeWidth = darkW, cap = StrokeCap.Round
            )
            drawLine(
                Color.Black.copy(alpha = 0.8f), Offset(cx, cy - half), Offset(cx, cy + half),
                strokeWidth = darkW, cap = StrokeCap.Round
            )
            drawLine(
                color, Offset(cx - half, cy), Offset(cx + half, cy),
                strokeWidth = lightW, cap = StrokeCap.Round
            )
            drawLine(
                color, Offset(cx, cy - half), Offset(cx, cy + half),
                strokeWidth = lightW, cap = StrokeCap.Round
            )
        }

        // 完整单位体积/占地(footprint/建筑 constructionFootprint): 显示全部覆盖格与格线
        fun drawFootprintCells(tx: Int, ty: Int, rect: IntArray?, color: Color,
                               fillA: Float, lineA: Float, strokeW: Float) {
            if (rect == null || rect.size < 4) return
            val l = min(rect[0], rect[2]); val r = max(rect[0], rect[2])
            val t = min(rect[1], rect[3]); val b = max(rect[1], rect[3])
            if (l == 0 && t == 0 && r == 0 && b == 0) return   // 默认单格: 由单格锚框表示
            val x0 = (tx + l) * f.tileW
            val y0 = (ty + t) * f.tileH
            val cols = r - l + 1
            val rows = b - t + 1
            if (cols <= 0 || rows <= 0) return
            // 每格淡填充
            for (yy in 0 until rows) for (xx in 0 until cols) {
                drawRect(
                    color = color.copy(alpha = fillA),
                    topLeft = Offset(cellLeftOf(tx + l + xx), cellTopOf(ty + t + yy)),
                    size = Size(cellW, cellH)
                )
            }
            // 内部格线(显示完整体积由多少格组成)
            for (xx in 0..cols) {
                val sx = (x0 + xx * f.tileW - panX) * zoom + inL
                drawLine(color.copy(alpha = lineA), Offset(sx, (y0 - panY) * zoom + inT),
                    Offset(sx, (y0 + rows * f.tileH - panY) * zoom + inT), strokeWidth = strokeW * 0.6f)
            }
            for (yy in 0..rows) {
                val sy = (y0 + yy * f.tileH - panY) * zoom + inT
                drawLine(color.copy(alpha = lineA), Offset((x0 - panX) * zoom + inL, sy),
                    Offset((x0 + cols * f.tileW - panX) * zoom + inL, sy), strokeWidth = strokeW * 0.6f)
            }
            // 外框: 黑底描边 + 队伍色亮外框, 明确圈出单位完整占地范围
            val ox0 = (x0 - panX) * zoom + inL
            val oy0 = (y0 - panY) * zoom + inT
            val ow = cols * cellW
            val oh = rows * cellH
            val darkW = (strokeW * 2.2f).coerceAtMost(min(ow, oh) * 0.3f).coerceAtLeast(strokeW)
            drawRect(
                color = Color.Black.copy(alpha = 0.78f),
                topLeft = Offset(ox0 - darkW * 0.5f, oy0 - darkW * 0.5f),
                size = Size(ow + darkW, oh + darkW),
                style = Stroke(darkW)
            )
            drawRect(
                color = color.copy(alpha = (lineA * 2.0f).coerceAtMost(0.98f)),
                topLeft = Offset(ox0, oy0),
                size = Size(ow, oh),
                style = Stroke(strokeW * 1.15f)
            )
        }

        // 单位地面占用格填充(在精灵下方): 淡底标识该格被占用
        fun drawOccupancyFill(cellLeft: Float, cellTop: Float, color: Color, strong: Boolean) {
            drawRect(
                color = Color.Black.copy(alpha = if (strong) 0.20f else 0.15f),
                topLeft = Offset(cellLeft, cellTop),
                size = Size(cellW, cellH)
            )
            drawRect(
                color = color.copy(alpha = if (strong) 0.24f else 0.18f),
                topLeft = Offset(cellLeft, cellTop),
                size = Size(cellW, cellH)
            )
        }

        // 单位地面占用格边框(画在精灵之后/最上层): 黑底双描边 + 亮队伍色格框 + 四角角标,
        // 即使整张单位图像盖住格子也能清楚看到「这只单位只占这一格」的边界
        fun drawOccupancyBorder(cellLeft: Float, cellTop: Float, color: Color, strong: Boolean) {
            val base = min(cellW, cellH)
            // 注意: 低缩放下格宽很小, 上限必须先保底再夹取, 避免 min>max 抛 IllegalArgumentException
            val cap = (base * 0.14f).coerceAtLeast(1.2f)
            val brightW = (if (strong) ghostStrokePx else strokePx)
                .coerceAtMost(cap).coerceAtLeast(kotlin.math.min(1.6f, cap))
            val darkW = (brightW * 2.2f).coerceAtMost(base * 0.32f).coerceAtLeast(brightW * 1.5f)
            val e = darkW * 0.5f
            drawRect(
                color = Color.Black.copy(alpha = 0.85f),
                topLeft = Offset(cellLeft - e, cellTop - e),
                size = Size(cellW + darkW, cellH + darkW),
                style = Stroke(darkW)
            )
            drawRect(
                color = color.copy(alpha = if (strong) 0.99f else 0.96f),
                topLeft = Offset(cellLeft, cellTop),
                size = Size(cellW, cellH),
                style = Stroke(brightW)
            )
            // 四角短角标(内缩到格内, 增强占用格边界感)
            val inset = brightW * 0.5f
            val l = cellLeft + inset
            val t = cellTop + inset
            val r = cellLeft + cellW - inset
            val b = cellTop + cellH - inset
            val arm = (base * 0.30f).coerceIn(2.5f, 10f)
            val tickW = (brightW * 1.3f).coerceAtLeast(2f)
            // 黑色底衬角标, 避免与地形颜色混在一起
            val tickDark = (tickW * 1.9f).coerceAtLeast(2.5f)
            val ink = Color.Black.copy(alpha = 0.78f)
            for (pass in 0..1) {
                val col = if (pass == 0) ink else color
                val w = if (pass == 0) tickDark else tickW
                drawLine(col, Offset(l, t), Offset(l + arm, t), strokeWidth = w, cap = StrokeCap.Square)
                drawLine(col, Offset(l, t), Offset(l, t + arm), strokeWidth = w, cap = StrokeCap.Square)
                drawLine(col, Offset(r, t), Offset(r - arm, t), strokeWidth = w, cap = StrokeCap.Square)
                drawLine(col, Offset(r, t), Offset(r, t + arm), strokeWidth = w, cap = StrokeCap.Square)
                drawLine(col, Offset(l, b), Offset(l + arm, b), strokeWidth = w, cap = StrokeCap.Square)
                drawLine(col, Offset(l, b), Offset(l, b - arm), strokeWidth = w, cap = StrokeCap.Square)
                drawLine(col, Offset(r, b), Offset(r - arm, b), strokeWidth = w, cap = StrokeCap.Square)
                drawLine(col, Offset(r, b), Offset(r, b - arm), strokeWidth = w, cap = StrokeCap.Square)
            }
        }

        // 单格单位(占地 1×1): 精简标识只在最上层画一个队伍色边框 + 右下角同色直角三角形
        fun isSingleCellFootprint(rect: IntArray?): Boolean {
            if (rect == null || rect.size < 4) return true
            val l = min(rect[0], rect[2]); val r = max(rect[0], rect[2])
            val t = min(rect[1], rect[3]); val b = max(rect[1], rect[3])
            return r - l == 0 && b - t == 0
        }

        fun drawSingleCellMarker(cellLeft: Float, cellTop: Float, color: Color, strong: Boolean) {
            val base = min(cellW, cellH)
            val cap = (base * 0.12f).coerceAtLeast(1.2f)
            val w = (if (strong) ghostStrokePx else strokePx * 1.15f)
                .coerceAtMost(cap).coerceAtLeast(kotlin.math.min(1.6f, cap))
            // 黑色细描边打底保证浅色地形上也看得见, 主体是一个队伍色框
            val darkW = (w + strokePx * 1.4f).coerceAtMost(base * 0.3f).coerceAtLeast(w)
            drawRect(
                color = Color.Black.copy(alpha = if (strong) 0.72f else 0.62f),
                topLeft = Offset(cellLeft, cellTop),
                size = Size(cellW, cellH),
                style = Stroke(darkW)
            )
            drawRect(
                color = color.copy(alpha = if (strong) 0.99f else 0.95f),
                topLeft = Offset(cellLeft, cellTop),
                size = Size(cellW, cellH),
                style = Stroke(w)
            )
            // 右下角直角三角形(直角贴格子右下角, 队伍色, 靠右下显示; 随格子缩放)
            val arm = (base * 0.34f).coerceAtLeast(2.5f)
            val x1 = cellLeft + cellW
            val y1 = cellTop + cellH
            val tri = Path().apply {
                moveTo(x1, y1 - arm)
                lineTo(x1 - arm, y1)
                lineTo(x1, y1)
                close()
            }
            drawPath(tri, color.copy(alpha = if (strong) 0.99f else 0.95f))
            drawPath(
                tri,
                Color.Black.copy(alpha = 0.55f),
                style = Stroke((w * 0.7f).coerceAtLeast(1f))
            )
        }

        // 建筑施工占地(虚线框, 与 footprint 不同时额外提示)
        fun drawFootprintDashed(tx: Int, ty: Int, cf: IntArray?, color: Color, strong: Boolean) {
            if (cf == null || cf.size < 4) return
            val fx0 = ((tx + cf[0]) * f.tileW - panX) * zoom + inL
            val fy0 = ((ty + cf[1]) * f.tileH - panY) * zoom + inT
            val fw = (cf[2] - cf[0] + 1) * cellW
            val fh = (cf[3] - cf[1] + 1) * cellH
            if (fw <= 0f || fh <= 0f) return
            drawRect(
                color = color.copy(alpha = if (strong) 0.42f else 0.22f),
                topLeft = Offset(fx0, fy0),
                size = Size(fw, fh),
                style = Stroke(strokePx, pathEffect = dash)
            )
        }

        // 完整单位图像体积外框: 包住按游戏比例绘制的整张精灵(含阴影/全部图层)
        fun drawSpriteVolumeBox(cx: Float, cy: Float, img: ImageBitmap, color: Color, strong: Boolean) {
            val dw = (img.width.coerceAtLeast(1) * zoom)
            val dh = (img.height.coerceAtLeast(1) * zoom)
            val left = cx - dw * 0.5f
            val top = cy - dh * 0.5f
            drawRect(
                color = color.copy(alpha = if (strong) 0.55f else 0.38f),
                topLeft = Offset(left, top),
                size = Size(dw, dh),
                style = Stroke(strokePx * 1.2f)
            )
        }

        for (it in f.items) {
            val cellLeft = cellLeftOf(it.tx)
            val cellTop = cellTopOf(it.ty)
            // 视口外剔除(真实尺寸精灵可能大幅超出单格, 按精灵大小留余量)
            val slack = max(cellW, cellH) + max(it.bw, it.bh) * zoom * 0.6f + 4f
            if (cellLeft + cellW + slack < 0f || cellLeft - slack > size.width ||
                cellTop + cellH + slack < 0f || cellTop - slack > size.height
            ) continue

            val teamArgb = RwUnitCatalog.teamColor(it.team)
            val teamColor = Color(teamArgb)
            val singleCell = isSingleCellFootprint(it.footprint)

            if (!singleCell) {
                if (showVolume) {
                    // 完整单位体积: ①地面完整占地格(footprint) ②建筑额外施工占地虚线
                    drawFootprintCells(it.tx, it.ty, it.footprint, teamColor, 0.18f, 0.50f, strokePx * 1.4f)
                    if (it.isBuilding || it.cfoot != null) {
                        drawFootprintDashed(it.tx, it.ty, it.cfoot, teamColor, false)
                    }
                }
                // 多格单位占用格: 先在精灵下方铺淡底, 精灵画完后在最上层再描占用边界
                drawOccupancyFill(cellLeft, cellTop, teamColor, false)
            }

            if (showVolume) {
                // 真实实体精灵: 中心**精确**落在 RW 游戏生成点(不再夹进所在格 → 与游戏地图位置一致)
                val cx = spawnXOf(it.tx, it.offX)
                val cy = spawnYOf(it.ty, it.offY)
                if (!singleCell) {
                    // ④完整单位图像体积外框(整张精灵尺寸)
                    drawSpriteVolumeBox(cx, cy, it.image, teamColor, false)
                    drawSpawnMark(cx, cy, teamColor)
                }
                drawSpriteAt(it.image, cx, cy, 1f)
            } else {
                // 单格显示: 单位缩进所在单格, 代表该单位占用这一格
                drawSpriteInCell(it.image, cellLeft, cellTop, 1f)
            }
            if (singleCell) {
                // 单格单位精简标识: 一个框 + 右下角直角三角形显示队伍颜色
                drawSingleCellMarker(cellLeft, cellTop, teamColor, false)
            } else {
                // 多格单位占用格高对比边框/角标画在单位精灵之上
                drawOccupancyBorder(cellLeft, cellTop, teamColor, false)
                // 队伍 id 徽标(含 -1/-2): 基于地块格的小圆/胶囊(≈ 格 0.16 倍, 上限 6px), 放格子左上角不遮单位
                if (RwUnitCatalog.isValidTeam(it.team)) {
                    val r = (min(cellW, cellH) * 0.16f).coerceIn(1.5f, 6f)
                    drawTeamBadge(
                        nc,
                        cellLeft + r + strokePx * 0.5f,
                        cellTop + r + strokePx * 0.5f,
                        r,
                        it.team,
                        badgePaints
                    )
                }
            }
        }

        // ---------------- 幽灵(虚影): 手指按住/拖动时显示目标格 + 精确生成点 + 位置标签 ----------------
        if (MapHub.unitGhostActive) {
            val gtx = MapHub.unitGhostTx
            val gty = MapHub.unitGhostTy
            val g = ghostForDraw
            // 按住拖动=半透明幽灵+高亮+位置标签; 松手落位确认中=按普通单位样式画(无缝接替真实叠层)
            val strong = MapHub.unitGhostDragging
            val ghostAlpha = if (strong) 0.65f else 1f
            val teamArgb = RwUnitCatalog.teamColor(g?.team ?: -1)
            val teamColor = Color(teamArgb)
            val cellLeft = cellLeftOf(gtx)
            val cellTop = cellTopOf(gty)
            val singleGhost = isSingleCellFootprint(g?.footprint)

            if (!singleGhost) {
                if (showVolume && g != null) {
                    drawFootprintCells(gtx, gty, g.footprint, teamColor,
                        if (strong) 0.20f else 0.18f, if (strong) 0.60f else 0.50f,
                        if (strong) ghostStrokePx * 1.15f else strokePx * 1.4f)
                    if (g.isBuilding || g.cfoot != null) {
                        drawFootprintDashed(gtx, gty, g.cfoot, teamColor, strong)
                    }
                }
                // 多格目标格: 先铺淡底, 精灵画完后在最上层描高对比占用边框
                drawOccupancyFill(cellLeft, cellTop, teamColor, strong)
            }

            val cx = if (showVolume) spawnXOf(gtx, g?.offX ?: 10f) else cellLeft + cellW * 0.5f
            val cy = if (showVolume) spawnYOf(gty, g?.offY ?: 10f) else cellTop + cellH * 0.5f
            if (g != null) {
                if (showVolume) {
                    if (!singleGhost) drawSpriteVolumeBox(cx, cy, g.image, teamColor, strong)
                    if (!singleGhost && strong) drawSpawnMark(cx, cy, teamColor)
                    drawSpriteAt(g.image, cx, cy, ghostAlpha)
                } else {
                    drawSpriteInCell(g.image, cellLeft, cellTop, ghostAlpha)
                }
            } else if (showVolume) {
                if (!singleGhost || strong) drawSpawnMark(cx, cy, teamColor)
            }
            if (singleGhost) {
                drawSingleCellMarker(cellLeft, cellTop, teamColor, strong)
            } else {
                drawOccupancyBorder(cellLeft, cellTop, teamColor, strong)
            }

            // 位置标签(纯 Canvas): 仅按住拖动时显示; 默认在幽灵精灵上方, 放不下改放下方, 并夹在视口内不裁切
            if (!strong) {
                return@Canvas
            }
            val text = "x=$gtx y=$gty"
            labelText.textSize = labelFontPx
            val tw = labelText.measureText(text)
            val fm = labelText.fontMetrics
            val padH = strokePx * 3f
            val padV = strokePx * 2f
            val boxW = tw + padH * 2f
            val boxH = (fm.descent - fm.ascent) + padV * 2f
            val spriteHalfH = if (g != null && showVolume) g.image.height * zoom * 0.5f else cellH * 0.5f
            var bx = cx - boxW * 0.5f
            var by = cy - spriteHalfH - boxH - strokePx * 2f
            if (by < 0f) by = cy + spriteHalfH + strokePx * 2f
            bx = bx.coerceIn(0f, (size.width - boxW).coerceAtLeast(0f))
            by = by.coerceIn(0f, (size.height - boxH).coerceAtLeast(0f))
            labelBg.color = 0xE6101418.toInt()
            nc.drawRoundRect(
                android.graphics.RectF(bx, by, bx + boxW, by + boxH),
                labelRadiusPx, labelRadiusPx, labelBg
            )
            labelText.color = 0xFFFFFFFF.toInt()
            nc.drawText(text, bx + padH, by + padV - fm.ascent, labelText)
        }
    }
}

private fun sameView(a: FloatArray, b: FloatArray): Boolean {
    if (a.size < 7 || b.size < 7) return false
    for (i in 0 until 7) if (a[i] != b[i]) return false
    return true
}

private fun unitItemsSignature(items: List<UnitDrawItem>): String {
    if (items.isEmpty()) return ""
    val sb = StringBuilder(items.size * 24)
    for (it in items) {
        sb.append(it.tx).append(',').append(it.ty).append(',').append(it.tileId).append(',')
            .append(it.team).append(',').append(it.offX).append(',').append(it.offY).append(',')
            .append(System.identityHashCode(it.image)).append(';')
    }
    return sb.toString()
}

/**
 * 收集 Units 层里需要叠画实体的格子(IO 线程调用).
 * 只取 props 含 unit/customUnit 且图集图像全透明(Base64 空图像单位地块) 的 tileId.
 */
private fun queryUnitItems(
    ctx: Context,
    unitsIdx: Int,
    cache: HashMap<String, ImageBitmap?>,
): List<UnitDrawItem> {
    val ids = collectUnitTileIds()
    if (ids.isEmpty()) return emptyList()
    val find = MapInput.findTiles ?: return emptyList()
    val data = find(unitsIdx, ids) ?: return emptyList()
    if (data.isEmpty()) return emptyList()
    val count = data[0]
    val out = ArrayList<UnitDrawItem>(count)
    for (i in 0 until count) {
        val b = 1 + i * 3
        if (b + 2 >= data.size) break
        val tx = data[b]
        val ty = data[b + 1]
        val id = data[b + 2]
        if (tx < 0 || ty < 0 || id <= 0) continue
        val ent = MapHub.unitTileEntity(id) ?: continue
        val name = ent.first
        val team = ent.second
        val spec = RwUnitCatalog.find(ctx, name) ?: continue
        val cacheKey = "${spec.name}|$team"
        val img: ImageBitmap = if (cache.containsKey(cacheKey)) {
            cache[cacheKey]
        } else {
            val bmp = try { RwUnitCatalog.sprite(ctx, spec, team) } catch (_: Throwable) { null }
            val ib = bmp?.asImageBitmap()
            cache[cacheKey] = ib
            ib
        } ?: continue
        out.add(
            UnitDrawItem(
                tx = tx,
                ty = ty,
                tileId = id,
                name = name,
                team = team,
                image = img,
                bw = img.width.coerceAtLeast(1),
                bh = img.height.coerceAtLeast(1),
                offX = spec.mapOffsetX,
                offY = spec.mapOffsetY,
                isBuilding = spec.isBuilding,
                footprint = spec.footprint,
                cfoot = spec.constructionFootprint,
            )
        )
    }
    return out
}

private fun collectUnitTileIds(): IntArray {
    val seen = HashSet<Int>()
    val out = ArrayList<Int>()
    for (m in listOf(MapHub.tsTileProps, MapHub.tsCustomTileProps)) {
        for ((id, props) in m) {
            if (id <= 0 || props.isEmpty()) continue
            if (!seen.add(id)) continue
            val hasUnit = props.any {
                it.name.equals("unit", true) || it.name.equals("customUnit", true)
            }
            if (!hasUnit) continue
            if (!MapHub.isUnitEntityTile(id)) continue
            out.add(id)
        }
    }
    return out.toIntArray()
}

private class UnitDrawItem(
    val tx: Int,
    val ty: Int,
    val tileId: Int,
    val name: String,
    val team: Int,
    val image: ImageBitmap,
    val bw: Int,
    val bh: Int,
    val offX: Float,
    val offY: Float,
    val isBuilding: Boolean,
    val footprint: IntArray?,
    val cfoot: IntArray?,
)

/** 幽灵精灵(IO 线程加载一次后缓存; 拖动换格只改位置, 不重复解码/合成). */
private class UnitGhostSprite(
    val image: ImageBitmap,
    val team: Int,
    val isBuilding: Boolean,
    val footprint: IntArray?,
    val cfoot: IntArray?,
    val offX: Float,
    val offY: Float,
)

private class UnitOverlayFrame(
    val view: FloatArray?,             // [zoom, panX, panY, vw, vh, inL, inT]
    val items: List<UnitDrawItem>,
    val itemsSig: String,
    val tileW: Int,
    val tileH: Int,
)
