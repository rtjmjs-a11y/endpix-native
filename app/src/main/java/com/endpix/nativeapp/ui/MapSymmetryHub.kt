package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 地图对称绘制状态(全局, 持久化由 MainActivity 读写 prefs).
 *  - on: 是否启用对称绘制
 *  - mode: 2=2对称(沿一条对称轴左右镜像, 共2份), 4=4对称(沿两条互相垂直的对称轴镜像, 共4份)
 *  - angle: 对称轴旋转角度 0..180 度; 0°=竖直对称轴(左右镜像), 顺时针增大
 */
object MapSymmetryHub {
    var on by mutableStateOf(false)
    var mode by mutableIntStateOf(2)
    var angle by mutableFloatStateOf(0f)
    var showPanel by mutableStateOf(false)

    // (on, mode, angle) → 原生引擎 & prefs
    var applyToEngine: ((Boolean, Int, Float) -> Unit)? = null
    var persist: ((Boolean, Int, Float) -> Unit)? = null

    fun push() {
        applyToEngine?.invoke(on, mode, angle)
        persist?.invoke(on, mode, angle)
    }

    @JvmName("applySymOn")
    fun setOn(v: Boolean) {
        if (on == v) return
        on = v
        push()
    }

    @JvmName("applySymMode")
    fun setMode(m: Int) {
        val v = if (m == 4) 4 else 2
        if (mode == v) return
        mode = v
        push()
    }

    @JvmName("applySymAngle")
    fun setAngle(a: Float) {
        val v = a.coerceIn(0f, 180f)
        if (kotlin.math.abs(angle - v) < 0.01f) return
        angle = v
        push()
    }

    /** 对称轴方向角(弧度, 以向下为0°? 见 MapSymmetryUi 注释): 第一条轴=竖直顺时针旋转 angle. */
    fun axisRadians(): Float = Math.toRadians(90.0 + angle.toDouble()).toFloat()
}
