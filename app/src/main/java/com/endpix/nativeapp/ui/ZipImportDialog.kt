package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 加载 ZIP 后的内容选择面板(地图 / 图像 / 叠层图像).
 *
 * 只读 ZipImportHub 的字段并调用其回调; 导入成功后由 MainActivity 决定关闭.
 * UI 自己只有滚动状态与窄/宽布局判断, 不改 Hub 的公开字段语义.
 */
@Composable
fun ZipImportDialog() {
    if (!ZipImportHub.open) return
    Dialog(
        onDismissRequest = { ZipImportHub.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier.fillMaxSize().padding(8.dp).padding(bottom = 40.dp)
                    .background(Ep.Panel, RoundedCornerShape(5.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(5.dp))
                    .padding(8.dp)
            ) {
                ZipHeader()
                ZipModeTabs()
                if (ZipImportHub.mode == 0 || ZipImportHub.mode == 1) {
                    Spacer(Modifier.height(4.dp))
                    ZipViewModeRow()
                }
                Spacer(Modifier.height(6.dp))
                when (ZipImportHub.mode) {
                    0 -> ZipMapList(Modifier.fillMaxWidth().weight(1f))
                    1 -> ZipImageList(Modifier.fillMaxWidth().weight(1f))
                    else -> ZipLayerEditor(Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ZipHeader() {
    Row(
        Modifier.fillMaxWidth().height(26.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(i18n("加载压缩包"), color = Ep.Text, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(6.dp))
        Text(
            ZipImportHub.fileName,
            color = Ep.Sub, fontSize = 8.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            Modifier.size(24.dp)
                .clickable(interactionSource = null, indication = null) {
                    ZipImportHub.close()
                },
            contentAlignment = Alignment.Center
        ) { Text("✕", color = Ep.Sub, fontSize = 13.sp) }
    }
}

@Composable
private fun ZipModeTabs() {
    val mode = ZipImportHub.mode
    val mapCount = ZipImportHub.maps.size
    val imageCount = ZipImportHub.images.size
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ZipModeBtn(i18n("地图 $mapCount", "Maps $mapCount", "Peta $mapCount"), mode == 0, Modifier.weight(1f)) {
            ZipImportHub.mode = 0
        }
        ZipModeBtn(i18n("图像 $imageCount", "Images $imageCount", "Gambar $imageCount"), mode == 1, Modifier.weight(1f)) {
            ZipImportHub.mode = 1
        }
        ZipModeBtn(i18n("叠层图像 $imageCount", "Layered $imageCount", "Berlapis $imageCount"), mode == 2,
            Modifier.weight(1f)) { ZipImportHub.mode = 2 }
    }
}

@Composable
private fun ZipModeBtn(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(30.dp)
            .background(if (active) Ep.Accent else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (active) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
            .clickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (active) Ep.Bg else Ep.Text,
            fontSize = 9.sp, maxLines = 1, softWrap = false
        )
    }
}

// ---------------- 显示方式(全部 / 按文件夹) ----------------

@Composable
private fun ZipViewModeRow() {
    val grouped = ZipImportHub.groupByFolder
    Row(
        Modifier.fillMaxWidth().height(24.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ZipViewModeBtn(
            i18n("全部显示", "Show all", "Tampilkan semua"),
            active = !grouped
        ) { ZipImportHub.groupByFolder = false }
        ZipViewModeBtn(
            i18n("按文件夹", "By folder", "Per folder"),
            active = grouped
        ) { ZipImportHub.groupByFolder = true }
    }
}

@Composable
private fun ZipViewModeBtn(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(24.dp)
            .background(if (active) Ep.Accent else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (active) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
            .clickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (active) Color.Black else Ep.Text,
            fontSize = 8.5.sp, maxLines = 1, softWrap = false
        )
    }
}

// ---------------- 分组辅助 ----------------

private const val EXT_FOLDER = "ext:"

/** 按 folderOf 分组, 保持分组首次出现顺序. */
private fun <T> groupInOrder(items: List<T>, folderOf: (T) -> String): List<Pair<String, List<T>>> {
    val order = LinkedHashMap<String, MutableList<T>>()
    for (item in items) {
        order.getOrPut(folderOf(item)) { mutableListOf() }.add(item)
    }
    return order.map { (folder, list) -> folder to list.toList() }
}

/** 图像项的目录: ext: 开头=外部添加, 无 '/'=根目录. */
private fun imageFolder(path: String): String =
    if (path.startsWith("ext:")) EXT_FOLDER else path.substringBeforeLast('/', "")

@Composable
private fun ZipGroupHeader(name: String, count: Int) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                name, color = Ep.Sub, fontSize = 8.5.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(4.dp))
            Text("· $count", color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.height(2.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))
    }
}

// ---------------- 地图 ----------------

@Composable
private fun ZipMapList(modifier: Modifier) {
    val mapItems = ZipImportHub.maps
    if (mapItems.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                i18n("压缩包里没有地图项目（需要 TMX + _map.png）"),
                color = Ep.Sub, fontSize = 9.sp, maxLines = 2
            )
        }
        return
    }
    if (!ZipImportHub.groupByFolder) {
        // 全部显示: 保持原有扁平顺序
        LazyColumn(
            modifier,
            state = rememberLazyListState(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(mapItems, key = { it.path }) { item ->
                ZipMapRow(item)
            }
        }
        return
    }
    // 按文件夹分组: category 为空归「根目录」, 保持分组首次出现顺序
    val groups = remember(mapItems) { groupInOrder(mapItems) { it.category.trim() } }
    LazyColumn(
        modifier,
        state = rememberLazyListState(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        groups.forEach { (folder, list) ->
            item(key = "mh_$folder") {
                ZipGroupHeader(
                    name = if (folder.isEmpty()) i18n("根目录", "Root", "Root") else folder,
                    count = list.size
                )
            }
            items(list, key = { it.path }) { item ->
                ZipMapRow(item)
            }
        }
    }
}

@Composable
private fun ZipMapRow(item: ZipMapItem) {
    Row(
        Modifier.fillMaxWidth().height(72.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ZipThumb(item.preview, 64.dp)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.name, color = Ep.Text, fontSize = 10.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (item.category.isNotBlank()) {
                Text(
                    item.category, color = Ep.Sub, fontSize = 8.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                "${item.wTiles}×${item.hTiles} · ${item.tileW}px",
                color = Ep.Sub, fontSize = 8.sp, maxLines = 1
            )
        }
        Spacer(Modifier.width(6.dp))
        ZipActionBtn(
            i18n("导入"), primary = true,
            enabled = ZipImportHub.onImportMap != null
        ) { ZipImportHub.onImportMap?.invoke(item) }
    }
}

// ---------------- 图像 ----------------

@Composable
private fun ZipImageList(modifier: Modifier) {
    val imageItems = ZipImportHub.images
    if (imageItems.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(i18n("压缩包里没有可用图像"), color = Ep.Sub, fontSize = 9.sp)
        }
        return
    }
    if (!ZipImportHub.groupByFolder) {
        // 全部显示: 保持原有扁平顺序
        LazyColumn(
            modifier,
            state = rememberLazyListState(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(imageItems, key = { it.path }) { item ->
                ZipImageRow(item)
            }
        }
        return
    }
    // 按文件夹分组: ext: 开头归「外部添加」, 无目录归「根目录」, 保持首次出现顺序
    val groups = remember(imageItems) { groupInOrder(imageItems) { imageFolder(it.path) } }
    LazyColumn(
        modifier,
        state = rememberLazyListState(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        groups.forEach { (folder, list) ->
            item(key = "ih_$folder") {
                ZipGroupHeader(
                    name = when (folder) {
                        EXT_FOLDER -> i18n("外部添加", "External", "Eksternal")
                        "" -> i18n("根目录", "Root", "Root")
                        else -> folder
                    },
                    count = list.size
                )
            }
            items(list, key = { it.path }) { item ->
                ZipImageRow(item)
            }
        }
    }
}

@Composable
private fun ZipImageRow(item: ZipImageItem) {
    Row(
        Modifier.fillMaxWidth().height(64.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .clickable(interactionSource = null, indication = null) {
                ZipImportHub.onImportImage?.invoke(item)
            }
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ZipThumb(item.thumb, 56.dp)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.name, color = Ep.Text, fontSize = 10.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text("${item.w}×${item.h}", color = Ep.Sub, fontSize = 8.sp, maxLines = 1)
        }
        Spacer(Modifier.width(6.dp))
        ZipActionBtn(
            i18n("导入"), primary = true,
            enabled = ZipImportHub.onImportImage != null
        ) { ZipImportHub.onImportImage?.invoke(item) }
    }
}

// ---------------- 叠层图像 ----------------

@Composable
private fun ZipLayerEditor(modifier: Modifier) {
    val layerOrder = ZipImportHub.layerOrder
    val selected = ZipImportHub.itemsInOrder()
    val maxW = selected.maxOfOrNull { it.w } ?: 0
    val maxH = selected.maxOfOrNull { it.h } ?: 0
    val busy = ZipImportHub.busy

    Column(modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // 宽屏左右分栏; 窄屏上下分区, 两种都允许(左/上, 右/下)
            if (maxWidth >= 520.dp) {
                Row(Modifier.fillMaxSize()) {
                    ZipAvailableLayers(
                        ZipImportHub.images,
                        Modifier.weight(1f).fillMaxHeight()
                    )
                    Spacer(Modifier.width(6.dp))
                    ZipLayerOrder(
                        layerOrder,
                        ZipImportHub.images,
                        Modifier.weight(1f).fillMaxHeight()
                    )
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    ZipAvailableLayers(
                        ZipImportHub.images,
                        Modifier.fillMaxWidth().weight(1f)
                    )
                    Spacer(Modifier.height(6.dp))
                    ZipLayerOrder(
                        layerOrder,
                        ZipImportHub.images,
                        Modifier.fillMaxWidth().weight(1f)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (busy)
                i18n("${layerOrder.size} 层 · 画布最大 ${maxW}×${maxH} · 处理中…",
                    "${layerOrder.size} layers · canvas max ${maxW}×${maxH} · processing…",
                    "${layerOrder.size} lapisan · kanvas maks ${maxW}×${maxH} · memproses…")
            else
                i18n("${layerOrder.size} 层 · 画布最大 ${maxW}×${maxH}",
                    "${layerOrder.size} layers · canvas max ${maxW}×${maxH}",
                    "${layerOrder.size} lapisan · kanvas maks ${maxW}×${maxH}"),
            color = Ep.Sub, fontSize = 8.sp, maxLines = 1
        )
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ZipActionBtn(
                i18n("从文件添加"), primary = false,
                enabled = !busy && ZipImportHub.onAddExternal != null,
                modifier = Modifier.weight(1f)
            ) { ZipImportHub.onAddExternal?.invoke() }
            ZipActionBtn(
                i18n("导入叠层"), primary = true,
                enabled = !busy && layerOrder.isNotEmpty() && ZipImportHub.onImportLayers != null,
                modifier = Modifier.weight(1f)
            ) { ZipImportHub.onImportLayers?.invoke(ZipImportHub.itemsInOrder()) }
        }
    }
}

@Composable
private fun ZipAvailableLayers(images: List<ZipImageItem>, modifier: Modifier) {
    val layerOrder = ZipImportHub.layerOrder
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(i18n("压缩包图像"), color = Ep.Text, fontSize = 9.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(i18n("${layerOrder.size}/32 层", "${layerOrder.size}/32 layers", "${layerOrder.size}/32 lapisan"),
                color = Ep.Sub, fontSize = 8.sp)
        }
        Spacer(Modifier.height(3.dp))
        if (images.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(i18n("压缩包里没有可用图像"), color = Ep.Sub, fontSize = 9.sp)
            }
            return@Column
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            state = rememberLazyListState(),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            items(images, key = { it.path }) { item ->
                val added = item.path in layerOrder
                val full = layerOrder.size >= 32
                Row(
                    Modifier.fillMaxWidth().height(44.dp)
                        .background(
                            if (added) Ep.HighlightSel.copy(alpha = 0.22f) else Ep.Panel2,
                            RoundedCornerShape(3.dp)
                        )
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ZipThumb(item.thumb, 36.dp)
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.name,
                            color = if (added) Ep.Accent else Ep.Text,
                            fontSize = 9.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${item.w}×${item.h}",
                            color = Ep.Sub, fontSize = 8.sp, maxLines = 1
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    ZipMiniBtn(
                        label = if (added) i18n("已加") else "+",
                        enabled = !added && !full,
                        active = added
                    ) {
                        if (!added && layerOrder.size < 32) layerOrder.add(item.path)
                    }
                }
            }
        }
    }
}

@Composable
private fun ZipLayerOrder(
    layerOrder: MutableList<String>,
    images: List<ZipImageItem>,
    modifier: Modifier,
) {
    val byPath = remember(images) { images.associateBy { it.path } }
    Column(modifier.fillMaxSize()) {
        Text(
            i18n("层顺序（上=先导入）"),
            color = Ep.Text, fontSize = 9.sp, fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(3.dp))
        if (layerOrder.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(i18n("还没有加入层，点上方 + 添加"), color = Ep.Sub, fontSize = 9.sp)
            }
            return@Column
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            state = rememberLazyListState(),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            itemsIndexed(layerOrder, key = { _, path -> path }) { index, path ->
                val item = byPath[path]
                Row(
                    Modifier.fillMaxWidth().height(42.dp)
                        .background(Ep.Panel2, RoundedCornerShape(3.dp))
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${index + 1}",
                        color = Ep.Sub, fontSize = 8.sp,
                        modifier = Modifier.width(16.dp)
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            item?.name ?: path.substringAfterLast('/'),
                            color = Ep.Text, fontSize = 9.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        if (item != null) {
                            Text(
                                "${item.w}×${item.h}",
                                color = Ep.Sub, fontSize = 8.sp, maxLines = 1
                            )
                        }
                    }
                    ZipMiniBtn("↑", enabled = index > 0) {
                        if (index > 0) {
                            val p = layerOrder.removeAt(index)
                            layerOrder.add(index - 1, p)
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    ZipMiniBtn("↓", enabled = index < layerOrder.lastIndex) {
                        if (index < layerOrder.lastIndex) {
                            val p = layerOrder.removeAt(index)
                            layerOrder.add(index + 1, p)
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    ZipMiniBtn(i18n("移除")) {
                        if (index in layerOrder.indices) layerOrder.removeAt(index)
                    }
                }
            }
        }
    }
}

// ---------------- 通用小控件 ----------------

@Composable
private fun ZipThumb(bmp: Bitmap?, size: Dp) {
    val img = remember(bmp) { bmp?.asImageBitmap() }
    Box(
        Modifier.size(size)
            .background(Ep.Bg, RoundedCornerShape(2.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(2.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(1.dp)
            )
        } else {
            Text(
                i18n("无预览"), color = Ep.Sub.copy(alpha = 0.7f),
                fontSize = 7.sp, maxLines = 1
            )
        }
    }
}

@Composable
private fun ZipActionBtn(
    label: String,
    primary: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> Ep.Panel2.copy(alpha = 0.5f)
        primary -> Ep.Accent
        else -> Ep.Panel2
    }
    val fg = when {
        !enabled -> Ep.Disabled
        primary -> Ep.Bg
        else -> Ep.Text
    }
    Box(
        modifier.height(30.dp)
            .background(bg, RoundedCornerShape(3.dp))
            .border(1.dp, if (enabled && primary) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
            .clickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = fg, fontSize = 9.sp,
            maxLines = 1, softWrap = false
        )
    }
}

@Composable
private fun ZipMiniBtn(
    label: String,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        active -> Ep.HighlightSel
        enabled -> Ep.Panel2
        else -> Ep.Panel2.copy(alpha = 0.5f)
    }
    val fg = when {
        active -> Color.Black
        enabled -> Ep.Text
        else -> Ep.Disabled
    }
    Box(
        Modifier.height(24.dp)
            .background(bg, RoundedCornerShape(3.dp))
            .border(1.dp, if (active) Color.White else Ep.Line, RoundedCornerShape(3.dp))
            .clickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 8.sp, maxLines = 1, softWrap = false)
    }
}
