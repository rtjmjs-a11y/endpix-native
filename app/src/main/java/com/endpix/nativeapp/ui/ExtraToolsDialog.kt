package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * 标签栏「额外工具」面板: SAM 复古语音 / 白噪音 / 音效转换。
 * 这里只负责转发点击, 不自己关闭面板; 关闭由调用方在各回调里处理,
 * 点面板外部或右上角 ✕ 走 onClose。扁平风格: 纯色 + 1dp 边框 + 6dp 圆角。
 */
@Composable
fun ExtraToolsDialog(
    open: Boolean,
    onSam: () -> Unit,
    onNoise: () -> Unit,
    onAudio: () -> Unit,
    onClose: () -> Unit,
) {
    if (!open) return
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.width(300.dp)
                .background(Ep.Panel, RoundedCornerShape(6.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                .padding(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("额外工具"), color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                Text("✕", color = Ep.Sub, fontSize = 13.sp,
                    modifier = Modifier
                        .clickable(interactionSource = null, indication = null) { onClose() }
                        .padding(horizontal = 6.dp, vertical = 2.dp))
            }
            Text(i18n("SAM · 白噪音 · 音效转换"), color = Ep.Sub, fontSize = 8.5.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            ExtraToolCard("S", i18n("SAM 复古语音"), i18n("本地合成，可调音高/速度并导出 WAV"), onSam)
            Spacer(Modifier.height(6.dp))
            ExtraToolCard("≈", i18n("白噪音"), i18n("雨 / 风 / 浪 / 火 混音与环境声"), onNoise)
            Spacer(Modifier.height(6.dp))
            ExtraToolCard("⇄", i18n("音效转换"), i18n("按真实格式纠正并转 OGG / WAV"), onAudio)
        }
    }
}

// 单张工具卡片: 左侧 40dp 方形图标 + 右侧标题/说明, 整行可点
@Composable
private fun ExtraToolCard(icon: String, title: String, desc: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(64.dp)
            .background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .clickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(40.dp).border(1.dp, Ep.Line, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(icon, color = Ep.Accent, fontSize = 20.sp, maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(desc, color = Ep.Sub, fontSize = 8.sp, lineHeight = 10.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
