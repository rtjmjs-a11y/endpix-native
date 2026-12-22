package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 音效转换器的全局状态与回调(MainActivity 注入选择/转换动作, 对话框只读写状态)。
 * 输入按文件头探测真实格式, 扩展名不符也能纠正后再转; 导出 OGG(Opus) / WAV(PCM 16bit)。
 */
object AudioHub {
    var open by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var progress by mutableStateOf(0)          // 0..100
    var error by mutableStateOf("")

    // 源文件(探测结果)。srcUri 必须放全局: SAF 选择/另存会让 Activity 重建, 普通字段会丢
    var srcUri: android.net.Uri? = null
    var srcName by mutableStateOf("")
    var hasSrc by mutableStateOf(false)
    var srcContainer by mutableStateOf("")     // 实际容器, 如 OGG / MP3 / WAV
    var srcCodec by mutableStateOf("")         // 实际编码, 如 Opus / Vorbis / AAC
    var srcExt by mutableStateOf("")           // 原扩展名(不含点)
    var srcMismatch by mutableStateOf(false)   // 扩展名与实际格式不符
    var sampleRate by mutableStateOf(0)
    var channels by mutableStateOf(0)
    var durationMs by mutableStateOf(0L)
    var bitrateKbps by mutableStateOf(0)

    // 输出设置(通用音效转换, 不做游戏/RW 特定化)
    var outFormat by mutableStateOf("OGG")     // "OGG" / "WAV"
    var oggKbps by mutableIntStateOf(24)       // Opus 目标码率(默认最强压缩 24kbps)
    var oggMono by mutableStateOf(true)        // 最强压缩强制单声道; 其余档位保持源声道

    var onPick: (() -> Unit)? = null
    var onConvert: (() -> Unit)? = null

    fun describeSource(): String {
        if (!hasSrc) return i18n("未选择音频文件")
        val sr = if (sampleRate > 0) "${sampleRate}Hz" else "?Hz"
        val ch = when (channels) {
            1 -> i18n("单声道")
            2 -> i18n("立体声")
            else -> if (channels > 0) i18n("${channels}声道", "${channels}ch", "${channels} kanal", "${channels}ч") else i18n("?声道")
        }
        val dur = durationMs / 1000
        val durTxt = if (durationMs > 0) "%d:%02d".format(dur / 60, dur % 60) else "--:--"
        val br = if (bitrateKbps > 0) " · ${bitrateKbps}kbps" else ""
        return "$sr · $ch · $durTxt$br"
    }
}
