package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 画布视口 → Compose(标尺用). MainActivity 注入, 返回 [zoom,panX,panY,vw,vh,inL,inT]. */
object CanvasInput {
    var getView: (() -> FloatArray?)? = null
}

/**
 * 画布/地图边缘坐标标尺.
 * step=0 自动按缩放选 1/2/5×10^k 间隔; >0 固定间隔(太密时自动乘 2/5 保持可读).
 * 单位: 画布=像素, 地图=格(瓦片). 原点固定在地图/画布左上角 (0,0).
 */
object RulerPrefs {
    var on by mutableStateOf(true)
    var step by mutableIntStateOf(100)
    var persist: ((Boolean, Int) -> Unit)? = null

    fun push() { persist?.invoke(on, step) }

    fun changeOn(v: Boolean) { on = v; push() }
    fun changeStep(v: Int) { step = v.coerceIn(100, 100000); push() }
}
