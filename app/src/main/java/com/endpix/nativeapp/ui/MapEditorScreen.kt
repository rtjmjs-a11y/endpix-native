package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 地图视口手势 → 原生。MainActivity 注入。 */
object MapInput {
    var down: ((Float, Float) -> Unit)? = null
    var move: ((Float, Float) -> Unit)? = null
    var up: ((Float, Float) -> Unit)? = null
    var cancel: ((Float, Float) -> Unit)? = null
    var pan: ((Float, Float) -> Unit)? = null
    var zoomBegin: ((Float, Float) -> Unit)? = null
    var zoomTo: ((Float, Float, Float) -> Unit)? = null
    var zoomEnd: (() -> Unit)? = null
    // 小地图: 缩略图 [w,h,...ARGB] / 视口 [zoom,panX,panY,vw,vh,inL,inT] / 点按定位
    // 图层 / 触发器 / 地块属性编辑
    var layerAdd: ((Int) -> Unit)? = null
    var layerRemove: ((Int) -> Unit)? = null
    var layerMove: ((Int, Int) -> Unit)? = null
    var layerRename: ((Int, String) -> Unit)? = null
    var layerOpacity: ((Int, Float) -> Unit)? = null
    var layerOpacityCommit: ((Int, Float, Float) -> Unit)? = null
    var zoomBy: ((Float) -> Unit)? = null
    var objUpdate: ((Int, Int, Int, Int, Int, Int, String, String, String) -> Unit)? = null
    var objRemove: ((Int, Int) -> Unit)? = null
    var tilePropSet: ((Int, Int, String, String) -> Unit)? = null
    var tilePropGet: ((Int) -> String?)? = null
    var tilePropsAll: (() -> String?)? = null
    var applyGrid: ((Int, IntArray, Boolean) -> Unit)? = null
    // 删除地块集块后清除地图中属于该块的已绘制地块
    var clearTilesByIds: ((IntArray) -> Unit)? = null
    // 平铺对象/中心类型更新后, 让原生按最新配置重排当前地图层的 13 块衔接(修复旧占位/错配)
    var tilingRepairLayer: ((Int) -> Unit)? = null
    // 矩形填充(layer,x0,y0,x1,y1,id) — 油漆桶子菜单「清空整层」用
    var fillRect: ((Int, Int, Int, Int, Int, Int) -> Unit)? = null
    // 平铺化: 一键 13 块八向衔接整张草稿
    var tilingApply: (() -> Unit)? = null
    // 平铺化: 识别草稿里的源地块集整块(平铺衔接对象面板用)
    var tilingProbe: (() -> Unit)? = null
    var tilingActive: (() -> Int)? = null
    // 地图 AUTO 标记: 可见视口内具备平铺对象的格(扁平 [count,x,y,...])
    var autoCells: (() -> IntArray?)? = null
    // 平铺化草稿地图周期落盘
    var scratchPoll: (() -> Unit)? = null
    // 组装块当前草稿/组装地块集网格快照: [w,h,count, idx,id,...] (稀疏非空格)
    var scratchGrid: (() -> IntArray?)? = null
    // 全部组装地块集网格快照: Map<tsId, [w,h,count,idx,id,...]> (参数: 列表, 地图id, 激活tsId, draftKind)
    var assembledGrids: ((List<ExtraTileset>, Int, Int, Int) -> Map<Int, IntArray>?)? = null
    // 指定组装地块集全部分层网格: Map<地图层下标, [w,h,count,idx,id,...]> (参数: setId, 地图id, draftKind)
    var assembledLayerGrids: ((Int, Int, Int) -> Map<Int, IntArray>?)? = null
    // 图形工具拖动预览: [active, x0, y0, x1, y1] (地块坐标)
    var shapeState: ((IntArray) -> Unit)? = null
    // 框选工具选区: [has, x0, y0, x1, y1, mode] (地块坐标; mode 0=矩形 1=套索)
    var marqueeState: ((IntArray) -> Unit)? = null
    // 套索选区顶点: out[0]=n, 之后成对坐标; 返回 n
    var selPoints: ((IntArray) -> Int)? = null
    // 框选模式下发(0=基础 1=套索) / 作用层(当前层/全部层) / 裁剪复制(同步) / 删除 / 取消选区
    var selModeSet: ((Int) -> Unit)? = null
    var selAllLayersSet: ((Boolean) -> Unit)? = null
    var selCapture: ((Boolean) -> IntArray?)? = null
    var selDelete: (() -> Boolean)? = null
    var selCancel: (() -> Unit)? = null
    // 上次裁剪/复制粘贴放置: begin(w,h,ox,oy,allLayers,data=[entryCount,(layer,ids...)...]) / 确认 / 取消
    var pasteBegin: ((Int, Int, Int, Int, Boolean, IntArray) -> Unit)? = null
    var pasteConfirm: (() -> Unit)? = null
    var pasteCancel: (() -> Unit)? = null
    // 粘贴放置态: [active, gx, gy] (gx/gy=剪贴板左上角地块坐标; -1=尚未落指)
    var pasteState: ((IntArray) -> Unit)? = null
    // 套索/多边形顶点: out[0]=n, 之后成对坐标; 返回 n
    var shapePoints: ((IntArray) -> Int)? = null
    var appendTiles: (() -> Unit)? = null
    var thumb: ((Int) -> IntArray?)? = null
    // 导出用: RW 风格小地图底图(maxSide, baseLayer, itemsLayer) -> [w,h,...ARGB]
    var minimapBase: ((Int, Int, Int) -> IntArray?)? = null
    // 导出用: 图层里查找指定 tile id 的位置 -> [count, x0,y0,id0, ...]
    var findTiles: ((Int, IntArray) -> IntArray?)? = null
    var thumbRev: (() -> Int)? = null
    // 地图撤销/重做计数摘要(撤销重做后立刻变化; 单位叠层据此立即刷新, 避免撤销时单位闪现)
    var undoRev: (() -> Int)? = null
    var view: (() -> FloatArray?)? = null
    // 单位叠层: 精灵纹理上传 / 实例列表下发 / 清空(交给原生与地图同一 GL 帧绘制, 缩放/铺地块不闪)
    var unitSpritePut: ((Int, Int, Int, IntArray) -> Unit)? = null
    var unitOverlaySet: ((IntArray, FloatArray) -> Unit)? = null
    var unitOverlayReset: (() -> Unit)? = null
    var unitOverlayEpoch: (() -> Int)? = null
    // 触发器对象位置轻量同步(版本号变了才重新解析): 供标签/属性层逐帧跟随拖动
    var objSync: (() -> Unit)? = null
    // 触发器选择锁定(layer,id): layer<0/id<=0 = 自由模式
    var trigLock: ((Int, Int) -> Unit)? = null
    var centerOn: ((Float, Float, Boolean) -> Unit)? = null
    // 地块吸色器: 屏幕坐标 → 地图该处最上层地块 id (无地块返回 0)
    var pickTile: ((Float, Float) -> Int)? = null
    // 单位长移: 读取指定图层格 tile id / 同层移动地块(单步撤销)
    var tileAt: ((Int, Int, Int) -> Int)? = null
    var moveTile: ((Int, Int, Int, Int, Int) -> Unit)? = null
}

/** 屏幕坐标 → 地图地块坐标(与 MainActivity 平铺点击公式一致). */
private fun mapScreenToCell(x: Float, y: Float): Pair<Int, Int>? {
    val v = try { MapInput.view?.invoke() } catch (_: Throwable) { null } ?: return null
    if (v.size < 7 || v[0] <= 0.001f) return null
    val tab = MapHub.activeTab() ?: return null
    val tw = tab.tileW.coerceAtLeast(1)
    val th = tab.tileH.coerceAtLeast(1)
    val tx = kotlin.math.floor(((x - v[5]) / v[0] + v[1]) / tw).toInt()
    val ty = kotlin.math.floor(((y - v[6]) / v[0] + v[2]) / th).toInt()
    return tx to ty
}

/** Units 层单位放置: 当前工具为画笔、当前层是 Units 层、选中地块是可放置的 Base64 单位地块. */
private fun unitPlacementContext(): Triple<Int, Int, Int>? {
    if (MapHub.draftKind != 0 || MapHub.tool != 0) return null
    val unitsIdx = MapHub.unitsLayerIndex()
    if (unitsIdx < 0 || MapHub.activeLayer != unitsIdx) return null
    val tileId = MapHub.selectedTile
    if (tileId <= 0) return null
    if (!MapHub.isUnitEntityTile(tileId)) return null
    return Triple(unitsIdx, tileId, MapHub.activeTab()?.wTiles ?: 0)
}

private suspend fun PointerInputScope.mapGestures() {
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false)
        // 地块吸色器模式: 单指轻点地图吸取该处地块到长按的右侧槽位; 拖动/双指取消吸色, 不落笔
        if (MapHub.tilePickSlot >= 0) {
            val slop = viewConfiguration.touchSlop
            var moved = false
            var multi = false
            var upX = first.position.x
            var upY = first.position.y
            while (true) {
                val ev = awaitPointerEvent()
                val pressed = ev.changes.count { it.pressed }
                if (pressed >= 2) multi = true
                val ch = ev.changes.firstOrNull { it.id == first.id } ?: ev.changes.firstOrNull()
                if (ch != null) {
                    upX = ch.position.x; upY = ch.position.y
                    if ((ch.position - first.position).getDistance() > slop) moved = true
                    if (!ch.pressed) break
                }
                if (pressed == 0) break
                ev.changes.forEach { it.consume() }
            }
            if (!moved && !multi && MapHub.tilePickSlot >= 0) {
                val tid = try { MapInput.pickTile?.invoke(upX, upY) ?: 0 } catch (_: Throwable) { 0 }
                if (tid > 0) MapHub.applyPickedTile(tid)
                // 没吸到地块(空白/出界)时保持吸色模式, 可继续点
            } else {
                MapHub.cancelTilePick()
            }
            return@awaitEachGesture
        }
        val hand = MapHub.tool == 4
        val unitCtx = if (!hand) unitPlacementContext() else null
        val unitsIdx = unitCtx?.first ?: -1
        val unitTileId = unitCtx?.second ?: 0
        val unitMapW = unitCtx?.third ?: (MapHub.activeTab()?.wTiles ?: 0)
        val unitMapH = MapHub.activeTab()?.hTiles ?: 0
        fun cellOk(tx: Int, ty: Int) = tx >= 0 && ty >= 0 && tx < unitMapW && ty < unitMapH

        // 画笔子菜单「单位长移」: 长按 Units 层已有单位 → 进入拖动移动(单次点击仍按正常放置/落笔)
        val moveLayer = if (MapHub.tool == 0 && MapHub.draftKind == 0 && MapHub.unitLongMove) {
            val ui = MapHub.unitsLayerIndex()
            if (ui >= 0 && MapHub.activeLayer == ui && !MapHub.layerLocked(ui)) ui else -1
        } else -1
        val firstCell = mapScreenToCell(first.position.x, first.position.y)
        var pendingMove = false
        var moveSrcId = 0
        var moveSrcTx = -1
        var moveSrcTy = -1
        var moveMode = false
        var longMoveDeadline = 0L
        if (moveLayer >= 0 && firstCell != null && cellOk(firstCell.first, firstCell.second)) {
            val tid = try {
                MapInput.tileAt?.invoke(moveLayer, firstCell.first, firstCell.second) ?: 0
            } catch (_: Throwable) { 0 }
            if (tid > 0 && MapHub.unitTileEntity(tid) != null) {
                pendingMove = true
                moveSrcId = tid
                moveSrcTx = firstCell.first
                moveSrcTy = firstCell.second
                longMoveDeadline = android.os.SystemClock.uptimeMillis() + viewConfiguration.longPressTimeoutMillis
            }
        }

        var unitGhostMode = unitCtx != null && !pendingMove
        var ghostTx = -1
        var ghostTy = -1
        if (unitGhostMode) {
            val c = firstCell ?: mapScreenToCell(first.position.x, first.position.y)
            if (c != null && cellOk(c.first, c.second)) {
                ghostTx = c.first; ghostTy = c.second
                MapHub.beginUnitGhost(unitTileId, ghostTx, ghostTy)
            }
        }
        var painting = !hand && !unitGhostMode && !pendingMove
        var downSent = false
        var lastX = first.position.x
        var lastY = first.position.y
        var pinching = false
        var pinchId1: androidx.compose.ui.input.pointer.PointerId? = null
        var pinchId2: androidx.compose.ui.input.pointer.PointerId? = null
        var pinchBaseDist = 1f
        var pinchAnchorX = 0f
        var pinchAnchorY = 0f
        var panning = false
        var panId: androidx.compose.ui.input.pointer.PointerId? = null
        var panLastX = 0f
        var panLastY = 0f

        fun sendDown() {
            if (painting && !downSent) {
                MapInput.down?.invoke(lastX, lastY)
                downSent = true
            }
        }

        while (true) {
            val ev2 = awaitPointerEvent()
            val pressed = ev2.changes.count { it.pressed }

            if (pendingMove) {
                val ch = ev2.changes.firstOrNull { it.id == first.id } ?: ev2.changes.firstOrNull()
                val multi = pressed >= 2
                val released = ch == null || !ch.pressed
                val longReached = android.os.SystemClock.uptimeMillis() >= longMoveDeadline
                if (multi) {
                    // 第二指落下: 放弃长移候选, 交给下方双指缩放/平移
                    pendingMove = false
                } else if (released) {
                    pendingMove = false
                    if (longReached) {
                        // 长按后原地松手: 不放置也不移动
                        ev2.changes.forEach { it.consume() }
                        return@awaitEachGesture
                    }
                    // 未达长按即松手: 保持普通单次点击放置单位/画笔落笔
                    val px = ch?.position?.x ?: first.position.x
                    val py = ch?.position?.y ?: first.position.y
                    if (unitCtx != null) {
                        val c = mapScreenToCell(px, py) ?: firstCell
                        if (c != null && cellOk(c.first, c.second)) {
                            try {
                                MapInput.fillRect?.invoke(unitCtx.first, c.first, c.second, c.first, c.second, unitCtx.second)
                            } catch (_: Throwable) { }
                        }
                    } else {
                        MapInput.down?.invoke(first.position.x, first.position.y)
                        MapInput.up?.invoke(px, py)
                    }
                    ev2.changes.forEach { it.consume() }
                    return@awaitEachGesture
                } else if (longReached) {
                    // 长按达到阈值(收到首个事件时判定): 拿起源单位进入拖动移动模式
                    pendingMove = false
                    moveMode = true
                    ghostTx = moveSrcTx
                    ghostTy = moveSrcTy
                    MapHub.beginUnitGhost(moveSrcId, moveSrcTx, moveSrcTy)
                    if (ch != null) {
                        val c = mapScreenToCell(ch.position.x, ch.position.y)
                        if (c != null && cellOk(c.first, c.second) &&
                            (c.first != ghostTx || c.second != ghostTy)) {
                            ghostTx = c.first; ghostTy = c.second
                            MapHub.moveUnitGhost(ghostTx, ghostTy)
                        }
                        ch.consume()
                    }
                    continue
                } else {
                    val moved = ch != null &&
                        (ch.position - first.position).getDistance() > viewConfiguration.touchSlop
                    if (moved && ch != null) {
                        // 提前拖动: 转为正常放置幽灵 / 画笔绘制
                        pendingMove = false
                        if (unitCtx != null) {
                            unitGhostMode = true
                            val c = mapScreenToCell(ch.position.x, ch.position.y)
                            if (c != null && cellOk(c.first, c.second)) {
                                ghostTx = c.first; ghostTy = c.second
                                MapHub.beginUnitGhost(unitCtx.second, ghostTx, ghostTy)
                            }
                        } else {
                            painting = true
                            lastX = first.position.x; lastY = first.position.y
                            sendDown()
                            MapInput.move?.invoke(ch.position.x, ch.position.y)
                            lastX = ch.position.x; lastY = ch.position.y
                        }
                        ev2.changes.forEach { it.consume() }
                        continue
                    }
                    ev2.changes.forEach { it.consume() }
                    continue
                }
            }

            if (!pinching && pressed >= 2) {
                if (moveMode) {
                    moveMode = false
                    MapHub.hideUnitGhost()
                }
                if (unitGhostMode) {
                    unitGhostMode = false
                    MapHub.hideUnitGhost()
                }
                // 第二指落下: 取消当前笔画/拖拽。触发器在原生 action3 里改成
                // "已有对象提交保持当前位置, 新建中的对象丢弃", 抓着的触发器不会弹回原位。
                if (painting) {
                    if (downSent) MapInput.cancel?.invoke(lastX, lastY)
                    painting = false
                }
                val pts = ev2.changes.filter { it.pressed }.take(2)
                if (pts.size >= 2) {
                    pinchId1 = pts[0].id
                    pinchId2 = pts[1].id
                    pinchBaseDist = (pts[0].position - pts[1].position).getDistance().coerceAtLeast(1f)

                    val c = (pts[0].position + pts[1].position) * 0.5f
                    pinchAnchorX = c.x
                    pinchAnchorY = c.y
                    MapInput.zoomBegin?.invoke(c.x, c.y)
                    pinching = true
                    panning = false
                    panId = null
                }
                ev2.changes.forEach { it.consume() }
                continue
            }

            if (pinching) {
                val p1 = ev2.changes.firstOrNull { it.id == pinchId1 && it.pressed }
                val p2 = ev2.changes.firstOrNull { it.id == pinchId2 && it.pressed }
                if (p1 != null && p2 != null) {
                    // 绝对比例: 当前两指距离 / 按下时基准距离。
                    // 不用 calculateZoom 累乘(指针集合变化的帧会突跳)。
                    val d = (p1.position - p2.position).getDistance().coerceAtLeast(1f)
                    val factor = (d / pinchBaseDist).coerceIn(0.05f, 20f)

                    // 和画布一致: 起点画布点跟住当前双指中点 → 捏合同时可平移;
                    // 焦点用当前中点, 不再固定在起手点(否则双指同向移动画布不动)。
                    val c = (p1.position + p2.position) * 0.5f
                    MapInput.zoomTo?.invoke(factor, c.x, c.y)
                    ev2.changes.forEach { it.consume() }
                } else {
                    // 双指→单指: 结束缩放, 剩余手指从当前位置重新开始平移(不跳)
                    MapInput.zoomEnd?.invoke()
                    pinching = false
                    pinchId1 = null
                    pinchId2 = null
                    panning = pressed == 1
                    panId = null
                    if (!panning && pressed == 0) break
                }
                continue
            }

            if (moveMode) {
                val ch = ev2.changes.firstOrNull { it.id == first.id } ?: ev2.changes.firstOrNull()
                if (ch == null) {
                    moveMode = false
                    MapHub.hideUnitGhost()
                    break
                }
                if (ch.pressed) {
                    val c = mapScreenToCell(ch.position.x, ch.position.y)
                    if (c != null && cellOk(c.first, c.second) &&
                        (c.first != ghostTx || c.second != ghostTy)) {
                        ghostTx = c.first; ghostTy = c.second
                        MapHub.moveUnitGhost(ghostTx, ghostTy)
                    }
                    ch.consume()
                } else {
                    val c = mapScreenToCell(ch.position.x, ch.position.y)
                    moveMode = false
                    if (c != null && cellOk(c.first, c.second) &&
                        (c.first != moveSrcTx || c.second != moveSrcTy)) {
                        try {
                            MapInput.moveTile?.invoke(moveLayer, moveSrcTx, moveSrcTy, c.first, c.second)
                        } catch (_: Throwable) { }
                        // 幽灵保持到原生移动落地(撤销计数变化/单位列表更新)再隐藏, 避免闪一下
                        MapHub.endUnitGhostDrag()
                    } else {
                        MapHub.hideUnitGhost()
                    }
                    ch.consume()
                    break
                }
                continue
            }

            if (unitGhostMode) {
                val ch = ev2.changes.firstOrNull { it.id == first.id } ?: ev2.changes.firstOrNull()
                if (ch == null) {
                    unitGhostMode = false
                    MapHub.hideUnitGhost()
                    break
                }
                if (ch.pressed) {
                    val c = mapScreenToCell(ch.position.x, ch.position.y)
                    if (c != null && cellOk(c.first, c.second) &&
                        (c.first != ghostTx || c.second != ghostTy)) {
                        ghostTx = c.first; ghostTy = c.second
                        if (MapHub.unitGhostActive) MapHub.moveUnitGhost(ghostTx, ghostTy)
                        else MapHub.beginUnitGhost(unitTileId, ghostTx, ghostTy)
                    }
                    ch.consume()
                } else {
                    val c = mapScreenToCell(ch.position.x, ch.position.y)
                    if (c != null && cellOk(c.first, c.second)) {
                        val tx = c.first; val ty = c.second
                        try {
                            MapInput.fillRect?.invoke(unitsIdx, tx, ty, tx, ty, unitTileId)
                        } catch (_: Throwable) { }
                    }
                    unitGhostMode = false
                    // 保持幽灵显示到 MapUnitOverlay 确认新单位已进 items 再隐藏(松手瞬间不闪空)
                    MapHub.endUnitGhostDrag()
                    ch.consume()
                    break
                }
                continue
            }

            if (panning || hand) {
                // 单指平移用自家增量: 手指数量变化(双指→单指)时 Compose calculatePan 会跳
                val ch = ev2.changes.firstOrNull { it.pressed && (panId == null || it.id == panId) }
                    ?: ev2.changes.firstOrNull { it.pressed }
                if (ch != null) {
                    if (panId == null || ch.id != panId) {
                        panId = ch.id
                        panLastX = ch.position.x
                        panLastY = ch.position.y
                    } else {
                        val dx = ch.position.x - panLastX
                        val dy = ch.position.y - panLastY
                        if (dx != 0f || dy != 0f) {
                            MapInput.pan?.invoke(dx, dy)
                            panLastX = ch.position.x
                            panLastY = ch.position.y
                        }
                    }
                    ch.consume()
                }
                if (pressed == 0) break
                continue
            }

            if (painting) {
                val ch = ev2.changes.firstOrNull { it.id == first.id } ?: ev2.changes.firstOrNull()
                if (ch == null) break
                if (ch.pressed) {
                    if (!downSent) sendDown()
                    if (ch.position.x != lastX || ch.position.y != lastY) {
                        MapInput.move?.invoke(ch.position.x, ch.position.y)
                        lastX = ch.position.x; lastY = ch.position.y
                    }
                } else {
                    if (!downSent) sendDown()
                    MapInput.up?.invoke(ch.position.x, ch.position.y)
                    painting = false
                    break
                }
            } else {
                if (pressed == 0) break
            }
        }
    }
}

@Composable
fun MapEditorScreen(
    refOn: Boolean = false,
    refBitmap: android.graphics.Bitmap? = null,
    refScale: Float = 1f,
    refX: Float = -1f,
    refY: Float = 68f,
    onRefOn: (Boolean) -> Unit = {},
    onPickRefImage: () -> Unit = {},
    onRefScale: (Float) -> Unit = { },
    onRefPos: (Float, Float) -> Unit = { _, _ -> },
    onRefBounds: (androidx.compose.ui.geometry.Rect) -> Unit = { },
) {
    if (!MapHub.visible) return
    val chromeCtx = LocalContext.current
    val toggleMapMinimap: () -> Unit = {
        MapHub.showMinimap = !MapHub.showMinimap
        if (MapHub.showMinimap) MapHub.showLayers = false
        chromeCtx.getSharedPreferences("endpix", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("mapMmOn", MapHub.showMinimap).apply()
    }
    BackHandler { MapHub.onExit?.invoke() }
    // 离开地图模式时复位地图设置浮层
    DisposableEffect(Unit) {
        onDispose {
            MapHub.hideUnitGhost()
            MapHub.showMoreTools = false
            MapHub.showSettingsMenu = false
            MapHub.showAdjust = false
            MapHub.showDrawer = false
            MapHub.showWorkspaceSwitch = false
            MapHub.showTriggerPicker = false
            MapHub.clearTriggerLock()
            MapHub.stopGroundFlash()
        }
    }
    // 切到平铺化/组装块或没有 Ground 层时停止持续未满闪烁(满/未满不影响开关)
    LaunchedEffect(MapHub.draftKind, MapHub.groundLayer) {
        if (MapHub.groundFlashEnabled && (MapHub.draftKind != 0 || MapHub.groundLayer < 0)) {
            MapHub.stopGroundFlash()
        }
    }
    // 切换地图/工作区时恢复触发器自由模式
    LaunchedEffect(MapHub.visible, MapHub.activeId) {
        MapHub.hideUnitGhost()
        if (MapHub.visible) MapHub.clearTriggerLock()
    }
    LaunchedEffect(MapHub.draftKind) {
        if (MapHub.draftKind != 0) MapHub.clearTriggerLock()
    }
    // 锁定的触发器被删除/切走时自动回自由模式
    LaunchedEffect(MapHub.trigLockLayer, MapHub.trigLockId, MapHub.triggerObjs) {
        if (MapHub.trigLockActive && MapHub.triggerObjs.none {
                it.layer == MapHub.trigLockLayer && it.id == MapHub.trigLockId }) {
            MapHub.clearTriggerLock()
        }
    }
    // 当前框选模式/作用层同步给原生(切图/重进地图后恢复)
    LaunchedEffect(MapHub.selMode) {
        MapInput.selModeSet?.invoke(MapHub.selMode)
    }
    LaunchedEffect(MapHub.selAllLayers) {
        MapInput.selAllLayersSet?.invoke(MapHub.selAllLayers)
    }
    // 组装块当前层固定跟随地图地块层(排除触发器层): 地图图层结构变化时校正当前层
    LaunchedEffect(MapHub.draftKind, MapHub.layerCount, MapHub.layerMeta) {
        if (MapHub.draftKind == 2) MapHub.ensureAssembleLayerValid()
    }
    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            // 触发器工具: 拖动对象时 10Hz 刷新, 标签/选中框跟手; 其它工具 3Hz 足够
            if (tick % 3 == 0 || MapHub.tool == 5) MapHub.onRefresh?.invoke()
            if (tick % 3 == 0) MapInput.scratchPoll?.invoke()
            try {
                val v = MapInput.view?.invoke()
                if (v != null && v.size >= 7 && v[0] > 0.001f) {
                    val pct = (v[0] * 100f).toInt().coerceIn(1, 100000)
                    if (pct != MapHub.viewZoomPct) MapHub.viewZoomPct = pct
                }
            } catch (_: Throwable) { }
            tick++
            delay(100)
        }
    }
    Box(Modifier.fillMaxSize()) {
        // 视口手势层(最底): 面板在它上面, 点面板不会落笔
        Box(Modifier.fillMaxSize().pointerInput(Unit) { mapGestures() })

        // 图形工具拖动预览(半透明高亮将落笔的地块; 不吃触摸)
        MapShapeOverlay()

        // 对称绘制对称轴提示线(开启时显示; 纯绘制不吃触摸)
        MapSymmetryOverlay()

        // 框选工具选区叠层(仅显示选区; 不吃触摸)
        MapMarqueeOverlay()

        // Ground 层未填充区域红白交替闪烁叠层(纯显示; 不吃触摸)
        MapGroundFlashOverlay()

        // Units 层 Base64 空图像单位地块的真实实体叠层(纯显示; 不吃触摸)
        MapUnitOverlay()

        // ⚙ 子菜单 / 更多工具 / 调整设置展开时: 点画布只收起浮层, 不落笔
        if (MapHub.showSettingsMenu || MapHub.showMoreTools || MapHub.showAdjust ||
            MapHub.showDrawer || MapHub.showWorkspaceSwitch) {
            Box(
                Modifier.fillMaxSize()
                    .clickable(interactionSource = null, indication = null) {
                        MapHub.showSettingsMenu = false
                        MapHub.showMoreTools = false
                        MapHub.showAdjust = false
                        MapHub.showDrawer = false
                        MapHub.showWorkspaceSwitch = false
                    }
            )
        }

        // 边缘坐标标尺: 手势层之上、工具栏/面板之下, 纯绘制不吃触摸
        MapRulerOverlay()

        // 触发器小字标签: 画布之上、工具栏/面板之下, 纯绘制不吃触摸
        TriggerLabelOverlay()
        TriggerPropsOverlay()

        // 画布同款外框: 左工具栏 / 右地块列 / 底部按钮
        // 放大/缩小倍率与画布一致: 画布 nativeZoom(2.0f) / nativeZoom(0.5f)
        MapEditorChrome(
            onZoomIn = { MapInput.zoomBy?.invoke(2.0f) },
            onZoomOut = { MapInput.zoomBy?.invoke(0.5f) }
        )

        // 框选操控面板(与画布 SelectionOpsPanel 同款): 贴选区/粘贴落点右下角, 仅按钮吃点击
        MapSelectionOpsPanel()

        // 参考图: 和画布同一个浮动面板(地图场景也显示)
        MotionPanel(refOn, side = 0) {
            ReferencePanel(
                bitmap = refBitmap, scale = refScale, xDp = refX, yDp = refY,
                onScale = onRefScale, onPos = onRefPos, onPickImage = onPickRefImage,
                onBounds = onRefBounds
            )
        }

        // ⚙ 子菜单: 调整设置(独立对话框) / 保存 / 存为模板 / 草稿空地图
        if (MapHub.showSettingsMenu) {
            MapSettingsMenu(
                onAdjust = {
                    MapHub.showSettingsMenu = false
                    MapHub.showAdjust = true
                },
                onExportSave = {
                    MapHub.showSettingsMenu = false
                    MapHub.onExportSave?.invoke()
                },
                onTemplate = {
                    MapHub.showSettingsMenu = false
                    MapHub.onSaveAsTemplate?.invoke()
                },
                onSaveCache = {
                    MapHub.showSettingsMenu = false
                    MapHub.onSaveCache?.invoke()
                },
                onResize = {
                    MapHub.showSettingsMenu = false
                    MapHub.showResize = true
                },
                onLoadMap = {
                    MapHub.showSettingsMenu = false
                    MapHub.onLoadMap?.invoke()
                },
                modifier = Modifier.align(Alignment.BottomStart).padding(
                    start = EpLayout.edge + EpLayout.btn + 6.dp,
                    bottom = EpLayout.bottomY2
                )
            )
        }

        // 顶部状态角标: 草稿地图视图 / 印章模式
        if (MapHub.scratchMode || MapHub.stampW > 0) {
            // 避让标签栏下方的图层信息条: 贴在它下面显示(标签栏隐藏时回退到 72dp)
            val statusTop = if (TabBarMetrics.badgeBottomDp > 0.dp)
                maxOf(72.dp, TabBarMetrics.badgeBottomDp + 4.dp) else 72.dp
            Column(
                Modifier.align(Alignment.TopCenter).padding(top = statusTop),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (MapHub.scratchMode) {
                    Box(
                        Modifier
                            .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(4.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            if (MapHub.draftKind == 2)
                                i18n("组装块（独立尺寸·独立存档）", "Assembly blocks (separate size · separately saved)", "Blok rakitan (ukuran terpisah · tersimpan terpisah)", "Сборочные блоки (отдельный размер · сохраняется отдельно)")
                            else
                                i18n("平铺化（独立尺寸·单层·独立存档）", "Tiling draft (separate size · single layer · separately saved)", "Draf penataan (ukuran terpisah · satu lapisan · tersimpan terpisah)", "Чертеж плитки (отдельный размер · один слой · сохраняется отдельно)"),
                            color = Color.White, fontSize = 8.5.sp, fontWeight = FontWeight.Medium
                        )
                    }
                }
                if (MapHub.stampW > 0 && MapHub.stampH > 0) {
                    Box(
                        Modifier
                            .background(Ep.Panel.copy(alpha = 0.85f), RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Accent.copy(alpha = 0.8f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            i18n("印章 ${MapHub.stampW}×${MapHub.stampH}", "Seal ${MapHub.stampW}×${MapHub.stampH}", "Segel ${MapHub.stampW}×${MapHub.stampH}", "Печать ${MapHub.stampW}×${MapHub.stampH}"),
                            color = Ep.Accent, fontSize = 8.5.sp, fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        if (MapHub.showMinimap) {
            MapMinimapPanel(Modifier.align(Alignment.TopStart))
        }

        // 图层面板: 右侧悬浮(当前层摘要/增删/上下移/显隐/锁定/不透明度)
        // 平铺化视图下该位置改为「平铺衔接对象」面板(中间地块/外八角/内四角)
        var editObj by remember { mutableStateOf(false) }
        var confirmDelTrigger by remember { mutableStateOf(false) }
        if (MapHub.showLayers && !MapHub.scratchMode) {
            MapLayerPanel(
                onClose = { MapHub.showLayers = false },
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 104.dp, end = 8.dp)
            )
        }
        if (MapHub.showTilingObjects && MapHub.draftKind == 1) {
            MapTilingObjectsPanel(
                onClose = { MapHub.showTilingObjects = false },
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 104.dp, end = 8.dp)
            )
        }
        if (MapHub.showExtraTilesets && MapHub.draftKind == 2) {
            AssembleLayerPanel(
                onClose = { MapHub.showExtraTilesets = false },
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 104.dp, end = 8.dp)
            )
        }
        // 地图抽屉(暂时为空): 位于底部按钮上方, 同画布抽屉位置
        if (MapHub.showDrawer) {
            MapDrawerPanel(
                onClose = { MapHub.showDrawer = false },
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = EpLayout.bottomY2 + EpLayout.btn + 6.dp)
            )
        }
        // 更多工具(左栏第 6 项): 地图显示开关面板, 浮在工具栏右侧
        if (MapHub.showMoreTools) {
            MapMoreToolsPanel(
                refOn = refOn, onRefOn = onRefOn,
                minimapOn = MapHub.showMinimap, onMinimapOn = toggleMapMinimap,
                onClose = { MapHub.showMoreTools = false },
                modifier = Modifier.align(Alignment.CenterStart)
                    .padding(start = EpLayout.edge + EpLayout.btn + 6.dp)
            )
        }
        // 工具子菜单: 触发器(5)跟随右侧触发器按钮定位; 其余工具(画笔/橡皮/油漆桶/图形/平铺化)浮在左栏对应行右侧
        if (MapHub.visible && MapHub.showToolSub &&
            (MapHub.tool == 0 || MapHub.tool == 1 || MapHub.tool == 2 ||
                MapHub.tool == 3 || MapHub.tool == 5 || MapHub.tool == 7 ||
                MapHub.tool == 8 || MapHub.tool == 10)) {
            if (MapHub.tool == 5) {
                MotionPanel(
                    true,
                    Modifier.align(Alignment.CenterEnd)
                        .padding(end = EpLayout.edge + EpLayout.swatch + 6.dp)
                        .offset(y = MapRightTriggerOffsetY),
                    side = 1
                ) { MapToolSubmenu(5) }
            } else {
                val rowIdx = when (MapHub.tool) {
                    0 -> 0; 1 -> 1; 2 -> 2; 3 -> 3; 10 -> 4
                    7 -> 2; 8 -> 3; else -> 0
                }
                val pitch = EpLayout.btn + EpLayout.btnGap
                MotionPanel(
                    true,
                    Modifier.align(Alignment.CenterStart)
                        .padding(start = EpLayout.edge + EpLayout.btn + 6.dp)
                        .offset(y = pitch * (rowIdx - 2.5f)),
                    side = -1
                ) { MapToolSubmenu(MapHub.tool) }
            }
        }
        // 触发器选中: 顶部小浮条(编辑/删除)
        if (MapHub.tool == 5) {
            val o = MapHub.selectedObject
            if (o != null) {
                Row(
                    Modifier.align(Alignment.TopCenter).padding(top = 112.dp)
                        .epMenuBackground(RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(i18n("触发器 ${o.name}", "Trigger ${o.name}", "Pemicu ${o.name}", "Триггер ${o.name}"),
                        color = Ep.Text, fontSize = 9.sp, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    MapTextBtn(i18n("编辑"), true) { editObj = true }
                    MapTextBtn(i18n("删除"), true, danger = true) { confirmDelTrigger = true }
                }
            }
        }
        if (editObj && MapHub.selectedObject != null) {
            TriggerEditDialog(MapHub.selectedObject!!) { editObj = false }
        }
        if (confirmDelTrigger) {
            val obj = MapHub.selectedObject
            EpConfirmDialog(
                title = i18n("确认删除触发器", "Delete trigger?", "Hapus pemicu?", "Удалить триггер?"),
                message = i18n(
                    "确定删除触发器「${obj?.name ?: ""}」？",
                    "Delete trigger “${obj?.name ?: ""}”?",
                    "Hapus pemicu “${obj?.name ?: ""}”?"
                , "Удалить триггер «${obj?.name ?: ""}»?"),
                onDismiss = { confirmDelTrigger = false },
                onConfirm = {
                    confirmDelTrigger = false
                    if (obj != null) MapInput.objRemove?.invoke(obj.layer, obj.id)
                }
            )
        }
        if (MapHub.showLayerTemplate) {
            MapLayerTemplateDialog(
                canApply = MapHub.layerCount > 0,
                onApplyName = { raw ->
                    val lay = MapHub.activeLayer
                    if (lay >= 0 && lay < MapHub.layerCount) {
                        MapInput.layerRename?.invoke(lay, raw)
                        android.widget.Toast.makeText(
                            chromeCtx, i18n("已设为图层名：$raw", "Already set as layer name: $raw", "Sudah ditetapkan sebagai nama lapisan: $raw", "Уже задано как имя слоя: $raw"), android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onClose = { MapHub.showLayerTemplate = false }
            )
        }
        if (MapExportHub.show) MapExportDialog()
        if (MapSymmetryHub.showPanel) MapSymmetryDialog()
        if (MapHub.showResize) {
        val dk = MapHub.draftKind
        val rtab = MapHub.activeTab()
        val curW = if (dk != 0) MapHub.scratchW else (rtab?.wTiles ?: 1)
        val curH = if (dk != 0) MapHub.scratchH else (rtab?.hTiles ?: 1)
        var mapThumb by remember(dk, rtab?.id) { mutableStateOf<ImageBitmap?>(null) }
        var clearConfirm by remember(dk, rtab?.id) { mutableStateOf(false) }
        LaunchedEffect(dk, rtab?.id) {
            mapThumb = if (dk == 0) {
                try {
                    val t = withContext(Dispatchers.Default) { MapInput.thumb?.invoke(192) }
                    if (t != null && t.size >= 3) {
                        val w = t[0]
                        val h = t[1]
                        if (w > 0 && h > 0 && t.size >= 2 + w * h) {
                            val px = t.copyOfRange(2, 2 + w * h)
                            Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
                        } else null
                    } else null
                } catch (_: Throwable) { null }
            } else null
        }
        val resizeTitle = when (dk) {
            1 -> i18n("调整平铺化尺寸", "Resize tiling draft", "Ubah ukuran draf penataan", "Изменение размера эскиза плитки")
            2 -> i18n("调整组装块尺寸", "Resize assembly blocks", "Ubah ukuran blok rakitan", "Изменение размера сборочных блоков")
            else -> i18n("调整地图尺寸", "Resize map", "Ubah ukuran peta", "Изменить размер карты")
        }
        MapDialogFrame(
            resizeTitle,
            { MapHub.showResize = false }
        ) {
            if (rtab != null || dk != 0) {
                Text(
                    if (dk == 0)
                        i18n("当前 ${curW} × ${curH} 格 · 调整不可撤销",
                            "Current ${curW} × ${curH} tiles · Cannot be undone",
                            "Saat ini ${curW} × ${curH} ubin · Tidak dapat dibatalkan", "Текущие плитки ${curW} × ${curH} · Невозможно отменить действие.")
                    else
                        i18n("当前草稿 ${curW} × ${curH} 格 · 独立尺寸，与地图/其他草稿互不影响 · 调整不可撤销",
                            "Draft ${curW} × ${curH} tiles · Independent size, does not affect map/other drafts · Cannot be undone",
                            "Draf ${curW} × ${curH} ubin · Ukuran independen, tidak memengaruhi peta/draf lain · Tidak dapat dibatalkan", "Черновые плитки ${curW} × ${curH} · Независимый размер, не влияет на карту/другие черновики · Невозможно отменить"),
                    color = Ep.Sub, fontSize = 8.5.sp
                )
                Spacer(Modifier.height(6.dp))
                ResizeCanvasPanel(
                    currentW = curW, currentH = curH,
                    onDismiss = { MapHub.showResize = false },
                    onApply = { w, h, ax, ay ->
                        MapHub.showResize = false
                        MapHub.onResizeMap?.invoke(w, h, ax, ay)
                    },
                    thumb = null,
                    thumbImage = if (dk == 0) mapThumb else null,
                    // 尺寸按"格"算: 快捷尺寸用适合地图测试(含三层满地块放置)的瓦片格数
                    presets = listOf(16, 32, 64, 128, 256, 512, 1024, 2048)
                )
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))
                Spacer(Modifier.height(8.dp))
                val wsName = when (dk) {
                    1 -> i18n("平铺化")
                    2 -> i18n("组装块")
                    else -> i18n("地图")
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(i18n("清空版面"), color = Ep.Danger, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                        Text(i18n("清空当前${wsName}画布上的全部内容", "Clear all content on the current ${wsName}canvas", "Hapus semua konten di ${wsName}kanvas saat ini", "Очистить все содержимое текущего холста ${wsName}."), color = Ep.Sub, fontSize = 8.sp, maxLines = 1)
                    }
                    Spacer(Modifier.width(8.dp))
                    DlgBtn(i18n("清空版面"), danger = true, width = 72.dp) { clearConfirm = true }
                }
            }
        }
        if (clearConfirm) {
            Dialog(
                onDismissRequest = { clearConfirm = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
                    Column(
                        Modifier.align(Alignment.Center).width(290.dp)
                            .epMenuBackground(RoundedCornerShape(6.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                            .clickable(interactionSource = null, indication = null) { }
                            .padding(12.dp)
                    ) {
                        Text(i18n("确认清空版面"), color = Ep.Danger, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(8.dp))
                        val warn = when (dk) {
                            1 -> i18n("将清空平铺化画布上的全部地块（保留当前尺寸与平铺对象），且不可撤销。")
                            2 -> i18n("将清空当前组装块画布上的全部地块（保留当前尺寸与地块集层），且不可撤销。")
                            else -> i18n("将清空当前地图所有图层上的地块与触发器对象（保留地图尺寸、图层结构与地块集），且不可撤销。")
                        }
                        Text(warn, color = Ep.Text, fontSize = 9.sp, lineHeight = 13.sp)
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            DlgBtn(i18n("取消"), width = 66.dp) { clearConfirm = false }
                            Spacer(Modifier.width(8.dp))
                            DlgBtn(i18n("确认清空"), danger = true, width = 78.dp) {
                                clearConfirm = false
                                MapHub.showResize = false
                                MapHub.clearWorkspaceContent()
                                android.widget.Toast.makeText(
                                    chromeCtx, i18n("已清空当前版面"),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            }
        }
    }

    if (MapHub.showTileProp) {
            val tid = MapHub.selectedTile
            TsTilePropDialog(
                tileId = tid,
                originalProps = MapHub.tsTileProps[tid].orEmpty(),
                customProps = MapHub.tsCustomTileProps[tid].orEmpty(),
                onSave = { list -> MapHub.setCustomTileProps(tid, list) },
                onClose = { MapHub.showTileProp = false },
                external = MapHub.isExternalTile(tid)
            )
        }
    }
    // 地图专属调整设置对话框(地图设置 + 软件声明), 独立全屏 Dialog
    if (MapHub.showAdjust) {
        MapAdjustDialog(onClose = { MapHub.showAdjust = false })
    }
}

@Composable
private fun TriggerEditDialog(o: com.endpix.nativeapp.ui.MapObjMeta, onClose: () -> Unit) {
    var name by remember(o.layer, o.id) { mutableStateOf(o.name) }
    var type by remember(o.layer, o.id) { mutableStateOf(o.type) }
    var props by remember(o.layer, o.id) { mutableStateOf(o.props) }
    MapDialogFrame(i18n("触发器属性"), onClose) {
        DialogField(i18n("名称"), name) { name = it }
        Spacer(Modifier.height(4.dp))
        val typeShown = type.ifBlank { i18n("未设置", "Not set", "Belum diatur", "Не установлено") }
        Text(i18n("当前类型：$typeShown", "Current type: $typeShown", "Tipe saat ini: $typeShown", "Текущий тип: $typeShown"),
            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        DialogField(i18n("类型"), type) { type = it }
        Spacer(Modifier.height(4.dp))
        Text(i18n("属性（key=value，每行一条）"), color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(3.dp))
        Box(
            Modifier.fillMaxWidth().height(74.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp)).padding(8.dp)
        ) {
            BasicTextField(
                value = props, onValueChange = { props = it },
                textStyle = TextStyle(color = Ep.Text, fontSize = 9.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Ep.Accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Default),
                singleLine = false,
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Accent, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) {
                        MapInput.objUpdate?.invoke(o.layer, o.id, o.x, o.y, o.w, o.h,
                            name, type, props)
                        onClose()
                    },
                contentAlignment = Alignment.Center
            ) { Text(i18n("保存"), color = Ep.Bg, fontSize = 11.sp) }
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) { onClose() },
                contentAlignment = Alignment.Center
            ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun DialogField(label: String, value: String, onChange: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 8.5.sp, modifier = Modifier.width(46.dp))
        Box(
            Modifier.weight(1f).height(30.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp)).padding(7.dp)
        ) {
            BasicTextField(
                value = value, onValueChange = onChange,
                textStyle = TextStyle(color = Ep.Text, fontSize = 10.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxSize(), singleLine = true
            )
        }
    }
}

// 地图小地图: 与画布小地图同款布局(等比缩略图/背景模式/缩放/拖动条/红框导航)
@Composable
private fun MapMinimapPanel(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val dm = ctx.resources.displayMetrics
    val screenWpx = dm.widthPixels.toFloat()
    val screenHpx = dm.heightPixels.toFloat()
    val prefs = remember(ctx) { ctx.getSharedPreferences("endpix", android.content.Context.MODE_PRIVATE) }
    val tab = MapHub.activeTab()
    val mapPxW = ((tab?.wTiles ?: 1).coerceAtLeast(1)) * (tab?.tileW ?: 1).coerceAtLeast(1)
    val mapPxH = ((tab?.hTiles ?: 1).coerceAtLeast(1)) * (tab?.tileH ?: 1).coerceAtLeast(1)
    val ratio = (mapPxW.toFloat() / mapPxH.toFloat()).coerceIn(0.05f, 20f)
    // 与画布小地图一致: 用 displayMetrics 像素 / Compose 密度换算, 避免 Configuration.screenWidthDp 与实际窗口不一致
    val screenWdp = with(density) { screenWpx.toDp() }.value
    val screenHdp = with(density) { screenHpx.toDp() }.value

    var scale by remember { mutableFloatStateOf(prefs.getFloat("mapMmScale", 1f).coerceIn(0.8f, 1.8f)) }
    var bgMode by remember { mutableIntStateOf(prefs.getInt("mapMmBg", 3).coerceIn(1, 3)) }
    val s = scale.coerceIn(0.8f, 1.8f)
    // 同画布: 缩略图边长 = min(屏宽32%, 200dp) × 缩放
    val base = with(density) {
        minOf(screenWpx * 0.32f, 200f * density.density).toDp()
    }
    val thumbBox = base * s
    val pad = (3 * s).dp
    val rowH = 22.dp
    val btnS = 20.dp
    val panelW = thumbBox + pad * 2
    val panelH = thumbBox + rowH + 2.dp + pad * 2
    val panelWdp = panelW.value
    val panelHdp = panelH.value

    var posX by remember {
        mutableFloatStateOf(
            prefs.getFloat("mapMmX", 8f)
                .coerceIn(0f, (screenWdp - panelWdp).coerceAtLeast(0f))
        )
    }
    var posY by remember {
        mutableFloatStateOf(
            prefs.getFloat("mapMmY", 112f).coerceIn(0f, (screenHdp - panelHdp).coerceAtLeast(0f))
        )
    }
    // 面板缩放后拖动上限必须取最新尺寸(pointerInput(Unit) 会捕获旧值, 放大后再缩小会残留旧碰撞区)
    val maxXState = rememberUpdatedState((screenWdp - panelWdp).coerceAtLeast(0f))
    val maxYState = rememberUpdatedState((screenHdp - panelHdp).coerceAtLeast(0f))
    LaunchedEffect(panelWdp, panelHdp, screenWdp, screenHdp) {
        val nx = posX.coerceIn(0f, maxXState.value)
        val ny = posY.coerceIn(0f, maxYState.value)
        if (nx != posX || ny != posY) {
            posX = nx
            posY = ny
            prefs.edit().putFloat("mapMmX", nx).putFloat("mapMmY", ny).apply()
        }
    }

    var thumb by remember { mutableStateOf<ImageBitmap?>(null) }
    // 视口在世界像素坐标: x0,y0,x1,y1
    var vp by remember { mutableStateOf(FloatArray(4)) }
    val mmScope = rememberCoroutineScope()
    var fetching by remember { mutableStateOf(false) }
    LaunchedEffect(tab?.id) {
        thumb = null
        var lastRev = Int.MIN_VALUE
        var lastFetch = 0L
        while (true) {
            // 红框逐帧跟随(与画布小地图同款), 不再 100ms 走一步
            withFrameNanos { }
            try {
                val v = MapInput.view?.invoke()
                if (v != null && v.size >= 7) {
                    val z = v[0]
                    if (z > 0.0001f) {
                        val arr = floatArrayOf(
                            (0f - v[5]) / z + v[1],
                            (0f - v[6]) / z + v[2],
                            (v[3] - v[5]) / z + v[1],
                            (v[4] - v[6]) / z + v[2]
                        )
                        if (!arr.contentEquals(vp)) vp = arr
                    }
                }
            } catch (_: Throwable) { }
            // 缩略图只在内容版本变化时重建; 50ms 节流(同画布原生小地图),
            // 连续绘制/擦除时约 20Hz 刷新, 不再固定 500ms 才动一次
            val rev = try { MapInput.thumbRev?.invoke() ?: 0 } catch (_: Throwable) { 0 }
            val now = SystemClock.uptimeMillis()
            if (!fetching && rev != lastRev && (lastFetch == 0L || now - lastFetch >= 50L)) {
                fetching = true
                lastRev = rev
                lastFetch = now
                mmScope.launch {
                    try {
                        val t = withContext(Dispatchers.Default) { MapInput.thumb?.invoke(260) }
                        if (t != null && t.size >= 3) {
                            val w = t[0]
                            val h = t[1]
                            if (w > 0 && h > 0 && t.size >= 2 + w * h) {
                                val px = t.copyOfRange(2, 2 + w * h)
                                thumb = Bitmap.createBitmap(px, w, h,
                                    Bitmap.Config.ARGB_8888).asImageBitmap()
                            }
                        }
                    } catch (_: Throwable) {
                    } finally {
                        fetching = false
                    }
                }
            }
        }
    }

    var dragCoords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    val posXState = rememberUpdatedState(posX)
    val posYState = rememberUpdatedState(posY)

    fun fitRect(outerW: Float, outerH: Float): Pair<Offset, Size> {
        if (outerW <= 0f || outerH <= 0f) return Offset.Zero to Size.Zero
        val w = if (outerW / outerH > ratio) outerH * ratio else outerW
        val h = if (outerW / outerH > ratio) outerH else outerW / ratio
        return Offset((outerW - w) * 0.5f, (outerH - h) * 0.5f) to Size(w, h)
    }

    Column(
        modifier.offset(x = posX.dp, y = posY.dp)
            .width(panelW).height(panelH)
            .background(if (bgMode == 3) Color.Transparent else Ep.Panel, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .padding(pad)
    ) {
        Canvas(
            Modifier.fillMaxWidth().aspectRatio(1f)
                .pointerInput(mapPxW, mapPxH) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dragging = false
                        var last = down.position
                        var lastNav = 0L
                        fun push(p: Offset, animate: Boolean) {
                            val (o, sz) = fitRect(size.width.toFloat(), size.height.toFloat())
                            if (sz.width <= 0f || sz.height <= 0f) return
                            val nx = ((p.x - o.x) / sz.width).coerceIn(0f, 1f)
                            val ny = ((p.y - o.y) / sz.height).coerceIn(0f, 1f)
                            if (!animate && mapPxW.toLong() * mapPxH > 4_000_000L) {
                                val now = System.currentTimeMillis()
                                if (now - lastNav < 33L) return
                                lastNav = now
                            }
                            MapInput.centerOn?.invoke(nx * mapPxW, ny * mapPxH, animate)
                        }
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            if (!dragging && (ch.position - down.position).getDistance() > 12.dp.toPx())
                                dragging = true
                            if (dragging) push(ch.position, false)
                            last = ch.position
                            ev.changes.forEach { it.consume() }
                        }
                        if (!dragging) push(last, true)
                    }
                }
        ) {
            val (o, sz) = fitRect(size.width, size.height)
            if (bgMode == 1) drawRect(Color(0xFFCCCCCC), o, sz)
            else if (bgMode == 2) drawRect(Color.White, o, sz)
            thumb?.let {
                drawImage(
                    it,
                    dstOffset = IntOffset(o.x.roundToInt(), o.y.roundToInt()),
                    dstSize = IntSize(sz.width.roundToInt().coerceAtLeast(1),
                        sz.height.roundToInt().coerceAtLeast(1)),
                    filterQuality = FilterQuality.None
                )
            }
            if (sz.width > 0f && sz.height > 0f && vp[2] > vp[0] && vp[3] > vp[1]) {
                val x0 = (vp[0] / mapPxW).coerceIn(0f, 1f)
                val y0 = (vp[1] / mapPxH).coerceIn(0f, 1f)
                val x1 = (vp[2] / mapPxW).coerceIn(0f, 1f)
                val y1 = (vp[3] / mapPxH).coerceIn(0f, 1f)
                clipRect(o.x, o.y, o.x + sz.width, o.y + sz.height) {
                    drawRect(
                        Color(0xFFFF2626),
                        topLeft = Offset(o.x + x0 * sz.width, o.y + y0 * sz.height),
                        size = Size((x1 - x0) * sz.width, (y1 - y0) * sz.height),
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(Modifier.fillMaxWidth().height(rowH), verticalAlignment = Alignment.CenterVertically) {
            MapMiniBtn("−", btnS) {
                scale = (scale - 0.2f).coerceIn(0.8f, 1.8f)
                prefs.edit().putFloat("mapMmScale", scale).apply()
            }
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier.size(btnS).background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .epClickable(interactionSource = null, indication = null) {
                        bgMode = if (bgMode >= 3) 1 else bgMode + 1
                        prefs.edit().putInt("mapMmBg", bgMode).apply()
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(btnS * 0.6f)) {
                    val ca = Color(0xFFCCCCCC)
                    val cb = Color.White
                    val hw = size.width / 2f
                    val hh = size.height / 2f
                    if (bgMode == 1) drawRect(ca)
                    else if (bgMode == 2) drawRect(cb)
                    else {
                        drawRect(ca.copy(alpha = 0.67f), Offset.Zero, Size(hw, hh))
                        drawRect(cb.copy(alpha = 0.67f), Offset(hw, 0f), Size(hw, hh))
                        drawRect(cb.copy(alpha = 0.67f), Offset(0f, hh), Size(hw, hh))
                        drawRect(ca.copy(alpha = 0.67f), Offset(hw, hh), Size(hw, hh))
                    }
                }
            }
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .onGloballyPositioned { dragCoords = it }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val downWin = dragCoords?.localToWindow(down.position) ?: down.position
                            val bx = posXState.value
                            val by = posYState.value
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                val win = dragCoords?.localToWindow(ch.position) ?: ch.position
                                val dx = (win.x - downWin.x) / density.density
                                val dy = (win.y - downWin.y) / density.density
                                posX = (bx + dx).coerceIn(0f, maxXState.value)
                                posY = (by + dy).coerceIn(0f, maxYState.value)
                                ch.consume()
                            }
                            prefs.edit().putFloat("mapMmX", posX).putFloat("mapMmY", posY).apply()
                        }
                    },
                contentAlignment = Alignment.Center
            ) { Text(i18n("⠿ 拖动"), color = Ep.Sub, fontSize = 9.sp, maxLines = 1) }
            Spacer(Modifier.width(2.dp))
            MapMiniBtn("+", btnS) {
                scale = (scale + 0.2f).coerceIn(0.8f, 1.8f)
                prefs.edit().putFloat("mapMmScale", scale).apply()
            }
        }
    }
}

@Composable
private fun MapMiniBtn(text: String, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(size).background(Ep.Panel2, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(text, color = Ep.Text, fontSize = 12.sp, maxLines = 1) }
}

@Composable
private fun MapTextBtn(label: String, enabled: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        color = when {
            danger && enabled -> Ep.DangerSoft
            danger -> Ep.DangerSoft.copy(alpha = 0.4f)
            enabled -> Ep.Text
            else -> Ep.Sub.copy(alpha = 0.5f)
        },
        fontSize = 9.sp,
        modifier = Modifier
            .padding(horizontal = 3.dp)
            .background(if (danger) Ep.Danger.copy(alpha = 0.16f) else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (danger) Ep.Danger else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 5.dp, vertical = 3.dp)
    )
}

// ---------------- 对话框 ----------------

@Composable
fun MapDialogs() {
    if (MapHub.showNew) MapNewDialog()
    if (MapHub.showTileset && MapHub.pendingTileset != null) MapTilesetDialog()
    if (MapHub.showBase64 || MapHub.showTilesetImport) TilesetImportDialog()
}

@Composable
private fun MapDialogFrame(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(300.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    EpIcon(36, Ep.DangerSoft, modifier = Modifier.epClickable(interactionSource = null, indication = null) { onClose() }
                            .padding(horizontal = 6.dp), size = 15.5.dp)
                }
                Spacer(Modifier.height(8.dp))
                content()
            }
        }
    }
}

@Composable
private fun MapNumField(label: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(62.dp))
        Box(
            Modifier.weight(1f).height(24.dp)
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(6)) },
                textStyle = TextStyle(color = Ep.Text, fontSize = 10.sp),
                cursorBrush = SolidColor(Ep.Accent),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun MapNewDialog() {
    var w by remember { mutableStateOf("64") }
    var h by remember { mutableStateOf("64") }
    var tw by remember { mutableStateOf("16") }
    var layers by remember { mutableStateOf("2") }
    MapDialogFrame(i18n("新建地图"), { MapHub.showNew = false }) {
        MapNumField(i18n("宽（格）"), w) { w = it }
        Spacer(Modifier.height(3.dp))
        MapNumField(i18n("高（格）"), h) { h = it }
        Spacer(Modifier.height(3.dp))
        MapNumField(i18n("地块（px）"), tw) { tw = it }
        Spacer(Modifier.height(3.dp))
        MapNumField(i18n("图层数"), layers) { layers = it }
        Spacer(Modifier.height(4.dp))
        Text(i18n("上限 8192×8192 格；空格不占内存，地图可以开很大。"), color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Accent, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) {
                        val ww = w.toIntOrNull()?.coerceIn(1, 8192) ?: 64
                        val hh = h.toIntOrNull()?.coerceIn(1, 8192) ?: 64
                        val tt = tw.toIntOrNull()?.coerceIn(4, 256) ?: 16
                        val ll = layers.toIntOrNull()?.coerceIn(1, 8) ?: 2
                        MapHub.showNew = false
                        MapHub.onCreate?.invoke(ww, hh, tt, tt, ll)
                    },
                contentAlignment = Alignment.Center
            ) { Text(i18n("创建"), color = Ep.Bg, fontSize = 11.sp) }
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) { MapHub.showNew = false },
                contentAlignment = Alignment.Center
            ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
        }
    }
}

// base64 图像导入: 粘贴 data URI 或裸 base64, 解码后进入地块集参数对话框
@Composable
private fun MapBase64Dialog() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val text = MapHub.base64Text
    var busy by remember { mutableStateOf(false) }
    MapDialogFrame(i18n("Base64 导入地块集"), { if (!busy) MapHub.showBase64 = false }) {
        Text(
            i18n(
                "粘贴 base64 图片文本（可带 data:image/png;base64, 前缀），或从以下来源直接导入",
                "Paste base64 image text (data:image/png;base64, prefix optional), or import directly from a source below",
                "Tempel teks gambar base64 (awalan data:image/png;base64, opsional), atau impor langsung dari sumber di bawah"
            , "Вставьте текст изображения в формате Base64 (data:image/png;base64, префикс не обязателен) или импортируйте непосредственно из источника ниже."),
            color = Ep.Sub, fontSize = 8.5.sp
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier.fillMaxWidth().height(120.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp)).padding(8.dp)
        ) {
            BasicTextField(
                value = text,
                onValueChange = { if (!busy) MapHub.base64Text = it },
                textStyle = TextStyle(color = Ep.Text, fontSize = 9.sp),
                cursorBrush = SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxSize()
            )
            if (text.isEmpty()) Text("base64…", color = Ep.Sub, fontSize = 9.sp)
        }
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            MapTextBtn(i18n("从 .txt 读取"), true) { MapHub.onPickBase64File?.invoke() }
            Spacer(Modifier.width(6.dp))
            MapTextBtn(i18n("清空"), text.isNotEmpty(), danger = true) { MapHub.base64Text = "" }
            Spacer(Modifier.weight(1f))
            Text(i18n("共 ${text.length} 字符", "${text.length} characters", "Total ${text.length} karakter", "${text.length} символов"),
                color = Ep.Sub, fontSize = 8.sp)
        }
        // 其它图片来源: 直接走各自的导入流程并关闭 Base64 弹窗
        Spacer(Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MapTextBtn(i18n("从画布", "From canvas", "Dari kanvas", "С холста"), true) {
                MapHub.tilesetImportReplace = false
                MapHub.showBase64 = false
                MapHub.onPickTilesetFromCanvas?.invoke()
            }
            MapTextBtn(i18n("上次裁剪", "Last crop", "Pangkasan terakhir", "Последняя обрезка"), true) {
                // 主代理把裁剪图转成 base64 文本填入 base64Text; 保持 Base64 弹窗打开
                MapHub.onPickTilesetFromLastCut?.invoke()
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MapTextBtn(i18n("选择文件", "Choose file", "Pilih berkas", "Выбрать файл"), true) {
                MapHub.tilesetImportReplace = false
                MapHub.showBase64 = false
                MapHub.onPickTileset?.invoke()
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(30.dp)
                    .background(if (busy || text.isBlank()) Ep.Panel2 else Ep.Accent,
                        RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) {
                        if (busy || text.isBlank()) return@epClickable
                        busy = true
                        val raw = text
                        scope.launch {
                            val bmp = withContext(Dispatchers.Default) {
                                try {
                                    var s = raw.trim()
                                    val di = s.indexOf("base64,")
                                    if (di >= 0) s = s.substring(di + 7)
                                    s = s.filterNot { it.isWhitespace() }
                                    val bytes = Base64.decode(s, Base64.DEFAULT)
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                } catch (_: Throwable) { null }
                            }
                            busy = false
                            if (bmp != null) {
                                MapHub.tilesetImportReplace = false
                                MapHub.pendingTilesetName = i18n("Base64", "Base64", "Base64", "База64")
                                MapHub.showBase64 = false
                                MapHub.pendingTileset = bmp
                                MapHub.showTileset = true
                            } else {
                                Toast.makeText(ctx, i18n("Base64 解码失败或不是图片"), Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(if (busy) i18n("解码中…") else i18n("解码并载入"),
                    color = if (busy || text.isBlank()) Ep.Sub else Ep.Bg, fontSize = 11.sp)
            }
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) {
                        if (!busy) MapHub.showBase64 = false
                    },
                contentAlignment = Alignment.Center
            ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun MapTilesetDialog() {
    val bmp = MapHub.pendingTileset ?: return
    val fixedTw = MapHub.activeTab()?.tileW ?: 16
    val fixedTh = MapHub.activeTab()?.tileH ?: fixedTw
    var margin by remember(bmp) { mutableStateOf("0") }
    var spacing by remember(bmp) { mutableStateOf("0") }
    val adding = !MapHub.tilesetImportReplace && MapHub.tileset != null
    MapDialogFrame(
        if (adding) i18n("添加地块集", "Add tileset", "Tambah set ubin", "Добавить набор плиток") else i18n("导入地块集"),
        { MapHub.showTileset = false; MapHub.pendingTileset = null }
    ) {
        if (adding) {
            Text(
                i18n(
                    "作为独立地块集追加到现有图集，不覆盖原 RW 地块集",
                    "Appended as a separate tileset; existing RW tilesets are kept",
                    "Ditambahkan sebagai set ubin terpisah; set ubin RW yang ada dipertahankan"
                , "Добавлен как отдельный набор тайлов; существующие наборы тайлов RW сохраняются."),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
        }
        // 预览按当前输入的外边距/间隔实时画出切割线(与「导入地块」界面同一套渲染)
        val pvM = margin.toIntOrNull()?.coerceIn(0, 256) ?: 0
        val pvSp = spacing.toIntOrNull()?.coerceIn(0, 256) ?: 0
        val pvCols = ((bmp.width - 2 * pvM + pvSp) / (fixedTw + pvSp).coerceAtLeast(1)).coerceAtLeast(1)
        val pvRows = ((bmp.height - 2 * pvM + pvSp) / (fixedTh + pvSp).coerceAtLeast(1)).coerceAtLeast(1)
        TilesetPreviewImage(
            bmp = bmp, tileW = fixedTw, tileH = fixedTh,
            offsetX = pvM, offsetY = pvM, spacing = pvSp,
            cols = pvCols, rows = pvRows,
            modifier = Modifier.fillMaxWidth().height(120.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
        )
        Spacer(Modifier.height(4.dp))
        Text("${bmp.width}×${bmp.height}px", color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(4.dp))
        Text(i18n("切分：${pvCols}×${pvRows} 格",
            "Grid: ${pvCols}×${pvRows} cells",
            "Potongan: ${pvCols}×${pvRows} sel",
            "Сетка: ${pvCols}×${pvRows} ячеек"),
            color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(4.dp))
        Text(i18n("地块尺寸 ${fixedTw}×${fixedTh}px（与地图一致）",
            "Tile size ${fixedTw}×${fixedTh}px (same as map)",
            "Ukuran ubin ${fixedTw}×${fixedTh}px (sama dengan peta)", "Размер плитки ${fixedTw}×${fixedTh}px (такой же, как на карте)"),
            color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(3.dp))
        MapNumField(i18n("外边距"), margin) { margin = it }
        Spacer(Modifier.height(3.dp))
        MapNumField(i18n("间隔"), spacing) { spacing = it }
        Spacer(Modifier.height(3.dp))
        Text(i18n("按正方形地块切分；确定后自动计算列数。"), color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Accent, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) {
                        val m = margin.toIntOrNull()?.coerceIn(0, 256) ?: 0
                        val sp = spacing.toIntOrNull()?.coerceIn(0, 256) ?: 0
                        val cols = ((bmp.width - 2 * m + sp) / (fixedTw + sp)).coerceAtLeast(1)
                        MapHub.showTileset = false
                        MapHub.onImportTileset?.invoke(bmp, fixedTw, fixedTh, m, sp, cols)
                        MapHub.pendingTileset = null
                    },
                contentAlignment = Alignment.Center
            ) { Text(if (adding) i18n("添加", "Add", "Tambah", "Добавлять") else i18n("使用"), color = Ep.Bg, fontSize = 11.sp) }
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) {
                        MapHub.showTileset = false; MapHub.pendingTileset = null
                    },
                contentAlignment = Alignment.Center
            ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
        }
    }
}
