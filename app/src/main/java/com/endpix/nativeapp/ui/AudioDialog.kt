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
 * 音效转换器(通用): 选择任意音频 → 按文件头探测真实格式(扩展名不符自动纠正) →
 * 导出 OGG(Opus, 含最强压缩档位) / WAV(PCM16 无损)。
 * 转换在 MainActivity 后台线程执行, 这里只显示状态/进度。
 */
@Composable
fun AudioDialog() {
    if (!AudioHub.open) return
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
                    EpIcon(36, Ep.DangerSoft, modifier = Modifier.epClickable(interactionSource = null, indication = null) {
                            if (!AudioHub.busy) AudioHub.open = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp), size = 16.dp)
                }
                Text(i18n("任意音频自动识别真实格式；扩展名不符也能自纠正后转换"), color = Ep.Sub, fontSize = 8.5.sp)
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
                                    "Format aktual $srcContainerText · $srcCodecText", "Фактический формат $srcContainerText · $srcCodecText"),
                                color = Ep.Accent, fontSize = 9.sp
                            )
                            Text(AudioHub.describeSource(), color = Ep.Sub, fontSize = 8.5.sp)
                            if (AudioHub.srcMismatch) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    i18n("扩展名 .${AudioHub.srcExt} 与实际格式不符，将按 $srcContainerText 纠正转换",
                                        "Extension .${AudioHub.srcExt} does not match the actual format; converting as $srcContainerText",
                                        "Ekstensi .${AudioHub.srcExt} tidak sesuai format aktual; mengonversi sebagai $srcContainerText", "Расширение .${AudioHub.srcExt} не соответствует фактическому формату; конвертация как $srcContainerText"),
                                    color = Color(0xFFE0A050), fontSize = 8.sp
                                )
                            }
                        } else {
                            Spacer(Modifier.height(2.dp))
                            Text(i18n("支持 MP3 / M4A / AAC / FLAC / OGG / WAV / AIFF / AMR 等任意音频"), color = Ep.Sub, fontSize = 8.sp)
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
                Text(i18n("导出格式"), color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AudioFmtChip("OGG", i18n("Opus · 最强压缩"), AudioHub.outFormat == "OGG") {
                        if (!AudioHub.busy) AudioHub.outFormat = "OGG"
                    }
                    AudioFmtChip("WAV", i18n("无损 PCM16"), AudioHub.outFormat == "WAV") {
                        if (!AudioHub.busy) AudioHub.outFormat = "WAV"
                    }
                }
                if (AudioHub.outFormat == "OGG") {
                    Spacer(Modifier.height(8.dp))
                    Text(i18n("音效压缩（越低压缩越强）"), color = Ep.Sub, fontSize = 9.sp)
                    Spacer(Modifier.height(3.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            Triple("最强压缩", 24, true),
                            Triple("高压缩", 64, false),
                            Triple("均衡", 128, false),
                            Triple("高音质", 192, false),
                            Triple("极致", 320, false),
                        ).forEach { (label, kbps, mono) ->
                            val on = AudioHub.oggKbps == kbps && AudioHub.oggMono == mono
                            AudioOptChip(i18n(label), on) {
                                if (!AudioHub.busy) {
                                    AudioHub.oggKbps = kbps
                                    AudioHub.oggMono = mono
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    val chTxt = if (AudioHub.oggMono) i18n("单声道") else i18n("保持源声道")
                    Text(
                        i18n("Opus ${AudioHub.oggKbps}kbps · $chTxt · 48kHz · OGG 容器", "Opus ${AudioHub.oggKbps}kbps · $chTxt · 48kHz · OGG container", "Opus ${AudioHub.oggKbps}kbps · $chTxt · 48kHz · wadah OGG", "Opus ${AudioHub.oggKbps}кбит/с · $chTxt · 48кГц · контейнер OGG"),
                        color = Ep.Sub, fontSize = 8.sp
                    )
                    if (AudioHub.hasSrc && AudioHub.durationMs > 0) {
                        val kb = AudioHub.durationMs * AudioHub.oggKbps / 8.0 / 1024.0
                        Spacer(Modifier.height(2.dp))
                        Text(
                            i18n("预计 OGG 大小约 ${"%.1f".format(kb)} KB", "Estimated OGG size is approximately ${"%.1f".format(kb)} KB", "Perkiraan ukuran OGG kira-kira ${"%.1f".format(kb)} KB", "Предполагаемый размер OGG составляет примерно ${"%.1f".format(kb)} КБ."),
                            color = Ep.Accent, fontSize = 8.sp
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        i18n("最强压缩 = Opus 24kbps 单声道，体积最小且保持可用音效质量"),
                        color = Ep.Sub, fontSize = 8.sp
                    )
                } else {
                    Spacer(Modifier.height(6.dp))
                    Text(i18n("WAV 保留源采样率/声道，无损 PCM16、体积最大；需要压缩请选 OGG"), color = Ep.Sub, fontSize = 8.sp)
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
                    Text(i18n("转换中 $p%", "Converting $p%", "Mengonversi $p%", "Конвертация $p%"), color = Ep.Sub, fontSize = 8.5.sp)
                }
                if (AudioHub.error.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(AudioHub.error, color = Color(0xFFE07070), fontSize = 8.5.sp)
                }

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.weight(1f).height(32.dp)
                            .background(Ep.Danger.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Danger, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                if (!AudioHub.busy) AudioHub.open = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("关闭", "Close", "Tutup", "Закрывать"), color = Ep.DangerSoft, fontSize = 11.sp) }
                    Box(
                        Modifier.weight(1f).height(32.dp)
                            .background(
                                if (!AudioHub.hasSrc || AudioHub.busy) Ep.Panel2 else Ep.Accent,
                                RoundedCornerShape(4.dp)
                            )
                            .epClickable(interactionSource = null, indication = null) {
                                if (AudioHub.hasSrc && !AudioHub.busy) {
                                    AudioHub.error = ""
                                    AudioHub.progress = 0
                                    AudioHub.onConvert?.invoke()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (AudioHub.busy) i18n("转换中…") else i18n("开始转换"),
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

/** 音效压缩档位的小号等宽方钮, 扁平样式. */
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
