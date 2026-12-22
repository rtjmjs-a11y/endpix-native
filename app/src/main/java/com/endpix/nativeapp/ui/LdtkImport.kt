package com.endpix.nativeapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** LDtk 地块集定义(只读导入用). */
data class LdtkTilesetDef(
    val uid: Int,
    val identifier: String,
    val pxWid: Int,
    val pxHei: Int,
    val grid: Int,
    val padding: Int,
    val spacing: Int,
    val cols: Int,
    val rows: Int,
    val imageName: String,
    val relPath: String,
)

/** 一个 LDtk 地块层(已换算成我们 MapDoc 的 tile id: row*cols+col+1, 0=空). */
data class LdtkLayerData(
    val name: String,
    val visible: Boolean,
    val opacity: Float,
    val ids: IntArray,
    val flipped: Int,
)

data class LdtkLevelData(
    val identifier: String,
    val wTiles: Int,
    val hTiles: Int,
    val tileW: Int,
    val tileH: Int,
    val layers: List<LdtkLayerData>,
    val tileset: LdtkTilesetDef?,
    val unsupported: String? = null,
    val image: Bitmap? = null,
)

data class LdtkProjectData(
    val fileName: String,
    val levels: List<LdtkLevelData>,
    val warnings: List<String>,
)

/** 文件夹导入时的一个可选项: 项目文件 + 关卡(已带地块集位图). */
data class LdtkChoice(val project: String, val level: LdtkLevelData)

/**
 * LDtk 项目(.ldtk) 解析: 只读格式规范自行实现, 不依赖/复制 LDtk 源码.
 * 支持单地块集关卡: Tiles 层 + AutoLayer 层(按生成结果导入); IntGrid/Entities 层跳过.
 * 地块图像不内嵌(除内置图标), 由用户另外选择 PNG.
 */
object LdtkImport {
    const val MAX_SIDE = 2048
    var pending: LdtkProjectData? = null
    var selected: LdtkLevelData? = null
    var choices: List<LdtkChoice> = emptyList()
    var onPickTileset: (() -> Unit)? = null
    var onStartImport: (() -> Unit)? = null

    fun loadBitmap(ctx: Context, uri: Uri): Bitmap? = try {
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            val opt = BitmapFactory.Options()
            opt.inPreferredConfig = Bitmap.Config.ARGB_8888
            BitmapFactory.decodeStream(ins, null, opt)
        }
    } catch (_: Throwable) { null }

    fun parse(ctx: Context, uri: Uri, fileName: String): LdtkProjectData {
        val text = ctx.contentResolver.openInputStream(uri)?.use { ins ->
            val buf = java.io.ByteArrayOutputStream()
            val tmp = ByteArray(1 shl 16)
            var total = 0L
            while (true) {
                val r = ins.read(tmp)
                if (r <= 0) break
                total += r
                if (total > 64L * 1024 * 1024) throw IllegalStateException(i18n("ldtk 文件过大"))
                buf.write(tmp, 0, r)
            }
            buf.toString("UTF-8")
        } ?: throw IllegalStateException(i18n("无法读取文件"))
        return parseText(text, fileName)
    }

    fun parseText(text: String, fileName: String): LdtkProjectData {
        val root = JSONObject(text)
        val warnings = ArrayList<String>()
        val defs = root.optJSONObject("defs")
        val tsMap = LinkedHashMap<Int, LdtkTilesetDef>()
        defs?.optJSONArray("tilesets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                // 内置图标图集没有磁盘图片, 不支持
                val embed = o.optString("embedAtlas", "")
                if (embed.isNotEmpty()) continue
                val uid = o.optInt("uid", -1)
                if (uid < 0) continue
                val grid = o.optInt("tileGridSize", 0).let { if (it > 0) it else 16 }
                val pad = o.optInt("padding", 0).coerceAtLeast(0)
                val sp = o.optInt("spacing", 0).coerceAtLeast(0)
                val pxW = o.optInt("pxWid", 0)
                val pxH = o.optInt("pxHei", 0)
                if (pxW <= 0 || pxH <= 0) continue
                val cols = o.optInt("__cWid", 0).let {
                    if (it > 0) it else ((pxW - 2 * pad + sp) / (grid + sp)).coerceAtLeast(1)
                }
                val rows = o.optInt("__cHei", 0).let {
                    if (it > 0) it else ((pxH - 2 * pad + sp) / (grid + sp)).coerceAtLeast(1)
                }
                val rel = o.optString("relPath", "")
                val img = rel.substringAfterLast('/').substringAfterLast('\\')
                tsMap[uid] = LdtkTilesetDef(
                    uid, o.optString("identifier", "tileset"), pxW, pxH,
                    grid, pad, sp, cols, rows, img, rel
                )
            }
        }

        val levelsArr = root.optJSONArray("levels") ?: JSONArray()
        val levels = ArrayList<LdtkLevelData>()
        for (i in 0 until levelsArr.length()) {
            val lv = levelsArr.optJSONObject(i) ?: continue
            val id = lv.optString("identifier", "Level ${i + 1}")
            val layerArr = lv.optJSONArray("layerInstances")
            if (layerArr == null) {
                levels.add(
                    LdtkLevelData(id, 0, 0, 0, 0, emptyList(), null,
                        i18n("外部关卡(.ldtkl)暂不支持，请保存为内嵌关卡"))
                )
                continue
            }

            // 先收集所有地块层
            data class Raw(
                val name: String, val visible: Boolean, val opacity: Float,
                val tiles: JSONArray, val tsUid: Int, val grid: Int,
            )
            val raws = ArrayList<Raw>()
            var intGridSkipped = 0
            var entitySkipped = 0
            for (li in 0 until layerArr.length()) {
                val o = layerArr.optJSONObject(li) ?: continue
                val type = o.optString("__type", "")
                if (type == "IntGrid") { intGridSkipped++; continue }
                if (type == "Entities") { entitySkipped++; continue }
                if (type != "Tiles" && type != "AutoLayer") continue
                val tiles = if (type == "Tiles") o.optJSONArray("gridTiles")
                            else o.optJSONArray("autoLayerTiles")
                if (tiles == null || tiles.length() == 0) continue
                val tsUid = o.optInt("__tilesetDefUid", -1)
                val grid = o.optInt("__gridSize", 0).let { if (it > 0) it else tsMap[tsUid]?.grid ?: 16 }
                raws.add(
                    Raw(
                        o.optString("__identifier",
                            o.optString("identifier", i18n("层${li + 1}", "Layer ${li + 1}", "Lapisan ${li + 1}", "Слой ${li + 1}"))),
                        o.optBoolean("visible", true),
                        o.optDouble("__opacity", 1.0).toFloat().coerceIn(0f, 1f),
                        tiles, tsUid, grid
                    )
                )
            }
            if (intGridSkipped > 0) warnings.add(
                i18n("$id: 跳过 $intGridSkipped 个 IntGrid 层",
                    "$id: skipped $intGridSkipped IntGrid layers", "$id: $intGridSkipped lapisan IntGrid dilewati", "$id: пропускаются $intGridSkipped слои IntGrid."))
            if (entitySkipped > 0) warnings.add(
                i18n("$id: 跳过 $entitySkipped 个实体层",
                    "$id: skipped $entitySkipped entity layers", "$id: $entitySkipped lapisan entitas dilewati", "$id: пропущены $entitySkipped слои объектов."))

            if (raws.isEmpty()) {
                levels.add(LdtkLevelData(id, 0, 0, 0, 0, emptyList(), null, i18n("没有可导入的地块层")))
                continue
            }
            val used = raws.map { it.tsUid }.distinct()
            if (used.size > 1) {
                levels.add(LdtkLevelData(id, 0, 0, 0, 0, emptyList(), null,
                    i18n("关卡使用 ${used.size} 个地块集（暂支持单个）",
                        "Level uses ${used.size} tilesets (only one is supported)",
                        "Level menggunakan ${used.size} set ubin (hanya satu yang didukung)", "На уровне используются наборы плиток ${used.size} (поддерживается только один)")))
                continue
            }
            val def = tsMap[used[0]]
            if (def == null) {
                levels.add(LdtkLevelData(id, 0, 0, 0, 0, emptyList(), null,
                    i18n("地块集定义缺失或为内置图集")))
                continue
            }
            val badGrid = raws.firstOrNull { it.grid != def.grid }
            if (badGrid != null) {
                levels.add(LdtkLevelData(id, 0, 0, 0, 0, emptyList(), null,
                    i18n("层 ${badGrid.name} 的网格 ${badGrid.grid}px 与图集 ${def.grid}px 不一致",
                        "Layer ${badGrid.name} grid ${badGrid.grid}px does not match atlas ${def.grid}px",
                        "Kisi lapisan ${badGrid.name} ${badGrid.grid}px tidak cocok dengan atlas ${def.grid}px", "Сетка слоя ${badGrid.name} ${badGrid.grid}px не соответствует атласу ${def.grid}px")))
                continue
            }

            var w = lv.optInt("__cWid", 0)
            var h = lv.optInt("__cHei", 0)
            if (w <= 0) w = (lv.optInt("pxWid", 0) / def.grid).coerceAtLeast(1)
            if (h <= 0) h = (lv.optInt("pxHei", 0) / def.grid).coerceAtLeast(1)
            w = w.coerceIn(1, 8192)
            h = h.coerceIn(1, 8192)
            if (w > MAX_SIDE || h > MAX_SIDE) {
                levels.add(LdtkLevelData(id, w, h, def.grid, def.grid, emptyList(), null,
                    i18n("关卡 ${w}×${h} 超过导入上限 ${MAX_SIDE}×${MAX_SIDE}",
                        "Level ${w}×${h} exceeds the import limit ${MAX_SIDE}×${MAX_SIDE}",
                        "Level ${w}×${h} melebihi batas impor ${MAX_SIDE}×${MAX_SIDE}", "Уровень ${w}×${h} превышает лимит импорта ${MAX_SIDE}×${MAX_SIDE}")))
                continue
            }

            val outLayers = ArrayList<LdtkLayerData>()
            var flippedTotal = 0
            for (r in raws) {
                val ids = IntArray(w * h)
                for (ti in 0 until r.tiles.length()) {
                    val to = r.tiles.optJSONObject(ti) ?: continue
                    val px = to.optJSONArray("px") ?: continue
                    val src = to.optJSONArray("src") ?: continue
                    val gx = px.optInt(0, -1) / def.grid
                    val gy = px.optInt(1, -1) / def.grid
                    if (gx < 0 || gy < 0 || gx >= w || gy >= h) continue
                    val col = (src.optInt(0, 0) - def.padding) / (def.grid + def.spacing)
                    val row = (src.optInt(1, 0) - def.padding) / (def.grid + def.spacing)
                    if (col < 0 || row < 0 || col >= def.cols || row >= def.rows) continue
                    ids[gy * w + gx] = row * def.cols + col + 1
                    if (to.optInt("f", 0) != 0) flippedTotal++
                }
                outLayers.add(LdtkLayerData(r.name, r.visible, r.opacity, ids, 0))
            }
            if (flippedTotal > 0) warnings.add(
                i18n("$id: $flippedTotal 个翻转地块按未翻转导入",
                    "$id: $flippedTotal flipped tiles imported unflipped",
                    "$id: $flippedTotal ubin terbalik diimpor tanpa dibalik", "$id: $flippedTotal перевернутые плитки, импортированные в неперевернутом виде"))
            if (outLayers.size > 8) warnings.add(
                i18n("$id: 地块层 ${outLayers.size} 个，只导入前 8 层",
                    "$id: ${outLayers.size} tile layers, only the first 8 were imported",
                    "$id: ${outLayers.size} lapisan ubin, hanya 8 pertama diimpor", "$id: ${outLayers.size} слоев тайлов, импортированы только первые 8"))

            levels.add(
                LdtkLevelData(
                    id, w, h, def.grid, def.grid,
                    outLayers.take(8), def, null
                )
            )
        }
        if (levels.isEmpty()) throw IllegalStateException(i18n("项目里没有关卡"))
        return LdtkProjectData(fileName, levels, warnings)
    }
}
