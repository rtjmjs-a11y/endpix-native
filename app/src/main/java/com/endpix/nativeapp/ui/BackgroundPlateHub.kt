package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 一个场景(画布/地图)的背景板状态: 图像 + 缩放/偏移/不透明度. */
class BackgroundPlateState {
    var on by mutableStateOf(false)
    var opacity by mutableFloatStateOf(0.65f)
    var scale by mutableFloatStateOf(1f)
    var offX by mutableFloatStateOf(0f)   // 相对居中的画布像素偏移
    var offY by mutableFloatStateOf(0f)
    var bitmap by mutableStateOf<Bitmap?>(null)
}

/**
 * 背景板: 画在画布/地图内容下方、背景色/棋盘之上的一张图(不盖住已画内容, 不参与导出).
 * 画布和地图各一套状态; 图像上传与参数由 MainActivity 注入.
 */
object BackgroundPlateHub {
    val canvasState = BackgroundPlateState()
    val mapState = BackgroundPlateState()

    var open by mutableStateOf(false)
    var editingMap by mutableStateOf(false)
    var contentW by mutableIntStateOf(0)
    var contentH by mutableIntStateOf(0)

    /** 选择图像(参数=是否地图场景); MainActivity 打开系统选图. */
    var onPick: ((Boolean) -> Unit)? = null
    /** 参数变化时推给原生; 参数=是否地图场景. */
    var apply: ((Boolean) -> Unit)? = null

    fun state(map: Boolean): BackgroundPlateState = if (map) mapState else canvasState

    fun show(map: Boolean, cw: Int, ch: Int) {
        editingMap = map
        contentW = cw.coerceAtLeast(1)
        contentH = ch.coerceAtLeast(1)
        open = true
    }

    fun push() { apply?.invoke(editingMap) }
}
