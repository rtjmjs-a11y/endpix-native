package com.endpix.nativeapp.ui

import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/**
 * Base64 地块集「画布编辑」关联:
 * 记录某个画布标签是从哪张地图的哪个 Base64 地块集块打开编辑的.
 * 编辑后可在画布设置子菜单「重新导入至地图」把画布内容写回该 Base64 块并更新地图全部地块.
 */
data class Base64CanvasLink(
    val canvasTabId: Int,
    val mapTabId: Int,
    val blockIndex: Int,
    val blockName: String = "",
    val bx: Int = 0, val by: Int = 0, val bw: Int = 0, val bh: Int = 0,
    val cols: Int = 0, val rows: Int = 0,
)

object Base64EditHub {
    val links = mutableStateListOf<Base64CanvasLink>()

    /** 由 MainActivity 注入. */
    var onOpenCanvasEdit: ((Int) -> Unit)? = null          // 参数: mapBlockIndex
    var onReimportToMap: ((Base64CanvasLink) -> Unit)? = null
    var onChange: (() -> Unit)? = null                      // 持久化回调

    fun linkForCanvas(tabId: Int): Base64CanvasLink? =
        links.firstOrNull { it.canvasTabId == tabId }

    fun linkForMapBlock(mapTabId: Int, blockIndex: Int): Base64CanvasLink? =
        links.firstOrNull { it.mapTabId == mapTabId && it.blockIndex == blockIndex }

    fun linksForMap(mapTabId: Int): List<Base64CanvasLink> =
        links.filter { it.mapTabId == mapTabId }

    fun addOrUpdate(link: Base64CanvasLink) {
        val i = links.indexOfFirst { it.canvasTabId == link.canvasTabId }
        if (i >= 0) links[i] = link else links.add(link)
        onChange?.invoke()
    }

    fun removeCanvas(canvasTabId: Int): Boolean {
        val before = links.size
        links.removeAll { it.canvasTabId == canvasTabId }
        val changed = links.size != before
        if (changed) onChange?.invoke()
        return changed
    }

    fun removeMap(mapTabId: Int): Boolean {
        val before = links.size
        links.removeAll { it.mapTabId == mapTabId }
        val changed = links.size != before
        if (changed) onChange?.invoke()
        return changed
    }

    fun removeBlock(mapTabId: Int, blockIndex: Int) {
        val before = links.size
        links.removeAll { it.mapTabId == mapTabId && it.blockIndex == blockIndex }
        if (links.size != before) onChange?.invoke()
    }

    /** 清理已不存在的画布标签 / 地图标签关联. */
    fun prune(canvasTabs: Set<Int>, mapTabs: Set<Int>) {
        val before = links.size
        links.removeAll { it.canvasTabId !in canvasTabs || it.mapTabId !in mapTabs }
        if (links.size != before) onChange?.invoke()
    }

    fun toJson(): String {
        val arr = JSONArray()
        for (l in links) {
            arr.put(JSONObject().apply {
                put("ct", l.canvasTabId); put("mt", l.mapTabId)
                put("bi", l.blockIndex); put("bn", l.blockName)
                put("bx", l.bx); put("by", l.by); put("bw", l.bw); put("bh", l.bh)
                put("cols", l.cols); put("rows", l.rows)
            })
        }
        return arr.toString()
    }

    fun restore(raw: String?) {
        links.clear()
        if (raw.isNullOrBlank()) return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val ct = j.optInt("ct", 0)
                val mt = j.optInt("mt", 0)
                if (ct <= 0 || mt <= 0) continue
                links.add(Base64CanvasLink(
                    canvasTabId = ct, mapTabId = mt,
                    blockIndex = j.optInt("bi", -1),
                    blockName = j.optString("bn", ""),
                    bx = j.optInt("bx", 0), by = j.optInt("by", 0),
                    bw = j.optInt("bw", 0), bh = j.optInt("bh", 0),
                    cols = j.optInt("cols", 0), rows = j.optInt("rows", 0),
                ))
            }
        } catch (_: Throwable) { }
    }
}
