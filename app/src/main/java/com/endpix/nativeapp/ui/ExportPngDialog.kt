package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

// 导出 PNG/WebP(旧项目 ShowExportPNGDialog 本地化):
// 上半屏大预览, 下半屏: 倍率 + 5 种导出模式 + 模式参数 + 输出信息 + 按钮。
@Composable
fun ExportPngDialog(
    currentW: Int,
    currentH: Int,
    thumb: IntArray?,
    onDismiss: () -> Unit,
    onExport: (Int) -> Unit,
    format: String = "PNG",
    allowMultiModes: Boolean = true,
) {
    var scale by remember { mutableIntStateOf(1) }
    var mode by remember { mutableIntStateOf(if (allowMultiModes) 0 else 0) }
    // 文件格式: PNG / WebP(仅单帧); 每次打开默认 PNG
    var fmt by remember {
        mutableStateOf(when (format) { "WebP" -> "WebP"; "Base64" -> "Base64"; else -> "PNG" })
    }
    var cols by remember { mutableIntStateOf(4) }
    var delayMs by remember { mutableIntStateOf(100) }
    var delayText by remember { mutableStateOf("100") }
    val cropMode = CropExportHub.exportOpen
    val info = remember(mode) { ExportOps.infoArray() }
    // 2.5D 叠层状态: 叠层图导出会按当前叠层高度/方向错位
    val d25 = remember { LayerOps.state25D().getOrElse(0) { 0 } != 0 }
    // 裁剪导出: 范围固定为裁剪目标(currentW/H), 不再读整张画布的 info
    val w = if (cropMode) currentW else if (info.getOrElse(0) { 0 } > 0) info[0] else currentW
    val h = if (cropMode) currentH else if (info.getOrElse(1) { 0 } > 0) info[1] else currentH
    // 预览图: 裁剪导出用裁剪像素按比例重采样(不再是 64² 方形缩略图 → 拉伸糊掉);
    // 普通导出沿用引擎 384² 合成缩略图。
    val img = remember(thumb, cropMode, w, h, CropExportHub.pixels) {
        if (cropMode) cropPreviewImage(w, h) else thumbSquareToImage(thumb)
    }
    val frameCount = if (cropMode) 1 else info.getOrElse(2) { 1 }.coerceAtLeast(1)
    val loopA = if (cropMode || !ExportHub.loopOnly) 0 else info.getOrElse(3) { 0 }
    val loopB = if (cropMode || !ExportHub.loopOnly) frameCount - 1
                else info.getOrElse(4) { frameCount - 1 }
    val frames = if (cropMode) 1 else (loopB - loopA + 1).coerceIn(1, frameCount)
    // 图层数: 开启"隐藏图层不导出"时用可见层数(叠层图列数/输出尺寸跟着变)
    val layers = if (cropMode) 1 else {
        val total = info.getOrElse(5) { 1 }.coerceAtLeast(1)
        if (ExportHub.hideHidden) info.getOrElse(6) { total }.coerceAtLeast(1) else total
    }
    val cellW = w.toLong() * scale
    val cellH = h.toLong() * scale
    val gifOk = cellW * cellH <= 64_000_000L
    // WebP 只支持单帧; 切成 WebP 时强制单帧并禁用多帧模式
    val multiEnabled = allowMultiModes && fmt == "PNG"
    LaunchedEffect(fmt) { if ((fmt == "WebP" || fmt == "Base64") && mode != 0) mode = 0 }
    // 导出结果预览: 精灵图/逐帧/叠层按实际导出布局缩小合成; GIF 用帧格动画; 单帧沿用合成缩略图
    val sheetKind = when {
        !multiEnabled || cropMode -> 0
        mode == 1 -> 2
        mode == 2 -> 3
        mode == 3 -> 4
        mode == 4 -> 5
        else -> 0
    }
    val sheet = remember(sheetKind, cols, w, h, ExportHub.hideHidden,
        ExportHub.overlayFramesAcross, ExportHub.overlayReverse, ExportHub.loopOnly) {
        if (sheetKind == 0) null else {
            // 预览必须和导出用同一组原生开关(方向/反序/隐藏层/循环帧)
            ExportOps.setOverlayDir?.invoke(ExportHub.overlayFramesAcross)
            ExportOps.setOverlayRev?.invoke(ExportHub.overlayReverse)
            ExportOps.setSkipHidden?.invoke(ExportHub.hideHidden)
            ExportOps.setLoopOnly?.invoke(ExportHub.loopOnly)
            ExportOps.previewSheet(sheetKind, cols)
        }
    }
    val sheetBmp = remember(sheet) { sheet?.let { exportSheetToImage(it) } }
    var gifFrame by remember { mutableIntStateOf(0) }
    LaunchedEffect(sheetKind, sheetBmp, delayMs) {
        gifFrame = 0
        if (sheetKind == 4 && sheetBmp != null) {
            val nf = (sheet?.getOrNull(5) ?: 1).coerceAtLeast(1)
            while (true) {
                kotlinx.coroutines.delay(delayMs.toLong().coerceIn(20, 60000))
                gifFrame = (gifFrame + 1) % nf
            }
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        MotionDialogCard {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            // ---- 预览区(上 42%) ----
            Box(Modifier.weight(0.36f).fillMaxWidth().background(Color(0xFF1E1E1E))) {
                val shData = sheet
                val previewBmp = sheetBmp ?: img
                if (previewBmp != null) {
                    Canvas(Modifier.fillMaxSize().padding(16.dp)) {
                        // 预览画的是"实际导出结果": 单帧=当前帧合成; 精灵图/逐帧/叠层=整张导出图;
                        // GIF=按帧延迟循环播放单格。
                        val isGif = shData != null && sheetKind == 4
                        val srcW: Int
                        val srcH: Int
                        val gifOff: IntOffset
                        if (shData != null) {
                            srcW = if (isGif) shData[2] else shData[0]
                            srcH = if (isGif) shData[3] else shData[1]
                            val c = shData[4].coerceAtLeast(1)
                            val nf = shData[5].coerceAtLeast(1)
                            val fi = if (nf > 0) gifFrame % nf else 0
                            gifOff = IntOffset((fi % c) * shData[2], (fi / c) * shData[3])
                        } else {
                            srcW = w
                            srcH = h
                            gifOff = IntOffset.Zero
                        }
                        val sc = minOf(size.width / srcW, size.height / srcH).coerceAtLeast(0.0001f)
                        val dw = srcW * sc
                        val dh = srcH * sc
                        val dx = (size.width - dw) * 0.5f
                        val dy = (size.height - dh) * 0.5f
                        // 预览底(仿小地图背景模式): 0=棋盘格 1=棋盘色A 2=棋盘色B 3=深色
                        when (ExportHub.previewBg) {
                            1 -> drawRect(Color(ExportHub.chkA), Offset(dx, dy), Size(dw, dh))
                            2 -> drawRect(Color(ExportHub.chkB), Offset(dx, dy), Size(dw, dh))
                            3 -> drawRect(Color(0xFF1E1E1E), Offset(dx, dy), Size(dw, dh))
                            else -> {
                                val cell = 8.dp.toPx()
                                var yy = dy
                                var row = 0
                                while (yy < dy + dh) {
                                    val hh = minOf(cell, dy + dh - yy)
                                    var xx = dx
                                    var col = 0
                                    while (xx < dx + dw) {
                                        val ww = minOf(cell, dx + dw - xx)
                                        drawRect(
                                            Color(if ((row + col) % 2 == 0) ExportHub.chkA else ExportHub.chkB),
                                            Offset(xx, yy), Size(ww, hh)
                                        )
                                        xx += cell; col++
                                    }
                                    yy += cell; row++
                                }
                            }
                        }
                        if (isGif) {
                            drawImage(
                                previewBmp,
                                srcOffset = gifOff,
                                srcSize = IntSize(shData!![2], shData[3]),
                                dstOffset = IntOffset(dx.toInt(), dy.toInt()),
                                dstSize = IntSize(maxOf(2, dw.toInt()), maxOf(2, dh.toInt())),
                                filterQuality = FilterQuality.None
                            )
                        } else {
                            drawImage(
                                previewBmp,
                                dstOffset = IntOffset(dx.toInt(), dy.toInt()),
                                dstSize = IntSize(maxOf(2, dw.toInt()), maxOf(2, dh.toInt())),
                                filterQuality = FilterQuality.None
                            )
                        }
                        // 导出水印预览: 精灵图/叠层图水印烘在整张成品上; 逐帧每张各自带水印, GIF 不支持
                        var wmOutW = w.toFloat() * scale
                        var wmOutH = h.toFloat() * scale
                        val wmDraw = when {
                            shData == null -> true
                            mode == 1 -> {
                                val rows = (frames + cols - 1) / cols
                                wmOutW = w.toFloat() * scale * cols
                                wmOutH = h.toFloat() * scale * rows
                                true
                            }
                            mode == 4 -> {
                                wmOutW = w.toFloat() * scale * layers
                                wmOutH = h.toFloat() * scale * frames
                                true
                            }
                            else -> false
                        }
                        if (wmDraw && ExportHub.wmOn && ExportHub.wmAlpha > 0) {
                            if (wmOutW > 0f && wmOutH > 0f && dw > 0f && dh > 0f) {
                                val text = ExportHub.wmText.ifBlank {
                                    ExportHub.wmBaseText.ifBlank { "Endpix" }
                                }
                                val nc = drawContext.canvas.nativeCanvas
                                clipRect(dx, dy, dx + dw, dy + dh) {
                                    val save = nc.save()
                                    nc.translate(dx, dy)
                                    nc.scale(dw / wmOutW, dh / wmOutH)
                                    drawExportWatermarkText(
                                        nc, wmOutW, wmOutH,
                                        text, ExportHub.wmAlpha,
                                        (ExportHub.wmSize.coerceIn(8, 96) * scale).toFloat(),
                                        ExportHub.wmColor, scale.toFloat(),
                                        densityPct = ExportHub.wmDensity
                                    )
                                    nc.restoreToCount(save)
                                }
                            }
                        }
                    }
                } else {
                    Text(i18n("无预览"), color = Ep.Sub, fontSize = 10.sp, modifier = Modifier.align(Alignment.Center))
                }
                // 预览底切换(仿小地图: 棋盘格/A/B/深色), 点按循环
                Row(
                    Modifier.align(Alignment.TopStart).padding(10.dp)
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                        .epClickable(interactionSource = null, indication = null) {
                            ExportHub.cyclePreviewBg()
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Canvas(Modifier.size(14.dp)) {
                        val half = size.width / 2f
                        val ca = Color(ExportHub.chkA)
                        val cb = Color(ExportHub.chkB)
                        when (ExportHub.previewBg) {
                            1 -> drawRect(ca)
                            2 -> drawRect(cb)
                            3 -> drawRect(Color(0xFF1E1E1E))
                            else -> {
                                drawRect(ca, Offset.Zero, Size(half, half))
                                drawRect(cb, Offset(half, 0f), Size(half, half))
                                drawRect(cb, Offset(0f, half), Size(half, half))
                                drawRect(ca, Offset(half, half), Size(half, half))
                            }
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(i18n("预览底: ") + ExportHub.previewBgName(), color = Ep.Text, fontSize = 9.sp)
                }
            }
            // ---- 选项区(下 58%) ----
            Column(
                Modifier.weight(0.64f).fillMaxWidth()
                    .background(Ep.Panel)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)
            ) {
                Text(if (allowMultiModes) i18n("导出图像文件") else i18n("导出 $format", "Export $format", "Ekspor $format", "Экспорт $format"), color = Ep.Text, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                if (allowMultiModes) {
                    Spacer(Modifier.height(5.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(i18n("文件格式"), color = Ep.Sub, fontSize = 11.sp)
                        Spacer(Modifier.weight(1f))
                        ExpFmtChip("PNG", fmt == "PNG") { fmt = "PNG" }
                        Spacer(Modifier.width(4.dp))
                        ExpFmtChip("WebP", fmt == "WebP") { fmt = "WebP" }
                        Spacer(Modifier.width(4.dp))
                        ExpFmtChip("Base64", fmt == "Base64") { fmt = "Base64" }
                    }
                    if (fmt == "WebP") {
                        Spacer(Modifier.height(2.dp))
                        Text(i18n("WebP 仅支持单帧图像（无损、保留透明）。"),
                            color = Ep.Sub, fontSize = 8.sp)
                    }
                    if (fmt == "Base64") {
                        Spacer(Modifier.height(2.dp))
                        Text(i18n("Base64 仅支持单帧：把 PNG 编码成 base64 文本文件（.txt）。"),
                            color = Ep.Sub, fontSize = 8.sp)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("放大倍率"), color = Ep.Sub, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${scale}x", color = Ep.Text, fontSize = 13.sp)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ExpStepBtn("−", enabled = scale > 1) { if (scale > 1) scale-- }
                    Spacer(Modifier.width(8.dp))
                    Row(Modifier.weight(1f).height(10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        repeat(10) { i ->
                            Box(Modifier.weight(1f).fillMaxHeight().background(
                                if (i < scale) Ep.Accent else Color(0xFF2A3038), RoundedCornerShape(1.dp)))
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    ExpStepBtn("+", enabled = scale < 10) { if (scale < 10) scale++ }
                }
                Spacer(Modifier.height(4.dp))
                Text(i18n("导出模式"), color = Ep.Sub, fontSize = 11.sp)
                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val names = listOf(i18n("单帧"), i18n("精灵图"), i18n("逐帧"), "GIF", i18n("叠层图"))
                    for (i in names.indices) {
                        ExpModeChip(names[i], on = mode == i, enabled = multiEnabled) {
                            if (multiEnabled) mode = i
                        }
                    }
                }
                // 隐藏图层不导出: 叠层图列数/预览/成品都不含隐藏层
                if (allowMultiModes) {
                    Spacer(Modifier.height(5.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(i18n("隐藏图层不导出"), color = Ep.Sub, fontSize = 11.sp)
                        Spacer(Modifier.weight(1f))
                        Text(if (ExportHub.hideHidden) i18n("开") else i18n("关"),
                            color = if (ExportHub.hideHidden) Ep.Text else Ep.Sub, fontSize = 10.sp)
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.width(44.dp).height(22.dp)
                                .background(if (ExportHub.hideHidden) Ep.HighlightSel else Ep.Panel2,
                                    RoundedCornerShape(9.dp))
                                .border(1.dp, if (ExportHub.hideHidden) Ep.HighlightSel else Ep.Line,
                                    RoundedCornerShape(9.dp))
                                .epClickable(interactionSource = null, indication = null) {
                                    val v = !ExportHub.hideHidden
                                    ExportOps.setSkipHidden?.invoke(v)   // 先同步原生, 预览重算才读得到
                                    ExportHub.hideHidden = v
                                }
                                .padding(2.dp),
                            contentAlignment = if (ExportHub.hideHidden) Alignment.CenterEnd
                                               else Alignment.CenterStart
                        ) {
                            Box(Modifier.size(16.dp).background(if (ExportHub.hideHidden) Color.Black else Color.White, RoundedCornerShape(8.dp)))
                        }
                    }
                }
                // ---- 模式参数 ----
                when (mode) {
                    1 -> {
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(i18n("每行帧数"), color = Ep.Sub, fontSize = 11.sp)
                            Spacer(Modifier.weight(1f))
                            ExpStepBtn("−", enabled = cols > 1) { cols = (cols - 1).coerceAtLeast(1) }
                            Text("$cols", color = Ep.Text, fontSize = 12.sp,
                                textAlign = TextAlign.Center, modifier = Modifier.width(34.dp))
                            ExpStepBtn("+", enabled = cols < 10) { cols = (cols + 1).coerceAtMost(10) }
                        }
                    }
                    3 -> {
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(i18n("帧延迟"), color = Ep.Sub, fontSize = 11.sp)
                            Spacer(Modifier.weight(1f))
                            Box(
                                Modifier.width(92.dp).height(30.dp)
                                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                BasicTextField(
                                    value = delayText,
                                    onValueChange = { t ->
                                        val d = t.filter { it.isDigit() }.take(5)
                                        delayText = d
                                        d.toIntOrNull()?.let {
                                            delayMs = it.coerceIn(20, 60000)
                                        }
                                    },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    textStyle = TextStyle(
                                        color = Ep.Text, fontSize = 12.sp,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                                    ),
                                    cursorBrush = SolidColor(Ep.Accent),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("ms", color = Ep.Sub, fontSize = 10.sp)
                        }
                    }
                    4 -> {
                        // 叠层图排列方向(与导入叠层列表一致): 默认横排图层·竖排帧, 可切成横排帧
                        Spacer(Modifier.height(5.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            ExpModeChip(i18n("横排图层·竖排帧"), on = !ExportHub.overlayFramesAcross,
                                enabled = true) {
                                ExportOps.setOverlayDir?.invoke(false)
                                ExportHub.overlayFramesAcross = false
                            }
                            ExpModeChip(i18n("横排帧·竖排图层"), on = ExportHub.overlayFramesAcross,
                                enabled = true) {
                                ExportOps.setOverlayDir?.invoke(true)
                                ExportHub.overlayFramesAcross = true
                            }
                            ExpModeChip(i18n("反序"), on = ExportHub.overlayReverse,
                                enabled = true) {
                                val v = !ExportHub.overlayReverse
                                // 先同步原生再改状态, 预览重算才读得到
                                ExportOps.setOverlayRev?.invoke(v)
                                ExportHub.overlayReverse = v
                            }
                        }
                    }
                }
                // 按循环帧导出: 默认只导出时间轴循环区间; 关=全部帧
                if (multiEnabled && mode >= 1 && !cropMode) {
                    Spacer(Modifier.height(5.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(i18n("按循环帧导出"), color = Ep.Sub, fontSize = 11.sp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (ExportHub.loopOnly) i18n(
                                "第 ${loopA + 1}–${loopB + 1} 帧 / 共 $frameCount 帧",
                                "Frames ${loopA + 1}–${loopB + 1} / $frameCount",
                                "Bingkai ${loopA + 1}–${loopB + 1} / $frameCount"
                            , "Кадры ${loopA + 1}–${loopB + 1} / $frameCount")
                            else i18n("全部 $frameCount 帧", "All $frameCount frames", "Semua $frameCount bingkai", "Все $frameCount кадры"),
                            color = Ep.Sub, fontSize = 8.5.sp
                        )
                        Spacer(Modifier.weight(1f))
                        Text(if (ExportHub.loopOnly) i18n("开") else i18n("关"),
                            color = if (ExportHub.loopOnly) Ep.Text else Ep.Sub, fontSize = 10.sp)
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.width(44.dp).height(22.dp)
                                .background(if (ExportHub.loopOnly) Ep.HighlightSel else Ep.Panel2,
                                    RoundedCornerShape(9.dp))
                                .border(1.dp, if (ExportHub.loopOnly) Ep.HighlightSel else Ep.Line,
                                    RoundedCornerShape(9.dp))
                                .epClickable(interactionSource = null, indication = null) {
                                    val v = !ExportHub.loopOnly
                                    ExportOps.setLoopOnly?.invoke(v)
                                    ExportHub.loopOnly = v
                                }
                                .padding(2.dp),
                            contentAlignment = if (ExportHub.loopOnly) Alignment.CenterEnd
                                               else Alignment.CenterStart
                        ) {
                            Box(Modifier.size(16.dp).background(if (ExportHub.loopOnly) Color.Black else Color.White, RoundedCornerShape(8.dp)))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                val outDesc = when (mode) {
                    1 -> {
                        val rows = (frames + cols - 1) / cols
                        i18n(
                            "输出: ${cellW * cols}×${cellH * rows}（${cols}列 × ${rows}行，共${frames}帧）",
                            "Output: ${cellW * cols}×${cellH * rows} (${cols} cols × ${rows} rows, ${frames} frames total)",
                            "Output: ${cellW * cols}×${cellH * rows} (${cols} kolom × ${rows} baris, total ${frames} bingkai)"
                        , "Вывод: ${cellW * cols}×${cellH * rows} (${cols} столбцов × ${rows} строк, всего ${frames} кадров)")
                    }
                    2 -> i18n(
                        "输出: ${cellW}×${cellH} × ${frames} 张 PNG（打包为 zip）",
                        "Output: ${cellW}×${cellH} × ${frames} PNG files (zipped)",
                        "Output: ${cellW}×${cellH} × ${frames} file PNG (di-zip)"
                    , "Вывод: ${cellW}×${cellH} × ${frames} PNG-файлы (в архиве).")
                    3 -> i18n(
                        "输出: ${cellW}×${cellH} GIF（${delayMs}ms/帧，共${frames}帧）",
                        "Output: ${cellW}×${cellH} GIF (${delayMs}ms/frame, ${frames} frames total)",
                        "Output: ${cellW}×${cellH} GIF (${delayMs}ms/bingkai, total ${frames} bingkai)"
                    , "Выход: ${cellW}×${cellH} GIF (${delayMs}мс/кадр, всего ${frames} кадров)")
                    4 -> if (ExportHub.overlayFramesAcross)
                        i18n(
                            "输出: ${cellW * frames}×${cellH * layers}（${frames}帧 × ${layers}层，横排帧）",
                            "Output: ${cellW * frames}×${cellH * layers} (${frames} frames × ${layers} layers, frames across)",
                            "Output: ${cellW * frames}×${cellH * layers} (${frames} bingkai × ${layers} lapisan, bingkai menyamping)"
                        , "Выход: ${cellW * frames}×${cellH * layers} (${frames} кадров × ${layers} слоев, кадров поперек)")
                    else
                        i18n(
                            "输出: ${cellW * layers}×${cellH * frames}（${layers}层 × ${frames}帧，横排层）",
                            "Output: ${cellW * layers}×${cellH * frames} (${layers} layers × ${frames} frames, layers across)",
                            "Output: ${cellW * layers}×${cellH * frames} (${layers} lapisan × ${frames} bingkai, lapisan menyamping)"
                        , "Выход: ${cellW * layers}×${cellH * frames} (${layers} слоев × ${frames} кадров, слои поперек)")
                    else -> i18n("输出: ${cellW}×${cellH}", "Output: ${cellW}×${cellH}", "Output: ${cellW}×${cellH}", "Выход: ${cellW}×${cellH}")
                }
                Text(
                    i18n(
                        "画布: ${w}×${h}  帧: ${frames}/${frameCount}  图层: ${layers}\n$outDesc",
                        "Canvas: ${w}×${h}  Frames: ${frames}/${frameCount}  Layers: ${layers}\n$outDesc",
                        "Kanvas: ${w}×${h}  Bingkai: ${frames}/${frameCount}  Lapisan: ${layers}\n$outDesc"
                    , "Холст: ${w}×${h} Кадры: ${frames}/${frameCount} Слои: ${layers}\n$outDesc"),
                    color = Ep.Sub, fontSize = 9.5.sp, lineHeight = 13.sp
                )
                Text(
                    when (mode) {
                        1 -> i18n("精灵图: 按当前循环区间逐帧铺进一张 PNG，透明区保留。")
                        2 -> i18n("逐帧: 每帧一张 PNG，全部打包成一个 zip 保存。")
                        3 -> i18n("GIF: 每帧独立 256 色量化 + LZW，透明背景保留；帧延迟可直接输入 20–60000ms。")
                        4 -> {
                            val dir = if (ExportHub.overlayFramesAcross) i18n("左右按帧、上下按图层（第0层在最下）")
                                      else i18n("左右按图层、上下按帧")
                            val rev = if (ExportHub.overlayReverse) i18n("；反序") else ""
                            if (d25) i18n(
                                "叠层图: $dir$rev；已按当前 2.5D 叠层高度/视角错位导出。",
                                "Overlay: $dir$rev; exported with the current 2.5D stack height and view offset.",
                                "Overlay: $dir$rev; diekspor dengan tinggi tumpukan dan offset sudut pandang 2.5D saat ini."
                            , "Наложение: $dir$rev; экспортируется с текущей высотой стека 2.5D и смещением вида.")
                            else i18n(
                                "叠层图: $dir$rev，每格是该层原始像素。",
                                "Overlay: $dir$rev; each cell holds that layer's raw pixels.",
                                "Overlay: $dir$rev; tiap sel berisi piksel asli lapisan itu."
                            , "Наложение: $dir$rev; каждая ячейка содержит необработанные пиксели этого слоя.")
                        }
                        else -> if (cropMode) i18n("按裁剪目标区域导出 PNG（保留透明像素）。")
                        else if (fmt == "WebP") i18n("无损 WebP（保留透明）；上限 16383×16383。")
                        else if (fmt == "Base64") i18n("单帧 PNG 转 base64 文本（不含 data URI 前缀）。")
                        else i18n("按完整画布、实际尺寸导出 PNG（不裁剪透明边）。")
                    },
                    color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
                if (mode == 3 && !gifOk) {
                    Text(i18n("单帧超过 6400 万像素，GIF 内存不足，请降低倍率。"),
                        color = Color(0xFFE07070), fontSize = 8.sp, modifier = Modifier.padding(top = 2.dp))
                }
                // ---- 导出水印: 只在本次导出生效(不写回画布/项目) ----
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("导出水印"), color = Ep.Sub, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    Text(if (ExportHub.wmOn) i18n("开") else i18n("关"),
                        color = if (ExportHub.wmOn) Ep.Text else Ep.Sub, fontSize = 10.sp)
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.width(44.dp).height(22.dp)
                            .background(if (ExportHub.wmOn) Ep.HighlightSel else Ep.Panel2,
                                RoundedCornerShape(9.dp))
                            .border(1.dp, if (ExportHub.wmOn) Ep.HighlightSel else Ep.Line,
                                RoundedCornerShape(9.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                ExportHub.wmOn = !ExportHub.wmOn
                            }
                            .padding(2.dp),
                        contentAlignment = if (ExportHub.wmOn) Alignment.CenterEnd
                                           else Alignment.CenterStart
                    ) {
                        Box(Modifier.size(16.dp).background(if (ExportHub.wmOn) Color.Black else Color.White, RoundedCornerShape(8.dp)))
                    }
                }
                if (ExportHub.wmOn) {
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier.fillMaxWidth().height(26.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (ExportHub.wmText.isEmpty()) {
                            Text(i18n("水印文字（默认 Endpix）"), color = Ep.Sub, fontSize = 9.sp)
                        }
                        BasicTextField(
                            value = ExportHub.wmText,
                            onValueChange = { ExportHub.wmText = it.take(24) },
                            singleLine = true,
                            textStyle = TextStyle(color = Ep.Text, fontSize = 10.sp),
                            cursorBrush = SolidColor(Ep.Accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    SubSlider(i18n("透明"), (ExportHub.wmAlpha / 100f).coerceIn(0f, 1f),
                        "${ExportHub.wmAlpha}%",
                        { f ->
                            val v = (f * 100f).roundToInt().coerceIn(0, 100)
                            if (v != ExportHub.wmAlpha) ExportHub.wmAlpha = v
                        }, gestureKey = "wmAlpha") {
                        drawRect(Color(0xFF30363D))
                        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Ep.Accent)))
                    }
                    SubSlider(i18n("大小"), ((ExportHub.wmSize - 8) / 88f).coerceIn(0f, 1f),
                        "${ExportHub.wmSize}px",
                        { f ->
                            val v = (8f + f * 88f).roundToInt().coerceIn(8, 96)
                            if (v != ExportHub.wmSize) ExportHub.wmSize = v
                        }, gestureKey = "wmSize") {
                        drawRect(Color(0xFF30363D))
                        drawRect(Brush.horizontalGradient(
                            listOf(Ep.Accent.copy(alpha = 0.35f), Ep.Accent)))
                    }
                    SubSlider(i18n("密度"), ((ExportHub.wmDensity - 20) / 280f).coerceIn(0f, 1f),
                        "${ExportHub.wmDensity}%",
                        { f ->
                            val v = (20f + f * 280f).roundToInt().coerceIn(20, 300)
                            if (v != ExportHub.wmDensity) ExportHub.wmDensity = v
                        }, gestureKey = "wmDensity") {
                        drawRect(Color(0xFF30363D))
                        drawRect(Brush.horizontalGradient(
                            listOf(Ep.Accent.copy(alpha = 0.25f), Ep.Accent)))
                    }
                    if (mode == 3) {
                        Text(i18n("GIF 导出暂不支持水印（其余模式生效）"),
                            color = Ep.Sub, fontSize = 8.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    if (mode == 2) {
                        Text(i18n("逐帧导出时每帧图片各自带水印（预览里不叠加）"),
                            color = Ep.Sub, fontSize = 8.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.width(96.dp).height(34.dp)
                            .background(if (mode == 3 && !gifOk) Ep.Panel2 else Ep.Accent, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                if (!(mode == 3 && !gifOk)) {
                                    ExportHub.format = fmt
                                    ExportHub.mode = mode
                                    ExportHub.cols = cols
                                    ExportHub.delayMs = delayMs
                                    ExportOps.setSkipHidden?.invoke(ExportHub.hideHidden)
                                    ExportOps.setOverlayDir?.invoke(ExportHub.overlayFramesAcross)
                                    onExport(scale)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(i18n("导出"), color = if (mode == 3 && !gifOk) Ep.Sub else Ep.Bg,
                            fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.width(96.dp).height(34.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) { onDismiss() },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("取消"), color = Ep.Text, fontSize = 13.sp) }
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        }
    }
}

@Composable
private fun ExpStepBtn(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp, 28.dp).background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(text, color = if (enabled) Ep.Text else Ep.Sub, fontSize = 15.sp) }
}

@Composable
private fun RowScope.ExpModeChip(text: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f).height(24.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = when {
            on -> Color.Black
            enabled -> Ep.Text
            else -> Ep.Sub.copy(alpha = 0.55f)
        }, fontSize = 8.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun ExpFmtChip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.width(58.dp).height(24.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (on) Color.Black else Ep.Text, fontSize = 8.sp, maxLines = 1, softWrap = false)
    }
}

/** 原生导出预览: [sw,sh,cellW,cellH,cols,frames, ...ARGB] → ImageBitmap。 */
private fun exportSheetToImage(data: IntArray): ImageBitmap? {
    if (data.size < 6) return null
    val w = data[0]
    val h = data[1]
    if (w <= 0 || h <= 0 || data.size < 6 + w * h) return null
    return try {
        android.graphics.Bitmap.createBitmap(
            data, 6, w, w, h, android.graphics.Bitmap.Config.ARGB_8888
        ).asImageBitmap()
    } catch (_: Throwable) {
        null
    }
}

/**
 * 裁剪目标 → 比例正确的高分辨率预览位图。
 * 旧实现用 64×64 方形缩略图拉成裁剪宽高比, 细节丢失且采样糊;
 * 这里直接读裁剪像素(预乘 ABGR), 最长边≤1024, 最近邻采样保持像素锐利。
 */
private fun cropPreviewImage(w: Int, h: Int): ImageBitmap? {
    val px = CropExportHub.pixels ?: return null
    if (w <= 0 || h <= 0 || px.size < w * h) return null
    val maxSide = 1024
    val k = minOf(1.0, maxSide.toDouble() / maxOf(w, h))
    val pw = maxOf(1, (w * k).toInt())
    val ph = maxOf(1, (h * k).toInt())
    val argb = IntArray(pw * ph)
    for (y in 0 until ph) {
        val sy = (y.toLong() * h / ph).toInt().coerceIn(0, h - 1)
        for (x in 0 until pw) {
            val sx = (x.toLong() * w / pw).toInt().coerceIn(0, w - 1)
            val c = px[sy * w + sx]
            val a = (c ushr 24) and 255
            argb[y * pw + x] = if (a == 0) 0 else {
                val r = (((c and 255) * 255 + a / 2) / a).coerceAtMost(255)
                val g = ((((c ushr 8) and 255) * 255 + a / 2) / a).coerceAtMost(255)
                val b = ((((c ushr 16) and 255) * 255 + a / 2) / a).coerceAtMost(255)
                (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
    return try {
        android.graphics.Bitmap.createBitmap(
            argb, pw, ph, android.graphics.Bitmap.Config.ARGB_8888
        ).asImageBitmap()
    } catch (_: Throwable) { null }
}
