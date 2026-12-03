package com.endpix.nativeapp.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * 地图编辑器「画布同款布局」外框(独立文件, 不改 MapEditorScreen/MainScreen).
 *
 * 布局基准(与画布编辑器的 ToolColumn / ColorColumn / BottomButtons 对齐):
 *  - 左侧: EpLayout.btn 宽工具列, EpLayout.btnGap 间距, 垂直居中, 左缘 EpLayout.edge
 *  - 右侧: EpLayout.swatch 宽瓦片列, 垂直居中, 右缘 EpLayout.edge, 最多约屏高 62%
 *  - 底部: EpLayout.bottomY1/bottomY2 两排, 41dp 方块
 *
 * 顶部不画任何命令条: 留给外部 CanvasTabBar 与性能栏.
 * 图层抽屉/触发器编辑/瓦片属性/设置/小地图/导入对话框仍由现有组件负责,
 * 本文件只提供可点击的外框按钮, 通过 MapHub / MapInput 转发.
 *
 * 放大/缩小暂未接原生: [onZoomIn]/[onZoomOut] 由主代理接线(默认空实现).
 */
@Composable
fun MapEditorChrome(
    modifier: Modifier = Modifier,
    onZoomIn: () -> Unit = {},
    onZoomOut: () -> Unit = {},
    onToggleMinimap: () -> Unit = {},
) {
    if (!MapHub.visible) return
    Box(modifier.fillMaxSize()) {
        // 左侧工具列(同画布 ToolColumn)
        MapToolRail(
            Modifier.align(Alignment.CenterStart).padding(start = EpLayout.edge)
        )
        // 右侧瓦片列(同画布 ColorColumn) + 小工具条
        // 上留 70dp 给 CanvasTabBar/性能栏, 下留 150dp 给 BottomButtons, 满高时不压左下/右下按钮
        MapTileRail(
            Modifier.align(Alignment.CenterEnd)
                .padding(end = EpLayout.edge, top = 70.dp, bottom = 150.dp)
        )
        // 底部按钮组(同画布 BottomButtons 位置)
        MapChromeBottomBar(
            onZoomIn = onZoomIn,
            onZoomOut = onZoomOut,
            onToggleMinimap = onToggleMinimap,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

// 左列工具: 0 画笔 1 橡皮 2 油漆桶 3 取色 4 移动 5 触发器(子菜单图标 92)
private data class MapChromeTool(val id: Int, val icon: Int, val subIcon: Boolean = false)

private val MAP_CHROME_TOOLS = listOf(
    MapChromeTool(0, 0),
    MapChromeTool(1, 1),
    MapChromeTool(2, 2),
    MapChromeTool(3, 20),
    MapChromeTool(4, 6),
    MapChromeTool(5, 92, subIcon = true),
)

@Composable
private fun MapToolRail(modifier: Modifier = Modifier) {
    Column(
        modifier.width(EpLayout.btn),
        verticalArrangement = Arrangement.spacedBy(EpLayout.btnGap)
    ) {
        MAP_CHROME_TOOLS.forEach { t ->
            val active = MapHub.tool == t.id
            val src = remember(t.id) { MutableInteractionSource() }
            val bg by animateColorAsState(
                if (active) Ep.HighlightSel else Ep.Panel2,
                tween(160), label = "map-tool-bg"
            )
            val tint = if (active) Color.Black else Color.White
            Box(
                Modifier.size(EpLayout.btn)
                    .background(bg, RoundedCornerShape(3.dp))
                    .clickable(interactionSource = src, indication = null) { MapHub.chooseTool(t.id) }
                    .pressScale(src),
                contentAlignment = Alignment.Center
            ) {
                if (t.subIcon) SubIcon(t.icon, tint, size = 24.dp)
                else EpIcon(t.icon, tint, size = 24.dp)
            }
        }
    }
}

@Composable
private fun MapTileRail(modifier: Modifier = Modifier) {
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    val bmp = MapHub.tileset
    val img = remember(bmp) { bmp?.asImageBitmap() }

    val cols = MapHub.tsCols
    val rows = MapHub.tsRows
    val tw = MapHub.tsTileW
    val th = MapHub.tsTileH
    val spacing = MapHub.tsSpacing.coerceAtLeast(0)
    val margin = MapHub.tsMargin.coerceAtLeast(0)

    // 只保留完整落在图集内、且不是全透明的瓦片。RW/LDtk 图集常有大量空槽，
    // 直接铺出来会是一屏空白格；画布右侧色板只显示可用颜色，这里同理。
    val tileIds = remember(bmp, cols, rows, tw, th, spacing, margin) {
        val out = ArrayList<Int>()
        if (bmp != null && cols > 0 && rows > 0 && tw > 0 && th > 0) {
            val stepX = tw + spacing
            val stepY = th + spacing
            val fitCols = ((bmp.width - margin + spacing) / stepX).coerceAtLeast(0)
            val fitRows = ((bmp.height - margin + spacing) / stepY).coerceAtLeast(0)
            val uc = minOf(cols, fitCols)
            val ur = minOf(rows, fitRows)
            val sxStep = (tw / 4).coerceAtLeast(1)
            val syStep = (th / 4).coerceAtLeast(1)
            for (row in 0 until ur) {
                for (col in 0 until uc) {
                    val x0 = margin + col * stepX
                    val y0 = margin + row * stepY
                    var any = false
                    var yy = 0
                    while (yy < th && !any) {
                        var xx = 0
                        while (xx < tw) {
                            if (bmp.getPixel(x0 + xx, y0 + yy) ushr 24 != 0) { any = true; break }
                            xx += sxStep
                        }
                        yy += syStep
                    }
                    if (any) out.add(row * cols + col + 1)
                }
            }
        }
        out
    }

    val toolCount = 5
    val toolsBlockH = (28.dp * toolCount) + (3.dp * (toolCount - 1)) + 4.dp
    val tileMaxH = (screenH * 0.58f)
        .coerceAtMost((screenH - 220.dp - toolsBlockH).coerceAtLeast(88.dp))
        .coerceAtLeast(88.dp)
    val cellH = EpLayout.swatch
    val cellGap = 3.dp
    val contentH = if (tileIds.isNotEmpty()) {
        (cellH * tileIds.size + cellGap * (tileIds.size - 1)).coerceAtMost(tileMaxH)
    } else 88.dp

    Column(
        modifier.width(EpLayout.swatch),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // 小工具条放顶部，避免压住画布底栏的保存/撤销/重做
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            MapMiniToolButton({ MapHub.onPickTileset?.invoke() }) {
                EpIcon(31, Color.White, size = 16.dp)
            }
            MapMiniToolButton({ MapHub.showBase64 = true }) {
                Text("64", color = Color.White, fontSize = 8.sp)
            }
            MapMiniToolButton({ MapInput.appendTiles?.invoke() }) {
                Text("＋", color = Color.White, fontSize = 14.sp)
            }
            MapMiniToolButton({ MapHub.showTileProp = true }) {
                EpIcon(44, Color.White, size = 16.dp)
            }
            MapMiniToolButton({ MapHub.onPickTileset?.invoke() }) {
                SubIcon(72, Color.White, size = 16.dp)
            }
        }

        if (img == null || tileIds.isEmpty()) {
            Box(
                Modifier.width(EpLayout.swatch).height(88.dp)
                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "无瓦片集", color = Ep.Sub, fontSize = 8.sp, lineHeight = 10.sp,
                    textAlign = TextAlign.Center, maxLines = 2, softWrap = true
                )
            }
        } else {
            LazyColumn(
                Modifier.width(EpLayout.swatch).height(contentH),
                verticalArrangement = Arrangement.spacedBy(cellGap)
            ) {
                items(tileIds) { tileId ->
                    val zero = tileId - 1
                    val row = zero / cols
                    val col = zero % cols
                    MapTileCell(
                        img = img,
                        sx = margin + col * (tw + spacing),
                        sy = margin + row * (th + spacing),
                        tileW = tw,
                        tileH = th,
                        tileId = tileId
                    )
                }
            }
        }
    }
}

@Composable
private fun MapTileCell(
    img: ImageBitmap,
    sx: Int,
    sy: Int,
    tileW: Int,
    tileH: Int,
    tileId: Int,
) {
    val selected = MapHub.selectedTile == tileId
    Box(
        Modifier.size(EpLayout.swatch)
            .background(Ep.Panel2, RoundedCornerShape(2.dp))
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) Color.White else Ep.Line,
                RoundedCornerShape(2.dp)
            )
            .clickable(interactionSource = null, indication = null) {
                MapHub.chooseTile(tileId)
            }
    ) {
        Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            val availW = size.width
            val availH = size.height
            if (availW <= 0f || availH <= 0f) return@Canvas
            // 等比放入格子, 像素图用最近邻采样
            val scale = minOf(availW / tileW.toFloat(), availH / tileH.toFloat())
            val dstW = (tileW * scale).roundToInt().coerceAtLeast(1)
            val dstH = (tileH * scale).roundToInt().coerceAtLeast(1)
            drawImage(
                img,
                srcOffset = IntOffset(sx, sy),
                srcSize = IntSize(tileW, tileH),
                dstOffset = IntOffset(
                    ((availW - dstW) * 0.5f).roundToInt(),
                    ((availH - dstH) * 0.5f).roundToInt()
                ),
                dstSize = IntSize(dstW, dstH),
                filterQuality = FilterQuality.None
            )
        }
    }
}

@Composable
private fun MapMiniToolButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(28.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .clickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun MapChromeBottomBar(
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onToggleMinimap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth().height(150.dp)) {
        // 左下: 设置 / 图层 / 退出
        MapBottomIcon(
            10,
            Modifier.align(Alignment.BottomStart)
                .padding(start = EpLayout.edge, bottom = EpLayout.bottomY2),
            onClick = { MapHub.settingsRequest++ }
        )
        MapBottomIcon(
            71,
            Modifier.align(Alignment.BottomStart)
                .padding(start = EpLayout.edge2, bottom = EpLayout.bottomY2),
            active = MapHub.showMinimap,
            subIcon = true,
            onClick = onToggleMinimap
        )
        MapBottomIcon(
            9,
            Modifier.align(Alignment.BottomStart)
                .padding(start = EpLayout.edge, bottom = EpLayout.bottomY1),
            active = MapHub.showLayers,
            onClick = {
                MapHub.showLayers = !MapHub.showLayers
                if (MapHub.showLayers) MapHub.showMinimap = false
            }
        )
        MapBottomIcon(
            36,
            Modifier.align(Alignment.BottomStart)
                .padding(start = EpLayout.edge2, bottom = EpLayout.bottomY1),
            onClick = { MapHub.onExit?.invoke() }
        )
        // 右下: 保存 / 撤销 / 重做
        MapBottomIcon(
            41,
            Modifier.align(Alignment.BottomEnd)
                .padding(end = EpLayout.edge, bottom = EpLayout.bottomY2),
            onClick = { MapHub.onSave?.invoke() }
        )
        MapBottomIcon(
            7,
            Modifier.align(Alignment.BottomEnd)
                .padding(end = EpLayout.edge2, bottom = EpLayout.bottomY1),
            badge = mapChromeStepBadge(MapHub.undoCount),
            onClick = { MapHub.onUndo?.invoke() }
        )
        MapBottomIcon(
            8,
            Modifier.align(Alignment.BottomEnd)
                .padding(end = EpLayout.edge, bottom = EpLayout.bottomY1),
            badge = mapChromeStepBadge(MapHub.redoCount),
            onClick = { MapHub.onRedo?.invoke() }
        )
        // 中下: 移动 / 放大 / 缩小(缩放回调待主代理接线)
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = EpLayout.bottomY1),
            horizontalArrangement = Arrangement.spacedBy(EpLayout.btnGap)
        ) {
            MapBottomIcon(
                6,
                active = MapHub.tool == 4,
                onClick = { MapHub.chooseTool(4) }
            )
            MapBottomIcon(17, onClick = onZoomIn)
            MapBottomIcon(18, onClick = onZoomOut)
        }
    }
}

// 撤销/重做步数徽标: 最高显示 99, 超过显示 99+
private fun mapChromeStepBadge(n: Int): String = if (n > 99) "99+" else n.toString()

@Composable
private fun MapBottomIcon(
    icon: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    active: Boolean = false,
    badge: String? = null,
    subIcon: Boolean = false,
) {
    val src = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (active) Ep.HighlightSel else Ep.Panel2,
        tween(160), label = "map-bottom-bg"
    )
    Box(
        modifier.size(EpLayout.btn)
            .background(bg, RoundedCornerShape(3.dp))
            .clickable(interactionSource = src, indication = null) { onClick() }
            .pressScale(src),
        contentAlignment = Alignment.Center
    ) {
        if (subIcon) SubIcon(icon, if (active) Color.Black else Color.White, size = 22.dp)
        else EpIcon(icon, if (active) Color.Black else Color.White, size = 22.dp)
        if (badge != null) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(2.dp)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(2.dp))
                    .padding(horizontal = 2.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    badge, color = Color.White, fontSize = 7.sp, lineHeight = 7.sp,
                    maxLines = 1, softWrap = false
                )
            }
        }
    }
}
