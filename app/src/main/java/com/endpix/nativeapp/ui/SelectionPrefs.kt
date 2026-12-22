package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.jvm.JvmName

/**
 * 框选手势参数:
 * - 「选区内长按裁剪」的触发时长: 默认 1000ms, 可调 200..3000ms (设置里用 SetCycle 循环选项)。
 * - 选区放大镜开关(默认开)。
 */
object SelectionPrefs {
    var holdMs by mutableIntStateOf(1000)
    var onHoldMs: (Int) -> Unit = {}

    var magnifier by mutableStateOf(true)
    var onMagnifier: (Boolean) -> Unit = {}

    // 选区抓取(自动框选): 开启后每次框选/套索松手自动收紧到选区内像素最大范围
    var autoGrab by mutableStateOf(false)
    var onAutoGrab: (Boolean) -> Unit = {}

    fun set(ms: Int) {
        val v = ms.coerceIn(200, 3000)
        holdMs = v
        onHoldMs(v)
    }

    // 属性 setter 在 JVM 上也叫 setMagnifier(Boolean), 用 @JvmName 避开平台签名冲突
    @JvmName("applyMagnifier")
    fun setMagnifier(on: Boolean) {
        if (magnifier == on) return
        magnifier = on
        onMagnifier(on)
    }

    @JvmName("applyAutoGrab")
    fun setAutoGrab(on: Boolean) {
        if (autoGrab == on) return
        autoGrab = on
        onAutoGrab(on)
    }
}
