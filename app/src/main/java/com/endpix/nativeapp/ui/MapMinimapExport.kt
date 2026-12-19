package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import java.io.File

/**
 * RW 风格小地图 _map.png 导出:
 *  - 底图: 选简化地形层(set)或 Ground 层, 每格用该瓦片不透明像素平均色 (参考 RW _map.png 的纯色地形块);
 *    Items 层半透明叠加(资源/物件小块)
 *  - 队伍基地标识: 扫描 Units 层的 commandCenter 瓦片(TSX unit/team 属性),
 *    在格子中心画 40% 黑圆底 + 队伍颜色编号(team+1), 配色同 RW 预览图
 */
object MapMinimapExport {
    data class BaseMarker(val x: Int, val y: Int, val team: Int)

    // RW _map.png 所见队伍编号配色 (team 0..9 -> 显示 1..10)
    private val teamColors = intArrayOf(
        0xFF00FF00.toInt(), // 1 绿
        0xFFFF0000.toInt(), // 2 红
        0xFF0000FF.toInt(), // 3 蓝
        0xFFFFFF00.toInt(), // 4 黄
        0xFF00FFFF.toInt(), // 5 青
        0xFFFFFFFF.toInt(), // 6 白
        0xFF000000.toInt(), // 7 黑
        0xFFFF00FF.toInt(), // 8 品红
        0xFFFF7F18.toInt(), // 9 橙
        0xFF9368C4.toInt(), // 10 紫
    )

    /** 当前地图生成 RW 风格小地图位图(默认最大边 160px, 保持地图宽高比). */
    fun render(maxSide: Int = 160, showBases: Boolean = true): Bitmap? {
        val meta = MapHub.layerMeta
        val vis = MapHub.visMask
        fun visible(i: Int) = ((vis shr i) and 1) == 1
        val tileLayers = meta.mapIndexedNotNull { i, m ->
            if (m.type == 0) Triple(i, m.name, visible(i)) else null
        }
        val base = tileLayers.firstOrNull { it.third && it.second.equals("set", true) }
            ?: tileLayers.firstOrNull { it.third && it.second.equals("Ground", true) }
            ?: tileLayers.firstOrNull { it.third && it.second.contains("ground", true) }
            ?: tileLayers.firstOrNull { it.third }
            ?: tileLayers.firstOrNull()
        val items = if (base == null) null else tileLayers.firstOrNull {
            it.third && it.first != base.first && it.second.equals("Items", true)
        }
        val arr = MapInput.minimapBase?.invoke(maxSide, base?.first ?: -1, items?.first ?: -1)
            ?: return null
        if (arr.size < 2) return null
        val w = arr[0]
        val h = arr[1]
        if (w <= 0 || h <= 0 || arr.size < 2 + w * h) return null
        val px = IntArray(w * h) { arr[it + 2] }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        if (showBases) {
            val markers = findBaseMarkers(meta)
            if (markers.isNotEmpty()) drawMarkers(bmp, markers)
        }
        return bmp
    }

    /** 扫描 Units 层的 commandCenter 瓦片并从 TSX 属性读取 team (0..9). */
    fun findBaseMarkers(meta: List<MapLayerMeta> = MapHub.layerMeta): List<BaseMarker> {
        val unitsIdx = meta.indexOfFirst { it.type == 0 && it.name.equals("Units", true) }
            .let { if (it >= 0) it else meta.indexOfFirst { it.type == 0 && it.name.contains("unit", true) } }
        if (unitsIdx < 0) return emptyList()
        val props = MapHub.tsTileProps
        if (props.isEmpty()) return emptyList()
        val ccIds = props.filter { (_, list) ->
            list.any { it.name.equals("unit", true) && it.value.equals("commandCenter", true) }
        }.keys.filter { it > 0 }.toIntArray()
        if (ccIds.isEmpty()) return emptyList()
        val data = MapInput.findTiles?.invoke(unitsIdx, ccIds) ?: return emptyList()
        if (data.isEmpty()) return emptyList()
        val count = data[0]
        val out = ArrayList<BaseMarker>(count)
        for (i in 0 until count) {
            val b = 1 + i * 3
            if (b + 2 >= data.size) break
            val x = data[b]
            val y = data[b + 1]
            val id = data[b + 2]
            val team = props[id]?.firstOrNull { it.name.equals("team", true) }
                ?.value?.trim()?.toIntOrNull() ?: -1
            if (team >= 0) out.add(BaseMarker(x, y, team))
        }
        return out
    }

    private fun drawMarkers(bmp: Bitmap, markers: List<BaseMarker>) {
        val tab = MapHub.activeTab()
        val tw = tab?.wTiles ?: 0
        val th = tab?.hTiles ?: 0
        if (tw <= 0 || th <= 0) return
        val w = bmp.width
        val h = bmp.height
        val radius = (maxOf(w, h) * 0.07f).coerceAtLeast(4f)
        val canvas = Canvas(bmp)
        val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF000000.toInt()
            alpha = 100
            style = Paint.Style.FILL
        }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = radius * 1.5f
        }
        for (m in markers) {
            val cx = (m.x + 0.5f) * w / tw
            val cy = (m.y + 0.5f) * h / th
            canvas.drawCircle(cx, cy, radius, disc)
            val color = if (m.team in teamColors.indices) teamColors[m.team]
                        else teamColors[m.team % teamColors.size]
            text.color = color
            val fm = text.fontMetrics
            canvas.drawText((m.team + 1).toString(), cx,
                cy - (fm.ascent + fm.descent) / 2f, text)
        }
    }

    /** 写出 _map.png (ARGB_8888 无损 PNG). */
    fun savePng(bmp: Bitmap, file: File): Boolean = try {
        file.parentFile?.mkdirs()
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    } catch (_: Throwable) { false }
}
