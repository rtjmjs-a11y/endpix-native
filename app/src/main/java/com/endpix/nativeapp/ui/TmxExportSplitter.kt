package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import java.util.zip.ZipFile

/**
 * pn695 地图 TMX 导出分流:
 *  - 原版地块集(terrain/ridges/units 等): 只写 <tileset firstgid source="xxx.tsx"/> 引用,
 *    不把原版地块图片塞进 Base64 内嵌图集; 无匹配 TSX 的原版内联块保留原版 <image> 引用;
 *  - Base64 / 外置自定义地块集(含 Units 空图像单位池): 只写带 embedded_png 的内嵌 tileset;
 *  - 注入 endpix_blocks / endpix_tileprops / endpix_custom_tileprops / endpix_upools,
 *    重开时恢复原分块(含原版内联子集块的裁剪几何)、原版本地属性、自定义属性与单位地块池.
 */
object TmxExportSplitter {
    private const val KIND_TSX = 1
    private const val KIND_INLINE_ORIGINAL = 2
    private const val KIND_EMBED_BLOCK = 3
    private const val KIND_EMBED_POOL = 4
    private const val KIND_EMBED_LEFTOVER = 5

    private data class LayerXml(
        val name: String,
        val width: Int,
        val height: Int,
        val visible: Int,
        val opacity: String,
        val gids: IntArray,
    )

    private data class TriggerObjXml(
        val layer: Int,
        val x: Int, val y: Int, val w: Int, val h: Int,
        val name: String, val type: String, val props: String,
    )

    private fun unescapeObjField(s: String): String {
        if (s.indexOf('\\') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    else -> { sb.append(c); i++ }
                }
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    private fun fmtTmxPx(v: Int, tilePx: Int): String {
        val d = v.toDouble() / 1000.0 * tilePx.toDouble()
        val s = String.format(java.util.Locale.US, "%.4f", d)
        val t = s.trimEnd('0').trimEnd('.')
        return if (t.isEmpty() || t == "-0") "0" else t
    }

    /** 解析主线程快照(layerProps + NUL + mapObjects), 返回 (各原生层的 trigger 类型表, 全部触发器对象). */
    private fun parseTriggerSnapshot(snapshot: String): Pair<List<Int>, List<TriggerObjXml>>? {
        if (snapshot.isEmpty()) return null
        val sep = snapshot.indexOf('\u0000')
        if (sep < 0) return null
        val lp = snapshot.substring(0, sep)
        val ob = snapshot.substring(sep + 1)
        val types = ArrayList<Int>()
        if (lp.isNotEmpty()) {
            for (line in lp.lineSequence()) {
                if (line.isEmpty()) continue
                val p = line.split('\t')
                if (p.size >= 4) types.add(p[1].toIntOrNull() ?: 0)
            }
        }
        val objs = ArrayList<TriggerObjXml>()
        for (line in ob.lineSequence()) {
            if (line.isBlank()) continue
            val p = line.split('\t')
            if (p.size < 9) continue
            objs.add(TriggerObjXml(
                layer = p[0].toIntOrNull() ?: -1,
                x = p[2].toIntOrNull() ?: 0,
                y = p[3].toIntOrNull() ?: 0,
                w = p[4].toIntOrNull() ?: 1000,
                h = p[5].toIntOrNull() ?: 1000,
                name = unescapeObjField(p[6]),
                type = unescapeObjField(p[7]),
                props = unescapeObjField(p[8]),
            ))
        }
        return types to objs
    }

    private fun triggerObjectgroupXml(
        layer: LayerXml, objs: List<TriggerObjXml>, tw: Int, th: Int,
    ): String {
        val sb = StringBuilder()
        sb.append(" <objectgroup name=\"").append(escAttr(layer.name))
            .append("\" visible=\"").append(layer.visible)
            .append("\" opacity=\"").append(escAttr(layer.opacity)).append("\">\n")
        for (o in objs) {
            sb.append("  <object x=\"").append(fmtTmxPx(o.x, tw))
                .append("\" y=\"").append(fmtTmxPx(o.y, th))
                .append("\" width=\"").append(fmtTmxPx(o.w, tw))
                .append("\" height=\"").append(fmtTmxPx(o.h, th))
                .append("\" name=\"").append(escAttr(o.name)).append("\"")
            if (o.type.isNotBlank()) {
                sb.append(" type=\"").append(escAttr(o.type)).append("\"")
            }
            val propLines = o.props.split('\n').filter { it.isNotBlank() }
            if (propLines.isEmpty()) {
                sb.append("/>\n")
            } else {
                sb.append(">\n   <properties>\n")
                for (line in propLines) {
                    val eq = line.indexOf('=')
                    val pn = (if (eq >= 0) line.substring(0, eq) else line).trim()
                    val pv = if (eq >= 0) line.substring(eq + 1) else ""
                    if (pn.isEmpty()) continue
                    sb.append("    <property name=\"").append(escAttr(pn))
                        .append("\" value=\"").append(escAttr(pv)).append("\"/>\n")
                }
                sb.append("   </properties>\n  </object>\n")
            }
        }
        sb.append(" </objectgroup>\n")
        return sb.toString()
    }

    private class Emitted(
        val kind: Int,
        val name: String,
        val cols: Int,        // 图集块网格列/行(原版 TSX 引用时为 TSX 自然网格)
        val rows: Int,
        val tsx: String = "",
        val tsxCols: Int = 0,
        val tsxRows: Int = 0,
        val image: String = "",
        val trans: String = "",
        val srcMargin: Int = 0,
        val srcSpacing: Int = 0,
        val oldBlock: MapTilesetBlock? = null,
        var png: ByteArray? = null,
        // 单位池映射: 旧 tileId 顺序 -> 导出局部 tile 顺序(=列表下标)
        val poolOldIds: List<Int> = emptyList(),
        // 元数据分块(不写单位池虚拟块; 其余块按原样恢复)
        val metaName: String = "",
        val metaCols: Int = 0,
        val metaRows: Int = 0,
        val metaExternal: Boolean = false,
        val metaBase64: Boolean = false,
        val metaProvenance: Boolean = false,
    ) {
        var firstgid = 1
        var blockRow = 0
        var count = 0
    }

    private fun attrs(tag: String): Map<String, String> {
        val out = HashMap<String, String>()
        Regex("([A-Za-z_:][-A-Za-z0-9_:.]*)=\"([^\"]*)\"").findAll(tag).forEach {
            out[it.groupValues[1]] = it.groupValues[2]
        }
        return out
    }

    private fun escXml(raw: String): String = raw
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun escAttr(raw: String): String = escXml(raw)
        .replace("\n", "&#10;").replace("\r", "")

    private fun decodeLayerData(attrs: Map<String, String>, body: String): IntArray? {
        if ((attrs["encoding"] ?: "") != "base64") return null
        val raw = try {
            val b64 = body.filterNot { it.isWhitespace() }
            var bin = Base64.decode(b64, Base64.DEFAULT)
            bin = when (attrs["compression"]) {
                "zlib" -> InflaterInputStream(ByteArrayInputStream(bin)).use { it.readBytes() }
                "gzip" -> java.util.zip.GZIPInputStream(ByteArrayInputStream(bin)).use { it.readBytes() }
                else -> bin
            }
            bin
        } catch (_: Throwable) { return null }
        if (raw.isEmpty() || raw.size % 4 != 0) return null
        val gids = IntArray(raw.size / 4)
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(gids)
        return gids
    }

    private fun encodeLayerData(gids: IntArray): String {
        val raw = ByteArray(gids.size * 4)
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(gids)
        val def = Deflater(Deflater.BEST_SPEED)
        val bo = ByteArrayOutputStream()
        DeflaterOutputStream(bo, def).use { it.write(raw) }
        def.end()
        return Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
    }

    /** 从旧图集按 old tileId 1-based 列表抽图(支持旧图集全局 margin/spacing), 紧密排成 outCols×outRows. */
    private fun buildPngFromTileIds(
        oldBmp: Bitmap, oldCols: Int, oldRows: Int, oldMargin: Int, oldSpacing: Int,
        tw: Int, th: Int, tileIds: List<Int>, outCols: Int, outRows: Int,
    ): ByteArray? {
        if (outCols <= 0 || outRows <= 0 || tileIds.isEmpty()) return null
        val w = outCols * tw
        val h = outRows * th
        if (w <= 0 || h <= 0 || w > 16383 || h > 16383) return null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val cvs = Canvas(out)
            val paint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
            val src = Rect()
            val dst = Rect()
            for (i in tileIds.indices) {
                val oldId = tileIds[i]
                if (oldId <= 0) continue
                val z = oldId - 1
                val r = z / oldCols
                val c = z % oldCols
                if (r < 0 || r >= oldRows || c < 0 || c >= oldCols) continue
                val sx = oldMargin + c * (tw + oldSpacing)
                val sy = oldMargin + r * (th + oldSpacing)
                if (sx < 0 || sy < 0 || sx + tw > oldBmp.width || sy + th > oldBmp.height) continue
                val dc = i % outCols
                val dr = i / outCols
                src.set(sx, sy, sx + tw, sy + th)
                dst.set(dc * tw, dr * th, dc * tw + tw, dr * th + th)
                cvs.drawBitmap(oldBmp, src, dst, paint)
            }
            val bos = ByteArrayOutputStream()
            val ok = out.compress(Bitmap.CompressFormat.PNG, 100, bos)
            return if (ok) bos.toByteArray() else null
        } finally {
            out.recycle()
        }
    }

    private fun hasImageAsset(gameApk: File?, image: String): Boolean {
        if (gameApk == null || !gameApk.isFile) return true
        val base = image.replace('\\', '/').substringAfterLast('/').lowercase(java.util.Locale.ROOT)
        if (base.isEmpty()) return false
        return try {
            ZipFile(gameApk).use { zip ->
                val en = zip.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    if (!e.isDirectory && e.name.startsWith("assets/tilesets/") &&
                        e.name.substringAfterLast('/').equals(base, true)) return true
                }
                false
            }
        } catch (_: Throwable) { true }
    }

    private fun parseUnitPoolIds(raw: String?, oldCols: Int, oldRows: Int): List<Int> {
        if (raw.isNullOrBlank() || oldCols <= 0) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val seen = LinkedHashSet<Int>()
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val row = j.optInt("row", -1)
                val cols = j.optInt("cols", 0)
                val rows = j.optInt("rows", 0)
                if (row < 0 || cols <= 0 || rows <= 0) continue
                if (row + rows > oldRows) continue
                for (r in 0 until rows) for (c in 0 until cols) {
                    if (c >= oldCols) continue
                    seen.add((row + r) * oldCols + c + 1)
                }
            }
            seen.toList()
        } catch (_: Throwable) { emptyList() }
    }

    private fun findTsxByName(
        idx: List<TsxRefInfo>, block: MapTilesetBlock,
    ): TsxRefInfo? {
        if (block.name.isBlank() || idx.isEmpty()) return null
        val nm = block.name.trim()
        val cands = idx.filter {
            it.name.trim().equals(nm, true) && it.cols >= block.cols && it.rows >= block.rows
        }
        if (cands.isEmpty()) return null
        // 同名 TSX 可能重复(如 Mountain/LongGrass ShallowWater - Flat): 只有几何完全一致/唯一候选才自动挂
        val exact = cands.filter { it.cols == block.cols && it.rows == block.rows }
        if (exact.size == 1) return exact[0]
        if (exact.size > 1) return null
        return if (cands.size == 1) cands[0] else null
    }

    /**
     * 把 nativeMapExportTmx 导出的单内嵌图集 TMX 重写为「原版 TSX/原版内联 + Base64 内嵌」分流 TMX.
     * 失败返回 false(调用方可回退旧版单图集精简逻辑).
     */
    fun rewrite(
        tmxFile: File,
        blocksRaw: List<MapTilesetBlock>,
        tilePropsJson: String,
        customTilePropsJson: String,
        unitPoolJson: String,
        gameApk: File?,
        oldMargin: Int = 0,
        oldSpacing: Int = 0,
        triggerSnapshot: String = "",
    ): Boolean {
        try {
            if (!tmxFile.isFile) return false
            val orig = tmxFile.readText(Charsets.UTF_8)
            val mapTag = Regex("<map\\b[^>]*>").find(orig)?.value ?: return false
            val ma = attrs(mapTag)
            val mapW = ma["width"]?.toIntOrNull() ?: 0
            val mapH = ma["height"]?.toIntOrNull() ?: 0
            var tw = ma["tilewidth"]?.toIntOrNull() ?: 0
            var th = ma["tileheight"]?.toIntOrNull() ?: 0
            if (mapW <= 0 || mapH <= 0) return false

            val tsMatch = Regex("(?s)<tileset\\b([^>]*)>(.*?)</tileset>").find(orig) ?: return false
            val ta = attrs(tsMatch.groupValues[1])
            val oldCols = ta["columns"]?.toIntOrNull() ?: 0
            val oldCount = ta["tilecount"]?.toIntOrNull() ?: 0
            if (tw <= 0) tw = ta["tilewidth"]?.toIntOrNull() ?: 0
            if (th <= 0) th = ta["tileheight"]?.toIntOrNull() ?: 0
            if (oldCols <= 0 || oldCount <= 0 || tw <= 0 || th <= 0) return false
            val oldRows = (oldCount + oldCols - 1) / oldCols
            val embMatch = Regex("(?s)<property\\b[^>]*name=\"embedded_png\"[^>]*>(.*?)</property>")
                .find(orig) ?: return false
            val oldB64 = embMatch.groupValues[1].filterNot { it.isWhitespace() }
            if (oldB64.isEmpty()) return false
            val oldPng = try { Base64.decode(oldB64, Base64.DEFAULT) } catch (_: Throwable) { return false }
            val opts = BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inDither = false
            }
            val oldBmp = BitmapFactory.decodeByteArray(oldPng, 0, oldPng.size, opts) ?: return false
            try {
                // 读取所有 tile layer(先按 native 导出顺序; 当前 native 只输出瓦片层数据)
                val layers = ArrayList<LayerXml>()
                Regex("(?s)<layer\\b([^>]*)>(.*?)</layer>").findAll(orig).forEach { m ->
                    val la = attrs(m.groupValues[1])
                    val dataMatch = Regex("(?s)<data\\b([^>]*)>(.*?)</data>").find(m.groupValues[2])
                        ?: return@forEach
                    val da = attrs(dataMatch.groupValues[1])
                    val gids = decodeLayerData(da, dataMatch.groupValues[2]) ?: return@forEach
                    val lw = la["width"]?.toIntOrNull() ?: mapW
                    val lh = la["height"]?.toIntOrNull() ?: mapH
                    layers.add(LayerXml(
                        name = la["name"] ?: "Layer${layers.size + 1}",
                        width = lw, height = lh,
                        visible = la["visible"]?.toIntOrNull() ?: 1,
                        opacity = la["opacity"] ?: "1.000",
                        gids = gids,
                    ))
                }
                if (layers.isEmpty()) return false
                val triggerSnap = parseTriggerSnapshot(triggerSnapshot)
                val triggerTypes = triggerSnap?.first
                val triggerObjs = triggerSnap?.second ?: emptyList()
                val useTriggerTypes = triggerTypes != null && triggerTypes.size == layers.size

                val usedBase = HashSet<Int>()
                for (l in layers) {
                    for (g in l.gids) {
                        val base = g and 0x1FFFFFFF
                        if (base > 0) {
                            if (base > oldCols * oldRows) return false
                            usedBase.add(base)
                        }
                    }
                }

                val idx = try { RwImport.loadTsxIndex(gameApk) } catch (_: Throwable) { emptyList() }
                val gameHasApk = gameApk != null && gameApk.isFile
                val workingBlocks = if (blocksRaw.isEmpty()) {
                    listOf(MapTilesetBlock(
                        name = "atlas", x = 0, y = 0,
                        w = oldBmp.width, h = oldBmp.height,
                        cols = oldCols, rows = oldRows,
                        atlasCols = oldCols, atlasRow = 0,
                        external = true, base64 = true,
                    ))
                } else blocksRaw

                val emitted = ArrayList<Emitted>()

                fun addBlockEmit(b: MapTilesetBlock) {
                    val bExternal = b.external || b.base64 || b.isBase64Block
                    var tsx = if (bExternal) "" else b.tsx.trim()
                    var tsxCols = b.tsxCols
                    var tsxRows = b.tsxRows
                    // 校验 TSX 是否仍在原版安装包里(老地图标签补来源; 找不到时不能挂 TSX)
                    if (tsx.isNotBlank()) {
                        val hit = if (idx.isEmpty()) null else idx.firstOrNull {
                            it.sourcePath.equals(tsx, true) || it.sourcePath.endsWith("/$tsx", true) ||
                                it.sourcePath.substringAfterLast('/').equals(tsx.substringAfterLast('/'), true)
                        }
                        if (gameHasApk && hit == null) {
                            tsx = ""
                        } else if (hit != null) {
                            tsx = hit.sourcePath
                            if (tsxCols <= 0 || tsxRows <= 0) { tsxCols = hit.cols; tsxRows = hit.rows }
                        } else if (tsxCols <= 0 || tsxRows <= 0) {
                            tsxCols = b.cols; tsxRows = b.rows
                        }
                        if (tsx.isNotBlank() && (tsxCols < b.cols || tsxRows < b.rows)) tsx = ""
                    }
                    // 老数据没有来源字段: 按唯一同名匹配原版 TSX; 尺寸不符时退回原版内联图片引用
                    if (!bExternal && tsx.isBlank() && b.image.isBlank() && b.name.isNotBlank()) {
                        val nm = b.name.trim()
                        val same = idx.filter { it.name.trim().equals(nm, true) }
                        val fit = same.filter { it.cols >= b.cols && it.rows >= b.rows }
                        val exact = fit.filter { it.cols == b.cols && it.rows == b.rows }
                        val pick = when {
                            exact.size == 1 -> exact[0]
                            exact.isEmpty() && fit.size == 1 -> fit[0]
                            else -> null
                        }
                        if (pick != null) {
                            tsx = pick.sourcePath; tsxCols = pick.cols; tsxRows = pick.rows
                        } else if (same.size == 1) {
                            val hit = same[0]
                            if (hit.imagePath.isNotBlank() && hasImageAsset(gameApk, hit.imagePath)) {
                                emitted.add(Emitted(
                                    kind = KIND_INLINE_ORIGINAL, name = b.name, cols = b.cols, rows = b.rows,
                                    image = hit.imagePath, trans = hit.trans,
                                    srcMargin = hit.margin, srcSpacing = hit.spacing,
                                    oldBlock = b, metaName = b.name, metaCols = b.cols, metaRows = b.rows,
                                    metaExternal = b.external, metaBase64 = b.base64,
                                    metaProvenance = true,
                                ))
                                return
                            }
                        }
                    }
                    if (!bExternal && tsx.isNotBlank() &&
                        tsxCols >= b.cols && tsxRows >= b.rows
                    ) {
                        emitted.add(Emitted(
                            kind = KIND_TSX, name = b.name, cols = tsxCols, rows = tsxRows,
                            tsx = tsx, tsxCols = tsxCols, tsxRows = tsxRows,
                            oldBlock = b, metaName = b.name, metaCols = b.cols, metaRows = b.rows,
                            metaExternal = b.external, metaBase64 = b.base64,
                            metaProvenance = true,
                        ))
                        return
                    }
                    if (!bExternal && b.image.isNotBlank() && hasImageAsset(gameApk, b.image)) {
                        emitted.add(Emitted(
                            kind = KIND_INLINE_ORIGINAL, name = b.name, cols = b.cols, rows = b.rows,
                            image = b.image, trans = b.trans,
                            srcMargin = b.srcMargin, srcSpacing = b.srcSpacing,
                            oldBlock = b, metaName = b.name, metaCols = b.cols, metaRows = b.rows,
                            metaExternal = b.external, metaBase64 = b.base64,
                            metaProvenance = true,
                        ))
                        return
                    }
                    // Base64 / 外置块(或无来源可挂的原版块): 只在这里内嵌自己的图片
                    val colOff = b.x / tw
                    val ids = ArrayList<Int>(b.cols * b.rows)
                    var okIds = true
                    for (r in 0 until b.rows) {
                        for (c in 0 until b.cols) {
                            val orow = b.atlasRow + r
                            val ocol = colOff + c
                            if (orow < 0 || orow >= oldRows || ocol < 0 || ocol >= oldCols) {
                                ids.add(0)
                                if (r < b.rows && c < b.cols) okIds = false
                            } else {
                                ids.add(orow * oldCols + ocol + 1)
                            }
                        }
                    }
                    val png = if (okIds) buildPngFromTileIds(
                        oldBmp, oldCols, oldRows, oldMargin, oldSpacing, tw, th,
                        ids, b.cols, b.rows
                    ) else null
                    if (png == null) return
                    emitted.add(Emitted(
                        kind = KIND_EMBED_BLOCK, name = b.name, cols = b.cols, rows = b.rows,
                        oldBlock = b, png = png,
                        metaName = b.name, metaCols = b.cols, metaRows = b.rows,
                        metaExternal = if (bExternal) b.external else true,
                        metaBase64 = if (bExternal) b.base64 else true,
                        metaProvenance = !bExternal,
                    ))
                }

                for (b in workingBlocks) {
                    if (b.cols <= 0 || b.rows <= 0) continue
                    addBlockEmit(b)
                }
                if (emitted.isEmpty()) return false

                // 统计旧块映射(计算单位池/剩余地块前先建 local old id -> emit)
                val blockOldIds = HashMap<Int, Int>() // old base id -> emit index
                for ((ei, e) in emitted.withIndex()) {
                    val b = e.oldBlock ?: continue
                    val colOff = b.x / tw
                    for (r in 0 until b.rows) for (c in 0 until b.cols) {
                        val orow = b.atlasRow + r
                        val ocol = colOff + c
                        if (orow < 0 || orow >= oldRows || ocol < 0 || ocol >= oldCols) continue
                        blockOldIds[orow * oldCols + ocol + 1] = ei
                    }
                }

                // Units 单位地块池: 只保留实际用到的单位地块, 合并成一个透明 Base64 内嵌 tileset
                val poolIdsAll = parseUnitPoolIds(unitPoolJson, oldCols, oldRows)
                val usedPoolIds = poolIdsAll.filter { it in usedBase && !blockOldIds.containsKey(it) }
                var poolEmit: Emitted? = null
                if (usedPoolIds.isNotEmpty()) {
                    val n = usedPoolIds.size
                    val pc = minOf(9, n).coerceAtLeast(1)
                    val pr = (n + pc - 1) / pc
                    val ids = ArrayList<Int>(pc * pr)
                    ids.addAll(usedPoolIds)
                    while (ids.size < pc * pr) ids.add(0)
                    val png = buildPngFromTileIds(
                        oldBmp, oldCols, oldRows, oldMargin, oldSpacing, tw, th,
                        ids, pc, pr,
                    )
                    if (png != null) {
                        poolEmit = Emitted(
                            kind = KIND_EMBED_POOL, name = "Base64 Units", cols = pc, rows = pr,
                            png = png, poolOldIds = usedPoolIds,
                        )
                        emitted.add(poolEmit)
                    }
                }

                // 未归入任何块的已用瓦片(极端旧数据兜底): 打包成一个 Base64 内嵌块, 避免丢内容
                val mappedOld = HashSet<Int>(blockOldIds.keys)
                for (id in usedPoolIds) mappedOld.add(id)
                val leftover = usedBase.filter { it !in mappedOld && it in 1..(oldCols * oldRows) }.sorted()
                var leftoverEmit: Emitted? = null
                if (leftover.isNotEmpty()) {
                    val n = leftover.size
                    val lc = kotlin.math.ceil(kotlin.math.sqrt(n.toDouble())).toInt().coerceAtLeast(1)
                    val lr = (n + lc - 1) / lc
                    val ids = ArrayList<Int>(lc * lr)
                    ids.addAll(leftover)
                    while (ids.size < lc * lr) ids.add(0)
                    val png = buildPngFromTileIds(
                        oldBmp, oldCols, oldRows, oldMargin, oldSpacing, tw, th,
                        ids, lc, lr,
                    )
                    if (png != null) {
                        leftoverEmit = Emitted(
                            kind = KIND_EMBED_LEFTOVER, name = "atlas", cols = lc, rows = lr,
                            png = png, poolOldIds = leftover,
                            metaName = "atlas", metaCols = lc, metaRows = lr,
                            metaExternal = true, metaBase64 = true,
                        )
                        emitted.add(leftoverEmit)
                    }
                }

                // 计算导出 TMX 图集布局(与 RwImport 重新拼接顺序/网格一致)
                var fg = 1
                var row = 0
                var finalCols = 1
                for (e in emitted) {
                    e.firstgid = fg
                    e.blockRow = row
                    e.count = e.cols * e.rows
                    fg += e.count
                    row += e.rows
                    if (e.cols > finalCols) finalCols = e.cols
                }
                val finalRows = row

                // 旧 tileId -> 新 TMX gid
                val oldToNew = HashMap<Int, Int>()
                for (e in emitted) {
                    when (e.kind) {
                        KIND_TSX -> {
                            val b = e.oldBlock ?: continue
                            val colOff = b.x / tw
                            for (r in 0 until b.rows) for (c in 0 until b.cols) {
                                val orow = b.atlasRow + r
                                val ocol = colOff + c
                                if (orow < 0 || orow >= oldRows || ocol < 0 || ocol >= oldCols) continue
                                val oldId = orow * oldCols + ocol + 1
                                val local = r * e.cols + c
                                oldToNew[oldId] = e.firstgid + local
                            }
                        }
                        KIND_INLINE_ORIGINAL, KIND_EMBED_BLOCK -> {
                            val b = e.oldBlock ?: continue
                            val colOff = b.x / tw
                            for (r in 0 until b.rows) for (c in 0 until b.cols) {
                                val orow = b.atlasRow + r
                                val ocol = colOff + c
                                if (orow < 0 || orow >= oldRows || ocol < 0 || ocol >= oldCols) continue
                                val oldId = orow * oldCols + ocol + 1
                                oldToNew[oldId] = e.firstgid + r * e.cols + c
                            }
                        }
                        KIND_EMBED_POOL, KIND_EMBED_LEFTOVER -> {
                            for ((i, oldId) in e.poolOldIds.withIndex()) {
                                oldToNew[oldId] = e.firstgid + i
                            }
                        }
                    }
                }
                if (oldToNew.isEmpty()) return false

                // 重映射图层
                val newLayers = layers.map { l ->
                    val ids = IntArray(l.gids.size)
                    for (i in l.gids.indices) {
                        val g = l.gids[i]
                        if (g == 0) { ids[i] = 0; continue }
                        val hi = g and 0xE0000000.toInt()
                        val base = g and 0x1FFFFFFF
                        val nb = oldToNew[base]
                        ids[i] = if (nb == null) 0 else hi or nb
                    }
                    LayerXml(l.name, l.width, l.height, l.visible, l.opacity, ids)
                }

                // 重映射属性(保持原始/自定义分开; 键=导出 gid, 重新导入时再经 gidMap 换算到图集 tileId)
                fun remapProps(src: Map<Int, List<TsTileProp>>): String {
                    if (src.isEmpty()) return ""
                    val out = LinkedHashMap<Int, List<TsTileProp>>()
                    for (k in src.keys.sorted()) {
                        val base = k and 0x1FFFFFFF
                        val nk = oldToNew[base] ?: continue
                        val list = src[k] ?: continue
                        if (list.isNotEmpty()) out[nk] = list
                    }
                    return TileTsProps.toJson(out)
                }
                val oldProps = TileTsProps.fromJson(tilePropsJson)
                val oldCustom = TileTsProps.fromJson(customTilePropsJson)
                val outPropsJson = remapProps(oldProps)
                val outCustomJson = remapProps(oldCustom)

                // 标准 TSX <tile><properties>: 给内联/内嵌 tileset 写入(原版 TSX 引用由 TSX 自己提供属性)
                val combinedByNewGid = HashMap<Int, List<TsTileProp>>()
                val outPropsMap = TileTsProps.fromJson(outPropsJson)
                val outCustomMap = TileTsProps.fromJson(outCustomJson)
                for ((id, ps) in outPropsMap) combinedByNewGid[id] = ps
                for ((id, ps) in outCustomMap) {
                    combinedByNewGid[id] = TileTsProps.combined(combinedByNewGid[id], ps)
                }

                fun tilePropsXml(e: Emitted): String {
                    if (e.kind == KIND_TSX || e.count <= 0) return ""
                    val sb = StringBuilder()
                    for (local in 0 until e.count) {
                        val list = combinedByNewGid[e.firstgid + local] ?: continue
                        val props = list.filter { it.name.isNotBlank() }
                        if (props.isEmpty()) continue
                        sb.append("  <tile id=\"").append(local).append("\"><properties>")
                        for (p in props) {
                            sb.append("<property name=\"").append(escAttr(p.name))
                                .append("\" value=\"").append(escAttr(p.value)).append("\"/>")
                        }
                        sb.append("</properties></tile>\n")
                    }
                    return sb.toString()
                }

                // 恢复分块元数据(最终图集坐标; 单位池虚拟块不写入 blocks, 用 endpix_upools 恢复)
                val metaBlocks = ArrayList<MapTilesetBlock>()
                for (e in emitted) {
                    if (e.kind == KIND_EMBED_POOL) continue
                    if (e.kind == KIND_EMBED_LEFTOVER) {
                        metaBlocks.add(MapTilesetBlock(
                            name = e.metaName.ifBlank { "atlas" },
                            x = 0, y = e.blockRow * th,
                            w = e.cols * tw, h = e.rows * th,
                            cols = e.cols, rows = e.rows,
                            atlasCols = finalCols, atlasRow = e.blockRow,
                            external = true, base64 = true,
                        ))
                        continue
                    }
                    val b = e.oldBlock ?: continue
                    val mb = MapTilesetBlock(
                        name = b.name,
                        x = 0, y = e.blockRow * th,
                        w = b.cols * tw, h = b.rows * th,
                        cols = b.cols, rows = b.rows,
                        atlasCols = finalCols, atlasRow = e.blockRow,
                        external = if (e.kind == KIND_EMBED_BLOCK && e.metaProvenance) e.metaExternal else b.external,
                        base64 = if (e.kind == KIND_EMBED_BLOCK && e.metaProvenance) e.metaBase64 else b.base64,
                        tsx = if (e.kind == KIND_TSX) e.tsx else "",
                        tsxCols = if (e.kind == KIND_TSX) e.tsxCols else 0,
                        tsxRows = if (e.kind == KIND_TSX) e.tsxRows else 0,
                        image = if (e.kind == KIND_INLINE_ORIGINAL) e.image else "",
                        trans = if (e.kind == KIND_INLINE_ORIGINAL) e.trans else "",
                        srcMargin = if (e.kind == KIND_INLINE_ORIGINAL) e.srcMargin else 0,
                        srcSpacing = if (e.kind == KIND_INLINE_ORIGINAL) e.srcSpacing else 0,
                    )
                    metaBlocks.add(mb)
                }
                val outBlocksJson = MapHub.encodeBlocksJson(metaBlocks)
                val outUpools = if (poolEmit != null) {
                    JSONArray().put(JSONObject().apply {
                        put("row", poolEmit.blockRow)
                        put("cols", poolEmit.cols)
                        put("rows", poolEmit.rows)
                    }).toString()
                } else ""

                // 生成新 TMX
                val sb = StringBuilder(orig.length / 2 + 4096)
                sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                sb.append("<map version=\"").append(escAttr(ma["version"] ?: "1.2"))
                    .append("\" orientation=\"").append(escAttr(ma["orientation"] ?: "orthogonal"))
                    .append("\" renderorder=\"").append(escAttr(ma["renderorder"] ?: "right-down"))
                    .append("\" width=\"").append(mapW)
                    .append("\" height=\"").append(mapH)
                    .append("\" tilewidth=\"").append(tw)
                    .append("\" tileheight=\"").append(th).append("\">\n")
                val mapProps = ArrayList<Pair<String, String>>()
                if (outBlocksJson.isNotBlank()) mapProps.add("endpix_blocks" to outBlocksJson)
                if (outPropsJson.isNotBlank()) mapProps.add("endpix_tileprops" to outPropsJson)
                if (outCustomJson.isNotBlank()) mapProps.add("endpix_custom_tileprops" to outCustomJson)
                if (outUpools.isNotBlank()) mapProps.add("endpix_upools" to outUpools)
                if (mapProps.isNotEmpty()) {
                    sb.append(" <properties>\n")
                    for ((n, v) in mapProps) {
                        sb.append("  <property name=\"").append(escAttr(n)).append("\">")
                            .append(escXml(v)).append("</property>\n")
                    }
                    sb.append(" </properties>\n")
                }
                for (e in emitted) {
                    when (e.kind) {
                        KIND_TSX -> {
                            sb.append(" <tileset firstgid=\"").append(e.firstgid)
                                .append("\" source=\"").append(escAttr(e.tsx)).append("\"/>\n")
                        }
                        KIND_INLINE_ORIGINAL -> {
                            sb.append(" <tileset firstgid=\"").append(e.firstgid)
                                .append("\" name=\"").append(escAttr(e.name))
                                .append("\" tilewidth=\"").append(tw)
                                .append("\" tileheight=\"").append(th)
                                .append("\" columns=\"").append(e.cols)
                                .append("\" tilecount=\"").append(e.count)
                            if (e.srcMargin != 0) sb.append("\" margin=\"").append(e.srcMargin)
                            if (e.srcSpacing != 0) sb.append("\" spacing=\"").append(e.srcSpacing)
                            sb.append("\">\n")
                            sb.append("  <image source=\"").append(escAttr(e.image)).append("\"")
                            if (e.trans.isNotBlank()) sb.append(" trans=\"").append(escAttr(e.trans)).append("\"")
                            sb.append("/>\n")
                            sb.append(tilePropsXml(e))
                            sb.append(" </tileset>\n")
                        }
                        else -> {
                            sb.append(" <tileset firstgid=\"").append(e.firstgid)
                                .append("\" name=\"").append(escAttr(e.name))
                                .append("\" tilewidth=\"").append(tw)
                                .append("\" tileheight=\"").append(th)
                                .append("\" columns=\"").append(e.cols)
                                .append("\" tilecount=\"").append(e.count).append("\">\n")
                            sb.append("  <properties><property name=\"embedded_png\">")
                            sb.append(Base64.encodeToString(e.png ?: ByteArray(0), Base64.NO_WRAP))
                            sb.append("</property></properties>\n")
                            sb.append(tilePropsXml(e))
                            sb.append(" </tileset>\n")
                        }
                    }
                }
                for ((li, l) in newLayers.withIndex()) {
                    if (useTriggerTypes && triggerTypes!![li] == 1) {
                        sb.append(triggerObjectgroupXml(
                            l, triggerObjs.filter { it.layer == li }, tw, th))
                        continue
                    }
                    sb.append(" <layer name=\"").append(escAttr(l.name))
                        .append("\" width=\"").append(l.width)
                        .append("\" height=\"").append(l.height)
                        .append("\" visible=\"").append(l.visible)
                        .append("\" opacity=\"").append(escAttr(l.opacity)).append("\">\n")
                    sb.append("  <data encoding=\"base64\" compression=\"zlib\">")
                    sb.append(encodeLayerData(l.gids))
                    sb.append("</data>\n </layer>\n")
                }
                sb.append("</map>\n")

                val tmp = File(tmxFile.absolutePath + ".split.tmp")
                tmp.writeText(sb.toString(), Charsets.UTF_8)
                try { tmxFile.delete() } catch (_: Throwable) { }
                if (!tmp.renameTo(tmxFile)) {
                    tmp.copyTo(tmxFile, true)
                    tmp.delete()
                }
                return true
            } finally {
                try { oldBmp.recycle() } catch (_: Throwable) { }
            }
        } catch (_: Throwable) {
            return false
        }
    }
}
