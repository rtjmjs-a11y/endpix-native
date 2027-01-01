package com.endpix.nativeapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 地图 Units 层「Base64 空图像单位地块」的真实实体叠层.
 *
 * pn687 起: **单位精灵 + 占用标识 + 幽灵精灵** 全部交给原生 MapRenderer 与地图地块在
 * **同一 GL 帧 / 同一套相机矩阵** 内绘制(不再走 Compose Canvas 叠层). 这样:
 * - 缩放/平移时单位图像与地图完全同步, 不会因为 Compose 刷新比原生慢 1~2 帧而「闪一下」;
 * - 铺地块触发原生重绘时, 单位也在同一帧完成, 不会出现单位短暂消失/错位;
 * - 高缩放/多单位时也省掉一层 Compose 位图绘制开销.
 *
 * Compose 这里只负责:
 * 1. 低频查询单位地块 (每 120ms / 撤销重做后立即同步查询), 变化时把精灵纹理和实例列表推给原生;
 * 2. 画幽灵拖动时的 x/y 位置标签(纯文字, 少量绘制).
 *
 * 视口变换与 MapMarqueeOverlay / MapGroundFlashOverlay 一致:
 *   屏幕坐标 = (地图像素 - pan) * zoom + inset.
 * 原生实例坐标全部使用地图世界像素(cellX/cellY/spawnX/spawnY), 因此不受视口刷新时机影响.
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
    val density = LocalDensity.current.density

    var frame by remember { mutableStateOf<UnitOverlayFrame?>(null) }
    val ghostCache = remember { HashMap<String, UnitGhostSprite>() }
    var ghostKey by remember { mutableStateOf("") }
    var ghost by remember { mutableStateOf<UnitGhostSprite?>(null) }
    // 引擎实例代数: 切后台/锁屏回来 Surface 重建后原生纹理会清空, 代数变化时整套重新上传
    var engineEpoch by remember {
        mutableStateOf(try { MapInput.unitOverlayEpoch?.invoke() ?: 0 } catch (_: Throwable) { 0 })
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(400)
            val e = try { MapInput.unitOverlayEpoch?.invoke() ?: 0 } catch (_: Throwable) { 0 }
            if (e != 0 && e != engineEpoch) engineEpoch = e
        }
    }

    // 离开/切图/切模式/换图集时清空原生叠层(Compose 提前 return 时同样会触发 onDispose)
    DisposableEffect(unitsIdx, MapHub.activeId, RwUnitHub.rev) {
        onDispose {
            MapUnitNative.reset()
            ghostCache.clear()
        }
    }

    LaunchedEffect(unitsIdx, MapHub.activeId, tileW, tileH, RwUnitHub.rev, engineEpoch) {
        MapUnitNative.reset()
        frame = null
        ghostCache.clear()
        ghostKey = ""
        ghost = null
        val cache = HashMap<String, Bitmap?>()
        var items: List<UnitDrawItem> = emptyList()
        var itemsSig = ""
        var lastView: FloatArray? = null
        var lastQueryNs = 0L
        var ghostSettleNs = 0L
        var ghostSettleUndo0 = -1
        var nativeSig = ""
        var queriedOnce = false
        // 初始先对齐当前撤销/重做计数, 避免启动首帧误判为「刚撤销」而在主线程解码精灵
        var lastUndoRev = -1
        try { MapInput.undoRev?.invoke()?.let { lastUndoRev = it } } catch (_: Throwable) { }
        while (true) {
            val now = withFrameNanos { it }
            // 撤销/重做后立即同步刷新单位列表(否则 120ms 轮询间隔里单位会残留/闪一下)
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
                    queriedOnce = true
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
                    ghostSettleUndo0 = -1
                } else if (ghostSettleNs == 0L) {
                    ghostSettleNs = now
                    ghostSettleUndo0 = undoRev
                } else if (ghostSettleUndo0 >= 0 && undoChanged && undoRev != ghostSettleUndo0) {
                    // 移动/放置已由原生落地(撤销计数变化; 如 units.tsx 非透明单位地块不会进入 items): 隐藏幽灵
                    MapHub.hideUnitGhost()
                    ghostSettleNs = 0L
                    ghostSettleUndo0 = -1
                } else if (now - ghostSettleNs > 900_000_000L) {
                    // 兜底: 图层被锁/落点无效等导致没放进地图, 超时隐藏幽灵
                    MapHub.hideUnitGhost()
                    ghostSettleNs = 0L
                    ghostSettleUndo0 = -1
                }
            } else {
                ghostSettleNs = 0L
                ghostSettleUndo0 = -1
            }
            // 幽灵精灵(与 composition 里同一套 key/缓存; 加载完成后 nativeSig 变化会重新下发)
            val gActive = MapHub.unitGhostActive
            val gDragging = MapHub.unitGhostDragging
            val gTx = MapHub.unitGhostTx
            val gTy = MapHub.unitGhostTy
            val gTid = MapHub.unitGhostTileId
            val gKeyNow = if (gActive) {
                MapHub.unitTileEntity(gTid)?.let { "$gTid|${it.first}|${it.second}|${RwUnitHub.rev}" }
            } else null
            val gSprite: UnitGhostSprite? = when {
                gKeyNow == null -> null
                gKeyNow == ghostKey -> ghost
                else -> ghostCache[gKeyNow]
            }
            val showVolume = MapHub.showUnitVolume
            val showRange = MapHub.showUnitRange
            val sig = StringBuilder(96)
            sig.append(itemsSig).append('|').append(if (gActive) '1' else '0')
                .append('|').append(if (gDragging) '1' else '0')
                .append('|').append(gTx).append(',').append(gTy)
                .append('|').append(gKeyNow ?: "")
                .append('|').append(gSprite?.spriteId ?: 0)
                .append('|').append(if (showVolume) '1' else '0')
                .append('|').append(if (showRange) '1' else '0')
                .append('|').append(tileW).append('x').append(tileH)
                .append('|').append((density * 1000f).roundToInt())
            val sigStr = sig.toString()
            if (queriedOnce && sigStr != nativeSig) {
                nativeSig = sigStr
                val (ints, floats) = buildNativeOverlay(
                    items, gActive, gDragging, gTx, gTy, gSprite,
                    tileW, tileH, showVolume, showRange, density
                )
                MapInput.unitOverlaySet?.invoke(ints, floats)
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
    // 命中缓存时在组合阶段直接取用, 新一次按住的第一帧就有精灵.
    val ghostKeyNow = if (MapHub.unitGhostActive) {
        val tid = MapHub.unitGhostTileId
        MapHub.unitTileEntity(tid)?.let { "$tid|${it.first}|${it.second}|${RwUnitHub.rev}" }
    } else null
    val ghostForDraw: UnitGhostSprite? = when {
        ghostKeyNow == null -> null
        ghostKeyNow == ghostKey -> ghost
        else -> ghostCache[ghostKeyNow]
    }
    LaunchedEffect(ghostKeyNow, engineEpoch) {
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
            val sid = MapUnitNative.spriteId("${spec.name}|${ent.second}|${RwUnitHub.rev}", bmp)
            UnitGhostSprite(
                spriteId = sid,
                bw = bmp.width.coerceAtLeast(1),
                bh = bmp.height.coerceAtLeast(1),
                team = ent.second,
                isBuilding = spec.isBuilding,
                footprint = spec.footprint,
                cfoot = spec.constructionFootprint,
                offX = spec.mapOffsetX,
                offY = spec.mapOffsetY,
                radius = unitOverlayRadius(spec),
                range = spec.attackRange,
            )
        }
        if (loaded != null) {
            if (ghostCache.size >= 24) ghostCache.clear()
            ghostCache[key] = loaded
        }
        ghostKey = key
        ghost = loaded
    }

    val labelText = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val labelBg = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val densityDp = LocalDensity.current
    val strokePx = with(densityDp) { 1.dp.toPx() }
    val labelFontPx = with(densityDp) { 10.5.sp.toPx() }
    val labelRadiusPx = with(densityDp) { 4.dp.toPx() }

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
        val nc = drawContext.canvas.nativeCanvas

        fun cellLeftOf(tx: Int): Float = (tx * f.tileW - panX) * zoom + inL
        fun cellTopOf(ty: Int): Float = (ty * f.tileH - panY) * zoom + inT

        // 幽灵拖动位置标签: 按住拖动时显示"x=.. y=.."; 默认在精灵上方, 放不下改放下方, 夹在视口内
        if (MapHub.unitGhostActive && MapHub.unitGhostDragging) {
            val gtx = MapHub.unitGhostTx
            val gty = MapHub.unitGhostTy
            val g = ghostForDraw
            val sv = MapHub.showUnitVolume
            val cellLeft = cellLeftOf(gtx)
            val cellTop = cellTopOf(gty)
            val cx = if (sv) (gtx * f.tileW + (g?.offX ?: 10f) - panX) * zoom + inL
                     else cellLeft + cellW * 0.5f
            val cy = if (sv) (gty * f.tileH + (g?.offY ?: 10f) - panY) * zoom + inT
                     else cellTop + cellH * 0.5f
            val text = "x=$gtx y=$gty"
            labelText.textSize = labelFontPx
            val tw = labelText.measureText(text)
            val fm = labelText.fontMetrics
            val padH = strokePx * 3f
            val padV = strokePx * 2f
            val boxW = tw + padH * 2f
            val boxH = (fm.descent - fm.ascent) + padV * 2f
            val spriteHalfH = if (g != null && sv) g.bh * zoom * 0.5f else cellH * 0.5f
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

/** 原生叠层精灵纹理登记: key → 自增 id, 同一纹理只上传一次(每次 reset 清空). */
private object MapUnitNative {
    private var nextId = 1
    private val keyIds = HashMap<String, Int>()

    fun reset() {
        synchronized(this) {
            keyIds.clear()
            nextId = 1
        }
        MapInput.unitOverlayReset?.invoke()
    }

    fun spriteId(key: String, bmp: Bitmap): Int = synchronized(this) {
        keyIds[key]?.let { return it }
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return 0
        val id = nextId++
        keyIds[key] = id
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)
        MapInput.unitSpritePut?.invoke(id, w, h, argb)
        id
    }
}

private fun sameView(a: FloatArray, b: FloatArray): Boolean {
    if (a.size < 7 || b.size < 7) return false
    for (i in 0 until 7) if (a[i] != b[i]) return false
    return true
}

private fun isSingleCellFootprint(rect: IntArray?): Boolean {
    if (rect == null || rect.size < 4) return true
    val l = min(rect[0], rect[2]); val r = kotlin.math.max(rect[0], rect[2])
    val t = min(rect[1], rect[3]); val b = kotlin.math.max(rect[1], rect[3])
    return r - l == 0 && b - t == 0
}

// 建筑物不显示半径圈(半径仅用于非建筑单位)
private fun unitOverlayRadius(spec: RwUnitSpec): Int =
    if (spec.isBuilding) 0 else if (spec.displayRadius > 0) spec.displayRadius else spec.radius

/** 组装原生单位叠层数据: ints 每条实例 17 个, floats 头部 1 个 dpPx + 每条实例 5 个. */
private fun buildNativeOverlay(
    items: List<UnitDrawItem>,
    ghostActive: Boolean,
    ghostStrong: Boolean,
    gtx: Int,
    gty: Int,
    ghostSprite: UnitGhostSprite?,
    tileW: Int,
    tileH: Int,
    showVolume: Boolean,
    showRange: Boolean,
    density: Float,
): Pair<IntArray, FloatArray> {
    val n = items.size + (if (ghostActive) 1 else 0)
    val ints = IntArray(n * 17)
    val floats = FloatArray(1 + n * 5)
    floats[0] = density
    var ii = 0
    var fi = 1
    fun put(
        spriteId: Int, team: Int, flags: Int,
        imgW: Int, imgH: Int,
        foot: IntArray?, cf: IntArray?,
        radius: Int, range: Int,
        cellX: Float, cellY: Float, spawnX: Float, spawnY: Float, alpha: Float,
    ) {
        ints[ii++] = spriteId
        ints[ii++] = RwUnitCatalog.teamColor(team)
        ints[ii++] = flags
        ints[ii++] = tileW
        ints[ii++] = tileH
        ints[ii++] = imgW
        ints[ii++] = imgH
        if (foot != null && foot.size >= 4) {
            ints[ii++] = foot[0]; ints[ii++] = foot[1]; ints[ii++] = foot[2]; ints[ii++] = foot[3]
        } else ii += 4
        if (cf != null && cf.size >= 4) {
            ints[ii++] = cf[0]; ints[ii++] = cf[1]; ints[ii++] = cf[2]; ints[ii++] = cf[3]
        } else ii += 4
        ints[ii++] = radius
        ints[ii++] = range
        floats[fi++] = cellX
        floats[fi++] = cellY
        floats[fi++] = spawnX
        floats[fi++] = spawnY
        floats[fi++] = alpha
    }
    for (it in items) {
        var flags = 0
        if (isSingleCellFootprint(it.footprint)) flags = flags or 1
        if (showVolume) flags = flags or 4
        if (it.isBuilding) flags = flags or 8
        if (it.footprint != null && it.footprint.size >= 4) flags = flags or 32
        if (it.cfoot != null && it.cfoot.size >= 4) flags = flags or 64
        // 128 = MU_RANGE: 显示有效射程白色细圆圈(原游戏射程 <=30 不画圈, 同款阈值)
        if (showRange && it.range > 30) flags = flags or 128
        put(
            it.spriteId, it.team, flags, it.bw, it.bh, it.footprint, it.cfoot, it.radius, it.range,
            it.tx * tileW.toFloat(), it.ty * tileH.toFloat(),
            it.tx * tileW + it.offX, it.ty * tileH + it.offY, 1f
        )
    }
    if (ghostActive) {
        val g = ghostSprite
        val gf = g?.footprint
        val gc = g?.cfoot
        var flags = 2 // ghost
        if (isSingleCellFootprint(gf)) flags = flags or 1
        if (showVolume) flags = flags or 4
        if (ghostStrong) flags = flags or 16
        if (g?.isBuilding == true) flags = flags or 8
        if (gf != null && gf.size >= 4) flags = flags or 32
        if (gc != null && gc.size >= 4) flags = flags or 64
        if (showRange && (g?.range ?: 0) > 30) flags = flags or 128
        val offX = g?.offX ?: 10f
        val offY = g?.offY ?: 10f
        put(
            g?.spriteId ?: 0, g?.team ?: -1, flags,
            g?.bw ?: 0, g?.bh ?: 0, gf, gc, g?.radius ?: 0, g?.range ?: 0,
            gtx * tileW.toFloat(), gty * tileH.toFloat(),
            gtx * tileW + offX, gty * tileH + offY,
            if (ghostStrong) 0.65f else 1f
        )
    }
    return ints to floats
}

private fun unitItemsSignature(items: List<UnitDrawItem>): String {
    if (items.isEmpty()) return ""
    val sb = StringBuilder(items.size * 24)
    for (it in items) {
        sb.append(it.tx).append(',').append(it.ty).append(',').append(it.tileId).append(',')
            .append(it.team).append(',').append(it.offX).append(',').append(it.offY).append(',')
            .append(it.spriteId).append(';')
    }
    return sb.toString()
}

/**
 * 收集 Units 层里需要叠画实体的格子(IO 线程调用为主).
 * 只取 props 含 unit/customUnit 且图集图像全透明(Base64 空图像单位地块) 的 tileId.
 */
private fun queryUnitItems(
    ctx: Context,
    unitsIdx: Int,
    cache: HashMap<String, Bitmap?>,
): List<UnitDrawItem>? {
    val ids = collectUnitTileIds()
    if (ids.isEmpty()) return emptyList()
    // 查询失败(null)返回 null: 调用方保留上一次单位列表, 不能用空表清掉叠层(否则单位闪一下)
    val find = MapInput.findTiles ?: return null
    val data = find(unitsIdx, ids) ?: return null
    if (data.isEmpty()) return null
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
        val bmp: Bitmap = if (cache.containsKey(cacheKey)) {
            cache[cacheKey]
        } else {
            val nb = try { RwUnitCatalog.sprite(ctx, spec, team) } catch (_: Throwable) { null }
            cache[cacheKey] = nb
            nb
        } ?: continue
        val spriteId = MapUnitNative.spriteId("${spec.name}|$team|${RwUnitHub.rev}", bmp)
        out.add(
            UnitDrawItem(
                tx = tx,
                ty = ty,
                tileId = id,
                name = name,
                team = team,
                spriteId = spriteId,
                bw = bmp.width.coerceAtLeast(1),
                bh = bmp.height.coerceAtLeast(1),
                offX = spec.mapOffsetX,
                offY = spec.mapOffsetY,
                isBuilding = spec.isBuilding,
                footprint = spec.footprint,
                cfoot = spec.constructionFootprint,
                radius = unitOverlayRadius(spec),
                range = spec.attackRange,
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
    val spriteId: Int,
    val bw: Int,
    val bh: Int,
    val offX: Float,
    val offY: Float,
    val isBuilding: Boolean,
    val footprint: IntArray?,
    val cfoot: IntArray?,
    val radius: Int,
    val range: Int,
)

/** 幽灵精灵(IO 线程加载一次后缓存; 拖动换格只改位置, 不重复解码/合成). */
private class UnitGhostSprite(
    val spriteId: Int,
    val bw: Int,
    val bh: Int,
    val team: Int,
    val isBuilding: Boolean,
    val footprint: IntArray?,
    val cfoot: IntArray?,
    val offX: Float,
    val offY: Float,
    val radius: Int,
    val range: Int,
)

private class UnitOverlayFrame(
    val view: FloatArray?,             // [zoom, panX, panY, vw, vh, inL, inT]
    val items: List<UnitDrawItem>,
    val itemsSig: String,
    val tileW: Int,
    val tileH: Int,
)
