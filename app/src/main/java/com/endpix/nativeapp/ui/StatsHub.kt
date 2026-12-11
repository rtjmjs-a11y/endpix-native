package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 顶栏性能/状态显示的全局状态。
// MainScreen 的参数里不再读这些高频变化的值(stats 500ms / 内存 2s / 自动保存 1s),
// 只让 InfoPanel 自己订阅: 否则整个 MainScreen 每 0.5~2 秒重组一次, 空闲时 UI 线程也要烧 ~20% CPU。
object StatsHub {
    var fpsText by mutableStateOf("--fps")
    var compText by mutableStateOf("--")
    // 右上性能栏模式: 正常 / 2.5D / 正常(蒙版) —— 跟随当前图层(蒙版层)与 2.5D 查看状态
    var modeText by mutableStateOf(i18n("正常"))
    var memPct by mutableIntStateOf(-1)
    var autoSaveMin by mutableIntStateOf(0)
    var autoSaveRemain by mutableIntStateOf(-1)
    var autoSaveSaving by mutableStateOf(false)
    // 导入/重建工程后 4 秒内把 stats 轮询加快到 ~12Hz: 帧数/层数/缩略图立刻出现在时间轴,
    // 不用等满 500ms 一轮("导入后要一会儿才看得见")
    @Volatile var fastUntilMs: Long = 0L
}
