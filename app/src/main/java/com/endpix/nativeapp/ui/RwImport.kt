package com.endpix.nativeapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.util.zip.ZipFile

/** Rusted Warfare 内置的一张地图(assets/maps/**/xxx.tmx). */
data class RwMapEntry(
    val path: String,
    val name: String,
    val category: String,
    val w: Int,
    val h: Int,
    val tile: Int,
    val thumb: Bitmap? = null,   // 游戏 APK 内同名 _map.png 等预览
)

data class RwApkChoice(val name: String, val size: Long, val uri: Uri)

data class RwLayerData(val name: String, val visible: Boolean, val opacity: Float, val ids: IntArray)

/** TMX objectgroup 里的一个触发器对象(坐标单位=千分之一 tile, 与 MapDoc 对象一致). */
data class RwObjectData(
    val name: String,
    val type: String,
    val x: Int, val y: Int, val w: Int, val h: Int,
    val props: String = "",
)

/** TMX objectgroup(如 Triggers 层): 作为触发器层导入. */
data class RwTriggerLayerData(
    val name: String,
    val visible: Boolean,
    val opacity: Float,
    val objects: List<RwObjectData>,
)

/** 拼进大地图图集的一张源地块集块(像素矩形 + 网格信息). */
data class RwTilesetBlock(
    val name: String,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val cols: Int,
    val rows: Int,
    val atlasCols: Int,
    val atlasRow: Int,
    // 来自 Base64 地块集(TMX embedded_png / endpix_blocks b64 标记)
    val base64: Boolean = false,
    // 外置/Base64 标记(原样恢复, 旧数据 external = base64)
    val external: Boolean = false,
    // 原版 TSX 来源(相对 assets/tilesets/); 导出时挂 <tileset source="..."/>
    val tsx: String = "",
    val tsxCols: Int = 0,
    val tsxRows: Int = 0,
    // 原版内联 tileset 图集源(无匹配 TSX 时保留内联 <image>)
    val image: String = "",
    val trans: String = "",
    val srcMargin: Int = 0,
    val srcSpacing: Int = 0,
)

data class RwLevelData(
    val name: String,
    val wTiles: Int,
    val hTiles: Int,
    val tileW: Int,
    val tileH: Int,
    val layers: List<RwLayerData>,
    val atlas: Bitmap,
    val cols: Int,
    val rows: Int,
    val warnings: List<String>,
    val blocks: List<RwTilesetBlock> = emptyList(),
    // 自动拼接/宏瓷砖元数据(wangsets/terrains), 已按 gid 重映射到拼好的图集
    val autoJson: String = "",
    // 原版 TSX 地块属性(JSON: tileId -> [[name,value],...], 已按图集 tileId 重映射)
    val tilePropsJson: String = "",
    // 用户自定义地块属性(JSON 同上格式, 模板元数据 endpix_custom_tileprops)
    val customTilePropsJson: String = "",
    // TMX objectgroup(Triggers 等)转成的触发器层(含对象/属性)
    val triggerLayers: List<RwTriggerLayerData> = emptyList(),
    // 导出的 Endpix Units 单位地块池元数据(JSON: [{row,cols,rows}], 已换算到重新导入后的图集布局)
    val unitPoolJson: String = "",
)

/** 地图引用了原版地块集（TSX/PNG 在游戏安装包里），但当前没有可用的原版安装包样品. */
class GameApkRequiredException(message: String) : IllegalStateException(message)

/** game APK 里一张原版 TSX 的轻量索引(导出/导入匹配用, 不解码整张图集). */
data class TsxRefInfo(
    val sourcePath: String,   // 相对 assets/tilesets/ 的 .tsx 路径
    val name: String,         // TSX <tileset name>
    val imageBase: String,    // 图片文件名(小写)
    val trans: String,        // 透明键控色(规范化)
    val tw: Int, val th: Int,
    val margin: Int, val spacing: Int,
    val cols: Int, val rows: Int,
    val imagePath: String = "", // TSX <image source> 原路径(供旧内联块回退引用)
)

/**
 * Rusted Warfare 地图导入: 游戏里地图是 Tiled TMX + 多图集(terrain/ridges/units)。
 * 这里只读取用户自己提供的游戏 APK / 地图文件, 不内置、不打包任何游戏素材。
 * 做法: 把 TMX 里用到的所有图集按 20px 地块重新拼成一张图集, 重映射 gid 后交给地图编辑器。
 */
object RwImport {
    // 模板库「地图」列表刷新信号
    var rev by mutableIntStateOf(0)
    fun bump() { rev++ }
    var choices: List<RwMapEntry> = emptyList()
    var apkChoices: List<RwApkChoice> = emptyList()
    var onPickApk: ((RwApkChoice) -> Unit)? = null
    var apk: File? = null
    var onPickMap: ((RwMapEntry) -> Unit)? = null

    /** 读取游戏 APK: 持久拷贝一份原件到 game_sources/, 以后加载数据不用再依赖原 SAF 文件. */
    fun copyApk(ctx: Context, uri: Uri, displayName: String = ""): File =
        GameApkCache.save(ctx, uri, displayName, markLatest = true)

    private fun decodeZipThumb(zip: ZipFile, e: java.util.zip.ZipEntry?, maxSide: Int = 96): Bitmap? {
        if (e == null || e.isDirectory || e.size > 24L * 1024 * 1024) return null
        return try {
            val bytes = zip.getInputStream(e).use { it.readBytes() }
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            var sample = 1
            while (o.outWidth / sample > maxSide || o.outHeight / sample > maxSide) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Throwable) { null }
    }

    fun listMaps(apk: File): List<RwMapEntry> {
        val out = ArrayList<RwMapEntry>()
        ZipFile(apk).use { zip ->
            val lower = HashMap<String, java.util.zip.ZipEntry>()
            run {
                val en0 = zip.entries()
                while (en0.hasMoreElements()) {
                    val e0 = en0.nextElement()
                    if (!e0.isDirectory) lower[e0.name.lowercase(java.util.Locale.ROOT)] = e0
                }
            }
            val en = zip.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (e.isDirectory) continue
                if (!e.name.startsWith("assets/maps/")) continue
                if (!e.name.endsWith(".tmx", true)) continue
                val head = try {
                    zip.getInputStream(e).use { ins ->
                        val buf = ByteArray(4096)
                        val n = ins.read(buf)
                        if (n <= 0) "" else String(buf, 0, n, Charsets.UTF_8)
                    }
                } catch (_: Throwable) { "" }
                val mapTag = Regex("<map\\b[^>]*>").find(head)?.value ?: ""
                val a = attrs(mapTag)
                val w = a["width"]?.toIntOrNull() ?: 0
                val h = a["height"]?.toIntOrNull() ?: 0
                val tile = a["tilewidth"]?.toIntOrNull() ?: 20
                if (w <= 0 || h <= 0) continue
                val rel = e.name.removePrefix("assets/maps/").removeSuffix(".tmx")
                val category = if (rel.contains('/')) rel.substringBefore('/') else ""
                val name = if (rel.contains('/')) rel.substringAfter('/') else rel
                val stem = e.name.removeSuffix(".tmx")
                var thumb = decodeZipThumb(zip,
                    lower[(stem + "_map.png").lowercase(java.util.Locale.ROOT)]
                        ?: lower[(stem + ".png").lowercase(java.util.Locale.ROOT)]
                        ?: lower[(stem + "_preview.png").lowercase(java.util.Locale.ROOT)])
                if (thumb == null) {
                    try {
                        val mb = zip.getInputStream(e).use { it.readBytes() }
                        val resolver: (String, String) -> Pair<ByteArray, String>? = resolve@{ base, rel ->
                            val joined = com.endpix.nativeapp.ui.TmxPreview.joinPath(base, rel)
                            val cands = ArrayList<String>()
                            cands.add(joined)
                            if (joined.lowercase().startsWith("assets/maps/")) {
                                cands.add("assets/tilesets/" + joined.substring("assets/maps/".length))
                            }
                            val relNorm = rel.replace('\\', '/').trimStart('/')
                            cands.add("assets/tilesets/$relNorm")
                            cands.add(relNorm)
                            for (c in cands) {
                                val ent = lower[c.lowercase(java.util.Locale.ROOT)] ?: continue
                                val bb = zip.getInputStream(ent).use { it.readBytes() }
                                return@resolve bb to ent.name
                            }
                            val bn = relNorm.substringAfterLast('/').lowercase(java.util.Locale.ROOT)
                            val ent = lower.entries.firstOrNull {
                                it.key.substringAfterLast('/') == bn
                            }?.value ?: return@resolve null
                            val bb = zip.getInputStream(ent).use { it.readBytes() }
                            bb to ent.name
                        }
                        thumb = com.endpix.nativeapp.ui.TmxPreview.render(e.name, mb, resolver, 112)
                    } catch (_: Throwable) { }
                }
                out.add(RwMapEntry(e.name, name, category, w, h, tile, thumb))
            }
        }
        return out.sortedWith(compareBy({ it.category }, { it.name }))
    }

    fun loadLevel(apk: File, entry: RwMapEntry, gameApkProvider: (() -> File?)? = null): RwLevelData {
        val bytes = ZipFile(apk).use { zip ->
            val e = zip.getEntry(entry.path) ?: throw IllegalStateException(i18n("地图不存在"))
            zip.getInputStream(e).use { it.readBytes() }
        }
        val xml = String(bytes, Charsets.UTF_8)
        val mapTag = Regex("<map\\b[^>]*>").find(xml)?.value ?: throw IllegalStateException(i18n("不是 TMX 地图"))
        val ma = attrs(mapTag)
        val mapW = ma["width"]?.toIntOrNull() ?: entry.w
        val mapH = ma["height"]?.toIntOrNull() ?: entry.h
        val tileW = ma["tilewidth"]?.toIntOrNull() ?: entry.tile
        val tileH = ma["tileheight"]?.toIntOrNull() ?: tileW
        val warnings = ArrayList<String>()
        // 地图文件缺失外部 TSX/地块图片时, 懒加载原版游戏 APK 样品作为兜底(内嵌图集地图不会触发)
        var fallbackResolved = false
        var fallbackFile: File? = null
        fun fallbackApk(): File? {
            if (!fallbackResolved) {
                fallbackResolved = true
                fallbackFile = try { gameApkProvider?.invoke() } catch (_: Throwable) { null }
            }
            return fallbackFile
        }
        fun needSampleMessage(): String = i18n(
            "需要原版 Rusted Warfare 安装包才能读取地块集；自动搜索未找到，可手动添加安装包或重新自动搜索。",
            "The original Rusted Warfare APK is required to read tilesets. Automatic search found none; add an APK manually or search again.",
            "APK Rusted Warfare asli diperlukan untuk membaca tileset. Pencarian otomatis tidak menemukan; tambahkan APK secara manual atau cari lagi.",
            "Для чтения наборов плиток требуется оригинальный APK Rusted Warfare. Автопоиск не нашёл его; добавьте APK вручную или повторите поиск."
        )
        var tsxIdxCache: List<TsxRefInfo>? = null
        fun tsxIdxNow(): List<TsxRefInfo> {
            var v = tsxIdxCache
            if (v == null) {
                v = loadTsxIndex(apk, fallbackApk())
                tsxIdxCache = v
            }
            return v
        }

        // 地图 gid -> 图集块/局部坐标
        val tsList = ArrayList<TsDef>()
        Regex("(?s)<tileset\\b([^>]*?)(?:/>|>(.*?)</tileset>)").findAll(xml).forEach { m ->
            val a = attrs(m.groupValues[1])
            val firstgid = a["firstgid"]?.toIntOrNull() ?: return@forEach
            val src = a["source"]
            val ts = if (!src.isNullOrBlank()) loadTsx(apk, src, firstgid) { fallbackApk() } else {
                val body = m.groupValues[2]
                val imgTag = Regex("<image\\b[^>]*>").find(body)?.value ?: ""
                TsDef(
                    firstgid, a["name"] ?: "", a["tilewidth"]?.toIntOrNull() ?: tileW,
                    a["tileheight"]?.toIntOrNull() ?: tileH,
                    a["margin"]?.toIntOrNull() ?: 0, a["spacing"]?.toIntOrNull() ?: 0,
                    a["columns"]?.toIntOrNull() ?: 0, a["tilecount"]?.toIntOrNull() ?: 0,
                    attrs(imgTag)["source"] ?: "", attrs(imgTag)["trans"] ?: "",
                    attrs(imgTag)["width"]?.toIntOrNull() ?: 0,
                    attrs(imgTag)["height"]?.toIntOrNull() ?: 0,
                    body,
                    embeddedPng(body),
                )
            }
            if (ts != null) tsList.add(ts)
        }
        if (tsList.isEmpty()) {
            val external = Regex("<tileset\\b[^>]*\\bsource\\s*=").containsMatchIn(xml)
            if (external && fallbackResolved && fallbackFile == null)
                throw GameApkRequiredException(needSampleMessage())
            throw IllegalStateException(i18n("没有地块集定义"))
        }

        // 读图层
        val rawLayers = ArrayList<RwLayerData>()
        var flips = 0
        Regex("(?s)<layer\\b([^>]*)>(.*?)</layer>").findAll(xml).forEach { m ->
            val la = attrs(m.groupValues[1])
            val dataTag = Regex("(?s)<data\\b([^>]*)>(.*?)</data>").find(m.groupValues[2]) ?: return@forEach
            val da = attrs(dataTag.groupValues[1])
            val enc = da["encoding"] ?: ""
            if (enc != "base64") return@forEach
            var bin = Base64.decode(dataTag.groupValues[2].filterNot { it.isWhitespace() }, Base64.DEFAULT)
            bin = when (da["compression"]) {
                "gzip" -> GZIPInputStream(ByteArrayInputStream(bin)).use { it.readBytes() }
                "zlib" -> InflaterInputStream(ByteArrayInputStream(bin)).use { it.readBytes() }
                else -> bin
            }
            val n = bin.size / 4
            val gids = IntArray(n)
            ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(gids)
            val lw = la["width"]?.toIntOrNull() ?: mapW
            val lh = la["height"]?.toIntOrNull() ?: mapH
            // 统一到地图尺寸
            val ids = IntArray(mapW * mapH)
            for (y in 0 until minOf(mapH, lh)) {
                for (x in 0 until minOf(mapW, lw)) {
                    var g = gids[y * lw + x]
                    if ((g.toLong() and 0xE0000000L) != 0L) { flips++; g = g and 0x1FFFFFFF }
                    ids[y * mapW + x] = g
                }
            }
            rawLayers.add(
                RwLayerData(
                    la["name"] ?: "layer${rawLayers.size + 1}",
                    la["visible"] != "0",
                    la["opacity"]?.toFloatOrNull() ?: 1f,
                    ids,
                )
            )
        }
        // 读取 objectgroup(如 Triggers 层): 作为触发器层(类型 1)及对象导入
        val triggerLayers = ArrayList<RwTriggerLayerData>()
        Regex("(?s)<objectgroup\\b([^>]*)>(.*?)</objectgroup>").findAll(xml).forEach { m ->
            val ga = attrs(m.groupValues[1])
            val gname = (ga["name"] ?: "").ifBlank { "Triggers" }
            val gvis = ga["visible"] != "0"
            val gop = ga["opacity"]?.toFloatOrNull() ?: 1f
            val gbody = m.groupValues[2]
            val objs = ArrayList<RwObjectData>()
            Regex("(?s)<object\\b([^>]*?)(?:/>|>(.*?)</object>)").findAll(gbody).forEach { om ->
                val oa = attrs(om.groupValues[1])
                val body = om.groupValues.getOrNull(2).orEmpty()
                val oxPx = oa["x"]?.toFloatOrNull() ?: 0f
                val oyPx = oa["y"]?.toFloatOrNull() ?: 0f
                var owPx = oa["width"]?.toFloatOrNull() ?: 0f
                var ohPx = oa["height"]?.toFloatOrNull() ?: 0f
                if (owPx <= 0f) owPx = tileW.toFloat()
                if (ohPx <= 0f) ohPx = tileH.toFloat()
                val ox = Math.round(oxPx / tileW.coerceAtLeast(1) * 1000f)
                val oy = Math.round(oyPx / tileH.coerceAtLeast(1) * 1000f)
                val ow = Math.round(owPx / tileW.coerceAtLeast(1) * 1000f).coerceAtLeast(1)
                val oh = Math.round(ohPx / tileH.coerceAtLeast(1) * 1000f).coerceAtLeast(1)
                val oname = TileTsProps.unescapeXml(oa["name"] ?: "")
                val otype = TileTsProps.unescapeXml(oa["type"] ?: oa["class"] ?: "")
                val propsTag = Regex("(?s)<properties\\b[^>]*>(.*?)</properties>").find(body)
                val propLines = ArrayList<String>()
                if (propsTag != null) {
                    Regex("(?s)<property\\b([^>]*?)(?:/>|>(.*?)</property>)").findAll(propsTag.groupValues[1]).forEach { pm ->
                        val pa = attrs(pm.groupValues[1])
                        val pn = TileTsProps.unescapeXml(pa["name"] ?: "").trim()
                        if (pn.isNotEmpty()) {
                            val pv = if (pa.containsKey("value")) TileTsProps.unescapeXml(pa["value"].orEmpty())
                            else TileTsProps.unescapeXml(pm.groupValues.getOrNull(2).orEmpty().trim())
                            propLines.add(if (pv.isEmpty()) pn else "$pn=$pv")
                        }
                    }
                }
                objs.add(RwObjectData(oname, otype, ox, oy, ow, oh, propLines.joinToString("\n")))
            }
            if (objs.isNotEmpty() || gname.contains("trigger", ignoreCase = true)) {
                triggerLayers.add(RwTriggerLayerData(gname, gvis, gop, objs))
            }
        }

        if (rawLayers.isEmpty()) throw IllegalStateException(i18n("没有地块层"))
        if (rawLayers.size > 8) {
            warnings.add(i18n("地块层 ${rawLayers.size} 个，只导入前 8 层",
                "${rawLayers.size} tile layers, only the first 8 were imported",
                "${rawLayers.size} lapisan ubin, hanya 8 pertama diimpor", "${rawLayers.size} слоев тайлов, импортированы только первые 8"))
            while (rawLayers.size > 8) rawLayers.removeAt(rawLayers.size - 1)
        }
        if (flips > 0) warnings.add(
            i18n("$flips 个翻转地块按未翻转导入", "$flips flipped tiles imported unflipped",
                "$flips ubin terbalik diimpor tanpa dibalik", "$flips перевернутые плитки импортированы в неперевернутом виде"))
        // 打开地图时加载 TMX 里声明的全部地块集与全部地块(包括内置地块集与 units 单位地块集):
        // 不再按图层用到的 gid 精简, 未摆放到地图上的瓦片/单位也能在编辑器里直接选用.

        // 计算图集布局
        val blocks = ArrayList<Block>()
        var totalRows = 0
        var atlasCols = 1
        for (ts in tsList) {
            val src = loadTilesetBitmap(apk, ts) { fallbackApk() }
            if (src == null) {
                warnings.add(i18n("缺少图集图片 ${ts.image}",
                    "Missing atlas image ${ts.image}", "Gambar atlas ${ts.image} tidak ditemukan", "Отсутствует изображение атласа ${ts.image}"))
                continue
            }
            if (ts.tw != tileW || ts.th != tileH) {
                warnings.add(i18n(
                    "图集 ${ts.name} 尺寸 ${ts.tw}x${ts.th} 与地图 ${tileW}x${tileH} 不一致，已跳过",
                    "Atlas ${ts.name} size ${ts.tw}x${ts.th} does not match map ${tileW}x${tileH}, skipped",
                    "Ukuran atlas ${ts.name} ${ts.tw}x${ts.th} tidak cocok dengan peta ${tileW}x${tileH}, dilewati", "Размер ${ts.tw}x${ts.th} атласа ${ts.name} не соответствует карте ${tileW}x${tileH}, пропущено"))
                src.recycle()
                continue
            }
            val cols = if (ts.columns > 0) ts.columns
                       else ((src.width - 2 * ts.margin + ts.spacing) / (tileW + ts.spacing)).coerceAtLeast(1)
            val rows = if (ts.tilecount > 0 && cols > 0) ((ts.tilecount + cols - 1) / cols)
                       else ((src.height - 2 * ts.margin + ts.spacing) / (tileH + ts.spacing)).coerceAtLeast(1)
            var srcTsx = ts.sourcePath
            var tsxCols = 0
            var tsxRows = 0
            var srcImage = ""
            var srcTrans = ""
            var srcMargin = 0
            var srcSpacing = 0
            if (srcTsx.isNotBlank()) {
                tsxCols = cols
                tsxRows = rows
            } else if (ts.embedded == null && ts.image.isNotBlank()) {
                val hit = matchTsxForInline(ts, cols, rows, tsxIdxNow())
                if (hit != null) {
                    srcTsx = hit.sourcePath
                    tsxCols = hit.cols
                    tsxRows = hit.rows
                } else {
                    srcImage = ts.image
                    srcTrans = ts.trans
                    srcMargin = ts.margin
                    srcSpacing = ts.spacing
                }
            }
            blocks.add(Block(ts, src, cols, rows, totalRows, srcTsx, tsxCols, tsxRows,
                srcImage, srcTrans, srcMargin, srcSpacing))
            totalRows += rows
            if (cols > atlasCols) atlasCols = cols
        }
        if (blocks.isEmpty()) {
            if (fallbackResolved && fallbackFile == null)
                throw GameApkRequiredException(needSampleMessage())
            throw IllegalStateException(i18n("没有可用的地块集图片",
                "No usable tileset image", "Gambar tileset tidak tersedia", "Нет изображения набора плиток"))
        }
        val atlasW = atlasCols * tileW
        val atlasH = totalRows * tileH
        if (atlasW > 16383 || atlasH > 16383) {
            blocks.forEach { it.bmp.recycle() }
            throw IllegalStateException(
                i18n("拼出的图集 ${atlasW}x${atlasH} 超过纹理上限",
                    "Stitched atlas ${atlasW}x${atlasH} exceeds the texture limit",
                    "Atlas gabungan ${atlasW}x${atlasH} melebihi batas tekstur", "Сшитый атлас ${atlasW}x${atlasH} превышает лимит текстур"))
        }
        // 每张源地块集在拼好的 atlas 里保留一整块像素矩形(含最后一行/列, 不裁剪)
        val rwBlocks = blocks.mapIndexed { i, b ->
            RwTilesetBlock(
                name = b.ts.name.ifBlank { "tileset${i + 1}" },
                x = 0,
                y = b.blockRow * tileH,
                w = b.cols * tileW,
                h = b.rows * tileH,
                cols = b.cols,
                rows = b.rows,
                atlasCols = atlasCols,
                atlasRow = b.blockRow,
                base64 = b.ts.embedded != null,
                external = b.ts.embedded != null,
                tsx = b.tsx, tsxCols = b.tsxCols, tsxRows = b.tsxRows,
                image = b.image, trans = b.trans,
                srcMargin = b.srcMargin, srcSpacing = b.srcSpacing,
            )
        }
        val atlas = Bitmap.createBitmap(atlasW, atlasH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(atlas)
        val paint = Paint().apply { isFilterBitmap = false }
        for (b in blocks) {
            val ts = b.ts
            for (r in 0 until b.rows) {
                for (c in 0 until b.cols) {
                    val sx = ts.margin + c * (tileW + ts.spacing)
                    val sy = ts.margin + r * (tileH + ts.spacing)
                    if (sx + tileW > b.bmp.width || sy + tileH > b.bmp.height) continue
                    val src = Rect(sx, sy, sx + tileW, sy + tileH)
                    val dx = c * tileW
                    val dy = (b.blockRow + r) * tileH
                    val dst = Rect(dx, dy, dx + tileW, dy + tileH)
                    canvas.drawBitmap(b.bmp, src, dst, paint)
                }
            }
            b.bmp.recycle()
        }

        // gid 重映射: 所有地块集块的全部瓦片都映射到拼好的新图集
        var maxGid = 0
        for (b in blocks) {
            val cnt = if (b.ts.tilecount > 0) b.ts.tilecount else b.cols * b.rows
            val hi = b.ts.firstgid + cnt.coerceAtLeast(1) - 1
            if (hi > maxGid) maxGid = hi
        }
        val gidMap = IntArray(maxGid + 1)
        for (b in blocks) {
            val ts = b.ts
            val cnt = if (ts.tilecount > 0) ts.tilecount else b.cols * b.rows
            for (local in 0 until cnt) {
                val gid = ts.firstgid + local
                if (gid <= 0 || gid > maxGid) continue
                val r = local / b.cols
                val c = local % b.cols
                if (r >= b.rows) continue
                gidMap[gid] = (b.blockRow + r) * atlasCols + c + 1
            }
        }
        val layers = rawLayers.map { l ->
            val ids = IntArray(l.ids.size)
            for (i in l.ids.indices) {
                val g = l.ids[i]
                ids[i] = if (g in 1..maxGid) gidMap[g] else 0
            }
            RwLayerData(l.name, l.visible, l.opacity, ids)
        }
        // 自动拼接/宏瓷砖元数据: 各源 tileset 的 wangsets/terraintypes 按 gidMap 重映射后合并
        val autoMetas = blocks.map { b ->
            try {
                com.endpix.nativeapp.ui.TilesetAutoMeta.parseTilesetXml(
                    b.ts.xml, b.ts.firstgid, gidMap)
            } catch (_: Throwable) { com.endpix.nativeapp.ui.TilesetAutoMeta() }
        }
        val autoJson = com.endpix.nativeapp.ui.TilesetAutoMeta.merge(autoMetas).toJson()
        // 导出的 endpix 元数据里的 tileId 是 TMX 导出 gid(按各 tileset firstgid 编号),
        // 这里统一经 gidMap 换算到重新拼接后的图集 tileId. 旧版单图集导出 firstgid=1 时 gidMap 为恒等映射.
        fun remapMetaProps(ps: Map<Int, List<TsTileProp>>): Map<Int, List<TsTileProp>> {
            if (ps.isEmpty()) return ps
            val out = LinkedHashMap<Int, List<TsTileProp>>()
            for ((rawId, list) in ps) {
                val base = rawId and 0x1FFFFFFF
                val mapped = if (base in 1..maxGid) gidMap[base] else 0
                if (mapped > 0 && list.isNotEmpty()) out[mapped] = list
            }
            return out
        }
        // 原版 TSX 地块属性: 模板 TMX 的 endpix_tileprops 元数据优先, 否则逐块解析源 TSX 的 <tile><properties>
        val metaTileProps = TileTsProps.parseMetaProperty(xml)
        val tilePropsJson = if (metaTileProps != null) {
            TileTsProps.toJson(remapMetaProps(metaTileProps))
        } else {
            tilePropsFromBlocks(blocks, atlasCols)
        }
        // 用户自定义地块属性(模板元数据; 原始 TSX 属性仍保持只读)
        val metaCustomProps = TileTsProps.parseMetaProperty(xml, TileTsProps.CUSTOM_META_PROPERTY)
        val customTilePropsJson = if (metaCustomProps != null) {
            TileTsProps.toJson(remapMetaProps(metaCustomProps))
        } else ""
        // 地图模板自带的分块元数据(exportTmx 后写入的 endpix_blocks): 重开模板时恢复源地块集分块
        val finalBlocks = parseEndpixBlocks(xml, atlasW, atlasH) ?: rwBlocks
        // 导出的 Units 单位地块池(JSON 已是重新拼接后的图集坐标)
        val unitPoolJson = parseUpoolsMeta(xml, atlasCols, totalRows)
        return RwLevelData(
            name = entry.name, wTiles = mapW, hTiles = mapH, tileW = tileW, tileH = tileH,
            layers = layers, atlas = atlas, cols = atlasCols, rows = totalRows,
            warnings = warnings, blocks = finalBlocks, autoJson = autoJson,
            tilePropsJson = tilePropsJson, customTilePropsJson = customTilePropsJson,
            triggerLayers = triggerLayers, unitPoolJson = unitPoolJson,
        )
    }

    /** APK 里是否有 assets/tilesets 下的 TSX(用于避开“打开模板时临时 zip 被当成安装包”的情况). */
    fun hasTilesets(apk: File): Boolean = try {
        ZipFile(apk).use { zip ->
            val en = zip.entries()
            var ok = false
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (!e.isDirectory && e.name.startsWith("assets/tilesets/") &&
                    e.name.endsWith(".tsx", true)) { ok = true; break }
            }
            ok
        }
    } catch (_: Throwable) { false }

    /**
     * 「模板库 → 地图 → 空地图」: 用安装包里 assets/tilesets 下的**全部地块集**拼成一张图集,
     * 生成一张 RW 格式的空地图(默认 135×125·20px, 3 个标准地块层 Ground/Items/Units, 全空),
     * 存为模板后可从模板库反复开新图。只读用户自己的游戏 APK, 不复制/打包任何游戏素材。
     */
    fun buildAllTilesetsBlankLevel(
        apk: File,
        wTiles: Int = 135,
        hTiles: Int = 125,
        tileW: Int = 20,
        tileH: Int = 20,
        layerNames: List<String> = listOf("Ground", "Items", "Units"),
    ): RwLevelData {
        val warnings = ArrayList<String>()
        val tsxNames = ZipFile(apk).use { zip ->
            val en = zip.entries()
            val names = ArrayList<String>()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (!e.isDirectory && e.name.startsWith("assets/tilesets/") &&
                    e.name.endsWith(".tsx", true)) names.add(e.name)
            }
            names.sorted()
        }
        if (tsxNames.isEmpty()) throw IllegalStateException(
            i18n("安装包里没有地块集(assets/tilesets/*.tsx)",
                "No tilesets in the APK (assets/tilesets/*.tsx)",
                "Tidak ada tileset di APK (assets/tilesets/*.tsx)", "В APK нет наборов тайлов (assets/tilesets/*.tsx)."))

        // 全部 TSX 定义(保持文件名顺序, 图集布局稳定)
        val defs = ArrayList<TsDef>()
        ZipFile(apk).use { zip ->
            for (p in tsxNames) {
                val e = zip.getEntry(p) ?: continue
                val text = try {
                    zip.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) }
                } catch (_: Throwable) { continue }
                val tag = Regex("<tileset\\b[^>]*>").find(text)?.value ?: continue
                val a = attrs(tag)
                val imgTag = Regex("<image\\b[^>]*>").find(text)?.value ?: ""
                val ia = attrs(imgTag)
                defs.add(TsDef(
                    defs.size + 1,
                    a["name"] ?: p.substringAfterLast('/').removeSuffix(".tsx"),
                    a["tilewidth"]?.toIntOrNull() ?: tileW,
                    a["tileheight"]?.toIntOrNull() ?: tileH,
                    a["margin"]?.toIntOrNull() ?: 0, a["spacing"]?.toIntOrNull() ?: 0,
                    a["columns"]?.toIntOrNull() ?: 0, a["tilecount"]?.toIntOrNull() ?: 0,
                    ia["source"] ?: "", ia["trans"] ?: "",
                    ia["width"]?.toIntOrNull() ?: 0, ia["height"]?.toIntOrNull() ?: 0,
                    text,
                    embeddedPng(text),
                    p.removePrefix("assets/tilesets/"),
                ))
            }
        }
        if (defs.isEmpty()) throw IllegalStateException(i18n("没有可解析的地块集定义"))

        // 与 loadLevel 相同的纵向拼接布局, 但不过滤“用到的 gid”: 全部地块集都进图集
        val blocks = ArrayList<Block>()
        var totalRows = 0
        var atlasCols = 1
        for (ts in defs) {
            val src = loadTilesetBitmap(apk, ts)
            if (src == null) {
                warnings.add(i18n("缺少图集图片 ${ts.image}",
                    "Missing atlas image ${ts.image}", "Gambar atlas ${ts.image} tidak ditemukan", "Отсутствует изображение атласа ${ts.image}"))
                continue
            }
            if (ts.tw != tileW || ts.th != tileH) {
                warnings.add(i18n("图集 ${ts.name} 尺寸 ${ts.tw}x${ts.th} 与 $tileW x $tileH 不一致，已跳过",
                    "Tileset ${ts.name} size ${ts.tw}x${ts.th} != $tileW x $tileH, skipped",
                    "Tileset ${ts.name} ${ts.tw}x${ts.th} != $tileW x $tileH, dilewati", "Размер тайла ${ts.name} ${ts.tw}x${ts.th} != $tileW x $tileH, пропущено"))
                src.recycle()
                continue
            }
            val cols = if (ts.columns > 0) ts.columns
                       else ((src.width - 2 * ts.margin + ts.spacing) / (tileW + ts.spacing)).coerceAtLeast(1)
            val rows = if (ts.tilecount > 0 && cols > 0) ((ts.tilecount + cols - 1) / cols)
                       else ((src.height - 2 * ts.margin + ts.spacing) / (tileH + ts.spacing)).coerceAtLeast(1)
            blocks.add(Block(ts, src, cols, rows, totalRows,
                tsx = ts.sourcePath, tsxCols = cols, tsxRows = rows))
            totalRows += rows
            if (cols > atlasCols) atlasCols = cols
        }
        if (blocks.isEmpty()) throw IllegalStateException(i18n("没有可用的地块集图片"))
        val atlasW = atlasCols * tileW
        val atlasH = totalRows * tileH
        if (atlasW > 16383 || atlasH > 16383) {
            blocks.forEach { it.bmp.recycle() }
            throw IllegalStateException(
                i18n("拼出的图集 ${atlasW}x${atlasH} 超过纹理上限",
                    "Stitched atlas ${atlasW}x${atlasH} exceeds the texture limit",
                    "Atlas gabungan ${atlasW}x${atlasH} melebihi batas tekstur", "Сшитый атлас ${atlasW}x${atlasH} превышает лимит текстур"))
        }
        val rwBlocks = blocks.mapIndexed { i, b ->
            RwTilesetBlock(
                name = b.ts.name.ifBlank { "tileset${i + 1}" },
                x = 0,
                y = b.blockRow * tileH,
                w = b.cols * tileW,
                h = b.rows * tileH,
                cols = b.cols,
                rows = b.rows,
                atlasCols = atlasCols,
                atlasRow = b.blockRow,
                tsx = b.tsx, tsxCols = b.tsxCols, tsxRows = b.tsxRows,
            )
        }
        val atlas = Bitmap.createBitmap(atlasW, atlasH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(atlas)
        val paint = Paint().apply { isFilterBitmap = false }
        for (b in blocks) {
            val ts = b.ts
            for (r in 0 until b.rows) {
                for (c in 0 until b.cols) {
                    val sx = ts.margin + c * (tileW + ts.spacing)
                    val sy = ts.margin + r * (tileH + ts.spacing)
                    if (sx + tileW > b.bmp.width || sy + tileH > b.bmp.height) continue
                    val srcR = Rect(sx, sy, sx + tileW, sy + tileH)
                    val dx = c * tileW
                    val dy = (b.blockRow + r) * tileH
                    val dst = Rect(dx, dy, dx + tileW, dy + tileH)
                    canvas.drawBitmap(b.bmp, srcR, dst, paint)
                }
            }
            b.bmp.recycle()
        }
        // 空地图: 所有层全 0
        val layers = layerNames.map { RwLayerData(it, true, 1f, IntArray(wTiles * hTiles)) }
        val autoMetas = blocks.map { b ->
            try {
                TilesetAutoMeta.parseTilesetXml(b.ts.xml, b.ts.firstgid, null)
            } catch (_: Throwable) { TilesetAutoMeta() }
        }
        val autoJson = TilesetAutoMeta.merge(autoMetas).toJson()
        val tilePropsJson = tilePropsFromBlocks(blocks, atlasCols)
        return RwLevelData(
            "RW空地图", wTiles, hTiles, tileW, tileH, layers, atlas,
            atlasCols, totalRows, warnings, rwBlocks, autoJson, tilePropsJson,
            "",
        )
    }

    // ---------- 内部 ----------

    private data class TsDef(
        val firstgid: Int, val name: String, val tw: Int, val th: Int,
        val margin: Int, val spacing: Int, val columns: Int, val tilecount: Int,
        val image: String, val trans: String, val imgW: Int, val imgH: Int,
        // 原始 XML(含 wangsets/terraintypes, 供自动拼接元数据解析)
        val xml: String = "",
        // 部分 RW 地图作者把图集 PNG 以 base64 内嵌在 TMX/TSX 里
        // (<property name="embedded_png">…</property>), 不依赖外部文件.
        val embedded: ByteArray? = null,
        // 外部 TSX 相对路径(相对 assets/tilesets/); 空=TMX 内联 tileset
        val sourcePath: String = "",
    )

    private val tsxIndexCache = object : LinkedHashMap<String, List<TsxRefInfo>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<TsxRefInfo>>?): Boolean =
            size > 8
    }

    private fun normTrans(s: String): String {
        val t = s.trim().lowercase(java.util.Locale.ROOT)
        return when {
            t.isEmpty() -> ""
            t.startsWith("0x") -> t.substring(2)
            else -> t
        }
    }

    private fun normalizeTsxPath(src: String): String {
        var v = src.trim().replace('\\', '/')
        while (v.startsWith("./")) v = v.substring(2)
        val marker = "assets/tilesets/"
        val idx = v.indexOf(marker)
        if (idx >= 0) v = v.substring(idx + marker.length)
        v = v.trimStart('/')
        return v
    }

    /**
     * 读取 zip/apk 内所有 assets/tilesets 下的 .tsx 轻量索引(名称/图片文件名/Tile 网格).
     * 只读 PNG 头部尺寸, 不解码整张图集; 按文件路径+大小+时间缓存.
     */
    fun loadTsxIndex(vararg files: File?): List<TsxRefInfo> {
        val merged = LinkedHashMap<String, TsxRefInfo>()
        for (f in files) {
            if (f == null || !f.isFile || f.length() <= 0L) continue
            val key = try { f.canonicalPath + "|" + f.length() + "|" + f.lastModified() } catch (_: Throwable) {
                f.absolutePath + "|" + f.length() + "|" + f.lastModified()
            }
            val list = synchronized(tsxIndexCache) {
                tsxIndexCache[key] ?: try { readTsxIndexFromZip(f) } catch (_: Throwable) { emptyList() }
                    .also { tsxIndexCache[key] = it }
            }
            for (e in list) if (!merged.containsKey(e.sourcePath)) merged[e.sourcePath] = e
        }
        return merged.values.sortedBy { it.sourcePath }
    }

    private fun readTsxIndexFromZip(f: File): List<TsxRefInfo> {
        val out = ArrayList<TsxRefInfo>()
        ZipFile(f).use { zip ->
            val names = ArrayList<String>()
            val byLower = HashMap<String, java.util.zip.ZipEntry>()
            val en = zip.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (e.isDirectory) continue
                byLower[e.name.lowercase(java.util.Locale.ROOT)] = e
                if (e.name.startsWith("assets/tilesets/") && e.name.endsWith(".tsx", true)) {
                    names.add(e.name)
                }
            }
            names.sort()
            for (p in names) {
                val e = byLower[p.lowercase(java.util.Locale.ROOT)] ?: continue
                val text = try {
                    zip.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) }
                } catch (_: Throwable) { continue }
                val tag = Regex("<tileset\\b[^>]*>").find(text)?.value ?: continue
                val a = attrs(tag)
                val imgTag = Regex("<image\\b[^>]*>").find(text)?.value ?: ""
                val ia = attrs(imgTag)
                val imgSrc = ia["source"] ?: ""
                val base = imgSrc.replace('\\', '/').substringAfterLast('/').lowercase(java.util.Locale.ROOT)
                // 以实际图片像素尺寸为准(与 loadLevel 拼接时一致; 个别 TSX 的 <image width/height> 是旧值)
                var iw = 0
                var ih = 0
                if (imgSrc.isNotBlank()) {
                    val cands = ArrayList<String>()
                    val tsxDir = p.substringBeforeLast('/', "")
                    if (tsxDir.isNotEmpty()) {
                        val rel = normalizeRelPath("$tsxDir/$imgSrc")
                        if (rel.isNotEmpty()) cands.add(rel.lowercase(java.util.Locale.ROOT))
                    }
                    cands.add(("assets/tilesets/bitmaps/$base").lowercase(java.util.Locale.ROOT))
                    cands.add(("assets/tilesets/$imgSrc").lowercase(java.util.Locale.ROOT))
                    val imgEntry = cands.firstNotNullOfOrNull { byLower[it] }
                        ?: byLower.entries.firstOrNull { it.key.substringAfterLast('/') == base }?.value
                    if (imgEntry != null) {
                        try {
                            val bb = zip.getInputStream(imgEntry).use { it.readBytes() }
                            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bb, 0, bb.size, o)
                            if (o.outWidth > 0) iw = o.outWidth
                            if (o.outHeight > 0) ih = o.outHeight
                        } catch (_: Throwable) { }
                    }
                }
                if (iw <= 0 || ih <= 0) {
                    iw = ia["width"]?.toIntOrNull() ?: 0
                    ih = ia["height"]?.toIntOrNull() ?: 0
                }
                val tw = a["tilewidth"]?.toIntOrNull() ?: 20
                val th = a["tileheight"]?.toIntOrNull() ?: 20
                val margin = a["margin"]?.toIntOrNull() ?: 0
                val spacing = a["spacing"]?.toIntOrNull() ?: 0
                val columns = a["columns"]?.toIntOrNull() ?: 0
                val tilecount = a["tilecount"]?.toIntOrNull() ?: 0
                val cols = if (columns > 0) columns
                    else if (iw > 0) ((iw - 2 * margin + spacing) / (tw + spacing)).coerceAtLeast(1)
                    else 0
                val rows = if (tilecount > 0 && cols > 0) ((tilecount + cols - 1) / cols)
                    else if (ih > 0) ((ih - 2 * margin + spacing) / (th + spacing)).coerceAtLeast(1)
                    else 0
                if (cols <= 0 || rows <= 0) continue
                out.add(TsxRefInfo(
                    sourcePath = p.removePrefix("assets/tilesets/"),
                    name = a["name"] ?: p.substringAfterLast('/').removeSuffix(".tsx"),
                    imageBase = base, trans = normTrans(ia["trans"] ?: ""),
                    tw = tw, th = th, margin = margin, spacing = spacing,
                    cols = cols, rows = rows, imagePath = imgSrc,
                ))
            }
        }
        return out
    }

    private fun normalizeRelPath(path: String): String {
        val out = ArrayList<String>()
        for (part in path.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> {}
                ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                else -> out.add(part)
            }
        }
        return out.joinToString("/")
    }

    /** 内联原版 tileset 匹配 game APK 里的 TSX: 同图片文件/同 tile 规格/网格能容纳当前块. */
    private fun matchTsxForInline(ts: TsDef, cols: Int, rows: Int, idx: List<TsxRefInfo>): TsxRefInfo? {
        if (ts.image.isBlank() || ts.embedded != null) return null
        val base = ts.image.replace('\\', '/').substringAfterLast('/').lowercase(java.util.Locale.ROOT)
        val tr = normTrans(ts.trans)
        val name = ts.name.trim()
        val cands = idx.filter {
            it.imageBase.equals(base, true) && it.tw == ts.tw && it.th == ts.th &&
                it.margin == ts.margin && it.spacing == ts.spacing &&
                it.trans == tr && it.cols >= cols && it.rows >= rows
        }
        if (cands.isEmpty()) return null
        return cands.sortedWith(compareBy(
            { if (it.name.trim().equals(name, true)) 0 else 1 },
            { if (it.cols == cols && it.rows == rows) 0 else 1 },
            { it.cols * it.rows },
            { it.sourcePath },
        )).first()
    }

    private fun parseMetaRaw(xml: String, name: String): String? {
        val m = Regex("(?s)<property\\b[^>]*name=\"" + Regex.escape(name) +
            "\"[^>]*?(?:/>|>(.*?)</property>)").find(xml) ?: return null
        val a = attrs(m.groupValues[0])
        val raw = a["value"] ?: m.groupValues.getOrNull(1).orEmpty()
        val text = TileTsProps.unescapeXml(raw).trim()
        return text.ifEmpty { null }
    }

    /** 校验导出的 Units 单位地块池元数据(JSON: [{row,cols,rows}])在当前图集布局内. */
    private fun parseUpoolsMeta(xml: String, atlasCols: Int, totalRows: Int): String {
        val raw = parseMetaRaw(xml, "endpix_upools") ?: return ""
        return try {
            val arr = org.json.JSONArray(raw)
            val out = org.json.JSONArray()
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val row = j.optInt("row", -1)
                val cols = j.optInt("cols", 0)
                val rows = j.optInt("rows", 0)
                if (row < 0 || cols <= 0 || rows <= 0) continue
                if (row + rows > totalRows || cols > atlasCols) continue
                out.put(org.json.JSONObject().apply {
                    put("row", row); put("cols", cols); put("rows", rows)
                })
            }
            if (out.length() == 0) "" else out.toString()
        } catch (_: Throwable) { "" }
    }

    /**
     * 地图模板的源地块集分块元数据: 导出模板时把分块 JSON 写进 TMX 的
     * <property name="endpix_blocks">…</property>, 重开模板时恢复每个源地块集成一块.
     * 缺失/越界返回 null(走默认整块).
     */
    private fun parseEndpixBlocks(xml: String, atlasW: Int, atlasH: Int): List<RwTilesetBlock>? {
        val m = Regex("(?s)<property\\b[^>]*name=\"endpix_blocks\"[^>]*?(?:/>|>(.*?)</property>)")
            .find(xml) ?: return null
        val raw = m.groupValues.getOrNull(1).orEmpty().ifBlank {
            attrs(m.groupValues[0])["value"].orEmpty()
        }
        if (raw.isBlank()) return null
        val text = raw
            .replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&amp;", "&")
        val parsed = MapHub.parseBlocksJson(text)
        if (parsed.isEmpty()) return null
        val valid = parsed.all { b ->
            b.x >= 0 && b.y >= 0 && b.w > 0 && b.h > 0 &&
                b.x + b.w <= atlasW && b.y + b.h <= atlasH &&
                b.cols > 0 && b.rows > 0 && b.atlasCols > 0 && b.atlasRow >= 0
        }
        if (!valid) return null
        return parsed.map {
            RwTilesetBlock(
                name = it.name, x = it.x, y = it.y, w = it.w, h = it.h,
                cols = it.cols, rows = it.rows, atlasCols = it.atlasCols, atlasRow = it.atlasRow,
                base64 = it.base64 || it.isBase64Block, external = it.external || it.base64,
                tsx = it.tsx, tsxCols = it.tsxCols, tsxRows = it.tsxRows,
                image = it.image, trans = it.trans,
                srcMargin = it.srcMargin, srcSpacing = it.srcSpacing,
            )
        }
    }

    /** 从 tileset 的 XML 片段里取 embedded_png 属性(base64 内嵌 PNG). */
    private fun embeddedPng(xml: String): ByteArray? {
        val m = Regex("(?s)<property\\b[^>]*name=\"embedded_png\"[^>]*?(?:/>|>(.*?)</property>)")
            .find(xml) ?: return null
        val a = attrs(m.groupValues[0])
        val b64 = a["value"] ?: m.groupValues.getOrNull(1).orEmpty()
        val s = b64.filterNot { it.isWhitespace() }
        if (s.isEmpty()) return null
        return try { Base64.decode(s, Base64.DEFAULT) } catch (_: Throwable) { null }
    }

    /** 解析各源地块集 TSX 的 <tile><properties>, 按拼好的图集 tileId 汇总成 JSON. */
    private fun tilePropsFromBlocks(blocks: List<Block>, atlasCols: Int): String {
        val out = LinkedHashMap<Int, List<TsTileProp>>()
        for (b in blocks) {
            val mapped = TileTsProps.parseTilesetXml(b.ts.xml) { local ->
                val r = local / b.cols
                val c = local % b.cols
                if (local < 0 || r < 0 || r >= b.rows || c < 0 || c >= b.cols) 0
                else (b.blockRow + r) * atlasCols + c + 1
            }
            for ((id, ps) in mapped) out[id] = ps
        }
        return TileTsProps.toJson(out)
    }

    /**
     * 旧地图标签补读 TSX 地块属性: 按 blocks 名称在游戏安装包 assets/tilesets/**/*.tsx 里找同名 tileset,
     * 把 <tile> 属性映射到该块在图集里的 tileId. 找不到/无属性返回 "".
     */
    fun supplementTilePropsFromApk(apk: File, blocksJson: String): String {
        val blocks = MapHub.parseBlocksJson(blocksJson)
        if (blocks.isEmpty()) return ""
        return try {
            // 按 zip 路径排序读取全部 TSX(与 buildAllTilesetsBlankLevel 的分块顺序一致);
            // 同名 TSX(如 Mountain ShallowWater 与 LongGrass ShallowWater 重名)优先按顺序对齐, 否则按名字兜底
            val entries = ArrayList<Triple<String, String, String>>() // path, name, xml
            val xmlByName = HashMap<String, String>()
            ZipFile(apk).use { zip ->
                val names = ArrayList<String>()
                val en = zip.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    if (!e.isDirectory && e.name.startsWith("assets/tilesets/") &&
                        e.name.endsWith(".tsx", true)) names.add(e.name)
                }
                names.sort()
                for (path in names) {
                    val e = zip.getEntry(path) ?: continue
                    val text = try {
                        zip.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) }
                    } catch (_: Throwable) { continue }
                    val tag = Regex("<tileset\\b[^>]*>").find(text)?.value ?: continue
                    val nm = attrs(tag)["name"] ?: ""
                    entries.add(Triple(path, nm, text))
                    if (nm.isNotBlank() && !xmlByName.containsKey(nm)) xmlByName[nm] = text
                }
            }
            if (entries.isEmpty()) return ""
            val orderMatch = blocks.size == entries.size &&
                blocks.indices.count { blocks[it].name.trim() == entries[it].second.trim() } >=
                    (blocks.size * 8) / 10
            val out = LinkedHashMap<Int, List<TsTileProp>>()
            for ((idx, b) in blocks.withIndex()) {
                val xml = if (orderMatch) entries[idx].third
                          else xmlByName[b.name.trim()] ?: continue
                if (b.cols <= 0 || b.rows <= 0 || b.atlasCols <= 0) continue
                val mapped = TileTsProps.parseTilesetXml(xml) { local ->
                    val r = local / b.cols
                    val c = local % b.cols
                    if (local < 0 || r < 0 || r >= b.rows || c < 0 || c >= b.cols) 0
                    else (b.atlasRow + r) * b.atlasCols + c + 1
                }
                for ((id, ps) in mapped) out[id] = ps
            }
            TileTsProps.toJson(out)
        } catch (_: Throwable) {
            ""
        }
    }

    /**
     * 旧地图标签缺原版 TSX 属性时，从原始地图压缩包/自包含 TMX 补读：
     * 找尺寸一致且名字匹配的 TMX，解析各 TSX/内嵌 tileset 的 <tile><properties>；
     * 若拼出的图集布局（尺寸/列/行）与当前地图图集一致，返回属性 JSON 与源分块。
     */
    fun recoverTilePropsFromArchive(
        srcZip: File, mapW: Int, mapH: Int, tabName: String,
        atlasW: Int, atlasH: Int, curCols: Int, curRows: Int,
    ): Pair<String, List<MapTilesetBlock>>? {
        try {
            val cands = ArrayList<Pair<String, RwMapEntry>>()
            ZipFile(srcZip).use { z ->
                val en = z.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    if (e.isDirectory || !e.name.endsWith(".tmx", true)) continue
                    val head = try {
                        z.getInputStream(e).use { ins ->
                            val buf = ByteArray(4096)
                            val n = ins.read(buf)
                            if (n <= 0) "" else String(buf, 0, n, Charsets.UTF_8)
                        }
                    } catch (_: Throwable) { "" }
                    val tag = Regex("<map\\b[^>]*>").find(head)?.value ?: continue
                    val a = attrs(tag)
                    val w = a["width"]?.toIntOrNull() ?: 0
                    val h = a["height"]?.toIntOrNull() ?: 0
                    if (w != mapW || h != mapH) continue
                    val tw = a["tilewidth"]?.toIntOrNull() ?: 20
                    val base = e.name.removePrefix("assets/maps/").removeSuffix(".tmx")
                        .substringAfterLast('/')
                    cands.add(Pair(e.name, RwMapEntry(e.name, base, "", w, h, tw)))
                }
            }
            if (cands.isEmpty()) return null
            fun norm(s: String): String = s.filter { it.isLetterOrDigit() }.lowercase()
            val tn = norm(tabName)
            if (tn.isNotEmpty()) {
                cands.sortByDescending { (_, e) ->
                    val en = norm(e.name)
                    if (en.isNotEmpty() && (tn.startsWith(en.take(4)) || en.startsWith(tn.take(4)))) 1 else 0
                }
            }
            for ((_, entry) in cands) {
                val lv = try { loadLevel(srcZip, entry) } catch (_: Throwable) { continue }
                try {
                    if (lv.tilePropsJson.isBlank()) continue
                    val same = lv.atlas.width == atlasW && lv.atlas.height == atlasH &&
                        lv.cols == curCols && lv.rows == curRows
                    if (!same) continue
                    val blocks = lv.blocks.map {
                        MapTilesetBlock(
                            name = it.name, x = it.x, y = it.y, w = it.w, h = it.h,
                            cols = it.cols, rows = it.rows,
                            atlasCols = it.atlasCols, atlasRow = it.atlasRow,
                            external = it.external || it.base64, base64 = it.base64,
                            tsx = it.tsx, tsxCols = it.tsxCols, tsxRows = it.tsxRows,
                            image = it.image, trans = it.trans,
                            srcMargin = it.srcMargin, srcSpacing = it.srcSpacing,
                        )
                    }
                    return Pair(lv.tilePropsJson, blocks)
                } finally {
                    try { lv.atlas.recycle() } catch (_: Throwable) { }
                }
            }
        } catch (_: Throwable) { }
        return null
    }

    private class Block(
        val ts: TsDef, val bmp: Bitmap, val cols: Int, val rows: Int, val blockRow: Int,
        val tsx: String = "", val tsxCols: Int = 0, val tsxRows: Int = 0,
        val image: String = "", val trans: String = "", val srcMargin: Int = 0, val srcSpacing: Int = 0,
    )

    /** 在 zip/apk 中按主路径或同名文件读取条目; 读不到返回 null. */
    private fun readZipEntryBytes(zipFile: File, primary: String, baseName: String = ""): ByteArray? {
        if (!zipFile.isFile || zipFile.length() <= 0L) return null
        return try {
            ZipFile(zipFile).use { zip ->
                var e = zip.getEntry(primary)
                if (e == null && baseName.isNotEmpty()) {
                    val en = zip.entries()
                    while (en.hasMoreElements()) {
                        val cand = en.nextElement()
                        if (!cand.isDirectory && cand.name.substringAfterLast('/').equals(baseName, true)) {
                            e = cand; break
                        }
                    }
                }
                if (e == null) null else zip.getInputStream(e).use { it.readBytes() }
            }
        } catch (_: Throwable) { null }
    }

    private fun loadTsx(apk: File, source: String, firstgid: Int, fallback: (() -> File?)? = null): TsDef? {
        val base = source.substringAfterLast('/').substringAfterLast('\\')
        val xml = readZipEntryBytes(apk, "assets/tilesets/$source", base)
            ?: fallback?.invoke()?.let { fb -> readZipEntryBytes(fb, "assets/tilesets/$source", base) }
            ?: return null
        val text = String(xml, Charsets.UTF_8)
        val tag = Regex("<tileset\\b[^>]*>").find(text)?.value ?: return null
        val a = attrs(tag)
        val imgTag = Regex("<image\\b[^>]*>").find(text)?.value ?: ""
        val ia = attrs(imgTag)
        return TsDef(
            firstgid, a["name"] ?: "", a["tilewidth"]?.toIntOrNull() ?: 20,
            a["tileheight"]?.toIntOrNull() ?: 20,
            a["margin"]?.toIntOrNull() ?: 0, a["spacing"]?.toIntOrNull() ?: 0,
            a["columns"]?.toIntOrNull() ?: 0, a["tilecount"]?.toIntOrNull() ?: 0,
            ia["source"] ?: "", ia["trans"] ?: "",
            ia["width"]?.toIntOrNull() ?: 0, ia["height"]?.toIntOrNull() ?: 0,
            text,
            embeddedPng(text),
            normalizeTsxPath(source),
        )
    }

    private fun loadTilesetBitmap(apk: File, ts: TsDef, fallback: (() -> File?)? = null): Bitmap? {
        // 内嵌图集优先: 不依赖外部文件, 透明通道已在 PNG 里
        ts.embedded?.let { return decodeTileset(it, ts.trans) }
        if (ts.image.isBlank()) return null
        val base = ts.image.substringAfterLast('/').substringAfterLast('\\')
        val candidates = listOf(
            "assets/tilesets/bitmaps/$base",
            "assets/tilesets/${ts.image}",
        )
        fun fromZip(z: File): ByteArray? {
            if (!z.isFile || z.length() <= 0L) return null
            return try {
                ZipFile(z).use { zip ->
                    var entry = candidates.firstNotNullOfOrNull { zip.getEntry(it) }
                    if (entry == null) {
                        val en = zip.entries()
                        while (en.hasMoreElements()) {
                            val e = en.nextElement()
                            if (!e.isDirectory && e.name.substringAfterLast('/').equals(base, true)) {
                                entry = e; break
                            }
                        }
                    }
                    if (entry == null) null else zip.getInputStream(entry).use { it.readBytes() }
                }
            } catch (_: Throwable) { null }
        }
        val primary = fromZip(apk)
        if (primary != null) return decodeTileset(primary, ts.trans)
        val fb = fallback?.invoke() ?: return null
        val bytes = fromZip(fb) ?: return null
        return decodeTileset(bytes, ts.trans)
    }

    /** 解码图集 PNG, 并把 trans 键控色转成透明(仅外部图集用; 内嵌 PNG 自带 alpha). */
    private fun decodeTileset(bytes: ByteArray, trans: String): Bitmap? {
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val bmp = if (raw.isMutable) raw
                  else raw.copy(Bitmap.Config.ARGB_8888, true).also { raw.recycle() }
        val t = trans.toIntOrNull(16) ?: -1
        if (t >= 0) {
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            var changed = false
            val key = t and 0xFFFFFF
            for (i in px.indices) {
                if ((px[i] and 0xFFFFFF) == key) { px[i] = 0; changed = true }
            }
            if (changed) bmp.setPixels(px, 0, w, 0, 0, w, h)
        }
        return bmp
    }

    private fun attrs(tag: String): Map<String, String> {
        val out = HashMap<String, String>()
        Regex("([A-Za-z_:][-A-Za-z0-9_:.]*)=\"([^\"]*)\"").findAll(tag).forEach {
            out[it.groupValues[1]] = it.groupValues[2]
        }
        return out
    }
}
