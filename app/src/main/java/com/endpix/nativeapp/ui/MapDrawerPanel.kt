package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 地图编辑器抽屉: 目前内容暂时为空, 仅保留标题栏与关闭按钮(样式同画布抽屉). */
@Composable
fun MapDrawerPanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.width(300.dp)
            .epMenuBackground(RoundedCornerShape(9.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(9.dp))
            .clickable(interactionSource = null, indication = null) { }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(i18n("抽屉", "Drawer", "Laci"), color = Ep.Text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(26.dp)
                    .background(Ep.Panel2, RoundedCornerShape(5.dp))
                    .epClickable(interactionSource = null, indication = null) { onClose() },
                contentAlignment = Alignment.Center
            ) { EpIcon(36, Ep.Sub, size = 17.dp) }
        }
        Spacer(Modifier.height(7.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line.copy(alpha = 0.4f)))
        // 地图抽屉内容暂时为空
        Spacer(Modifier.height(20.dp))
    }
}
