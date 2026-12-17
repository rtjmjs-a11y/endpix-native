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

private data class MergeRect(val index: Int, val w: Int, val h: Int)

/**
 * 把所有源地块集块(按 cols×rows 格看成矩形区域)合理合并成一张接近 1:1 的大板块:
 * - 整块不旋转、不重叠、不裁切, 每个块保持自己的矩形区域;
 * - 左右拼接: 同一行从左到右紧贴排列, 行/列之间按块高度错缝填满(类似华容道块的紧凑拼法);
 * - 同时尝试「架式左右拼接」和「天际线最低位拼接」两种策略, 遍历多种排序与目标宽度,
 *   选宽高比最接近 1:1 且空洞最少的布局。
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
    // 目标宽度从最大块宽到约 2 倍平方根(足以覆盖接近 1:1 的所有宽度); 至少包含 maxW..sumW 的合理子集
    val wHi = min(sumW, max(maxW, side * 2))
    val orders = listOf(
        rects.sortedWith(compareByDescending<MergeRect> { it.h }.thenByDescending { it.w }),
        rects.sortedWith(compareByDescending<MergeRect> { it.w * it.h }.thenByDescending { it.h }),
        rects.sortedWith(compareByDescending<MergeRect> { it.w }.thenByDescending { it.h }),
        rects,
    ).distinctBy { list -> list.map { it.index } }

    var best: MergeLayout? = null
    var bestScore = Double.MAX_VALUE
    fun consider(layout: MergeLayout) {
        val cw = layout.cols.coerceAtLeast(1)
        val ch = layout.rows.coerceAtLeast(1)
        val aspect = max(cw, ch).toDouble() / min(cw, ch).toDouble()
        val fill = area / (cw.toDouble() * ch.toDouble())
        // 首要接近 1:1; 其次填满无空洞; 轻微惩罚超出理论面积的扩张
        val score = aspect + 0.45 * (1.0 - fill)
        if (score < bestScore - 1e-9) {
            bestScore = score
            best = layout
        }
    }

    for (order in orders) {
        for (w in maxW..wHi) {
            consider(shelfPack(order, w))
            consider(skylinePack(order, w))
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
        for (x in 0..maxWidth - rw) {
            var y = 0
            for (k in x until x + rw) if (sky[k] > y) y = sky[k]
            if (y < bestY) {
                bestY = y
                bestX = x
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
