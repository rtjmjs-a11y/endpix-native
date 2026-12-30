package com.endpix.nativeapp.ui

// 屏幕方向手动切换桥: 画布/地图更多工具「横屏模式」与横屏模式 ☰「竖屏模式」→ MainActivity 显式设置 requestedOrientation。
// 不再使用竖屏锁/自动旋转(UNSPECIFIED); 只用按钮切换方向。
object ScreenOrientationHub {
    var onEnterLandscape: (() -> Unit)? = null
    var onEnterPortrait: (() -> Unit)? = null
}
