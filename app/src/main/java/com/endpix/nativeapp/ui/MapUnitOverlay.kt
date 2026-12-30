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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
 *   屏幕坐标 = (地图像素 - pan) * zoom + inset; 精灵以**地块格**为基准等比缩小(最长边 ≤ 格 * 0.9),
 *   以该格生成点(地块左上 + spec.mapOffsetX/Y)为中心并夹在格内绘制 → 很小、形状完整、不出格.
 * - 单位/建筑都只占一个地面格: 每格画一个很淡的队伍色锚框; 建筑另画极淡的施工占地虚线框(可选信息).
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

    val badgeFill = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val badgeStroke = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
    }
    val density = LocalDensity.current
    val strokePx = with(density) { 1.dp.toPx() }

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

        for (it in f.items) {
            val cellLeft = (it.tx * f.tileW - panX) * zoom + inL
            val cellTop = (it.ty * f.tileH - panY) * zoom + inT
            // 视口外剔除(按格子)
            if (cellLeft + cellW < 0f || cellLeft > size.width ||
                cellTop + cellH < 0f || cellTop > size.height
            ) continue

            val teamArgb = if (it.team in 0 until RwUnitCatalog.TEAM_COUNT)
                RwUnitCatalog.teamColor(it.team) else 0xFF8B949E.toInt()
            val teamColor = Color(teamArgb)

            // 建筑施工占地(极淡虚线框, 仅提示; 单位/建筑本体仍只占一个地面格)
            val cf = it.cfoot
            if (it.isBuilding && cf != null && cf.size >= 4) {
                val fx0 = ((it.tx + cf[0]) * f.tileW - panX) * zoom + inL
                val fy0 = ((it.ty + cf[1]) * f.tileH - panY) * zoom + inT
                val fw = (cf[2] - cf[0] + 1) * cellW
                val fh = (cf[3] - cf[1] + 1) * cellH
                if (fw > 0f && fh > 0f) {
                    drawRect(
                        color = teamColor.copy(alpha = 0.16f),
                        topLeft = Offset(fx0, fy0),
                        size = Size(fw, fh),
                        style = Stroke(strokePx, pathEffect = dash)
                    )
                }
            }

            // 单格锚框: 该实体只占地面一格
            drawRect(
                color = teamColor.copy(alpha = 0.30f),
                topLeft = Offset(cellLeft, cellTop),
                size = Size(cellW, cellH),
                style = Stroke(strokePx)
            )

            // 真实实体精灵: 以**地块格**为基准等比缩小, 最长边 ≤ 格 * 0.9,
            // 完整形状显示在该格内(不裁剪/不出格), 不再按自然像素 × zoom 放大
            val maxSide = min(cellW, cellH) * 0.9f
            if (maxSide >= 1f) {
                val s = minOf(maxSide / it.bw.toFloat(), maxSide / it.bh.toFloat())
                val dw = (it.bw * s).roundToInt().coerceAtLeast(1)
                val dh = (it.bh * s).roundToInt().coerceAtLeast(1)
                // 生成点(地图 px → 屏幕)为中心, 再夹进本格, 保证不出格不遮挡
                val mx = it.tx * f.tileW + it.offX
                val my = it.ty * f.tileH + it.offY
                val cx = (mx - panX) * zoom + inL
                val cy = (my - panY) * zoom + inT
                val left = (cx - dw * 0.5f)
                    .coerceIn(cellLeft, (cellLeft + cellW - dw).coerceAtLeast(cellLeft))
                val top = (cy - dh * 0.5f)
                    .coerceIn(cellTop, (cellTop + cellH - dh).coerceAtLeast(cellTop))
                drawImage(
                    it.image,
                    dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                    dstSize = IntSize(dw, dh),
                    filterQuality = FilterQuality.Low
                )
            }

            // 队伍 id 徽标: 基于地块格的小圆(≈ 格 0.16 倍, 上限 6px), 放格子左上角不遮单位
            if (it.team in 0 until RwUnitCatalog.TEAM_COUNT) {
                val r = (min(cellW, cellH) * 0.16f).coerceIn(1.5f, 6f)
                val bx = cellLeft + r + strokePx * 0.5f
                val by = cellTop + r + strokePx * 0.5f
                drawCircle(teamColor, radius = r, center = Offset(bx, by))
                drawCircle(
                    Color.Black.copy(alpha = 0.7f),
                    radius = r,
                    center = Offset(bx, by),
                    style = Stroke((strokePx * 0.6f).coerceAtLeast(0.5f))
                )
                val fontPx = r * 1.3f
                badgeFill.textSize = fontPx
                badgeStroke.textSize = fontPx
                badgeStroke.strokeWidth = (fontPx * 0.14f).coerceAtLeast(0.6f)
                badgeFill.color = rwTeamTextColor(teamArgb).toArgb()
                badgeStroke.color = 0xE6000000.toInt()
                val fm = badgeFill.fontMetrics
                val baseY = by - (fm.ascent + fm.descent) * 0.5f
                val label = it.team.toString()
                nc.drawText(label, bx, baseY, badgeStroke)
                nc.drawText(label, bx, baseY, badgeFill)
            }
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

private class UnitOverlayFrame(
    val view: FloatArray?,             // [zoom, panX, panY, vw, vh, inL, inT]
    val items: List<UnitDrawItem>,
    val itemsSig: String,
    val tileW: Int,
    val tileH: Int,
)
