package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 加载 ZIP 后的内容选择面板(地图 / 图像 / 叠层图像).
 *
 * 只读 ZipImportHub 的字段并调用其回调; 导入成功后由 MainActivity 决定关闭.
 * UI 自己只有滚动状态与窄/宽布局判断, 不改 Hub 的公开字段语义.
 */
@Composable
fun ZipImportDialog() {
    if (!ZipImportHub.open) return
    if (ZipImportHub.loading) {
        ZipLoadingOverlay()
        return
    }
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
                    .epMenuBackground(RoundedCornerShape(5.dp))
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
private fun ZipLoadingOverlay() {
    Dialog(
        onDismissRequest = { ZipImportHub.cancelLoading() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier.width(260.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                var phase by remember { mutableFloatStateOf(0f) }
                LaunchedEffect(Unit) {
                    var last = 0L
                    while (true) {
                        withFrameNanos { now ->
                            if (last != 0L) {
                                phase = (phase + (now - last) / 1_000_000f * 0.35f) % 360f
                            }
                            last = now
                        }
                    }
                }
                Canvas(Modifier.size(34.dp)) {
                    val sw = 3.dp.toPx()
                    drawCircle(color = Ep.Line,
                        radius = size.minDimension / 2f - sw / 2f, style = Stroke(sw))
                    val d = size.minDimension - sw
                    drawArc(color = Ep.Accent, startAngle = phase, sweepAngle = 110f,
                        useCenter = false, topLeft = Offset(sw / 2f, sw / 2f),
                        size = Size(d, d), style = Stroke(sw, cap = StrokeCap.Round))
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    ZipImportHub.loadingTitle.ifBlank {
                        i18n("正在读取文件夹…", "Reading folder...", "Membaca folder...", "Чтение папки...")
                    },
                    color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    ZipImportHub.loadingName,
                    color = Ep.Sub, fontSize = 9.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    i18n("正在扫描地图与图像，请稍候…", "Scanning maps and images, please wait...",
                        "Memindai peta dan gambar, harap tunggu...",
                        "Сканирование карт и изображений, подождите..."),
                    color = Ep.Sub, fontSize = 8.5.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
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
                .epClickable(interactionSource = null, indication = null) {
                    ZipImportHub.close()
                },
            contentAlignment = Alignment.Center
        ) { EpIcon(36, Ep.DangerSoft, size = 15.dp) }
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
        ZipModeBtn(i18n("地图 $mapCount", "Maps $mapCount", "Peta $mapCount", "Карты $mapCount"), mode == 0, Modifier.weight(1f)) {
            ZipImportHub.mode = 0
        }
        ZipModeBtn(i18n("图像 $imageCount", "Images $imageCount", "Gambar $imageCount", "Изображения $imageCount"), mode == 1, Modifier.weight(1f)) {
            ZipImportHub.mode = 1
        }
        ZipModeBtn(i18n("叠层图像 $imageCount", "Layered $imageCount", "Berlapis $imageCount", "Многослойный $imageCount"), mode == 2,
            Modifier.weight(1f)) { ZipImportHub.mode = 2 }
    }
}

@Composable
private fun ZipModeBtn(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(30.dp)
            .background(if (active) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (active) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (active) Color.Black else Ep.Text,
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
            i18n("全部显示", "Show all", "Tampilkan semua", "Показать все"),
            active = !grouped
        ) { ZipImportHub.groupByFolder = false }
        ZipViewModeBtn(
            i18n("按文件夹", "By folder", "Per folder", "По папке"),
            active = grouped
        ) { ZipImportHub.groupByFolder = true }
    }
}

@Composable
private fun ZipViewModeBtn(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(24.dp)
            .background(if (active) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (active) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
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
                    name = if (folder.isEmpty()) i18n("根目录", "Root", "Root", "Корень") else folder,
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
                        EXT_FOLDER -> i18n("外部添加", "External", "Eksternal", "Внешний")
                        "" -> i18n("根目录", "Root", "Root", "Корень")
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
            .epClickable(interactionSource = null, indication = null) {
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
                    "${layerOrder.size} lapisan · kanvas maks ${maxW}×${maxH} · memproses…", "${layerOrder.size} слоев · холст максимум ${maxW}×${maxH} · обработка…")
            else
                i18n("${layerOrder.size} 层 · 画布最大 ${maxW}×${maxH}",
                    "${layerOrder.size} layers · canvas max ${maxW}×${maxH}",
                    "${layerOrder.size} lapisan · kanvas maks ${maxW}×${maxH}", "${layerOrder.size} слоев · холст максимум ${maxW}×${maxH}"),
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
            Text(i18n("${layerOrder.size}/32 层", "${layerOrder.size}/32 layers", "${layerOrder.size}/32 lapisan", "${layerOrder.size}/32 слоя"),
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
                            if (added) Ep.HighlightSel else Ep.Panel2,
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
                            color = if (added) Color.Black else Ep.Text,
                            fontSize = 9.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${item.w}×${item.h}",
                            color = if (added) Color.Black.copy(alpha = 0.7f) else Ep.Sub, fontSize = 8.sp, maxLines = 1
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    ZipMiniBtn(
                        label = if (added) i18n("已加", "Added", "Ditambahkan", "Добавлен")
                                else i18n("添加", "Add", "Tambah", "Добавлять"),
                        enabled = added || !full,
                        active = added
                    ) {
                        if (added) {
                            layerOrder.remove(item.path)
                        } else if (!full && layerOrder.size < 32 && item.path !in layerOrder) {
                            layerOrder.add(item.path)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZipLayerPreview(selected: List<ZipImageItem>, maxW: Int, maxH: Int) {
    // 和"叠层导入"的结果预览一致: 用真实图层图(不是列表 96px 缩略图), 棋盘只铺在画布
    // 范围内. 解码放 IO 线程, 换层/换序后异步补齐; 超出像素预算的层退回缩略图.
    var previews by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    val paths = selected.map { it.path }
    val loader = ZipImportHub.previewLoader
    LaunchedEffect(paths, loader) {
        previews = previews.filterKeys { it in paths }
        val missing = paths.filter { it !in previews }
        if (missing.isEmpty() || loader == null) return@LaunchedEffect
        val got = withContext(Dispatchers.IO) {
            val out = HashMap<String, Bitmap>()
            var budget = 8_000_000L
            for (p in missing) {
                if (budget <= 0) break
                val b = try { loader.invoke(p) } catch (_: Throwable) { null } ?: continue
                out[p] = b
                budget -= b.width.toLong() * b.height
            }
            out
        }
        if (got.isNotEmpty()) previews = previews + got
    }
    // 2.5D 叠层预览状态(与 ImageImport.kt 的叠层结果预览一致): 水平拖动旋转 + 自动旋转
    var yaw by remember { mutableFloatStateOf(0f) }
    var spin by remember { mutableStateOf(false) }
    val depth = ZipImportHub.layerDepth
    // 实际导入按 frameH 纵向切帧, 画布 = maxW × frameH(与 prepareZipLayers 一致)
    val frameH = ZipImportHub.defaultLayerFrameH(selected)
    val canvasInfo = if (frameH > 0) i18n(
        "画布 ${maxW}×$frameH · 第 1 帧",
        "Canvas ${maxW}×$frameH · frame 1",
        "Kanvas ${maxW}×$frameH · bingkai 1"
    , "Холст ${maxW}×$frameH · кадр 1") else ""
    LaunchedEffect(spin) {
        if (!spin) return@LaunchedEffect
        while (true) {
            delay(33)
            var y = yaw + 1.4f
            if (y > 180f) y -= 360f
            if (y < -180f) y += 360f
            yaw = y
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().height(100.dp)
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                .clip(RoundedCornerShape(3.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (selected.isEmpty()) {
                Text(
                    i18n("层预览（空）", "Layer preview (empty)", "Pratinjau lapisan (kosong)", "Предварительный просмотр слоя (пусто)"),
                    color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1
                )
            } else {
                Canvas(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        detectHorizontalDragGestures { _, dx ->
                            var y = yaw + dx * 0.6f
                            while (y > 180f) y -= 360f
                            while (y < -180f) y += 360f
                            yaw = y
                        }
                    }
                ) {
                    if (maxW <= 0 || frameH <= 0) return@Canvas
                    val n = selected.size
                    val extra = max(0, n - 1) * depth
                    val contentW = maxW + 2f * extra
                    val contentH = frameH + 2f * extra
                    // 旋转预览按内容对角线定尺寸: 转起来大小恒定, 不再随视角放大缩小
                    val diag = sqrt(contentW * contentW + contentH * contentH)
                    if (diag <= 0f) return@Canvas
                    val s = min(size.width / diag, size.height / diag)
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    // 未旋转时画布矩形左上角(maxW × frameH)
                    val bx = cx - maxW * s / 2f
                    val by = cy - frameH * s / 2f
                    val rad = yaw * 3.14159265f / 180f
                    rotate(yaw, Offset(cx, cy)) {
                        // 棋盘只在画布范围内, 画布外保持面板底色(与叠层导入预览一致)
                        drawLayerChecker(bx, by, maxW * s, frameH * s)
                        // 与画布 2.5D 同向: 层位移 (-sin,-cos)*depth, 旋转后屏幕上始终向上
                        val offXv = -sin(rad) * depth * s
                        val offYv = -cos(rad) * depth * s
                        // 第一层先画(底层), 后面的盖在上面; 每层只画第一帧(纵向按 frameH 切),
                        // 左上角对齐到画布 (0,0), 与原生导入把每层贴到画布原点一致(不居中)
                        selected.forEachIndexed { l, layer ->
                            if (layer.w <= 0 || layer.h <= 0) return@forEachIndexed
                            val bmp = previews[layer.path] ?: layer.thumb ?: return@forEachIndexed
                            val srcW = min(layer.w, maxW)
                            val srcH = min(layer.h, frameH)
                            // 预览位图可能被降采样过: 源矩形按比例从位图左上角取第一帧
                            val sw = (srcW.toLong() * bmp.width / layer.w).toInt()
                                .coerceIn(1, bmp.width)
                            val sh = (srcH.toLong() * bmp.height / layer.h).toInt()
                                .coerceIn(1, bmp.height)
                            val dw = max(1, (srcW * s).roundToInt())
                            val dh = max(1, (srcH * s).roundToInt())
                            drawImage(
                                image = bmp.asImageBitmap(),
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(sw, sh),
                                dstOffset = IntOffset(
                                    (bx + offXv * l).roundToInt(),
                                    (by + offYv * l).roundToInt()
                                ),
                                dstSize = IntSize(dw, dh),
                                filterQuality = FilterQuality.None
                            )
                        }
                        // 画布边界线
                        drawRect(
                            Color(0xFF808080), Offset(bx, by), Size(maxW * s, frameH * s),
                            style = Stroke(1f)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        i18n("叠层结果预览", "Layered preview", "Pratinjau lapisan", "Многоуровневый предварительный просмотр"),
                        color = Ep.Text, fontSize = 9.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, softWrap = false
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        canvasInfo,
                        color = Ep.Sub, fontSize = 8.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    i18n("左右拖动旋转视角", "Drag left/right to rotate", "Seret kiri/kanan untuk memutar", "Перетащите влево/вправо, чтобы повернуть"),
                    color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(4.dp))
            ZipMiniBtn(i18n("自动转", "Auto spin", "Putar otomatis", "Автоматическое вращение"), active = spin) {
                spin = !spin
            }
        }
        EpSliderRow(
            label = i18n("叠层高度", "Depth", "Kedalaman", "Глубина"),
            value = depth.toFloat(),
            valueRange = 1f..20f,
            valueText = "$depth px",
            onChange = { ZipImportHub.layerDepth = it.roundToInt().coerceIn(1, 20) },
            labelWidth = 46.dp,
            valueWidth = 36.dp,
            height = 22.dp,
        )
    }
}

/** 棋盘只画在画布矩形内(叠层预览用), 矩形外不铺. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLayerChecker(
    l: Float, t: Float, w: Float, h: Float,
) {
    if (w <= 0f || h <= 0f) return
    drawRect(Color(0xFF1B2230), Offset(l, t), Size(w, h))
    val cell = 8.dp.toPx()
    val nx = (w / cell).roundToInt().coerceAtLeast(1)
    val ny = (h / cell).roundToInt().coerceAtLeast(1)
    val cw = w / nx
    val ch = h / ny
    for (y in 0 until ny) {
        for (x in 0 until nx) {
            if ((x + y) and 1 == 0) {
                drawRect(
                    Color(0xFF151B24),
                    Offset(l + x * cw, t + y * ch),
                    Size(cw + 0.5f, ch + 0.5f)
                )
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
    val selected = layerOrder.mapNotNull { byPath[it] }
    val maxW = selected.maxOfOrNull { it.w } ?: 0
    val maxH = selected.maxOfOrNull { it.h } ?: 0

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // 行高 42dp + 间距 3dp
    val pitchPx = with(LocalDensity.current) { 45.dp.toPx() }
    val halfPitchPx = pitchPx / 2f
    val edgePx = with(LocalDensity.current) { 40.dp.toPx() }
    val stepPx = with(LocalDensity.current) { 8.dp.toPx() }

    var dragPath by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    val endDrag: () -> Unit = {
        dragPath = null
        dragOffset = 0f
        scrollJob?.cancel()
        scrollJob = null
    }

    Column(modifier.fillMaxSize()) {
        ZipLayerPreview(selected, maxW, maxH)
        Spacer(Modifier.height(4.dp))
        Text(
            i18n("层顺序（上=先导入）"),
            color = Ep.Text, fontSize = 9.sp, fontWeight = FontWeight.Medium
        )
        Text(
            i18n("长按拖动排序", "Long-press to drag & reorder", "Tekan lama untuk seret & urut", "Нажмите и удерживайте, чтобы перетащить и изменить порядок"),
            color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1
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
            state = listState,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            itemsIndexed(layerOrder, key = { _, path -> path }) { index, path ->
                val item = byPath[path]
                val dragging = dragPath == path
                Row(
                    Modifier.fillMaxWidth().height(42.dp)
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                        .background(
                            if (dragging) Ep.Accent.copy(alpha = 0.28f) else Ep.Panel2,
                            RoundedCornerShape(3.dp)
                        )
                        .pointerInput(path) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    dragPath = path
                                    dragOffset = 0f
                                    scrollJob?.cancel()
                                    scrollJob = scope.launch {
                                        // 拖到视口上/下边缘 40dp 内时自动滚动
                                        while (dragPath == path) {
                                            val vpStart = listState.layoutInfo.viewportStartOffset
                                            val vpEnd = listState.layoutInfo.viewportEndOffset
                                            val info = listState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.key == path }
                                            if (info != null) {
                                                val top = info.offset + dragOffset
                                                val bottom = top + info.size
                                                when {
                                                    top < vpStart + edgePx -> listState.scrollBy(-stepPx)
                                                    bottom > vpEnd - edgePx -> listState.scrollBy(stepPx)
                                                }
                                            }
                                            delay(32)
                                        }
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    if (dragPath == path) {
                                        change.consume()
                                        dragOffset += dragAmount.y
                                        // 跨过半行高就与相邻项交换(实时重排)
                                        while (dragOffset > halfPitchPx) {
                                            val cur = layerOrder.indexOf(path)
                                            if (cur < 0 || cur >= layerOrder.lastIndex) break
                                            val moved = layerOrder.removeAt(cur)
                                            layerOrder.add(cur + 1, moved)
                                            dragOffset -= pitchPx
                                        }
                                        while (dragOffset < -halfPitchPx) {
                                            val cur = layerOrder.indexOf(path)
                                            if (cur <= 0) break
                                            val moved = layerOrder.removeAt(cur)
                                            layerOrder.add(cur - 1, moved)
                                            dragOffset += pitchPx
                                        }
                                    }
                                },
                                onDragEnd = { endDrag() },
                                onDragCancel = { endDrag() }
                            )
                        }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ZipThumb(item?.thumb, 24.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "${index + 1}",
                        color = Ep.Sub, fontSize = 8.sp,
                        modifier = Modifier.width(14.dp)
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
                    ZipMiniBtn("↑", enabled = index > 0, icon = 91) {
                        if (index > 0) {
                            val p = layerOrder.removeAt(index)
                            layerOrder.add(index - 1, p)
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    ZipMiniBtn("↓", enabled = index < layerOrder.lastIndex, icon = 92) {
                        if (index < layerOrder.lastIndex) {
                            val p = layerOrder.removeAt(index)
                            layerOrder.add(index + 1, p)
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    ZipMiniBtn(i18n("移除"), danger = true) {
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
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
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
    danger: Boolean = false,
    icon: Int = -1,
    onClick: () -> Unit,
) {
    val bg = when {
        danger -> Ep.Danger.copy(alpha = 0.16f)
        active -> Ep.HighlightSel
        enabled -> Ep.Panel2
        else -> Ep.Panel2.copy(alpha = 0.5f)
    }
    val fg = when {
        danger && enabled -> Ep.DangerSoft
        danger -> Ep.DangerSoft.copy(alpha = 0.4f)
        active -> Color.Black
        enabled -> Ep.Text
        else -> Ep.Disabled
    }
    Box(
        Modifier.height(24.dp)
            .background(bg, RoundedCornerShape(3.dp))
            .border(1.dp, when {
                danger -> Ep.Danger
                active -> Color.White
                else -> Ep.Line
            }, RoundedCornerShape(3.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = if (icon >= 0) 4.dp else 6.dp),
        contentAlignment = Alignment.Center
    ) {
        if (icon >= 0) {
            EpIcon(icon, fg, size = 11.dp, enabled = enabled)
        } else {
            Text(label, color = fg, fontSize = 8.sp, maxLines = 1, softWrap = false)
        }
    }
}
