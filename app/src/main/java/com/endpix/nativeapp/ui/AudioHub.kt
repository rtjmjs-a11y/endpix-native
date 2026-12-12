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

    // 输出设置
    var outFormat by mutableStateOf("OGG")     // "OGG" / "WAV"
    var oggKbps by mutableStateOf(192)         // Opus 目标码率

    // 游戏音效导出模式: Android 单条解码 PCM16 上限约 1,000,000 字节
    var rwMode by mutableStateOf(false)
    var rwSampleRate by mutableIntStateOf(44100) // WAV 目标采样率; OGG 固定 48k
    var rwChannels by mutableIntStateOf(1)       // 1=单声道 2=立体声
    val rwLimitBytes = 1_000_000L

    /** 当前游戏音效输出配置下每秒解码 PCM 字节数. */
    fun rwBytesPerSecond(): Long {
        val rate = if (outFormat == "OGG") 48000 else rwSampleRate
        return rate.toLong() * rwChannels.coerceIn(1, 2) * 2L
    }

    fun rwPcmBytes(): Long {
        if (durationMs <= 0) return 0
        return durationMs * rwBytesPerSecond() / 1000L
    }

    fun rwMaxDurationMs(): Long {
        val perSec = rwBytesPerSecond()
        return if (perSec <= 0) 0 else rwLimitBytes * 1000L / perSec
    }

    fun rwOverLimit(): Boolean = durationMs > 0 && rwPcmBytes() > rwLimitBytes

    var onPick: (() -> Unit)? = null
    var onConvert: (() -> Unit)? = null

    fun describeSource(): String {
        if (!hasSrc) return i18n("未选择音频文件")
        val sr = if (sampleRate > 0) "${sampleRate}Hz" else "?Hz"
        val ch = when (channels) {
            1 -> i18n("单声道")
            2 -> i18n("立体声")
            else -> if (channels > 0) i18n("${channels}声道", "${channels}ch", "${channels} kanal") else i18n("?声道")
        }
        val dur = durationMs / 1000
        val durTxt = if (durationMs > 0) "%d:%02d".format(dur / 60, dur % 60) else "--:--"
        val br = if (bitrateKbps > 0) " · ${bitrateKbps}kbps" else ""
        return "$sr · $ch · $durTxt$br"
    }
}
