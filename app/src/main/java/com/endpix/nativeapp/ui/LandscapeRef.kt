package com.endpix.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import android.os.Handler
import android.os.Looper

/**
 * 横屏模式额外图片层: 在画布上方显示一张可缩放/旋转/拖动的图片(参考/临摹用).
 * 状态放全局 object: MainScreen 已贴 JVM 64K, 不再给 MainScreen/LandscapeScreen 加参数.
 * 图片选择/持久化由 MainActivity 接入(prefs landscapeRefOn + files/landscape_image.png).
 */
object LandscapeRefHub {
    var visible by mutableStateOf(false)
    // 固定图片: 图片保持显示但不接收触摸(不再妨碍屏幕操作)
    var pinned by mutableStateOf(false)
    var persistPinned: ((Boolean) -> Unit)? = null
    var bitmap by mutableStateOf<ImageBitmap?>(null)
    // 变换(缩放/旋转/位置)落盘: 每次修改 250ms 防抖持久化, 横屏进出/重启不再重置
    private val scaleState = mutableFloatStateOf(1f)
    private val rotState = mutableFloatStateOf(0f)
    private val offXState = mutableFloatStateOf(0f)
    private val offYState = mutableFloatStateOf(0f)
    var scale: Float
        get() = scaleState.floatValue
        set(v) {
            if (scaleState.floatValue != v) { scaleState.floatValue = v; schedulePersist() }
        }
    var rotation: Float   // 角度, 可连续旋转; 显示时按 360 归一
        get() = rotState.floatValue
        set(v) {
            if (rotState.floatValue != v) { rotState.floatValue = v; schedulePersist() }
        }
    var offsetX: Float
        get() = offXState.floatValue
        set(v) {
            if (offXState.floatValue != v) { offXState.floatValue = v; schedulePersist() }
        }
    var offsetY: Float
        get() = offYState.floatValue
        set(v) {
            if (offYState.floatValue != v) { offYState.floatValue = v; schedulePersist() }
        }
    var persistTransform: ((Float, Float, Float, Float) -> Unit)? = null
    private val persistHandler = Handler(Looper.getMainLooper())
    private val persistRunnable = Runnable {
        persistTransform?.invoke(scaleState.floatValue, rotState.floatValue,
            offXState.floatValue, offYState.floatValue)
    }

    private fun schedulePersist() {
        persistHandler.removeCallbacks(persistRunnable)
        persistHandler.postDelayed(persistRunnable, 250L)
    }

    /** 立即把当前变换写盘(退后台/退出横屏前调用, 避免防抖窗口内被杀丢状态). */
    fun flushPersist() {
        persistHandler.removeCallbacks(persistRunnable)
        persistRunnable.run()
    }

    /** 启动时从 prefs 恢复变换, 不触发再次写盘. */
    fun restoreTransform(sc: Float, rot: Float, ox: Float, oy: Float) {
        scaleState.floatValue = sc
        rotState.floatValue = rot
        offXState.floatValue = ox
        offYState.floatValue = oy
    }
    // 系统截屏时临时隐藏横屏菜单/☰, 让截图干净; 1.5s 后自动恢复
    var chromeHidden by mutableStateOf(false)
    private val uiHandler = Handler(Looper.getMainLooper())
    private val restoreChrome = Runnable { chromeHidden = false }
    var pick: () -> Unit = {}
    var persistVisible: ((Boolean) -> Unit)? = null
    // 横屏单指拖屏幕(图片外区域): 由 MainActivity 接到 nativePan
    var panBy: ((Float, Float) -> Unit)? = null

    /**
     * 图片命中判定: 触摸点是否落在当前显示出来的图片范围内.
     * 图片按 ContentScale.Fit 居中铺在整屏层上, 再以屏幕中心为原点缩放/旋转并叠加 offset.
     * 图片隐藏或已固定(pinned)时一律不命中(单指全部用于平移屏幕).
     */
    fun hitImage(x: Float, y: Float, viewW: Float, viewH: Float): Boolean {
        if (!visible || pinned) return false
        val bmp = bitmap ?: return false
        if (bmp.width <= 0 || bmp.height <= 0 || viewW <= 0f || viewH <= 0f) return false
        val fit = minOf(viewW / bmp.width, viewH / bmp.height)
        val w = bmp.width * fit * scale
        val h = bmp.height * fit * scale
        if (w <= 0f || h <= 0f) return false
        val dx = x - (viewW * 0.5f + offsetX)
        val dy = y - (viewH * 0.5f + offsetY)
        val rad = Math.toRadians((-rotation).toDouble())
        val cs = kotlin.math.cos(rad).toFloat()
        val sn = kotlin.math.sin(rad).toFloat()
        val rx = dx * cs - dy * sn
        val ry = dx * sn + dy * cs
        return kotlin.math.abs(rx) <= w * 0.5f && kotlin.math.abs(ry) <= h * 0.5f
    }

    fun hideChromeTemporarily(ms: Long = 1500L) {
        chromeHidden = true
        uiHandler.removeCallbacks(restoreChrome)
        uiHandler.postDelayed(restoreChrome, ms)
    }

    fun resetChrome() {
        uiHandler.removeCallbacks(restoreChrome)
        chromeHidden = false
    }

    /** 横屏 ☰ 里的「显示/隐藏图片」单按键: 没图片时首次点击直接进选图. */
    fun toggle() {
        if (bitmap == null) { pick(); return }
        visible = !visible
        persistVisible?.invoke(visible)
    }

    fun togglePinned() {
        pinned = !pinned
        persistPinned?.invoke(pinned)
    }

    fun setBitmap(bmp: ImageBitmap, show: Boolean = true) {
        bitmap = bmp
        visible = show
        resetTransform()
        persistVisible?.invoke(visible)
    }

    fun resetTransform() {
        scaleState.floatValue = 1f
        rotState.floatValue = 0f
        offXState.floatValue = 0f
        offYState.floatValue = 0f
        schedulePersist()
    }
}

/**
 * 绘制在横屏画布之上的图片层; 大小/旋转在横屏 ☰ 子菜单用滑条调整.
 * 单指拖动由 LandscapeScreen 根手势统一分发(图片范围内拖图片, 范围外拖屏幕), 本层不再拦截触摸.
 */
@Composable
fun LandscapeRefLayer(modifier: Modifier = Modifier) {
    val bmp = LandscapeRefHub.bitmap
    if (!LandscapeRefHub.visible || bmp == null) return
    Box(modifier.fillMaxSize()) {
        Image(
            bmp, contentDescription = null,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                translationX = LandscapeRefHub.offsetX
                translationY = LandscapeRefHub.offsetY
                scaleX = LandscapeRefHub.scale
                scaleY = LandscapeRefHub.scale
                rotationZ = LandscapeRefHub.rotation
            },
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.None   // 像素图必须最近邻, 不能双线性糊
        )
    }
}
