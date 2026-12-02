package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 地图场景的显示设置(背景色/地图边界); 由 MainActivity 注入原生与持久化. */
object MapViewPrefs {
    var bgColor by mutableIntStateOf(0xFF14181E.toInt())
    var borderOn by mutableStateOf(true)
    var borderColor by mutableIntStateOf(0xFFFF8A3D.toInt())
    var applyToEngine: ((Int, Boolean, Int) -> Unit)? = null
    var persist: ((Int, Boolean, Int) -> Unit)? = null

    fun setBg(c: Int) {
        bgColor = c
        applyToEngine?.invoke(bgColor, borderOn, borderColor)
        persist?.invoke(bgColor, borderOn, borderColor)
    }
    fun setBorder(on: Boolean) {
        borderOn = on
        applyToEngine?.invoke(bgColor, borderOn, borderColor)
        persist?.invoke(bgColor, borderOn, borderColor)
    }
    fun applyBorderColor(c: Int) {
        borderColor = c
        applyToEngine?.invoke(bgColor, borderOn, borderColor)
        persist?.invoke(bgColor, borderOn, borderColor)
    }
}
