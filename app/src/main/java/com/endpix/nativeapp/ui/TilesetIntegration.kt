package com.endpix.nativeapp.ui

/**
 * 「集成地块集」的地基(pn372): 把多个来源(TileSource)规划进一张目标图集.
 *
 * 目前只做纯数据规划(不碰像素/不碰引擎):
 *  1. [TileSourceSpec] 描述每个来源: 地块尺寸/margin/spacing/列行数/firstGid;
 *  2. [planAtlas] 按目标列数逐行排块(块之间留 0 格间距, 参考 RwImport 的竖排方式升级为行列混排),
 *     输出每块在目标图集里的格坐标、图集总列行数、以及 gid → 目标 tile id(1-based) 的重映射表;
 *  3. [planFromBlocks] 从现有 MapTilesetBlock 反推规划(集成已有地图的图集块用).
 *
 * 真正的集成 UI(选图片/TSX/APK → 预览 → 落图集)和引擎多图集页后续接.
 */
data class TileSourceSpec(
    val name: String,
    val tileW: Int,
    val tileH: Int,
    val cols: Int,          // 该图集列数
    val rows: Int,          // 该图集行数
    val margin: Int = 0,
    val spacing: Int = 0,
    val firstGid: Int = 0,  // 在 TMX 里的 firstgid(0=纯像素来源, 无 gid 语义)
)

data class BlockPlacement(
    val sourceIndex: Int,
    val xTiles: Int,        // 目标图集内列偏移(格)
    val yTiles: Int,        // 目标图集内行偏移(格)
    val cols: Int,
    val rows: Int,
)

data class AtlasPlan(
    val cols: Int,
    val rows: Int,
    val blocks: List<BlockPlacement>,
    /** 每个来源的 gid → 目标 tile id(1-based, 0=未使用/无效). 无 gid 语义时为空数组. */
    val gidMaps: List<IntArray>,
) {
    fun tileId(sourceIndex: Int, localTile: Int): Int {
        val b = blocks.getOrNull(sourceIndex) ?: return 0
        val c = localTile % b.cols
        val r = localTile / b.cols
        if (r >= b.rows) return 0
        return (b.yTiles + r) * cols + (b.xTiles + c) + 1
    }
}

object TilesetIntegration {
    /**
     * 逐行排块: 每行尽量塞满 [maxCols], 换行时行高取该行最高块.
     * 所有来源的 tile 尺寸必须一致(与地图地块尺寸一致), 不一致的来源返回在原位(由调用方跳过).
     */
    fun planAtlas(
        sources: List<TileSourceSpec>,
        tileW: Int,
        tileH: Int,
        maxCols: Int = 512,
        maxRows: Int = 16383 / 20,
    ): AtlasPlan {
        val usable = ArrayList<Int>()
        sources.forEachIndexed { i, s ->
            if (s.cols > 0 && s.rows > 0 && s.tileW == tileW && s.tileH == tileH) usable.add(i)
        }
        val placements = ArrayList<BlockPlacement>(usable.size)
        var x = 0
        var y = 0
        var rowH = 0
        for (i in usable) {
            val s = sources[i]
            if (x > 0 && x + s.cols > maxCols) {
                x = 0
                y += rowH
                rowH = 0
            }
            placements.add(BlockPlacement(i, x, y, s.cols, s.rows))
            x += s.cols
            if (s.rows > rowH) rowH = s.rows
        }
        var totalRows = y + rowH
        if (totalRows > maxRows) totalRows = maxRows
        val totalCols = placements.maxOfOrNull { it.xTiles + it.cols } ?: 1
        val gidMaps = sources.mapIndexed { i, s ->
            val p = placements.firstOrNull { it.sourceIndex == i }
            if (p == null || s.firstGid <= 0) IntArray(0) else {
                val count = s.cols * s.rows
                IntArray(count + 1) { local ->
                    if (local == 0) 0 else {
                        val c = (local - 1) % s.cols
                        val r = (local - 1) / s.cols
                        if (r >= s.rows) 0
                        else (p.yTiles + r) * totalCols + (p.xTiles + c) + 1
                    }
                }
            }
        }
        return AtlasPlan(totalCols.coerceAtLeast(1), totalRows.coerceAtLeast(1), placements, gidMaps)
    }

    /** 由现有图集块(像素矩形)反推规划: 只按块顺序竖排, 用于校验/后续“再集成”. */
    fun planFromBlocks(blocks: List<MapTilesetBlock>, tileW: Int, tileH: Int): AtlasPlan {
        val specs = blocks.map {
            TileSourceSpec(
                it.name, tileW, tileH,
                cols = it.cols.coerceAtLeast(1),
                rows = it.rows.coerceAtLeast(1),
            )
        }
        return planAtlas(specs, tileW, tileH, maxCols = specs.maxOfOrNull { it.cols } ?: 1)
    }
}
