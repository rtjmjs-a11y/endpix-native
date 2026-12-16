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
import androidx.compose.ui.unit.sp

/**
 * 地图编辑器 → 工作区切换面板(右侧三个地块快捷片下方按钮打开):
 * 地图 / 平铺化 / 拼装块 三个独立工作区互相切换.
 */
@Composable
fun MapWorkspacePanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.width(158.dp)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .clickable(interactionSource = null, indication = null) { }
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(i18n("切换工作区"), color = Ep.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            EpIcon(
                36, Ep.Sub, size = 12.dp,
                modifier = Modifier.epClickable(interactionSource = null, indication = null) { onClose() }
                    .padding(horizontal = 4.dp)
            )
        }
        WorkspaceRow(i18n("地图"), MapHub.draftKind == 0) { MapHub.switchDraft(0) }
        WorkspaceRow(i18n("平铺化"), MapHub.draftKind == 1) { MapHub.switchDraft(1) }
        WorkspaceRow(i18n("拼装块"), MapHub.draftKind == 2) { MapHub.switchDraft(2) }
    }
}

@Composable
private fun WorkspaceRow(label: String, current: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(32.dp)
            .background(if (current) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (current) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = if (current) Color.Black else Ep.Text,
            fontSize = 10.sp,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1, softWrap = false,
            modifier = Modifier.weight(1f)
        )
        if (current) {
            Text(i18n("当前"), color = Color.Black.copy(alpha = 0.72f), fontSize = 8.sp, maxLines = 1)
        }
    }
}
