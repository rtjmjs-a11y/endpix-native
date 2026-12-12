package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 地图专属「调整设置」对话框:
 * 左分类为「地图设置 / 软件声明 / 语言」, 右侧内容可滚动, 颜色统一走 HsvDialog.
 * 全屏 Dialog, 点遮罩/返回都不关闭, 只能点自己的 ✕ 或底部「关闭」.
 * 不提供任何预设色块.
 */
@Composable
fun MapAdjustDialog(onClose: () -> Unit) {
    var cat by remember { mutableIntStateOf(0) }
    // 0=无 1=地图背景 2=棋盘A 3=棋盘B 4=网格线 5=边界
    var colorTarget by remember { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    val versionName = remember(ctx) {
        try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "pn"
        } catch (_: Throwable) {
            "pn"
        }
    }
    val cats = listOf(i18n("地图设置"), i18n("软件声明"), i18n("语言", "Language", "Bahasa"))
    val catIcons = listOf(71, 44, 88)
    val catDescs = listOf(i18n("背景、棋盘格、网格线与边界"), i18n("版本、权限与免责声明"),
        i18n("中文 / English / Indonesia / 跟随设备", "Chinese / English / Indonesian / follow device", "Mandarin / English / Indonesia / ikuti perangkat"))

    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                // 吃点击: 点面板外不关闭
                .clickable(interactionSource = null, indication = null) { }
        ) {
            BoxWithConstraints(Modifier.align(Alignment.Center)) {
                // 与画布 AdjustSettingsDialog 同尺寸: 全宽减 12dp, 固定高 520dp
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                        .height(520.dp)
                        .background(Ep.Panel, RoundedCornerShape(6.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                ) {
                    // 头部: 分类标题 + 描述 + ✕
                    Row(
                        Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                cats[cat], color = Ep.Text, fontSize = 15.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1
                            )
                            Text(
                                catDescs[cat], color = Ep.Sub, fontSize = 9.sp,
                                maxLines = 1, softWrap = false
                            )
                        }
                        Box(
                            Modifier.size(30.dp)
                                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                                .clickable(interactionSource = null, indication = null) {
                                    onClose()
                                },
                            contentAlignment = Alignment.Center
                        ) { Text("✕", color = Ep.Sub, fontSize = 13.sp) }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))

                    Row(Modifier.weight(1f)) {
                        // 左侧 72dp 分类列: 地图设置/软件声明/语言(语言排最后)
                        Column(
                            Modifier.width(72.dp).fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            cats.indices.forEach { i ->
                                val on = i == cat
                                Column(
                                    Modifier.fillMaxWidth().height(56.dp)
                                        .background(
                                            if (on) Ep.HighlightSel else Ep.Panel2,
                                            RoundedCornerShape(4.dp)
                                        )
                                        .border(
                                            1.dp, if (on) Ep.Accent else Ep.Line,
                                            RoundedCornerShape(4.dp)
                                        )
                                        .clickable(
                                            interactionSource = null, indication = null
                                        ) {
                                            cat = i
                                            colorTarget = 0
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    EpIcon(
                                        catIcons[i], if (on) Color.Black else Color.White,
                                        size = 18.dp
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        cats[i], color = if (on) Color.Black else Ep.Text,
                                        fontSize = 9.sp, lineHeight = 10.sp, maxLines = 2,
                                        softWrap = true, textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(Ep.Line))

                        // 右侧内容可滚动
                        Column(
                            Modifier.weight(1f).fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            when (cat) {
                                0 -> MapAdjustMapSettings { colorTarget = it }
                                1 -> MapAdjustAbout(versionName)
                                else -> LanguageSettingsCategory(ctx)
                            }
                        }
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))
                    // 底部固定「关闭」
                    Row(
                        Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(i18n("颜色改动即时生效"), color = Ep.Sub, fontSize = 8.5.sp)
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier.width(112.dp).height(30.dp)
                                .background(Ep.Accent, RoundedCornerShape(4.dp))
                                .clickable(interactionSource = null, indication = null) {
                                    onClose()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                i18n("关闭", "Close", "Tutup"), color = Ep.Bg, fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // HSV 调色(与设置面板同一窗口, 盖在面板上方)
            if (colorTarget != 0) {
                val current = when (colorTarget) {
                    1 -> MapViewPrefs.bgColor
                    2 -> MapViewPrefs.chkA
                    3 -> MapViewPrefs.chkB
                    4 -> MapViewPrefs.gridColor
                    else -> MapViewPrefs.borderColor
                }
                HsvDialog(
                    current = current,
                    onColor = { c ->
                        val opaque = (c and 0xFFFFFF) or 0xFF000000.toInt()
                        when (colorTarget) {
                            1 -> MapViewPrefs.setBg(opaque)
                            2 -> MapViewPrefs.setChkA(opaque)
                            3 -> MapViewPrefs.setChkB(opaque)
                            4 -> MapViewPrefs.setGridColor(opaque)
                            else -> MapViewPrefs.applyBorderColor(opaque)
                        }
                    },
                    onClose = { colorTarget = 0 }
                )
            }
        }
    }
}

@Composable
private fun MapAdjustMapSettings(onPickColor: (Int) -> Unit) {
    val bg = MapViewPrefs.bgColor
    val chkA = MapViewPrefs.chkA
    val chkB = MapViewPrefs.chkB
    val gridCol = MapViewPrefs.gridColor
    val borderCol = MapViewPrefs.borderColor

    // 地图背景
    MapAdjustSection(i18n("地图背景"))
    MapColorControl(bg) { onPickColor(1) }
    MapAdjustDivider()

    // 棋盘格
    MapAdjustSection(i18n("棋盘格"))
    MapAdjustToggleRow(i18n("显示棋盘格"), MapViewPrefs.chkOn) {
        MapViewPrefs.setChkOn(!MapViewPrefs.chkOn)
    }
    MapCellSizeRow()
    MapLabeledColorRow(i18n("颜色 A"), chkA) { onPickColor(2) }
    MapLabeledColorRow(i18n("颜色 B"), chkB) { onPickColor(3) }
    MapAdjustDivider()

    // 网格线(= 地块边界)
    MapAdjustSection(i18n("网格线"))
    MapAdjustToggleRow(i18n("显示网格线"), MapViewPrefs.gridOn) {
        MapViewPrefs.setGridOn(!MapViewPrefs.gridOn)
    }
    MapLabeledColorRow(i18n("颜色"), gridCol) { onPickColor(4) }
    MapAdjustSliderRow(
        label = i18n("透明度"),
        value = MapViewPrefs.gridAlpha,
        valueText = "${(MapViewPrefs.gridAlpha * 100f).roundToInt()}%",
        valueRange = 0.05f..1f
    ) { MapViewPrefs.setGridAlpha(it) }
    MapAdjustSliderRow(
        label = i18n("线宽"),
        value = MapViewPrefs.gridLineW,
        valueText = String.format(Locale.US, "%.1fpx", MapViewPrefs.gridLineW),
        valueRange = 0.5f..4f
    ) { MapViewPrefs.setGridLineW(it) }
    MapAdjustDivider()

    // 边缘坐标标尺(单位=格); 只读取 RulerPrefs, 不改地图其它设置
    RulerSettingsRows()
    MapAdjustDivider()

    // 地图边界
    MapAdjustSection(i18n("地图边界"))
    MapAdjustToggleRow(i18n("显示地图边界"), MapViewPrefs.borderOn) {
        MapViewPrefs.setBorder(!MapViewPrefs.borderOn)
    }
    MapLabeledColorRow(i18n("颜色"), borderCol) { onPickColor(5) }

    // 画笔/橡皮方块大小(1..8 格) + 油漆桶说明
    MapAdjustDivider()
    MapAdjustSection(i18n("工具", "Tools", "Alat"))
    MapToolSizeRow(
        i18n("画笔大小", "Brush size", "Ukuran kuas"),
        MapHub.brushSize
    ) { MapHub.changeBrushSize(it) }
    MapToolSizeRow(
        i18n("橡皮大小", "Eraser size", "Ukuran penghapus"),
        MapHub.eraseSize
    ) { MapHub.changeEraseSize(it) }
    Text(
        i18n(
            "油漆桶：点按清除连通的同种地块区域",
            "Bucket: tap to clear a connected region of the same tile.",
            "Ember: ketuk untuk menghapus area ubin sejenis yang terhubung."
        ),
        color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp,
        modifier = Modifier.padding(top = 2.dp)
    )

    Spacer(Modifier.height(6.dp))
    Box(
        Modifier.fillMaxWidth().height(28.dp)
            .background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .clickable(interactionSource = null, indication = null) {
                MapViewPrefs.resetMapDefaults()
            },
        contentAlignment = Alignment.Center
    ) {
        Text(i18n("恢复地图默认"), color = Ep.Text, fontSize = 9.5.sp, maxLines = 1)
    }
}

@Composable
private fun MapAdjustAbout(versionName: String) {
    MapAdjustSection(i18n("版本"))
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            i18n("当前版本"), color = Ep.Text, fontSize = 11.sp,
            modifier = Modifier.weight(1f)
        )
        Text(versionName, color = Ep.Accent, fontSize = 11.sp, maxLines = 1)
    }

    MapAdjustSection(i18n("引擎"))
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "C++20 / NEON / GLES3", color = Ep.Text, fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
        Text("v2", color = Ep.Accent, fontSize = 11.sp)
    }

    MapAdjustSection(i18n("权限"))
    Text(
        i18n("文件导入/导出使用系统文件选择器（SAF），只在您选择的文件上读写；") +
            i18n("不申请网络、存储、相机、麦克风等运行时权限。"),
        color = Ep.Sub, fontSize = 9.sp, lineHeight = 13.sp,
        modifier = Modifier.padding(top = 5.dp)
    )

    Spacer(Modifier.height(10.dp))
    MapAdjustSection(i18n("免责声明"))
    Text(
        i18n("本应用由非专业开发者借助 AI 辅助工具制作，仅供个人学习使用，不用于任何商业用途。\n") +
            i18n("本应用按「原样」提供，不做任何保证。因使用本应用造成的任何损失、数据丢失、") +
            i18n("设备损坏或其他问题，开发者不承担任何责任。\n") +
            i18n("使用本应用即表示您已阅读并同意以上条款。"),
        color = Ep.Sub, fontSize = 9.sp, lineHeight = 14.sp,
        modifier = Modifier.padding(top = 5.dp)
    )
}

@Composable
private fun MapAdjustSection(title: String) {
    Text(
        title, color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun MapAdjustDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))
}

// 色块 + #RRGGBB + 调整
@Composable
private fun MapColorControl(color: Int, onAdjust: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(30.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MapSettingColorChip(color)
        Spacer(Modifier.width(8.dp))
        Text(
            String.format(Locale.US, "#%06X", color and 0xFFFFFF),
            color = Ep.Text, fontSize = 9.5.sp, maxLines = 1
        )
        Spacer(Modifier.weight(1f))
        MapSettingSmallButton(i18n("调整"), onAdjust)
    }
}

// 左标签 + 色块 + #RRGGBB + 调整
@Composable
private fun MapLabeledColorRow(label: String, color: Int, onAdjust: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(30.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, color = Ep.Text, fontSize = 9.5.sp,
            modifier = Modifier.width(52.dp), maxLines = 1
        )
        MapSettingColorChip(color)
        Spacer(Modifier.width(8.dp))
        Text(
            String.format(Locale.US, "#%06X", color and 0xFFFFFF),
            color = Ep.Text, fontSize = 9.5.sp, maxLines = 1
        )
        Spacer(Modifier.weight(1f))
        MapSettingSmallButton(i18n("调整"), onAdjust)
    }
}

@Composable
private fun MapAdjustToggleRow(label: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(30.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, color = Ep.Text, fontSize = 9.5.sp,
            modifier = Modifier.weight(1f), maxLines = 1
        )
        MapSettingSwitch(on, onClick)
    }
}

// 格子大小步进: 2..64, 步长 2, 显示 Npx
@Composable
private fun MapCellSizeRow() {
    // 持久化值可能越界/为奇数: 显示和步进都按 2 的倍数夹在 2..64
    val cell = (((MapViewPrefs.chkCell / 2) * 2)).coerceIn(2, 64)
    Row(
        Modifier.fillMaxWidth().height(30.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            i18n("格子大小"), color = Ep.Text, fontSize = 9.5.sp,
            modifier = Modifier.weight(1f), maxLines = 1
        )
        MapStepButton("−", cell > 2) {
            MapViewPrefs.setChkCell((cell - 2).coerceAtLeast(2))
        }
        Box(
            Modifier.width(46.dp).height(22.dp)
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text("${cell}px", color = Ep.Text, fontSize = 9.sp, maxLines = 1)
        }
        MapStepButton("+", cell < 64) {
            MapViewPrefs.setChkCell((cell + 2).coerceAtMost(64))
        }
    }
}

// 画笔/橡皮方形大小步进: 1..8 格, 与「格子大小」同款行高/按钮/数值框
@Composable
private fun MapToolSizeRow(label: String, value: Int, onStep: (Int) -> Unit) {
    val v = value.coerceIn(1, 8)
    Row(
        Modifier.fillMaxWidth().height(30.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, color = Ep.Text, fontSize = 9.5.sp,
            modifier = Modifier.weight(1f), maxLines = 1
        )
        MapStepButton("−", v > 1) { onStep((v - 1).coerceAtLeast(1)) }
        Box(
            Modifier.width(46.dp).height(22.dp)
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                i18n("$v 格", "$v tiles", "$v ubin"),
                color = Ep.Text, fontSize = 9.sp, maxLines = 1
            )
        }
        MapStepButton("+", v < 8) { onStep((v + 1).coerceAtMost(8)) }
    }
}

@Composable
private fun MapStepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(22.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            .clickable(enabled = enabled, interactionSource = null, indication = null) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = if (enabled) Ep.Text else Ep.Sub.copy(alpha = 0.45f),
            fontSize = 12.sp, maxLines = 1
        )
    }
}

@Composable
private fun MapAdjustSliderRow(
    label: String,
    value: Float,
    valueText: String,
    valueRange: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(28.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, color = Ep.Sub, fontSize = 9.5.sp,
            modifier = Modifier.width(46.dp), maxLines = 1
        )
        EpSlider(
            value = value, onChange = onChange, valueRange = valueRange,
            modifier = Modifier.weight(1f).height(24.dp)
        )
        Text(
            valueText, color = Ep.Text, fontSize = 9.5.sp, maxLines = 1,
            textAlign = TextAlign.End, modifier = Modifier.width(46.dp)
        )
    }
}
