package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 地图场景的显示设置: 背景/棋盘格/网格线/边界.
 * 由 MainActivity 注入原生与持久化; 全部只作用于地图编辑器.
 */
object MapViewPrefs {
    var bgColor by mutableIntStateOf(0xFF14181E.toInt())
    var borderOn by mutableStateOf(true)
    var borderColor by mutableIntStateOf(0xFFFF8A3Du.toInt())

    var chkOn by mutableStateOf(true)
    var chkCell by mutableIntStateOf(20)
    var chkA by mutableIntStateOf(0xFF34383Fu.toInt())
    var chkB by mutableIntStateOf(0xFF272B31u.toInt())

    // 单块网格线(按单个地块边界): 独立开关; 默认灰色
    var gridOn by mutableStateOf(true)
    // 可调整网格线: 独立开关; 网格大小(世界像素, 同棋盘格格子大小)可调
    var gridCustomOn by mutableStateOf(false)
    var gridCell by mutableIntStateOf(20)
    // 两种网格共用颜色/透明度/线宽; 默认灰色
    var gridColor by mutableIntStateOf(0xFF808080.toInt())
    var gridAlpha by mutableFloatStateOf(0.55f)
    var gridLineW by mutableFloatStateOf(1f)

    // 触发器小字标签: 总开关 + 各字段可选
    var trigLabelsOn by mutableStateOf(true)
    var trigShowName by mutableStateOf(true)
    var trigShowType by mutableStateOf(false)
    var trigShowProps by mutableStateOf(true)
    var trigShowXY by mutableStateOf(false)
    var trigShowPos by mutableStateOf(false)
    var persistLabels: ((Boolean, Boolean, Boolean, Boolean, Boolean, Boolean) -> Unit)? = null

    // (bg, borderOn, borderColor, chkOn, chkCell, chkA, chkB,
    //  gridOn, gridCustomOn, gridCell, gridColor, gridAlpha, gridLineW)
    var applyToEngine: ((Int, Boolean, Int, Boolean, Int, Int, Int,
                         Boolean, Boolean, Int, Int, Float, Float) -> Unit)? = null
    var persist: ((Int, Boolean, Int, Boolean, Int, Int, Int,
                   Boolean, Boolean, Int, Int, Float, Float) -> Unit)? = null

    fun push() {
        applyToEngine?.invoke(
            bgColor, borderOn, borderColor,
            chkOn, chkCell, chkA, chkB,
            gridOn, gridCustomOn, gridCell, gridColor, gridAlpha, gridLineW
        )
        persist?.invoke(
            bgColor, borderOn, borderColor,
            chkOn, chkCell, chkA, chkB,
            gridOn, gridCustomOn, gridCell, gridColor, gridAlpha, gridLineW
        )
    }

    fun pushLabels() {
        persistLabels?.invoke(trigLabelsOn, trigShowName, trigShowType,
                              trigShowProps, trigShowXY, trigShowPos)
    }

    fun setBg(c: Int) { bgColor = c; push() }
    fun setBorder(on: Boolean) { borderOn = on; push() }
    fun applyBorderColor(c: Int) { borderColor = c; push() }

    // 属性 setter 与 setXxx 方法的 JVM 签名相同; 用 JvmName 区分, Kotlin 调用名保持不变
    @JvmName("applyChkOn")
    fun setChkOn(on: Boolean) { chkOn = on; push() }
    @JvmName("applyChkCell")
    fun setChkCell(v: Int) { chkCell = v.coerceIn(2, 128); push() }
    @JvmName("applyChkA")
    fun setChkA(c: Int) { chkA = c; push() }
    @JvmName("applyChkB")
    fun setChkB(c: Int) { chkB = c; push() }

    @JvmName("applyGridOn")
    fun setGridOn(on: Boolean) { gridOn = on; push() }
    @JvmName("applyGridCustomOn")
    fun setGridCustomOn(on: Boolean) { gridCustomOn = on; push() }
    @JvmName("applyGridCell")
    fun setGridCell(v: Int) { gridCell = v.coerceIn(2, 128); push() }
    @JvmName("applyGridColor")
    fun setGridColor(c: Int) { gridColor = c; push() }
    @JvmName("applyGridAlpha")
    fun setGridAlpha(a: Float) { gridAlpha = a.coerceIn(0.05f, 1f); push() }
    @JvmName("applyGridLineW")
    fun setGridLineW(w: Float) { gridLineW = w.coerceIn(0.5f, 4f); push() }

    fun resetMapDefaults() {
        bgColor = 0xFF14181E.toInt()
        borderOn = true
        borderColor = 0xFFFF8A3Du.toInt()
        chkOn = true
        chkCell = 20
        chkA = 0xFF34383Fu.toInt()
        chkB = 0xFF272B31u.toInt()
        gridOn = true
        gridCustomOn = false
        gridCell = 20
        gridColor = 0xFF808080.toInt()
        gridAlpha = 0.55f
        gridLineW = 1f
        push()
    }
}
