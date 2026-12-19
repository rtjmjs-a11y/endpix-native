package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 轻量 TMX 缩略图预览:
 *  - 没有 _map.png 时直接从 TMX + 地块集图片按第一张可见层(优先 Ground)采样渲染;
 *  - 只解析 map/layer/tileset 必要字段, 不构建完整图集, 也不修改任何数据;
 *  - resolver(baseDir, relPath) 返回 (文件字节, 实际解析到的相对路径), 供 ZIP/文件夹/APK 复用.
 */
object TmxPreview {
    private data class TsInfo(
        val firstgid: Int,
        val tileW: Int,
        val tileH: Int,
        val margin: Int,
        val spacing: Int,
        val cols: Int,
        val rows: Int,
        val bmp: Bitmap,
        val trans: Int?,
    )

    private fun attrs(tag: String): Map<String, String> {
        val out = HashMap<String, String>()
        Regex("([A-Za-z0-9_:-]+)\\s*=\\s*\"([^\"]*)\"").findAll(tag).forEach {
            out[it.groupValues[1]] = it.groupValues[2]
        }
        return out
    }

    private fun dirOf(path: String): String {
        val p = path.replace('\\', '/')
        val i = p.lastIndexOf('/')
        return if (i < 0) "" else p.substring(0, i)
    }

    /** 规范化 baseDir + relPath, 处理 ./ .. 与重复斜杠; 不越过根. */
    fun joinPath(baseDir: String, relPath: String): String {
        val rel = relPath.replace('\\', '/')
        val raw = if (rel.startsWith("/")) rel.trimStart('/') else
            if (baseDir.isBlank()) rel else baseDir.replace('\\', '/').trimEnd('/') + "/" + rel
        val out = ArrayList<String>()
        for (seg in raw.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                else -> out.add(seg)
            }
        }
        return out.joinToString("/")
    }

    private fun parsePngProperty(xml: String, propName: String): ByteArray? {
        val re = Regex(
            "(?s)<property\\b[^>]*name\\s*=\\s*\"" + Regex.escape(propName) + "\"[^>]*>(.*?)</property>"
        )
        val m = re.find(xml) ?: return null
        val b64 = m.groupValues[1].filterNot { it.isWhitespace() }
        if (b64.isEmpty()) return null
        return try { Base64.decode(b64, Base64.DEFAULT) } catch (_: Throwable) { null }
    }

    private fun parseTsx(
        xml: String,
        firstgid: Int,
        baseDir: String,
        resolver: (String, String) -> Pair<ByteArray, String>?,
    ): TsInfo? {
        val tag = Regex("<tileset\\b[^>]*>").find(xml)?.value ?: return null
        val a = attrs(tag)
        val tw = a["tilewidth"]?.toIntOrNull() ?: 20
        val th = a["tileheight"]?.toIntOrNull() ?: tw
        val margin = a["margin"]?.toIntOrNull() ?: 0
        val spacing = a["spacing"]?.toIntOrNull() ?: 0
        val imgTag = Regex("<image\\b[^>]*>").find(xml)?.value ?: ""
        val ia = attrs(imgTag)
        val transStr = ia["trans"] ?: a["trans"]
        val trans = try {
            if (transStr.isNullOrBlank()) null else transStr.trim().removePrefix("#").toInt(16) and 0xFFFFFF
        } catch (_: Throwable) { null }
        var bmp: Bitmap? = null
        // 内嵌 PNG 优先(自包含模板 TMX/TSX)
        val embedded = parsePngProperty(xml, "embedded_png")
        if (embedded != null) {
            bmp = try { BitmapFactory.decodeByteArray(embedded, 0, embedded.size) } catch (_: Throwable) { null }
        }
        if (bmp == null) {
            val imgSrc = ia["source"] ?: ""
            if (imgSrc.isNotBlank()) {
                val found = resolver(baseDir, imgSrc)
                if (found != null) {
                    bmp = try { BitmapFactory.decodeByteArray(found.first, 0, found.first.size) } catch (_: Throwable) { null }
                }
            }
        }
        val img = bmp ?: return null
        var cols = a["columns"]?.toIntOrNull() ?: 0
        if (cols <= 0) cols = ((img.width - 2 * margin + spacing) / max(1, tw + spacing)).coerceAtLeast(1)
        val rows = ((img.height - 2 * margin + spacing) / max(1, th + spacing)).coerceAtLeast(1)
        return TsInfo(firstgid, tw, th, margin, spacing, cols, rows, img, trans)
    }

    /**
     * 生成 TMX 轻量预览.
     * @param mapRel TMX 相对路径(用于解析相对地块集路径)
     * @param mapBytes TMX 原始 XML 字节
     * @param resolver (baseDir, relPath) -> (字节, 实际路径); 解析失败返回 null
     */
    fun render(
        mapRel: String,
        mapBytes: ByteArray,
        resolver: (String, String) -> Pair<ByteArray, String>?,
        maxSide: Int = 112,
    ): Bitmap? {
        if (mapBytes.isEmpty()) return null
        val xml = try { String(mapBytes, Charsets.UTF_8) } catch (_: Throwable) { return null }
        val mapTag = Regex("<map\\b[^>]*>").find(xml)?.value ?: return null
        val ma = attrs(mapTag)
        val mw = ma["width"]?.toIntOrNull() ?: 0
        val mh = ma["height"]?.toIntOrNull() ?: 0
        val tileW = ma["tilewidth"]?.toIntOrNull() ?: 20
        val tileH = ma["tileheight"]?.toIntOrNull() ?: tileW
        if (mw <= 0 || mh <= 0 || tileW <= 0 || tileH <= 0) return null
        if (mw.toLong() * mh > 4_000_000L) return null

        val mapDir = dirOf(mapRel)
        val tilesets = ArrayList<TsInfo>()
        Regex("(?s)<tileset\\b([^>]*?)(?:/>|>(.*?)</tileset>)").findAll(xml).forEach { m ->
            val a = attrs(m.groupValues[1])
            val firstgid = a["firstgid"]?.toIntOrNull() ?: return@forEach
            val src = a["source"]
            val ts = if (!src.isNullOrBlank()) {
                val found = resolver(mapDir, src) ?: return@forEach
                val tsXml = try { String(found.first, Charsets.UTF_8) } catch (_: Throwable) { return@forEach }
                parseTsx(tsXml, firstgid, dirOf(found.second), resolver)
            } else {
                val body = m.groupValues[2] ?: ""
                // 内联 tileset: 把外层属性与 body 合成一段可解析 XML
                val synthetic = "<tileset " + m.groupValues[1].trim().removeSuffix("/") + ">" + body + "</tileset>"
                parseTsx(synthetic, firstgid, mapDir, resolver)
            }
            if (ts != null) tilesets.add(ts)
        }
        if (tilesets.isEmpty()) return null
        tilesets.sortBy { it.firstgid }

        // 选第一张可见且有 base64 数据的 tile 层, 优先 Ground
        var chosenName: String? = null
        var chosenIds: IntArray? = null
        Regex("(?s)<layer\\b([^>]*)>(.*?)</layer>").findAll(xml).forEach { m ->
            if (chosenIds != null) return@forEach
            val la = attrs(m.groupValues[1])
            if (la["visible"] == "0") return@forEach
            val dataTag = Regex("(?s)<data\\b([^>]*)>(.*?)</data>").find(m.groupValues[2]) ?: return@forEach
            val da = attrs(dataTag.groupValues[1])
            if ((da["encoding"] ?: "") != "base64") return@forEach
            val lw = la["width"]?.toIntOrNull() ?: mw
            val lh = la["height"]?.toIntOrNull() ?: mh
            val bin0 = try {
                Base64.decode(dataTag.groupValues[2].filterNot { it.isWhitespace() }, Base64.DEFAULT)
            } catch (_: Throwable) { return@forEach }
            val bin = try {
                when ((da["compression"] ?: "").lowercase()) {
                    "gzip" -> GZIPInputStream(ByteArrayInputStream(bin0)).use { it.readBytes() }
                    "zlib" -> InflaterInputStream(ByteArrayInputStream(bin0)).use { it.readBytes() }
                    else -> bin0
                }
            } catch (_: Throwable) { return@forEach }
            val n = bin.size / 4
            if (n <= 0) return@forEach
            val gids = IntArray(mw * mh)
            val useW = min(mw, lw)
            val useH = min(mh, lh)
            for (y in 0 until useH) {
                for (x in 0 until useW) {
                    val idx = (y * lw + x) * 4
                    if (idx + 3 >= bin.size) continue
                    val g = (bin[idx].toInt() and 0xFF) or
                        ((bin[idx + 1].toInt() and 0xFF) shl 8) or
                        ((bin[idx + 2].toInt() and 0xFF) shl 16) or
                        ((bin[idx + 3].toInt() and 0xFF) shl 24)
                    gids[y * mw + x] = g and 0x1FFFFFFF
                }
            }
            val nm = (la["name"] ?: "").trim()
            if (nm.equals("Ground", true)) {
                chosenName = nm
                chosenIds = gids
            } else if (chosenIds == null) {
                chosenName = nm
                chosenIds = gids
            }
        }
        var ids = chosenIds ?: return null
        // 若第一层不是 Ground 但后面有 Ground, 上面循环会停在第一层? 这里改为重新优先找一次 Ground
        if (chosenName == null || !chosenName.equals("Ground", true)) {
            Regex("(?s)<layer\\b([^>]*)>(.*?)</layer>").findAll(xml).forEach { m ->
                val la = attrs(m.groupValues[1])
                val nm = (la["name"] ?: "").trim()
                if (!nm.equals("Ground", true)) return@forEach
                val dataTag = Regex("(?s)<data\\b([^>]*)>(.*?)</data>").find(m.groupValues[2]) ?: return@forEach
                val da = attrs(dataTag.groupValues[1])
                if ((da["encoding"] ?: "") != "base64") return@forEach
                val lw = la["width"]?.toIntOrNull() ?: mw
                val lh = la["height"]?.toIntOrNull() ?: mh
                val bin0 = try {
                    Base64.decode(dataTag.groupValues[2].filterNot { it.isWhitespace() }, Base64.DEFAULT)
                } catch (_: Throwable) { return@forEach }
                val bin = try {
                    when ((da["compression"] ?: "").lowercase()) {
                        "gzip" -> GZIPInputStream(ByteArrayInputStream(bin0)).use { it.readBytes() }
                        "zlib" -> InflaterInputStream(ByteArrayInputStream(bin0)).use { it.readBytes() }
                        else -> bin0
                    }
                } catch (_: Throwable) { return@forEach }
                val g2 = IntArray(mw * mh)
                val useW = min(mw, lw); val useH = min(mh, lh)
                for (y in 0 until useH) {
                    for (x in 0 until useW) {
                        val idx = (y * lw + x) * 4
                        if (idx + 3 >= bin.size) continue
                        val g = (bin[idx].toInt() and 0xFF) or
                            ((bin[idx + 1].toInt() and 0xFF) shl 8) or
                            ((bin[idx + 2].toInt() and 0xFF) shl 16) or
                            ((bin[idx + 3].toInt() and 0xFF) shl 24)
                        g2[y * mw + x] = g and 0x1FFFFFFF
                    }
                }
                ids = g2
            }
        }

        val mapPxW = mw * tileW
        val mapPxH = mh * tileH
        if (mapPxW <= 0 || mapPxH <= 0) return null
        val scale = min(1f, maxSide.toFloat() / max(mapPxW, mapPxH))
        val bw = max(1, (mapPxW * scale).roundToInt())
        val bh = max(1, (mapPxH * scale).roundToInt())
        val out = IntArray(bw * bh)
        var drawn = 0
        for (oy in 0 until bh) {
            val py = ((oy + 0.5f) * mapPxH / bh).toInt().coerceIn(0, mapPxH - 1)
            val ty = py / tileH
            val inY = py - ty * tileH
            for (ox in 0 until bw) {
                val px = ((ox + 0.5f) * mapPxW / bw).toInt().coerceIn(0, mapPxW - 1)
                val tx = px / tileW
                val gid = ids[ty * mw + tx]
                if (gid <= 0) continue
                var ts: TsInfo? = null
                for (t in tilesets) if (gid >= t.firstgid) ts = t else break
                val t = ts ?: continue
                val local = gid - t.firstgid
                if (local < 0) continue
                val col = local % t.cols
                val row = local / t.cols
                if (row >= t.rows) continue
                val inX = px - tx * tileW
                val sx = t.margin + col * (t.tileW + t.spacing) + (inX * t.tileW / tileW).coerceIn(0, t.tileW - 1)
                val sy = t.margin + row * (t.tileH + t.spacing) + (inY * t.tileH / tileH).coerceIn(0, t.tileH - 1)
                if (sx < 0 || sy < 0 || sx >= t.bmp.width || sy >= t.bmp.height) continue
                val c = try { t.bmp.getPixel(sx, sy) } catch (_: Throwable) { 0 }
                val a = (c ushr 24) and 0xFF
                if (a < 8) continue
                if (t.trans != null && (c and 0xFFFFFF) == t.trans) continue
                out[oy * bw + ox] = c
                drawn++
            }
        }
        if (drawn <= 0) return null
        return try {
            Bitmap.createBitmap(out, bw, bh, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) { null }
    }
}
