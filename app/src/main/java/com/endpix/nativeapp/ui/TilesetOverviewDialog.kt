package com.endpix.nativeapp.ui

import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 地块集总览(真正全屏): 总览态/放大态两层交互.
 *
 * - 总览态: 按 MapHub.tilesetBlocks 把每张源地块集整块 fit 显示, 点块进入放大态(不直接选地块);
 *   顶部为标题/图集信息/✕, 底部一排悬浮胶囊按钮, 窄屏时整行横向滚动.
 * - 放大态: 只显示该块并尽量铺满中间区域, 顶部改为 返回/块名/提示 + ✕, 底部按钮隐藏;
 *   点地块选中后自动回总览, 点块外边缘/返回键回总览, 只有 ✕ 或总览态返回键关闭整个总览.
 * - 外层只有 0.68 黑遮罩, 地块直接画在遮罩上; 除块自身蓝框/格线外无任何总览边框或底板.
 * - 多块用左右+上下网格: gridCols = min(ceil(sqrt(n)), n); 每格尽量 1:1 正方形;
 *   网格整体居中, 最后一行不足列数时该行单独水平居中.
 * - 每块只裁源矩形(block.x/y/w/h), 不拆 tile、不做单片预览.
 * - 块外框用 Ep.Accent 1.5dp; 块内按 tileW/H/margin/spacing 画地块格线(含最后行/列).
 * - 点击按 local col/row 换算全局 id = (atlasRow + localRow)*atlasCols + localCol + 1.
 */
@Composable
fun TilesetOverviewDialog() {
    if (!MapHub.showTilesetOverview) return

    // 当前放大的块(null=总览态); 关闭总览时随本层一起销毁
    var focused by remember { mutableStateOf<MapTilesetBlock?>(null) }
    // 打开/关闭缓冲动画: shown 首帧为 false, 避免整层第一帧以全亮闪出
    var shown by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val scope = rememberCoroutineScope()
    val openProgress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "tilesetOpen"
    )
    val closeProgress by animateFloatAsState(
        targetValue = if (closing) 1f else 0f,
        animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
        label = "tilesetClose"
    )
    // 打开 0→1 与关闭 0→1 叠加: 遮罩 0→0.68→0, 内容 alpha 1→0, 关闭时 scale 轻缩到 0.98
    val appear = openProgress * (1f - closeProgress)
    val contentScale = 0.96f + 0.04f * openProgress - 0.02f * closeProgress
    // 关闭总览: 先播放 140ms 淡出再真正关闭; closing 防重复触发(✕/返回键/点遮罩共用)
    val requestClose: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                delay(150)
                MapHub.showTilesetOverview = false
            }
        }
    }
    // 不用 Dialog 窗口: 直接在 MainScreen 顶层铺满, 避免 Dialog 被系统栏顶出屏幕导致底部按钮被裁
    // 返回键: 放大态先回总览, 总览态才播放淡出并关闭整个总览
    BackHandler {
        if (focused != null) focused = null else requestClose()
    }

    val bmp = MapHub.tileset
    val img = remember(bmp) { bmp?.asImageBitmap() }
    val cols = MapHub.tsCols
    val rows = MapHub.tsRows
    val tileW = MapHub.tsTileW
    val tileH = MapHub.tsTileH
    val margin = MapHub.tsMargin.coerceAtLeast(0)
    val spacing = MapHub.tsSpacing.coerceAtLeast(0)

    // 读取当前地图的源地块集分块; 空/越界时回退一块覆盖整张 atlas.
    val storedBlocks = MapHub.tilesetBlocks
    val blocks = remember(img, storedBlocks, cols, rows, tileW, tileH, margin, spacing) {
        if (img == null) {
            emptyList()
        } else {
            val fallback = MapHub.defaultTilesetBlock(img.width, img.height, cols, rows)
            val valid = storedBlocks.isNotEmpty() && storedBlocks.all { b ->
                b.w > 0 && b.h > 0 && b.x >= 0 && b.y >= 0 &&
                    b.x + b.w <= img.width && b.y + b.h <= img.height &&
                    b.cols > 0 && b.rows > 0 && b.atlasCols > 0 && b.atlasRow >= 0
            }
            if (valid) storedBlocks else listOf(fallback)
        }
    }
    // 导入/换图导致块变化时退出放大态, 避免 focused 指向已不存在的块
    LaunchedEffect(blocks) { focused = null }
    val focus = focused

    Box(Modifier.fillMaxSize()) {
        // 遮罩层: 只负责背景与点空白关闭; 透明度随打开/关闭动画同步 0→0.68→0
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.68f * appear))
                // 放大态点遮罩只回总览, 总览态点遮罩播放淡出后关闭
                .clickable(interactionSource = null, indication = null) {
                    if (focused != null) focused = null else requestClose()
                }
        )
        // 内容层: 整体淡入 + 0.96→1 轻微放大; 关闭时 alpha→0, scale→0.98
        // 只做绘制变换, 不加 clickable, 不拦截内部原有点击
        Column(
            Modifier.fillMaxSize()
                .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                .graphicsLayer {
                    alpha = appear
                    scaleX = contentScale
                    scaleY = contentScale
                }
        ) {
            // 标题条: 52dp 深色条, 无边框; 总览态显示标题/图集信息, 放大态显示返回/块名/提示
            Row(
                Modifier.fillMaxWidth().height(52.dp)
                    // 半透明标题条: 从屏幕顶端开始盖住性能栏文字, 不画边框
                    .background(Color.Black.copy(alpha = 0.95f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp)
                    // 标题行吃点击, 避免点标题旁空白误关总览
                    .clickable(interactionSource = null, indication = null) { },
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (focus != null) {
                    // 30dp 半透明方钮: 回总览
                    Box(
                        Modifier.size(30.dp)
                            .background(Ep.Panel.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                            .clickable(interactionSource = null, indication = null) { focused = null },
                        contentAlignment = Alignment.Center
                    ) { Text("←", color = Ep.Sub, fontSize = 13.sp) }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        focus.name.ifBlank { "地块集" },
                        color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 120.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "选中自动返回",
                        color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Text("地块集总览", color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(6.dp))
                    if (bmp != null) {
                        Text(
                            "${blocks.size} 块 · ${cols}×${rows} 格 · ${bmp.width}×${bmp.height}px",
                            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.width(6.dp))
                // 30dp 半透明方钮: 关闭整个总览(先播放淡出)
                Box(
                    Modifier.size(30.dp)
                        .background(Ep.Panel.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                        .clickable(interactionSource = null, indication = null) { requestClose() },
                    contentAlignment = Alignment.Center
                ) { Text("✕", color = Ep.Sub, fontSize = 13.sp) }
            }

            Spacer(Modifier.height(4.dp))

            // 中间内容: 总览 ⇄ 放大用 AnimatedContent 交叉淡入淡出/缩放; 容器自身不加 clickable
            AnimatedContent(
                targetState = focus,
                transitionSpec = {
                    // 进入放大: 新内容 fadeIn+scaleIn; 回总览: 旧内容 fadeOut+scaleOut
                    if (targetState != null) {
                        (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                            scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.92f) togetherWith
                            fadeOut(tween(140, easing = FastOutSlowInEasing)))
                            .using(SizeTransform(clip = false))
                    } else {
                        (fadeIn(tween(140, easing = FastOutSlowInEasing)) togetherWith
                            (fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                scaleOut(tween(140, easing = FastOutSlowInEasing), targetScale = 1.04f)))
                            .using(SizeTransform(clip = false))
                    }
                },
                label = "tilesetFocus",
                modifier = Modifier.fillMaxWidth().weight(1f).padding(2.dp)
            ) { target ->
                if (img == null || blocks.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("无地块集", color = Ep.Sub, fontSize = 12.sp)
                    }
                } else if (target != null) {
                    // 放大态: 只显示这一块, 尽量铺满中间可用区域, 方便点地块
                    BoxWithConstraints(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        // 放大块四周的吃点击层: 点边缘回总览, 不关整个总览
                        Box(
                            Modifier.fillMaxSize()
                                .clickable(interactionSource = null, indication = null) { focused = null }
                        )
                        // 按地块集原始宽高比算出精确显示尺寸, 不留 letterbox 死区:
                        // 这样块外任意空白都是"边缘", 点一下就能回总览
                        val maxW = (maxWidth * 0.94f).value
                        val maxH = (maxHeight * 0.90f).value
                        val fitScale = minOf(
                            maxW / target.w.coerceAtLeast(1),
                            maxH / target.h.coerceAtLeast(1)
                        ).coerceAtLeast(0.01f)
                        val viewW = (target.w * fitScale).coerceAtLeast(1f)
                        val viewH = (target.h * fitScale).coerceAtLeast(1f)
                        TilesetBlockView(
                            atlas = img,
                            block = target,
                            tileW = tileW,
                            tileH = tileH,
                            margin = margin,
                            spacing = spacing,
                            modifier = Modifier.width(viewW.dp).height(viewH.dp),
                            interactive = true,
                            onPicked = { focused = null }
                        )
                    }
                } else {
                    // 多块显示区: 无背景/无边框/无圆角, 地块直接画在遮罩上, 只留极小内边距;
                    // 每格尽量正方形, 网格整体居中, 最后一行不足列数时单独居中
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val gap = 6.dp
                        val blockCount = blocks.size
                        // 2 块=2 列, 3 块=2 列 2 行, 4 块=2×2; 不排成一竖条
                        val gridCols = minOf(ceil(sqrt(blockCount.toFloat())).toInt(), blockCount)
                            .coerceAtLeast(1)
                        val gridRows = (blockCount + gridCols - 1) / gridCols
                        // cell 取宽/高约束下的较小值, 保证近似 1:1 且整体放得下
                        val cell = minOf(
                            (maxWidth - gap * (gridCols - 1)) / gridCols,
                            (maxHeight - gap * (gridRows - 1)) / gridRows
                        ).coerceAtLeast(1.dp)
                        val gridH = cell * gridRows + gap * (gridRows - 1)
                        val startY = (maxHeight - gridH) / 2
                        for (r in 0 until gridRows) {
                            val rowStart = r * gridCols
                            val rowCount = minOf(gridCols, blockCount - rowStart)
                            val rowW = cell * rowCount + gap * (rowCount - 1)
                            val startX = (maxWidth - rowW) / 2
                            for (c in 0 until rowCount) {
                                val block = blocks[rowStart + c]
                                Box(
                                    Modifier
                                        .offset(
                                            x = startX + (cell + gap) * c,
                                            y = startY + (cell + gap) * r
                                        )
                                        .size(cell)
                                        // 总览态点块只放大, 不选地块
                                        .clickable(interactionSource = null, indication = null) {
                                            focused = block
                                        }
                                ) {
                                    TilesetBlockView(
                                        atlas = img,
                                        block = block,
                                        tileW = tileW,
                                        tileH = tileH,
                                        margin = margin,
                                        spacing = spacing,
                                        modifier = Modifier.fillMaxSize(),
                                        interactive = false
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 底部胶囊按钮: 总览态展开, 放大态收起; fade + 高度伸缩, 不瞬移
            AnimatedVisibility(
                visible = focus == null,
                enter = fadeIn(tween(160)) + expandVertically(),
                exit = fadeOut(tween(120)) + shrinkVertically(),
                label = "tilesetTools"
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(6.dp))
                    // 底部悬浮胶囊按钮条: 5 个按钮水平居中, 窄屏整行横向滚动, 不挤压/不截断
                    Box(
                        Modifier.fillMaxWidth().height(44.dp)
                            // 按钮条吃点击, 避免点按钮间空隙误关总览
                            .clickable(interactionSource = null, indication = null) { },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OverviewToolBtn("导入", 46) { MapHub.onPickTileset?.invoke() }
                            OverviewToolBtn("Base64", 42) { MapHub.showBase64 = true }
                            OverviewToolBtn("＋地块", 47) { MapInput.appendTiles?.invoke() }
                            OverviewToolBtn("属性", 44) { MapHub.showTileProp = true }
                            OverviewToolBtn("换图", 31) { MapHub.onPickTileset?.invoke() }
                        }
                    }
                }
            }
        }
    }
}

/** 块图 fit 到 cell 内的几何: 等比缩放后居中, letterbox 不裁边. */
private data class BlockFit(
    val scale: Float,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

private fun fitBlock(areaW: Float, areaH: Float, srcW: Int, srcH: Int): BlockFit {
    if (areaW <= 0f || areaH <= 0f || srcW <= 0 || srcH <= 0) {
        return BlockFit(1f, 0f, 0f, 0f, 0f)
    }
    val scale = minOf(areaW / srcW.toFloat(), areaH / srcH.toFloat())
    val w = srcW * scale
    val h = srcH * scale
    return BlockFit(scale, (areaW - w) * 0.5f, (areaH - h) * 0.5f, w, h)
}

@Composable
private fun TilesetBlockView(
    atlas: ImageBitmap,
    block: MapTilesetBlock,
    tileW: Int,
    tileH: Int,
    margin: Int,
    spacing: Int,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    onPicked: () -> Unit = {},
) {
    // 选中片号标签用原生 Paint 画在选中框旁边(不改布局)
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    }
    val stepX = (tileW + spacing).coerceAtLeast(1)
    val stepY = (tileH + spacing).coerceAtLeast(1)
    // 手势不随重组重启, 始终调用最新的选中回调
    val currentOnPicked by rememberUpdatedState(onPicked)
    // 总览态不注册地块手势: 点击交给外层块 Box 进入放大态
    val tapModifier = if (interactive) {
        Modifier.pointerInput(block, atlas, tileW, tileH, margin, spacing) {
            detectTapGestures { p ->
                val fit = fitBlock(size.width.toFloat(), size.height.toFloat(), block.w, block.h)
                if (fit.width <= 0f || fit.height <= 0f) return@detectTapGestures
                // 点击位置 → 块内源像素坐标
                val lx = (p.x - fit.left) / fit.scale
                val ly = (p.y - fit.top) / fit.scale
                if (lx < 0f || ly < 0f || lx >= block.w || ly >= block.h) {
                    return@detectTapGestures
                }
                if (lx < margin || ly < margin) return@detectTapGestures
                val c = ((lx - margin) / stepX).toInt()
                val r = ((ly - margin) / stepY).toInt()
                if (c !in 0 until block.cols || r !in 0 until block.rows) {
                    return@detectTapGestures
                }
                val x0 = margin + c * stepX
                val y0 = margin + r * stepY
                // 点在 tile 之间的 margin/spacing 空隙里不选片
                if (lx >= x0 + tileW || ly >= y0 + tileH) return@detectTapGestures
                val globalId = (block.atlasRow + r) * block.atlasCols + c + 1
                MapHub.chooseTile(globalId)
                // 选中后由调用方决定是否自动回总览
                currentOnPicked()
            }
        }
    } else {
        Modifier
    }

    Box(modifier) {
        Canvas(
            Modifier.fillMaxSize().padding(2.dp).then(tapModifier)
        ) {
            val fit = fitBlock(size.width, size.height, block.w, block.h)
            if (fit.width <= 0f || fit.height <= 0f) return@Canvas
            // 只裁源块矩形, 整块 fit, 不拆 tile
            drawImage(
                atlas,
                srcOffset = IntOffset(block.x, block.y),
                srcSize = IntSize(block.w, block.h),
                dstOffset = IntOffset(fit.left.roundToInt(), fit.top.roundToInt()),
                dstSize = IntSize(
                    fit.width.roundToInt().coerceAtLeast(1),
                    fit.height.roundToInt().coerceAtLeast(1)
                ),
                filterQuality = FilterQuality.None
            )

            // 块内地块格线: 每格左右/上下边都画, 包含最后一行/列
            val gridColor = Color.White.copy(alpha = 0.28f)
            val gridStroke = 0.7.dp.toPx().coerceAtLeast(1f)
            for (c in 0 until block.cols) {
                val sx0 = margin + c * stepX
                val sx1 = sx0 + tileW
                if (sx0 in 0..block.w) {
                    val dx = fit.left + sx0 * fit.scale
                    drawLine(
                        gridColor, Offset(dx, fit.top),
                        Offset(dx, fit.top + fit.height), gridStroke
                    )
                }
                if (sx1 in 0..block.w) {
                    val dx = fit.left + sx1 * fit.scale
                    drawLine(
                        gridColor, Offset(dx, fit.top),
                        Offset(dx, fit.top + fit.height), gridStroke
                    )
                }
            }
            for (r in 0 until block.rows) {
                val sy0 = margin + r * stepY
                val sy1 = sy0 + tileH
                if (sy0 in 0..block.h) {
                    val dy = fit.top + sy0 * fit.scale
                    drawLine(
                        gridColor, Offset(fit.left, dy),
                        Offset(fit.left + fit.width, dy), gridStroke
                    )
                }
                if (sy1 in 0..block.h) {
                    val dy = fit.top + sy1 * fit.scale
                    drawLine(
                        gridColor, Offset(fit.left, dy),
                        Offset(fit.left + fit.width, dy), gridStroke
                    )
                }
            }

            // 块外框: 比地块格线更粗更亮, 多块时边界清楚
            drawRect(
                Ep.Accent,
                topLeft = Offset(fit.left, fit.top),
                size = Size(fit.width, fit.height),
                style = Stroke(1.5.dp.toPx())
            )

            // 选中片只画在所属块内: 黑底描边 + 2dp 白框
            val selZero = MapHub.selectedTile - 1
            if (selZero >= 0 && block.atlasCols > 0) {
                val globalRow = selZero / block.atlasCols
                val globalCol = selZero % block.atlasCols
                if (globalRow >= block.atlasRow &&
                    globalRow < block.atlasRow + block.rows &&
                    globalCol < block.cols
                ) {
                    val localRow = globalRow - block.atlasRow
                    val localCol = globalCol
                    val sx0 = margin + localCol * stepX
                    val sy0 = margin + localRow * stepY
                    val left = fit.left + sx0 * fit.scale
                    val top = fit.top + sy0 * fit.scale
                    val w = tileW * fit.scale
                    val h = tileH * fit.scale
                    drawRect(
                        Color.Black.copy(alpha = 0.85f),
                        topLeft = Offset(left, top),
                        size = Size(w, h),
                        style = Stroke(3.5.dp.toPx())
                    )
                    drawRect(
                        Color.White,
                        topLeft = Offset(left, top),
                        size = Size(w, h),
                        style = Stroke(2.dp.toPx())
                    )

                    // 选中片号紧跟白框, 越界时翻到另一侧/夹在块显示区内
                    val text = "#${MapHub.selectedTile}"
                    labelPaint.textSize = 9.sp.toPx()
                    val fm = labelPaint.fontMetrics
                    val padH = 3.dp.toPx()
                    val padV = 1.5.dp.toPx()
                    val labelW = labelPaint.measureText(text) + padH * 2f
                    val labelH = (fm.descent - fm.ascent) + padV * 2f
                    val edge = 4.dp.toPx()
                    var lx = left + w + edge
                    var ly = top + h - labelH
                    if (lx + labelW > fit.left + fit.width) lx = left - labelW - edge
                    if (lx < fit.left) lx = fit.left
                    if (ly < fit.top) ly = fit.top
                    if (ly + labelH > fit.top + fit.height) {
                        ly = (fit.top + fit.height - labelH).coerceAtLeast(fit.top)
                    }
                    drawRect(
                        Color.Black.copy(alpha = 0.78f),
                        topLeft = Offset(lx, ly),
                        size = Size(labelW, labelH)
                    )
                    drawContext.canvas.nativeCanvas.drawText(
                        text, lx + padH, ly + padV - fm.ascent, labelPaint
                    )
                }
            }
        }

        // 块角标显示源地块集名(terrain/ridges/units...)
        if (block.name.isNotBlank()) {
            Text(
                block.name,
                color = Color.White,
                fontSize = 7.sp,
                lineHeight = 8.sp,
                maxLines = 1,
                softWrap = false,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.TopStart).padding(3.dp)
                    .background(Color.Black.copy(alpha = 0.95f), RoundedCornerShape(2.dp))
                    .padding(horizontal = 3.dp, vertical = 1.dp)
            )
        }
    }
}

/** 底部条上的悬浮胶囊按钮: 半透明面板 + 1dp 细边, 64×36dp, 无阴影/渐变. */
@Composable
private fun OverviewToolBtn(label: String, icon: Int, onClick: () -> Unit) {
    Box(
        Modifier.size(width = 64.dp, height = 36.dp)
            .background(Ep.Panel.copy(alpha = 0.88f), RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .clickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EpIcon(icon, Color.White, size = 14.dp)
            Spacer(Modifier.width(3.dp))
            Text(label, color = Ep.Text, fontSize = 8.5.sp, maxLines = 1, softWrap = false)
        }
    }
}
