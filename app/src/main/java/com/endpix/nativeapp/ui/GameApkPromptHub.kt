package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 打开地图缺少原版安装包、自动搜索也未找到时的提示框状态.
 * 由 MainActivity 在加载失败时 show; 用户可选「手动添加安装包」或「重新自动搜索」.
 */
object GameApkPromptHub {
    var visible by mutableStateOf(false)
    var message by mutableStateOf("")
    var onManual: (() -> Unit)? = null
    var onRetryAuto: (() -> Unit)? = null
    var onDismiss: (() -> Unit)? = null

    fun show(
        message: String,
        onManual: () -> Unit,
        onRetryAuto: () -> Unit,
        onDismiss: (() -> Unit)? = null,
    ) {
        this.message = message
        this.onManual = onManual
        this.onRetryAuto = onRetryAuto
        this.onDismiss = onDismiss
        visible = true
    }

    fun hide() {
        visible = false
    }
}
