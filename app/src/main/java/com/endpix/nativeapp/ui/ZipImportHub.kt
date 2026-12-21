package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** ZIP 里的一张地图(含 _map.png 预览缩略图). */
data class ZipMapItem(
    val name: String,
    val category: String,
    val path: String,
    val wTiles: Int,
    val hTiles: Int,
    val tileW: Int,
    val tileH: Int,
    val preview: Bitmap?,
)

/** ZIP 里的一张图像(缩略图用于列表; 导入时按 path 重新解全图). */
data class ZipImageItem(
    val name: String,
    val path: String,
    val w: Int,
    val h: Int,
    val thumb: Bitmap?,
)

/**
 * 加载 ZIP 后的内容选择/叠层排序状态.
 * 原生/主线程只在这里存元数据与缩略图, 不持有整包像素.
 */
object ZipImportHub {
    var open by mutableStateOf(false)
    var fileName by mutableStateOf("")
    var zipPath by mutableStateOf("")
    var mode by mutableIntStateOf(0)   // 0=地图 1=图像 2=叠层图像
    // 列表显示方式: false=全部显示(扁平), true=按文件夹分组. 仅 UI 状态, 不持久化.
    var groupByFolder by mutableStateOf(false)
    var maps by mutableStateOf<List<ZipMapItem>>(emptyList())
    var images by mutableStateOf<List<ZipImageItem>>(emptyList())
    val layerOrder = mutableStateListOf<String>()   // image path, 顺序=叠层次序
    var layerDepth by mutableIntStateOf(3)          // 叠层高度(1..20), 预览与原生导入共用
    var busy by mutableStateOf(false)

    var onImportMap: ((ZipMapItem) -> Unit)? = null
    var onImportImage: ((ZipImageItem) -> Unit)? = null
    var onImportLayers: ((List<ZipImageItem>) -> Unit)? = null
    var onAddExternal: (() -> Unit)? = null
    // 叠层预览用的真实图层图(按 path 解一张中等分辨率), 列表缩略图只有 96px 太糊.
    // 由 MainActivity 提供, 在 IO 线程调用; ZIP 和文件夹两种来源各自实现.
    var previewLoader: ((String) -> Bitmap?)? = null

    fun show(
        file: String, name: String,
        mapItems: List<ZipMapItem>, imageItems: List<ZipImageItem>,
        onMap: (ZipMapItem) -> Unit,
        onImage: (ZipImageItem) -> Unit,
        onLayers: (List<ZipImageItem>) -> Unit,
        onAdd: (() -> Unit)?,
        onPreview: ((String) -> Bitmap?)? = null,
    ) {
        fileName = name
        zipPath = file
        maps = mapItems
        images = imageItems
        layerOrder.clear()
        imageItems.take(32).forEach { layerOrder.add(it.path) }
        layerDepth = 3
        mode = when {
            mapItems.isNotEmpty() -> 0
            imageItems.isNotEmpty() -> 2
            else -> 2
        }
        onImportMap = onMap
        onImportImage = onImage
        onImportLayers = onLayers
        onAddExternal = onAdd
        previewLoader = onPreview
        busy = false
        open = true
    }

    fun close(clear: Boolean = true) {
        open = false
        if (clear) {
            maps = emptyList()
            images = emptyList()
            layerOrder.clear()
            onImportMap = null
            onImportImage = null
            onImportLayers = null
            onAddExternal = null
            previewLoader = null
            busy = false
        }
    }

    fun itemsInOrder(): List<ZipImageItem> {
        val byPath = images.associateBy { it.path }
        return layerOrder.mapNotNull { byPath[it] }
    }

    /** 默认帧高: 各层高度的最大公约数(不在 1..minH 时退回 minH), 与 MainActivity.prepareZipLayers 一致. */
    fun defaultLayerFrameH(): Int = defaultLayerFrameH(itemsInOrder())

    fun defaultLayerFrameH(layers: List<ZipImageItem>): Int {
        if (layers.isEmpty()) return 0
        val minH = layers.minOf { it.h }
        var g = layers[0].h
        for (l in layers) g = gcdInt(g, l.h)
        return if (g in 1..minH) g else minH
    }

    private fun gcdInt(a: Int, b: Int): Int {
        var x = a
        var y = b
        while (y != 0) {
            val t = x % y
            x = y
            y = t
        }
        return if (x < 0) -x else x
    }
}
