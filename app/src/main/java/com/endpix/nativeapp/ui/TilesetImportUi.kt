package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun decodeBase64Bitmap(raw: String): Bitmap? {
    return try {
        var s = raw.trim()
        val di = s.indexOf("base64,")
        if (di >= 0) s = s.substring(di + 7)
        s = s.filterNot { it.isWhitespace() }
        if (s.isEmpty()) return null
        val bytes = android.util.Base64.decode(s, android.util.Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: Throwable) { null }
}

/**
 * 新「导入地块」界面: 三种来源
 *  - Base64: 预览 + 文本/来源按钮 + 名称/外边距/间隔 + 导入(新界面)
 *  - 从地图: 列出其它地图标签, 展示其地块集块并多选导入(已存在的自动忽略)
 *  - 地块库: 内置持久化地块库, 支持存入当前地图地块集与导出到地图(已存在的自动忽略)
 */
@Composable
fun TilesetImportDialog() {
    val openBase64 = MapHub.showBase64
    val openImport = MapHub.showTilesetImport
    if (!openBase64 && !openImport) return
    val ctx = LocalContext.current
    val cfg = LocalConfiguration.current
    val maxH: Dp = (cfg.screenHeightDp * 0.88f).dp
    val contentMaxH: Dp = (maxH - 128.dp).coerceAtLeast(180.dp)
    var tab by remember {
        mutableIntStateOf(if (openImport) MapHub.tilesetImportInitialTab.coerceIn(0, 2) else 0)
    }
    fun closeDialog() {
        MapHub.showBase64 = false
        MapHub.showTilesetImport = false
    }
    Dialog(onDismissRequest = { closeDialog() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)), contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth(0.94f).heightIn(max = maxH)
                    .epMenuBackground(RoundedCornerShape(8.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(8.dp))
                    .padding(12.dp)
            ) {
                Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(3.dp).height(16.dp).background(Ep.Accent, RoundedCornerShape(1.dp)))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        i18n("导入地块", "Import tiles", "Impor ubin", "Импорт плиток"),
                        color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.size(26.dp).epClickable(interactionSource = null, indication = null) { closeDialog() },
                        contentAlignment = Alignment.Center
                    ) { EpIcon(36, Ep.DangerSoft, size = 16.dp) }
                }
                Spacer(Modifier.height(6.dp))
                ImportTabBar(tab) { tab = it }
                Spacer(Modifier.height(8.dp))
                when (tab) {
                    0 -> Base64ImportTab(ctx, contentMaxH) { closeDialog() }
                    1 -> MapSourceImportTab(ctx, contentMaxH) { closeDialog() }
                    else -> LibraryImportTab(ctx, contentMaxH) { closeDialog() }
                }
            }
        }
    }
}

@Composable
private fun ImportTabBar(tab: Int, onSelect: (Int) -> Unit) {
    val labels = listOf(
        "Base64" to 0,
        i18n("从地图", "From map", "Dari peta", "Из карты") to 1,
        i18n("地块库", "Library", "Pustaka", "Библиотека") to 2,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((label, idx) in labels) {
            val on = tab == idx
            val shape = RoundedCornerShape(4.dp)
            Box(
                Modifier.weight(1f).height(30.dp)
                    .epButtonSurface(if (on) Ep.HighlightSel else Ep.Panel2, shape, 0.dp)
                    .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, shape)
                    .epClickable(interactionSource = null, indication = null) { onSelect(idx) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    color = if (on) Color.Black else Ep.Text,
                    fontSize = 9.5.sp,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1, softWrap = false
                )
            }
        }
    }
}


/** 地块集预览: 等比 Fit 显示图片, 并按地块尺寸/外边距/间隔画出切割线(grid lines). */
@Composable
private fun TilesetPreviewImage(
    bmp: Bitmap,
    tileW: Int,
    tileH: Int,
    offsetX: Int,
    offsetY: Int,
    spacing: Int,
    cols: Int,
    rows: Int,
    modifier: Modifier = Modifier,
) {
    val img = remember(bmp) { bmp.asImageBitmap() }
    Canvas(modifier) {
        val srcW = bmp.width
        val srcH = bmp.height
        val areaW = size.width
        val areaH = size.height
        if (srcW <= 0 || srcH <= 0 || areaW <= 0f || areaH <= 0f) return@Canvas
        val scale = minOf(areaW / srcW.toFloat(), areaH / srcH.toFloat())
        val dw = srcW * scale
        val dh = srcH * scale
        val left = (areaW - dw) * 0.5f
        val top = (areaH - dh) * 0.5f
        drawImage(
            img,
            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize(
                dw.roundToInt().coerceAtLeast(1),
                dh.roundToInt().coerceAtLeast(1)
            ),
            filterQuality = FilterQuality.None
        )
        if (tileW <= 0 || tileH <= 0 || cols <= 0 || rows <= 0) return@Canvas
        val sp = spacing.coerceAtLeast(0)
        val stepX = (tileW + sp).coerceAtLeast(1)
        val stepY = (tileH + sp).coerceAtLeast(1)
        val xs = sortedSetOf<Int>()
        val ys = sortedSetOf<Int>()
        for (c in 0 until cols) {
            val x0 = offsetX + c * stepX
            val x1 = x0 + tileW
            if (x0 in 0..srcW) xs.add(x0)
            if (x1 in 0..srcW) xs.add(x1)
        }
        for (r in 0 until rows) {
            val y0 = offsetY + r * stepY
            val y1 = y0 + tileH
            if (y0 in 0..srcH) ys.add(y0)
            if (y1 in 0..srcH) ys.add(y1)
        }
        val lineCol = Color.White.copy(alpha = 0.46f)
        val edgeCol = Color.Black.copy(alpha = 0.42f)
        val sw = 0.8.dp.toPx().coerceAtLeast(1f)
        for (sx in xs) {
            val dx = left + sx * scale
            drawLine(edgeCol, Offset(dx, top), Offset(dx, top + dh), strokeWidth = sw * 2f)
            drawLine(lineCol, Offset(dx, top), Offset(dx, top + dh), strokeWidth = sw)
        }
        for (sy in ys) {
            val dy = top + sy * scale
            drawLine(edgeCol, Offset(left, dy), Offset(left + dw, dy), strokeWidth = sw * 2f)
            drawLine(lineCol, Offset(left, dy), Offset(left + dw, dy), strokeWidth = sw)
        }
        // 外框(与总览块同款强调色)
        drawRect(
            Ep.Accent.copy(alpha = 0.85f),
            topLeft = Offset(left, top),
            size = Size(dw, dh),
            style = Stroke(1.dp.toPx())
        )
    }
}

@Composable
private fun Base64ImportTab(ctx: android.content.Context, contentMaxH: Dp, onClose: () -> Unit) {
    val text = MapHub.base64Text
    var name by remember { mutableStateOf("Base64") }
    var offsetXText by remember { mutableStateOf("0") }
    var offsetYText by remember { mutableStateOf("0") }
    var spacingText by remember { mutableStateOf("0") }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var decoding by remember { mutableStateOf(false) }
    var decodeMsg by remember { mutableStateOf("") }
    val tab = MapHub.activeTab()
    val tw = tab?.tileW ?: MapHub.tsTileW
    val th = tab?.tileH ?: MapHub.tsTileH
    LaunchedEffect(text) {
        if (text.isBlank()) {
            preview = null; decodeMsg = ""; decoding = false
            return@LaunchedEffect
        }
        decoding = true
        decodeMsg = i18n("正在解码…", "Decoding…", "Mendekode…", "Декодирование…")
        delay(160)
        val bmp = withContext(Dispatchers.Default) { decodeBase64Bitmap(text) }
        preview = bmp
        decoding = false
        decodeMsg = if (bmp != null) "${bmp.width}×${bmp.height}px"
        else i18n("Base64 解码失败或不是图片", "Base64 decode failed or not an image",
            "Dekode Base64 gagal atau bukan gambar", "Ошибка декодирования Base64 или нет изображения")
    }
    val oxRaw = offsetXText.toIntOrNull()?.coerceIn(0, 2048) ?: 0
    val oyRaw = offsetYText.toIntOrNull()?.coerceIn(0, 2048) ?: 0
    val sp = spacingText.toIntOrNull()?.coerceIn(0, 256) ?: 0
    val maxOx = if (preview != null && tw > 0) (preview!!.width - tw).coerceAtLeast(0) else 0
    val maxOy = if (preview != null && th > 0) (preview!!.height - th).coerceAtLeast(0) else 0
    val ox = oxRaw.coerceIn(0, maxOx)
    val oy = oyRaw.coerceIn(0, maxOy)
    val cols = if (preview != null && tw > 0 && th > 0)
        ((preview!!.width - ox + sp) / (tw + sp)).coerceAtLeast(1) else 0
    val rows = if (preview != null && tw > 0 && th > 0)
        ((preview!!.height - oy + sp) / (th + sp)).coerceAtLeast(1) else 0
    Column(Modifier.fillMaxWidth().heightIn(max = contentMaxH).verticalScroll(rememberScrollState())) {
        // 预览卡
        Box(
            Modifier.fillMaxWidth().height(122.dp)
                .background(Ep.Panel2, RoundedCornerShape(5.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(5.dp))
                .padding(4.dp),
            contentAlignment = Alignment.Center
        ) {
            val pv = preview
            if (pv != null) {
                TilesetPreviewImage(
                    bmp = pv, tileW = tw, tileH = th,
                    offsetX = ox, offsetY = oy, spacing = sp, cols = cols, rows = rows,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    if (decoding) i18n("正在解码…", "Decoding…", "Mendekode…", "Декодирование…")
                    else i18n("Base64 图片预览", "Base64 image preview", "Pratinjau gambar Base64", "Предпросмотр изображения Base64"),
                    color = Ep.Sub, fontSize = 9.sp
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                decodeMsg.ifBlank { i18n("粘贴 Base64 或从下方来源读取", "Paste Base64 or read from a source below",
                    "Tempel Base64 atau baca dari sumber di bawah", "Вставьте Base64 или выберите источник ниже") },
                color = if (preview == null && decodeMsg.isNotEmpty()) Ep.DangerSoft else Ep.Sub,
                fontSize = 8.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text("${text.length} ${i18n("字符", "chars", "karakter", "симв.")}", color = Ep.Sub, fontSize = 8.sp)
        }
        Spacer(Modifier.height(5.dp))
        // Base64 文本输入
        Box(
            Modifier.fillMaxWidth().height(96.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .padding(7.dp)
        ) {
            BasicTextField(
                value = text,
                onValueChange = { MapHub.base64Text = it },
                textStyle = TextStyle(color = Ep.Text, fontSize = 8.5.sp),
                cursorBrush = SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxSize()
            )
            if (text.isEmpty()) {
                Text("data:image/png;base64,… / base64…", color = Ep.Sub, fontSize = 8.5.sp)
            }
        }
        Spacer(Modifier.height(5.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ImportChip(i18n("从 .txt 读取", "Read .txt", "Baca .txt", "Читать .txt"), true) {
                MapHub.onPickBase64File?.invoke()
            }
            ImportChip(i18n("上次裁剪", "Last crop", "Pangkasan terakhir", "Последняя обрезка"), true) {
                MapHub.onPickTilesetFromLastCut?.invoke()
            }
            ImportChip(i18n("从画布", "From canvas", "Dari kanvas", "С холста"), true) {
                MapHub.showBase64 = false; MapHub.showTilesetImport = false
                MapHub.tilesetImportReplace = false
                MapHub.onPickTilesetFromCanvas?.invoke()
            }
            ImportChip(i18n("选图片文件", "Pick image", "Pilih gambar", "Выбрать файл"), true) {
                MapHub.showBase64 = false; MapHub.showTilesetImport = false
                MapHub.tilesetImportReplace = false
                MapHub.onPickTileset?.invoke()
            }
            ImportChip(i18n("清空", "Clear", "Kosongkan", "Очистить"), text.isNotEmpty(), danger = true) {
                MapHub.base64Text = ""
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ImportField(i18n("名称", "Name", "Nama", "Имя"), name, "Base64", Modifier.weight(1f)) { name = it }
            ImportField(i18n("X偏移", "X offset", "Offset X", "Смещение X"), offsetXText, "0", Modifier.width(60.dp)) {
                offsetXText = it.filter { ch -> ch.isDigit() }
            }
            ImportField(i18n("Y偏移", "Y offset", "Offset Y", "Смещение Y"), offsetYText, "0", Modifier.width(60.dp)) {
                offsetYText = it.filter { ch -> ch.isDigit() }
            }
            ImportField(i18n("间隔", "Spacing", "Jarak", "Интервал"), spacingText, "0", Modifier.width(60.dp)) {
                spacingText = it.filter { ch -> ch.isDigit() }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            i18n("地块尺寸 ${tw}×${th}px（与地图一致） · 将追加为独立地块集，不覆盖已有图集",
                "Tile size ${tw}×${th}px (same as map) · appended as a separate tileset; existing atlas is kept",
                "Ukuran ubin ${tw}×${th}px (sama dengan peta) · ditambahkan sebagai set ubin terpisah; atlas lama dipertahankan",
                "Размер плитки ${tw}×${th}px (как на карте) · добавляется как отдельный набор; существующий атлас сохраняется"),
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
        )
        if (cols > 0 && rows > 0) {
            Text(
                i18n("切分：${cols}×${rows} 格", "Split: ${cols}×${rows} tiles", "Pecah: ${cols}×${rows} ubin", "Разбиение: ${cols}×${rows} плиток"),
                color = Ep.Accent, fontSize = 8.5.sp
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ImportBtn(i18n("取消", "Cancel", "Batal", "Отмена"), enabled = true, primary = false, modifier = Modifier.weight(1f)) { onClose() }
            ImportBtn(
                i18n("导入地块", "Import tiles", "Impor ubin", "Импортировать"),
                enabled = preview != null && !decoding,
                primary = true,
                modifier = Modifier.weight(1f)
            ) {
                val bmp = preview ?: return@ImportBtn
                MapHub.onImportTilesetDirect?.invoke(name.trim().ifBlank { "Base64" }, bmp, ox, oy, sp)
                onClose()
            }
        }
    }
}

@Composable
private fun MapSourceImportTab(ctx: android.content.Context, contentMaxH: Dp, onClose: () -> Unit) {
    var loading by remember { mutableStateOf(true) }
    var sources by remember { mutableStateOf<List<MapTilesetSource>>(emptyList()) }
    var mapId by remember { mutableIntStateOf(-1) }
    var selected by remember { mutableStateOf<Set<Int>>(emptySet()) }
    LaunchedEffect(Unit) {
        loading = true
        val list = withContext(Dispatchers.IO) {
            try { MapHub.onLoadMapTilesetSources?.invoke() ?: emptyList() } catch (_: Throwable) { emptyList() }
        }
        sources = list
        if (mapId == -1 && list.isNotEmpty()) mapId = list[0].tabId
        loading = false
    }
    val cur = sources.firstOrNull { it.tabId == mapId }
    Column(Modifier.fillMaxWidth().heightIn(max = contentMaxH).verticalScroll(rememberScrollState())) {
        if (loading) {
            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                Text(i18n("正在读取地图地块集…", "Loading map tilesets…", "Memuat set ubin peta…", "Загрузка наборов плиток карты…"),
                    color = Ep.Sub, fontSize = 10.sp)
            }
            return@Column
        }
        if (sources.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(i18n("没有其它地图", "No other maps", "Tidak ada peta lain", "Других карт нет"),
                        color = Ep.Text, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text(i18n("先打开另一个地图标签，再从该地图读取地块集",
                            "Open another map tab first, then read its tilesets here",
                            "Buka tab peta lain dulu, lalu baca set ubinnya di sini",
                            "Сначала откройте другую вкладку карты, затем прочитайте её наборы плиток"),
                        color = Ep.Sub, fontSize = 8.5.sp, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.height(8.dp))
            ImportBtn(i18n("关闭", "Close", "Tutup", "Закрыть"), true, false, Modifier.fillMaxWidth()) { onClose() }
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            for (s in sources) {
                val on = s.tabId == mapId
                val shape = RoundedCornerShape(4.dp)
                Box(
                    Modifier.height(28.dp)
                        .background(if (on) Ep.HighlightSel else Ep.Panel2, shape)
                        .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, shape)
                        .epClickable(interactionSource = null, indication = null) {
                            if (mapId != s.tabId) { mapId = s.tabId; selected = emptySet() }
                        }
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "${s.mapName} · ${s.tileW}×${s.tileH}",
                        color = if (on) Color.Black else Ep.Text, fontSize = 9.sp,
                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, maxLines = 1
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        if (cur == null) {
            Text(i18n("请选择来源地图", "Choose a source map", "Pilih peta sumber", "Выберите исходную карту"),
                color = Ep.Sub, fontSize = 9.sp)
        } else {
            Text(
                i18n("${cur.mapName} · ${cur.blocks.size} 个地块集（灰显=当前地图已有，导入时忽略）",
                    "${cur.mapName} · ${cur.blocks.size} tilesets (dimmed = already in this map, ignored)",
                    "${cur.mapName} · ${cur.blocks.size} set ubin (redup = sudah ada di peta ini, diabaikan)",
                    "${cur.mapName} · наборов плиток: ${cur.blocks.size} (тусклые = уже есть на этой карте, пропускаются)"),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp, maxLines = 2
            )
            Spacer(Modifier.height(5.dp))
            val rows = cur.blocks.chunked(2)
            for (row in rows) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (b in row) {
                        val on = b.index in selected
                        val shape = RoundedCornerShape(5.dp)
                        Row(
                            Modifier.weight(1f).height(66.dp)
                                .epButtonSurface(
                                    if (on) Ep.HighlightSel else if (b.duplicate) Ep.Panel2.copy(alpha = 0.45f) else Ep.Panel2,
                                    shape, 0.dp
                                )
                                .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, shape)
                                .epClickable(interactionSource = null, indication = null) {
                                    selected = if (on) selected - b.index else selected + b.index
                                }
                                .padding(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.size(46.dp).background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(3.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                val pv = b.preview
                                if (pv != null) {
                                    TilesetPreviewImage(
                                        bmp = pv, tileW = cur.tileW, tileH = cur.tileH,
                                        offsetX = b.margin, offsetY = b.margin, spacing = b.spacing,
                                        cols = b.cols, rows = b.rows,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            Spacer(Modifier.width(5.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    b.name, color = if (on) Color.Black else if (b.duplicate) Ep.Sub else Ep.Text,
                                    fontSize = 8.5.sp, fontWeight = FontWeight.Medium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${b.cols}×${b.rows}",
                                    color = if (on) Color.Black.copy(alpha = 0.7f) else Ep.Sub, fontSize = 7.5.sp
                                )
                                if (b.duplicate) {
                                    Text(
                                        i18n("已存在", "Exists", "Sudah ada", "Уже есть"),
                                        color = if (on) Color.Black.copy(alpha = 0.7f) else Ep.Accent, fontSize = 7.5.sp
                                    )
                                }
                            }
                            if (on) Text("✓", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(5.dp))
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ImportChip(i18n("全选", "Select all", "Pilih semua", "Выбрать все"), cur.blocks.isNotEmpty()) {
                    selected = cur.blocks.map { it.index }.toSet()
                }
                ImportChip(i18n("清空选择", "Clear selection", "Hapus pilihan", "Сбросить выбор"), selected.isNotEmpty()) {
                    selected = emptySet()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ImportBtn(i18n("取消", "Cancel", "Batal", "Отмена"), true, false, Modifier.weight(1f)) { onClose() }
            ImportBtn(
                if (selected.isEmpty()) i18n("导入选中", "Import selected", "Impor terpilih", "Импортировать")
                else i18n("导入选中 (${selected.size})", "Import selected (${selected.size})", "Impor terpilih (${selected.size})", "Импортировать (${selected.size})"),
                enabled = cur != null && selected.isNotEmpty(),
                primary = true,
                modifier = Modifier.weight(1f)
            ) {
                val src = cur ?: return@ImportBtn
                val ids = selected.toList()
                MapHub.onImportMapTilesetBlocks?.invoke(src.tabId, ids)
                onClose()
            }
        }
    }
}

@Composable
private fun LibraryImportTab(ctx: android.content.Context, contentMaxH: Dp, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<LibraryTileset>>(emptyList()) }
    var previews by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var storeMode by remember { mutableStateOf(false) }
    var storeSelected by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<String?>(null) }
    fun refresh() {
        scope.launch {
            loading = true
            val res = withContext(Dispatchers.IO) {
                val list = TilesetLibrary.load(ctx)
                val map = HashMap<String, Bitmap>()
                for (e in list) {
                    val bmp = TilesetLibrary.decode(ctx, e)
                    if (bmp != null) map[e.id] = bmp
                }
                list to map
            }
            entries = res.first
            previews = res.second
            selectedIds = selectedIds.filter { id -> res.first.any { it.id == id } }.toSet()
            loading = false
        }
    }
    LaunchedEffect(Unit) { refresh() }
    Column(Modifier.fillMaxWidth().heightIn(max = contentMaxH).verticalScroll(rememberScrollState())) {
        if (!storeMode) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        i18n("内置地块库", "Built-in tile library", "Pustaka ubin bawaan", "Встроенная библиотека плиток"),
                        color = Ep.Text, fontSize = 11.sp, fontWeight = FontWeight.Medium
                    )
                    Text(
                        i18n("可把当前地图地块集存入地块库，也可把地块库地块导出到当前地图",
                            "Store tilesets from this map into the library, or export library tilesets into this map",
                            "Simpan set ubin peta ini ke pustaka, atau ekspor set ubin pustaka ke peta ini",
                            "Сохраняйте наборы плиток карты в библиотеку или экспортируйте наборы из библиотеки на карту"),
                        color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
                    )
                }
                Spacer(Modifier.width(6.dp))
                ImportChip(i18n("＋ 存入", "+ Store", "+ Simpan", "+ Сохранить"), !busy) {
                    storeMode = true
                    storeSelected = emptySet()
                }
            }
            Spacer(Modifier.height(6.dp))
            if (loading) {
                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    Text(i18n("读取地块库中…", "Loading library…", "Memuat pustaka…", "Загрузка библиотеки…"),
                        color = Ep.Sub, fontSize = 9.5.sp)
                }
            } else if (entries.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().height(130.dp)
                        .background(Ep.Panel2, RoundedCornerShape(5.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(5.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(i18n("地块库为空", "Library is empty", "Pustaka kosong", "Библиотека пуста"),
                            color = Ep.Text, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(3.dp))
                        Text(i18n("点右上角「＋ 存入」把当前地图地块集存入地块库",
                                "Tap \"+ Store\" to save tilesets from the current map",
                                "Ketuk \"+ Simpan\" untuk menyimpan set ubin dari peta saat ini",
                                "Нажмите «+ Сохранить», чтобы сохранить наборы плиток текущей карты"),
                            color = Ep.Sub, fontSize = 8.sp, textAlign = TextAlign.Center)
                    }
                }
            } else {
                for (e in entries) {
                    val on = e.id in selectedIds
                    val shape = RoundedCornerShape(5.dp)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(bottom = 5.dp)
                            .epButtonSurface(if (on) Ep.HighlightSel else Ep.Panel2, shape, 0.dp)
                            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, shape)
                            .epClickable(interactionSource = null, indication = null) {
                                selectedIds = if (on) selectedIds - e.id else selectedIds + e.id
                            }
                            .padding(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(48.dp).background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(3.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            val pv = previews[e.id]
                            if (pv != null) {
                                TilesetPreviewImage(
                                    bmp = pv, tileW = e.tileW, tileH = e.tileH,
                                    offsetX = e.margin, offsetY = e.margin, spacing = e.spacing,
                                    cols = e.cols, rows = e.rows,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                e.name, color = if (on) Color.Black else Ep.Text,
                                fontSize = 9.5.sp, fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${e.cols}×${e.rows} · ${e.tileW}×${e.tileH}px",
                                color = if (on) Color.Black.copy(alpha = 0.7f) else Ep.Sub, fontSize = 8.sp
                            )
                            if (pendingDelete == e.id) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(i18n("确认删除？", "Delete?", "Hapus?", "Удалить?"), color = if (on) Color.Black else Ep.DangerSoft, fontSize = 8.sp)
                                    Text(i18n("确认", "Yes", "Ya", "Да"), color = Ep.Danger, fontSize = 8.5.sp, fontWeight = FontWeight.Medium,
                                        modifier = Modifier.epClickable(interactionSource = null, indication = null) {
                                            scope.launch {
                                                withContext(Dispatchers.IO) { TilesetLibrary.remove(ctx, e.id) }
                                                pendingDelete = null
                                                refresh()
                                            }
                                        })
                                    Text(i18n("取消", "No", "Tidak", "Нет"), color = if (on) Color.Black else Ep.Sub, fontSize = 8.5.sp,
                                        modifier = Modifier.epClickable(interactionSource = null, indication = null) { pendingDelete = null })
                                }
                            }
                        }
                        Text(
                            i18n("删除", "Delete", "Hapus", "Удалить"),
                            color = if (on) Color.Black else Ep.DangerSoft, fontSize = 8.5.sp,
                            modifier = Modifier.epClickable(interactionSource = null, indication = null) {
                                pendingDelete = if (pendingDelete == e.id) null else e.id
                                if (pendingDelete == null) selectedIds = selectedIds - e.id
                            }.padding(horizontal = 5.dp, vertical = 4.dp)
                        )
                        if (on) Text("✓", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImportBtn(i18n("取消", "Cancel", "Batal", "Отмена"), true, false, Modifier.weight(1f)) { onClose() }
                ImportBtn(
                    if (selectedIds.isEmpty()) i18n("导出到地图", "Export to map", "Ekspor ke peta", "На карту")
                    else i18n("导出到地图 (${selectedIds.size})", "Export to map (${selectedIds.size})", "Ekspor ke peta (${selectedIds.size})", "На карту (${selectedIds.size})"),
                    enabled = selectedIds.isNotEmpty() && !busy, primary = true, modifier = Modifier.weight(1f)
                ) {
                    val list = entries.filter { it.id in selectedIds }
                    if (list.isNotEmpty()) {
                        MapHub.onImportLibraryTilesets?.invoke(list)
                        onClose()
                    }
                }
            }
        } else {
            // 存入地块库: 选择当前地图地块集块
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ImportChip(i18n("← 返回地块库", "← Back to library", "← Kembali ke pustaka", "← Назад в библиотеку"), !busy) {
                    storeMode = false
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    i18n("选择要存入地块库的地块集", "Choose tilesets to store", "Pilih set ubin untuk disimpan", "Выберите наборы плиток для сохранения"),
                    color = Ep.Text, fontSize = 10.sp, fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(5.dp))
            val blocks = MapHub.tilesetBlocks
            if (blocks.isEmpty()) {
                Text(i18n("当前地图没有地块集", "No tilesets in the current map", "Tidak ada set ubin di peta ini", "На этой карте нет наборов плиток"),
                    color = Ep.Sub, fontSize = 9.sp)
            } else {
                for ((idx, b) in blocks.withIndex()) {
                    val on = idx in storeSelected
                    val shape = RoundedCornerShape(4.dp)
                    Row(
                        Modifier.fillMaxWidth().height(34.dp).padding(bottom = 4.dp)
                            .background(if (on) Ep.HighlightSel else Ep.Panel2, shape)
                            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, shape)
                            .epClickable(interactionSource = null, indication = null) {
                                storeSelected = if (on) storeSelected - idx else storeSelected + idx
                            }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            b.name.ifBlank { i18n("地块集 ${idx + 1}", "Tileset ${idx + 1}", "Set ubin ${idx + 1}", "Набор плиток ${idx + 1}") },
                            color = if (on) Color.Black else Ep.Text, fontSize = 9.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${b.cols}×${b.rows} · ${b.w}×${b.h}px",
                            color = if (on) Color.Black.copy(alpha = 0.7f) else Ep.Sub, fontSize = 8.sp
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (on) "✓" else "", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ImportChip(i18n("全选", "Select all", "Pilih semua", "Все"), blocks.isNotEmpty() && !busy) {
                    storeSelected = blocks.indices.toSet()
                }
                ImportChip(i18n("清空选择", "Clear", "Kosongkan", "Сбросить"), storeSelected.isNotEmpty() && !busy) {
                    storeSelected = emptySet()
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImportBtn(i18n("取消", "Cancel", "Batal", "Отмена"), !busy, false, Modifier.weight(1f)) { storeMode = false }
                ImportBtn(
                    if (busy) i18n("保存中…", "Saving…", "Menyimpan…", "Сохранение…")
                    else if (storeSelected.isEmpty()) i18n("存入地块库", "Store in library", "Simpan ke pustaka", "Сохранить в библиотеку")
                    else i18n("存入地块库 (${storeSelected.size})", "Store (${storeSelected.size})", "Simpan (${storeSelected.size})", "Сохранить (${storeSelected.size})"),
                    enabled = storeSelected.isNotEmpty() && !busy, primary = true, modifier = Modifier.weight(1f)
                ) {
                    val ids = storeSelected.toList()
                    busy = true
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { TilesetLibrary.saveCurrentMapBlocks(ctx, ids) }
                        busy = false
                        android.widget.Toast.makeText(
                            ctx,
                            i18n("已存入 $n 个地块集到地块库", "Stored $n tilesets in library",
                                "Menyimpan $n set ubin ke pustaka", "Сохранено наборов плиток в библиотеку: $n"),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                        storeSelected = emptySet()
                        storeMode = false
                        refresh()
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportField(
    label: String,
    value: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    Column(modifier) {
        Text(label, color = Ep.Sub, fontSize = 8.sp, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier.fillMaxWidth().height(30.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .padding(horizontal = 7.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = Ep.Text, fontSize = 9.5.sp),
                cursorBrush = SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Text(placeholder, color = Ep.Sub, fontSize = 9.sp)
                        inner()
                    }
                }
            )
        }
    }
}

@Composable
private fun ImportChip(label: String, enabled: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    val line = if (danger) Ep.DangerSoft.copy(alpha = if (enabled) 1f else 0.35f) else Ep.Line
    Box(
        Modifier.height(28.dp)
            .epButtonSurface(Ep.Panel2.copy(alpha = if (enabled) 1f else 0.5f), shape, 0.dp)
            .border(1.dp, line, shape)
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                !enabled -> Ep.Sub.copy(alpha = 0.5f)
                danger -> Ep.DangerSoft
                else -> Ep.Text
            },
            fontSize = 8.5.sp, maxLines = 1, softWrap = false
        )
    }
}

@Composable
private fun ImportBtn(
    label: String,
    enabled: Boolean,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier.height(32.dp)
            .epButtonSurface(
                when {
                    !enabled -> Ep.Panel2
                    primary -> Ep.Accent
                    else -> Ep.Panel2
                }, shape, 0.dp
            )
            .border(1.dp, if (primary && enabled) Ep.Accent else Ep.Line, shape)
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                !enabled -> Ep.Sub
                primary -> Ep.Bg
                else -> Ep.Text
            },
            fontSize = 10.sp,
            fontWeight = if (primary && enabled) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
        )
    }
}
