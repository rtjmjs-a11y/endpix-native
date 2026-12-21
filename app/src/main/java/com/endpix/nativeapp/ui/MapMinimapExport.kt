package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import java.io.File

/**
 * RW 风格小地图 _map.png 导出:
 *  - 底图: 选简化地形层(set)或 Ground 层, 每格用该瓦片不透明像素平均色 (参考 RW _map.png 的纯色地形块);
 *    Items 层半透明叠加(资源/物件小块)
 *  - 队伍基地标识: 扫描 Units 层的 commandCenter 瓦片(TSX unit/team 属性),
 *    在格子中心画 40% 黑圆底 + 队伍颜色编号(team+1), 配色同 RW 预览图
 *  - 矿坑标记: 扫描 TSX 含 res_pool 属性的瓦片(任意瓦片层), 相邻格合并为一处,
 *    在中心画深色圆底 + 金色外环的矿镐徽章图标
 */
object MapMinimapExport {
    data class BaseMarker(val x: Int, val y: Int, val team: Int)
    // 矿坑/资源池中心(单位: tile, 已含 +0.5 格心)
    data class MineMarker(val x: Float, val y: Float)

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
    @Synchronized
    fun render(maxSide: Int = 160, showBases: Boolean = true, showMines: Boolean = true): Bitmap? {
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
        if (showMines) {
            val mines = findMineMarkers(meta)
            if (mines.isNotEmpty()) drawMineMarkers(bmp, mines)
        }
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

    /** 扫描 TSX 带 res_pool 属性的瓦片(矿坑/资源池), 相邻格合成一处并取中心. */
    fun findMineMarkers(meta: List<MapLayerMeta> = MapHub.layerMeta): List<MineMarker> {
        val props = MapHub.tsTileProps
        if (props.isEmpty()) return emptyList()
        val mineIds = props.filter { (_, list) ->
            list.any { it.name.equals("res_pool", true) }
        }.keys.filter { it > 0 }.toIntArray()
        if (mineIds.isEmpty()) return emptyList()
        val cells = HashSet<Long>()
        for ((idx, m) in meta.withIndex()) {
            if (m.type != 0) continue
            val data = MapInput.findTiles?.invoke(idx, mineIds) ?: continue
            if (data.isEmpty()) continue
            val count = data[0]
            for (i in 0 until count) {
                val b = 1 + i * 3
                if (b + 2 >= data.size) break
                val x = data[b]
                val y = data[b + 1]
                if (x < 0 || y < 0) continue
                cells.add((y.toLong() shl 32) or (x.toLong() and 0xffffffffL))
            }
        }
        if (cells.isEmpty()) return emptyList()
        val visited = HashSet<Long>()
        val out = ArrayList<MineMarker>()
        val stack = ArrayList<Long>()
        for (key in cells) {
            if (!visited.add(key)) continue
            stack.clear()
            stack.add(key)
            var sx = 0f
            var sy = 0f
            var n = 0
            while (stack.isNotEmpty()) {
                val k = stack.removeAt(stack.size - 1)
                val x = (k and 0xffffffffL).toInt()
                val y = (k shr 32).toInt()
                sx += x + 0.5f
                sy += y + 0.5f
                n++
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        val ny = y + dy
                        if (nx < 0 || ny < 0) continue
                        val nk = (ny.toLong() shl 32) or (nx.toLong() and 0xffffffffL)
                        if (cells.contains(nk) && visited.add(nk)) stack.add(nk)
                    }
                }
            }
            if (n > 0) out.add(MineMarker(sx / n, sy / n))
        }
        return out
    }

    // 矿镐图标几何(单位: 徽章半径; 镐身坐标系: +x 沿木柄指向右上方 52°, +y 垂直于木柄).
    // 木柄: 左下 -> 右上, 顶端插入镐头; 镐头: 以木柄顶端为中心的弯弧, 两翼向柄底方向垂下.
    private val mineHandlePath = Path().apply {
        moveTo(-0.6175f, 0f)
        lineTo(0.1615f, 0f)
    }
    private val mineHandleLightPath = Path().apply {
        moveTo(-0.5558f, -0.0323f)
        lineTo(0.095f, -0.0323f)
    }
    private val mineHeadPath = Path().apply {
        moveTo(0.247f, -0.418f)
        quadTo(0.361f, 0f, 0.247f, 0.418f)
        quadTo(0.019f, 0f, 0.247f, -0.418f)
        close()
    }
    private val mineHeadLightPath = Path().apply {
        moveTo(0.2427f, -0.209f)
        quadTo(0.2855f, 0f, 0.2427f, 0.209f)
    }

    /**
     * 矿坑/资源池标记: 深棕黑圆形徽章底(0xE61A1410) + 金色外环(0xFFFFC83D, 线宽约半径 18%),
     * 内部为纯 Canvas 矢量矿镐: 斜向木柄(0xFFC98E4E, 带浅木色高光条) + 弯弧金色镐头(带暖白细高光弧).
     * 图标半径约 maxSide*0.05 (160px 地图约 8px), 略小于队伍数字圆标(0.07), 深色底 + 金环
     * 在浅色草地与深色水面上都有高对比, 且不与队伍编号混淆.
     */
    private fun drawMineMarkers(bmp: Bitmap, mines: List<MineMarker>) {
        val tab = MapHub.activeTab()
        val tw = tab?.wTiles ?: 0
        val th = tab?.hTiles ?: 0
        if (tw <= 0 || th <= 0) return
        val w = bmp.width
        val h = bmp.height
        val r = (maxOf(w, h) * 0.05f).coerceIn(4.5f, 12f)
        val canvas = Canvas(bmp)
        val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE61A1410.toInt()
            style = Paint.Style.FILL
        }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFC83D.toInt()
            style = Paint.Style.STROKE
            strokeWidth = maxOf(0.18f, 1f / r)
        }
        val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFC98E4E.toInt()
            style = Paint.Style.STROKE
            strokeWidth = maxOf(0.1425f, 1f / r)
            strokeCap = Paint.Cap.ROUND
        }
        val handleLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE8B472.toInt()
            style = Paint.Style.STROKE
            strokeWidth = maxOf(0.04f, 0.65f / r)
            strokeCap = Paint.Cap.ROUND
        }
        val head = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFC83D.toInt()
            style = Paint.Style.FILL
        }
        val headLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFECB0.toInt()
            style = Paint.Style.STROKE
            strokeWidth = maxOf(0.0285f, 0.65f / r)
            strokeCap = Paint.Cap.ROUND
        }
        for (m in mines) {
            val cx = m.x * w / tw
            val cy = m.y * h / th
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(r, r)
            canvas.rotate(-52f) // 把镐身 +x 轴转到右上方 52°
            canvas.drawCircle(0f, 0f, 1f, badge)
            canvas.drawCircle(0f, 0f, 0.88f, ring)
            canvas.drawPath(mineHandlePath, handle)
            canvas.drawPath(mineHandleLightPath, handleLight)
            canvas.drawPath(mineHeadPath, head)
            canvas.drawPath(mineHeadLightPath, headLight)
            canvas.restore()
        }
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
