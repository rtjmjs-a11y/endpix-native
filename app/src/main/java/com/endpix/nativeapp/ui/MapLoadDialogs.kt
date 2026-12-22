package com.endpix.nativeapp.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** “加载文件”入口: 文件(图像/PSD/ASE/项目/缓存/回放/ZIP) 或 文件夹(自动识别项目/地图/图像/图层). */
@Composable
fun LoadFileDialog() {
    if (!MapHub.showLoadFile) return
    Dialog(
        onDismissRequest = { MapHub.showLoadFile = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(340.dp).heightIn(max = 560.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("加载文件"), color = Ep.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    EpIcon(36, Ep.DangerSoft, modifier = Modifier.epClickable(interactionSource = null, indication = null) {
                            MapHub.showLoadFile = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp), size = 16.dp)
                }
                Text(i18n("图像 / PSD / ASE / 项目 / 缓存 / 回放 / APK / ZIP"),
                    color = Ep.Sub, fontSize = 8.5.sp)
                Spacer(Modifier.height(8.dp))
                LoadRow(i18n("选择文件"), i18n("图像、PSD/ASE、项目快照、缓存、回放、APK / ZIP")) {
                    MapHub.showLoadFile = false
                    MapHub.onLoadFilePick?.invoke()
                }
                Spacer(Modifier.height(4.dp))
                LoadRow(i18n("加载文件夹"), i18n("自动识别项目 / 地图 / 图像 / 图层")) {
                    MapHub.showLoadFile = false
                    MapHub.onLoadFilePickFolder?.invoke()
                }

                val recent = MapHub.recentLoads
                if (recent.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().height(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(i18n("最近加载"), color = Ep.Text, fontSize = 10.sp,
                            fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        Text(i18n("清空"), color = Ep.Sub, fontSize = 8.sp,
                            modifier = Modifier
                                .epClickable(interactionSource = null, indication = null) {
                                    MapHub.clearRecentLoads()
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    // 最多显示 5 整行(5*38+4*3=202dp), 超出固定高度内部滚动;
                    // 少于 5 行时按实际行数收缩, 不留空白.
                    val recentListH = (recent.size.coerceAtMost(5) * 41 - 3)
                        .coerceAtLeast(38).dp
                    LazyColumn(
                        Modifier.fillMaxWidth().height(recentListH),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        items(recent, key = { it.uri }) { item ->
                            RecentLoadRow(item)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                } else {
                    Spacer(Modifier.height(10.dp))
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        Modifier.width(90.dp).height(30.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                MapHub.showLoadFile = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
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
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(title, color = Ep.Text, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(sub, color = Ep.Sub, fontSize = 8.sp, maxLines = 1)
    }
}

@Composable
private fun RecentLoadRow(item: RecentLoad) {
    Row(
        Modifier.fillMaxWidth().height(38.dp)
            .background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) {
                MapHub.showLoadFile = false
                MapHub.onRecentLoad?.invoke(item)
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EpIcon(if (item.folder) 31 else 41, Ep.Sub, size = 17.dp)
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.name, color = Ep.Text, fontSize = 10.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                (if (item.folder) i18n("文件夹") else i18n("文件")) + " · " + recentUriTail(item.uri),
                color = Ep.Sub, fontSize = 8.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            if (item.pinned) i18n("已置顶", "Pinned", "Disematkan", "Закреплено")
            else i18n("置顶", "Pin", "Sematkan", "Приколоть"),
            color = if (item.pinned) Ep.Accent else Ep.Sub, fontSize = 8.sp, maxLines = 1,
            modifier = Modifier
                .epClickable(interactionSource = null, indication = null) {
                    MapHub.togglePinRecentLoad(item.uri)
                }
                .padding(horizontal = 4.dp, vertical = 4.dp)
        )
        EpIcon(
            36, Ep.Sub, size = 12.dp,
            modifier = Modifier
                .epClickable(interactionSource = null, indication = null) {
                    MapHub.removeRecentLoad(item.uri)
                }
                .padding(start = 2.dp, end = 2.dp, top = 6.dp, bottom = 6.dp)
        )
    }
}

/** 最近路径只显示 uri 最后一段(解码后), 避免整条 content:// 撑破两行布局. */
private fun recentUriTail(uri: String): String {
    val seg = try { Uri.parse(uri).lastPathSegment } catch (_: Throwable) { null }
    val raw = seg?.takeIf { it.isNotBlank() }
        ?: uri.substringAfterLast('/').ifBlank { uri }
    return try { Uri.decode(raw) } catch (_: Throwable) { raw }
}

/** 地图/项目加载前的属性确认(名称/尺寸/地块/图层/图集/来源). */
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
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("确认加载项目"), color = Ep.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    EpIcon(36, Ep.DangerSoft, modifier = Modifier.epClickable(interactionSource = null, indication = null) {
                            MapHub.showImportInfo = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp), size = 16.dp)
                }
                Spacer(Modifier.height(6.dp))
                InfoLine(i18n("名称"), info.name)
                InfoLine(i18n("来源"), info.source.ifBlank { "—" })
                InfoLine(i18n("地图尺寸"),
                    i18n("${info.wTiles}×${info.hTiles} 格 · ${info.wTiles * info.tileW}×${info.hTiles * info.tileH}px",
                        "${info.wTiles}×${info.hTiles} tiles · ${info.wTiles * info.tileW}×${info.hTiles * info.tileH}px",
                        "${info.wTiles}×${info.hTiles} ubin · ${info.wTiles * info.tileW}×${info.hTiles * info.tileH}px", "${info.wTiles}×${info.hTiles} плитки · ${info.wTiles * info.tileW}×${info.hTiles * info.tileH}px"))
                InfoLine(i18n("地块"), "${info.tileW}×${info.tileH}px")
                InfoLine(i18n("图层"), i18n("${info.layers} 层", "${info.layers} layers", "${info.layers} lapisan", "${info.layers} слоев"))
                if (info.atlasW > 0 && info.atlasH > 0)
                    InfoLine(i18n("图集"), "${info.atlasW}×${info.atlasH}px")
                if (info.extra.isNotBlank()) InfoLine(i18n("备注"), info.extra)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.weight(1f).height(32.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                MapHub.showImportInfo = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
                    Box(
                        Modifier.weight(1f).height(32.dp)
                            .background(Ep.Accent, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                MapHub.showImportInfo = false
                                val cb = MapHub.onConfirmImport
                                MapHub.onConfirmImport = null
                                cb?.invoke()
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("加载"), color = Ep.Bg, fontSize = 11.sp, fontWeight = FontWeight.Medium) }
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
