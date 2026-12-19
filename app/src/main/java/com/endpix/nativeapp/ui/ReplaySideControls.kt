package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 回放左侧悬浮工具条(移动/放大/缩小/适配): 统一竖排扁平面板, 完全受控无内部状态
private val RsPanelBg = Color(0xCC161B22)

@Composable
fun ReplaySideControls(
    oneFingerMove: Boolean,
    onToggleMove: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onFit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(50.dp)
            .background(RsPanelBg, RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 从上到下: 移动(高亮=开启单指移动) / 放大 / 缩小 / 适配
        RsSideButton(icon = 6, label = i18n("移动"), active = oneFingerMove, onClick = onToggleMove)
        RsSideButton(icon = 17, label = i18n("放大"), onClick = onZoomIn)
        RsSideButton(icon = 18, label = i18n("缩小"), onClick = onZoomOut)
        RsSideButton(icon = 100, label = i18n("适配"), onClick = onFit)
    }
}

@Composable
private fun RsSideButton(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    val bg = if (active) Ep.HighlightSel else Ep.Panel2
    val fg = if (active) Color.Black else Ep.Text
    val line = if (active) Ep.HighlightSel else Ep.Line
    val labelColor = if (active) Color.Black else Ep.Sub
    Box(
        modifier = Modifier
            .size(width = 42.dp, height = 44.dp)
            .background(bg, RoundedCornerShape(4.dp))
            .border(1.dp, line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
        ) {
            EpIcon(icon, fg, size = 22.dp)
            Text(
                text = label,
                color = labelColor,
                fontSize = 8.sp,
                lineHeight = 9.sp,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
            )
        }
    }
}
