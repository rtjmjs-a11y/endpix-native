package com.endpix.nativeapp.ui

import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

/**
 * 地图左栏工具子菜单: 与画布子菜单同款(210dp 宽 / 标题文字 / 10dp 内边距 / 无图标无关闭钮无小字提示).
 * 画笔/橡皮 = 大小滑条(方形 1..8 格); 图形 = 直线/矩形/椭圆 + 填充; 油漆桶 = 清空整层; 触发器 = 打开图层.
 * 移动 4 / 更多工具 6 没有子菜单, 其余工具值不渲染.
 */
@Composable
fun MapToolSubmenu(tool: Int, modifier: Modifier = Modifier) {
    if (tool != 0 && tool != 1 && tool != 2 && tool != 3 && tool != 5 &&
        tool != 7 && tool != 8 && tool != 10) return
    var confirmClearLayer by remember { mutableStateOf(false) }
    Column(
        modifier.width(210.dp).epMenuBackground(RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)).padding(10.dp)
    ) {
        when (tool) {
            0 -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        i18n("画笔"), color = Ep.Text, fontSize = 12.sp,
                        fontWeight = FontWeight.Medium, maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    MapSubTilePreview()
                }
                Spacer(Modifier.height(8.dp))
                MapSubSizeSlider(MapHub.brushSize) { MapHub.changeBrushSize(it) }
                // 自动平铺(Wang 衔接): 仅当前地图带 Wang 元数据时显示
                if (!MapHub.activeTab()?.autoJson.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        SquareBtn(68, i18n("自动平铺"), {
                            MapHub.changeAutoTile(!MapHub.autoTile)
                        }, selected = MapHub.autoTile)
                    }
                }
                // 单位长移: 开启后画笔在 Units 层长按已有单位即可拖动移动; 切换后保持子菜单打开
                Spacer(Modifier.height(6.dp))
                UnitLongMoveRow()
            }
            1 -> {
                Text(i18n("橡皮"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                MapSubSizeSlider(MapHub.eraseSize) { MapHub.changeEraseSize(it) }
            }
            2 -> {
                Text(i18n("油漆桶"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SquareBtn(1, i18n("清空整层"), {
                        confirmClearLayer = true
                    })
                }
            }
            3 -> {
                Text(i18n("图形"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                SquareGrid(listOf(
                    MenuBtn(50, i18n("直线"), 0, selected = MapHub.shapeType == 0),
                    MenuBtn(51, i18n("矩形"), 1, selected = MapHub.shapeType == 1),
                    MenuBtn(52, i18n("椭圆"), 2, selected = MapHub.shapeType == 2),
                    MenuBtn(53, i18n("套索"), 3, selected = MapHub.shapeType == 3),
                    MenuBtn(56, i18n("多边形"), 4, selected = MapHub.shapeType == 4),
                )) { id -> MapHub.changeShapeType(id) }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SquareBtn(68, i18n("填充"), {
                        MapHub.changeShapeFill(!MapHub.shapeFill)
                    }, selected = MapHub.shapeFill)
                }
            }
            10 -> {
                val ctx = LocalContext.current
                Text(i18n("框选"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                // 选区模式: 切换后保持子菜单打开, 方便继续框选
                SquareGrid(listOf(
                    MenuBtn(5, i18n("基础框选", "Basic marquee", "Seleksi kotak dasar", "Базовый шатер"), 0, selected = MapHub.selMode == 0),
                    MenuBtn(4, i18n("套索框选", "Lasso marquee", "Seleksi laso", "Лассо шатер"), 1, selected = MapHub.selMode == 1),
                )) { id -> MapHub.changeSelMode(id) }
                Spacer(Modifier.height(6.dp))
                // 作用层: 当前地块层 / 全部地块层(只作用于地块层, 跳过触发器层)
                SquareGrid(listOf(
                    MenuBtn(101, i18n("当前层", "Current layer", "Lapisan saat ini", "Текущий слой"), 0, selected = !MapHub.selAllLayers),
                    MenuBtn(58, i18n("全部层", "All layers", "Semua lapisan", "Все слои"), 1, selected = MapHub.selAllLayers),
                )) { id -> MapHub.changeSelAllLayers(id == 1) }
                Spacer(Modifier.height(6.dp))
                // 裁剪/复制/确认/取消/删除已移到选区右下角的悬浮操控面板(与画布同款);
                // 这里只保留「上次裁剪」进入粘贴放置态
                SquareGrid(listOf(MenuBtn(33, i18n("上次裁剪"), 12))) { id ->
                    if (id == 12) {
                        if (MapHub.pasteLastClip()) {
                            MapHub.showToolSub = false
                            Toast.makeText(
                                ctx,
                                i18n(
                                    "拖动后点确认粘贴",
                                    "Drag then tap confirm to paste",
                                    "Seret lalu ketuk konfirmasi untuk menempel"
                                , "Перетащите, затем нажмите «Подтвердить», чтобы вставить"),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            Toast.makeText(
                                ctx,
                                i18n(
                                    "裁剪目标为空（先裁剪或复制一次）",
                                    "Crop target is empty (crop or copy once first)",
                                    "Target pangkas kosong (pangkas atau salin sekali dulu)"
                                , "Цель обрезки пуста (сначала обрежьте или скопируйте один раз)"),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
            7 -> TilingRoleToolSubmenu(0)
            8 -> TilingRoleToolSubmenu(1)
            else -> {
                Text(i18n("触发器"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SquareBtn(9, i18n("图层"), {
                        MapHub.showLayers = true
                        MapHub.showToolSub = false
                    })
                    SquareBtn(92, i18n("触发器选择"), {
                        MapHub.showTriggerPicker = !MapHub.showTriggerPicker
                    }, selected = MapHub.showTriggerPicker || MapHub.trigLockActive, width = 54.dp)
                    SquareBtn(44, i18n("显示属性"), {
                        MapHub.showTriggerProps = !MapHub.showTriggerProps
                        MapHub.showToolSub = false
                    }, selected = MapHub.showTriggerProps)
                }
                if (MapHub.showTriggerPicker) {
                    Spacer(Modifier.height(6.dp))
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 150.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        TriggerPickerRow(
                            label = i18n("自由模式", "Free mode", "Mode bebas", "Свободный режим"),
                            selected = !MapHub.trigLockActive
                        ) {
                            MapHub.clearTriggerLock()
                            MapHub.showToolSub = false
                        }
                        val list = MapHub.triggerObjs.filter {
                            ((MapHub.visMask shr it.layer) and 1) == 1
                        }
                        list.forEach { o ->
                            val locked = MapHub.trigLockActive &&
                                MapHub.trigLockLayer == o.layer && MapHub.trigLockId == o.id
                            val nm = o.name.trim().ifBlank { o.type.trim() }
                                .ifBlank { i18n("触发器${o.id}", "Trigger ${o.id}", "Pemicu ${o.id}", "Триггер ${o.id}") }
                            val lname = MapHub.layerMeta.getOrNull(o.layer)?.name?.ifBlank { null }
                                ?: i18n("图层${o.layer + 1}", "Layer ${o.layer + 1}", "Lapisan ${o.layer + 1}", "Слой ${o.layer + 1}")
                            TriggerPickerRow(
                                label = "$nm · $lname #${o.id}",
                                selected = locked
                            ) {
                                MapHub.setTriggerLock(o.layer, o.id)
                                MapHub.showToolSub = false
                            }
                        }
                        if (list.isEmpty()) {
                            Text(i18n("暂无触发器", "No triggers", "Tidak ada pemicu", "Нет триггеров"),
                                color = Ep.Sub, fontSize = 8.sp)
                        }
                    }
                }
            }
        }
    }
    if (confirmClearLayer) {
        Dialog(
            onDismissRequest = { confirmClearLayer = false },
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
                    Text(
                        i18n("确认清空整层", "Clear entire layer?", "Hapus seluruh lapisan?", "Очистить весь слой?"),
                        color = Ep.Danger, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        i18n(
                            "将清空当前图层的全部地块，且不可撤销。",
                            "This will clear all tiles on the current layer. It cannot be undone.",
                            "Ini akan menghapus semua ubin pada lapisan saat ini dan tidak dapat dibatalkan."
                        , "Это очистит все плитки на текущем слое. Это невозможно отменить."),
                        color = Ep.Text, fontSize = 9.sp, lineHeight = 13.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        MapToolDialogBtn(i18n("取消", "Cancel", "Batal", "Отмена"), danger = false) {
                            confirmClearLayer = false
                        }
                        Spacer(Modifier.width(8.dp))
                        MapToolDialogBtn(i18n("确认清空", "Clear", "Hapus", "Прозрачный"), danger = true) {
                            confirmClearLayer = false
                            val tab = MapHub.activeTab()
                            if (tab != null && tab.wTiles > 0 && tab.hTiles > 0) {
                                MapInput.fillRect?.invoke(
                                    MapHub.activeLayer, 0, 0, tab.wTiles - 1, tab.hTiles - 1, 0
                                )
                            }
                            MapHub.showToolSub = false
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TriggerPickerRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(24.dp)
            .background(
                if (selected) Ep.HighlightSel else Ep.Panel2,
                RoundedCornerShape(3.dp)
            )
            .border(1.dp, if (selected) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            label,
            color = if (selected) Color.Black else Ep.Text,
            fontSize = 8.5.sp, maxLines = 1, softWrap = false
        )
    }
}

@Composable
private fun MapToolDialogBtn(label: String, danger: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(26.dp)
            .background(
                if (danger) Ep.Danger.copy(alpha = 0.16f) else Ep.Panel2,
                RoundedCornerShape(3.dp)
            )
            .border(1.dp, if (danger) Ep.Danger else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (danger) Ep.DangerSoft else Ep.Text,
            fontSize = 9.5.sp,
            fontWeight = if (danger) FontWeight.Medium else FontWeight.Normal
        )
    }
}

// 当前地块小预览(最近邻), 与画布画笔子菜单右上的颜色块同位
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
        Modifier.size(20.dp).background(Ep.Panel2, RoundedCornerShape(2.dp))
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

// 大小滑条(与画布子菜单的 SubSlider 同款): 方形笔刷/擦除 1..8 格, 右侧实时 N×N
@Composable
private fun MapSubSizeSlider(cur: Int, onChange: (Int) -> Unit) {
    SubSlider(
        i18n("大小"), (cur - 1) / 7f, "${cur}×${cur}",
        { f -> onChange(1 + (f * 7f).roundToInt().coerceIn(0, 7)) },
        gestureKey = "mapToolSize"
    ) {
        drawRect(Color(0xFF30363D))
        // 8 档等分刻度, 让滑动时能看出每一格
        for (i in 0..8) {
            val x = size.width * i / 8f
            drawRect(Color(0xFF4A5361), Offset(x, 0f), Size(1f, size.height))
        }
        drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(
            listOf(Ep.Accent.copy(alpha = 0.35f), Ep.Accent)
        ))
    }
}

// 画笔子菜单「单位长移」: 整行开关(左图标 + 文案 + 右侧扁平开关) + 下方一行极小提示
// 选中态与 SquareBtn 一致(Ep.HighlightSel 底 + 黑字), 开关轨道用 Ep.Accent; 切换后子菜单保持打开
@Composable
private fun UnitLongMoveRow() {
    val on = MapHub.unitLongMove
    val src = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (on) Ep.HighlightSel else Ep.Panel2, tween(150), label = "ulm-bg"
    )
    val line by animateColorAsState(
        if (on) Ep.HighlightSel else Ep.Line, tween(150), label = "ulm-line"
    )
    val fg = if (on) Color.Black else Ep.Text
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(30.dp)
                .epButtonSurface(bg, RoundedCornerShape(4.dp), 0.dp)
                .border(1.dp, line, RoundedCornerShape(4.dp))
                .epClickable(interactionSource = src, indication = null) {
                    MapHub.unitLongMove = !MapHub.unitLongMove
                }
                .pressScale(src, pressedScale = 0.96f)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                UnitLongMoveIcon(fg, size = 18.dp)
            }
            Spacer(Modifier.width(6.dp))
            Text(
                i18n("单位长移", "Unit long-move", "Geser unit", "Перемещение юнита"),
                color = fg, fontSize = 9.5.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(4.dp))
            UnitLongMoveSwitch(on)
        }
        Spacer(Modifier.height(3.dp))
        Text(
            i18n(
                "长按 Units 层单位可拖动",
                "Long-press a Units-layer unit to drag",
                "Tekan lama unit lapisan Units untuk menyeret",
                "Удерживайте юнит слоя Units для переноса"
            ),
            color = Ep.Sub, fontSize = 7.5.sp,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
        )
    }
}

// 「单位长移」图标: 单位方块 + 左下两段长按波纹 + 向右拖动箭头
// 24×24 视口 / 1.8 描边 / 圆头圆角, 与 Icons.kt 的 EpIcon、SubmenuIcons.kt 的 SubIcon 同一视觉语言
@Composable
private fun UnitLongMoveIcon(tint: Color, size: Dp = 18.dp) {
    Canvas(Modifier.size(size)) {
        val k = this.size.minDimension / 24f
        val st = Stroke(width = 1.8f * k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun o(x: Float, y: Float) = Offset(x * k, y * k)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, o(x1, y1), o(x2, y2), strokeWidth = 1.8f * k, cap = StrokeCap.Round)
        // 单位方块(8..17, 3..12), 圆角 1.6
        drawRoundRect(
            tint, topLeft = o(8f, 3f), size = Size(9f * k, 9f * k),
            cornerRadius = CornerRadius(1.6f * k, 1.6f * k), style = st
        )
        // 长按波纹: 以方块中心(12.5, 7.5)为圆心的两段左下同心弧(90°→180°)
        drawArc(
            tint, 90f, 90f, false,
            topLeft = o(12.5f - 9f, 7.5f - 9f), size = Size(18f * k, 18f * k), style = st
        )
        drawArc(
            tint, 90f, 90f, false,
            topLeft = o(12.5f - 11.4f, 7.5f - 11.4f), size = Size(22.8f * k, 22.8f * k),
            style = Stroke(width = 1.4f * k, cap = StrokeCap.Round)
        )
        // 拖动箭头(向右)
        line(18.8f, 7.5f, 23f, 7.5f)
        line(23f, 7.5f, 20.6f, 5.1f)
        line(23f, 7.5f, 20.6f, 9.9f)
    }
}

// 扁平小开关(20×11dp): 开=Ep.Accent 轨道 + 黑圆点, 关=Ep.Line 轨道 + Ep.Sub 圆点, 150ms 平滑过渡
@Composable
private fun UnitLongMoveSwitch(on: Boolean) {
    val f by animateFloatAsState(if (on) 1f else 0f, tween(150), label = "ulm-sw")
    val track by animateColorAsState(
        if (on) Ep.Accent else Ep.Line, tween(150), label = "ulm-track"
    )
    val knob by animateColorAsState(
        if (on) Color.Black else Ep.Sub, tween(150), label = "ulm-knob"
    )
    Canvas(Modifier.size(20.dp, 11.dp)) {
        val h = size.height
        val r = h / 2f
        drawRoundRect(track, size = size, cornerRadius = CornerRadius(r, r))
        val inset = 1.5.dp.toPx()
        val kr = r - inset
        val cx = inset + kr + (size.width - 2f * (inset + kr)) * f
        drawCircle(knob, kr, Offset(cx, r))
    }
}

// 平铺化·外八角(0) / 内四角(1) 工具子菜单: 处理整张 + 当前平铺对象提示(不显示使用区域图)
@Composable
private fun TilingRoleToolSubmenu(mode: Int) {
    val ctx = LocalContext.current
    val outer = mode == 0
    val enabledObj = MapHub.tilingObjects.firstOrNull { it.id == MapHub.enabledTilingId }
    Text(
        if (outer) i18n("外八角") else i18n("内四角"),
        color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium
    )
    Spacer(Modifier.height(8.dp))
    if (enabledObj == null) {
        Text(
            i18n("先在平铺衔接对象里点选一个平铺对象，才能用外八/内四处理"),
            color = Ep.Sub, fontSize = 8.sp, maxLines = 2
        )
        Spacer(Modifier.height(6.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        SquareBtn(68, i18n("处理整张"), {
            if (MapHub.enabledTilingId <= 0) {
                Toast.makeText(ctx, i18n("先在平铺衔接对象里点选一个平铺对象"), Toast.LENGTH_SHORT).show()
            } else {
                MapHub.markTilingRoleSet(mode)
                MapInput.tilingApply?.invoke()
                MapHub.showToolSub = false
            }
        })
    }
    if (enabledObj != null) {
        Spacer(Modifier.height(6.dp))
        Text(
            i18n("当前平铺对象：${enabledObj.name}；点按地图地块按${if (outer) "外八角" else "内四角"}处理并显示标记",
            "Current tiling object: ${enabledObj.name}; tap map tiles to process and mark them as ${if (outer) "Outer 8" else "Inner 4"}",
            "Objek ubin saat ini: ${enabledObj.name}; ketuk ubin peta untuk memproses dan menandainya sebagai ${if (outer) "Luar 8" else "Dalam 4"}",
            "Текущий объект мощения: ${enabledObj.name}; нажмите на тайлы карты, чтобы обработать и отметить их как ${if (outer) "Внешние 8" else "Внутренние 4"}"),
            color = Ep.Sub, fontSize = 8.sp, maxLines = 2
        )
    }
}

// 平铺化 外八/内四 当前平铺对象的方向与使用区域(3×3 邻域示意: 格位=使用区域, 文字=方向)
@Composable
private fun TilingDirectionGrid(mode: Int, obj: TilingObject) {
    val roles = remember(obj.id, obj.tileIds, obj.roleIds, obj.centerId, obj.inner2x2) {
        MapHub.tilingRoleTileIds(obj)
    }
    fun roleAt(i: Int): Int = roles.getOrElse(i) { 0 }
    if (mode == 0) {
        // 外八角: 3×3 外圈 = 上/下/左/右四边 + 四角外角, 中间为中间地块
        val cells = listOf(
            Pair(5, i18n("左上外角")), Pair(1, i18n("上边")), Pair(6, i18n("右上外角")),
            Pair(4, i18n("左边")), Pair(0, i18n("中间")), Pair(2, i18n("右边")),
            Pair(7, i18n("左下外角")), Pair(3, i18n("下边")), Pair(8, i18n("右下外角")),
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for (r in 0..2) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (c in 0..2) {
                        val (role, label) = cells[r * 3 + c]
                        Column(
                            Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            TilingTileSwatch(roleAt(role), 30.dp)
                            Spacer(Modifier.height(1.dp))
                            Text(
                                label,
                                color = if (role == 0) Ep.Sub else Ep.Text,
                                fontSize = 7.sp, maxLines = 1, softWrap = false
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(i18n("外八角：四周四边 + 四个外角使用区"), color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1)
    } else {
        // 内四角: 九格(3×3)四角 / 四格(2×2)内四
        val corners = mapOf(
            0 to Pair(9, i18n("左上内角")), 2 to Pair(10, i18n("右上内角")),
            6 to Pair(11, i18n("左下内角")), 8 to Pair(12, i18n("右下内角")),
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for (r in 0..2) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (c in 0..2) {
                        val idx = r * 3 + c
                        val corner = corners[idx]
                        Column(
                            Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (corner != null) {
                                TilingTileSwatch(roleAt(corner.first), 30.dp)
                                Spacer(Modifier.height(1.dp))
                                Text(corner.second, color = Ep.Text, fontSize = 7.sp, maxLines = 1, softWrap = false)
                            } else {
                                Box(
                                    Modifier.size(30.dp)
                                        .background(Ep.Panel2.copy(alpha = 0.5f), RoundedCornerShape(2.dp))
                                        .border(1.dp, Ep.Line.copy(alpha = 0.4f), RoundedCornerShape(2.dp))
                                )
                                Spacer(Modifier.height(1.dp))
                                Text(
                                    if (idx == 4) i18n("中间") else i18n("—"),
                                    color = Ep.Sub.copy(alpha = 0.6f), fontSize = 7.sp, maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            if (obj.inner2x2) i18n("内四角：四格(2×2)内四")
            else i18n("内四角：九格(3×3)四角使用区"),
            color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1
        )
    }
}
