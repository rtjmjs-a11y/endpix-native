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
    val tab = MapHub.activeTab()
    val tileW = (tab?.tileW ?: MapHub.tsTileW).coerceAtLeast(1)
    val tileH = (tab?.tileH ?: MapHub.tsTileH).coerceAtLeast(1)

    var frame by remember { mutableStateOf<UnitOverlayFrame?>(null) }

    LaunchedEffect(unitsIdx, MapHub.activeId, tileW, tileH) {
        val cache = HashMap<String, ImageBitmap?>()
        var items: List<UnitDrawItem> = emptyList()
        var itemsSig = ""
        var lastView: FloatArray? = null
        var lastQueryNs = 0L
        while (true) {
            val now = withFrameNanos { it }
            // 数据低频轮询(120ms), 视口每帧跟随
            if (now - lastQueryNs >= 120_000_000L) {
                lastQueryNs = now
                val res = withContext(Dispatchers.IO) {
                    try { queryUnitItems(ctx, unitsIdx, cache) } catch (_: Throwable) { null }
                }
                if (res != null) {
                    items = res
                    itemsSig = unitItemsSignature(res)
                }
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

    // 幽灵精灵: 首次激活 / tileId(名称/队伍) 变化时在 IO 线程加载并缓存; 拖动换格只改位置不重复加载
    var ghost by remember { mutableStateOf<UnitGhostSprite?>(null) }
    val ghostCache = remember { HashMap<String, UnitGhostSprite>() }
    LaunchedEffect(MapHub.unitGhostActive, MapHub.unitGhostTileId, RwUnitHub.rev) {
        if (!MapHub.unitGhostActive) {
            ghost = null
            return@LaunchedEffect
        }
        val tid = MapHub.unitGhostTileId
        val ent = MapHub.unitTileEntity(tid)
        if (ent == null) {
            ghost = null
            return@LaunchedEffect
        }
        val key = "$tid|${ent.first}|${ent.second}"
        val hit = ghostCache[key]
        if (hit != null) {
            ghost = hit
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) {
            val spec = try { RwUnitCatalog.find(ctx, ent.first) } catch (_: Throwable) { null }
                ?: return@withContext null
            val bmp = try { RwUnitCatalog.sprite(ctx, spec, ent.second) } catch (_: Throwable) { null }
                ?: return@withContext null
            UnitGhostSprite(
                image = bmp.asImageBitmap(),
                team = ent.second,
                isBuilding = spec.isBuilding,
                cfoot = spec.constructionFootprint,
                offX = spec.mapOffsetX,
                offY = spec.mapOffsetY,
            )
        }
        if (loaded != null) {
            if (ghostCache.size >= 24) ghostCache.clear()
            ghostCache[key] = loaded
        }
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

        // 建筑施工占地(极淡虚线框, 仅提示; 单位/建筑本体仍只占一个地面格)
        fun drawFootprint(tx: Int, ty: Int, cf: IntArray?, color: Color) {
            if (cf == null || cf.size < 4) return
            val fx0 = ((tx + cf[0]) * f.tileW - panX) * zoom + inL
            val fy0 = ((ty + cf[1]) * f.tileH - panY) * zoom + inT
            val fw = (cf[2] - cf[0] + 1) * cellW
            val fh = (cf[3] - cf[1] + 1) * cellH
            if (fw <= 0f || fh <= 0f) return
            drawRect(
                color = color.copy(alpha = 0.16f),
                topLeft = Offset(fx0, fy0),
                size = Size(fw, fh),
                style = Stroke(strokePx, pathEffect = dash)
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

            if (it.isBuilding) drawFootprint(it.tx, it.ty, it.cfoot, teamColor)

            // 单格锚框: 该实体只占地面一格
            drawRect(
                color = teamColor.copy(alpha = 0.30f),
                topLeft = Offset(cellLeft, cellTop),
                size = Size(cellW, cellH),
                style = Stroke(strokePx)
            )

            // 真实实体精灵: 中心**精确**落在 RW 游戏生成点(不再夹进所在格 → 与游戏地图位置一致)
            val cx = spawnXOf(it.tx, it.offX)
            val cy = spawnYOf(it.ty, it.offY)
            drawSpawnMark(cx, cy, teamColor)
            drawSpriteAt(it.image, cx, cy, 1f)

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

        // ---------------- 幽灵(虚影): 手指按住/拖动时显示目标格 + 精确生成点 + 位置标签 ----------------
        if (MapHub.unitGhostActive) {
            val gtx = MapHub.unitGhostTx
            val gty = MapHub.unitGhostTy
            val g = ghost
            val teamArgb = RwUnitCatalog.teamColor(g?.team ?: -1)
            val teamColor = Color(teamArgb)
            val cellLeft = cellLeftOf(gtx)
            val cellTop = cellTopOf(gty)

            if (g != null && g.isBuilding) drawFootprint(gtx, gty, g.cfoot, teamColor)

            // 目标格: 淡填充 + 队伍色高亮边框
            drawRect(
                color = teamColor.copy(alpha = 0.12f),
                topLeft = Offset(cellLeft, cellTop),
                size = Size(cellW, cellH)
            )
            drawRect(
                color = teamColor.copy(alpha = 0.95f),
                topLeft = Offset(cellLeft, cellTop),
                size = Size(cellW, cellH),
                style = Stroke(ghostStrokePx)
            )

            val cx = spawnXOf(gtx, g?.offX ?: 10f)
            val cy = spawnYOf(gty, g?.offY ?: 10f)
            drawSpawnMark(cx, cy, teamColor)
            if (g != null) drawSpriteAt(g.image, cx, cy, 0.65f)

            // 位置标签(纯 Canvas): 默认在幽灵精灵上方, 放不下改放下方, 并夹在视口内不裁切
            val text = "x=$gtx y=$gty"
            labelText.textSize = labelFontPx
            val tw = labelText.measureText(text)
            val fm = labelText.fontMetrics
            val padH = strokePx * 3f
            val padV = strokePx * 2f
            val boxW = tw + padH * 2f
            val boxH = (fm.descent - fm.ascent) + padV * 2f
            val spriteHalfH = if (g != null) g.image.height * zoom * 0.5f else cellH * 0.5f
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
    val cfoot: IntArray?,
)

/** 幽灵精灵(IO 线程加载一次后缓存; 拖动换格只改位置, 不重复解码/合成). */
private class UnitGhostSprite(
    val image: ImageBitmap,
    val team: Int,
    val isBuilding: Boolean,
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
