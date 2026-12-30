package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 地图编辑器「画布同款布局」外框.
 *
 * 布局基准(与画布编辑器的 ToolColumn / ColorColumn / BottomButtons 对齐):
 *  - 左侧: EpLayout.btn 宽工具列(6 项), EpLayout.btnGap 间距, 垂直居中, 左缘 EpLayout.edge
 *  - 右侧: 6 项与左栏逐行平行(同中心/同间距): 图层显示模式按钮 / 3 个地块快捷片 / 触发器按钮(仅地图) / 切换工作区;
 *          右缘 EpLayout.edge, 图层显示模式按钮在选地块区上方; 图层按钮仍在右下角
 *  - 底部: EpLayout.bottomY1/bottomY2 两排, 41dp 方块
 *
 * 顶部不画任何命令条: 留给外部 CanvasTabBar 与性能栏.
 * 图层抽屉/触发器编辑/地块属性/设置/小地图仍由现有组件负责;
 * 导入地块集/Base64/＋地块/属性/换图集中在 TilesetOverviewDialog 顶部工具条.
 *
 * 放大/缩小由 MainScreen 接 MapInput.zoomBy; 默认空实现.
 */
@Composable
fun MapEditorChrome(
    modifier: Modifier = Modifier,
    onZoomIn: () -> Unit = {},
    onZoomOut: () -> Unit = {},
) {
    if (!MapHub.visible) return
    BoxWithConstraints(modifier.fillMaxSize()) {
        // 左侧工具列(同画布 ToolColumn)
        MapToolRail(
            Modifier.align(Alignment.CenterStart).padding(start = EpLayout.edge)
        )
        // 右侧第 1 行: 图层显示模式按钮(全部/堆积/单层 单按钮循环), 位于选地块区上方
        MapRightLayerDisplayModeButton(
            Modifier.align(Alignment.CenterEnd)
                .padding(end = EpLayout.edge)
                .offset(y = MapRightDisplayModeOffsetY)
        )
        // 右侧第 2~4 行: 3 个固定非空地块快捷片(与左栏第 2~4 行对齐)
        MapTileRail(
            Modifier.align(Alignment.CenterEnd)
                .padding(end = EpLayout.edge)
                .offset(y = MapRightTileRailOffsetY)
        )
        // 右侧第 5 行: 触发器按钮(仅地图显示; 组装块/平铺化隐藏)
        MapRightTriggerButton(
            Modifier.align(Alignment.CenterEnd)
                .padding(end = EpLayout.edge)
                .offset(y = MapRightTriggerOffsetY)
        )
        // 右侧第 6 行: 切换工作区按钮(所有工作区都显示, 用于进入/退出组装块等)
        MapWorkspaceSwitchButton(
            Modifier.align(Alignment.CenterEnd)
                .padding(end = EpLayout.edge)
                .offset(y = MapWorkspaceSwitchOffsetY)
        )
        // 工作区子菜单(地图 / 组装块, 已去掉平铺化), 面板与切换按钮中心对齐
        if (MapHub.showWorkspaceSwitch) {
            MapWorkspacePanel(
                onClose = { MapHub.showWorkspaceSwitch = false },
                modifier = Modifier.align(Alignment.CenterEnd)
                    .padding(end = EpLayout.edge + EpLayout.swatch + 6.dp)
                    .offset(y = MapWorkspaceSwitchOffsetY)
            )
        }
        // 底部按钮组(同画布 BottomButtons 位置)
        MapChromeBottomBar(
            onZoomIn = onZoomIn,
            onZoomOut = onZoomOut,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

// 左列工具: 0 画笔 1 橡皮 2 油漆桶 3 图形(直线/矩形/椭圆) 10 框选(固定, 主图标 5)
// 第 6 项=更多工具(纯 UI 面板开关, 不是画笔工具); 移动仍在底部中央; 触发器按钮在右侧快捷地块下方。
private data class MapChromeTool(
    val id: Int, val icon: Int, val subIcon: Boolean = false
)

private val MAP_CHROME_TOOLS = listOf(
    MapChromeTool(0, 0),
    MapChromeTool(1, 1),
    MapChromeTool(2, 2),
    MapChromeTool(3, 50, subIcon = true),
    MapChromeTool(10, 5),
    MapChromeTool(6, 14),
)

// 左栏 6 项垂直居中: 行距 = btn + btnGap; 第 i 行中心相对父中心的偏移 = pitch * (i - 2.5).
internal val MapRightRowPitch: Dp = EpLayout.btn + EpLayout.btnGap
// 右侧第 1 行(图层显示模式按钮) / 第 2~4 行(地块快捷片整组) / 第 5 行(触发器) / 第 6 行(工作区切换)
internal val MapRightDisplayModeOffsetY: Dp = MapRightRowPitch * -2.5f
internal val MapRightTileRailOffsetY: Dp = MapRightRowPitch * -0.5f
internal val MapRightTriggerOffsetY: Dp = MapRightRowPitch * 1.5f
internal val MapWorkspaceSwitchOffsetY: Dp = MapRightRowPitch * 2.5f

// 平铺化工具栏: 画笔/橡皮 + 外八 + 内四 + 新建平铺对象 + 更多工具
// (换掉油漆桶/图形/触发器)
private val MAP_SCRATCH_TOOLS = listOf(
    MapChromeTool(0, 0),
    MapChromeTool(1, 1),
    MapChromeTool(7, 96, subIcon = true),   // 外八角处理工具
    MapChromeTool(8, 97, subIcon = true),   // 内四角处理工具
    MapChromeTool(105, 98, subIcon = true), // 新建平铺对象(动作按钮)
    MapChromeTool(6, 14),
)

@Composable
private fun MapToolRail(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val tools = when (MapHub.draftKind) {
        1 -> MAP_SCRATCH_TOOLS     // 平铺化: 专用工具
        else -> MAP_CHROME_TOOLS   // 地图 / 组装块: 同款工具栏(框选固定; 触发器按钮仅地图右侧)
    }
    Column(
        modifier.width(EpLayout.btn),
        verticalArrangement = Arrangement.spacedBy(EpLayout.btnGap)
    ) {
        tools.forEach { t ->
            val active = when {
                t.id == 6 -> MapHub.showMoreTools
                t.id == 105 -> MapHub.showTilingObjects
                t.id == 8 -> MapHub.tool == 8
                else -> MapHub.tool == t.id
            }
            val src = remember(t.id) { MutableInteractionSource() }
            val bg by animateColorAsState(
                if (active) Ep.HighlightSel else Ep.Panel2,
                tween(160), label = "map-tool-bg"
            )
            val tint = if (active) Color.Black else Color.White
            val sizeTool = t.id == 0 || t.id == 1
            val handleClick: () -> Unit = {
                        if (t.id == 10) {
                            // 框选: 与普通工具一致的开合子菜单(基础/套索 + 裁剪/复制/上次裁剪)
                            if (MapHub.tool == 10 && MapHub.showToolSub) {
                                MapHub.showToolSub = false
                            } else {
                                MapHub.chooseTool(10)
                                MapHub.showToolSub = true
                                MapHub.showMoreTools = false
                                MapHub.showSettingsMenu = false
                                MapHub.showLayers = false
                                MapHub.showAdjust = false
                                MapHub.showDrawer = false
                                MapHub.showTilesetOverview = false
                            }
                        } else if (t.id == 105) {
                            // 新建平铺对象: 打开平铺衔接对象面板并请求新建
                            MapHub.openNewTilingObject()
                        } else if (t.id == 6) {
                            // 更多工具是 UI 面板: 不切换画笔工具
                            MapHub.showMoreTools = !MapHub.showMoreTools
                            MapHub.showToolSub = false
                            if (MapHub.showMoreTools) {
                                MapHub.showSettingsMenu = false
                                MapHub.showLayers = false
                                MapHub.showAdjust = false
                                MapHub.showDrawer = false
                            }
                        } else if (t.id == 3) {
                            // 图形工具: 与画笔/橡皮同一套子菜单互斥逻辑
                            if (MapHub.tileset == null) {
                                Toast.makeText(ctx, i18n("先导入地块集：点右侧空地块槽"), Toast.LENGTH_SHORT).show()
                            }
                            if (MapHub.tool == 3 && MapHub.showToolSub) {
                                MapHub.showToolSub = false
                            } else {
                                MapHub.chooseTool(3)
                                MapHub.showToolSub = true
                                MapHub.showMoreTools = false
                                MapHub.showSettingsMenu = false
                                MapHub.showLayers = false
                                MapHub.showAdjust = false
                                MapHub.showDrawer = false
                                MapHub.showTilesetOverview = false
                            }
                        } else {
                            // 工具缺少前置条件时给一次提示, 避免点了没反应
                            if (t.id == 0 && MapHub.tileset == null) {
                                Toast.makeText(ctx, i18n("先导入地块集：点右侧空地块槽"), Toast.LENGTH_SHORT).show()
                            } else if ((t.id == 7 || t.id == 8) && MapHub.enabledTilingId <= 0) {
                                Toast.makeText(ctx, i18n("先在平铺衔接对象里点选一个平铺对象"), Toast.LENGTH_SHORT).show()
                            }
                            if (MapHub.draftKind == 1) {
                                // 平铺化: 切换工具不弹子菜单; 只有再点当前选中的工具才开关子菜单
                                val same = MapHub.tool == t.id
                                if (same) {
                                    MapHub.showToolSub = !MapHub.showToolSub
                                } else {
                                    MapHub.chooseTool(t.id)
                                    MapHub.showToolSub = false
                                }
                                MapHub.showMoreTools = false
                                MapHub.showSettingsMenu = false
                                MapHub.showLayers = false
                                MapHub.showAdjust = false
                                MapHub.showDrawer = false
                                MapHub.showTilesetOverview = false
                            } else {
                                // 再点当前工具 = 收起子菜单; 切工具 = 换工具并展开对应子菜单
                                if (MapHub.tool == t.id && MapHub.showToolSub) {
                                    MapHub.showToolSub = false
                                } else {
                                    MapHub.chooseTool(t.id)
                                    MapHub.showToolSub = true
                                    MapHub.showMoreTools = false
                                    MapHub.showSettingsMenu = false
                                    MapHub.showLayers = false
                                    MapHub.showAdjust = false
                                    MapHub.showDrawer = false
                                    MapHub.showTilesetOverview = false
                                }
                            }
                        }
            }
            val tapMod = if (sizeTool) Modifier.longPressDragAdjust(
                stepDp = 10.dp,
                interactionSource = src,
                onLongStart = {
                    MapHub.chooseTool(t.id)
                    MapHub.showToolSub = true
                    MapHub.showMoreTools = false
                    MapHub.showSettingsMenu = false
                    MapHub.showLayers = false
                    MapHub.showAdjust = false
                    MapHub.showDrawer = false
                    MapHub.showTilesetOverview = false
                },
                onStep = { d ->
                    if (t.id == 1) MapHub.changeEraseSize(MapHub.eraseSize + d)
                    else MapHub.changeBrushSize(MapHub.brushSize + d)
                },
                onLongEnd = { if (MapHub.tool == t.id) MapHub.showToolSub = false },
                onClick = handleClick
            ) else {
                Modifier.epClickable(interactionSource = src, indication = null) { handleClick() }
            }
            Box(
                Modifier.size(EpLayout.btn)
                    .epButtonSurface(bg, RoundedCornerShape(3.dp), 5.dp)
                    .then(tapMod)
                    .pressScale(src),
                contentAlignment = Alignment.Center
            ) {
                if (t.id == 3) {
                    // 图形工具主图标随子类型切换: 50 直线 51 矩形 52 椭圆 53 套索 56 多边形套索
                    val k = when (MapHub.shapeType) { 1 -> 51; 2 -> 52; 3 -> 53; 4 -> 56; else -> 50 }
                    SubIcon(k, tint, size = 24.dp)
                } else if (t.subIcon) SubIcon(t.icon, tint, size = 24.dp)
                else EpIcon(t.icon, tint, size = 24.dp)
                // 角落大小数字(同画布工具角标): 画笔/橡皮右下角显示当前大小
                if (t.id == 0 || t.id == 1) {
                    Box(
                        Modifier.align(Alignment.BottomEnd)
                            .size(16.dp)
                            .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(3.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            (if (t.id == 1) MapHub.eraseSize else MapHub.brushSize).toString(),
                            color = Color.White, fontSize = 8.sp, lineHeight = 8.sp,
                            maxLines = 1, softWrap = false
                        )
                    }
                }
            }
        }
    }
}

/**
 * 右侧第 1 行图层显示模式按钮: 单按钮循环 全部 → 堆积 → 单层.
 * 位于右侧选地块区(3 个快捷片)上方, 与左栏工具列第 1 行平行.
 * 地图视图控制地图图层显示(全部/当前层及以下/仅当前层); 组装块视图控制组装块分层显示.
 */
@Composable
private fun MapRightLayerDisplayModeButton(modifier: Modifier = Modifier) {
    val mode = MapHub.currentDisplayViewMode()
    val label = MapHub.currentDisplayViewModeLabel()
    Column(
        modifier.size(EpLayout.btn)
            .epButtonSurface(Ep.Panel2, RoundedCornerShape(3.dp), 4.dp)
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) {
                MapHub.cycleLayerDisplayMode()
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        EpIcon(9, Ep.Text, size = 19.dp)
        Spacer(Modifier.height(1.dp))
        Text(
            label,
            color = Ep.Text,
            fontSize = 7.5.sp,
            lineHeight = 8.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * 右侧触发器按钮: 位于右侧第 5 行(快捷地块下方), 与右侧 swatch 列同中心对齐.
 * 仅地图视图(draftKind==0)显示; 组装块/平铺化隐藏.
 * 点击: 未选中触发器 -> 选中并展开子菜单; 已选中且展开 -> 收起; 无触发器层时先 Toast 再继续选中.
 */
@Composable
private fun MapRightTriggerButton(modifier: Modifier = Modifier) {
    if (MapHub.draftKind != 0) return
    val ctx = LocalContext.current
    val active = MapHub.tool == 5
    val src = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (active) Ep.HighlightSel else Ep.Panel2,
        tween(160), label = "map-right-trigger-bg"
    )
    val tint by animateColorAsState(
        if (active) Color.Black else Color.White,
        tween(160), label = "map-right-trigger-tint"
    )
    Box(
        modifier.size(EpLayout.btn)
            .epButtonSurface(bg, RoundedCornerShape(3.dp), 5.dp)
            .epClickable(interactionSource = src, indication = null) {
                val cur = MapHub.activeLayer
                val trigLayer = if (cur in MapHub.layerMeta.indices && MapHub.layerMeta[cur].type == 1) cur
                    else MapHub.layerMeta.indexOfFirst { it.type == 1 }
                if (trigLayer < 0) {
                    Toast.makeText(ctx, i18n("未创建触发器", "No trigger layer created", "Pemicu belum dibuat", "Триггерный слой не создан"), Toast.LENGTH_SHORT).show()
                } else {
                    // 点击触发器立即切换到触发器层
                    if (MapHub.activeLayer != trigLayer) MapHub.chooseLayer(trigLayer)
                    if (MapHub.tool == 5 && MapHub.showToolSub) {
                        // 再点收起触发器子菜单(图层/显示属性)
                        MapHub.showToolSub = false
                    } else {
                        MapHub.chooseTool(5)
                        MapHub.showToolSub = true
                        MapHub.showMoreTools = false
                        MapHub.showSettingsMenu = false
                        MapHub.showLayers = false
                        MapHub.showAdjust = false
                        MapHub.showDrawer = false
                        MapHub.showTilesetOverview = false
                    }
                }
            }
            .pressScale(src),
        contentAlignment = Alignment.Center
    ) {
        SubIcon(92, tint, size = 24.dp)
    }
}

/**
 * 右侧「切换工作区」按钮: 位于触发器按钮下方, 所有工作区都显示.
 * - 短按: 开关工作区子菜单(地图 / 组装块; 平铺化已移出工作区菜单);
 * - 长按 240ms: 立即弹出子菜单并上下滑每 10dp 实时切换一个工作区, 松手落定并收起菜单.
 */
@Composable
private fun MapWorkspaceSwitchButton(modifier: Modifier = Modifier) {
    val active = MapHub.showWorkspaceSwitch
    val src = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (active) Ep.HighlightSel else Ep.Panel2,
        tween(160), label = "map-workspace-switch-bg"
    )
    val tint by animateColorAsState(
        if (active) Color.Black else Color.White,
        tween(160), label = "map-workspace-switch-tint"
    )
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Box(
        modifier.size(EpLayout.btn)
            .epButtonSurface(bg, RoundedCornerShape(3.dp), 5.dp)
            .pointerInput(Unit) {
                // 切换灵敏度: 每 10dp 位移切一个工作区(上滑=上一个, 下滑=下一个)
                val stepPx = 10.dp.toPx()
                kotlinx.coroutines.coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        var long = false
                        var lastY = down.position.y
                        var acc = 0f
                        // 工作区只剩 地图(0) / 组装块(2); 平铺化(1)不再出现在切换序列
                        val wsOrder = intArrayOf(0, 2)
                        var curIdx = wsOrder.indexOf(MapHub.draftKind).let { if (it < 0) 0 else it }
                        val timer = launch {
                            kotlinx.coroutines.delay(240)
                            long = true
                            MapHub.showWorkspaceSwitch = true
                            MapHub.showTilingObjects = false
                            MapHub.showExtraTilesets = false
                            MapHub.showLayers = false
                            MapHub.showMoreTools = false
                            MapHub.showSettingsMenu = false
                            MapHub.showDrawer = false
                            MapHub.showAdjust = false
                            MapHub.showToolSub = false
                            MapHub.showMinimap = false
                            haptics.performHapticFeedback(
                                androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        }
                        while (true) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.pressed } ?: break
                            ch.consume()
                            if (long) {
                                acc += ch.position.y - lastY
                                lastY = ch.position.y
                                // 上滑(负 dy)=上一个; 下滑=下一个; 每跨 10dp 切一个工作区
                                while (acc <= -stepPx) {
                                    acc += stepPx
                                    val n = (curIdx - 1).coerceAtLeast(0)
                                    if (n != curIdx) {
                                        curIdx = n
                                        MapHub.switchDraft(wsOrder[curIdx])
                                        // switchDraft 会收起面板, 长按滑动期间保持展开
                                        MapHub.showWorkspaceSwitch = true
                                    }
                                }
                                while (acc >= stepPx) {
                                    acc -= stepPx
                                    val n = (curIdx + 1).coerceAtMost(wsOrder.lastIndex)
                                    if (n != curIdx) {
                                        curIdx = n
                                        MapHub.switchDraft(wsOrder[curIdx])
                                        MapHub.showWorkspaceSwitch = true
                                    }
                                }
                            } else {
                                lastY = ch.position.y
                            }
                        }
                        timer.cancel()
                        if (long) {
                            // 长按=快速切换工作区: 松手落定并收起菜单
                            MapHub.showWorkspaceSwitch = false
                        } else {
                            MapHub.showWorkspaceSwitch = !MapHub.showWorkspaceSwitch
                            if (MapHub.showWorkspaceSwitch) {
                                MapHub.showTilingObjects = false
                                MapHub.showExtraTilesets = false
                                MapHub.showLayers = false
                                MapHub.showMoreTools = false
                                MapHub.showSettingsMenu = false
                                MapHub.showDrawer = false
                                MapHub.showAdjust = false
                                MapHub.showToolSub = false
                                MapHub.showMinimap = false
                            }
                        }
                    }
                }
            }
            .pressScale(src),
        contentAlignment = Alignment.Center
    ) {
        EpIcon(99, tint, size = 22.dp)
    }
}

@Composable
private fun MapTileRail(modifier: Modifier = Modifier) {
    val bmp = MapHub.tileset
    val img = remember(bmp) { bmp?.asImageBitmap() }
    val cols = MapHub.tsCols
    val rows = MapHub.tsRows
    val tw = MapHub.tsTileW
    val th = MapHub.tsTileH
    val spacing = MapHub.tsSpacing.coerceAtLeast(0)
    val margin = MapHub.tsMargin.coerceAtLeast(0)

    // 画布色板式快捷片: 基线固定前 3 个非空地块; 选取新地块时替换原选中片所在槽位
    val baseShortcutIds = remember(bmp, cols, rows, tw, th, margin, spacing) {
        mapShortcutTileIds(bmp, cols, rows, tw, th, margin, spacing, emptyList(), 3)
    }
    val shortcutKey = remember(bmp, cols, rows, tw, th, margin, spacing) {
        "${System.identityHashCode(bmp)}:$cols:$rows:$tw:$th:$margin:$spacing"
    }
    LaunchedEffect(shortcutKey, baseShortcutIds) {
        MapHub.syncQuickRail(shortcutKey, baseShortcutIds)
    }
    val shortcutIds = if (MapHub.quickRailKey == shortcutKey) MapHub.quickRailIds else baseShortcutIds
    val autoIds = MapHub.allTilingCenterIds()

    Column(
        modifier.width(EpLayout.btn),
        verticalArrangement = Arrangement.spacedBy(EpLayout.btnGap)
    ) {
        for (i in 0 until 3) {
            val id = shortcutIds.getOrNull(i)
            if (img != null && id != null && cols > 0) {
                val zero = id - 1
                val col = zero % cols
                val row = zero / cols
                MapTileCell(
                    img = img,
                    sx = margin + col * (tw + spacing),
                    sy = margin + row * (th + spacing),
                    tileW = tw,
                    tileH = th,
                    tileId = id,
                    auto = autoIds.contains(id),
                    slotIndex = i
                )
            } else {
                // 空槽位保持 3 个快捷按钮的排列稳定; 没有图集时点它直接进图集总览
                Box(
                    Modifier.size(EpLayout.btn)
                        .epButtonSurface(Ep.Panel2.copy(alpha = 0.45f), RoundedCornerShape(2.dp), 3.dp)
                        .border(1.dp, Ep.Line, RoundedCornerShape(2.dp))
                        .epClickable(interactionSource = null, indication = null) {
                            MapHub.showTilesetOverview = true
                            MapHub.showToolSub = false
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (i == 0 && shortcutIds.isEmpty()) {
                        Text(
                            i18n("无地块集"), color = Ep.Sub, fontSize = 7.sp, lineHeight = 8.sp,
                            textAlign = TextAlign.Center, maxLines = 2
                        )
                    }
                }
            }
        }
    }
}

/**
 * 右侧快捷片候选: 当前调用固定传 recent = emptyList(), 即固定前 [want] 个非空地块,
 * 不随选择/最近使用变化; 函数本身仍支持「最近使用优先」的前缀逻辑.
 * 1) 先放 recent 中当前图集里仍有效、非空的片;
 * 2) 不足 [want] 片时, 从图集前部按行优先补非空片.
 * 只返回完整落在 Bitmap 内的 id(1-based).
 */
private fun mapShortcutTileIds(
    bmp: Bitmap?, cols: Int, rows: Int, tileW: Int, tileH: Int,
    margin: Int, spacing: Int, recent: List<Int>, want: Int,
): List<Int> {
    if (want <= 0) return emptyList()
    val out = ArrayList<Int>(want)
    if (bmp == null || cols <= 0 || rows <= 0 || tileW <= 0 || tileH <= 0) return out
    val stepX = tileW + spacing
    val stepY = tileH + spacing
    val fitCols = ((bmp.width - margin + spacing) / stepX).coerceAtLeast(0)
    val fitRows = ((bmp.height - margin + spacing) / stepY).coerceAtLeast(0)
    val usableCols = minOf(cols, fitCols)
    val usableRows = minOf(rows, fitRows)
    if (usableCols <= 0 || usableRows <= 0) return out
    val seen = HashSet<Int>()

    fun usable(id: Int): Boolean {
        if (id <= 0) return false
        val zero = id - 1
        val c = zero % cols
        val r = zero / cols
        if (c >= cols || r >= rows || c >= usableCols || r >= usableRows) return false
        val x0 = margin + c * stepX
        val y0 = margin + r * stepY
        return mapTileHasPixels(bmp, x0, y0, tileW, tileH)
    }

    for (id in recent) {
        if (out.size >= want) break
        if (seen.add(id) && usable(id)) out.add(id)
    }
    if (out.size < want) {
        outer@ for (r in 0 until usableRows) {
            for (c in 0 until usableCols) {
                val id = r * cols + c + 1
                if (seen.add(id) && usable(id)) {
                    out.add(id)
                    if (out.size >= want) break@outer
                }
            }
        }
    }
    return out
}

// 稀疏采样判断地块是否非全透明(与地图编辑器现有地块条判断一致)
private fun mapTileHasPixels(bmp: Bitmap, x0: Int, y0: Int, tileW: Int, tileH: Int): Boolean {
    val xStep = (tileW / 4).coerceAtLeast(1)
    val yStep = (tileH / 4).coerceAtLeast(1)
    var yy = 0
    while (yy < tileH) {
        var xx = 0
        while (xx < tileW) {
            if (bmp.getPixel(x0 + xx, y0 + yy) ushr 24 != 0) return true
            xx += xStep
        }
        yy += yStep
    }
    return false
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MapTileCell(
    img: ImageBitmap,
    sx: Int,
    sy: Int,
    tileW: Int,
    tileH: Int,
    tileId: Int,
    auto: Boolean = false,
    slotIndex: Int = -1,
) {
    val selected = MapHub.selectedTile == tileId
    // 长按进入地块吸色器: 该槽位白色外框缓慢闪烁(帧驱动), 直到吸到地块/取消/切走;
    // 吸色期间该槽位不一定仍是选中地块, 也照样闪.
    val picking = slotIndex >= 0 && MapHub.tilePickSlot == slotIndex
    val blink = rememberSlowBlinkPhase(picking)
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val pressSrc = remember { MutableInteractionSource() }
    val autoFill = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }
    val autoStroke = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC000000.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
    }
    // Base64 空图像单位地块: 不画空白图集, 改画 APK 里的真实实体精灵 + 队伍 id 小徽标
    val ctx = LocalContext.current
    val unitEntity = MapHub.isUnitEntityTile(tileId)
    val unitName = if (unitEntity) MapHub.unitTileEntity(tileId)?.first.orEmpty() else ""
    val unitTeam = if (unitEntity) MapHub.unitTileEntity(tileId)?.second ?: -1 else -1
    val unitBmp by produceState<Bitmap?>(null, unitName, unitTeam, RwUnitHub.rev) {
        value = withContext(Dispatchers.IO) {
            if (unitName.isEmpty()) null
            else {
                val spec = try { RwUnitCatalog.find(ctx, unitName) } catch (_: Throwable) { null }
                if (spec == null) null
                else try { RwUnitCatalog.sprite(ctx, spec, unitTeam) } catch (_: Throwable) { null }
            }
        }
    }
    val unitImg = remember(unitBmp) { unitBmp?.asImageBitmap() }
    val badgeFill = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }
    val badgeStroke = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE6000000.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
    }
    Box(
        Modifier.size(EpLayout.btn)
            .epButtonSurface(Ep.Panel2, RoundedCornerShape(2.dp), 4.dp)
            .border(
                if (picking || selected) 2.dp else 1.dp,
                when {
                    // 吸色中: 静态边让位, 白色闪烁外框在绘制阶段画(只重绘不重组)
                    picking -> Color.Transparent
                    selected -> Color.White
                    else -> Ep.Line
                },
                RoundedCornerShape(2.dp)
            )
            .drawWithContent {
                drawContent()
                if (picking) drawSlowBlinkFrame(blink.floatValue, 2.dp, 2.dp)
            }
            .combinedClickable(
                interactionSource = pressSrc,
                indication = null,
                onLongClick = {
                    // 长按: 进入/切换地块吸色器; 再长按同一槽位=取消
                    haptics.performHapticFeedback(
                        androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    if (MapHub.tilePickSlot == slotIndex) MapHub.cancelTilePick()
                    else MapHub.beginTilePick(slotIndex)
                },
                onClick = {
                    UiFeedback.button()
                    if (MapHub.tilePickSlot >= 0) {
                        // 吸色中点任意槽位只取消吸色, 不切地块/不进图集总览
                        MapHub.cancelTilePick()
                    } else if (selected) {
                        // 再点当前选中的地块 → 进入整张地块集总览; 点别的片仍是切换
                        MapHub.showTilesetOverview = true
                        MapHub.showToolSub = false
                    } else MapHub.chooseTile(tileId)
                }
            )
    ) {
        Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            val availW = size.width
            val availH = size.height
            if (availW <= 0f || availH <= 0f) return@Canvas
            val nc = drawContext.canvas.nativeCanvas
            val uimg = unitImg
            if (uimg != null) {
                // 单位地块: 等比 fit 真实实体精灵(不拉伸)
                val bw = uimg.width.coerceAtLeast(1)
                val bh = uimg.height.coerceAtLeast(1)
                val us = minOf(availW / bw.toFloat(), availH / bh.toFloat())
                val uw = (bw * us).roundToInt().coerceAtLeast(1)
                val uh = (bh * us).roundToInt().coerceAtLeast(1)
                drawImage(
                    uimg,
                    dstOffset = IntOffset(
                        ((availW - uw) * 0.5f).roundToInt(),
                        ((availH - uh) * 0.5f).roundToInt()
                    ),
                    dstSize = IntSize(uw, uh),
                    filterQuality = FilterQuality.Low
                )
                // 队伍 id 小徽标(左下角): 队伍色圆底 + 数字 teamId, 半径≈格 0.16 倍, 不遮挡单位
                if (unitTeam in 0 until RwUnitCatalog.TEAM_COUNT) {
                    val teamArgb = RwUnitCatalog.teamColor(unitTeam)
                    val r = (minOf(availW, availH) * 0.16f).coerceIn(2f, 14f)
                    val bx = r + 1f
                    val by = availH - r - 1f
                    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = teamArgb }
                    nc.drawCircle(bx, by, r, fill)
                    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = 0xE6000000.toInt()
                        style = Paint.Style.STROKE
                        strokeWidth = 1f
                    }
                    nc.drawCircle(bx, by, r, ring)
                    val fontPx = r * 1.25f
                    badgeFill.textSize = fontPx
                    badgeStroke.textSize = fontPx
                    badgeStroke.strokeWidth = (fontPx * 0.16f).coerceAtLeast(1f)
                    badgeFill.color = rwTeamTextColor(teamArgb).toArgb()
                    val fm = badgeFill.fontMetrics
                    val baseY = by - (fm.ascent + fm.descent) * 0.5f
                    val label = unitTeam.toString()
                    nc.drawText(label, bx, baseY, badgeStroke)
                    nc.drawText(label, bx, baseY, badgeFill)
                }
                return@Canvas
            }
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
            if (auto) {
                // 具备平铺对象的瓦片: 格中心标白色 AUTO(不画在地图上)
                val fontPx = minOf(availW, availH) * 0.26f
                autoFill.textSize = fontPx
                autoStroke.textSize = fontPx
                autoStroke.strokeWidth = (fontPx * 0.14f).coerceAtLeast(1.5f)
                val fm = autoFill.fontMetrics
                val baseY = availH * 0.5f - (fm.ascent + fm.descent) * 0.5f
                nc.drawText("AUTO", availW * 0.5f, baseY, autoStroke)
                nc.drawText("AUTO", availW * 0.5f, baseY, autoFill)
            }
        }
    }
}

@Composable
private fun MapChromeBottomBar(
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showUpdateDot = UpdateHub.hasUpdate || UpdateHub.readyToInstall
    Box(modifier.fillMaxWidth().height(150.dp)) {
        // 左下: ⚙子菜单 / 小地图 / 地图设置 / 退出; 有更新时设置按钮右上角显示绿点
        MapBottomIcon(
            10,
            Modifier.align(Alignment.BottomStart)
                .padding(start = EpLayout.edge, bottom = EpLayout.bottomY2),
            active = MapHub.showSettingsMenu,
            dot = showUpdateDot,
            onClick = {
                MapHub.showSettingsMenu = !MapHub.showSettingsMenu
                MapHub.showToolSub = false
                if (MapHub.showSettingsMenu) {
                    MapHub.showLayers = false
                    MapHub.showExtraTilesets = false
                    MapHub.showTilingObjects = false
                    MapHub.showMoreTools = false
                    MapHub.showAdjust = false
                    MapHub.showDrawer = false
                }
            }
        )
        // 快捷键位暂时停用(功能已并入左栏第 6 项「更多工具」)
        MapBottomIcon(
            15,
            Modifier.align(Alignment.BottomStart)
                .padding(start = EpLayout.edge, bottom = EpLayout.bottomY1),
            enabled = false,
            onClick = { }
        )
        // 快捷键右边: 抽屉(地图抽屉内容暂时为空)
        MapBottomIcon(
            16,
            Modifier.align(Alignment.BottomStart)
                .padding(start = EpLayout.edge2, bottom = EpLayout.bottomY1),
            active = MapHub.showDrawer,
            onClick = {
                MapHub.showDrawer = !MapHub.showDrawer
                if (MapHub.showDrawer) {
                    MapHub.showSettingsMenu = false
                    MapHub.showMoreTools = false
                    MapHub.showAdjust = false
                    MapHub.showToolSub = false
                    MapHub.showLayers = false
                    MapHub.showTilingObjects = false
                    MapHub.showExtraTilesets = false
                }
            }
        )
        // 右下: 图层(长按=立刻开面板+上下滑切层, 松手落定) / 撤销 / 重做(保存已移入 ⚙ 子菜单)
        // 平铺化视图: 此按钮改为「平铺衔接对象」面板; 组装块视图: 改为「组装块图层」面板
        if (MapHub.draftKind == 2) {
            MapExtraTilesetHoldButton(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = EpLayout.edge, bottom = EpLayout.bottomY2),
                active = MapHub.showExtraTilesets
            )
        } else if (MapHub.scratchMode) {
            MapTilingObjectHoldButton(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = EpLayout.edge, bottom = EpLayout.bottomY2),
                active = MapHub.showTilingObjects,
            )
        } else {
            MapLayerHoldButton(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = EpLayout.edge, bottom = EpLayout.bottomY2),
                active = MapHub.showLayers
            )
        }
        MapBottomIcon(
            7,
            Modifier.align(Alignment.BottomEnd)
                .padding(end = EpLayout.edge2, bottom = EpLayout.bottomY1),
            badge = mapChromeStepBadge(MapHub.undoCount),
            holdRepeat = true,
            onClick = { MapHub.onUndo?.invoke() }
        )
        MapBottomIcon(
            8,
            Modifier.align(Alignment.BottomEnd)
                .padding(end = EpLayout.edge, bottom = EpLayout.bottomY1),
            badge = mapChromeStepBadge(MapHub.redoCount),
            holdRepeat = true,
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
                // 移动是临时工具: 再点一次回到之前的画笔/橡皮/桶/触发器
                onClick = {
                    MapHub.showToolSub = false
                    MapHub.chooseTool(
                        if (MapHub.tool == 4) MapHub.lastDrawTool else 4
                    )
                }
            )
            MapBottomIcon(17, onClick = onZoomIn)
            MapBottomIcon(18, onClick = onZoomOut)
        }
    }
}

// 撤销/重做步数徽标: 最高显示 99, 超过显示 99+
private fun mapChromeStepBadge(n: Int): String = if (n > 99) "99+" else n.toString()

/**
 * 图层按钮(右下):
 * - 短按: 开关图层面板(原逻辑);
 * - 长按 240ms: 立即弹出图层面板(不必等到松手), 之后手指继续上下滑动按 10dp/格
 *   切换当前图层(上滑=更上层, 下滑=更下层), 选中行超出可见区时列表自动跟随滚动;
 *   松手即落定选中的图层并收起面板(短按仍是开关面板, 供面板内操作).
 */
@Composable
private fun MapLayerHoldButton(modifier: Modifier = Modifier, active: Boolean) {
    val src = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (active) Ep.HighlightSel else Ep.Panel2,
        tween(160), label = "map-layer-bg"
    )
    val tint = if (active) Color.Black else Color.White
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Box(
        modifier.size(EpLayout.btn)
            .epButtonSurface(bg, RoundedCornerShape(3.dp), 5.dp)
            .pointerInput(Unit) {
                // 切层灵敏度: 每 10dp 位移切一层(上滑=更上层, 下滑=更下层)
                val stepPx = 10.dp.toPx()
                kotlinx.coroutines.coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        var long = false
                        var lastY = down.position.y
                        var acc = 0f
                        val timer = launch {
                            kotlinx.coroutines.delay(240)
                            long = true
                            MapHub.showLayers = true
                            MapHub.showMinimap = false
                            MapHub.showMoreTools = false
                            MapHub.showAdjust = false
                            MapHub.showSettingsMenu = false
                            MapHub.showToolSub = false
                            haptics.performHapticFeedback(
                                androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        }
                        while (true) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.pressed } ?: break
                            ch.consume()
                            if (long) {
                                acc += ch.position.y - lastY
                                lastY = ch.position.y
                                // 上滑(负 dy) = 选更上层; 下滑 = 更下层; 每跨 40dp 切一层
                                while (acc <= -stepPx) {
                                    acc += stepPx
                                    MapHub.chooseLayer(MapHub.activeLayer + 1)
                                }
                                while (acc >= stepPx) {
                                    acc -= stepPx
                                    MapHub.chooseLayer(MapHub.activeLayer - 1)
                                }
                            } else {
                                lastY = ch.position.y
                            }
                        }
                        timer.cancel()
                        if (long) {
                            // 长按=快速切层: 松手即落定选择并收起面板
                            MapHub.showLayers = false
                        } else {
                            // 短按: 原开关逻辑
                            MapHub.showLayers = !MapHub.showLayers
                            MapHub.showToolSub = false
                            if (MapHub.showLayers) {
                                MapHub.showMinimap = false
                                MapHub.showMoreTools = false
                                MapHub.showAdjust = false
                            }
                            MapHub.showSettingsMenu = false
                        }
                    }
                }
            }
            .pressScale(src),
        contentAlignment = Alignment.Center
    ) {
        EpIcon(9, tint, size = 22.dp)
    }
}

/**
 * 平铺化「平铺衔接对象」按钮(右下):
 * - 短按: 开关「平铺衔接对象」面板;
 * - 长按 240ms: 立即弹出面板, 手指继续上下滑每 10dp 切换选中(上滑=上一个, 下滑=下一个),
 *   滑动期间立即切换当前平铺对象(颜色/方向标记跟随), 松手收起面板.
 */
@Composable
private fun MapTilingObjectHoldButton(modifier: Modifier = Modifier, active: Boolean) {
    val src = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (active) Ep.HighlightSel else Ep.Panel2,
        tween(160), label = "map-tiling-obj-bg"
    )
    val tint = if (active) Color.Black else Color.White
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Box(
        modifier.size(EpLayout.btn)
            .epButtonSurface(bg, RoundedCornerShape(3.dp), 5.dp)
            .pointerInput(Unit) {
                val stepPx = 10.dp.toPx()
                kotlinx.coroutines.coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        var long = false
                        var lastY = down.position.y
                        var acc = 0f
                        var ordered: List<TilingObject> = emptyList()
                        var curIdx = -1
                        val timer = launch {
                            kotlinx.coroutines.delay(240)
                            long = true
                            MapHub.showTilingObjects = true
                            MapHub.showExtraTilesets = false
                            MapHub.showLayers = false
                            MapHub.showMinimap = false
                            MapHub.showMoreTools = false
                            MapHub.showAdjust = false
                            MapHub.showSettingsMenu = false
                            MapHub.showToolSub = false
                            ordered = MapHub.tilingObjectsInPanelOrder()
                            curIdx = ordered.indexOfFirst { it.id == MapHub.enabledTilingId }
                            if (curIdx < 0) curIdx = 0
                            ordered.getOrNull(curIdx)?.let { MapHub.selectTilingEnabled(it.id) }
                            haptics.performHapticFeedback(
                                androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        }
                        while (true) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.pressed } ?: break
                            ch.consume()
                            if (long) {
                                acc += ch.position.y - lastY
                                lastY = ch.position.y
                                // 上滑(负 dy) = 上一个; 下滑 = 下一个; 每跨 10dp 切一个
                                while (acc <= -stepPx) {
                                    acc += stepPx
                                    if (ordered.isNotEmpty()) {
                                        curIdx = (curIdx - 1).coerceAtLeast(0)
                                        MapHub.selectTilingEnabled(ordered[curIdx].id)
                                    }
                                }
                                while (acc >= stepPx) {
                                    acc -= stepPx
                                    if (ordered.isNotEmpty()) {
                                        curIdx = (curIdx + 1).coerceAtMost(ordered.lastIndex)
                                        MapHub.selectTilingEnabled(ordered[curIdx].id)
                                    }
                                }
                            } else {
                                lastY = ch.position.y
                            }
                        }
                        timer.cancel()
                        if (long) {
                            // 长按=快速切换平铺对象: 松手落定并收起面板
                            MapHub.showTilingObjects = false
                        } else {
                            MapHub.showTilingObjects = !MapHub.showTilingObjects
                            MapHub.showToolSub = false
                            if (MapHub.showTilingObjects) {
                                MapHub.showExtraTilesets = false
                                MapHub.showLayers = false
                                MapHub.showMinimap = false
                                MapHub.showMoreTools = false
                                MapHub.showAdjust = false
                            }
                            MapHub.showSettingsMenu = false
                        }
                    }
                }
            }
            .pressScale(src),
        contentAlignment = Alignment.Center
    ) {
        EpIcon(9, tint, size = 22.dp)
    }
}

/**
 * 组装块额外地块集按钮(右下):
 * - 短按: 开关「额外地块集」面板;
 * - 长按 240ms: 立即弹出面板, 手指继续滑动(上下/左右同一手势衔接, 按每帧主方向判定轴):
 *   上下滑每 10dp 切换当前组装图层(上滑=更上层, 下滑=更下层; 单层集除外);
 *   左右滑每 10dp 切换创建集(左滑=列表下一个(更旧), 右滑=上一个(更新));
 *   松手收起面板.
 */
@Composable
private fun MapExtraTilesetHoldButton(modifier: Modifier = Modifier, active: Boolean) {
    val src = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (active) Ep.HighlightSel else Ep.Panel2,
        tween(160), label = "map-extra-bg"
    )
    val tint = if (active) Color.Black else Color.White
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Box(
        modifier.size(EpLayout.btn)
            .epButtonSurface(bg, RoundedCornerShape(3.dp), 5.dp)
            .pointerInput(Unit) {
                val stepPx = 10.dp.toPx()
                kotlinx.coroutines.coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        var long = false
                        var lastX = down.position.x
                        var lastY = down.position.y
                        var accX = 0f
                        var accY = 0f
                        val timer = launch {
                            kotlinx.coroutines.delay(240)
                            long = true
                            MapHub.showExtraTilesets = true
                            MapHub.showTilingObjects = false
                            MapHub.showLayers = false
                            MapHub.showMinimap = false
                            MapHub.showMoreTools = false
                            MapHub.showAdjust = false
                            MapHub.showSettingsMenu = false
                            MapHub.showToolSub = false
                            MapHub.beginQuickSelectExtra()
                            haptics.performHapticFeedback(
                                androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        }
                        while (true) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.pressed } ?: break
                            ch.consume()
                            if (long) {
                                val dx = ch.position.x - lastX
                                val dy = ch.position.y - lastY
                                lastX = ch.position.x
                                lastY = ch.position.y
                                // 按当前移动主方向定轴: 竖直 → 切换当前组装图层; 水平 → 切换创建集.
                                // 换方向时清零另一轴累计, 避免斜向抖动误触; 同一长按内可上下/左右衔接切换.
                                if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
                                    accX += dx
                                    accY = 0f
                                    // 左滑 = 列表下一个创建集(更旧); 右滑 = 上一个(更新)
                                    while (accX <= -stepPx) {
                                        accX += stepPx
                                        MapHub.quickStepExtra(-1)
                                    }
                                    while (accX >= stepPx) {
                                        accX -= stepPx
                                        MapHub.quickStepExtra(1)
                                    }
                                } else {
                                    accY += dy
                                    accX = 0f
                                    // 上滑 = 更上层; 下滑 = 更下层
                                    while (accY <= -stepPx) {
                                        accY += stepPx
                                        MapHub.quickStepAssembleLayer(-1)
                                    }
                                    while (accY >= stepPx) {
                                        accY -= stepPx
                                        MapHub.quickStepAssembleLayer(1)
                                    }
                                }
                            } else {
                                lastX = ch.position.x
                                lastY = ch.position.y
                            }
                        }
                        timer.cancel()
                        if (long) {
                            if (MapHub.extraTilesets.isEmpty()) {
                                MapHub.cancelQuickSelectExtra()
                            } else {
                                MapHub.commitQuickSelectExtra()
                            }
                            MapHub.showExtraTilesets = false
                        } else {
                            MapHub.showExtraTilesets = !MapHub.showExtraTilesets
                            MapHub.showToolSub = false
                            if (MapHub.showExtraTilesets) {
                                MapHub.showTilingObjects = false
                                MapHub.showLayers = false
                                MapHub.showMinimap = false
                                MapHub.showMoreTools = false
                                MapHub.showAdjust = false
                            }
                            MapHub.showSettingsMenu = false
                        }
                    }
                }
            }
            .pressScale(src),
        contentAlignment = Alignment.Center
    ) {
        EpIcon(9, tint, size = 22.dp)
    }
}

@Composable
private fun MapBottomIcon(
    icon: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    active: Boolean = false,
    badge: String? = null,
    subIcon: Boolean = false,
    enabled: Boolean = true,
    holdRepeat: Boolean = false,
    dot: Boolean = false,
) {
    val src = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (active) Ep.HighlightSel else Ep.Panel2,
        tween(160), label = "map-bottom-bg"
    )
    val tint = when {
        !enabled -> Color.White.copy(alpha = 0.28f)
        active -> Color.Black
        else -> Color.White
    }
    val clickMod = if (holdRepeat) {
        Modifier.holdRepeatClick(UndoRepeatPrefs.on, onClick)
    } else {
        Modifier.epClickable(enabled = enabled, interactionSource = src, indication = null) { onClick() }
    }
    Box(
        modifier.size(EpLayout.btn)
            .epButtonSurface(bg, RoundedCornerShape(3.dp), 5.dp)
            .then(clickMod)
            .pressScale(src),
        contentAlignment = Alignment.Center
    ) {
        if (subIcon) SubIcon(icon, tint, size = 22.dp)
        else EpIcon(icon, tint, size = 22.dp)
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
        if (dot) {
            UpdateDotBadge(Modifier.align(Alignment.TopEnd).padding(3.dp))
        }
    }
}
