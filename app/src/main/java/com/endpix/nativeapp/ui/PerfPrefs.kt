package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 性能开关。默认关 = 稳定优先(原生走通用合成路径)。
 * extreme = 只在确实需要极限性能时手动打开: 启用快速合成/单层 mip 快路。
 */
object PerfPrefs {
    var extreme by mutableStateOf(false)
    var onExtreme: (Boolean) -> Unit = {}

    fun update(v: Boolean) {
        extreme = v
        onExtreme(v)
    }
}
