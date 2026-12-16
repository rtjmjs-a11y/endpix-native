package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 拼装块视图「额外地块集」面板(替代图层面板):
 *  - 先创建组装地块集(自定义名称 + 宽/高格数, 每个地块集可有不同尺寸), 创建后才能使用
 *  - 勾选启用(单选) + 预览 + 名称 + 尺寸; 点行可编辑名称/尺寸/删除
 *  - 不要求先从地图图集选择来源地块; 按地图标签持久化
 */
@Composable
fun MapExtraTilesetsPanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val items = MapHub.extraTilesets
    var creating by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier.width(240.dp).heightIn(max = 470.dp)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .verticalScroll(rememberScrollState())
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
            EpIcon(36, Ep.Sub, modifier = Modifier
                .epClickable(interactionSource = null, indication = null) { onClose() }
                .padding(horizontal = 5.dp), size = 12.dp)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            i18n("先创建组装地块集并设定自己的尺寸；勾选启用当前额外地块集",
                "Create an assembled tileset with its own size first; check to enable the active extra tileset",
                "Buat tileset rakitan dengan ukurannya sendiri dulu; centang untuk mengaktifkan"),
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
        )
        Spacer(Modifier.height(6.dp))

        if (items.isEmpty()) {
            Text(
                i18n("还没有额外地块集：点「+ 新建」创建组装地块集",
                    "No extra tilesets yet: tap “+ New” to create an assembled tileset",
                    "Belum ada tileset tambahan: ketuk “+ Baru” untuk membuat tileset rakitan"),
                color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp,
                modifier = Modifier.padding(vertical = 6.dp)
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (o in items) {
                    val enabled = MapHub.enabledExtraTilesetId == o.id
                    Row(
                        Modifier.fillMaxWidth().height(42.dp)
                            .background(
                                if (enabled) Ep.HighlightSel else Ep.Panel2,
                                RoundedCornerShape(3.dp)
                            )
                            .border(1.dp, if (enabled) Ep.HighlightSel else Ep.Line,
                                RoundedCornerShape(3.dp))
                            .padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(30.dp)
                                .epClickable(interactionSource = null, indication = null) {
                                    MapHub.toggleExtraTilesetEnabled(o.id)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier.size(15.dp)
                                    .background(if (enabled) Ep.HighlightSel else Ep.Panel, RoundedCornerShape(3.dp))
                                    .border(1.dp, if (enabled) Color.Black else Ep.Line, RoundedCornerShape(3.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (enabled) Text("✓", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Row(
                            Modifier.weight(1f).fillMaxHeight()
                                .epClickable(interactionSource = null, indication = null) { editingId = o.id }
                                .padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ExtraTilesetSwatch(o, 30.dp)
                            Spacer(Modifier.width(6.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    o.name.ifBlank { i18n("未命名", "Unnamed", "Tanpa nama") },
                                    color = if (enabled) Color.Black else Ep.Text,
                                    fontSize = 10.sp, fontWeight = FontWeight.Medium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${o.cols}×${o.rows}",
                                    color = if (enabled) Color.Black.copy(alpha = 0.7f) else Ep.Sub,
                                    fontSize = 7.5.sp, maxLines = 1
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
                        EpIcon(36, Ep.Sub, modifier = Modifier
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
                        i18n("每个组装地块集可有不同尺寸（1–64 格）；创建后再放置地块。",
                            "Each assembled tileset can have its own size (1–64 tiles); place tiles after creating.",
                            "Setiap tileset rakitan dapat memiliki ukuran berbeda (1–64 ubin); isi setelah dibuat."),
                        color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        ExtraDialogBtn(i18n("取消", "Cancel", "Batal"), false) { creating = false }
                        Spacer(Modifier.width(5.dp))
                        ExtraDialogBtn(i18n("创建", "Create", "Buat"), true) {
                            val c = cols.toIntOrNull()?.coerceIn(1, 64) ?: 5
                            val r = rows.toIntOrNull()?.coerceIn(1, 64) ?: 5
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
                        EpIcon(36, Ep.Sub, modifier = Modifier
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
                    Text(
                        i18n("修改尺寸按左上角保留已有地块。",
                            "Resizing keeps existing tiles anchored at top-left.",
                            "Ubah ukuran mempertahankan ubin dari kiri atas."),
                        color = Ep.Sub, fontSize = 8.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        ExtraDialogBtn(i18n("删除", "Delete", "Hapus"), false) {
                            MapHub.deleteExtraTileset(editObj.id)
                            editingId = null
                        }
                        Spacer(Modifier.weight(1f))
                        ExtraDialogBtn(i18n("取消", "Cancel", "Batal"), false) { editingId = null }
                        Spacer(Modifier.width(5.dp))
                        ExtraDialogBtn(i18n("保存", "Save", "Simpan"), true) {
                            val c = cols.toIntOrNull()?.coerceIn(1, 64) ?: editObj.cols
                            val r = rows.toIntOrNull()?.coerceIn(1, 64) ?: editObj.rows
                            MapHub.updateExtraTileset(editObj.id, name, c, r)
                            editingId = null
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtraTilesetSwatch(o: ExtraTileset, size: Dp) {
    val cid = o.centerId
    if (cid > 0) {
        TilingTileSwatch(cid, size)
    } else {
        Box(
            Modifier.size(size)
                .background(Ep.Panel, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)),
            contentAlignment = Alignment.Center
        ) {
            EpIcon(9, Ep.Sub, size = size * 0.55f)
        }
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
                onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(2)) },
                singleLine = true,
                textStyle = TextStyle(color = Ep.Text, fontSize = 10.sp),
                cursorBrush = SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ExtraDialogBtn(label: String, primary: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(26.dp)
            .background(if (primary) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (primary) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (primary) Color.Black else Ep.Text,
            fontSize = 9.5.sp,
            fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal
        )
    }
}
