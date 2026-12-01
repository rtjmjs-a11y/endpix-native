package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 音效转换器: 选择音频 → 探测真实格式(扩展名不符会纠正) → 导出 OGG(Opus) / WAV(PCM16)。
 * 转换在 MainActivity 后台线程执行, 这里只显示状态/进度。
 */
@Composable
fun AudioDialog() {
    if (!AudioHub.open) return
    Dialog(
        onDismissRequest = { if (!AudioHub.busy) AudioHub.open = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(340.dp)
                    .background(Ep.Panel, RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("音效转换器", color = Ep.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text("✕", color = if (AudioHub.busy) Ep.Sub else Ep.Text, fontSize = 15.sp,
                        modifier = Modifier.clickable(interactionSource = null, indication = null) {
                            if (!AudioHub.busy) AudioHub.open = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Text("按文件头识别真实格式，扩展名不符也能纠正后转换", color = Ep.Sub, fontSize = 8.5.sp)
                Spacer(Modifier.height(8.dp))

                // 源文件
                Box(
                    Modifier.fillMaxWidth()
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                        .padding(8.dp)
                ) {
                    Column {
                        Text(
                            if (AudioHub.hasSrc) AudioHub.srcName else "未选择音频文件",
                            color = if (AudioHub.hasSrc) Ep.Text else Ep.Sub,
                            fontSize = 10.sp, maxLines = 1
                        )
                        if (AudioHub.hasSrc) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "实际格式 ${AudioHub.srcContainer} · ${AudioHub.srcCodec}",
                                color = Ep.Accent, fontSize = 9.sp
                            )
                            Text(AudioHub.describeSource(), color = Ep.Sub, fontSize = 8.5.sp)
                            if (AudioHub.srcMismatch) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "扩展名 .${AudioHub.srcExt} 与实际格式不符，将按 ${AudioHub.srcContainer} 纠正转换",
                                    color = Color(0xFFE0A050), fontSize = 8.sp
                                )
                            }
                        } else {
                            Spacer(Modifier.height(2.dp))
                            Text("支持 MP3 / M4A / AAC / FLAC / OGG / WAV / AMR 等", color = Ep.Sub, fontSize = 8.sp)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().height(30.dp)
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                        .clickable(interactionSource = null, indication = null) {
                            if (!AudioHub.busy) AudioHub.onPick?.invoke()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (AudioHub.hasSrc) "重新选择音频" else "选择音频文件",
                        color = Ep.Text, fontSize = 11.sp)
                }

                Spacer(Modifier.height(10.dp))
                Text("导出格式", color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AudioFmtChip("OGG", "Opus 高压缩", AudioHub.outFormat == "OGG") {
                        if (!AudioHub.busy) AudioHub.outFormat = "OGG"
                    }
                    AudioFmtChip("WAV", "无损 PCM16", AudioHub.outFormat == "WAV") {
                        if (!AudioHub.busy) AudioHub.outFormat = "WAV"
                    }
                }
                if (AudioHub.outFormat == "OGG") {
                    Spacer(Modifier.height(8.dp))
                    Text("Opus 码率（越高音质越好、文件越大）", color = Ep.Sub, fontSize = 9.sp)
                    Spacer(Modifier.height(3.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(128, 192, 256, 320).forEach { br ->
                            val on = AudioHub.oggKbps == br
                            Box(
                                Modifier.weight(1f).height(24.dp)
                                    .background(if (on) Ep.Accent else Ep.Panel2, RoundedCornerShape(3.dp))
                                    .border(1.dp, if (on) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
                                    .clickable(interactionSource = null, indication = null) {
                                        if (!AudioHub.busy) AudioHub.oggKbps = br
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("${br}k", color = if (on) Ep.Bg else Ep.Text, fontSize = 9.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text("OGG 会重采样到 48kHz；码率 320k 接近透明。", color = Ep.Sub, fontSize = 8.sp)
                } else {
                    Spacer(Modifier.height(6.dp))
                    Text("WAV 保留源采样率/声道，无压缩、体积最大。", color = Ep.Sub, fontSize = 8.sp)
                }

                if (AudioHub.busy) {
                    Spacer(Modifier.height(10.dp))
                    val p = AudioHub.progress.coerceIn(0, 100)
                    Box(
                        Modifier.fillMaxWidth().height(8.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                    ) {
                        Box(
                            Modifier.fillMaxWidth(p / 100f).fillMaxHeight()
                                .background(Ep.Accent, RoundedCornerShape(4.dp))
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text("转换中 ${p}%", color = Ep.Sub, fontSize = 8.5.sp)
                }
                if (AudioHub.error.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(AudioHub.error, color = Color(0xFFE07070), fontSize = 8.5.sp)
                }

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.weight(1f).height(32.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .clickable(interactionSource = null, indication = null) {
                                if (!AudioHub.busy) AudioHub.open = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text("关闭", color = Ep.Text, fontSize = 11.sp) }
                    Box(
                        Modifier.weight(1f).height(32.dp)
                            .background(
                                if (!AudioHub.hasSrc || AudioHub.busy) Ep.Panel2 else Ep.Accent,
                                RoundedCornerShape(4.dp)
                            )
                            .clickable(interactionSource = null, indication = null) {
                                if (AudioHub.hasSrc && !AudioHub.busy) {
                                    AudioHub.error = ""
                                    AudioHub.progress = 0
                                    AudioHub.onConvert?.invoke()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (AudioHub.busy) "转换中…" else "开始转换",
                            color = if (!AudioHub.hasSrc || AudioHub.busy) Ep.Sub else Ep.Bg,
                            fontSize = 11.sp, fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.AudioFmtChip(name: String, sub: String, on: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).height(44.dp)
            .background(if (on) Ep.Accent else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (on) Ep.Accent else Ep.Line, RoundedCornerShape(4.dp))
            .clickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(name, color = if (on) Ep.Bg else Ep.Text, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(sub, color = if (on) Ep.Bg.copy(alpha = 0.75f) else Ep.Sub, fontSize = 7.5.sp)
    }
}
