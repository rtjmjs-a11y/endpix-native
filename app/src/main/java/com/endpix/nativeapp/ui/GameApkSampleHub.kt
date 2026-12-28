package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 设置 →「游戏安装包」状态: 原版 Rusted Warfare 安装包样品的自动搜索/手动添加/结果提示.
 * MainActivity 注入回调并在后台线程完成后更新 busy/status; rev 变化时设置页重新读取当前样品.
 */
object GameApkSampleHub {
    var rev by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    var statusError by mutableStateOf(false)
    var onPickManual: (() -> Unit)? = null
    var onAutoSearch: (() -> Unit)? = null

    fun bump() { rev++ }

    fun setBusy(message: String) {
        busy = true
        status = message
        statusError = false
    }

    fun setResult(message: String, error: Boolean = false) {
        busy = false
        status = message
        statusError = error
    }
}
