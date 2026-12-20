package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 组装块工作区「图层」悬浮面板(仅组装块使用, 右下角图层按钮打开).
 *
 * 结构自上而下(面板整体可滚动, 列表均为普通 Column 循环):
 *  - 头部: 标题「组装块图层」+ 集数 + 关闭 ✕(只有 ✕ 调 onClose)
 *  - 醒目按钮「+ 创建组装块」
 *  - 创建集列表: MapHub.extraTilesets 倒序(新集在上), 点击切换当前集, 长按编辑集
 *  - 集内图层列表(当前集): set.layers 倒序(顶层在上), 点击切换当前层, 长按编辑图层
 *
 * 显示模式按钮在右侧工具栏, 本面板只负责创建时选择显示模式, 不重复放置.
 * 扁平 Ep 风格: 纯色块 + 1dp 描边 + 小圆角, 无 Material Card/阴影/渐变.
 */
@Composable
fun AssembleLayerPanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val items = MapHub.extraTilesets
    val enabledId = MapHub.enabledExtraTilesetId
    val activeSet = MapHub.activeAssembleSet()

    val cfg = LocalConfiguration.current
    // 顶部 104dp 由调用方留出; 底部为地图底栏(约 150dp)让位; 上限 520dp, 下限 240dp
    val maxPanelH = (cfg.screenHeightDp - 104 - 150).coerceIn(240, 520).dp
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    var creating by remember { mutableStateOf(false) }
    var editingSetId by remember { mutableStateOf<Int?>(null) }
    var editingLayerId by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier.width(252.dp).heightIn(min = 240.dp, max = maxPanelH)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            // 面板吃点击: 点空白不会落到下面视口(空 clickable 不震, 沿用 MapLayerPanel)
            .clickable(interactionSource = null, indication = null) { }
            .verticalScroll(rememberScrollState())
            .padding(8.dp)
    ) {
        // ---- 头部 ----
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n("组装块图层", "Assembly layers", "Lapisan rakitan"),
                color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, softWrap = false
            )
            Spacer(Modifier.weight(1f))
            Text(
                i18n("${items.size} 集", "${items.size} sets", "${items.size} set"),
                color = Ep.Sub, fontSize = 8.sp, maxLines = 1, softWrap = false
            )
            Spacer(Modifier.width(8.dp))
            EpIcon(36, Ep.DangerSoft, modifier = Modifier
                .epClickable(interactionSource = null, indication = null) { onClose() }
                .padding(horizontal = 5.dp), size = 12.dp)
        }

        // ---- 创建组装块 ----
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.fillMaxWidth().height(30.dp)
                .background(Ep.HighlightSel, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.HighlightSel, RoundedCornerShape(4.dp))
                .epClickable(interactionSource = null, indication = null) { creating = true },
            contentAlignment = Alignment.Center
        ) {
            Text(
                i18n("+ 创建组装块", "+ Create assembly", "+ Buat rakitan"),
                color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, softWrap = false
            )
        }

        // ---- 创建集列表 ----
        Spacer(Modifier.height(10.dp))
        Text(
            i18n("创建集", "Creation sets", "Set pembuatan"),
            color = Ep.Sub, fontSize = 8.5.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, softWrap = false
        )
        Spacer(Modifier.height(4.dp))
        if (items.isEmpty()) {
            Text(
                i18n(
                    "还没有创建集：点「+ 创建组装块」创建",
                    "No creation sets yet: tap “+ Create assembly” to create one",
                    "Belum ada set pembuatan: ketuk “+ Buat rakitan” untuk membuatnya"
                ),
                color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp,
                modifier = Modifier.padding(vertical = 6.dp)
            )
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                // 数据顺序为旧→新; 列表从上到下显示为 新→旧
                for (o in items.reversed()) {
                    val modeText = MapHub.assembleViewModeLong(o.viewMode)
                    val createdText = if (o.createdAt > 0) {
                        " · " + dateFmt.format(Date(o.createdAt))
                    } else ""
                    val subtitle = i18n(
                        "${o.cols}×${o.rows} 格 · $modeText · ${o.layers.size} 层$createdText",
                        "${o.cols}×${o.rows} tiles · $modeText · ${o.layers.size} layers$createdText",
                        "${o.cols}×${o.rows} ubin · $modeText · ${o.layers.size} lapisan$createdText"
                    )
                    AssembleSetRow(
                        o = o,
                        selected = o.id == enabledId,
                        subtitle = subtitle,
                        onTap = { MapHub.selectExtraTileset(o.id) },
                        onLongPress = { editingSetId = o.id }
                    )
                }
            }
        }

        // ---- 集内图层 / 未选创建集提示 ----
        if (activeSet != null) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    i18n("集内图层", "Set layers", "Lapisan set"),
                    color = Ep.Sub, fontSize = 8.5.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, softWrap = false
                )
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.height(20.dp)
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                        .epClickable(interactionSource = null, indication = null) {
                            MapHub.createAssembleLayer()
                        }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        i18n("+ 新建图层", "+ New layer", "+ Lapisan baru"),
                        color = Ep.Text, fontSize = 7.5.sp, maxLines = 1, softWrap = false
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                // 数据顺序为底→顶; 列表从上到下显示为 顶层→底层
                for (l in activeSet.layers.reversed()) {
                    AssembleLayerRow(
                        l = l,
                        selected = l.id == activeSet.activeLayerId,
                        onTap = { MapHub.selectAssembleLayer(l.id) },
                        onLongPress = { editingLayerId = l.id }
                    )
                }
            }
        } else {
            Spacer(Modifier.height(8.dp))
            Text(
                i18n(
                    "当前：组装块草稿（未选创建集）",
                    "Current: assembly draft (no creation set selected)",
                    "Saat ini: draf rakitan (tanpa set pembuatan terpilih)"
                ),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }

    // ---- 创建集对话框(创建) ----
    if (creating) {
        val nextId = (items.maxOfOrNull { it.id } ?: 0) + 1
        val defSize = remember { MapHub.activeAssembleLayerSize() }
        var name by remember {
            mutableStateOf(
                i18n("组装块$nextId", "Assembly $nextId", "Rakitan $nextId")
            )
        }
        var cols by remember { mutableStateOf(defSize.first.toString()) }
        var rows by remember { mutableStateOf(defSize.second.toString()) }
        // 默认「单层」=2; 「全部图层」=0 (创建时不使用 1=堆积)
        var viewMode by remember { mutableStateOf(2) }
        AssembleDialogFrame(onDismiss = { creating = false }) {
            AssembleDialogHeader(
                title = i18n("创建组装块", "Create assembly", "Buat rakitan"),
                onClose = { creating = false }
            )
            Spacer(Modifier.height(8.dp))
            AssembleTextField(i18n("名称", "Name", "Nama"), name) { name = it.take(24) }
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("宽（格）", "Width (tiles)", "Lebar (ubin)"),
                        cols
                    ) { cols = it }
                }
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("高（格）", "Height (tiles)", "Tinggi (ubin)"),
                        rows
                    ) { rows = it }
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(
                i18n("显示模式", "Display mode", "Mode tampilan"),
                color = Ep.Sub, fontSize = 8.sp, maxLines = 1, softWrap = false
            )
            Spacer(Modifier.height(3.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssembleModeOption(
                    label = i18n("单层", "Single", "Tunggal"),
                    selected = viewMode == 2,
                    modifier = Modifier.weight(1f)
                ) { viewMode = 2 }
                AssembleModeOption(
                    label = i18n("全部图层", "All layers", "Semua lapisan"),
                    selected = viewMode == 0,
                    modifier = Modifier.weight(1f)
                ) { viewMode = 0 }
            }
            Spacer(Modifier.height(5.dp))
            Text(
                i18n(
                    "新集会附带一个当前图层；单层=只显示该集当前层，全部图层=显示该集所有层。",
                    "A new set comes with one active layer; Single = show only this set's active layer, All layers = show every layer in this set.",
                    "Set baru disertai satu lapisan aktif; Tunggal = tampilkan hanya lapisan aktif set ini, Semua lapisan = tampilkan semua lapisan dalam set ini."
                ),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                AssembleDialogBtn(i18n("取消", "Cancel", "Batal"), primary = false) {
                    creating = false
                }
                Spacer(Modifier.width(5.dp))
                AssembleDialogBtn(i18n("创建", "Create", "Buat"), primary = true) {
                    val c = cols.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: defSize.first
                    val r = rows.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: defSize.second
                    MapHub.createAndSelectExtraTileset(c, r, name, viewMode)
                    creating = false
                }
            }
        }
    }

    // ---- 创建集对话框(编辑) ----
    val editSet = editingSetId?.let { id -> items.firstOrNull { it.id == id } }
    if (editSet != null) {
        var name by remember(editSet.id) { mutableStateOf(editSet.name) }
        var cols by remember(editSet.id) { mutableStateOf(editSet.cols.toString()) }
        var rows by remember(editSet.id) { mutableStateOf(editSet.rows.toString()) }
        var confirmDelete by remember(editSet.id) { mutableStateOf(false) }
        AssembleDialogFrame(onDismiss = { editingSetId = null }) {
            AssembleDialogHeader(
                title = i18n("编辑创建集", "Edit creation set", "Edit set pembuatan"),
                onClose = { editingSetId = null }
            )
            Spacer(Modifier.height(8.dp))
            AssembleTextField(i18n("名称", "Name", "Nama"), name) { name = it.take(24) }
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("宽（格）", "Width (tiles)", "Lebar (ubin)"),
                        cols
                    ) { cols = it }
                }
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("高（格）", "Height (tiles)", "Tinggi (ubin)"),
                        rows
                    ) { rows = it }
                }
            }
            Spacer(Modifier.height(7.dp))
            AssembleInfoRow(
                i18n("显示模式", "Display mode", "Mode tampilan"),
                MapHub.assembleViewModeLong(editSet.viewMode)
            )
            AssembleInfoRow(
                i18n("创建时间", "Created", "Dibuat"),
                if (editSet.createdAt > 0) dateFmt.format(Date(editSet.createdAt)) else "—"
            )
            AssembleInfoRow(
                i18n("图层数", "Layers", "Jumlah lapisan"),
                i18n(
                    "${editSet.layers.size} 层",
                    "${editSet.layers.size} layers",
                    "${editSet.layers.size} lapisan"
                )
            )
            Spacer(Modifier.height(5.dp))
            Text(
                i18n(
                    "修改尺寸按左上角保留已有地块，并同步到该集所有图层。",
                    "Resizing keeps existing tiles anchored at the top-left and applies to every layer in this set.",
                    "Ubah ukuran mempertahankan ubin yang ada dari kiri atas dan diterapkan ke semua lapisan dalam set ini."
                ),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AssembleDialogBtn(
                    i18n("删除", "Delete", "Hapus"),
                    primary = false,
                    danger = true
                ) {
                    confirmDelete = true
                }
                Spacer(Modifier.weight(1f))
                AssembleDialogBtn(i18n("取消", "Cancel", "Batal"), primary = false) {
                    editingSetId = null
                }
                Spacer(Modifier.width(5.dp))
                AssembleDialogBtn(i18n("保存", "Save", "Simpan"), primary = true) {
                    val c = cols.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: editSet.cols
                    val r = rows.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: editSet.rows
                    MapHub.updateExtraTileset(editSet.id, name, c, r)
                    editingSetId = null
                }
            }
        }
        if (confirmDelete) {
            EpConfirmDialog(
                title = i18n("确认删除创建集", "Delete creation set?", "Hapus set pembuatan?"),
                message = i18n(
                    "确定删除创建集「${editSet.name}」？该创建集的全部图层与地块数据将被删除且不可恢复。",
                    "Delete creation set “${editSet.name}”? All layers and tile data in this set will be permanently removed.",
                    "Hapus set pembuatan “${editSet.name}”? Semua lapisan dan data ubin dalam set ini akan dihapus permanen."
                ),
                onDismiss = { confirmDelete = false },
                onConfirm = {
                    confirmDelete = false
                    editingSetId = null
                    MapHub.deleteExtraTileset(editSet.id)
                }
            )
        }
    }

    // ---- 集内图层编辑对话框 ----
    val editLayer = editingLayerId?.let { id ->
        activeSet?.layers?.firstOrNull { it.id == id }
    }
    if (activeSet != null && editLayer != null) {
        val setId = activeSet.id
        val canDelete = activeSet.layers.size > 1
        var name by remember(setId, editLayer.id) { mutableStateOf(editLayer.name) }
        var confirmDelete by remember(setId, editLayer.id) { mutableStateOf(false) }
        AssembleDialogFrame(onDismiss = { editingLayerId = null }) {
            AssembleDialogHeader(
                title = i18n("编辑图层", "Edit layer", "Edit lapisan"),
                onClose = { editingLayerId = null }
            )
            Spacer(Modifier.height(8.dp))
            AssembleTextField(i18n("名称", "Name", "Nama"), name) { name = it.take(24) }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AssembleDialogBtn(
                    i18n("删除", "Delete", "Hapus"),
                    primary = false,
                    danger = true,
                    enabled = canDelete
                ) {
                    confirmDelete = true
                }
                Spacer(Modifier.weight(1f))
                AssembleDialogBtn(i18n("取消", "Cancel", "Batal"), primary = false) {
                    editingLayerId = null
                }
                Spacer(Modifier.width(5.dp))
                AssembleDialogBtn(i18n("保存", "Save", "Simpan"), primary = true) {
                    MapHub.updateAssembleLayer(setId, editLayer.id, name)
                    editingLayerId = null
                }
            }
        }
        if (confirmDelete) {
            val layerName = editLayer.name.ifBlank {
                i18n("未命名", "Unnamed", "Tanpa nama")
            }
            EpConfirmDialog(
                title = i18n("确认删除图层", "Delete layer?", "Hapus lapisan?"),
                message = i18n(
                    "确定删除图层「$layerName」？该层的全部地块数据将被删除且不可恢复。",
                    "Delete layer “$layerName”? All tile data on this layer will be permanently removed.",
                    "Hapus lapisan “$layerName”? Semua data ubin di lapisan ini akan dihapus permanen."
                ),
                onDismiss = { confirmDelete = false },
                onConfirm = {
                    confirmDelete = false
                    editingLayerId = null
                    if (canDelete) MapHub.deleteAssembleLayer(editLayer.id)
                }
            )
        }
    }
}

/** 创建集行: 组装块图标 + 名称/属性 + 当前标记; 当前集整行 HighlightSel 高亮; 点击切换, 长按编辑. */
@Composable
private fun AssembleSetRow(
    o: ExtraTileset,
    selected: Boolean,
    subtitle: String,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val mainTint = if (selected) Color.Black else Ep.Text
    val subTint = if (selected) Color.Black.copy(alpha = 0.65f) else Ep.Sub
    Row(
        Modifier.fillMaxWidth().height(48.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (selected) Color.Black else Ep.Line, RoundedCornerShape(4.dp))
            .pointerInput(o.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onLongPress = { onLongPress() }
                )
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EpIcon(9, mainTint, size = 15.dp)
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    o.name.ifBlank { i18n("未命名", "Unnamed", "Tanpa nama") },
                    color = mainTint,
                    fontSize = 10.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (selected) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        i18n("当前", "Active", "Aktif"),
                        color = Color.Black, fontSize = 7.5.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, softWrap = false
                    )
                }
            }
            Spacer(Modifier.height(1.dp))
            Text(
                subtitle,
                color = subTint,
                fontSize = 7.sp, lineHeight = 9.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 集内图层行: 图层图标 + 名称/尺寸 + 当前层标记; 当前层整行 HighlightSel 高亮; 点击切换, 长按编辑. */
@Composable
private fun AssembleLayerRow(
    l: AssembleLayer,
    selected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val mainTint = if (selected) Color.Black else Ep.Text
    val subTint = if (selected) Color.Black.copy(alpha = 0.65f) else Ep.Sub
    Row(
        Modifier.fillMaxWidth().height(42.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (selected) Color.Black else Ep.Line, RoundedCornerShape(4.dp))
            .pointerInput(l.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onLongPress = { onLongPress() }
                )
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EpIcon(9, mainTint, size = 15.dp)
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Text(
                l.name.ifBlank { i18n("未命名", "Unnamed", "Tanpa nama") },
                color = mainTint,
                fontSize = 10.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                i18n(
                    "${l.cols}×${l.rows} 格",
                    "${l.cols}×${l.rows} tiles",
                    "${l.cols}×${l.rows} ubin"
                ),
                color = subTint,
                fontSize = 7.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (selected) {
            Spacer(Modifier.width(4.dp))
            Text(
                i18n("当前层", "Active layer", "Lapisan aktif"),
                color = Color.Black, fontSize = 7.5.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, softWrap = false
            )
        }
    }
}

/** 创建集只读属性行: 左标签 + 右值, 全部 Ep.Sub 小字. */
@Composable
private fun AssembleInfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().height(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, color = Ep.Sub, fontSize = 8.sp, maxLines = 1, softWrap = false,
            modifier = Modifier.width(52.dp)
        )
        Text(
            value, color = Ep.Sub, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** 创建对话框显示模式选项: 选中 HighlightSel 底/黑字/黑边; 未选中 Panel2 底 + Line 边 + Ep.Text. */
@Composable
private fun AssembleModeOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier.height(28.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (selected) Color.Black else Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Color.Black else Ep.Text,
            fontSize = 9.5.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1, softWrap = false
        )
    }
}

/** 对话框统一外框: 全屏 0.55 黑色遮罩 + 居中 300dp 扁平面板. */
@Composable
private fun AssembleDialogFrame(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(300.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .padding(12.dp),
                content = content
            )
        }
    }
}

/** 对话框标题行: 标题 + 右上 ✕. */
@Composable
private fun AssembleDialogHeader(title: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title, color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(6.dp))
        EpIcon(36, Ep.DangerSoft, modifier = Modifier
            .epClickable(interactionSource = null, indication = null) { onClose() }
            .padding(horizontal = 6.dp), size = 15.5.dp)
    }
}

/** 名称输入行: 左标签 + 右扁平输入框. */
@Composable
private fun AssembleTextField(label: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(52.dp))
        Box(
            Modifier.weight(1f).height(24.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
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

/** 宽/高数字输入: 仅数字且不超过 EXTRA_MAX_DIM(2048). */
@Composable
private fun AssembleNumField(label: String, value: String, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = Ep.Sub, fontSize = 8.sp, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier.fillMaxWidth().height(24.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = { raw -> onChange(assembleFilterDim(raw)) },
                singleLine = true,
                textStyle = TextStyle(color = Ep.Text, fontSize = 10.sp),
                cursorBrush = SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 尺寸输入过滤: 只保留数字并夹在 1..EXTRA_MAX_DIM; 空串保持为空(提交时回退默认值). */
private fun assembleFilterDim(raw: String): String {
    val digits = raw.filter { it.isDigit() }
    if (digits.isEmpty()) return ""
    val v = digits.toIntOrNull() ?: MapHub.EXTRA_MAX_DIM
    return v.coerceIn(1, MapHub.EXTRA_MAX_DIM).toString()
}

/** 对话框按钮: 主按钮 HighlightSel 黑字; 危险按钮 Danger 底/边 + DangerSoft 字; 普通 Panel2. */
@Composable
private fun AssembleDialogBtn(
    label: String,
    primary: Boolean,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bgTint = when {
        danger -> Ep.Danger.copy(alpha = if (enabled) 0.16f else 0.06f)
        primary -> if (enabled) Ep.HighlightSel else Ep.HighlightSel.copy(alpha = 0.4f)
        else -> Ep.Panel2
    }
    val borderTint = when {
        danger -> if (enabled) Ep.Danger else Ep.Danger.copy(alpha = 0.35f)
        primary -> if (enabled) Ep.HighlightSel else Ep.HighlightSel.copy(alpha = 0.4f)
        else -> Ep.Line
    }
    val textTint = when {
        danger -> if (enabled) Ep.DangerSoft else Ep.DangerSoft.copy(alpha = 0.35f)
        primary -> if (enabled) Color.Black else Color.Black.copy(alpha = 0.45f)
        else -> if (enabled) Ep.Text else Ep.Sub.copy(alpha = 0.45f)
    }
    Box(
        Modifier.height(26.dp)
            .background(bgTint, RoundedCornerShape(4.dp))
            .border(1.dp, borderTint, RoundedCornerShape(4.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = textTint,
            fontSize = 9.5.sp,
            fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1, softWrap = false
        )
    }
}
