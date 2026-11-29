package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 触摸输入参数。
 * ignoreExtra: 绘制防误触——笔画已经画起来后落下的第二根手指(手掌/误触)不再进入捏合缩放,
 * 继续用第一根手指画。默认开启; 想用"一指按住+另一指滑动"的锚定捏合可关闭。
 */
object TouchPrefs {
    var ignoreExtra by mutableStateOf(true)
    var onIgnoreExtra: (Boolean) -> Unit = {}

    fun update(v: Boolean) {
        ignoreExtra = v
        onIgnoreExtra(v)
    }
}
