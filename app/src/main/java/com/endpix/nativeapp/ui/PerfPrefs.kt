package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 性能开关。默认关 = 稳定优先(原生走通用合成路径)。
 * extreme = 快速合成/单层 mip 快路, 默认开(16384² 实测: 画笔 43-62fps, 关掉只有 13-20fps)。
 * 关掉 = 通用合成, 只在排查画面问题时用。
 */
object PerfPrefs {
    var extreme by mutableStateOf(true)
    var onExtreme: (Boolean) -> Unit = {}

    fun update(v: Boolean) {
        extreme = v
        onExtreme(v)
    }
}
