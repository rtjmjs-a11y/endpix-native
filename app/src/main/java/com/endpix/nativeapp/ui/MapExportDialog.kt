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
 * 地图导出弹窗(重新规划版), 状态读写 [MapExportHub], 扁平 Ep 风格:
 *  A. 导出内容   — .emap / .tmx / _map.png 勾选
 *  B. 导出方式   — 不打包 / ZIP / RWMod 三选一 + 模式说明 + maps 文件夹开关
 *  C. 小地图预览与标记 — 预览框 + 队伍基地标记 / 矿坑标记开关
 *  D. 输出       — 导出摘要卡
 * 外壳: 全屏遮罩(0.55 黑) + 340dp 居中面板, 内部滚动, 底部固定按钮区,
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

        // 打开/小地图勾选/标记开关变化时刷新小地图预览(不依赖 preview 本身, 避免无限刷新)
        LaunchedEffect(
            MapExportHub.show,
            MapExportHub.includeMinimap,
            MapExportHub.showTeamBases,
            MapExportHub.showMines,
        ) {
            if (MapExportHub.show && MapExportHub.includeMinimap) {
                MapExportHub.refreshPreview?.invoke()
            }
        }

        val previewBmp = MapExportHub.preview
        val baseName = MapExportHub.mapName.ifBlank { "map" }
        val count = MapExportHub.selectedCount
        val includeMinimap = MapExportHub.includeMinimap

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
                // ---- 顶部 header: 标题 + 红色 ✕ 关闭 ----
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        i18n("导出", "Export", "Ekspor", "Экспорт"),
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
                        "配置导出内容 · 打包与标记",
                        "Configure export · packing & markers",
                        "Atur ekspor · pengemasan & penanda",
                        "Настройка экспорта · упаковка и маркеры",
                    ),
                    color = Ep.Sub,
                    fontSize = 8.5.sp,
                    lineHeight = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
                Spacer(Modifier.height(8.dp))

                // ---- 内容区: 超出高度时在面板内滚动 ----
                Column(
                    Modifier.fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scroll),
                ) {
                    // ================= A. 导出内容 =================
                    ExportSectionTitle(i18n("导出内容", "Export content", "Konten ekspor", "Экспортировать контент"))
                    Spacer(Modifier.height(5.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        ExportCheckRow(
                            title = i18n("地图项目 (.emap)", "Map project (.emap)", "Proyek peta (.emap)", "Проект карты (.emap)"),
                            subtitle = i18n(
                                "工程文件，可重新打开编辑",
                                "Project file, reopen to edit",
                                "Berkas proyek, dapat dibuka lagi untuk diedit",
                                "Файл проекта, снова открыть для редактирования",
                            ),
                            checked = MapExportHub.includeEmap,
                        ) {
                            MapExportHub.includeEmap = !MapExportHub.includeEmap
                        }
                        ExportCheckRow(
                            title = i18n("地图 TMX (.tmx)", "Map TMX (.tmx)", "Peta TMX (.tmx)", "Карта ТМХ (.tmx)"),
                            subtitle = i18n(
                                "自包含图集，可作模板/分享",
                                "Self-contained atlas, usable as template/share",
                                "Atlas mandiri, bisa jadi templat/bagikan",
                                "Автономный атлас, который можно использовать в качестве шаблона или поделиться",
                            ),
                            checked = MapExportHub.includeTmx,
                        ) {
                            MapExportHub.includeTmx = !MapExportHub.includeTmx
                        }
                        ExportCheckRow(
                            title = i18n("小地图 (_map.png)", "Minimap (_map.png)", "Peta mini (_map.png)", "Миникарта (_map.png)"),
                            subtitle = i18n(
                                "参考 RW 预览图，含地形与标记",
                                "RW-style preview with terrain and markers",
                                "Pratinjau ala RW dengan medan dan penanda",
                                "Предварительный просмотр в стиле RW с ландшафтом и маркерами",
                            ),
                            checked = MapExportHub.includeMinimap,
                        ) {
                            MapExportHub.includeMinimap = !MapExportHub.includeMinimap
                        }
                    }

                    ExportGroupDivider()

                    // ================= B. 导出方式 =================
                    ExportSectionTitle(i18n("导出方式", "Export method", "Metode ekspor", "Метод экспорта"))
                    Spacer(Modifier.height(5.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ExportModeChip(
                            label = i18n("不打包", "No pack", "Tanpa kemas", "Нет упаковки"),
                            selected = !MapExportHub.packZip,
                            modifier = Modifier.weight(1f),
                        ) { MapExportHub.packZip = false }
                        ExportModeChip(
                            label = "ZIP",
                            selected = MapExportHub.packZip && !MapExportHub.packRwmod,
                            modifier = Modifier.weight(1f),
                        ) {
                            MapExportHub.packZip = true
                            MapExportHub.packRwmod = false
                        }
                        ExportModeChip(
                            label = "RWMod",
                            selected = MapExportHub.packZip && MapExportHub.packRwmod,
                            modifier = Modifier.weight(1f),
                        ) {
                            MapExportHub.packZip = true
                            MapExportHub.packRwmod = true
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    // 当前导出方式说明(最多 2 行)
                    Text(
                        when {
                            !MapExportHub.packZip && !MapExportHub.toGameMaps -> i18n(
                                "逐个弹出系统保存框，分别保存所选文件",
                                "Each file opens its own system save dialog",
                                "Setiap file membuka dialog simpan sistemnya sendiri",
                                "Каждый файл открывает собственный диалог сохранения системы.",
                            )
                            !MapExportHub.packZip && MapExportHub.toGameMaps -> i18n(
                                "直接写入游戏 maps 文件夹，无需逐个保存弹窗",
                                "Write directly to the game maps folder, no per-file save dialogs",
                                "Tulis langsung ke folder maps game, tanpa dialog simpan per file",
                                "Запись непосредственно в папку игровых карт, никаких диалоговых окон сохранения для каждого файла.",
                            )
                            MapExportHub.packRwmod -> i18n(
                                "生成 RWMod 模组包：mod-info.txt + maps/",
                                "Build RWMod package: mod-info.txt + maps/",
                                "Buat paket RWMod: mod-info.txt + maps/",
                                "Соберите пакет RWMod: mod-info.txt + карты/",
                            )
                            else -> i18n(
                                "合并所选项目为一个 $baseName.zip 压缩包",
                                "Combine selected items into one $baseName.zip archive",
                                "Gabungkan item terpilih menjadi satu arsip $baseName.zip",
                                "Объедините выбранные элементы в один архив $baseName.zip",
                            )
                        },
                        color = Ep.Sub,
                        fontSize = 8.sp,
                        lineHeight = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    // 不打包时: 导出到游戏 maps 文件夹紧凑卡片行
                    if (!MapExportHub.packZip) {
                        Spacer(Modifier.height(6.dp))
                        ExportSwitchCardRow(
                            title = i18n(
                                "导出到游戏 maps 文件夹",
                                "Export to game maps folder",
                                "Ekspor ke folder maps game",
                                "Экспортировать в папку с игровыми картами",
                            ),
                            subtitle = i18n(
                                "直接写入 /sdcard/rustedWarfare/maps（需要所有文件访问权限）",
                                "Write directly to /sdcard/rustedWarfare/maps (requires All files access)",
                                "Tulis langsung ke /sdcard/rustedWarfare/maps (memerlukan akses Semua file)",
                                "Записывайте напрямую в /sdcard/rustedWarfare/maps (требуется доступ ко всем файлам)",
                            ),
                            checked = MapExportHub.toGameMaps,
                        ) {
                            MapExportHub.toGameMaps = !MapExportHub.toGameMaps
                        }
                    }

                    ExportGroupDivider()

                    // ================= C. 小地图预览与标记 =================
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ExportSectionTitle(
                            i18n("小地图预览", "Minimap preview", "Pratinjau peta mini", "Предварительный просмотр мини-карты"),
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            i18n("仅影响 _map.png", "Affects _map.png only", "Hanya memengaruhi _map.png", "Влияет только на _map.png."),
                            color = Ep.Sub,
                            fontSize = 7.5.sp,
                            maxLines = 1,
                        )
                        if (previewBmp != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "${previewBmp.width} × ${previewBmp.height}",
                                color = Ep.Sub,
                                fontSize = 8.sp,
                                maxLines = 1,
                            )
                        }
                    }
                    Spacer(Modifier.height(5.dp))

                    // 预览框: 160dp 高, 深色底 + 圆角4dp边框; 位图按原比例居中, 最近邻缩放保持像素感
                    val previewShape = RoundedCornerShape(4.dp)
                    Box(
                        Modifier.fillMaxWidth().height(160.dp)
                            .background(Ep.Panel2, previewShape)
                            .border(1.dp, Ep.Line, previewShape)
                            .padding(4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (previewBmp == null || MapExportHub.previewLoading) {
                            Text(
                                i18n("正在生成预览…", "Generating preview…", "Membuat pratinjau…", "Создание предварительного просмотра…"),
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
                                modifier = Modifier.fillMaxSize()
                                    .alpha(if (includeMinimap) 1f else 0.32f),
                            )
                            // 未勾选小地图导出: 预览整体变暗 + 居中提示
                            if (!includeMinimap) {
                                val pillShape = RoundedCornerShape(3.dp)
                                Box(
                                    Modifier
                                        .background(Ep.Bg.copy(alpha = 0.78f), pillShape)
                                        .border(1.dp, Ep.Line, pillShape)
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        i18n(
                                            "未勾选小地图导出",
                                            "Minimap export unchecked",
                                            "Ekspor peta mini tidak dicentang",
                                            "Экспорт мини-карты отключен.",
                                        ),
                                        color = Ep.Sub,
                                        fontSize = 8.5.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))

                    // 标记开关卡片: 两行 + 1dp 细分隔线
                    val markerCardShape = RoundedCornerShape(4.dp)
                    Column(
                        Modifier.fillMaxWidth()
                            .background(Ep.Panel2, markerCardShape)
                            .border(1.dp, Ep.Line, markerCardShape),
                    ) {
                        MarkerToggleRow(
                            title = i18n("队伍基地标记", "Team base markers", "Penanda basis tim", "Маркеры базы команды"),
                            subtitle = i18n(
                                "RW 同款队伍编号圆标（1–10）",
                                "Numbered team circle markers like RW (1–10)",
                                "Penanda lingkaran bernomor tim seperti RW (1–10)",
                                "Пронумерованные маркеры командных кругов, такие как RW (1–10).",
                            ),
                            checked = MapExportHub.showTeamBases,
                        ) {
                            MapExportHub.showTeamBases = !MapExportHub.showTeamBases
                        }
                        Box(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 8.dp)
                                .height(1.dp)
                                .background(Ep.Line),
                        )
                        MarkerToggleRow(
                            title = i18n("矿坑标记", "Mine pit markers", "Penanda lubang tambang", "Маркеры шахтных ям"),
                            subtitle = i18n(
                                "资源池/矿坑位置（矿镐图标）",
                                "Resource pool / mine pit locations (pickaxe icon)",
                                "Lokasi kolam sumber / lubang tambang (ikon beliung)",
                                "Местонахождение пула ресурсов/шахт (значок кирки)",
                            ),
                            checked = MapExportHub.showMines,
                        ) {
                            MapExportHub.showMines = !MapExportHub.showMines
                        }
                    }

                    ExportGroupDivider()

                    // ================= D. 输出 =================
                    ExportSectionTitle(i18n("输出", "Output", "Keluaran", "Выход"))
                    Spacer(Modifier.height(5.dp))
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
                            "Выберите хотя бы один элемент",
                        )
                        MapExportHub.packZip && MapExportHub.packRwmod -> i18n(
                            "将导出 RWMod 模组包：${baseName}.rwmod（mod-info.txt + maps/）",
                            "Will export RWMod package: ${baseName}.rwmod (mod-info.txt + maps/)",
                            "Akan mengekspor paket RWMod: ${baseName}.rwmod (mod-info.txt + maps/)",
                            "Экспортирует пакет RWMod: ${baseName}.rwmod (mod-info.txt + карты/)",
                        )
                        MapExportHub.packZip && !MapExportHub.packRwmod -> i18n(
                            "将打包为 ZIP 压缩包：${baseName}.zip（含所选项目）",
                            "Will pack into ZIP archive: ${baseName}.zip (selected items)",
                            "Akan dikemas ke arsip ZIP: ${baseName}.zip (item terpilih)",
                            "Упакую в ZIP архив: ${baseName}.zip (выбранные элементы)",
                        )
                        !MapExportHub.packZip && MapExportHub.toGameMaps && count > 1 -> i18n(
                            "将分别导出 $count 个文件到游戏 maps 文件夹",
                            "Will export $count files to the game maps folder",
                            "$count file akan diekspor ke folder maps game",
                            "Экспортирует файлы $count в папку игровых карт.",
                        )
                        !MapExportHub.packZip && MapExportHub.toGameMaps -> i18n(
                            "将导出到游戏 maps：$file",
                            "Will export to game maps: $file",
                            "Akan diekspor ke folder maps game: $file",
                            "Будет экспортироваться на игровые карты: $file",
                        )
                        !MapExportHub.packZip && !MapExportHub.toGameMaps && count > 1 -> i18n(
                            "将分别导出 $count 个文件（不打包）",
                            "Will export $count files separately (no ZIP)",
                            "$count file akan diekspor terpisah (tanpa ZIP)",
                            "Экспортирует файлы $count отдельно (без ZIP).",
                        )
                        else -> i18n("将导出：$file", "Will export: $file", "Akan diekspor: $file", "Экспортируем: $file")
                    }
                    val summaryShape = RoundedCornerShape(4.dp)
                    Box(
                        Modifier.fillMaxWidth()
                            .background(Ep.Panel2, summaryShape)
                            .border(1.dp, Ep.Line, summaryShape)
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                    ) {
                        Text(
                            infoText,
                            color = if (count <= 0) Ep.DangerSoft else Ep.Sub,
                            fontSize = 8.sp,
                            lineHeight = 11.sp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // ---- 底部固定按钮行: 取消 / 导出(主按钮) ----
                val canExport = MapExportHub.anySelected && !MapExportHub.busy
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ExportDialogBtn(
                        label = i18n("取消", "Cancel", "Batal", "Отмена"),
                        modifier = Modifier.weight(1f),
                        onClick = { MapExportHub.close() },
                    )
                    ExportDialogBtn(
                        label = i18n("导出", "Export", "Ekspor", "Экспорт"),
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

/** 分组小标题: 10sp Medium Ep.Text. */
@Composable
private fun ExportSectionTitle(text: String) {
    Text(
        text,
        color = Ep.Text,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
    )
}

/** 组间细分隔线: 上下各 8dp 留白 + 1dp Ep.Line(55%). */
@Composable
private fun ExportGroupDivider() {
    Box(
        Modifier.fillMaxWidth()
            .padding(vertical = 8.dp)
            .height(1.dp)
            .background(Ep.Line.copy(alpha = 0.55f)),
    )
}

/** 导出方式选择块: 30dp 高、4dp 圆角, 选中为 Accent 边框 + 淡 Accent 底. */
@Composable
private fun ExportModeChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier
            .height(30.dp)
            .background(
                if (selected) Ep.Accent.copy(alpha = 0.18f) else Ep.Panel2,
                shape,
            )
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Ep.Text else Ep.Sub,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
        Modifier.fillMaxWidth().height(44.dp)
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

/** 预览下方标记开关行: 左侧标题+副说明, 右侧 FlatSwitch; 整行可点. */
@Composable
private fun MarkerToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(44.dp)
            .epClickable(interactionSource = null, indication = null) { onToggle() }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                title,
                color = Ep.Text,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(1.dp))
            Text(
                subtitle,
                color = Ep.Sub,
                fontSize = 7.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.width(8.dp))
        FlatSwitch(checked = checked)
    }
}

/** 紧凑卡片开关行(不打包时的 maps 文件夹选项): Panel2 底 + 1dp 边框, 42dp 高, 整行可点. */
@Composable
private fun ExportSwitchCardRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Row(
        Modifier.fillMaxWidth().height(42.dp)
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
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(1.dp))
            Text(
                subtitle,
                color = Ep.Sub,
                fontSize = 7.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.width(8.dp))
        FlatSwitch(checked = checked)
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
