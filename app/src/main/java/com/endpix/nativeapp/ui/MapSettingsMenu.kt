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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// 地图编辑器 ⚙ 子菜单: 调整设置 / 导出(导出（保存）/存模板/存缓存) / 调整尺寸(工作区切换已移至右侧专属面板)
@Composable
fun MapSettingsMenu(
    onAdjust: () -> Unit,
    onExportSave: () -> Unit,
    onTemplate: () -> Unit = {},
    onSaveCache: () -> Unit = {},
    onResize: () -> Unit = {},
    onExtraSets: (() -> Unit)? = null,
    layerModeOn: Boolean = false,
    onLayerModeToggle: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var sub by remember { mutableIntStateOf(0) }   // 0=无 1=导出
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Top) {
        Column(
            Modifier.width(156.dp)
                .epMenuBackground(RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .padding(5.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            MapSettingsMenuRow(10, i18n("调整设置"), onAdjust)
            MapSettingsMenuRow(42, i18n("导出"), { sub = if (sub == 1) 0 else 1 }, arrow = true)
            // 地图 / 平铺化 / 组装块 三个地方都可独立调整自己的尺寸
            MapSettingsMenuRow(43, i18n("调整尺寸"), onResize)
            if (onLayerModeToggle != null) {
                MapSettingsMenuToggleRow(
                    i18n("层模式", "Layer mode", "Mode lapisan"),
                    layerModeOn, onLayerModeToggle
                )
                if (layerModeOn && onExtraSets != null) {
                    MapSettingsMenuRow(9, i18n("地块集"), onExtraSets)
                }
            }
        }
        if (sub == 1) {
            Column(
                Modifier.padding(top = 36.dp).width(110.dp)
                    .epMenuBackground(RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .padding(5.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                MapSettingsSubItem(i18n("导出（保存）", "Export (save)", "Ekspor (simpan)"), onExportSave)
                MapSettingsSubItem(i18n("存模板", "Save template", "Simpan templat"), onTemplate)
                MapSettingsSubItem(i18n("存缓存", "Save cache", "Simpan cache"), onSaveCache)
            }
        }
    }
}

@Composable
private fun MapSettingsSubItem(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(26.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(label, color = Ep.Text, fontSize = 9.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun MapSettingsMenuRow(
    icon: Int, label: String, onClick: () -> Unit, accent: Boolean = false, arrow: Boolean = false
) {
    Row(
        Modifier.fillMaxWidth().height(30.dp)
            .background(
                if (accent) Ep.HighlightSel else Ep.Panel2,
                RoundedCornerShape(3.dp)
            )
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EpIcon(icon, if (accent) Color.Black else Ep.Text, size = 14.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            label, color = if (accent) Color.Black else Ep.Text, fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f), maxLines = 1, softWrap = false
        )
        if (arrow) EpIcon(96, if (accent) Color.Black else Ep.Sub, size = 11.dp)
    }
}

@Composable
private fun MapSettingsMenuToggleRow(label: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(30.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, color = Ep.Text, fontSize = 9.5.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f), maxLines = 1, softWrap = false
        )
        MapSettingSwitch(on) { onClick() }
    }
}

// 更多工具面板(左栏第 6 项): 图标卡片式地图显示开关, 不是设置.
// 详细颜色/尺寸仍走 ⚙ → 调整设置(MapAdjustDialog).
@Composable
fun MapMoreToolsPanel(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    refOn: Boolean = false,
    onRefOn: (Boolean) -> Unit = {},
    minimapOn: Boolean = false,
    onMinimapOn: () -> Unit = {},
    portraitLock: Boolean = true,
    onPortraitLock: (Boolean) -> Unit = {},
) {
    Column(
        modifier.width(184.dp)
            .epMenuBackground(RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .padding(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n("更多工具"), color = Ep.Text, fontSize = 12.sp,
                fontWeight = FontWeight.Medium, maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(24.dp)
                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .epClickable(interactionSource = null, indication = null) { onClose() },
                contentAlignment = Alignment.Center
            ) { EpIcon(36, Ep.DangerSoft, size = 12.dp) }
        }
        Spacer(Modifier.height(6.dp))
        Text(i18n("地图显示"), color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1)
        Spacer(Modifier.height(5.dp))
        SquareGrid(listOf(
            MenuBtn(74, i18n("棋盘格"), 0, selected = MapViewPrefs.chkOn),
            MenuBtn(73, i18n("网格线"), 1, selected = MapViewPrefs.gridOn),
            MenuBtn(13, i18n("地图边界"), 2, selected = MapViewPrefs.borderOn),
            MenuBtn(93, i18n("标尺"), 3, selected = RulerPrefs.mapOn),
            MenuBtn(72, i18n("参考图"), 4, selected = refOn),
            MenuBtn(94, i18n("背景板"), 5, selected = BackgroundPlateHub.state(true).on),
            MenuBtn(71, i18n("小地图"), 6, selected = minimapOn),
        )) { id ->
            when (id) {
                0 -> MapViewPrefs.setChkOn(!MapViewPrefs.chkOn)
                1 -> MapViewPrefs.setGridOn(!MapViewPrefs.gridOn)
                2 -> MapViewPrefs.setBorder(!MapViewPrefs.borderOn)
                3 -> RulerPrefs.changeOn(true, !RulerPrefs.mapOn)
                4 -> onRefOn(!refOn)
                5 -> {
                    val t = MapHub.activeTab()
                    BackgroundPlateHub.show(
                        true,
                        (t?.wTiles ?: 0) * (t?.tileW ?: 0),
                        (t?.hTiles ?: 0) * (t?.tileH ?: 0)
                    )
                    onClose()
                }
                6 -> onMinimapOn()
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(i18n("旋转/方向"), color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SquareBtn(66, i18n("竖屏锁"), { onPortraitLock(!portraitLock) }, selected = portraitLock)
        }
        Spacer(Modifier.height(6.dp))
        Text(i18n("绘制", "Draw", "Gambar"), color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            // 对称绘制: 入口按钮; 点击收起更多工具并打开 MapSymmetryDialog
            SquareBtn(
                38,
                i18n("对称绘制", "Symmetry", "Simetri"),
                {
                    MapSymmetryHub.showPanel = true
                    onClose()
                },
                selected = MapSymmetryHub.on
            )
        }
        // 已开启时显示一行状态摘要: <2|4>对称 · <角度>°
        if (MapSymmetryHub.on) {
            val deg = MapSymmetryHub.angle.roundToInt()
            Spacer(Modifier.height(3.dp))
            Text(
                i18n(
                    "${MapSymmetryHub.mode}对称 · ${deg}°",
                    "${MapSymmetryHub.mode}-way · ${deg}°",
                    "Simetri ${MapSymmetryHub.mode} · ${deg}°",
                ),
                color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1, softWrap = false
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(i18n("颜色/尺寸：⚙ → 调整设置"), color = Ep.Sub, fontSize = 8.sp,
            maxLines = 1, softWrap = false)
    }
}

// 24dp 色块(#RRGGBB 行左侧)
@Composable
internal fun MapSettingColorChip(color: Int) {
    Box(
        Modifier.size(24.dp)
            .background(Color(color), RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
    )
}

@Composable
internal fun MapSettingSmallButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.height(22.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Ep.Text, fontSize = 9.sp, maxLines = 1)
    }
}

// 自绘开关: 开=HighlightSel 底 + 黑色圆点靠右(标签栏选中配色); 关=Panel2 底 + Sub 圆点靠左
@Composable
internal fun MapSettingSwitch(on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.width(34.dp).height(18.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(9.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 2.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            Modifier.size(14.dp)
                .background(if (on) Color.Black else Ep.Sub, RoundedCornerShape(7.dp))
        )
    }
}
