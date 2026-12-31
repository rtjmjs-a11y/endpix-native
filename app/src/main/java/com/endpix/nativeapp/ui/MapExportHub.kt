package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 地图导出面板状态: 导出项目勾选 + 小地图(_map.png)预览. 面板 UI 在 MapExportDialog.kt. */
object MapExportHub {
    var show by mutableStateOf(false)
    var mapName by mutableStateOf("")
    var includeEmap by mutableStateOf(true)      // 地图项目 .emap
    var includeTmx by mutableStateOf(true)       // 自包含 TMX 地图 .tmx
    var includeMinimap by mutableStateOf(true)   // 小地图 _map.png
    var showTeamBases by mutableStateOf(true)    // 小地图队伍基地标识
    var showMines by mutableStateOf(true)        // 小地图矿坑(资源池)标记
    var packZip by mutableStateOf(true)          // 是否打包为压缩包
    var packRwmod by mutableStateOf(false)       // 打包格式: false=ZIP, true=RWMod
    var toGameMaps by mutableStateOf(false)      // 不打包时直接导出到游戏 maps 文件夹
    var preview by mutableStateOf<Bitmap?>(null)
    var previewLoading by mutableStateOf(false)
    var busy by mutableStateOf(false)
    // 待保存的导出临时文件(放进程级 Hub, DocumentsUI 返回时 Activity 重建也不丢)
    var pendingExportPath by mutableStateOf("")
    // 不打包时逐个保存的剩余临时文件队列(进程级, 重建 Activity 也不丢)
    val pendingExportQueue: ArrayDeque<String> = ArrayDeque()
    var pendingExportCount: Int = 0
    var refreshPreview: (() -> Unit)? = null
    var onExport: (() -> Unit)? = null

    val selectedCount: Int
        get() = (if (includeEmap) 1 else 0) + (if (includeTmx) 1 else 0) +
                (if (includeMinimap) 1 else 0)
    val anySelected: Boolean get() = selectedCount > 0

    fun open(name: String) {
        mapName = name
        // 一般导出默认不带 .emap; 默认「不打包 + 直接导出到 RW 游戏 maps 文件夹」
        includeEmap = false
        includeTmx = true
        includeMinimap = true
        showTeamBases = true
        showMines = true
        packZip = false
        packRwmod = false
        toGameMaps = true
        preview = null
        previewLoading = true
        busy = false
        pendingExportPath = ""
        pendingExportQueue.clear()
        pendingExportCount = 0
        show = true
    }

    fun close() {
        show = false
        previewLoading = false
    }
}
