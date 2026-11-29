package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 快速合成开关(设置里显示为「快速合成」)。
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
