package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
 * 工作区专属扁平切换面板（右侧三个地块快捷片下方的切换按钮打开）：
 * 地图 / 平铺化 / 拼装块 三个工作区；纯色面板 + 1dp 边框 + 扁平方块按钮，无斜带/无渐变/无阴影。
 */
@Composable
fun MapWorkspacePanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.width(198.dp)
            .background(Ep.Panel.copy(alpha = 0.96f), RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .clickable(interactionSource = null, indication = null) { }
            .padding(8.dp)
    ) {
        Row(Modifier.fillMaxWidth().height(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n("切换工作区"), color = Ep.Text, fontSize = 10.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false
            )
            Spacer(Modifier.weight(1f))
            EpIcon(
                36, Ep.Sub, size = 11.dp,
                modifier = Modifier.epClickable(interactionSource = null, indication = null) { onClose() }
                    .padding(horizontal = 4.dp)
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WorkspaceTile(i18n("地图"), 0, 93, subIcon = false)
            WorkspaceTile(i18n("平铺化"), 1, 95, subIcon = true)
            WorkspaceTile(i18n("拼装块"), 2, 48, subIcon = false)
        }
    }
}

@Composable
private fun RowScope.WorkspaceTile(
    label: String, target: Int, icon: Int, subIcon: Boolean,
) {
    val current = MapHub.draftKind == target
    val tint = if (current) Color.Black else Ep.Text
    val sh = RoundedCornerShape(3.dp)
    Column(
        Modifier.weight(1f).height(62.dp)
            .background(if (current) Ep.HighlightSel else Ep.Panel2, sh)
            .border(1.dp, if (current) Ep.HighlightSel else Ep.Line, sh)
            .epClickable(interactionSource = null, indication = null) {
                MapHub.switchDraft(target)
            }
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (subIcon) SubIcon(icon, tint, size = 20.dp)
        else EpIcon(icon, tint, size = 20.dp)
        Spacer(Modifier.height(2.dp))
        Text(
            label, color = tint, fontSize = 8.5.sp, maxLines = 1, softWrap = false,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Medium
        )
        if (current) {
            Text(
                i18n("当前"), color = Color.Black.copy(alpha = 0.72f),
                fontSize = 6.5.sp, maxLines = 1, softWrap = false
            )
        } else {
            Spacer(Modifier.height(7.dp))
        }
    }
}
