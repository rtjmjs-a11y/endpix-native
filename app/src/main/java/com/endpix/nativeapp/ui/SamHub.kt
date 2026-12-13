package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** SAM 复古语音的一个预设(pitch/speed/mouth/throat, 与 sam-tts 的预设一致). */
data class SamPreset(val name: String, val pitch: Int, val speed: Int, val mouth: Int, val throat: Int)

/**
 * SAM 语音(SAM 复古 TTS)的全局状态与回调。
 * 合成/播放/保存由 MainActivity 注入, 对话框只读写状态。
 */
object SamHub {
    var open by mutableStateOf(false)
    var text by mutableStateOf(i18n("你好，我是萨姆。Hello, I am Sam."))
    var pitch by mutableIntStateOf(64)
    var speed by mutableIntStateOf(72)
    var mouth by mutableIntStateOf(128)
    var throat by mutableIntStateOf(128)
    var preset by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var error by mutableStateOf("")
    // 导出格式: "OGG"(Opus 高压缩) / "WAV"(无损 PCM16)
    var outFormat by mutableStateOf("WAV")
    // 合成音轨: 0=标准 SAM, 1=女声(基频/共振峰整体上移)
    var voiceTrack by mutableIntStateOf(0)

    /** 滑动条/预设/音轨变化时通知 MainActivity 做防抖动态合成. */
    var onTune: (() -> Unit)? = null

    val presets = listOf(
        SamPreset("Microsoft Sam", 64, 72, 128, 128),
        SamPreset("Mike", 54, 78, 120, 112),
        SamPreset("Mary", 82, 76, 150, 145),
        SamPreset("BonziBUDDY", 72, 92, 175, 165),
        // 女声预设: SAM 的 pitch 是声门周期(越大越低), 54/48 对应约 210/240Hz 基频;
        // 女声轨道会再把周期压到 42..58 并 1.18 重采样抬共振峰.
        SamPreset(i18n("女声 1"), 54, 82, 145, 140),
        SamPreset(i18n("女声 2"), 48, 86, 155, 150),
        SamPreset(i18n("男声 1"), 56, 82, 116, 112),
        SamPreset(i18n("男声 2"), 48, 74, 110, 105),
        SamPreset(i18n("男声 3"), 60, 88, 130, 118),
        SamPreset(i18n("男声 4"), 52, 64, 118, 108),
        SamPreset(i18n("男声 5"), 66, 96, 138, 122),
    )

    fun applyPreset(i: Int) {
        val p = presets.getOrNull(i) ?: return
        preset = i
        pitch = p.pitch
        speed = p.speed
        mouth = p.mouth
        throat = p.throat
    }

    var onPlay: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null
    var onSave: (() -> Unit)? = null
}
