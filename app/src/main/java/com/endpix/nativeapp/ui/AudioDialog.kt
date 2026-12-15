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
    // 游戏音效模式下超过 1MB 解码上限时禁止转换; 通用模式不受影响
    val rwOver = AudioHub.rwMode && AudioHub.rwOverLimit()
    // "未知" 是 AudioConvert 的返回哨兵; 仅在显示时翻译, 不改变数据本身
    val srcContainerText = if (AudioHub.srcContainer == "未知") i18n("未知") else AudioHub.srcContainer
    val srcCodecText = if (AudioHub.srcCodec == "未知") i18n("未知") else AudioHub.srcCodec
    Dialog(
        onDismissRequest = { if (!AudioHub.busy) AudioHub.open = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(340.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("音效转换器"), color = Ep.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    EpIcon(36, if (AudioHub.busy) Ep.Sub else Ep.Text, modifier = Modifier.epClickable(interactionSource = null, indication = null) {
                            if (!AudioHub.busy) AudioHub.open = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp), size = 16.dp)
                }
                Text(i18n("按文件头识别真实格式，扩展名不符也能纠正后转换"), color = Ep.Sub, fontSize = 8.5.sp)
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
                            if (AudioHub.hasSrc) AudioHub.srcName else i18n("未选择音频文件"),
                            color = if (AudioHub.hasSrc) Ep.Text else Ep.Sub,
                            fontSize = 10.sp, maxLines = 1
                        )
                        if (AudioHub.hasSrc) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                i18n("实际格式 $srcContainerText · $srcCodecText",
                                    "Actual format $srcContainerText · $srcCodecText",
                                    "Format aktual $srcContainerText · $srcCodecText"),
                                color = Ep.Accent, fontSize = 9.sp
                            )
                            Text(AudioHub.describeSource(), color = Ep.Sub, fontSize = 8.5.sp)
                            if (AudioHub.srcMismatch) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    i18n("扩展名 .${AudioHub.srcExt} 与实际格式不符，将按 $srcContainerText 纠正转换",
                                        "Extension .${AudioHub.srcExt} does not match the actual format; converting as $srcContainerText",
                                        "Ekstensi .${AudioHub.srcExt} tidak sesuai format aktual; mengonversi sebagai $srcContainerText"),
                                    color = Color(0xFFE0A050), fontSize = 8.sp
                                )
                            }
                        } else {
                            Spacer(Modifier.height(2.dp))
                            Text(i18n("支持 MP3 / M4A / AAC / FLAC / OGG / WAV / AMR 等"), color = Ep.Sub, fontSize = 8.sp)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().height(30.dp)
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                        .epClickable(interactionSource = null, indication = null) {
                            if (!AudioHub.busy) AudioHub.onPick?.invoke()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (AudioHub.hasSrc) i18n("重新选择音频") else i18n("选择音频文件"),
                        color = Ep.Text, fontSize = 11.sp)
                }

                Spacer(Modifier.height(10.dp))
                Text(i18n("导出模式"), color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AudioFmtChip(i18n("通用"), "OGG / WAV", !AudioHub.rwMode) {
                        if (!AudioHub.busy) AudioHub.rwMode = false
                    }
                    AudioFmtChip(i18n("游戏音效"), i18n("≤ 1MB 解码 PCM"), AudioHub.rwMode) {
                        if (!AudioHub.busy) {
                            AudioHub.rwMode = true
                            AudioHub.outFormat = "WAV"
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(i18n("导出格式"), color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AudioFmtChip("OGG", i18n("Opus 高压缩"), AudioHub.outFormat == "OGG") {
                        if (!AudioHub.busy) AudioHub.outFormat = "OGG"
                    }
                    AudioFmtChip("WAV", i18n("无损 PCM16"), AudioHub.outFormat == "WAV") {
                        if (!AudioHub.busy) AudioHub.outFormat = "WAV"
                    }
                }
                if (AudioHub.outFormat == "OGG") {
                    Spacer(Modifier.height(8.dp))
                    Text(i18n("Opus 码率（越高音质越好、文件越大）"), color = Ep.Sub, fontSize = 9.sp)
                    Spacer(Modifier.height(3.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(128, 192, 256, 320).forEach { br ->
                            val on = AudioHub.oggKbps == br
                            Box(
                                Modifier.weight(1f).height(24.dp)
                                    .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
                                    .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
                                    .epClickable(interactionSource = null, indication = null) {
                                        if (!AudioHub.busy) AudioHub.oggKbps = br
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("${br}k", color = if (on) Color.Black else Ep.Text, fontSize = 9.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        if (AudioHub.rwMode) i18n("码率只影响 OGG 文件体积，不影响 1MB 解码 PCM 上限")
                        else i18n("OGG 会重采样到 48kHz；码率 320k 接近透明。"),
                        color = Ep.Sub, fontSize = 8.sp
                    )
                } else {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (AudioHub.rwMode) i18n("WAV 按所选采样率/声道导出 16-bit PCM。")
                        else i18n("WAV 保留源采样率/声道，无压缩、体积最大。"),
                        color = Ep.Sub, fontSize = 8.sp
                    )
                }

                if (AudioHub.rwMode) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier.fillMaxWidth()
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .padding(8.dp)
                    ) {
                        Column {
                            Text(i18n("游戏单条解码 PCM 上限 1,000,000 字节"),
                                color = Ep.Sub, fontSize = 8.5.sp)
                            Spacer(Modifier.height(6.dp))
                            Text(i18n("采样率"), color = Ep.Sub, fontSize = 9.sp)
                            Spacer(Modifier.height(3.dp))
                            if (AudioHub.outFormat == "OGG") {
                                Box(
                                    Modifier.fillMaxWidth().height(26.dp)
                                        .background(Ep.Panel2, RoundedCornerShape(3.dp))
                                        .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(i18n("48kHz（OGG 固定）"), color = Ep.Disabled, fontSize = 9.5.sp)
                                }
                            } else {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    AudioOptChip("44.1kHz", AudioHub.rwSampleRate == 44100) {
                                        if (!AudioHub.busy) AudioHub.rwSampleRate = 44100
                                    }
                                    AudioOptChip("48kHz", AudioHub.rwSampleRate == 48000) {
                                        if (!AudioHub.busy) AudioHub.rwSampleRate = 48000
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(i18n("声道"), color = Ep.Sub, fontSize = 9.sp)
                            Spacer(Modifier.height(3.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                AudioOptChip(i18n("单声道"), AudioHub.rwChannels == 1) {
                                    if (!AudioHub.busy) AudioHub.rwChannels = 1
                                }
                                AudioOptChip(i18n("立体声"), AudioHub.rwChannels == 2) {
                                    if (!AudioHub.busy) AudioHub.rwChannels = 2
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            if (AudioHub.hasSrc && AudioHub.durationMs > 0) {
                                val pcmKb = AudioHub.rwPcmBytes() / 1024
                                val maxSec = "%.1f".format(AudioHub.rwMaxDurationMs() / 1000.0)
                                Text(
                                    i18n("解码 PCM ${pcmKb}KB / 1000KB · 上限 ${maxSec}s",
                                        "Decoded PCM ${pcmKb}KB / 1000KB · limit ${maxSec}s",
                                        "PCM terdekode ${pcmKb}KB / 1000KB · batas ${maxSec}s"),
                                    color = if (rwOver) Color(0xFFE07070) else Ep.Sub,
                                    fontSize = 8.5.sp
                                )
                            } else {
                                Text(i18n("选择音频后计算"), color = Ep.Sub, fontSize = 8.5.sp)
                            }
                            if (rwOver) {
                                Spacer(Modifier.height(2.dp))
                                Text(i18n("超过 1MB：请改单声道/44.1kHz 或裁剪音频"),
                                    color = Color(0xFFE07070), fontSize = 8.5.sp)
                            }
                            if (AudioHub.outFormat == "OGG") {
                                Spacer(Modifier.height(3.dp))
                                Text(i18n("游戏通常使用 OGG Vorbis；本机 OGG 是 Opus，可能不识别，优先用 WAV"),
                                    color = Color(0xFFE0A050), fontSize = 8.sp)
                            }
                        }
                    }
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
                    Text(i18n("转换中 $p%", "Converting $p%", "Mengonversi $p%"), color = Ep.Sub, fontSize = 8.5.sp)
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
                            .epClickable(interactionSource = null, indication = null) {
                                if (!AudioHub.busy) AudioHub.open = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("关闭", "Close", "Tutup"), color = Ep.Text, fontSize = 11.sp) }
                    Box(
                        Modifier.weight(1f).height(32.dp)
                            .background(
                                if (!AudioHub.hasSrc || AudioHub.busy || rwOver) Ep.Panel2 else Ep.Accent,
                                RoundedCornerShape(4.dp)
                            )
                            .epClickable(interactionSource = null, indication = null) {
                                if (AudioHub.hasSrc && !AudioHub.busy && !rwOver) {
                                    AudioHub.error = ""
                                    AudioHub.progress = 0
                                    AudioHub.onConvert?.invoke()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (AudioHub.busy) i18n("转换中…") else i18n("开始转换"),
                            color = if (!AudioHub.hasSrc || AudioHub.busy || rwOver) Ep.Sub else Ep.Bg,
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
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(name, color = if (on) Color.Black else Ep.Text, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(sub, color = if (on) Color.Black.copy(alpha = 0.75f) else Ep.Sub, fontSize = 7.5.sp)
    }
}

/** 游戏音效模式的小号等宽方钮(采样率/声道), 与码率按钮同款扁平样式. */
@Composable
private fun RowScope.AudioOptChip(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f).height(26.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (on) Color.Black else Ep.Text, fontSize = 9.5.sp)
    }
}
