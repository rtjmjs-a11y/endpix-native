package com.endpix.nativeapp.ui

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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 地图导出面板(精简版): 紧凑单列, 一屏看完.
 *  文件名(自定义, 写 [MapExportHub.mapName]) / 内容多选(.emap/.tmx/_map.png) /
 *  打包方式(不打包/ZIP/RWMod, 不打包时附「导出到游戏 maps 文件夹」开关) /
 *  小地图标记(队伍基地/矿坑, 仅勾选 _map.png 时显示).
 * 状态全部读写 [MapExportHub]; 点遮罩/返回不关闭, 只能点红色 ✕ 或底部按钮.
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
        val maxPanelH = (LocalConfiguration.current.screenHeightDp * 0.92f).dp
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                // 吃点击: 点遮罩不关闭
                .clickable(interactionSource = null, indication = null) { },
        ) {
            Column(
                Modifier.align(Alignment.Center)
                    .width(320.dp)
                    .heightIn(max = maxPanelH)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    // 面板吃点击: 点空白处不关闭
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp),
            ) {
                // ---- 顶部: 标题 + 红色 ✕ ----
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        i18n("导出地图", "Export map", "Ekspor peta", "Экспорт карты"),
                        color = Ep.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.weight(1f))
                    EpIcon(
                        36, Ep.DangerSoft, size = 16.dp,
                        modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) {
                                MapExportHub.close()
                            }
                            .padding(horizontal = 6.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))

                // ---- 内容区: 超出高度时在面板内滚动 ----
                Column(
                    Modifier.fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 文件名: 自定义导出名(后缀由导出逻辑自动补)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ExportRowLabel(i18n("文件名", "Name", "Nama", "Имя"))
                        Box(
                            Modifier.weight(1f).height(30.dp)
                                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                .padding(horizontal = 7.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (MapExportHub.mapName.isEmpty()) {
                                Text(
                                    i18n("默认名称", "Default name", "Nama bawaan", "Имя по умолчанию"),
                                    color = Ep.Sub, fontSize = 9.sp, maxLines = 1,
                                )
                            }
                            BasicTextField(
                                value = MapExportHub.mapName,
                                onValueChange = { MapExportHub.mapName = it },
                                singleLine = true,
                                textStyle = TextStyle(color = Ep.Text, fontSize = 10.sp),
                                cursorBrush = SolidColor(Ep.Accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Text(
                        i18n(
                            "后缀自动补：.emap / .tmx / _map.png",
                            "Suffix added automatically: .emap / .tmx / _map.png",
                            "Akhiran otomatis: .emap / .tmx / _map.png",
                            "Суффикс добавляется автоматически: .emap / .tmx / _map.png",
                        ),
                        color = Ep.Sub,
                        fontSize = 7.5.sp,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 50.dp),
                    )

                    // 内容: 多选(打包 ZIP/RWMod 依赖勾选项目)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ExportRowLabel(i18n("内容", "Content", "Konten", "Состав"))
                        ExportChip(".emap", MapExportHub.includeEmap, Modifier.weight(1f)) {
                            MapExportHub.includeEmap = !MapExportHub.includeEmap
                        }
                        Spacer(Modifier.width(5.dp))
                        ExportChip(".tmx", MapExportHub.includeTmx, Modifier.weight(1f)) {
                            MapExportHub.includeTmx = !MapExportHub.includeTmx
                        }
                        Spacer(Modifier.width(5.dp))
                        ExportChip("_map.png", MapExportHub.includeMinimap, Modifier.weight(1f)) {
                            MapExportHub.includeMinimap = !MapExportHub.includeMinimap
                        }
                    }

                    // 打包方式: 三选一
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ExportRowLabel(i18n("打包", "Pack", "Kemas", "Упак."))
                        ExportChip(
                            i18n("不打包", "No pack", "Tanpa kemas", "Нет упаковки"),
                            !MapExportHub.packZip, Modifier.weight(1f),
                        ) { MapExportHub.packZip = false }
                        Spacer(Modifier.width(5.dp))
                        ExportChip("ZIP", MapExportHub.packZip && !MapExportHub.packRwmod, Modifier.weight(1f)) {
                            MapExportHub.packZip = true
                            MapExportHub.packRwmod = false
                        }
                        Spacer(Modifier.width(5.dp))
                        ExportChip("RWMod", MapExportHub.packZip && MapExportHub.packRwmod, Modifier.weight(1f)) {
                            MapExportHub.packZip = true
                            MapExportHub.packRwmod = true
                        }
                    }

                    // 小地图标记: 仅勾选 _map.png 时显示
                    if (MapExportHub.includeMinimap) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ExportRowLabel(i18n("标记", "Markers", "Penanda", "Метки"))
                            ExportChip(
                                i18n("队伍基地", "Team bases", "Basis tim", "Базы команд"),
                                MapExportHub.showTeamBases, Modifier.weight(1f),
                            ) { MapExportHub.showTeamBases = !MapExportHub.showTeamBases }
                            Spacer(Modifier.width(5.dp))
                            ExportChip(
                                i18n("矿坑", "Mines", "Tambang", "Шахты"),
                                MapExportHub.showMines, Modifier.weight(1f),
                            ) { MapExportHub.showMines = !MapExportHub.showMines }
                        }
                    }

                    // 不打包时: 直接写入游戏 maps 文件夹
                    if (!MapExportHub.packZip) {
                        Row(
                            Modifier.fillMaxWidth().height(28.dp)
                                .epClickable(interactionSource = null, indication = null) {
                                    MapExportHub.toGameMaps = !MapExportHub.toGameMaps
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                i18n(
                                    "导出到游戏 maps 文件夹",
                                    "Export to game maps folder",
                                    "Ekspor ke folder maps game",
                                    "Экспорт в папку игровых карт",
                                ),
                                color = Ep.Text,
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(6.dp))
                            FlatSwitch(MapExportHub.toGameMaps)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // ---- 底部按钮行: 取消 / 导出(主按钮) ----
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

/** 行首小标签: 44dp 宽 + 6dp 间距, 8.5sp Ep.Sub. */
@Composable
private fun ExportRowLabel(text: String) {
    Text(text, color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1, modifier = Modifier.width(44.dp))
    Spacer(Modifier.width(6.dp))
}

/** 紧凑勾选/单选块: 28dp 高、4dp 圆角, 选中为 Accent 边框 + 淡 Accent 底 + 勾. */
@Composable
private fun ExportChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier.height(28.dp)
            .background(if (selected) Ep.Accent.copy(alpha = 0.18f) else Ep.Panel2, shape)
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                EpIcon(40, Ep.Accent, size = 10.dp)
                Spacer(Modifier.width(3.dp))
            }
            Text(
                label,
                color = if (selected) Ep.Text else Ep.Sub,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 扁平开关: 32×18dp 轨道 + 12dp 圆点, 选中填充 Ep.Accent. */
@Composable
private fun FlatSwitch(checked: Boolean) {
    val trackShape = RoundedCornerShape(9.dp)
    Box(
        Modifier.width(32.dp).height(18.dp)
            .background(if (checked) Ep.Accent.copy(alpha = 0.28f) else Ep.Panel, trackShape)
            .border(1.dp, if (checked) Ep.Accent else Ep.Line, trackShape)
            .padding(2.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier.size(12.dp)
                .background(if (checked) Ep.Accent else Ep.Sub, RoundedCornerShape(6.dp)),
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
