package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 拼装块视图「额外地块集」面板(替代图层面板):
 *  - 显示用户创建的额外地块集: 勾选启用(单选) + 中间地块预览 + 名称
 *  - 「+ 新建」从当前地图地块集分块创建; 创建后才能使用/勾选
 *  - 点行可编辑名称/删除; 按地图标签持久化
 */
@Composable
fun MapExtraTilesetsPanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val items = MapHub.extraTilesets
    val blocks = remember(MapHub.tilesetBlocks) { MapHub.tilesetBlocks }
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
                color = if (blocks.isEmpty()) Ep.Sub.copy(alpha = 0.55f) else Ep.Text,
                fontSize = 9.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .epClickable(enabled = blocks.isNotEmpty(), interactionSource = null, indication = null) {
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
            i18n("一般需要先创建后才能使用；勾选启用当前额外地块集",
                "Create one before use; check to enable the active extra tileset",
                "Buat terlebih dahulu sebelum digunakan; centang untuk mengaktifkan"),
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
        )
        Spacer(Modifier.height(6.dp))

        if (items.isEmpty()) {
            Text(
                i18n("还没有额外地块集：点「+ 新建」创建",
                    "No extra tilesets yet: tap “+ New” to create one",
                    "Belum ada tileset tambahan: ketuk “+ Baru” untuk membuat"),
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
                            TilingTileSwatch(o.centerId, 30.dp)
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
                        Text(i18n("新建额外地块集", "New extra tileset", "Tileset tambahan baru"),
                            color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        EpIcon(36, Ep.Sub, modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) { creating = false }
                            .padding(horizontal = 6.dp), size = 15.5.dp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(i18n("选择来源地块集", "Choose source tileset", "Pilih tileset sumber"),
                        color = Ep.Sub, fontSize = 9.sp)
                    Spacer(Modifier.height(5.dp))
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        blocks.forEachIndexed { idx, b ->
                            val nm = b.name.ifBlank {
                                i18n("地块集${idx + 1}", "Tileset ${idx + 1}", "Tileset ${idx + 1}")
                            }
                            Row(
                                Modifier.fillMaxWidth().height(36.dp)
                                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                                    .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                                    .epClickable(interactionSource = null, indication = null) {
                                        MapHub.createExtraTileset(b)
                                        creating = false
                                    }
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(nm, color = Ep.Text, fontSize = 10.sp,
                                    modifier = Modifier.weight(1f), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text("${b.cols}×${b.rows}", color = Ep.Sub, fontSize = 8.sp,
                                    maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }

    val editObj = editingId?.let { id -> MapHub.extraTilesets.firstOrNull { it.id == id } }
    if (editObj != null) {
        var name by remember(editObj.id) { mutableStateOf(editObj.name) }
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
                        Text(i18n("编辑额外地块集", "Edit extra tileset", "Edit tileset tambahan"),
                            color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        EpIcon(36, Ep.Sub, modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) { editingId = null }
                            .padding(horizontal = 6.dp), size = 15.5.dp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(i18n("名称"), color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(40.dp))
                        Box(
                            Modifier.weight(1f).height(24.dp)
                                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            BasicTextField(
                                value = name,
                                onValueChange = { name = it.take(24) },
                                singleLine = true,
                                textStyle = TextStyle(color = Ep.Text, fontSize = 9.5.sp),
                                cursorBrush = SolidColor(Ep.Accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        i18n("来源：${editObj.blockName.ifBlank { "地图地块集" }} · ${editObj.cols}×${editObj.rows}",
                            "Source: ${editObj.blockName.ifBlank { "map tileset" }} · ${editObj.cols}×${editObj.rows}",
                            "Sumber: ${editObj.blockName.ifBlank { "tileset peta" }} · ${editObj.cols}×${editObj.rows}"),
                        color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.height(26.dp)
                                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                                .epClickable(interactionSource = null, indication = null) {
                                    MapHub.deleteExtraTileset(editObj.id)
                                    editingId = null
                                }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) { Text(i18n("删除"), color = Ep.Text, fontSize = 9.5.sp) }
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier.height(26.dp)
                                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                                .epClickable(interactionSource = null, indication = null) { editingId = null }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) { Text(i18n("取消"), color = Ep.Text, fontSize = 9.5.sp) }
                        Spacer(Modifier.width(5.dp))
                        Box(
                            Modifier.height(26.dp)
                                .background(Ep.HighlightSel, RoundedCornerShape(3.dp))
                                .border(1.dp, Ep.HighlightSel, RoundedCornerShape(3.dp))
                                .epClickable(interactionSource = null, indication = null) {
                                    MapHub.renameExtraTileset(editObj.id, name.trim())
                                    editingId = null
                                }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) { Text(i18n("保存"), color = Color.Black, fontSize = 9.5.sp, fontWeight = FontWeight.Medium) }
                    }
                }
            }
        }
    }
}
