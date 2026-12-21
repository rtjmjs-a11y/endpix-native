package com.endpix.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 地图导出弹窗:
 *  - 选择导出项目(.emap / .tmx / _map.png)
 *  - 小地图预览(RW 风格 _map.png)与队伍基地标识开关
 *  - 输出说明 + 取消/导出按钮
 * 状态读写 [MapExportHub]; 扁平 Ep 风格: 全屏遮罩(0.55 黑) + 340dp 居中面板,
 * 点遮罩/返回不关闭, 只能点红色 ✕ 或底部按钮关闭.
 */
@Composable
fun MapExportDialog() {
    if (!MapExportHub.show) return

    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        val cfg = LocalConfiguration.current
        // 面板高度不超过屏幕安全高度(留出上下边距), 内容区在内部滚动
        val maxPanelH = (cfg.screenHeightDp * 0.92f).dp
        val scroll = rememberScrollState()

        // 打开/项目勾选/队伍标识变化时刷新小地图预览(不依赖 preview 本身, 避免无限刷新)
        LaunchedEffect(MapExportHub.show, MapExportHub.includeMinimap, MapExportHub.showTeamBases) {
            if (MapExportHub.show && MapExportHub.includeMinimap) {
                MapExportHub.refreshPreview?.invoke()
            }
        }

        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                // 吃点击: 点遮罩不关闭
                .clickable(interactionSource = null, indication = null) { },
        ) {
            Column(
                Modifier.align(Alignment.Center)
                    .width(340.dp)
                    .heightIn(max = maxPanelH)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    // 面板吃点击: 点空白处不关闭
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp),
            ) {
                // 标题行: 标题 + 红色 ✕ 关闭
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        i18n("导出", "Export", "Ekspor"),
                        color = Ep.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.weight(1f))
                    EpIcon(
                        36, Ep.DangerSoft,
                        modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) {
                                MapExportHub.close()
                            }
                            .padding(horizontal = 6.dp),
                        size = 16.dp,
                    )
                }
                Text(
                    i18n(
                        "调整导出项目 · 小地图预览",
                        "Choose export items · minimap preview",
                        "Pilih item ekspor · pratinjau peta mini",
                    ),
                    color = Ep.Sub,
                    fontSize = 8.5.sp,
                    lineHeight = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
                Spacer(Modifier.height(8.dp))

                // 内容区: 超出高度时在面板内滚动
                Column(
                    Modifier.fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scroll),
                ) {
                    // ---- 导出项目 ----
                    Text(
                        i18n("导出项目", "Export items", "Item ekspor"),
                        color = Ep.Text,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(5.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        ExportCheckRow(
                            title = i18n("地图项目 (.emap)", "Map project (.emap)", "Proyek peta (.emap)"),
                            subtitle = i18n(
                                "工程文件，可重新打开编辑",
                                "Project file, reopen to edit",
                                "Berkas proyek, dapat dibuka lagi untuk diedit",
                            ),
                            checked = MapExportHub.includeEmap,
                        ) {
                            MapExportHub.includeEmap = !MapExportHub.includeEmap
                        }
                        ExportCheckRow(
                            title = i18n("地图 TMX (.tmx)", "Map TMX (.tmx)", "Peta TMX (.tmx)"),
                            subtitle = i18n(
                                "自包含图集，可作模板/分享",
                                "Self-contained atlas, usable as template/share",
                                "Atlas mandiri, bisa jadi templat/bagikan",
                            ),
                            checked = MapExportHub.includeTmx,
                        ) {
                            MapExportHub.includeTmx = !MapExportHub.includeTmx
                        }
                        ExportCheckRow(
                            title = i18n("小地图 (_map.png)", "Minimap (_map.png)", "Peta mini (_map.png)"),
                            subtitle = i18n(
                                "参考 RW 预览图，含地形与队伍基地标识",
                                "RW-style preview with terrain and team base markers",
                                "Pratinjau ala RW dengan medan dan penanda basis tim",
                            ),
                            checked = MapExportHub.includeMinimap,
                        ) {
                            MapExportHub.includeMinimap = !MapExportHub.includeMinimap
                            MapExportHub.refreshPreview?.invoke()
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // 打包为压缩包开关(整行可点)
                    Row(
                        Modifier.fillMaxWidth()
                            .epClickable(interactionSource = null, indication = null) {
                                MapExportHub.packZip = !MapExportHub.packZip
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                            Text(
                                i18n("打包为压缩包", "Pack into archive", "Kemas ke arsip"),
                                color = Ep.Text,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                i18n(
                                    "将所选项目合并为一个压缩包；关闭后逐个单独保存",
                                    "Combine selected items into one archive; when off, save each file separately",
                                    "Gabungkan item terpilih menjadi satu arsip; jika dimatikan, simpan tiap file terpisah",
                                ),
                                color = Ep.Sub,
                                fontSize = 7.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        FlatSwitch(checked = MapExportHub.packZip)
                    }

                    Spacer(Modifier.height(8.dp))

                    if (MapExportHub.packZip) {
                        // 打包格式选择: ZIP / RWMod 两个并排方块按钮
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                i18n("打包格式", "Archive format", "Format arsip"),
                                color = Ep.Text,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.weight(1f))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ArchiveFormatChip(
                                    label = "ZIP",
                                    selected = !MapExportHub.packRwmod,
                                ) { MapExportHub.packRwmod = false }
                                ArchiveFormatChip(
                                    label = "RWMod",
                                    selected = MapExportHub.packRwmod,
                                ) { MapExportHub.packRwmod = true }
                            }
                        }
                    } else {
                        // 不打包时: 导出到游戏 maps 文件夹开关(整行可点)
                        Row(
                            Modifier.fillMaxWidth()
                                .epClickable(interactionSource = null, indication = null) {
                                    MapExportHub.toGameMaps = !MapExportHub.toGameMaps
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                                Text(
                                    i18n(
                                        "导出到游戏 maps 文件夹",
                                        "Export to game maps folder",
                                        "Ekspor ke folder maps game",
                                    ),
                                    color = Ep.Text,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    i18n(
                                        "直接写入 /sdcard/rustedWarfare/maps（需要所有文件访问权限）",
                                        "Write directly to /sdcard/rustedWarfare/maps (requires All files access)",
                                        "Tulis langsung ke /sdcard/rustedWarfare/maps (memerlukan akses Semua file)",
                                    ),
                                    color = Ep.Sub,
                                    fontSize = 7.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            FlatSwitch(checked = MapExportHub.toGameMaps)
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // ---- 额外导出预览 ----
                    val previewBmp = MapExportHub.preview
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            i18n("额外导出预览", "Extra export preview", "Pratinjau ekspor tambahan"),
                            color = Ep.Text,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.weight(1f))
                        if (previewBmp != null) {
                            Text(
                                "${previewBmp.width} × ${previewBmp.height}",
                                color = Ep.Sub,
                                fontSize = 8.sp,
                            )
                        }
                    }
                    Spacer(Modifier.height(5.dp))

                    // 预览框: 深色底 + 圆角4dp边框; 位图按原比例居中展示, 最近邻缩放保持像素感
                    val previewShape = RoundedCornerShape(4.dp)
                    Box(
                        Modifier.fillMaxWidth().height(200.dp)
                            .background(Ep.Panel2, previewShape)
                            .border(1.dp, Ep.Line, previewShape)
                            .padding(4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (MapExportHub.previewLoading || previewBmp == null) {
                            Text(
                                i18n("正在生成预览…", "Generating preview…", "Membuat pratinjau…"),
                                color = Ep.Sub,
                                fontSize = 9.sp,
                            )
                        } else {
                            // Compose 1.7.0 的 Image(bitmap) 无 filterQuality 参数,
                            // 用 BitmapPainter 传入 FilterQuality.None 保持清晰像素感.
                            val imageBitmap = remember(previewBmp) { previewBmp.asImageBitmap() }
                            Image(
                                painter = BitmapPainter(
                                    image = imageBitmap,
                                    filterQuality = FilterQuality.None,
                                ),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Spacer(Modifier.height(7.dp))

                    // 队伍基地标识开关(整行可点)
                    Row(
                        Modifier.fillMaxWidth()
                            .epClickable(interactionSource = null, indication = null) {
                                MapExportHub.showTeamBases = !MapExportHub.showTeamBases
                                MapExportHub.refreshPreview?.invoke()
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                            Text(
                                i18n("队伍基地标识", "Team base markers", "Penanda basis tim"),
                                color = Ep.Text,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                i18n(
                                    "RW _map.png 同款编号圆标",
                                    "Numbered circle markers like RW _map.png",
                                    "Penanda lingkaran bernomor seperti RW _map.png",
                                ),
                                color = Ep.Sub,
                                fontSize = 7.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        FlatSwitch(checked = MapExportHub.showTeamBases)
                    }

                    Spacer(Modifier.height(8.dp))

                    // ---- 输出说明 ----
                    val baseName = MapExportHub.mapName.ifBlank { "map" }
                    val count = MapExportHub.selectedCount
                    val file = when {
                        MapExportHub.includeEmap -> "$baseName.emap"
                        MapExportHub.includeTmx -> "$baseName.tmx"
                        else -> "${baseName}_map.png"
                    }
                    val infoText = when {
                        count <= 0 -> i18n(
                            "请至少选择一个导出项目",
                            "Select at least one item",
                            "Pilih setidaknya satu item",
                        )
                        MapExportHub.packZip && MapExportHub.packRwmod -> i18n(
                            "将导出 RWMod 模组包：${baseName}.rwmod（mod-info.txt + maps/）",
                            "Will export RWMod package: ${baseName}.rwmod (mod-info.txt + maps/)",
                            "Akan mengekspor paket RWMod: ${baseName}.rwmod (mod-info.txt + maps/)",
                        )
                        MapExportHub.packZip -> i18n(
                            "将打包为 ZIP 压缩包：${baseName}.zip（含所选项目）",
                            "Will pack into ZIP archive: ${baseName}.zip (selected items)",
                            "Akan dikemas ke arsip ZIP: ${baseName}.zip (item terpilih)",
                        )
                        MapExportHub.toGameMaps && count > 1 -> i18n(
                            "将分别导出 $count 个文件到游戏 maps 文件夹",
                            "Will export $count files to the game maps folder",
                            "$count file akan diekspor ke folder maps game",
                        )
                        MapExportHub.toGameMaps -> i18n(
                            "将导出到游戏 maps：$file",
                            "Will export to game maps: $file",
                            "Akan diekspor ke folder maps game: $file",
                        )
                        count > 1 -> i18n(
                            "将分别导出 $count 个文件（不打包）",
                            "Will export $count files separately (no ZIP)",
                            "$count file akan diekspor terpisah (tanpa ZIP)",
                        )
                        else -> i18n("将导出：$file", "Will export: $file", "Akan diekspor: $file")
                    }
                    Text(
                        infoText,
                        color = if (count <= 0) Ep.DangerSoft else Ep.Sub,
                        fontSize = 8.sp,
                        lineHeight = 11.sp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(10.dp))

                // ---- 底部按钮行: 取消 / 导出(主按钮) ----
                val canExport = MapExportHub.anySelected && !MapExportHub.busy
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ExportDialogBtn(
                        label = i18n("取消", "Cancel", "Batal"),
                        modifier = Modifier.weight(1f),
                        onClick = { MapExportHub.close() },
                    )
                    ExportDialogBtn(
                        label = i18n("导出", "Export", "Ekspor"),
                        primary = true,
                        enabled = canExport,
                        modifier = Modifier.weight(1f),
                        onClick = { MapExportHub.onExport?.invoke() },
                    )
                }
            }
        }
    }
}

/** 打包格式方块按钮: 26dp 高、4dp 圆角, 选中为 Accent 边框 + 淡 Accent 底. */
@Composable
private fun ArchiveFormatChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier.height(26.dp)
            .background(
                if (selected) Ep.Accent.copy(alpha = 0.18f) else Ep.Panel2,
                shape,
            )
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Ep.Text else Ep.Sub,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** 导出项目行卡片: 左侧标题+副说明, 右侧方形勾选框; 整行可点切换. */
@Composable
private fun ExportCheckRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Row(
        Modifier.fillMaxWidth().height(46.dp)
            .background(Ep.Panel2, shape)
            .border(1.dp, Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onToggle() }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                title,
                color = Ep.Text,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(1.dp))
            Text(
                subtitle,
                color = Ep.Sub,
                fontSize = 8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.width(8.dp))
        val boxShape = RoundedCornerShape(3.dp)
        Box(
            Modifier.size(18.dp)
                .background(if (checked) Ep.Accent else Color.Transparent, boxShape)
                .border(1.dp, if (checked) Ep.Accent else Ep.Line, boxShape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                EpIcon(40, Color.Black, size = 11.dp)
            }
        }
    }
}

/** 扁平开关: 36×20dp 轨道 + 14dp 圆点, 选中填充 Ep.Accent. */
@Composable
private fun FlatSwitch(checked: Boolean) {
    val trackShape = RoundedCornerShape(10.dp)
    Box(
        Modifier.width(36.dp).height(20.dp)
            .background(if (checked) Ep.Accent.copy(alpha = 0.28f) else Ep.Panel, trackShape)
            .border(1.dp, if (checked) Ep.Accent else Ep.Line, trackShape)
            .padding(2.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier.size(14.dp)
                .background(if (checked) Ep.Accent else Ep.Sub, RoundedCornerShape(7.dp)),
        )
    }
}

/** 底部按钮: 取消(次按钮) / 导出(主按钮); 不可用时 alpha 0.45 且不响应点击. */
@Composable
private fun ExportDialogBtn(
    label: String,
    primary: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier
            .height(34.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .background(if (primary) Ep.Accent else Ep.Panel2, shape)
            .border(1.dp, if (primary) Ep.Accent else Ep.Line, shape)
            .epClickable(
                interactionSource = null,
                indication = null,
                enabled = enabled,
            ) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (primary) Color.Black else Ep.Text,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}
