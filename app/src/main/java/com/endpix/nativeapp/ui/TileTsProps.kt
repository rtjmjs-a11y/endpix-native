package com.endpix.nativeapp.ui

import org.json.JSONArray
import org.json.JSONObject

/**
 * 原版 TSX 地块属性: 直接对应 TSX `<tile id="..."><properties><property name=".." value=".."/></properties></tile>`.
 * 不臆造内置类别; value 为空表示标志型属性(如 large-cliff / lava / water / trees / res_pool).
 */
data class TsTileProp(
    val name: String,
    val value: String = "",
) {
    /** 列表/标记用显示文本: 有值显示 `name: value`, 空值标志型只显示 name. */
    val label: String get() = if (value.isBlank()) name else "$name: $value"

    /** 地块格内短标签: 有值优先显示 value, 否则显示属性名. */
    val shortLabel: String get() = value.ifBlank { name }
}

object TileTsProps {
    /** 地图/模板元数据里存放 TSX 地块属性的 property 名(写进 TMX 的 tileset <properties>). */
    const val META_PROPERTY = "endpix_tileprops"
    /** 地图/模板元数据里存放用户自定义地块属性的 property 名(原版 TSX 属性保持只读). */
    const val CUSTOM_META_PROPERTY = "endpix_custom_tileprops"

    private val XML_ENTITY = Regex("&(#x[0-9A-Fa-f]+|#[0-9]+|lt|gt|quot|apos|amp);")

    /** XML 反转义: 命名实体 + 数字实体(如 Tiled 用 &#10; 表示属性内换行). */
    fun unescapeXml(raw: String): String {
        if (raw.indexOf('&') < 0) return raw
        return XML_ENTITY.replace(raw) { m ->
            val e = m.groupValues[1]
            when {
                e == "lt" -> "<"
                e == "gt" -> ">"
                e == "quot" -> "\""
                e == "apos" -> "'"
                e == "amp" -> "&"
                e.startsWith("#x") -> e.substring(2).toIntOrNull(16)
                    ?.takeIf { it in 0..0x10FFFF }
                    ?.let { String(Character.toChars(it)) } ?: m.value
                e.startsWith("#") -> e.substring(1).toIntOrNull()
                    ?.takeIf { it in 0..0x10FFFF }
                    ?.let { String(Character.toChars(it)) } ?: m.value
                else -> m.value
            }
        }
    }

    private fun attrs(tag: String): Map<String, String> {
        val out = HashMap<String, String>()
        Regex("([A-Za-z_:][-A-Za-z0-9_:.]*)=\"([^\"]*)\"").findAll(tag).forEach {
            out[it.groupValues[1]] = it.groupValues[2]
        }
        return out
    }

    /** 解析 <properties> 里的 <property name value/>; 支持 value 属性或嵌套文本值. */
    private fun parseProperties(body: String): List<TsTileProp> {
        val out = ArrayList<TsTileProp>()
        Regex("(?s)<property\\b([^>]*?)(?:/>|>(.*?)</property>)").findAll(body).forEach { m ->
            val a = attrs(m.groupValues[1])
            val name = unescapeXml(a["name"] ?: return@forEach).trim()
            if (name.isEmpty()) return@forEach
            val value = if (a.containsKey("value")) {
                unescapeXml(a["value"].orEmpty())
            } else {
                unescapeXml(m.groupValues.getOrNull(2).orEmpty().trim())
            }
            out.add(TsTileProp(name, value))
        }
        return out
    }

    /**
     * 解析 TSX(或 TMX 内联 <tileset> 片段) 中每个 <tile id> 的 properties.
     * mapId: 把 TSX 内 0-based 局部 tile id 映射到拼接后图集里的 1-based tileId(<=0 丢弃).
     */
    fun parseTilesetXml(xml: String, mapId: (Int) -> Int): Map<Int, List<TsTileProp>> {
        if (xml.isBlank()) return emptyMap()
        val out = LinkedHashMap<Int, List<TsTileProp>>()
        Regex("(?s)<tile\\b([^>]*)>(.*?)</tile>").findAll(xml).forEach { m ->
            val a = attrs(m.groupValues[1])
            val local = a["id"]?.toIntOrNull() ?: return@forEach
            val mapped = mapId(local)
            if (mapped <= 0) return@forEach
            val props = parseProperties(m.groupValues[2])
            if (props.isNotEmpty()) out[mapped] = props
        }
        return out
    }

    /** 解析模板 TMX 里由 patchTmxMeta 写入的地块属性元数据 JSON(endpix_tileprops / endpix_custom_tileprops). */
    fun parseMetaProperty(xml: String, propName: String = META_PROPERTY): Map<Int, List<TsTileProp>>? {
        if (xml.isBlank()) return null
        val m = Regex("(?s)<property\\b[^>]*name=\"" + Regex.escape(propName) +
                "\"[^>]*?(?:/>|>(.*?)</property>)").find(xml) ?: return null
        val a = attrs(m.groupValues[0])
        val raw = unescapeXml(a["value"] ?: m.groupValues.getOrNull(1).orEmpty()).trim()
        if (raw.isEmpty()) return null
        return fromJson(raw)
    }

    /** 展示/统计用: 合并原版 TSX 属性与自定义属性(原版在前, 完全相同对去重). */
    fun combined(original: List<TsTileProp>?, custom: List<TsTileProp>?): List<TsTileProp> {
        if (original.isNullOrEmpty()) return custom.orEmpty()
        if (custom.isNullOrEmpty()) return original
        val out = ArrayList<TsTileProp>(original.size + custom.size)
        val seen = HashSet<TsTileProp>()
        for (p in original) if (seen.add(p)) out.add(p)
        for (p in custom) if (seen.add(p)) out.add(p)
        return out
    }

    fun toJson(map: Map<Int, List<TsTileProp>>): String {
        if (map.isEmpty()) return ""
        val o = JSONObject()
        for (id in map.keys.sorted()) {
            val list = map[id] ?: continue
            if (list.isEmpty()) continue
            val arr = JSONArray()
            for (p in list) {
                arr.put(JSONArray().put(p.name).put(p.value))
            }
            o.put(id.toString(), arr)
        }
        return if (o.length() == 0) "" else o.toString()
    }

    fun fromJson(raw: String?): Map<Int, List<TsTileProp>> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val o = JSONObject(raw)
            val out = LinkedHashMap<Int, List<TsTileProp>>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val id = k.toIntOrNull() ?: continue
                val arr = o.optJSONArray(k) ?: continue
                val list = ArrayList<TsTileProp>()
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONArray(i) ?: continue
                    val name = p.optString(0, "").trim()
                    if (name.isEmpty()) continue
                    list.add(TsTileProp(name, p.optString(1, "")))
                }
                if (id > 0 && list.isNotEmpty()) out[id] = list
            }
            out
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    /** 属性名 → 1..5 的稳定色号(列表卡片 / 合并集标记共用, 纯做视觉区分). */
    fun colorKindOf(name: String): Int {
        var h = 17
        for (ch in name) h = h * 31 + ch.code
        return ((h and 0x7fffffff) % 5) + 1
    }
}
