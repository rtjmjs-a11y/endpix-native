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
 * 画布/地图边缘坐标标尺设置.
 * 画布和地图各自独立: 开关 / 间隔 / 向内或向外. 互不影响.
 * 间隔可手动输入(1..100000); 单位为画布像素 / 地图格.
 * 原点固定在地图/画布左上角 (0,0).
 */
object RulerPrefs {
    var canvasOn by mutableStateOf(true)
    var canvasStep by mutableIntStateOf(100)
    var canvasOut by mutableStateOf(false)

    var mapOn by mutableStateOf(true)
    var mapStep by mutableIntStateOf(100)
    var mapOut by mutableStateOf(false)

    var persist: (() -> Unit)? = null

    fun on(map: Boolean): Boolean = if (map) mapOn else canvasOn
    fun step(map: Boolean): Int = if (map) mapStep else canvasStep
    fun outward(map: Boolean): Boolean = if (map) mapOut else canvasOut

    fun changeOn(map: Boolean, v: Boolean) {
        if (map) mapOn = v else canvasOn = v
        persist?.invoke()
    }

    fun changeStep(map: Boolean, v: Int) {
        val c = v.coerceIn(1, 100000)
        if (map) mapStep = c else canvasStep = c
        persist?.invoke()
    }

    fun changeOutward(map: Boolean, v: Boolean) {
        if (map) mapOut = v else canvasOut = v
        persist?.invoke()
    }
}
