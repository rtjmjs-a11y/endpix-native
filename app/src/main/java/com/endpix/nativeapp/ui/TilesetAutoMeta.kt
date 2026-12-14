package com.endpix.nativeapp.ui

import org.json.JSONArray
import org.json.JSONObject

/**
 * 地块集自动拼接(宏瓷砖/AutoTile)元数据 —— 为「集成地块集 + 自动平铺」做地基(pn372).
 *
 * 数据来源:
 *  - Tiled TSX/TMX 的 <wangsets>: 每个 wangset 由若干 wangcolor(0..N) 组成,
 *    每块瓦片用 8 个颜色索引描述「4 角 + 4 边」的匹配需求(wangid, 0=无颜色);
 *  - Tiled 旧版 <terraintypes>/<terrain>: 地形名 + 代表瓦片(这里只保留列表供后续使用);
 *  - 宏瓷砖(MacroTile): 一块逻辑瓦片由 w×h 个格组成(门/建筑等多格图案), 目前只有数据模型,
 *    具体来源格式(TSX 属性/编辑器内定义)后续接入.
 *
 * 存法: 每个地图标签一条 JSON(MapTabInfo.autoJson), 与 blocksJson(图集分块)并列,
 * 不进入原生 EPM 文件 —— 引擎暂时不消费, 等做笔刷自动换块时再下发.
 */
data class WangColorMeta(
    val index: Int,          // 1-based, wangid 里引用的颜色号
    val name: String,
    val color: String,       // "#rrggbb"
    val tile: Int,           // 代表瓦片(可为 -1)
)

data class WangTileMeta(
    val tileId: Int,         // 图集内 1-based tile id
    val wangId: IntArray,    // 8 个值: 角/边交替(Tiled 顺序)
)

data class WangSetMeta(
    val name: String,
    val type: Int,           // 0=corner 1=edge 2=mixed
    val tile: Int,
    val colors: List<WangColorMeta>,
    val tiles: List<WangTileMeta>,
)

/** 旧版地形集(terraintypes)条目: 名字 + 代表瓦片. */
data class TerrainDefMeta(val name: String, val tile: Int)

/** 宏瓷砖: 逻辑瓦片占 w×h 格; anchorX/Y 为锚点格(默认 0,0). */
data class MacroTileMeta(val tileId: Int, val wCells: Int, val hCells: Int, val anchorX: Int = 0, val anchorY: Int = 0)

data class TilesetAutoMeta(
    val wangSets: List<WangSetMeta> = emptyList(),
    val terrains: List<TerrainDefMeta> = emptyList(),
    val macros: List<MacroTileMeta> = emptyList(),
) {
    val isEmpty: Boolean get() = wangSets.isEmpty() && terrains.isEmpty() && macros.isEmpty()

    fun toJson(): String {
        if (isEmpty) return ""
        val o = JSONObject()
        if (wangSets.isNotEmpty()) {
            val arr = JSONArray()
            for (ws in wangSets) {
                val w = JSONObject()
                w.put("name", ws.name)
                w.put("type", ws.type)
                w.put("tile", ws.tile)
                val cs = JSONArray()
                for (c in ws.colors) {
                    cs.put(JSONObject()
                        .put("i", c.index).put("n", c.name)
                        .put("c", c.color).put("t", c.tile))
                }
                w.put("colors", cs)
                val ts = JSONArray()
                for (t in ws.tiles) {
                    ts.put(JSONObject()
                        .put("id", t.tileId)
                        .put("w", JSONArray(t.wangId.toList())))
                }
                w.put("tiles", ts)
                arr.put(w)
            }
            o.put("wangsets", arr)
        }
        if (terrains.isNotEmpty()) {
            val arr = JSONArray()
            for (t in terrains) arr.put(JSONObject().put("n", t.name).put("t", t.tile))
            o.put("terrains", arr)
        }
        if (macros.isNotEmpty()) {
            val arr = JSONArray()
            for (m in macros) arr.put(JSONObject()
                .put("id", m.tileId).put("w", m.wCells)
                .put("h", m.hCells).put("ax", m.anchorX).put("ay", m.anchorY))
            o.put("macros", arr)
        }
        return o.toString()
    }

    companion object {
        fun fromJson(raw: String?): TilesetAutoMeta {
            if (raw.isNullOrBlank()) return TilesetAutoMeta()
            return try {
                val o = JSONObject(raw)
                val wang = ArrayList<WangSetMeta>()
                o.optJSONArray("wangsets")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val w = arr.getJSONObject(i)
                        val colors = ArrayList<WangColorMeta>()
                        w.optJSONArray("colors")?.let { cs ->
                            for (j in 0 until cs.length()) {
                                val c = cs.getJSONObject(j)
                                colors.add(WangColorMeta(
                                    c.optInt("i", j + 1), c.optString("n"),
                                    c.optString("c"), c.optInt("t", -1)
                                ))
                            }
                        }
                        val tiles = ArrayList<WangTileMeta>()
                        w.optJSONArray("tiles")?.let { ts ->
                            for (j in 0 until ts.length()) {
                                val t = ts.getJSONObject(j)
                                val ids = t.optJSONArray("w") ?: JSONArray()
                                val wa = IntArray(ids.length())
                                for (k in wa.indices) wa[k] = ids.optInt(k)
                                tiles.add(WangTileMeta(t.optInt("id"), wa))
                            }
                        }
                        wang.add(WangSetMeta(
                            w.optString("name"), w.optInt("type"), w.optInt("tile", -1),
                            colors, tiles
                        ))
                    }
                }
                val terrains = ArrayList<TerrainDefMeta>()
                o.optJSONArray("terrains")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val t = arr.getJSONObject(i)
                        terrains.add(TerrainDefMeta(t.optString("n"), t.optInt("t", -1)))
                    }
                }
                val macros = ArrayList<MacroTileMeta>()
                o.optJSONArray("macros")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val m = arr.getJSONObject(i)
                        macros.add(MacroTileMeta(
                            m.optInt("id"), m.optInt("w", 1), m.optInt("h", 1),
                            m.optInt("ax"), m.optInt("ay")
                        ))
                    }
                }
                TilesetAutoMeta(wang, terrains, macros)
            } catch (_: Throwable) {
                TilesetAutoMeta()
            }
        }

        /**
         * 解析一段 TSX 或 TMX 内联 <tileset> 的 XML 里的 wangsets / terraintypes.
         *
         * @param xml      该 tileset 的完整 XML 片段
         * @param firstGid 该 tileset 在 TMX 里的 firstgid
         * @param gidMap   可选: gid → 目标图集 tile id 的重映射表(拼接导入用);
         *                 映射为 0/越界时丢弃该瓦片(未被地图使用)
         */
        fun parseTilesetXml(xml: String, firstGid: Int, gidMap: IntArray? = null): TilesetAutoMeta {
            fun remap(gid: Int): Int {
                if (gidMap == null) return if (gid >= 1) gid else 0
                return if (gid in 1 until gidMap.size) gidMap[gid] else 0
            }
            val outW = ArrayList<WangSetMeta>()
            val outT = ArrayList<TerrainDefMeta>()

            // <wangsets> ... </wangsets>
            Regex("(?s)<wangsets\\b[^>]*>(.*?)</wangsets>").findAll(xml).forEach { gm ->
                val body = gm.groupValues[1]
                Regex("(?s)<wangset\\b([^>]*?)(?:/>|>(.*?)</wangset>)").findAll(body).forEach { m ->
                    val a = attrs(m.groupValues[1])
                    val wsBody = m.groupValues[2]
                    val colors = ArrayList<WangColorMeta>()
                    Regex("<wangcolor\\b[^>]*>").findAll(wsBody).forEachIndexed { i, c ->
                        val ca = attrs(c.value)
                        colors.add(WangColorMeta(
                            i + 1,
                            ca["name"] ?: "",
                            ca["color"] ?: "#ffffff",
                            (ca["tile"]?.toIntOrNull() ?: -1).let { t ->
                                if (t >= 0) remap(firstGid + t) else -1
                            }
                        ))
                    }
                    val tiles = ArrayList<WangTileMeta>()
                    Regex("<wangtile\\b[^>]*>").findAll(wsBody).forEach { t ->
                        val ta = attrs(t.value)
                        val local = ta["tileid"]?.toIntOrNull() ?: return@forEach
                        val mapped = remap(firstGid + local)
                        if (mapped <= 0) return@forEach
                        val wid = ta["wangid"]
                            ?.split(',')
                            ?.mapNotNull { it.trim().toIntOrNull() }
                            ?.toIntArray() ?: return@forEach
                        if (wid.isNotEmpty()) tiles.add(WangTileMeta(mapped, wid))
                    }
                    val type = when (a["type"]) { "edge" -> 1; "mixed" -> 2; else -> 0 }
                    outW.add(WangSetMeta(a["name"] ?: "", type,
                        (a["tile"]?.toIntOrNull() ?: -1), colors, tiles))
                }
            }

            // 旧版 <terraintypes><terrain name=".." tile=".."/></terraintypes>
            Regex("(?s)<terraintypes\\b[^>]*>(.*?)</terraintypes>").findAll(xml).forEach { gm ->
                Regex("<terrain\\b[^>]*>").findAll(gm.groupValues[1]).forEach { t ->
                    val ta = attrs(t.value)
                    val local = ta["tile"]?.toIntOrNull() ?: return@forEach
                    val mapped = remap(firstGid + local)
                    if (mapped > 0) outT.add(TerrainDefMeta(ta["name"] ?: "", mapped))
                }
            }
            return TilesetAutoMeta(outW, outT)
        }

        fun merge(list: List<TilesetAutoMeta>): TilesetAutoMeta = TilesetAutoMeta(
            list.flatMap { it.wangSets },
            list.flatMap { it.terrains },
            list.flatMap { it.macros },
        )

        private fun attrs(tag: String): Map<String, String> {
            val out = HashMap<String, String>()
            Regex("([A-Za-z_:][-A-Za-z0-9_:.]*)=\"([^\"]*)\"").findAll(tag).forEach {
                out[it.groupValues[1]] = it.groupValues[2]
            }
            return out
        }
    }
}

/** 自动拼接位掩码: 由 8 邻域算 4 角 + 4 边(0=不同地形, 1=同地形), 顺序与 Tiled 角/边一致. */
object AutoTileMask {
    /** 邻域顺序: 上,右上,右,右下,下,左下,左,左上. */
    fun fromNeighbors(same: (Int, Int) -> Boolean): Int {
        val n = BooleanArray(8) // 0=上 1=右上 2=右 3=右下 4=下 5=左下 6=左 7=左上
        val dx = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        val dy = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)
        for (i in 0 until 8) n[i] = same(dx[i], dy[i])
        // 角必须两边都同才算(否则角不连续)
        val tl = n[7] && n[0] && n[6]
        val tr = n[1] && n[0] && n[2]
        val br = n[3] && n[2] && n[4]
        val bl = n[5] && n[4] && n[6]
        var m = 0
        if (tl) m = m or (1 shl 0)
        if (n[0]) m = m or (1 shl 1)
        if (tr) m = m or (1 shl 2)
        if (n[2]) m = m or (1 shl 3)
        if (br) m = m or (1 shl 4)
        if (n[4]) m = m or (1 shl 5)
        if (bl) m = m or (1 shl 6)
        if (n[6]) m = m or (1 shl 7)
        return m
    }

    /** 把 0/1 位掩码展开成 Tiled wangid(角/边交替, 统一颜色 1). */
    fun toWangId(mask: Int): IntArray {
        val out = IntArray(8)
        out[0] = if (mask and (1 shl 0) != 0) 1 else 0 // 左上
        out[1] = if (mask and (1 shl 1) != 0) 1 else 0 // 上
        out[2] = if (mask and (1 shl 2) != 0) 1 else 0 // 右上
        out[3] = if (mask and (1 shl 3) != 0) 1 else 0 // 右
        out[4] = if (mask and (1 shl 4) != 0) 1 else 0 // 右下
        out[5] = if (mask and (1 shl 5) != 0) 1 else 0 // 下
        out[6] = if (mask and (1 shl 6) != 0) 1 else 0 // 左下
        out[7] = if (mask and (1 shl 7) != 0) 1 else 0 // 左
        return out
    }
}
