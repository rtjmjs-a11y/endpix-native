package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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

/**
 * LDtk 项目解析后的关卡选择框: 选择要导入的地图(每关新建一个地图标签)。
 * 解析器只按公开 JSON 规范实现, 不复制 LDtk 代码/素材。
 */
@Composable
fun LdtkLevelsDialog() {
    if (!MapHub.showLdtkLevels) return
    val proj = LdtkImport.pending
    Dialog(
        onDismissRequest = { MapHub.showLdtkLevels = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(360.dp).heightIn(max = 620.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("导入 LDtk 关卡"), color = Ep.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    EpIcon(36, Ep.DangerSoft, modifier = Modifier.epClickable(interactionSource = null, indication = null) {
                            MapHub.showLdtkLevels = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp), size = 16.dp)
                }
                val choices = if (LdtkImport.choices.isNotEmpty()) LdtkImport.choices
                    else proj?.levels?.map { LdtkChoice(proj.fileName, it) } ?: emptyList()
                val projCount = choices.map { it.project }.distinct().size
                Text(
                    when {
                        projCount > 1 -> i18n("共 $projCount 个项目 · ${choices.size} 个关卡", "$projCount projects · ${choices.size} levels", "$projCount proyek · ${choices.size} level", "$projCount проекты · ${choices.size} уровни")
                        else -> choices.firstOrNull()?.project ?: (proj?.fileName ?: "")
                    },
                    color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1
                )
                Spacer(Modifier.height(6.dp))
                if (choices.isEmpty()) {
                    Text(i18n("没有可导入的关卡"), color = Ep.Sub, fontSize = 10.sp)
                } else {
                    Text(i18n("选择关卡（每关新建一个地图标签；文件夹里的地块集自动匹配）"),
                        color = Ep.Sub, fontSize = 8.5.sp)
                    Spacer(Modifier.height(5.dp))
                    Column(
                        Modifier.fillMaxWidth().weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        choices.forEach { ch ->
                            val lv = ch.level
                            val bad = lv.unsupported != null
                            Row(
                                Modifier.fillMaxWidth().height(46.dp)
                                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                    .epClickable(interactionSource = null, indication = null) {
                                        if (!bad) {
                                            LdtkImport.selected = lv
                                            MapHub.showLdtkLevels = false
                                            if (lv.image != null) LdtkImport.onStartImport?.invoke()
                                            else LdtkImport.onPickTileset?.invoke()
                                        }
                                    }
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        lv.identifier,
                                        color = if (bad) Ep.Sub else Ep.Text,
                                        fontSize = 10.sp, maxLines = 1
                                    )
                                    Text(
                                        if (bad) lv.unsupported!!
                                        else {
                                            val ts = lv.tileset
                                            val img = ts?.imageName?.takeIf { it.isNotBlank() }
                                                ?.let { " · $it" } ?: ""
                                            val pre = if (projCount > 1) "${ch.project} · " else ""
                                            i18n("${pre}${lv.wTiles}×${lv.hTiles} · ${lv.layers.size} 层 · 图集 ${ts?.identifier ?: "?"}$img",
                                                "${pre}${lv.wTiles}×${lv.hTiles} · ${lv.layers.size} layers · Tileset ${ts?.identifier ?: "?"}$img",
                                                "${pre}${lv.wTiles}×${lv.hTiles} · ${lv.layers.size} lapisan · Tileset ${ts?.identifier ?: "?"}$img", "${pre}${lv.wTiles}×${lv.hTiles} · ${lv.layers.size} слоев · Набор плиток ${ts?.identifier ?: "?"}$img")
                                        },
                                        color = if (bad) Color(0xFFE0A050) else Ep.Sub,
                                        fontSize = 8.sp, maxLines = 1
                                    )
                                }
                                Text(if (bad) i18n("跳过") else i18n("导入"), color = if (bad) Ep.Sub else Ep.Accent,
                                    fontSize = 10.sp)
                            }
                        }
                    }
                    val warns = proj?.warnings ?: emptyList()
                    if (warns.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(warns.joinToString(i18n("；", "; ", "; ", ";")).take(180),
                            color = Ep.Sub, fontSize = 7.5.sp, maxLines = 3)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        Modifier.width(90.dp).height(30.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                MapHub.showLdtkLevels = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
                }
            }
        }
    }
}
