package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 导出对话框与 MainActivity 之间的参数桥(全局对象, 不给 MainScreen 加参数)
// mode: 0=单帧 1=精灵图 2=逐帧 3=GIF动画 4=叠层图像
object ExportHub {
    var mode by mutableIntStateOf(0)
    // 导出倍率放全局: SAF 另存会重建 Activity, Activity 字段会退回 1x
    var pendingScale by mutableIntStateOf(1)
    // 导出图像文件格式: "PNG" / "WebP"(WebP 仅单帧); 每次打开对话框默认 PNG
    var format by mutableStateOf("PNG")
    // 隐藏图层不导出(默认开): 叠层图列表/预览不含隐藏层; 普通合成导出本来就不含隐藏层
    var hideHidden by mutableStateOf(true)
    // 叠层图排列方向: false=横排图层·竖排帧(默认); true=横排帧·竖排图层(与导入叠层列表一致)
    var overlayFramesAcross by mutableStateOf(false)
    // 叠层图反序: 从左上格开始按相反方向排(帧/图层顺序都翻转)
    var overlayReverse by mutableStateOf(false)
    // 按循环帧导出(默认开): 只导出时间轴循环区间; 关=全部帧
    var loopOnly by mutableStateOf(true)
    var cols by mutableIntStateOf(4)        // 精灵图每行帧数 1..10
    var delayMs by mutableIntStateOf(100)   // GIF 帧速 20..1000, 步进 20
    // 导出水印(只作用于本次导出): 开关 / 文字 / 透明度 0..100%
    var wmOn by mutableStateOf(false)
    var wmText by mutableStateOf("")
    var wmAlpha by mutableIntStateOf(35)
    // 来自全局水印设置(字号/颜色/默认文字), 供导出预览按成品样式绘制
    var wmSize by mutableIntStateOf(28)
    var wmDensity by mutableIntStateOf(100)   // 20..300%, 越大越密
    var wmColor by mutableIntStateOf(0xFFFFFFFF.toInt())
    var wmBaseText by mutableStateOf("Endpix")
    // 导出预览底(仿小地图背景模式): 0=棋盘格 1=棋盘色A 2=棋盘色B 3=深色
    var previewBg by mutableIntStateOf(0)
    var chkA by mutableIntStateOf(0xFFCCCCCC.toInt())
    var chkB by mutableIntStateOf(0xFFFFFFFF.toInt())
    var onPreviewBg: ((Int) -> Unit)? = null

    fun cyclePreviewBg() {
        val n = (previewBg + 1) % 4
        previewBg = n
        onPreviewBg?.invoke(n)
    }

    fun previewBgName(): String = when (previewBg) {
        1 -> i18n("棋盘A")
        2 -> i18n("棋盘B")
        3 -> i18n("深色")
        else -> i18n("棋盘格")
    }
}

object ExportOps {
    // 返回 "ok ..." / "err ..."; kind 同 ExportHub.mode(1=精灵图 2=逐帧目录 3=GIF 4=叠层)
    var run: ((path: String, kind: Int, scale: Int, cols: Int, delayMs: Int) -> String)? = null
    // w,h,frameCount,loopStart,loopEnd,layers
    var info: (() -> IntArray)? = null
    // 导出结果预览: kind 同 doMultiExport(2=精灵图 3=逐帧 4=GIF 5=叠层), 返回
    // [sw,sh,cellW,cellH,cols,frames, ...ARGB]; 按导出布局缩小合成, 不写文件。
    var preview: ((kind: Int, cols: Int, maxSide: Int) -> IntArray?)? = null
    // 隐藏图层不导出开关(同步到原生, 叠层导出/预览用)
    var setSkipHidden: ((Boolean) -> Unit)? = null
    // 叠层图排列方向开关(同步到原生)
    var setOverlayDir: ((Boolean) -> Unit)? = null
    // 叠层图反序开关(同步到原生)
    var setOverlayRev: ((Boolean) -> Unit)? = null
    // 按循环帧导出开关(同步到原生)
    var setLoopOnly: ((Boolean) -> Unit)? = null

    fun infoArray(): IntArray = try {
        info?.invoke()
    } catch (_: Throwable) {
        null
    } ?: intArrayOf(0, 0, 1, 0, 0, 1)

    fun previewSheet(kind: Int, cols: Int, maxSide: Int = 640): IntArray? = try {
        preview?.invoke(kind, cols, maxSide)
    } catch (_: Throwable) {
        null
    }
}
