package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 组装块视图「额外地块集」面板(替代图层面板):
 *  - 先创建组装地块集(自定义名称 + 宽/高格数, 1–2048 格), 每个地块集是独立层、独立尺寸、独立数据文件
 *  - 点条目: 切换当前组装块到该组装地块集(对应尺寸, 独立存档)
 *  - 长按条目: 编辑名称/尺寸/删除
 *  - 长按右下按钮上下滑可快速切换(和图层切换一致); 勾选框可切换/取消当前使用
 */
@Composable
fun MapExtraTilesetsPanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val items = MapHub.extraTilesets
    val displayId = MapHub.displayExtraTilesetId()
    var creating by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<Int?>(null) }
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    LaunchedEffect(displayId, items.size) {
        val idx = items.indexOfFirst { it.id == displayId }
        if (idx >= 0) {
            withFrameNanos { }
            val rowPx = with(density) { 45.dp.roundToPx() }
            try {
                scrollState.animateScrollTo((idx * rowPx).coerceIn(0, scrollState.maxValue))
            } catch (_: Throwable) { }
        }
    }
    val panelH = (82.dp + 45.dp * maxOf(items.size, 1)).coerceIn(138.dp, 470.dp)

    Column(
        modifier.width(252.dp).height(panelH)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .padding(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(i18n("额外地块集", "Extra tilesets", "Tileset tambahan"),
                color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(
                i18n("+ 新建", "+ New", "+ Baru"),
                color = Ep.Text,
                fontSize = 9.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .epClickable(interactionSource = null, indication = null) {
                        creating = true
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
            EpIcon(36, Ep.DangerSoft, modifier = Modifier
                .epClickable(interactionSource = null, indication = null) { onClose() }
                .padding(horizontal = 5.dp), size = 12.dp)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            if (MapHub.assembleLayerMode)
                i18n("层模式：每个地图图层绑定一个组装地块集；点条目切换当前集，长按条目编辑；右下角图层按钮可切层",
                    "Layer mode: each map layer binds one assembled tileset; tap to switch current set, long-press to edit; bottom-right layer button switches layers",
                    "Mode lapisan: tiap lapisan peta terikat satu tileset rakitan; ketuk untuk beralih set, tekan lama untuk edit; tombol lapisan kanan bawah untuk ganti lapisan")
            else
                i18n("点条目切换当前组装块到对应尺寸的组装地块集（每层独立存档）；长按条目编辑；长按右下按钮上下滑快速切换",
                    "Tap to switch current assembly to that sized tileset (each layer has its own data); long-press to edit; hold bottom-right button to slide-switch",
                    "Ketuk untuk beralih ke tileset rakitan berukuran itu (tiap lapisan data sendiri); tekan lama untuk edit; tahan tombol kanan bawah untuk geser"),
            color = Ep.Sub, fontSize = 7.5.sp, lineHeight = 10.5.sp
        )
        Spacer(Modifier.height(5.dp))

        if (items.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    i18n("还没有额外地块集：点「+ 新建」创建组装地块集",
                        "No extra tilesets yet: tap “+ New” to create an assembled tileset",
                        "Belum ada tileset tambahan: ketuk “+ Baru” untuk membuat tileset rakitan"),
                    color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp
                )
            }
        } else {
            Column(
                Modifier.weight(1f).verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                for (o in items) {
                    val selected = displayId == o.id
                    Row(
                        Modifier.fillMaxWidth().height(42.dp)
                            .background(
                                if (selected) Ep.HighlightSel else Ep.Panel2,
                                RoundedCornerShape(3.dp)
                            )
                            .border(1.dp, if (selected) Ep.HighlightSel else Ep.Line,
                                RoundedCornerShape(3.dp))
                            .pointerInput(o.id) {
                                detectTapGestures(
                                    onTap = { MapHub.selectExtraTileset(o.id) },
                                    onLongPress = { editingId = o.id }
                                )
                            }
                            .padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(30.dp)
                                .epClickable(interactionSource = null, indication = null) {
                                    if (selected && MapHub.extraQuickSelId == MapHub.EXTRA_QUICK_NONE) {
                                        MapHub.selectExtraTileset(-1)
                                    } else {
                                        MapHub.selectExtraTileset(o.id)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier.size(15.dp)
                                    .background(if (selected) Ep.HighlightSel else Ep.Panel, RoundedCornerShape(3.dp))
                                    .border(1.dp, if (selected) Color.Black else Ep.Line, RoundedCornerShape(3.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) Text("✓", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Row(
                            Modifier.weight(1f).fillMaxHeight().padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ExtraTilesetSwatch(30.dp, selected)
                            Spacer(Modifier.width(6.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    o.name.ifBlank { i18n("未命名", "Unnamed", "Tanpa nama") },
                                    color = if (selected) Color.Black else Ep.Text,
                                    fontSize = 10.sp, fontWeight = FontWeight.Medium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                val layerName = if (o.layerIndex >= 0) {
                                    MapHub.layerMeta.getOrNull(o.layerIndex)?.name?.ifBlank { null }
                                        ?: i18n("图层${o.layerIndex + 1}")
                                } else i18n("未分类", "Unclassified", "Tidak terklasifikasi")
                                val prio = MapHub.isLayerTilingPriority(o.layerIndex)
                                val base = "${o.cols}×${o.rows} · $layerName" +
                                    (if (prio) i18n(" · 平铺化优先", " · tiling first", " · penataan dulu") else "")
                                Text(
                                    if (selected) i18n("$base · 当前", "$base · active", "$base · aktif")
                                    else base,
                                    color = if (selected) Color.Black.copy(alpha = 0.7f) else Ep.Sub,
                                    fontSize = 7.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating) {
        val nextId = (MapHub.extraTilesets.maxOfOrNull { it.id } ?: 0) + 1
        var name by remember { mutableStateOf(i18n("组装地块集$nextId", "Assembled tileset $nextId", "Tileset rakitan $nextId")) }
        var cols by remember { mutableStateOf("5") }
        var rows by remember { mutableStateOf("5") }
        Dialog(onDismissRequest = { creating = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
                Column(
                    Modifier.align(Alignment.Center).width(300.dp)
                        .epMenuBackground(RoundedCornerShape(6.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(i18n("新建组装地块集", "New assembled tileset", "Tileset rakitan baru"),
                            color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        EpIcon(36, Ep.DangerSoft, modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) { creating = false }
                            .padding(horizontal = 6.dp), size = 15.5.dp)
                    }
                    Spacer(Modifier.height(8.dp))
                    ExtraTextField(i18n("名称", "Name", "Nama"), name) { name = it.take(24) }
                    Spacer(Modifier.height(5.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.weight(1f)) {
                            ExtraNumField(i18n("宽（格）", "Width", "Lebar"), cols) { cols = it }
                        }
                        Box(Modifier.weight(1f)) {
                            ExtraNumField(i18n("高（格）", "Height", "Tinggi"), rows) { rows = it }
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        i18n("每个组装地块集可有不同尺寸（1–2048 格）；创建后点条目即可切换当前组装块。",
                            "Each assembled tileset can have its own size (1–2048 tiles); tap it to switch the current assembly.",
                            "Setiap tileset rakitan dapat memiliki ukuran berbeda (1–2048 ubin); ketuk untuk beralih."),
                        color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        ExtraDialogBtn(i18n("取消", "Cancel", "Batal"), false) { creating = false }
                        Spacer(Modifier.width(5.dp))
                        ExtraDialogBtn(i18n("创建", "Create", "Buat"), true) {
                            val c = cols.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: 5
                            val r = rows.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: 5
                            MapHub.createExtraTileset(c, r, name)
                            creating = false
                        }
                    }
                }
            }
        }
    }

    val editObj = editingId?.let { id -> MapHub.extraTilesets.firstOrNull { it.id == id } }
    if (editObj != null) {
        var name by remember(editObj.id) { mutableStateOf(editObj.name) }
        var cols by remember(editObj.id) { mutableStateOf(editObj.cols.toString()) }
        var rows by remember(editObj.id) { mutableStateOf(editObj.rows.toString()) }
        var layerIdx by remember(editObj.id) { mutableStateOf(editObj.layerIndex) }
        Dialog(onDismissRequest = { editingId = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
                Column(
                    Modifier.align(Alignment.Center).width(300.dp)
                        .epMenuBackground(RoundedCornerShape(6.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(i18n("编辑组装地块集", "Edit assembled tileset", "Edit tileset rakitan"),
                            color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        EpIcon(36, Ep.DangerSoft, modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) { editingId = null }
                            .padding(horizontal = 6.dp), size = 15.5.dp)
                    }
                    Spacer(Modifier.height(8.dp))
                    ExtraTextField(i18n("名称", "Name", "Nama"), name) { name = it.take(24) }
                    Spacer(Modifier.height(5.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.weight(1f)) {
                            ExtraNumField(i18n("宽（格）", "Width", "Lebar"), cols) { cols = it }
                        }
                        Box(Modifier.weight(1f)) {
                            ExtraNumField(i18n("高（格）", "Height", "Tinggi"), rows) { rows = it }
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(i18n("使用层", "Used on layer", "Digunakan pada lapisan"),
                        color = Ep.Sub, fontSize = 8.5.sp)
                    Spacer(Modifier.height(2.dp))
                    val layerMeta = MapHub.layerMeta
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 132.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        val choices = listOf(-1) + layerMeta.indices.toList()
                        for (ci in choices) {
                            val nm = if (ci < 0) i18n("未分类", "Unclassified", "Tidak terklasifikasi")
                                else layerMeta.getOrNull(ci)?.name?.ifBlank { null } ?: i18n("图层${ci + 1}")
                            val tilingFirst = MapHub.isLayerTilingPriority(ci)
                            val label = if (tilingFirst)
                                i18n("$nm · 平铺化优先", "$nm · tiling first", "$nm · penataan dulu")
                            else nm
                            val on = layerIdx == ci
                            Row(
                                Modifier.fillMaxWidth().height(25.dp)
                                    .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
                                    .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
                                    .epClickable(interactionSource = null, indication = null) { layerIdx = ci }
                                    .padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    label, color = if (on) Color.Black else Ep.Text,
                                    fontSize = 8.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (on) Text("✓", color = Color.Black, fontSize = 9.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        i18n("与平铺对象同层时，平铺化优先。",
                            "If a tiling object uses the same layer, tiling takes priority.",
                            "Jika objek penataan memakai lapisan yang sama, penataan diprioritaskan."),
                        color = Ep.Sub, fontSize = 7.5.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        i18n("修改尺寸按左上角保留已有地块；每个组装块层独立存档。",
                            "Resizing keeps existing tiles anchored at top-left; each assembly layer stores its own data.",
                            "Ubah ukuran mempertahankan ubin dari kiri atas; tiap lapisan rakitan punya data sendiri."),
                        color = Ep.Sub, fontSize = 8.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        ExtraDialogBtn(i18n("删除", "Delete", "Hapus"), false, danger = true) {
                            MapHub.deleteExtraTileset(editObj.id)
                            editingId = null
                        }
                        Spacer(Modifier.weight(1f))
                        ExtraDialogBtn(i18n("取消", "Cancel", "Batal"), false) { editingId = null }
                        Spacer(Modifier.width(5.dp))
                        ExtraDialogBtn(i18n("保存", "Save", "Simpan"), true) {
                            val c = cols.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: editObj.cols
                            val r = rows.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: editObj.rows
                            MapHub.updateExtraTileset(editObj.id, name, c, r, layerIdx)
                            editingId = null
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtraTilesetSwatch(size: Dp, selected: Boolean) {
    val tint = if (selected) Color.Black else Ep.Sub
    Box(
        Modifier.size(size)
            .background(if (selected) Ep.HighlightSel.copy(alpha = 0.55f) else Ep.Panel, RoundedCornerShape(3.dp))
            .border(1.dp, if (selected) Color.Black.copy(alpha = 0.5f) else Ep.Line, RoundedCornerShape(3.dp)),
        contentAlignment = Alignment.Center
    ) {
        EpIcon(9, tint, size = size * 0.55f)
    }
}

@Composable
private fun ExtraTextField(label: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(52.dp))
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
private fun ExtraNumField(label: String, value: String, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier.fillMaxWidth().height(24.dp)
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(4)) },
                singleLine = true,
                textStyle = TextStyle(color = Ep.Text, fontSize = 10.sp),
                cursorBrush = SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ExtraDialogBtn(label: String, primary: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.height(26.dp)
            .background(
                when {
                    danger -> Ep.Danger.copy(alpha = 0.16f)
                    primary -> Ep.HighlightSel
                    else -> Ep.Panel2
                },
                RoundedCornerShape(3.dp)
            )
            .border(1.dp, when {
                danger -> Ep.Danger
                primary -> Ep.HighlightSel
                else -> Ep.Line
            }, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                danger -> Ep.DangerSoft
                primary -> Color.Black
                else -> Ep.Text
            },
            fontSize = 9.5.sp,
            fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal
        )
    }
}
