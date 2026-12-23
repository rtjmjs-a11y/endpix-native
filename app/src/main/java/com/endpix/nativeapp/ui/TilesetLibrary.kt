package com.endpix.nativeapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 地块库条目: 内置持久化储存的一张地块集块(裁剪后的 PNG + 网格/属性元数据). */
data class LibraryTileset(
    val id: String,
    val name: String,
    val tileW: Int,
    val tileH: Int,
    val margin: Int,
    val spacing: Int,
    val cols: Int,
    val rows: Int,
    val pngFile: String,
    val tilePropsJson: String = "",
    val customTilePropsJson: String = "",
    val createdAt: Long = 0L,
    val base64: Boolean = false,
)

/** 全局地块库存储: filesDir/tileset_library/library.json + lib_<id>.png. */
object TilesetLibrary {
    private const val DIR_NAME = "tileset_library"
    private const val META_NAME = "library.json"

    fun dir(ctx: Context): File = File(ctx.filesDir, DIR_NAME).apply { mkdirs() }
    fun metaFile(ctx: Context): File = File(dir(ctx), META_NAME)
    fun pngFile(ctx: Context, e: LibraryTileset): File = File(dir(ctx), e.pngFile)

    fun load(ctx: Context): List<LibraryTileset> {
        val f = metaFile(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            val out = ArrayList<LibraryTileset>(arr.length())
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val id = j.optString("id", "")
                val png = j.optString("png", "")
                val cols = j.optInt("cols", 0)
                val rows = j.optInt("rows", 0)
                val tw = j.optInt("tw", 0)
                val th = j.optInt("th", 0)
                if (id.isBlank() || png.isBlank() || cols <= 0 || rows <= 0 || tw <= 0 || th <= 0) continue
                out.add(LibraryTileset(
                    id = id,
                    name = j.optString("name", ""),
                    tileW = tw, tileH = th,
                    margin = j.optInt("margin", 0),
                    spacing = j.optInt("spacing", 0),
                    cols = cols, rows = rows,
                    pngFile = png,
                    tilePropsJson = j.optString("props", ""),
                    customTilePropsJson = j.optString("cprops", ""),
                    createdAt = j.optLong("at", 0L),
                    base64 = j.optBoolean("b64", false),
                ))
            }
            out
        } catch (_: Throwable) { emptyList() }
    }

    fun saveList(ctx: Context, list: List<LibraryTileset>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("name", e.name)
                put("tw", e.tileW); put("th", e.tileH)
                put("margin", e.margin); put("spacing", e.spacing)
                put("cols", e.cols); put("rows", e.rows)
                put("png", e.pngFile)
                put("props", e.tilePropsJson)
                put("cprops", e.customTilePropsJson)
                put("at", e.createdAt)
                if (e.base64) put("b64", true)
            })
        }
        try { metaFile(ctx).writeText(arr.toString(), Charsets.UTF_8) } catch (_: Throwable) { }
    }

    fun add(
        ctx: Context,
        name: String,
        tileW: Int, tileH: Int,
        margin: Int, spacing: Int,
        cols: Int, rows: Int,
        pngBytes: ByteArray,
        tilePropsJson: String = "",
        customTilePropsJson: String = "",
        base64: Boolean = false,
    ): LibraryTileset? {
        return try {
            val list = load(ctx).toMutableList()
            val id = "l" + System.currentTimeMillis().toString(36) + "_" + (list.size + 1)
            val fn = "lib_$id.png"
            File(dir(ctx), fn).writeBytes(pngBytes)
            val e = LibraryTileset(
                id = id, name = name,
                tileW = tileW, tileH = tileH,
                margin = margin, spacing = spacing,
                cols = cols, rows = rows,
                pngFile = fn,
                tilePropsJson = tilePropsJson,
                customTilePropsJson = customTilePropsJson,
                createdAt = System.currentTimeMillis(),
                base64 = base64,
            )
            list.add(0, e)
            saveList(ctx, list)
            e
        } catch (_: Throwable) { null }
    }

    fun decode(ctx: Context, e: LibraryTileset): Bitmap? = try {
        BitmapFactory.decodeFile(pngFile(ctx, e).absolutePath)
    } catch (_: Throwable) { null }

    /** 把当前地图选中的地块集块裁剪后存入地块库(含属性). 返回成功存入数量. */
    fun saveCurrentMapBlocks(ctx: Context, indices: List<Int>): Int {
        val hub = MapHub
        val atlas = hub.tileset ?: return 0
        val tw = hub.tsTileW
        val th = hub.tsTileH
        val margin = hub.tsMargin
        val spacing = hub.tsSpacing
        if (tw <= 0 || th <= 0) return 0
        var saved = 0
        for (idx in indices.distinct()) {
            val b = hub.tilesetBlocks.getOrNull(idx) ?: continue
            if (b.cols <= 0 || b.rows <= 0 || b.w <= 0 || b.h <= 0) continue
            if (b.x < 0 || b.y < 0 || b.x + b.w > atlas.width || b.y + b.h > atlas.height) continue
            val crop = try {
                Bitmap.createBitmap(atlas, b.x, b.y, b.w, b.h)
            } catch (_: Throwable) { continue }
            val ids = hub.tilingBlockIds(b)
            val pMap = HashMap<Int, List<TsTileProp>>()
            val cMap = HashMap<Int, List<TsTileProp>>()
            val n = minOf(ids.size, b.cols * b.rows)
            for (k in 0 until n) {
                val gid = ids[k]
                hub.tsTileProps[gid]?.let { pMap[k + 1] = it }
                hub.tsCustomTileProps[gid]?.let { cMap[k + 1] = it }
            }
            val bos = java.io.ByteArrayOutputStream()
            val ok = try { crop.compress(Bitmap.CompressFormat.PNG, 100, bos) } catch (_: Throwable) { false }
            if (crop !== atlas) try { crop.recycle() } catch (_: Throwable) { }
            if (!ok) continue
            val name = b.name.ifBlank {
                i18n("地块集 ${idx + 1}", "Tileset ${idx + 1}", "Set ubin ${idx + 1}", "Набор плиток ${idx + 1}")
            }
            val e = add(
                ctx, name, tw, th, margin, spacing, b.cols, b.rows, bos.toByteArray(),
                TileTsProps.toJson(pMap), TileTsProps.toJson(cMap), b.isBase64Block
            )
            if (e != null) saved++
        }
        return saved
    }

    fun remove(ctx: Context, id: String) {
        try {
            val list = load(ctx)
            val hit = list.firstOrNull { it.id == id }
            val next = list.filter { it.id != id }
            saveList(ctx, next)
            if (hit != null) {
                try { pngFile(ctx, hit).delete() } catch (_: Throwable) { }
            }
        } catch (_: Throwable) { }
    }
}
