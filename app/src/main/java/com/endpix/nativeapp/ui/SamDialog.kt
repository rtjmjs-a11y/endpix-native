package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

/**
 * SAM 复古语音对话框: 文本 + 预设 + 音轨(标准/女声) + 4 个参数(音高/速度/嘴型/喉音)
 * + 导出格式(OGG/WAV) + 播放/保存。内容区可纵向滚动, 小屏也能滚到按钮。
 * 合成引擎是本地 SAM(Software Automatic Mouth, 22050Hz 8-bit), 离线可用;
 * 中文按拼音+声调近似, 数字按中文读法, 输入长度不限。
 */
@Composable
fun SamDialog() {
    if (!SamHub.open || !FeatureGate.SAM_VOICE) return
    Dialog(
        onDismissRequest = { SamHub.open = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(340.dp).heightIn(max = 600.dp)
                    .background(Ep.Panel, RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("SAM 语音"), color = Ep.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text("✕", color = Ep.Sub, fontSize = 15.sp,
                        modifier = Modifier.clickable(interactionSource = null, indication = null) {
                            SamHub.onStop?.invoke()
                            SamHub.open = false
                        }.padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Text(i18n("复古机器人语音（本地合成；中文按拼音+声调，数字读中文，长度不限）"), color = Ep.Sub, fontSize = 8.5.sp)
                Spacer(Modifier.height(8.dp))
                // 文本框
                Box(
                    Modifier.fillMaxWidth().height(92.dp)
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp)).padding(8.dp)
                ) {
                    BasicTextField(
                        value = SamHub.text,
                        onValueChange = { v -> SamHub.text = v },
                        textStyle = TextStyle(color = Ep.Text, fontSize = 11.sp),
                        cursorBrush = SolidColor(Ep.Accent),
                        modifier = Modifier.fillMaxSize()
                    )
                    if (SamHub.text.isEmpty()) {
                        Text(i18n("输入中文 / 英文文本…"), color = Ep.Sub, fontSize = 11.sp)
                    }
                }
                Text(i18n("共 ${SamHub.text.length} 字", "${SamHub.text.length} characters",
                    "Total ${SamHub.text.length} karakter"), color = Ep.Sub, fontSize = 8.sp,
                    modifier = Modifier.align(Alignment.End))
                // 预设
                Spacer(Modifier.height(4.dp))
                Text(i18n("预设"), color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.height(3.dp))
                SamHub.presets.chunked(4).forEachIndexed { rowIdx, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEachIndexed { colIdx, p ->
                            val i = rowIdx * 4 + colIdx
                            val on = SamHub.preset == i
                            Box(
                                Modifier.weight(1f).height(22.dp)
                                    .background(if (on) Ep.Accent else Ep.Panel2, RoundedCornerShape(3.dp))
                                    .border(1.dp, if (on) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
                                    .clickable(interactionSource = null, indication = null) {
                                        SamHub.applyPreset(i)
                                        SamHub.onTune?.invoke()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(p.name, color = if (on) Ep.Bg else Ep.Text, fontSize = 7.5.sp,
                                    maxLines = 1, softWrap = false)
                            }
                        }
                        // 最后一行不足 4 个补空位, 保持列宽
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(3.dp))
                }
                Spacer(Modifier.height(2.dp))
                // 音轨(女声 = 基频/共振峰整体上移)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("音轨"), color = Ep.Sub, fontSize = 9.sp)
                    Spacer(Modifier.weight(1f))
                    Text(i18n("女声：基频/共振峰上移"), color = Ep.Sub, fontSize = 7.sp,
                        maxLines = 1, softWrap = false)
                }
                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SamChoice(i18n("标准"), null, SamHub.voiceTrack == 0, 24.dp) {
                        if (SamHub.voiceTrack != 0) {
                            SamHub.voiceTrack = 0
                            SamHub.onTune?.invoke()
                        }
                    }
                    SamChoice(i18n("女声"), null, SamHub.voiceTrack == 1, 24.dp) {
                        if (SamHub.voiceTrack != 1) {
                            SamHub.voiceTrack = 1
                            SamHub.onTune?.invoke()
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                SamSlider(i18n("音高"), SamHub.pitch, 0..255) {
                    SamHub.pitch = it; SamHub.preset = -1; SamHub.onTune?.invoke()
                }
                SamSlider(i18n("速度"), SamHub.speed, 0..255) {
                    SamHub.speed = it; SamHub.preset = -1; SamHub.onTune?.invoke()
                }
                SamSlider(i18n("嘴型"), SamHub.mouth, 0..255) {
                    SamHub.mouth = it; SamHub.preset = -1; SamHub.onTune?.invoke()
                }
                SamSlider(i18n("喉音"), SamHub.throat, 0..255) {
                    SamHub.throat = it; SamHub.preset = -1; SamHub.onTune?.invoke()
                }
                if (SamHub.error.isNotEmpty()) {
                    Text(SamHub.error, color = Color(0xFFE07070), fontSize = 9.sp,
                        modifier = Modifier.padding(top = 3.dp))
                }
                Spacer(Modifier.height(4.dp))
                // 导出格式(只影响保存, 不触发动态合成)
                Text(i18n("导出格式"), color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SamChoice("OGG", i18n("Opus 高压缩"), SamHub.outFormat == "OGG", 34.dp) {
                        SamHub.outFormat = "OGG"
                    }
                    SamChoice("WAV", i18n("无损 PCM16"), SamHub.outFormat == "WAV", 34.dp) {
                        SamHub.outFormat = "WAV"
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.weight(1.2f).height(32.dp)
                            .background(if (SamHub.busy) Ep.Panel2 else Ep.Accent, RoundedCornerShape(4.dp))
                            .clickable(enabled = !SamHub.busy) {
                                if (SamHub.playing) SamHub.onStop?.invoke()
                                else SamHub.onPlay?.invoke()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            when {
                                SamHub.busy -> i18n("合成中…")
                                SamHub.playing -> i18n("停止")
                                else -> i18n("播放")
                            },
                            color = if (SamHub.busy) Ep.Sub else Ep.Bg, fontSize = 11.sp
                        )
                    }
                    Box(
                        Modifier.weight(1f).height(32.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .clickable(enabled = !SamHub.busy) { SamHub.onSave?.invoke() },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("保存 ${SamHub.outFormat}", "Save ${SamHub.outFormat}",
                        "Simpan ${SamHub.outFormat}"), color = Ep.Text, fontSize = 10.sp) }
                    Box(
                        Modifier.weight(0.8f).height(32.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .clickable(interactionSource = null, indication = null) {
                                SamHub.onStop?.invoke()
                                SamHub.open = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("关闭", "Close", "Tutup"), color = Ep.Text, fontSize = 10.sp) }
                }
                Spacer(Modifier.height(6.dp))
                Text(i18n("SAM © 1982 Don't Ask Software / SoftVoice；C 版移植 S. Macke。仅供非商业使用。"),
                    color = Ep.Sub, fontSize = 7.sp, lineHeight = 9.sp)
            }
        }
    }
}

@Composable
private fun SamSlider(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    var width by remember { mutableIntStateOf(1) }
    val frac = ((value - range.start).toFloat() /
        (range.endInclusive - range.start).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    Row(Modifier.fillMaxWidth().height(26.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(30.dp))
        Box(
            Modifier.weight(1f).height(22.dp)
                .onSizeChanged { width = it.width.coerceAtLeast(1) }
                .pointerInput(range) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        fun set(x: Float) {
                            val f = (x / width.toFloat()).coerceIn(0f, 1f)
                            onChange(range.start +
                                ((range.endInclusive - range.start) * f).roundToInt())
                        }
                        set(down.position.x)
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.pressed } ?: break
                            set(ch.position.x)
                            ch.consume()
                        }
                    }
                }
        ) {
            Canvas(Modifier.fillMaxSize().padding(horizontal = 1.dp)) {
                val cy = size.height * 0.5f
                val cr = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
                drawRoundRect(Ep.Panel2, Offset(0f, cy - 2.dp.toPx()),
                    Size(size.width, 4.dp.toPx()), cr)
                drawRoundRect(Ep.Accent, Offset(0f, cy - 2.dp.toPx()),
                    Size(size.width * frac, 4.dp.toPx()), cr)
                drawCircle(Color.White, 6.dp.toPx(),
                    Offset(size.width * frac, cy))
            }
        }
        Spacer(Modifier.width(6.dp))
        Text("$value", color = Ep.Accent, fontSize = 9.sp, textAlign = TextAlign.End,
            modifier = Modifier.width(28.dp))
    }
}

/**
 * 扁平等宽分段按钮(需在 Row 内调用): 主标签 + 可选第二行小字。
 * 选中蓝底深字, 未选中 Panel2 底 + 1dp 描边, 与预设按钮同风格。
 */
@Composable
private fun RowScope.SamChoice(
    label: String,
    sub: String?,
    selected: Boolean,
    height: Dp,
    onClick: () -> Unit
) {
    Box(
        Modifier.weight(1f).height(height)
            .background(if (selected) Ep.Accent else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
            .clickable(interactionSource = null, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Text(label, color = if (selected) Ep.Bg else Ep.Text, fontSize = 9.sp,
                lineHeight = 11.sp, maxLines = 1, softWrap = false)
            if (sub != null) {
                Text(sub, color = if (selected) Ep.Bg.copy(alpha = 0.72f) else Ep.Sub,
                    fontSize = 7.sp, lineHeight = 9.sp, maxLines = 1, softWrap = false)
            }
        }
    }
}
