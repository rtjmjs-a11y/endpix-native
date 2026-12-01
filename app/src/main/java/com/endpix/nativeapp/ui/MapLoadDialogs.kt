package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** “加载文件”入口: 文件(图像/PSD/ASE/项目/缓存/回放/APK) 或 项目文件夹(LDtk/RW). */
@Composable
fun LoadFileDialog() {
    if (!MapHub.showLoadFile) return
    Dialog(
        onDismissRequest = { MapHub.showLoadFile = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(340.dp)
                    .background(Ep.Panel, RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("加载文件", color = Ep.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text("✕", color = Ep.Text, fontSize = 15.sp,
                        modifier = Modifier.clickable(interactionSource = null, indication = null) {
                            MapHub.showLoadFile = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Text("图像 / PSD / ASE / 项目 / 缓存 / 回放 / LDtk / 游戏地图",
                    color = Ep.Sub, fontSize = 8.5.sp)
                Spacer(Modifier.height(8.dp))
                LoadRow("选择文件", "图像、PSD/ASE、项目快照、缓存、回放、APK") {
                    MapHub.showLoadFile = false
                    MapHub.onLoadFilePick?.invoke()
                }
                Spacer(Modifier.height(4.dp))
                LoadRow("选择项目文件夹", "LDtk 项目文件夹 / Rusted Warfare 素材目录") {
                    MapHub.showLoadFile = false
                    MapHub.onLoadFilePickFolder?.invoke()
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        Modifier.width(90.dp).height(30.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .clickable(interactionSource = null, indication = null) {
                                MapHub.showLoadFile = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text("取消", color = Ep.Text, fontSize = 11.sp) }
                }
            }
        }
    }
}

@Composable
private fun LoadRow(title: String, sub: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().height(52.dp)
            .background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .clickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(title, color = Ep.Text, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(sub, color = Ep.Sub, fontSize = 8.sp, maxLines = 1)
    }
}

/** 地图/项目加载前的属性确认(名称/尺寸/瓦片/图层/图集/来源). */
@Composable
fun MapImportInfoDialog() {
    if (!MapHub.showImportInfo) return
    val info = MapHub.importInfo ?: return
    Dialog(
        onDismissRequest = { MapHub.showImportInfo = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(340.dp)
                    .background(Ep.Panel, RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("确认加载项目", color = Ep.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text("✕", color = Ep.Text, fontSize = 15.sp,
                        modifier = Modifier.clickable(interactionSource = null, indication = null) {
                            MapHub.showImportInfo = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Spacer(Modifier.height(6.dp))
                InfoLine("名称", info.name)
                InfoLine("来源", info.source.ifBlank { "—" })
                InfoLine("地图尺寸", "${info.wTiles}×${info.hTiles} 格 · " +
                    "${info.wTiles * info.tileW}×${info.hTiles * info.tileH}px")
                InfoLine("瓦片", "${info.tileW}×${info.tileH}px")
                InfoLine("图层", "${info.layers} 层")
                if (info.atlasW > 0 && info.atlasH > 0)
                    InfoLine("图集", "${info.atlasW}×${info.atlasH}px")
                if (info.extra.isNotBlank()) InfoLine("备注", info.extra)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.weight(1f).height(32.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .clickable(interactionSource = null, indication = null) {
                                MapHub.showImportInfo = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text("取消", color = Ep.Text, fontSize = 11.sp) }
                    Box(
                        Modifier.weight(1f).height(32.dp)
                            .background(Ep.Accent, RoundedCornerShape(4.dp))
                            .clickable(interactionSource = null, indication = null) {
                                MapHub.showImportInfo = false
                                val cb = MapHub.onConfirmImport
                                MapHub.onConfirmImport = null
                                cb?.invoke()
                            },
                        contentAlignment = Alignment.Center
                    ) { Text("加载", color = Ep.Bg, fontSize = 11.sp, fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(64.dp))
        Text(value, color = Ep.Text, fontSize = 9.5.sp, maxLines = 2)
    }
}
