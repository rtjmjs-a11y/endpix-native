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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/**
 * 地图编辑器 → 工作区子菜单（右侧三个地块快捷片下方的切换按钮打开）：
 * 按子菜单规格：epMenuBackground 斜带背景 + 1dp 边框 + 156dp 宽 + 30dp 行高，
 * 在地图 / 平铺化 / 拼装块 三个独立工作区之间切换。
 */
/** 工作区子菜单固定高度: padding 10 + header 22 + 3×row 30 + 3×gap 1 = 125dp. */
val EpWorkspacePanelHeight: Dp = 125.dp

@Composable
fun MapWorkspacePanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.width(156.dp).height(EpWorkspacePanelHeight)
            .epMenuBackground(RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .clickable(interactionSource = null, indication = null) { }
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("切换工作区"), color = Ep.Text, fontSize = 10.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(18.dp)
                    .epClickable(interactionSource = null, indication = null) { onClose() },
                contentAlignment = Alignment.Center
            ) { EpIcon(36, Ep.DangerSoft, size = 10.dp) }
        }
        WorkspaceRow(i18n("地图"), 93, subIcon = false, current = MapHub.draftKind == 0) {
            MapHub.switchDraft(0)
        }
        WorkspaceRow(i18n("平铺化"), 95, subIcon = true, current = MapHub.draftKind == 1) {
            MapHub.switchDraft(1)
        }
        WorkspaceRow(i18n("拼装块"), 48, subIcon = false, current = MapHub.draftKind == 2) {
            MapHub.switchDraft(2)
        }
    }
}
@Composable
private fun WorkspaceRow(
    label: String, icon: Int, subIcon: Boolean, current: Boolean, onClick: () -> Unit,
) {
    val tint = if (current) Color.Black else Ep.Text
    Row(
        Modifier.fillMaxWidth().height(30.dp)
            .background(if (current) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (subIcon) SubIcon(icon, tint, size = 14.dp) else EpIcon(icon, tint, size = 14.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            label, color = tint, fontSize = 9.5.sp,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.weight(1f), maxLines = 1, softWrap = false
        )
        if (current) {
            Text(
                i18n("当前"), color = Color.Black.copy(alpha = 0.72f),
                fontSize = 8.sp, maxLines = 1, softWrap = false
            )
        }
    }
}
