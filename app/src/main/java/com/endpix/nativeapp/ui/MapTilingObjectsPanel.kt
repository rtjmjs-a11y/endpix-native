package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 平铺化视图「平铺衔接对象」面板(替代图层面板):
 *  - 平铺对象: 只显示中间地块图片 + 名称; 点按行切换当前对象; 当前对象右侧「编辑」打开编辑框; "+ 新建" 用当前源地块集建对象
 *  - 可平铺图层: 显示地图图层(例如 Ground/Items/Units)以及各自绑定的平铺对象(专用平铺层位)
 * 返回地图后, 平铺对象对应地块会在格中心标 AUTO.
 */
@Composable
fun MapTilingObjectsPanel(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onNewCenter: (() -> Unit)? = null,
    onReselectCenter: ((CenterType) -> Unit)? = null,
) {
    val blocks = remember(MapHub.tilesetBlocks) { MapHub.tilingSourceBlocks() }
    var activeIdx by remember { mutableStateOf(-1) }
    var probed by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick) {
        probed = false
        activeIdx = -1
        MapInput.tilingProbe?.invoke()
        var v = -1
        for (i in 0 until 10) {
            delay(45)
            v = MapInput.tilingActive?.invoke() ?: -1
            if (v >= 0) break
        }
        activeIdx = v
        probed = true
    }
    val sel = MapHub.selectedTile
    val sourceBlock: MapTilesetBlock? = if (activeIdx in blocks.indices) blocks[activeIdx] else {
        if (sel > 0) blocks.firstOrNull { tilingBlockHasTile(it, sel) } ?: blocks.firstOrNull()
        else blocks.firstOrNull()
    }
    val objs = MapHub.tilingObjects
    val layerMeta = MapHub.layerMeta
    var editingId by remember { mutableStateOf<Int?>(null) }
    var editingCenterId by remember { mutableStateOf<Int?>(null) }
    // 平铺对象必须单选: 打开面板时兜底确保有且仅有一个选中对象
    LaunchedEffect(objs.size, MapHub.layerMeta.size) {
        MapHub.ensureTilingSelection()
    }
    // 左栏「新建平铺对象」: 等探针识别到源地块集后自动建对象并打开编辑框
    LaunchedEffect(probed, activeIdx, MapHub.requestNewTilingObject) {
        if (probed && MapHub.requestNewTilingObject) {
            MapHub.requestNewTilingObject = false
            val b = sourceBlock
            if (b != null) {
                val o = MapHub.createTilingObject(
                    b, if (sel > 0 && MapHub.tilingBlockIds(b).contains(sel)) sel else 0
                )
                editingId = o.id
            }
        }
    }

    Column(
        modifier.width(252.dp).heightIn(max = 470.dp)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .clickable(interactionSource = null, indication = null) { }
            .verticalScroll(rememberScrollState())
            .padding(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(i18n("平铺衔接对象"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(
                i18n("刷新"), color = Ep.Sub, fontSize = 8.sp,
                modifier = Modifier.epClickable(interactionSource = null, indication = null) { tick++ }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
            EpIcon(36, Ep.DangerSoft, modifier = Modifier
                .epClickable(interactionSource = null, indication = null) { onClose() }
                .padding(horizontal = 5.dp), size = 12.dp)
        }
        Spacer(Modifier.height(4.dp))

        // 源地块集 + 新建
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (sourceBlock != null) i18n("源地块集：${sourceBlock.name}", "Source tileset: ${sourceBlock.name}", "Kumpulan paket sumber: ${sourceBlock.name}", "Исходный набор тайлов: ${sourceBlock.name}")
                else i18n("未识别到源地块集整块"),
                color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, softWrap = false,
                modifier = Modifier.weight(1f)
            )
            val canNew = sourceBlock != null
            Text(
                i18n("+ 新建"),
                color = if (canNew) Ep.Text else Ep.Sub.copy(alpha = 0.55f),
                fontSize = 9.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .epClickable(enabled = canNew, interactionSource = null, indication = null) {
                        val b = sourceBlock ?: return@epClickable
                        val o = MapHub.createTilingObject(
                            b, if (sel > 0 && MapHub.tilingBlockIds(b).contains(sel)) sel else 0
                        )
                        editingId = o.id
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
        Spacer(Modifier.height(4.dp))

        if (objs.isEmpty()) {
            Text(
                if (sourceBlock != null)
                    i18n("还没有平铺对象：点「+ 新建」创建，编辑名称/属性/使用层")
                else
                    i18n("先在平铺化放一块 3×7 / 3×10 地块集整块，再点「+ 新建」"),
                color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp
            )
            Spacer(Modifier.height(6.dp))
        }

        // ---- 按使用层分类显示: 每个可平铺图层(平铺层位)下面列出归属的平铺对象 ----
        for ((idx, m) in layerMeta.withIndex()) {
            val layerName = m.name.ifBlank { i18n("图层${idx + 1}", "Layer${idx + 1}", "Lapisan${idx + 1}", "Слой${idx + 1}") }
            val assigned = objs.filter { it.layerIndex == idx }
            TilingLayerHeader(layerName, assigned.size)
            if (assigned.isEmpty()) {
                Text(
                    i18n("（未分配平铺对象）"), color = Ep.Sub.copy(alpha = 0.6f),
                    fontSize = 8.sp, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (o in assigned) {
                        TilingObjectRow(
                            o = o,
                            enabled = MapHub.enabledTilingId == o.id,
                            onSelect = { MapHub.selectTilingEnabled(o.id) },
                            onEdit = { editingId = o.id }
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        if (layerMeta.isEmpty()) {
            TilingLayerHeader(i18n("平铺对象"), objs.size)
        }
        val unclassified = objs.filter {
            it.layerIndex < 0 || (layerMeta.isNotEmpty() && it.layerIndex >= layerMeta.size)
        }
        if (unclassified.isNotEmpty() && layerMeta.isNotEmpty()) {
            TilingLayerHeader(i18n("未分类"), unclassified.size)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (o in unclassified) {
                    TilingObjectRow(
                        o = o,
                        enabled = MapHub.enabledTilingId == o.id,
                        onSelect = { MapHub.selectTilingEnabled(o.id) },
                        onEdit = { editingId = o.id }
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        if (layerMeta.isEmpty() && objs.isNotEmpty()) {
            // 没有图层信息时直接列全部对象
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (o in objs) {
                    TilingObjectRow(
                        o = o,
                        enabled = MapHub.enabledTilingId == o.id,
                        onSelect = { MapHub.selectTilingEnabled(o.id) },
                        onEdit = { editingId = o.id }
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        // ---- 中心地块类型: 与上方平铺对象/图层同一套面板 UI(强调条标题 + 42dp 行 + 右侧编辑按钮) ----
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.width(3.dp).height(13.dp)
                    .background(Ep.HighlightSel, RoundedCornerShape(1.dp))
            )
            Spacer(Modifier.width(6.dp))
            Text(
                i18n("中心地块类型"), color = Ep.Text, fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(5.dp))
            if (MapHub.centerTypes.isNotEmpty()) {
                Text(
                    "${MapHub.centerTypes.size}", color = Ep.Sub,
                    fontSize = 8.5.sp, fontWeight = FontWeight.Medium, maxLines = 1
                )
            }
            Spacer(Modifier.weight(1f))
            if (onNewCenter != null) {
                Box(
                    Modifier.height(22.dp)
                        .background(Ep.Panel2, RoundedCornerShape(3.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                        .epClickable(interactionSource = null, indication = null) { onNewCenter() }
                        .padding(horizontal = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        i18n("+ 新建"), color = Ep.Text, fontSize = 8.5.sp,
                        fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false
                    )
                }
            }
        }
        if (MapHub.centerTypes.isEmpty()) {
            Text(
                i18n("还没有中心地块类型：点「+ 新建」，在合并集点选多个地块后点「保存类型」创建"),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
                modifier = Modifier.padding(start = 2.dp, bottom = 4.dp)
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (ct in MapHub.centerTypes) {
                    CenterTypeRow(
                        ct = ct,
                        selected = MapHub.selectedCenterId == ct.id,
                        onSelect = { MapHub.selectCenterType(ct.id) },
                        onEdit = { editingCenterId = ct.id }
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        Text(
            i18n("点击行=切换当前平铺对象；长按后上下滑=快速切换对象；点右侧「编辑」修改；回到地图后对应地块中心标 AUTO"),
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
        )
    }

    val editObj = editingId?.let { id -> MapHub.tilingObjects.firstOrNull { it.id == id } }
    if (editObj != null) {
        TilingObjectEditDialog(
            obj = editObj,
            layerNames = layerMeta.mapIndexed { i, m -> m.name.ifBlank { i18n("图层${i + 1}", "Layer${i + 1}", "Lapisan${i + 1}", "Слой${i + 1}") } },
            onClose = { editingId = null }
        )
    }
    val editCenter = editingCenterId?.let { id -> MapHub.centerTypes.firstOrNull { it.id == id } }
    if (editCenter != null) {
        CenterTypeEditDialog(
            ct = editCenter,
            onReselect = { ct ->
                editingCenterId = null
                onReselectCenter?.invoke(ct)
            },
            onClose = { editingCenterId = null }
        )
    }
}

// 分类层标题: 图层名 + 平铺层位标签 + 对象数量
@Composable
private fun TilingLayerHeader(name: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.width(3.dp).height(13.dp)
                .background(Ep.HighlightSel, RoundedCornerShape(1.dp))
        )
        Spacer(Modifier.width(6.dp))
        Text(
            name, color = Ep.Text, fontSize = 9.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(5.dp))
        Text(i18n("平铺层位"), color = Ep.Sub, fontSize = 7.sp, maxLines = 1, softWrap = false)
        Spacer(Modifier.weight(1f))
        if (count > 0) {
            Text("$count", color = Ep.Sub, fontSize = 8.5.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/**
 * 对象列表行长按上下切换:
 * - 短按/滑动不消费事件, 保留原来的点击选中与面板纵向滚动;
 * - 长按 240ms 后进入快速切换, 手指继续上下滑每 10dp 切换一个对象(上滑=上一个, 下滑=下一个),
 *   滑动时立即切换当前平铺对象; 松手停留在当前对象.
 */
@Composable
private fun Modifier.tilingObjectHoldSwitch(): Modifier {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    return this.pointerInput(Unit) {
        val stepPx = 10.dp.toPx()
        val slopPx = viewConfiguration.touchSlop
        kotlinx.coroutines.coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var long = false
                var lastY = down.position.y
                var acc = 0f
                val timer = launch {
                    kotlinx.coroutines.delay(240)
                    long = true
                    MapHub.beginQuickTilingSelect()
                    haptics.performHapticFeedback(
                        androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                    )
                }
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.pressed } ?: break
                    if (!long) {
                        if ((ch.position - down.position).getDistance() > slopPx || ch.isConsumed) {
                            break
                        }
                        lastY = ch.position.y
                    } else {
                        ch.consume()
                        acc += ch.position.y - lastY
                        lastY = ch.position.y
                        while (acc <= -stepPx) {
                            acc += stepPx
                            MapHub.quickStepTiling(-1)
                        }
                        while (acc >= stepPx) {
                            acc -= stepPx
                            MapHub.quickStepTiling(1)
                        }
                    }
                }
                timer.cancel()
            }
        }
    }
}

// 平铺对象行: 中间地块图片 + 名称(点行切换当前对象; 右侧「编辑」修改名称/属性/使用层)
@Composable
private fun TilingObjectRow(
    o: TilingObject, enabled: Boolean,
    onSelect: () -> Unit, onEdit: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(42.dp)
            .background(
                if (enabled) Ep.HighlightSel else Ep.Panel2,
                RoundedCornerShape(3.dp)
            )
            .border(1.dp, if (enabled) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight()
                .epClickable(interactionSource = null, indication = null) { onSelect() }
                .tilingObjectHoldSwitch()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (o.previewReady) {
                TilingBlocksPreview(o)
            } else {
                // 未设置外八/内四: 不显示地块预览
                Box(
                    Modifier.size(35.dp, 27.dp)
                        .background(Ep.Panel, RoundedCornerShape(2.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(2.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("?", color = Ep.Sub, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.width(6.dp))
            val outerName = MapHub.centerTypes.firstOrNull { it.id == o.outerType }?.name
            val innerName = MapHub.centerTypes.firstOrNull { it.id == o.innerType }?.name
            val typeInfo = buildString {
                if (outerName != null) append(i18n("外：$outerName", "Outside:$outerName", "Di luar:$outerName", "Снаружи:$outerName"))
                if (innerName != null) {
                    if (isNotEmpty()) append(" · ")
                    append(i18n("内：$innerName", "Inside:$innerName", "Di dalam:$innerName", "Внутри:$innerName"))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(
                    o.name.ifBlank { i18n("未命名") },
                    color = if (enabled) Color.Black else Ep.Text, fontSize = 10.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                if (typeInfo.isNotEmpty()) {
                    Text(
                        typeInfo,
                        color = if (enabled) Color.Black.copy(alpha = 0.75f) else Ep.Sub,
                        fontSize = 7.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (!o.previewReady) {
                    Text(
                        i18n("待设外八/内四"),
                        color = if (enabled) Color.Black.copy(alpha = 0.7f) else Ep.Sub,
                        fontSize = 7.sp, maxLines = 1, softWrap = false
                    )
                }
            }
        }
        // 当前选中对象右侧: 编辑按钮(点行只切换对象, 点此才编辑)
        if (enabled) {
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier.height(26.dp)
                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                    .epClickable(interactionSource = null, indication = null) { onEdit() }
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    i18n("编辑", "Edit", "Edit", "Редактировать"),
                    color = Ep.Text, fontSize = 8.5.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, softWrap = false
                )
            }
        }
    }
}

@Composable
private fun TilingObjectEditDialog(
    obj: TilingObject,
    layerNames: List<String>,
    onClose: () -> Unit,
) {
    var name by remember(obj.id) { mutableStateOf(obj.name) }
    var props by remember(obj.id) { mutableStateOf(obj.props) }
    var layerIdx by remember(obj.id) { mutableStateOf(obj.layerIndex) }
    var outerType by remember(obj.id) { mutableIntStateOf(obj.outerType) }
    var innerType by remember(obj.id) { mutableIntStateOf(obj.innerType) }
    var confirmDelete by remember(obj.id) { mutableStateOf(false) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(300.dp)
                    .heightIn(max = 680.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("编辑平铺对象"), color = Ep.Text, fontSize = 14.sp,
                        fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    EpIcon(36, Ep.DangerSoft, modifier = Modifier
                        .epClickable(interactionSource = null, indication = null) { onClose() }
                        .padding(horizontal = 6.dp), size = 15.5.dp)
                }
                Spacer(Modifier.height(8.dp))

                // 1) 名称
                TilingFieldRow(i18n("名称"), name) { name = it }
                Spacer(Modifier.height(5.dp))
                // 2) 属性
                TilingFieldRow(i18n("属性"), props) { props = it }
                Spacer(Modifier.height(8.dp))
                // 3) 外/内中心地块类型选择(单选, 可清空)
                Text(i18n("外部视为地块"), color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.height(4.dp))
                CenterTypeListChooser(selected = outerType) { outerType = it }
                Spacer(Modifier.height(7.dp))
                Text(i18n("内部视为地块"), color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.height(4.dp))
                CenterTypeListChooser(selected = innerType) { innerType = it }
                Spacer(Modifier.height(8.dp))
                // 4) 使用层分类
                Text(i18n("使用层"), color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val choices = listOf(-1) + layerNames.indices.toList()
                    for (ci in choices) {
                        val label = if (ci < 0) i18n("未分类") else layerNames.getOrElse(ci) { i18n("图层${ci + 1}", "Layer${ci + 1}", "Lapisan${ci + 1}", "Слой${ci + 1}") }
                        val on = layerIdx == ci
                        Row(
                            Modifier.fillMaxWidth().height(28.dp)
                                .background(
                                    if (on) Ep.HighlightSel else Ep.Panel2,
                                    RoundedCornerShape(3.dp)
                                )
                                .border(
                                    1.dp, if (on) Ep.HighlightSel else Ep.Line,
                                    RoundedCornerShape(3.dp)
                                )
                                .epClickable(interactionSource = null, indication = null) { layerIdx = ci }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(label, color = if (on) Color.Black else Ep.Text,
                                fontSize = 9.5.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.weight(1f))
                            if (on) Text(i18n("✓"), color = Color.Black, fontSize = 10.sp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TilingBtn(i18n("删除"), false, danger = true) {
                        confirmDelete = true
                    }
                    Spacer(Modifier.weight(1f))
                    TilingBtn(i18n("取消"), false) { onClose() }
                    Spacer(Modifier.width(5.dp))
                    TilingBtn(i18n("保存"), true) {
                        MapHub.updateTilingObject(
                            obj.id, name.trim(), props.trim(), layerIdx,
                            outerType = if (outerType != obj.outerType) outerType else null,
                            innerType = if (innerType != obj.innerType) innerType else null
                        )
                        onClose()
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        EpConfirmDialog(
            title = i18n("确认删除平铺对象", "Delete tiling object?", "Hapus objek penataan?", "Удалить объект мозаики?"),
            message = i18n(
                "确定删除平铺对象「${obj.name.ifBlank { i18n("未命名") }}」？",
                "Delete tiling object “${obj.name.ifBlank { i18n("Unnamed") }}”?",
                "Hapus objek penataan “${obj.name.ifBlank { i18n("Tanpa nama") }}”?"
            , "Удалить объект мозаики «${obj.name.ifBlank { i18n("Unnamed") }}»?"),
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                MapHub.deleteTilingObject(obj.id)
                onClose()
            }
        )
    }
}

// 中心地块类型直接列表选择: 未设置 + 全部中心类型(缩略图+名称+块数), 当前项高亮并打勾
@Composable
private fun CenterTypeListChooser(selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        CenterTypeListRow(
            ct = null,
            name = i18n("未设置"),
            sub = i18n("不设置"),
            on = selected <= 0
        ) { onSelect(-1) }
        for (ct in MapHub.centerTypes) {
            CenterTypeListRow(
                ct = ct,
                name = ct.name.ifBlank { i18n("类型${ct.id}", "Type${ct.id}", "Ketik${ct.id}", "Введите${ct.id}") },
                sub = i18n("${ct.tileIds.size} 个地块", "${ct.tileIds.size} tiles", "${ct.tileIds.size} parsel", "${ct.tileIds.size} посылки"),
                on = selected == ct.id
            ) { onSelect(ct.id) }
        }
        if (MapHub.centerTypes.isEmpty()) {
            Text(
                i18n("还没有中心地块类型，先在合并集用「中心」工具选择并保存类型"),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
                modifier = Modifier.padding(top = 1.dp)
            )
        }
    }
}

@Composable
private fun CenterTypeListRow(
    ct: CenterType?,
    name: String,
    sub: String,
    on: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(38.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (ct != null) {
            CenterTilesPreview(ct, 34.dp, 21.dp)
        } else {
            Box(
                Modifier.size(34.dp, 21.dp)
                    .background(Ep.Panel, RoundedCornerShape(2.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(2.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "—",
                    color = if (on) Color.Black.copy(alpha = 0.6f) else Ep.Sub,
                    fontSize = 9.sp, maxLines = 1
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                name,
                color = if (on) Color.Black else Ep.Text,
                fontSize = 9.5.sp, lineHeight = 11.sp,
                fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                sub,
                color = if (on) Color.Black.copy(alpha = 0.72f) else Ep.Sub,
                fontSize = 7.sp, lineHeight = 8.5.sp, maxLines = 1, softWrap = false,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (on) {
            Text(i18n("✓"), color = Color.Black, fontSize = 10.sp)
        }
    }
}

@Composable
private fun TilingFieldRow(label: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(40.dp))
        Box(
            Modifier.weight(1f).height(24.dp)
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = Ep.Text, fontSize = 9.5.sp),
                cursorBrush = SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun TilingBtn(label: String, primary: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.height(26.dp)
            .background(
                when {
                    danger -> Ep.Danger.copy(alpha = 0.16f)
                    primary -> Ep.Accent
                    else -> Ep.Panel2
                },
                RoundedCornerShape(3.dp)
            )
            .border(1.dp, when {
                danger -> Ep.Danger
                primary -> Ep.Accent
                else -> Ep.Line
            }, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = when {
            danger -> Ep.DangerSoft
            primary -> Ep.Bg
            else -> Ep.Text
        }, fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/**
 * 平铺衔接对象行内的 13 块紧凑预览：
 * 左侧 3×3 九块(四角外角+四边+中心)，右侧 2×2 四块内四角(不散开)；每格 7dp，总 43×27dp。
 */
// 中心地块类型行: 与平铺对象行同款 UI(42dp 行/左侧 43×27 预览/名称+数量/选中行右侧「编辑」)
@Composable
private fun CenterTypeRow(
    ct: CenterType,
    selected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(42.dp)
            .background(
                if (selected) Ep.HighlightSel else Ep.Panel2,
                RoundedCornerShape(3.dp)
            )
            .border(
                1.dp,
                if (selected) Ep.HighlightSel else Ep.Line,
                RoundedCornerShape(3.dp)
            )
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight()
                .epClickable(interactionSource = null, indication = null) { onSelect() }
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CenterTilesPreview(ct)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(
                    ct.name.ifBlank { i18n("类型${ct.id}", "Type${ct.id}", "Ketik${ct.id}", "Введите${ct.id}") },
                    color = if (selected) Color.Black else Ep.Text,
                    fontSize = 10.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    i18n("${ct.tileIds.size} 个地块", "${ct.tileIds.size} tiles", "${ct.tileIds.size} parsel", "${ct.tileIds.size} посылки"),
                    color = if (selected) Color.Black.copy(alpha = 0.75f) else Ep.Sub,
                    fontSize = 7.sp, maxLines = 1, softWrap = false,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (selected) {
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier.height(26.dp)
                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                    .epClickable(interactionSource = null, indication = null) { onEdit() }
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    i18n("编辑", "Edit", "Edit", "Редактировать"),
                    color = Ep.Text, fontSize = 8.5.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, softWrap = false
                )
            }
        }
    }
}

// 中心地块类型预览: 43×27dp 小图块, 最多展示前 6 个地块的拼接缩略图
@Composable
private fun CenterTilesPreview(ct: CenterType, width: Dp = 43.dp, height: Dp = 27.dp) {
    val bmp = MapHub.tileset
    val img = remember(bmp) { bmp?.asImageBitmap() }
    val cols = MapHub.tsCols
    val tw = MapHub.tsTileW
    val th = MapHub.tsTileH
    val margin = MapHub.tsMargin.coerceAtLeast(0)
    val spacing = MapHub.tsSpacing.coerceAtLeast(0)
    Box(
        Modifier.size(width, height)
            .background(Ep.Panel, RoundedCornerShape(2.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(2.dp))
            .padding(2.dp)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val shown = ct.tileIds.take(6)
            val n = shown.size
            if (n <= 0) return@Canvas
            val gridCols = when {
                n <= 2 -> n
                n <= 4 -> 2
                else -> 3
            }
            val gridRows = (n + gridCols - 1) / gridCols
            val gap = 1.dp.toPx()
            val cw = (size.width - gap * (gridCols - 1)) / gridCols
            val chh = (size.height - gap * (gridRows - 1)) / gridRows
            if (cw <= 0f || chh <= 0f) return@Canvas
            for ((i, id) in shown.withIndex()) {
                val c = i % gridCols
                val r = i / gridCols
                val left = c * (cw + gap)
                val top = r * (chh + gap)
                var drawn = false
                if (bmp != null && img != null && id > 0 && cols > 0 && tw > 0 && th > 0) {
                    val zero = id - 1
                    val sx = margin + (zero % cols) * (tw + spacing)
                    val sy = margin + (zero / cols) * (th + spacing)
                    if (sx >= 0 && sy >= 0 && sx + tw <= bmp.width && sy + th <= bmp.height) {
                        // 保持瓦片原始宽高比(contain), 不拉伸压扁
                        val tileAspect = tw.toFloat() / th.coerceAtLeast(1).toFloat()
                        val cellAspect = cw / chh.coerceAtLeast(0.0001f)
                        val dw: Float
                        val dh: Float
                        if (tileAspect >= cellAspect) {
                            dw = cw
                            dh = (cw / tileAspect).coerceAtMost(chh)
                        } else {
                            dh = chh
                            dw = (chh * tileAspect).coerceAtMost(cw)
                        }
                        val dx = left + (cw - dw) * 0.5f
                        val dy = top + (chh - dh) * 0.5f
                        drawImage(
                            img,
                            srcOffset = IntOffset(sx, sy),
                            srcSize = IntSize(tw, th),
                            dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()),
                            dstSize = IntSize(
                                dw.roundToInt().coerceAtLeast(1),
                                dh.roundToInt().coerceAtLeast(1)
                            ),
                            filterQuality = FilterQuality.None
                        )
                        drawn = true
                    }
                }
                if (!drawn) {
                    drawRect(Color(0xFF2A3038), Offset(left, top), Size(cw, chh))
                }
            }
        }
    }
}

// 中心地块类型编辑框: 改名称/重新选择地块/删除
@Composable
private fun CenterTypeEditDialog(
    ct: CenterType,
    onReselect: (CenterType) -> Unit,
    onClose: () -> Unit,
) {
    var name by remember(ct.id) { mutableStateOf(ct.name) }
    var confirmDelete by remember(ct.id) { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(300.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        i18n("编辑中心地块类型"), color = Ep.Text, fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.weight(1f))
                    EpIcon(36, Ep.DangerSoft, modifier = Modifier
                        .epClickable(interactionSource = null, indication = null) { onClose() }
                        .padding(horizontal = 6.dp), size = 15.5.dp)
                }
                Spacer(Modifier.height(8.dp))
                TilingFieldRow(i18n("名称"), name) { name = it }
                Spacer(Modifier.height(8.dp))
                Text(i18n("包含地块"), color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth().height(36.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CenterTilesPreview(ct)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        i18n("${ct.tileIds.size} 个地块", "${ct.tileIds.size} tiles", "${ct.tileIds.size} parsel", "${ct.tileIds.size} посылки"),
                        color = Ep.Text, fontSize = 9.5.sp, maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        Modifier.height(26.dp)
                            .background(Ep.Panel2, RoundedCornerShape(3.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                            .epClickable(interactionSource = null, indication = null) { onReselect(ct) }
                            .padding(horizontal = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            i18n("重新选择"), color = Ep.Text, fontSize = 8.5.sp,
                            fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TilingBtn(i18n("删除"), false, danger = true) {
                        confirmDelete = true
                    }
                    Spacer(Modifier.weight(1f))
                    TilingBtn(i18n("取消"), false) { onClose() }
                    Spacer(Modifier.width(5.dp))
                    TilingBtn(i18n("保存"), true) {
                        MapHub.updateCenterType(ct.id, name.trim(), null)
                        onClose()
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        EpConfirmDialog(
            title = i18n("确认删除中心地块类型", "Delete center tile type?", "Hapus tipe ubin tengah?", "Удалить тип центральной плитки?"),
            message = i18n(
                "确定删除中心地块类型「${ct.name.ifBlank { i18n("类型${ct.id}", "Type ${ct.id}", "Tipe ${ct.id}", "Тип ${ct.id}") }}」？",
                "Delete center tile type “${ct.name.ifBlank { i18n("类型${ct.id}", "Type ${ct.id}", "Tipe ${ct.id}", "Тип ${ct.id}") }}”?",
                "Hapus tipe ubin tengah “${ct.name.ifBlank { i18n("类型${ct.id}", "Type ${ct.id}", "Tipe ${ct.id}", "Тип ${ct.id}") }}”?",
                "Удалить тип центрального тайла «${ct.name.ifBlank { i18n("类型${ct.id}", "Type ${ct.id}", "Tipe ${ct.id}", "Тип ${ct.id}") }}»?"
            ),
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                MapHub.deleteCenterType(ct.id)
                onClose()
            }
        )
    }
}

@Composable
private fun TilingBlocksPreview(o: TilingObject) {
    val bmp = MapHub.tileset
    val img = remember(bmp) { bmp?.asImageBitmap() }
    val cols = MapHub.tsCols
    val tw = MapHub.tsTileW
    val th = MapHub.tsTileH
    val margin = MapHub.tsMargin.coerceAtLeast(0)
    val spacing = MapHub.tsSpacing.coerceAtLeast(0)
    val roles = remember(o.id, o.tileIds, o.roleIds, o.centerId, o.inner2x2) {
        MapHub.tilingRoleTileIds(o)
    }
    val outerOrder = remember { intArrayOf(5, 1, 6, 4, 0, 2, 7, 3, 8) }
    val cell = 7.dp
    val gap = 1.dp
    val gridW = cell * 5f + gap * 4f
    val gridH = cell * 3f + gap * 2f
    Box(
        Modifier.size(gridW + 4.dp, gridH + 4.dp)
            .background(Ep.Panel, RoundedCornerShape(2.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(2.dp))
            .padding(2.dp)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cw = cell.toPx()
            val gp = gap.toPx()
            val dw = cw.roundToInt().coerceAtLeast(1)
            val rightX = 3f * (cw + gp)
            val rightY = (cw + gp) * 0.5f
            fun drawCell(id: Int, left: Float, top: Float) {
                val valid = img != null && id > 0 && cols > 0 && tw > 0 && th > 0
                if (valid) {
                    val zero = id - 1
                    val sx = margin + (zero % cols) * (tw + spacing)
                    val sy = margin + (zero / cols) * (th + spacing)
                    val bitmap = bmp
                    if (bitmap != null && sx >= 0 && sy >= 0 && sx + tw <= bitmap.width && sy + th <= bitmap.height) {
                        drawImage(
                            img, srcOffset = IntOffset(sx, sy), srcSize = IntSize(tw, th),
                            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                            dstSize = IntSize(dw, dw), filterQuality = FilterQuality.None
                        )
                        return
                    }
                }
                drawRect(
                    Color(0xFF2A3038),
                    topLeft = androidx.compose.ui.geometry.Offset(left, top),
                    size = androidx.compose.ui.geometry.Size(cw, cw)
                )
            }
            // 左侧 3×3(外角/四边/中心)
            for (i in 0 until 9) {
                val r = i / 3
                val c = i % 3
                drawCell(roles.getOrElse(outerOrder[i]) { 0 }, c * (cw + gp), r * (cw + gp))
            }
            // 右侧 2×2(左上/右上/左下/右下内角, 四块聚在一起)
            for (i in 0 until 4) {
                val r = i / 2
                val c = i % 2
                drawCell(roles.getOrElse(9 + i) { 0 }, rightX + c * (cw + gp), rightY + r * (cw + gp))
            }
        }
    }
}

@Composable
internal fun TilingTileSwatch(id: Int, size: Dp) {
    val bmp = MapHub.tileset
    val cols = MapHub.tsCols
    val tw = MapHub.tsTileW
    val th = MapHub.tsTileH
    val margin = MapHub.tsMargin.coerceAtLeast(0)
    val spacing = MapHub.tsSpacing.coerceAtLeast(0)
    Box(
        Modifier.size(size).background(Ep.Panel, RoundedCornerShape(2.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(2.dp))
    ) {
        if (bmp != null && id > 0 && cols > 0 && tw > 0 && th > 0) {
            val img = remember(bmp) { bmp.asImageBitmap() }
            Canvas(Modifier.fillMaxSize().padding(2.dp)) {
                val zero = id - 1
                val sx = margin + (zero % cols) * (tw + spacing)
                val sy = margin + (zero / cols) * (th + spacing)
                if (sx < 0 || sy < 0 || sx + tw > bmp.width || sy + th > bmp.height) return@Canvas
                if (this.size.width <= 0f || this.size.height <= 0f) return@Canvas
                val scale = minOf(this.size.width / tw, this.size.height / th)
                val dstW = (tw * scale).roundToInt().coerceAtLeast(1)
                val dstH = (th * scale).roundToInt().coerceAtLeast(1)
                drawImage(
                    img, srcOffset = IntOffset(sx, sy), srcSize = IntSize(tw, th),
                    dstOffset = IntOffset(
                        ((this.size.width - dstW) * 0.5f).roundToInt(),
                        ((this.size.height - dstH) * 0.5f).roundToInt()
                    ),
                    dstSize = IntSize(dstW, dstH), filterQuality = FilterQuality.None
                )
            }
        }
    }
}

private fun tilingBlockHasTile(b: MapTilesetBlock, tileId: Int): Boolean {
    val tw = MapHub.tsTileW.coerceAtLeast(1)
    val cols = if (MapHub.tsCols > 0) MapHub.tsCols else b.atlasCols
    if (cols <= 0) return false
    val zero = tileId - 1
    val c = zero % cols
    val r = zero / cols
    val colOff = b.x / tw
    return c >= colOff && c < colOff + b.cols && r >= b.atlasRow && r < b.atlasRow + b.rows
}
