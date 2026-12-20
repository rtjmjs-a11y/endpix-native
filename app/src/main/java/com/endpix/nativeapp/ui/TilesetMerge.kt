package com.endpix.nativeapp.ui

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 合并集布局: 每个源地块集块整块放在合并大板块的 (x,y) 格位置(左上角, 单位=格)。 */
data class MergePlacement(val index: Int, val x: Int, val y: Int)

/** 合并集打包结果: 大板块 cols×rows 格, placements 与 blocks 下标一一对应。 */
data class MergeLayout(
    val cols: Int,
    val rows: Int,
    val placements: List<MergePlacement>,
)

/** 合并集整版印章: 返回 layout.cols×layout.rows 的 tileId 网格(行优先, 0=空隙/无块); 没有任何地块返回 null. */
fun mergedStampIds(layout: MergeLayout, blocks: List<MapTilesetBlock>): IntArray? {
    val cols = layout.cols.coerceAtLeast(0)
    val rows = layout.rows.coerceAtLeast(0)
    if (cols <= 0 || rows <= 0) return null
    val ids = IntArray(cols * rows)
    var any = false
    for (p in layout.placements) {
        val b = blocks.getOrNull(p.index) ?: continue
        if (b.cols <= 0 || b.rows <= 0 || b.atlasCols <= 0) continue
        for (r in 0 until b.rows) {
            val mbr = p.y + r
            if (mbr < 0 || mbr >= rows) continue
            for (c in 0 until b.cols) {
                val mbc = p.x + c
                if (mbc < 0 || mbc >= cols) continue
                val id = (b.atlasRow + r) * b.atlasCols + c + 1
                if (id <= 0) continue
                ids[mbr * cols + mbc] = id
                any = true
            }
        }
    }
    return if (any) ids else null
}

private data class MergeRect(val index: Int, val w: Int, val h: Int)
private data class FreeRect(val x: Int, val y: Int, val w: Int, val h: Int)

/**
 * 把所有源地块集块(按 cols×rows 格看成矩形区域)合理合并成一张接近 1:1 的大板块:
 * - 整块不旋转、不重叠、不裁切, 每个块保持自己的矩形区域;
 * - 左右拼接: 同一行从左到右紧贴排列, 行/列之间错缝填满(类似华容道块的紧凑拼法);
 * - 多种策略: 架式左右拼接 / 天际线最低位拼接 / MaxRects 空闲矩形最佳放置(底部-左侧/最佳短边),
 *   遍历多种排序与目标宽度, 按「宽高比接近 1:1 + 空洞少」评分选最优。
 */
fun packTilesetBlocks(blocks: List<MapTilesetBlock>): MergeLayout? {
    if (blocks.isEmpty()) return null
    val rects = blocks.mapIndexed { i, b ->
        MergeRect(i, b.cols.coerceAtLeast(1), b.rows.coerceAtLeast(1))
    }
    if (rects.size == 1) {
        val r = rects[0]
        return MergeLayout(r.w, r.h, listOf(MergePlacement(0, 0, 0)))
    }
    val area = rects.sumOf { it.w.toDouble() * it.h.toDouble() }
    val sumW = rects.sumOf { it.w }
    val maxW = rects.maxOf { it.w }
    val side = ceil(sqrt(area)).toInt().coerceAtLeast(maxW)
    // 目标宽度从最大块宽到约 2 倍平方根(足以覆盖接近 1:1 的所有宽度)
    val wHi = min(sumW, max(maxW, side * 2))
    val orders = listOf(
        rects.sortedWith(compareByDescending<MergeRect> { it.h }.thenByDescending { it.w }),
        rects.sortedWith(compareByDescending<MergeRect> { it.w * it.h }.thenByDescending { it.h }),
        rects.sortedWith(compareByDescending<MergeRect> { it.w }.thenByDescending { it.h }),
        rects.sortedWith(compareByDescending<MergeRect> { max(it.w, it.h) }.thenByDescending { it.w * it.h }),
        rects.sortedWith(compareByDescending<MergeRect> { it.w + it.h }.thenByDescending { it.w * it.h }),
        rects,
    ).distinctBy { list -> list.map { it.index } }

    var best: MergeLayout? = null
    var bestScore = Double.MAX_VALUE
    fun consider(layout: MergeLayout) {
        val cw = layout.cols.coerceAtLeast(1)
        val ch = layout.rows.coerceAtLeast(1)
        val aspect = max(cw, ch).toDouble() / min(cw, ch).toDouble()
        val fill = area / (cw.toDouble() * ch.toDouble())
        // 大致 1:1 的同时优先空间利用率(空洞越少分越高)
        val score = aspect + 2.2 * (1.0 - fill)
        if (score < bestScore - 1e-9) {
            bestScore = score
            best = layout
        }
    }

    for (order in orders) {
        for (w in maxW..wHi) {
            consider(shelfPack(order, w))
            consider(skylinePack(order, w))
            consider(maxRectsPack(order, w, bottomLeft = true))
            consider(maxRectsPack(order, w, bottomLeft = false))
        }
    }
    return best
}

/** 架式左右拼接: 每行从左到右紧贴排, 排不下换行, 行高取该行最高块。 */
private fun shelfPack(order: List<MergeRect>, maxWidth: Int): MergeLayout {
    val placements = ArrayList<MergePlacement>(order.size)
    var x = 0
    var y = 0
    var rowH = 0
    var usedW = 0
    var usedH = 0
    for (r in order) {
        if (x > 0 && x + r.w > maxWidth) {
            x = 0
            y += rowH
            rowH = 0
        }
        placements.add(MergePlacement(r.index, x, y))
        x += r.w
        rowH = max(rowH, r.h)
        if (x > usedW) usedW = x
        if (y + rowH > usedH) usedH = y + rowH
    }
    return MergeLayout(usedW, usedH, placements)
}

/** 天际线(最低位)拼接: 每块放在当前轮廓最低且最靠左的可放位置, 能填前面行剩下的空洞。 */
private fun skylinePack(order: List<MergeRect>, maxWidth: Int): MergeLayout {
    val sky = IntArray(maxWidth)
    val placements = ArrayList<MergePlacement>(order.size)
    var usedW = 0
    var usedH = 0
    for (r in order) {
        val rw = r.w.coerceAtMost(maxWidth)
        var bestX = 0
        var bestY = Int.MAX_VALUE
        var bestHoles = Int.MAX_VALUE
        for (x in 0..maxWidth - rw) {
            var y = 0
            for (k in x until x + rw) if (sky[k] > y) y = sky[k]
            var holes = 0
            for (k in x until x + rw) holes += y - sky[k]
            if (y < bestY || (y == bestY && (holes < bestHoles || (holes == bestHoles && x < bestX)))) {
                bestY = y
                bestX = x
                bestHoles = holes
            }
        }
        if (bestY == Int.MAX_VALUE) {
            bestY = usedH
            bestX = 0
        }
        placements.add(MergePlacement(r.index, bestX, bestY))
        val top = bestY + r.h
        for (k in bestX until bestX + rw) sky[k] = top
        usedW = max(usedW, bestX + rw)
        usedH = max(usedH, top)
    }
    return MergeLayout(usedW, usedH, placements)
}

/**
 * MaxRects 空闲矩形装箱: 维护所有可放矩形空位, 每块选最佳空位放入后按边界切分并去重被包含的空位。
 * bottomLeft=true 时优先放最低且最靠左的位置(类似华容道滑动到左下角落位), 否则用最佳短边贴合。
 */
private fun maxRectsPack(order: List<MergeRect>, maxWidth: Int, bottomLeft: Boolean): MergeLayout {
    var totalH = 0
    for (r in order) totalH += r.h
    val free = ArrayList<FreeRect>(64)
    free.add(FreeRect(0, 0, maxWidth, max(1, totalH)))
    val placements = ArrayList<MergePlacement>(order.size)
    var usedW = 0
    var usedH = 0
    for (r in order) {
        var best: FreeRect? = null
        var bestA = Int.MAX_VALUE
        var bestB = Int.MAX_VALUE
        var bestC = Int.MAX_VALUE
        for (fr in free) {
            if (r.w > fr.w || r.h > fr.h) continue
            val a: Int
            val b: Int
            val c: Int
            if (bottomLeft) {
                a = fr.y + r.h
                b = fr.x
                c = fr.x
            } else {
                val dw = fr.w - r.w
                val dh = fr.h - r.h
                a = min(dw, dh)
                b = max(dw, dh)
                c = fr.y * 4096 + fr.x
            }
            if (a < bestA || (a == bestA && (b < bestB || (b == bestB && c < bestC)))) {
                bestA = a; bestB = b; bestC = c; best = fr
            }
        }
        val f = best ?: continue
        val px = f.x
        val py = f.y
        placements.add(MergePlacement(r.index, px, py))
        if (px + r.w > usedW) usedW = px + r.w
        if (py + r.h > usedH) usedH = py + r.h
        // 切分所有与落位块相交的空闲矩形
        val split = ArrayList<FreeRect>(free.size + 4)
        for (fr in free) {
            if (px >= fr.x + fr.w || px + r.w <= fr.x ||
                py >= fr.y + fr.h || py + r.h <= fr.y
            ) {
                split.add(fr)
                continue
            }
            if (py > fr.y) split.add(FreeRect(fr.x, fr.y, fr.w, py - fr.y))
            if (py + r.h < fr.y + fr.h) {
                split.add(FreeRect(fr.x, py + r.h, fr.w, fr.y + fr.h - (py + r.h)))
            }
            if (px > fr.x) split.add(FreeRect(fr.x, fr.y, px - fr.x, fr.h))
            if (px + r.w < fr.x + fr.w) {
                split.add(FreeRect(px + r.w, fr.y, fr.x + fr.w - (px + r.w), fr.h))
            }
        }
        // 去掉无效/被其他空位包含的矩形
        val kept = ArrayList<FreeRect>(split.size)
        for (a in split.indices) {
            val A = split[a]
            if (A.w <= 0 || A.h <= 0) continue
            var contained = false
            for (b in split.indices) {
                if (a == b) continue
                val B = split[b]
                if (A.x >= B.x && A.y >= B.y &&
                    A.x + A.w <= B.x + B.w && A.y + A.h <= B.y + B.h
                ) {
                    if (A.x == B.x && A.y == B.y && A.w == B.w && A.h == B.h) {
                        if (b < a) { contained = true; break }
                    } else {
                        contained = true; break
                    }
                }
            }
            if (!contained) kept.add(A)
        }
        free.clear()
        free.addAll(kept)
    }
    if (placements.size != order.size) return MergeLayout(maxWidth, totalH, emptyList())
    return MergeLayout(usedW, usedH, placements)
}
