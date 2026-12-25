package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 地图编辑器「图层」悬浮面板(右侧).
 *
 * 结构自上而下:
 *  - 头部: 标题 + 层数 + 关闭 ✕(只有 ✕ 可关闭)
 *  - 当前层摘要: 名称 / 类型 · 对象数
 *  - 操作区: +地块 / +触发 / 删除; 上移 / 下移(不可用时置灰)
 *  - 图层列表: LazyColumn, 从最高层到最底层; 点选切换, 长按重命名;
 *              行内右侧可切换显隐 / 锁定
 *  - 底部: 当前层不透明度(EpSlider)
 *
 * 扁平 Ep 风格: 纯色块 + 1dp 描边, 无阴影/渐变, 无 Material Card.
 * 高度按图层数估算并夹在屏幕可用高度内(顶部 104dp、底部为地图底栏让位).
 */
@Composable
fun MapLayerPanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val cfg = LocalConfiguration.current
    // 顶部 104dp 由调用方留出; 底部为地图底栏(约 150dp)让位, 上限 520dp
    val maxPanelH = (cfg.screenHeightDp - 104 - 150).coerceIn(260, 520).dp

    val count = MapHub.layerCount
    val active = MapHub.activeLayer.coerceIn(0, (count - 1).coerceAtLeast(0))
    val activeMeta = MapHub.layerMeta.getOrNull(active)
    val activeName = activeMeta?.name?.ifBlank { i18n("图层${active + 1}", "Layer ${active + 1}", "Lapisan ${active + 1}", "Слой ${active + 1}") }
        ?: i18n("图层${active + 1}", "Layer ${active + 1}", "Lapisan ${active + 1}", "Слой ${active + 1}")
    val activeKind = if ((activeMeta?.type ?: 0) == 1) i18n("触发器层") else i18n("地块层")
    val activeObjects = activeMeta?.objects ?: 0

    // 内容高度估算: 固定区约 216dp + 每行 43dp(40 行高 + 3 间距);
    // 图层多时夹到 maxPanelH, 由 LazyColumn 内部滚动.
    val targetH = (216.dp + (if (count <= 0) 44.dp else (count * 43).dp))
        .coerceAtMost(maxPanelH).coerceAtLeast(200.dp)

    var renameLayer by remember { mutableStateOf<Int?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    // 选中层变化时让列表跟随滚动: 长按图层按钮不放上下滑, 选中到可见区外也继续滚,
    // 不会"卡死在一处"
    val listState = rememberLazyListState()
    LaunchedEffect(active, count) {
        if (count > 0) {
            val pos = (count - 1 - active).coerceIn(0, count - 1)
            try { listState.scrollToItem(pos) } catch (_: Throwable) { }
        }
    }

    Column(
        modifier.width(252.dp).heightIn(max = maxPanelH).height(targetH)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            // 面板吃点击: 点空白/滑条两侧不会落到下面视口落笔
            .clickable(interactionSource = null, indication = null) { }
            .padding(8.dp)
    ) {
        // ---- 头部 ----
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(i18n("图层"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(i18n("$count 层", "$count layers", "$count lapisan", "$count слоев"), color = Ep.Sub, fontSize = 8.sp,
                maxLines = 1, softWrap = false)
            Spacer(Modifier.width(8.dp))
            EpIcon(36, Ep.DangerSoft, modifier = Modifier
                    .epClickable(interactionSource = null, indication = null) { onClose() }
                    .padding(horizontal = 5.dp), size = 12.dp)
        }

        // ---- 当前层摘要 ----
        if (count > 0) {
            Spacer(Modifier.height(6.dp))
            Column(
                Modifier.fillMaxWidth()
                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(i18n("当前："), color = Ep.Sub, fontSize = 9.5.sp, maxLines = 1)
                    Text(activeName, color = Ep.Text, fontSize = 9.5.sp,
                        fontWeight = FontWeight.Medium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                }
                Spacer(Modifier.height(2.dp))
                Text(i18n("$activeKind · $activeObjects 个对象",
                    "$activeKind · $activeObjects objects", "$activeKind · $activeObjects objek", "$activeKind · $activeObjects объектов"), color = Ep.Sub, fontSize = 8.sp,
                    maxLines = 1, softWrap = false)
            }
        }

        // ---- 操作区 ----
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LayerActionBtn(i18n("+地块"), icon = 47, enabled = true) {
                MapInput.layerAdd?.invoke(0)
            }
            LayerActionBtn(i18n("+触发"), icon = 13, enabled = true) {
                MapInput.layerAdd?.invoke(1)
            }
            LayerActionBtn(i18n("删除"), icon = 35, enabled = count > 1, danger = true) {
                confirmDelete = true
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            // 索引越大越靠上: 上移 = active + 1, 已到顶时禁用
            LayerActionBtn(i18n("↑ 上移"), icon = null, enabled = count > 1 && active < count - 1) {
                MapInput.layerMove?.invoke(active, active + 1)
            }
            // 下移 = active - 1, 已到底时禁用
            LayerActionBtn(i18n("↓ 下移"), icon = null, enabled = count > 1 && active > 0) {
                MapInput.layerMove?.invoke(active, active - 1)
            }
            LayerActionBtn(i18n("属性模板"), icon = null, enabled = true) {
                MapHub.showLayerTemplate = true
            }
        }

        // ---- 图层列表 ----
        Spacer(Modifier.height(6.dp))
        if (count <= 0) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(i18n("没有图层"), color = Ep.Sub, fontSize = 9.sp, maxLines = 1)
            }
        } else {
            Row(Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxHeight(),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    // 从最高层到最底层显示; key 用真实图层索引, 重排后状态不串行
                    items(count = count, key = { pos -> count - 1 - pos }) { pos ->
                        val i = count - 1 - pos
                        LayerRow(
                            index = i,
                            selected = i == active,
                            onLongPress = { renameLayer = i }
                        )
                    }
                    // Ground 未满闪烁开关: 位于触发器标签子项上方, 与「显示标签」同款开关
                    if (MapHub.draftKind == 0 && MapHub.groundLayer >= 0) {
                        item(key = "groundFlash") { GroundFlashSetting() }
                    }
                    // 触发器标签设置: 仅存在触发器层时追加在滚动内容末尾
                    if (MapHub.layerMeta.any { it.type == 1 }) {
                        item(key = "trigLabels") { TriggerLabelSettings() }
                    }
                }
                // 侧边滚动条: 列表内容超出可视高度时出现, 可点可按拖
                LayerListScrollbar(
                    state = listState,
                    modifier = Modifier.width(7.dp).fillMaxHeight().padding(start = 3.dp)
                )
            }
        }

        // ---- 不透明度 ----
        Spacer(Modifier.height(6.dp))
        val op0 = (activeMeta?.opacity ?: 1000) / 1000f
        var opDrag by remember(active, activeMeta?.opacity) { mutableFloatStateOf(op0) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(i18n("不透明度"), color = Ep.Sub, fontSize = 8.sp, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text("${(opDrag * 100).toInt()}%",
                color = if (count > 0) Ep.Text else Ep.Sub,
                fontSize = 8.sp, maxLines = 1, softWrap = false)
        }
        EpSlider(
            value = opDrag,
            onChange = {
                opDrag = it
                if (count > 0) MapInput.layerOpacity?.invoke(active, it)
            },
            onChangeFinished = {
                if (count > 0 && kotlin.math.abs(opDrag - op0) > 0.001f)
                    MapInput.layerOpacityCommit?.invoke(active, op0, opDrag)
            },
            modifier = Modifier.fillMaxWidth().height(18.dp),
            enabled = count > 0,
            height = 18.dp, trackHeight = 4.dp, knobRadius = 6.dp
        )
    }

    if (renameLayer != null) {
        RenameLayerDialog(renameLayer!!) { renameLayer = null }
    }
    if (confirmDelete) {
        EpConfirmDialog(
            title = i18n("确认删除图层", "Delete layer?", "Hapus lapisan?", "Удалить слой?"),
            message = i18n(
                "确定删除图层「$activeName」？该层上的全部地块与触发器对象将一并删除。",
                "Delete layer “$activeName”? All tiles and trigger objects on it will be removed.",
                "Hapus lapisan “$activeName”? Semua ubin dan objek pemicu di dalamnya akan dihapus."
            , "Удалить слой «$activeName»? Все плитки и объекты-триггеры на нем будут удалены."),
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                if (count > 1) MapInput.layerRemove?.invoke(active)
            }
        )
    }
}

/** 操作区方钮: 高 30dp, 图标(可选)+文字; 不可用时整体置灰且不响应点击. */
@Composable
private fun RowScope.LayerActionBtn(
    label: String,
    icon: Int?,
    enabled: Boolean,
    danger: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val textTint = when {
        selected -> Color.Black
        danger && enabled -> Ep.DangerSoft
        danger -> Ep.DangerSoft.copy(alpha = 0.35f)
        enabled -> Ep.Text
        else -> Ep.Sub.copy(alpha = 0.45f)
    }
    val iconTint = when {
        selected -> Color.Black
        danger && enabled -> Ep.DangerSoft
        danger -> Ep.DangerSoft.copy(alpha = 0.35f)
        enabled -> Ep.Text
        else -> Ep.Disabled
    }
    val bg = when {
        selected -> Ep.HighlightSel
        danger -> Ep.Danger.copy(alpha = 0.16f)
        else -> Ep.Panel2
    }
    val borderColor = when {
        selected -> Ep.HighlightSel
        danger -> Ep.Danger
        else -> Ep.Line
    }
    Box(
        Modifier.weight(1f).height(30.dp)
            .background(bg, RoundedCornerShape(4.dp))
            .border(1.dp, borderColor, RoundedCornerShape(4.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                EpIcon(icon, iconTint, size = 13.dp)
                Spacer(Modifier.width(3.dp))
            }
            Text(label, color = textTint, fontSize = 8.sp,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
        }
    }
}

/** 图层行: 类型图标 / 名称+类型与对象数 / 显隐 / 锁定; 点击选中, 长按重命名. */
@Composable
private fun LayerRow(index: Int, selected: Boolean, onLongPress: () -> Unit) {
    val meta = MapHub.layerMeta.getOrNull(index)
    val isObj = (meta?.type ?: 0) == 1
    val name = meta?.name?.ifBlank { i18n("图层${index + 1}", "Layer ${index + 1}", "Lapisan ${index + 1}", "Слой ${index + 1}") }
        ?: i18n("图层${index + 1}", "Layer ${index + 1}", "Lapisan ${index + 1}", "Слой ${index + 1}")
    val objects = meta?.objects ?: 0
    val visible = MapHub.layerVisible(index)
    val locked = MapHub.layerLocked(index)
    val mainTint = if (selected) Color.Black else Ep.Text
    val subTint = if (selected) Color.Black.copy(alpha = 0.6f) else Ep.Sub

    Row(
        Modifier.fillMaxWidth().height(40.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .pointerInput(index) {
                detectTapGestures(
                    onTap = { MapHub.chooseLayer(index) },
                    onLongPress = { onLongPress() }
                )
            }
            .padding(start = 4.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左: 22dp 类型标记(地块层 = 图层叠片图标, 触发器层 = 方框图标)
        Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
            if (isObj) EpIcon(13, mainTint, size = 13.dp)
            else EpIcon(9, mainTint, size = 13.dp)
        }
        Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = mainTint, fontSize = 9.5.sp, lineHeight = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(1.dp))
            val kindLabel = if (isObj) i18n("触发", "Trigger", "Pemicu", "Триггер") else i18n("地块", "Tile", "Ubin", "Плитка")
            Text(i18n("$kindLabel · $objects 个对象", "$kindLabel · $objects objects", "$kindLabel · $objects objek", "$kindLabel · $objects объектов"),
                color = subTint, fontSize = 7.sp, lineHeight = 8.sp,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        // Ground 层填充状态: 仅普通地图模式且该行是 Ground 层时显示(只显示已满/未满)
        val showGroundFill = !isObj && MapHub.draftKind == 0 && index == MapHub.groundLayer && MapHub.groundTotal > 0
        if (showGroundFill) {
            val full = MapHub.groundMissing <= 0
            Text(
                text = if (full) i18n("已满", "Full", "Penuh", "Полный")
                       else i18n("未满", "Not full", "Belum penuh", "Не полный"),
                color = if (full) Color(0xFF3FB950) else Ep.DangerSoft,
                fontSize = 8.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }
        Spacer(Modifier.width(2.dp))
        // 右: 显隐 / 锁定, 各 24dp 点击区
        LayerIconBtn(
            icon = if (visible) 22 else 23,
            tint = if (selected) Color.Black else if (visible) Ep.Text else Ep.Sub
        ) { MapHub.toggleLayerVisible(index) }
        LayerIconBtn(
            icon = if (locked) 24 else 25,
            tint = if (selected) Color.Black else if (locked) Ep.Text else Ep.Sub
        ) { MapHub.toggleLayerLocked(index) }
    }
}

@Composable
private fun LayerIconBtn(icon: Int, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(24.dp)
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        EpIcon(icon, tint, size = 14.dp)
    }
}

/**
 * 图层列表侧边滚动条(竖向): 内容超出可视区才显示;
 * 点按/按拖都按"拇指中心对准手指"换算滚动位置, 拇指位置随列表滚动实时更新.
 */
@Composable
private fun LayerListScrollbar(state: LazyListState, modifier: Modifier = Modifier) {
    val info = state.layoutInfo
    val total = info.totalItemsCount
    val vis = info.visibleItemsInfo
    if (total <= 0 || vis.isEmpty() || total <= vis.size) return
    val first = vis.first()
    val maxFirst = (total - vis.size).coerceAtLeast(1)
    val startFrac = ((first.index + (-first.offset).toFloat() / first.size.coerceAtLeast(1)) / maxFirst)
        .coerceIn(0f, 1f)
    val thumbFrac = (vis.size.toFloat() / total).coerceIn(0.08f, 1f)
    val thumbState = rememberUpdatedState(thumbFrac)
    val scope = rememberCoroutineScope()
    BoxWithConstraints(
        modifier
            .background(Ep.Panel2.copy(alpha = 0.6f), RoundedCornerShape(3.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    fun apply(p: Offset) {
                        val track = size.height.toFloat()
                        val thumb = track * thumbState.value
                        val travel = (track - thumb).coerceAtLeast(1f)
                        val f = ((p.y - thumb * 0.5f) / travel).coerceIn(0f, 1f)
                        val inf = state.layoutInfo
                        val mf = (inf.totalItemsCount - inf.visibleItemsInfo.size).coerceAtLeast(1)
                        scope.launch { state.scrollToItem((f * mf).roundToInt()) }
                    }
                    apply(down.position)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        apply(ch.position)
                        ch.consume()
                    }
                }
            }
    ) {
        val trackPx = constraints.maxHeight.toFloat()
        val thumbPx = (trackPx * thumbState.value).coerceAtLeast(8f)
        val startPx = startFrac * (trackPx - thumbPx).coerceAtLeast(0f)
        Box(
            Modifier.width(maxWidth)
                .height(with(LocalDensity.current) { thumbPx.toDp() })
                .offset { IntOffset(0, startPx.roundToInt()) }
                .background(Ep.Accent.copy(alpha = 0.55f), RoundedCornerShape(3.dp))
        )
    }
}

/** Ground 层未满闪烁开关: 与「显示标签」同款开关, 位于触发器标签设置上方. */
@Composable
private fun GroundFlashSetting() {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().height(26.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("Ground 未满闪烁", "Ground not-full flash", "Kedipkan Ground belum penuh", "Мигание неполного Ground"),
                color = Ep.Text, fontSize = 9.5.sp,
                modifier = Modifier.weight(1f), maxLines = 1
            )
            MapSettingSwitch(MapHub.groundFlashEnabled) {
                MapHub.onToggleGroundFlash?.invoke()
            }
        }
    }
}

/**
 * 触发器标签设置: 总开关 + 名称/类型/属性/地图XY/地图位置 5 个字段.
 * 全部是扁平样式(沿用 MapSettingSwitch 自绘开关 + Accent 小方块勾选);
 * 每次改动立即 pushLabels() 持久化; 总开关关闭时字段变暗且不可点.
 */
@Composable
private fun TriggerLabelSettings() {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(
            i18n("触发器标签", "Trigger labels", "Label pemicu", "Триггерные ярлыки"),
            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1
        )
        Spacer(Modifier.height(3.dp))
        Row(
            Modifier.fillMaxWidth().height(26.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("显示标签", "Show labels", "Tampilkan label", "Показать ярлыки"),
                color = Ep.Text, fontSize = 9.5.sp,
                modifier = Modifier.weight(1f), maxLines = 1
            )
            MapSettingSwitch(MapViewPrefs.trigLabelsOn) {
                MapViewPrefs.trigLabelsOn = !MapViewPrefs.trigLabelsOn
                MapViewPrefs.pushLabels()
            }
        }
        val enabled = MapViewPrefs.trigLabelsOn
        TriggerLabelFieldRow(i18n("名称", "Name", "Nama", "Имя"),
            MapViewPrefs.trigShowName, enabled) {
            MapViewPrefs.trigShowName = !MapViewPrefs.trigShowName
            MapViewPrefs.pushLabels()
        }
        TriggerLabelFieldRow(i18n("类型", "Type", "Tipe", "Тип"),
            MapViewPrefs.trigShowType, enabled) {
            MapViewPrefs.trigShowType = !MapViewPrefs.trigShowType
            MapViewPrefs.pushLabels()
        }
        TriggerLabelFieldRow(i18n("属性", "Props", "Properti", "Реквизит"),
            MapViewPrefs.trigShowProps, enabled) {
            MapViewPrefs.trigShowProps = !MapViewPrefs.trigShowProps
            MapViewPrefs.pushLabels()
        }
        TriggerLabelFieldRow(i18n("地图XY", "Map XY", "Peta XY", "Карта XY"),
            MapViewPrefs.trigShowXY, enabled) {
            MapViewPrefs.trigShowXY = !MapViewPrefs.trigShowXY
            MapViewPrefs.pushLabels()
        }
        TriggerLabelFieldRow(i18n("地图位置", "Map pos", "Posisi peta", "Позиция на карте"),
            MapViewPrefs.trigShowPos, enabled) {
            MapViewPrefs.trigShowPos = !MapViewPrefs.trigShowPos
            MapViewPrefs.pushLabels()
        }
    }
}

/** 单个标签字段勾选行: 选中为 HighlightSel 小方块(标签栏选中色); 不可用时整体变暗. */
@Composable
private fun TriggerLabelFieldRow(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val mark = if (enabled) Ep.HighlightSel else Ep.HighlightSel.copy(alpha = 0.35f)
    val tint = when {
        !enabled -> Ep.Sub.copy(alpha = 0.45f)
        selected -> Ep.Text
        else -> Ep.Sub
    }
    Row(
        Modifier.fillMaxWidth().height(22.dp)
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(11.dp)
                .background(if (selected) mark else Color.Transparent, RoundedCornerShape(2.dp))
                .border(1.dp, if (selected) mark else Ep.Line, RoundedCornerShape(2.dp))
        )
        Spacer(Modifier.width(6.dp))
        Text(label, color = tint, fontSize = 9.sp, maxLines = 1, softWrap = false)
    }
}

/** 重命名图层: 面板内自管的小对话框(样式同 MapDialogFrame). */
@Composable
private fun RenameLayerDialog(layer: Int, onClose: () -> Unit) {
    val meta = MapHub.layerMeta.getOrNull(layer)
    var text by remember(layer) {
        mutableStateOf(
            meta?.name?.ifBlank { i18n("图层${layer + 1}", "Layer ${layer + 1}", "Lapisan ${layer + 1}", "Слой ${layer + 1}") }
                ?: i18n("图层${layer + 1}", "Layer ${layer + 1}", "Lapisan ${layer + 1}", "Слой ${layer + 1}")
        )
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(300.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("重命名图层"), color = Ep.Text, fontSize = 14.sp,
                        fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    EpIcon(36, Ep.DangerSoft, modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) { onClose() }
                            .padding(horizontal = 6.dp), size = 15.5.dp)
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier.fillMaxWidth().height(34.dp)
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp)).padding(8.dp)
                ) {
                    BasicTextField(
                        value = text, onValueChange = { text = it },
                        textStyle = TextStyle(color = Ep.Text, fontSize = 11.sp),
                        cursorBrush = SolidColor(Ep.Accent),
                        modifier = Modifier.fillMaxSize(), singleLine = true
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.weight(1f).height(30.dp)
                            .background(Ep.Accent, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                MapInput.layerRename?.invoke(
                                    layer,
                                    text.ifBlank {
                                        i18n("图层${layer + 1}", "Layer ${layer + 1}", "Lapisan ${layer + 1}", "Слой ${layer + 1}")
                                    }
                                )
                                onClose()
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("确定"), color = Ep.Bg, fontSize = 11.sp) }
                    Box(
                        Modifier.weight(1f).height(30.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) { onClose() },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
                }
            }
        }
    }
}
