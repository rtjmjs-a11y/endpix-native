package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * 地图左栏工具的基础子菜单(pn356): 画笔/橡皮大小、油漆桶清层、触发器提示.
 * 画笔 = 当前地块预览 + 方形笔刷 1..8; 橡皮 = 方形擦除 1..8;
 * 油漆桶 = 连通同种地块清除提示 + 清空当前整层(一步撤销);
 * 触发器 = 新建/移动/缩放/编辑提示 + 打开图层.
 * 取地块 3 打开地块集总览, 移动 4 与更多工具 6 只是面板开关, 均无子菜单,
 * 因此其余工具值不渲染任何内容.
 */
@Composable
fun MapToolSubmenu(tool: Int, modifier: Modifier = Modifier) {
    if (tool != 0 && tool != 1 && tool != 2 && tool != 5) return
    Column(
        modifier.width(186.dp).epMenuBackground(RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)).padding(10.dp)
    ) {
        MapSubHeader(tool)
        Spacer(Modifier.height(8.dp))
        when (tool) {
            0 -> MapSubBrush()
            1 -> MapSubEraser()
            2 -> MapSubBucket()
            else -> MapSubTrigger()
        }
    }
}

@Composable
private fun MapSubHeader(tool: Int) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        when (tool) {
            0 -> EpIcon(0, Ep.Text, size = 24.dp)
            1 -> EpIcon(1, Ep.Text, size = 24.dp)
            2 -> EpIcon(2, Ep.Text, size = 24.dp)
            else -> SubIcon(92, Ep.Text, size = 24.dp)
        }
        Spacer(Modifier.width(6.dp))
        Text(
            when (tool) {
                0 -> i18n("画笔")
                1 -> i18n("橡皮")
                2 -> i18n("油漆桶")
                else -> i18n("触发器")
            },
            color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, modifier = Modifier.weight(1f)
        )
        Box(
            Modifier.size(20.dp).background(Ep.Panel2, RoundedCornerShape(3.dp))
                .clickable(interactionSource = null, indication = null) {
                    MapHub.showToolSub = false
                },
            contentAlignment = Alignment.Center
        ) { EpIcon(36, Ep.Sub, size = 14.dp) }
    }
}

@Composable
private fun MapSubBrush() {
    val bmp = MapHub.tileset
    val id = MapHub.selectedTile
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(i18n("当前地块"), color = Ep.Sub, fontSize = 9.sp, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        MapSubTilePreview()
        Spacer(Modifier.width(5.dp))
        if (bmp != null && id > 0) Text("#$id", color = Ep.Text, fontSize = 9.sp, maxLines = 1)
        else Text(i18n("未选地块"), color = Ep.Sub, fontSize = 8.sp, maxLines = 1)
    }
    Spacer(Modifier.height(8.dp))
    Text(i18n("大小"), color = Ep.Sub, fontSize = 9.sp, maxLines = 1)
    Spacer(Modifier.height(4.dp))
    MapSubSizeGrid(MapHub.brushSize) { MapHub.changeBrushSize(it) }
    Spacer(Modifier.height(8.dp))
    Text(i18n("拖动绘制；大小 = 方形笔刷格数"), color = Ep.Sub, fontSize = 8.sp)
}

@Composable
private fun MapSubEraser() {
    Text(i18n("大小"), color = Ep.Sub, fontSize = 9.sp, maxLines = 1)
    Spacer(Modifier.height(4.dp))
    MapSubSizeGrid(MapHub.eraseSize) { MapHub.changeEraseSize(it) }
    Spacer(Modifier.height(8.dp))
    Text(i18n("拖动擦除；大小 = 方形擦除格数"), color = Ep.Sub, fontSize = 8.sp)
}

@Composable
private fun MapSubBucket() {
    Text(i18n("点按 = 清除连通的同种地块（一步撤销）"), color = Ep.Sub, fontSize = 8.sp, lineHeight = 10.sp)
    Spacer(Modifier.height(8.dp))
    MapSubWideButton(i18n("清空整层")) {
        val tab = MapHub.activeTab()
        if (tab != null && tab.wTiles > 0 && tab.hTiles > 0) {
            MapInput.fillRect?.invoke(MapHub.activeLayer, 0, 0, tab.wTiles - 1, tab.hTiles - 1, 0)
        }
        MapHub.showToolSub = false
    }
    Spacer(Modifier.height(5.dp))
    Text(i18n("清空整层作用于当前图层"), color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1)
}

@Composable
private fun MapSubTrigger() {
    Text(i18n("拖动空白处新建触发器"), color = Ep.Sub, fontSize = 8.sp)
    Spacer(Modifier.height(2.dp))
    Text(i18n("拖动触发器=移动，8 个手柄=缩放"), color = Ep.Sub, fontSize = 8.sp)
    Spacer(Modifier.height(2.dp))
    Text(i18n("选中后顶部浮条可编辑/删除"), color = Ep.Sub, fontSize = 8.sp)
    Spacer(Modifier.height(8.dp))
    MapSubWideButton(i18n("打开图层")) {
        MapHub.showLayers = true
        MapHub.showToolSub = false
    }
}

// 与 MapTileCell 一致的最近邻取片, 只是固定 26dp 小方框
@Composable
private fun MapSubTilePreview() {
    val bmp = MapHub.tileset
    val id = MapHub.selectedTile
    val cols = MapHub.tsCols
    val tw = MapHub.tsTileW
    val th = MapHub.tsTileH
    val spacing = MapHub.tsSpacing.coerceAtLeast(0)
    val margin = MapHub.tsMargin.coerceAtLeast(0)
    Box(
        Modifier.size(26.dp).background(Ep.Panel2, RoundedCornerShape(2.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(2.dp))
    ) {
        if (bmp != null && id > 0 && cols > 0 && tw > 0 && th > 0) {
            val img = remember(bmp) { bmp.asImageBitmap() }
            Canvas(Modifier.fillMaxSize().padding(2.dp)) {
                val zero = id - 1
                val sx = margin + (zero % cols) * (tw + spacing)
                val sy = margin + (zero / cols) * (th + spacing)
                if (sx < 0 || sy < 0 || sx + tw > bmp.width || sy + th > bmp.height) return@Canvas
                if (size.width <= 0f || size.height <= 0f) return@Canvas
                val scale = minOf(size.width / tw, size.height / th)
                val dstW = (tw * scale).roundToInt().coerceAtLeast(1)
                val dstH = (th * scale).roundToInt().coerceAtLeast(1)
                drawImage(
                    img, srcOffset = IntOffset(sx, sy), srcSize = IntSize(tw, th),
                    dstOffset = IntOffset(
                        ((size.width - dstW) * 0.5f).roundToInt(),
                        ((size.height - dstH) * 0.5f).roundToInt()
                    ),
                    dstSize = IntSize(dstW, dstH), filterQuality = FilterQuality.None
                )
            }
        }
    }
}

// 4 列 x 2 行的大小格: 1..8
@Composable
private fun MapSubSizeGrid(selected: Int, onChange: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (n in 1..4) MapSubSizeChip(n, n == selected) { onChange(n) }
    }
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (n in 5..8) MapSubSizeChip(n, n == selected) { onChange(n) }
    }
}

@Composable
private fun MapSubSizeChip(n: Int, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.width(36.dp).height(24.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
            .clickable(interactionSource = null, indication = null) { onClick() },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 小方块提示: 大小是方形笔刷/擦除, 不是圆形
        Box(
            Modifier.size(4.dp)
                .background(if (selected) Color.Black else Ep.Sub, RoundedCornerShape(1.dp))
        )
        Spacer(Modifier.width(3.dp))
        Text("$n", color = if (selected) Color.Black else Ep.Text, fontSize = 9.sp, maxLines = 1)
    }
}

@Composable
private fun MapSubWideButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(28.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            .clickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Ep.Text, fontSize = 9.sp, maxLines = 1)
    }
}
