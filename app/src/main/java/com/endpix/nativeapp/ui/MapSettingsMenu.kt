package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// 地图编辑器 ⚙ 子菜单: 只有「调整设置 / 保存」两项
@Composable
fun MapSettingsMenu(
    onAdjust: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(156.dp)
            .background(Ep.Panel, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        MapSettingsMenuRow(10, "调整设置", onAdjust)
        MapSettingsMenuRow(41, "保存", onSave)
    }
}

@Composable
private fun MapSettingsMenuRow(icon: Int, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(30.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .clickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EpIcon(icon, Ep.Text, size = 14.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            label, color = Ep.Text, fontSize = 9.5.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f), maxLines = 1, softWrap = false
        )
    }
}

// 地图专属设置底部抽屉: 背景色 + 地图边界, 外观照画布 SelectionDrawer,
// 与画布 AdjustSettingsDialog 完全分开. 无 Dialog/全屏遮罩, 浮在底栏上方.
@Composable
fun MapSettingsDrawer(onClose: () -> Unit, modifier: Modifier = Modifier) {
    var bgCustom by remember { mutableStateOf(false) }
    var borderColorCustom by remember { mutableStateOf(false) }
    val bg = MapViewPrefs.bgColor
    val border = MapViewPrefs.borderColor
    val borderOn = MapViewPrefs.borderOn

    Column(
        modifier.width(300.dp)
            .background(Ep.Panel.copy(alpha = 0.985f), RoundedCornerShape(9.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(9.dp))
            // 吞掉面板内空白处点击, 避免落到下面的收起遮罩
            .clickable(interactionSource = null, indication = null) { }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        // 头部: 标题 + 副标题 + 26dp ✕
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "地图设置", color = Ep.Text, fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false
            )
            Spacer(Modifier.width(7.dp))
            Text(
                "仅地图 · 与画布分开", color = Ep.Sub, fontSize = 8.5.sp,
                maxLines = 1, softWrap = false
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(26.dp)
                    .background(Ep.Panel2, RoundedCornerShape(5.dp))
                    .clickable(interactionSource = null, indication = null) { onClose() },
                contentAlignment = Alignment.Center
            ) { Text("×", color = Ep.Sub, fontSize = 16.sp) }
        }
        Spacer(Modifier.height(7.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))

        // 正文: 可上下滚动
        Column(
            Modifier.fillMaxWidth().heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                "地图背景", color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                MapSettingColorChip(bg)
                Spacer(Modifier.width(8.dp))
                Text(
                    String.format(Locale.US, "#%06X", bg and 0xFFFFFF),
                    color = Ep.Text, fontSize = 9.5.sp, maxLines = 1
                )
                Spacer(Modifier.weight(1f))
                MapSettingSmallButton("自定义") { bgCustom = true }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MAP_BG_PRESETS.forEach { c ->
                    MapSettingSwatch(
                        color = c,
                        selected = (bg and 0xFFFFFF) == (c and 0xFFFFFF)
                    ) { MapViewPrefs.setBg(c) }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))

            Text(
                "地图边界", color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "显示地图边界", color = Ep.Text, fontSize = 9.5.sp,
                    modifier = Modifier.weight(1f), maxLines = 1
                )
                MapSettingSwitch(borderOn) { MapViewPrefs.setBorder(!borderOn) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                MapSettingColorChip(border)
                Spacer(Modifier.width(8.dp))
                Text(
                    String.format(Locale.US, "#%06X", border and 0xFFFFFF),
                    color = Ep.Text, fontSize = 9.5.sp, maxLines = 1
                )
                Spacer(Modifier.weight(1f))
                MapSettingSmallButton("自定义") { borderColorCustom = true }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MAP_BORDER_PRESETS.forEach { c ->
                    MapSettingSwatch(
                        color = c,
                        selected = (border and 0xFFFFFF) == (c and 0xFFFFFF)
                    ) { MapViewPrefs.applyBorderColor(c) }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        // 底部: 恢复默认 / 完成
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.height(26.dp)
                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .clickable(interactionSource = null, indication = null) {
                        MapViewPrefs.setBg(0xFF14181E.toInt())
                        MapViewPrefs.setBorder(true)
                        MapViewPrefs.applyBorderColor(0xFFFF8A3D.toInt())
                    }
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("恢复地图默认", color = Ep.Text, fontSize = 9.5.sp, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.height(26.dp)
                    .background(Ep.Accent, RoundedCornerShape(4.dp))
                    .clickable(interactionSource = null, indication = null) { onClose() }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("完成", color = Ep.Bg, fontSize = 10.5.sp, maxLines = 1)
            }
        }
    }

    if (bgCustom) {
        HsvDialog(
            current = MapViewPrefs.bgColor,
            onColor = { MapViewPrefs.setBg((it and 0xFFFFFF) or 0xFF000000.toInt()) },
            onClose = { bgCustom = false }
        )
    }
    if (borderColorCustom) {
        HsvDialog(
            current = MapViewPrefs.borderColor,
            onColor = {
                MapViewPrefs.applyBorderColor((it and 0xFFFFFF) or 0xFF000000.toInt())
            },
            onClose = { borderColorCustom = false }
        )
    }
}

@Composable
private fun MapSettingColorChip(color: Int) {
    Box(
        Modifier.size(24.dp)
            .background(Color(color), RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
    )
}

@Composable
private fun MapSettingSmallButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.height(22.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            .clickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Ep.Text, fontSize = 9.sp, maxLines = 1)
    }
}

@Composable
private fun MapSettingSwatch(color: Int, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(24.dp)
            .background(Color(color), RoundedCornerShape(3.dp))
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) Color.White else Ep.Line,
                RoundedCornerShape(3.dp)
            )
            .clickable(interactionSource = null, indication = null) { onClick() }
    )
}

// 自绘开关: 开=Accent 底 + 黑色圆点靠右; 关=Panel2 底 + Sub 圆点靠左
@Composable
private fun MapSettingSwitch(on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.width(34.dp).height(18.dp)
            .background(if (on) Ep.Accent else Ep.Panel2, RoundedCornerShape(9.dp))
            .clickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 2.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            Modifier.size(14.dp)
                .background(if (on) Color.Black else Ep.Sub, RoundedCornerShape(7.dp))
        )
    }
}

private val MAP_BG_PRESETS = listOf(
    0xFF14181E.toInt(),
    0xFF000000.toInt(),
    0xFF2A2F38.toInt(),
    0xFF3A4250.toInt(),
    0xFF1B2A4A.toInt(),
    0xFF16251A.toInt(),
    0xFFF2F2F0.toInt(),
)

private val MAP_BORDER_PRESETS = listOf(
    0xFFFF8A3D.toInt(),
    0xFFFFFFFF.toInt(),
    0xFF4FC3F7.toInt(),
    0xFFE05A5A.toInt(),
    0xFFFFD54F.toInt(),
    0xFF111111.toInt(),
)
