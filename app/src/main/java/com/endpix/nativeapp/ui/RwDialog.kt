package com.endpix.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Rusted Warfare APK 内地图列表(assets/maps/...). 只读取用户选择的游戏 APK,
 * 不内置任何游戏素材; 选择后按 TMX 解析成地图标签。
 */
@Composable
fun RwMapsDialog() {
    if (!MapHub.showRwMaps) return
    val list = RwImport.choices
    Dialog(
        onDismissRequest = { MapHub.showRwMaps = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(360.dp).heightIn(max = 640.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("导入游戏地图"), color = Ep.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    EpIcon(36, Ep.DangerSoft, modifier = Modifier.epClickable(interactionSource = null, indication = null) {
                            MapHub.showRwMaps = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp), size = 16.dp)
                }
                Text(i18n("Rusted Warfare · 共 ${list.size} 张（来自你选择的游戏 APK）",
                    "Rusted Warfare · ${list.size} maps (from the game APK you selected)",
                    "Rusted Warfare · ${list.size} peta (dari APK game yang kamu pilih)", "Rusted Warfare · ${list.size} карты (из выбранного вами APK игры)"),
                    color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                if (list.isEmpty()) {
                    Text(i18n("没有找到地图"), color = Ep.Sub, fontSize = 10.sp)
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 480.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        items(list) { e ->
                            val thumbImg = remember(e.path, e.thumb) { e.thumb?.asImageBitmap() }
                            Row(
                                Modifier.fillMaxWidth().height(54.dp)
                                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                    .epClickable(interactionSource = null, indication = null) {
                                        MapHub.showRwMaps = false
                                        RwImport.onPickMap?.invoke(e)
                                    }
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(40.dp).clip(RoundedCornerShape(3.dp))
                                        .background(Ep.Panel2)
                                        .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (thumbImg != null) {
                                        Image(
                                            thumbImg, contentDescription = null,
                                            modifier = Modifier.fillMaxSize().padding(2.dp),
                                            contentScale = ContentScale.Fit
                                        )
                                    } else {
                                        Text(i18n("无预览"), color = Ep.Sub, fontSize = 7.sp)
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(e.name, color = Ep.Text, fontSize = 9.5.sp, maxLines = 1)
                                    Text(
                                        "${e.category} · ${e.w}×${e.h} · ${e.tile}px",
                                        color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1
                                    )
                                }
                                Text(i18n("导入"), color = Ep.Accent, fontSize = 10.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        Modifier.width(90.dp).height(30.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                MapHub.showRwMaps = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
                }
            }
        }
    }
}

/** 文件夹里有多个 APK 时选一个(比如 Download 里有很多旧安装包). */
@Composable
fun RwApksDialog() {
    if (!MapHub.showRwApks) return
    val list = RwImport.apkChoices
    Dialog(
        onDismissRequest = { MapHub.showRwApks = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(360.dp).heightIn(max = 520.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("选择游戏 APK"), color = Ep.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    EpIcon(36, Ep.DangerSoft, modifier = Modifier.epClickable(interactionSource = null, indication = null) {
                            MapHub.showRwApks = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp), size = 16.dp)
                }
                Text(i18n("文件夹里有 ${list.size} 个 APK，选择 Rusted Warfare",
                    "Found ${list.size} APKs in the folder. Choose Rusted Warfare",
                    "Ditemukan ${list.size} APK di folder. Pilih Rusted Warfare", "В папке найдено ${list.size} APK-файлов. Выбирайте Rusted Warfare"), color = Ep.Sub, fontSize = 8.5.sp)
                Spacer(Modifier.height(6.dp))
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    items(list) { c ->
                        Row(
                            Modifier.fillMaxWidth().height(42.dp)
                                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                .epClickable(interactionSource = null, indication = null) {
                                    MapHub.showRwApks = false
                                    RwImport.onPickApk?.invoke(c)
                                }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(c.name, color = Ep.Text, fontSize = 9.5.sp, maxLines = 1)
                                Text("%.1f MB".format(c.size / 1048576.0), color = Ep.Sub, fontSize = 7.5.sp)
                            }
                            Text(i18n("选择"), color = Ep.Accent, fontSize = 10.sp)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        Modifier.width(90.dp).height(30.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                MapHub.showRwApks = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
                }
            }
        }
    }
}
