package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TL_COLS = 6

// ---- 面板高度预算(单位 dp; 布局代码与可视行数公式共用同一组常量, 保证不溢出/不重叠) ----
private const val TL_LAYER_W = 134f        // 图层列固定宽(状态行 4 项要完整显示)
private const val TL_PAD_DP = 16f          // 面板上下内边距 8+8
private const val TL_HANDLE_DP = 12f       // 顶部拖把手
private const val TL_GROUP_PAD_DP = 6f     // 按钮组槽内边距 3+3
private const val TL_MATRIX_FIXED_DP = 38f // 帧头 20 + 间距 2 + 水平滚动条(6 间距 + 10 条)
private const val TL_SCROLL_DP = 10f       // 滚动条粗细
private const val TL_SCROLL_GAP_DP = 6f    // 滚动条与网格间距
private const val TL_COMPACT_BELOW = 402f  // 面板低于此高度时控制区切紧凑版(按钮/行高变小)

// 控制区(把手 + 标题行 + 帧组 + 层组 + 速度行 + 循环行)总高
private fun tlHeaderDp(compact: Boolean): Float {
    val btn = if (compact) 28f else 32f
    val title = if (compact) 24f else 26f
    val row = if (compact) 20f else 24f
    val g = if (compact) 2f else 4f
    return TL_HANDLE_DP + title + g + (btn + TL_GROUP_PAD_DP) + g + (btn + TL_GROUP_PAD_DP) +
        g + row + g + row + g
}

// 时间轴 ↔ 原生/设置桥(不给 MainScreen 加参数, 防 64K 方法上限):
// structRev: 引擎真正处理完帧/图层增删、重排、交换、读档后 +1 —— 时间轴所有格子据此重读缩略图,
// 解决"重排后非活动层格子不刷新/图像残留"(旧实现 UI 先 ++ 再读, 读到的是引擎处理前的旧图)。
object TimelineHub {
    var structRev by mutableIntStateOf(0)
    var fitOnOpen by mutableStateOf(true)   // 打开时间轴时视角立即适应全画布(默认开)
    var persistFit: ((Boolean) -> Unit)? = null
    // 每层状态(图层模式/混合模式), 由 MainActivity stats 轮询从 nativeLayerProps 同步;
    // 时间轴图层行的状态行(透明度·模式·混合·Lx)读它, 改模式后自动刷新。
    var layerModes by mutableStateOf(IntArray(0))
    var layerBlends by mutableStateOf(IntArray(0))
    // 当前画布尺寸(由 stats 轮询同步): 画布任一边 >500 时 2.5D 入口隐藏/禁用
    var canvasW by mutableIntStateOf(0)
    var canvasH by mutableIntStateOf(0)
    // 引擎轻量 tick(由 MainActivity 注入): 面板打开时 ~25Hz 读一次, 播放高亮跟着画布帧走,
    // 不再等 500ms 一轮的 stats。cur* 是面板自己读的活状态; 点击时先乐观写入, 立刻高亮。
    var tickProvider: (() -> Long)? = null
    var tickSeen by mutableStateOf(false)
    var curFrame by mutableIntStateOf(-1)
    var curFrameCount by mutableIntStateOf(0)
    var curLayer by mutableIntStateOf(-1)
    var curMapPlaying by mutableStateOf(false)
    // 时间轴面板当前高度(dp): TimelineSheet 实时写入; MainActivity 的
    // fitCanvasAboveTimeline 用它把画布居中到"性能栏下～时间轴上沿"的空区域
    var panelHDp by mutableFloatStateOf(394f)
    fun setFit(v: Boolean) {
        fitOnOpen = v
        persistFit?.invoke(v)
    }
}

private fun tlLayerModeName(m: Int): String = when (m) {
    1 -> i18n("平铺")
    2 -> i18n("蒙版")
    else -> i18n("正常")
}

private fun tlBlendName(b: Int): String = when (b) {
    1 -> i18n("正片叠底")
    2 -> i18n("滤色")
    3 -> i18n("叠加")
    else -> i18n("正常")
}

// [pm970 全矩阵时间轴本地化] 帧×层矩阵: 窗口化5×7, 循环条拖动, 长按帧拖拽重排/交换, 长按图层行拖拽排序,
// 上下/左右滚动条与翻页, 播放锁, 播放画笔, 缩略图只在选中格刷新
@Composable
fun TimelinePanel2(
    layers: Int,
    active: Int,
    frameIdx: Int,
    frameCount: Int,
    playing: Boolean,
    speed: Int,
    loopStart: Int,
    loopEnd: Int,
    visBits: Long,
    lckBits: Long,
    onion: Boolean,
    playBrush: Boolean,
    frameThumb: (Int, Int) -> IntArray,
    thumbRev: Int,
    layerMeta: List<Pair<String, Int>> = emptyList(),
    onFrameOp: (Int, Int) -> Unit,
    onLayerOp: (Int, Int) -> Unit,
    onRenameLayer: (Int, String) -> Unit = { _, _ -> },
    onLayerOpacity: (Int, Int) -> Unit = { _, _ -> },
    onLoopRange: (Int, Int) -> Unit,
    onReorderFrame: (Int, Int) -> Unit,
    onSwapFrames: (Int, Int) -> Unit,
    onReorderLayer: (Int, Int) -> Unit,
    onOnion: (Boolean) -> Unit,
    onPlayBrush: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val d = LocalDensity.current
    val headH = 20.dp
    val layerW = TL_LAYER_W.dp
    val uiCtx = androidx.compose.ui.platform.LocalContext.current
    val uiPrefs = remember(uiCtx) {
        uiCtx.getSharedPreferences("endpix", android.content.Context.MODE_PRIVATE)
    }
    // 引擎 tick 由 MainActivity 顶层 40ms 循环统一刷新(时间轴/顶栏共用), 这里只读
    val liveFrame = TimelineHub.curFrame
    val liveLayer = TimelineHub.curLayer
    val frameNow = if (TimelineHub.tickSeen && liveFrame in 0 until frameCount) liveFrame else frameIdx
    val layerNow = if (TimelineHub.tickSeen && liveLayer in 0 until layers) liveLayer else active
    val playingNow = if (TimelineHub.tickSeen) TimelineHub.curMapPlaying else playing
    // 时间轴"可活动": 拖顶部把手上下拉伸, 面板高度/可见层数随拖动变化并记住。
    // 固定 440dp 时 7 行; 拉高最多 12 行, 拉低最少 3 行。
    // → 新版: 默认高度显示 5 行; 拉高最多 12 行, 拉低时控制区切紧凑版, 最低仍留 1~2 行。
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val viewHpx = androidx.compose.ui.platform.LocalView.current.height
    val screenHdp = if (viewHpx > 0) viewHpx / d.density
        else cfg.screenHeightDp.toFloat()
    val maxPanelH = kotlin.math.min(screenHdp * 0.8f, 640f)
    val minPanelH = 300f
    // 固定比例铺满左右: 格子边长按“实际可用宽度”均分.
    // 不能用 cfg.screenWidthDp —— 界面大小会通过 LocalDensity 缩放, 配置里的 dp 宽度是未缩放的,
    // 会导致格子算大、面板右侧溢出. 这里用 View 像素宽 / 当前(已缩放的)density.
    val viewWpx = androidx.compose.ui.platform.LocalView.current.width
    val screenWdp = if (viewWpx > 0) viewWpx / d.density
        else cfg.screenWidthDp.toFloat()
    val cellDp = ((screenWdp - 16f - TL_LAYER_W - 6f - (TL_SCROLL_GAP_DP + TL_SCROLL_DP)) / TL_COLS.toFloat())
        .coerceIn(26f, 56f)
    val cell = cellDp.dp
    val cellPx = with(d) { cell.toPx() }
    // 新控制区比旧的高: 旧版本存的高度按新布局换算会少行, 用版本标记一次性迁移成新默认值
    // (仍写 tlPanelHDp3, 高度范围/拖把手/落盘逻辑不变)
    val fullFixedDp = tlHeaderDp(false) + TL_PAD_DP + TL_MATRIX_FIXED_DP
    var panelH by remember {
        mutableFloatStateOf(
            run {
                val ver = uiPrefs.getInt("tlPanelHVer", 0)
                val saved = if (ver >= 2) uiPrefs.getFloat("tlPanelHDp3", 0f) else 0f
                (if (saved < minPanelH) fullFixedDp + 5f * cellDp else saved)
                    .coerceIn(minPanelH, maxPanelH)
            }
        )
    }
    LaunchedEffect(Unit) {
        if (uiPrefs.getInt("tlPanelHVer", 0) < 2) {
            uiPrefs.edit().putInt("tlPanelHVer", 2).putFloat("tlPanelHDp3", panelH).apply()
        }
    }
    // 控制区紧凑版(面板被拖矮时按钮/行高变小, 把高度让给矩阵)
    val compact = panelH < TL_COMPACT_BELOW
    val btnH = if (compact) 28.dp else 32.dp
    val titleH = if (compact) 24.dp else 26.dp
    val rowH = if (compact) 20.dp else 24.dp
    val gapH = if (compact) 2.dp else 4.dp
    val iconBtn = if (compact) 13.dp else 15.dp
    val btnFont = if (compact) 8.5.sp else 9.5.sp
    // 矩阵可视行数: 由面板实际剩余高度算, 向下取整 → 网格永远刚好填满, 不溢出面板
    // (加 0.05 行余量: 默认高度正好 5 行, 不因浮点误差掉到 4 行)
    LaunchedEffect(panelH) { TimelineHub.panelHDp = panelH }
    val rowsWin = ((panelH - (tlHeaderDp(compact) + TL_PAD_DP + TL_MATRIX_FIXED_DP)) / cellDp + 0.05f)
        .toInt().coerceIn(1, 12)
    val maxWinF = (frameCount - TL_COLS).coerceAtLeast(0)
    val maxWinL = (layers - rowsWin).coerceAtLeast(0)
    var winF by remember { mutableIntStateOf(0) }
    var winL by remember { mutableIntStateOf(0) }

    // 当前帧/活动层离开窗口时最小平移(旧 RefreshTimeline970)
    LaunchedEffect(frameNow, frameCount) {
        if (frameCount <= TL_COLS) winF = 0
        else if (frameNow < winF) winF = frameNow.coerceIn(0, maxWinF)
        else if (frameNow >= winF + TL_COLS) winF = (frameNow - TL_COLS + 1).coerceIn(0, maxWinF)
    }
    LaunchedEffect(layerNow, layers, rowsWin) {
        val actRow = layers - 1 - layerNow
        if (layers <= rowsWin) winL = 0
        else if (actRow < winL) winL = actRow.coerceIn(0, maxWinL)
        else if (actRow >= winL + rowsWin) winL = (actRow - rowsWin + 1).coerceIn(0, maxWinL)
    }
    LaunchedEffect(frameCount, layers, rowsWin) {
        winF = winF.coerceIn(0, maxWinF)
        winL = winL.coerceIn(0, maxWinL)
    }

    // 循环区间本地状态(拖动跟手, 50ms 节流下发)
    var loopA by remember { mutableIntStateOf(loopStart.coerceIn(0, (frameCount - 1).coerceAtLeast(0))) }
    var loopB by remember {
        mutableIntStateOf(
            (if (loopEnd < 0) frameCount - 1 else loopEnd)
                .coerceIn(0, (frameCount - 1).coerceAtLeast(0))
        )
    }
    var loopDragging by remember { mutableStateOf(false) }
    val loopALatest = rememberUpdatedState(loopA)
    val loopBLatest = rememberUpdatedState(loopB)
    LaunchedEffect(loopStart, loopEnd, frameCount) {
        if (!loopDragging) {
            val hi = (frameCount - 1).coerceAtLeast(0)
            loopA = loopStart.coerceIn(0, hi)
            loopB = (if (loopEnd < 0) hi else loopEnd).coerceIn(0, hi)
        }
    }
    LaunchedEffect(loopDragging) {
        if (!loopDragging) return@LaunchedEffect
        while (true) {
            onLoopRange(loopALatest.value, loopBLatest.value)
            kotlinx.coroutines.delay(50)
        }
    }
    var showLoopMenu by remember { mutableStateOf(false) }

    // 速度: 本地跟手 + 50ms 节流(与旧 SetTlSpeed970 同)
    var dragSpeed by remember { mutableFloatStateOf(speed.toFloat()) }
    var speedDragging by remember { mutableStateOf(false) }
    LaunchedEffect(speed) { if (!speedDragging) dragSpeed = speed.toFloat() }
    LaunchedEffect(speedDragging) {
        if (!speedDragging) return@LaunchedEffect
        while (true) {
            onFrameOp(5, dragSpeed.roundToInt())
            kotlinx.coroutines.delay(50)
        }
    }

    // 重排/交换开关也是工具子菜单选项, 后台回来必须保持
    var swapMode by remember { mutableStateOf(uiPrefs.getBoolean("uiSwapMode", false)) }
    var settingsLayer by remember { mutableIntStateOf(-1) }
    var settingsLayerOp0 by remember { mutableIntStateOf(1000) }
    var confirmDelFrame by remember { mutableStateOf(false) }
    var confirmDelLayer by remember { mutableStateOf(false) }
    // 结构版本直接读引擎的: 引擎处理完重排/交换/增删后才 +1, 避免先刷新读到旧缩略图
    val structRev = TimelineHub.structRev

    // 拖拽状态(只在小范围读取, 避免矩阵每帧重组)
    var dragKind by remember { mutableIntStateOf(0) } // 1=帧 2=图层
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragTo by remember { mutableIntStateOf(-1) }
    var dragAccX by remember { mutableFloatStateOf(0f) }
    var dragAccY by remember { mutableFloatStateOf(0f) }
    var dragLabel by remember { mutableStateOf("") }
    val ghostPos = remember { mutableStateOf(Offset.Zero) }
    val origins = remember { mutableStateMapOf<String, Offset>() }
    var panelOrigin by remember { mutableStateOf(Offset.Zero) }
    var matrixOrigin by remember { mutableStateOf(Offset.Zero) }
    // 图层列表可视区(panel 坐标) + 拖拽自动滚动节流
    var layerViewTop by remember { mutableFloatStateOf(0f) }
    var layerViewBottom by remember { mutableFloatStateOf(0f) }
    var lastAutoScrollMs by remember { mutableLongStateOf(0L) }

    val winFLatest = rememberUpdatedState(winF)
    val winLLatest = rememberUpdatedState(winL)
    val maxFLatest = rememberUpdatedState(maxWinF)
    val maxLLatest = rememberUpdatedState(maxWinL)
    val layersLatest = rememberUpdatedState(layers)
    val rowsWinLatest = rememberUpdatedState(rowsWin)
    val playingLatest = rememberUpdatedState(playingNow)
    val dragKindLatest = rememberUpdatedState(dragKind)

    fun beginDrag(kind: Int, from: Int, label: String, key: String, local: Offset) {
        if (playingNow) return
        dragKind = kind
        dragFrom = from
        dragTo = from
        dragAccX = 0f
        dragAccY = 0f
        dragLabel = label
        val o = origins[key] ?: Offset.Zero
        ghostPos.value = o - panelOrigin + local
    }

    fun endDrag() {
        val kind = dragKind
        val a = dragFrom
        val b = dragTo
        dragKind = 0
        dragFrom = -1
        dragTo = -1
        if (a < 0 || b < 0 || a == b) return
        if (kind == 1) {
            if (swapMode) onSwapFrames(a, b) else onReorderFrame(a, b)
        } else if (kind == 2) {
            onReorderLayer(a, b)
        }
        // 动作走引擎队列; 引擎处理完 structRev 才 +1, 这里把 stats/缩略图轮询加快, 不让格子等 500ms
        StatsHub.fastUntilMs = android.os.SystemClock.elapsedRealtime() + 1500L
    }

    Box(
        modifier.fillMaxSize().onGloballyPositioned {
            panelOrigin = it.positionInRoot()
        }
    ) {
        // 遮罩只吃点击、不关闭: 时间轴只能点右上角 ✕ 关闭(防止点画布误关)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
            .clickable(interactionSource = null, indication = null) { /* 不关闭 */ })
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(panelH.dp)
                .background(Ep.Panel, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                .padding(8.dp)
        ) {
            // 活动把手: 上下拖动改时间轴高度(记住高度), 松手落盘
            Box(
                Modifier.fillMaxWidth().height(TL_HANDLE_DP.dp)
                    .pointerInput(minPanelH, maxPanelH) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                uiPrefs.edit().putInt("tlPanelHVer", 2)
                                    .putFloat("tlPanelHDp3", panelH).apply()
                            },
                            onVerticalDrag = { _, dy ->
                                panelH = (panelH - dy / d.density)
                                    .coerceIn(minPanelH, maxPanelH)
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.width(44.dp).height(4.dp)
                    .background(Ep.Sub.copy(alpha = 0.55f), RoundedCornerShape(2.dp)))
            }
            // 标题行: 标题 + 当前帧/层 + 播放中徽标 + 帧窗口翻页 + 关闭(只能点 ✕ 关闭)
            Row(Modifier.fillMaxWidth().height(titleH), verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("时间轴"), color = Ep.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(6.dp))
                Text(i18n(
                    "帧 ${frameNow + 1}/$frameCount · 层 ${layerNow + 1}/$layers",
                    "Frame ${frameNow + 1}/$frameCount · Layer ${layerNow + 1}/$layers",
                    "Bingkai ${frameNow + 1}/$frameCount · Lapisan ${layerNow + 1}/$layers"
                , "Кадр ${frameNow + 1}/$frameCount · Слой ${layerNow + 1}/$layers"),
                    color = Ep.Sub, fontSize = 10.sp, modifier = Modifier.weight(1f),
                    maxLines = 1, softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (playingNow) {
                    Box(
                        Modifier.height(16.dp)
                            .background(Ep.Accent.copy(alpha = 0.18f), RoundedCornerShape(2.dp))
                            .padding(horizontal = 5.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("播放中"), color = Ep.Accent, fontSize = 9.sp, maxLines = 1) }
                    Spacer(Modifier.width(4.dp))
                }
                TlToolButton(
                    TlIc.PAGE_PREV,
                    onClick = { winF = (winF - TL_COLS).coerceAtLeast(0) },
                    size = 22.dp, iconSize = 13.dp, enabled = winF > 0, tint = Ep.Sub,
                )
                Text("${winF + 1}–${minOf(frameCount, winF + TL_COLS)}",
                    color = Ep.Sub, fontSize = 9.sp, maxLines = 1)
                TlToolButton(
                    TlIc.PAGE_NEXT,
                    onClick = { winF = (winF + TL_COLS).coerceAtMost(maxWinF) },
                    size = 22.dp, iconSize = 13.dp, enabled = winF < maxWinF, tint = Ep.Sub,
                )
                Spacer(Modifier.width(3.dp))
                Box(
                    Modifier.size(26.dp)
                        .background(Ep.Danger.copy(alpha = 0.14f), RoundedCornerShape(3.dp))
                        .border(1.dp, Ep.Danger.copy(alpha = 0.45f), RoundedCornerShape(3.dp))
                        .epClickable(interactionSource = null, indication = null) { onClose() },
                    contentAlignment = Alignment.Center
                ) { TlIcon(TlIc.CLOSE, Ep.DangerSoft, size = 15.dp) }
            }
            Spacer(Modifier.height(gapH))

            // 帧组: 播放/暂停 + 帧增删复制(播放中帧操作禁用)
            TlGroupRow(Modifier.fillMaxWidth()) {
                TlActionButton(
                    label = if (playingNow) i18n("暂停", "Pause", "Jeda", "Пауза")
                    else i18n("播放", "Play", "Putar", "Пуск"),
                    icon = if (playingNow) TlIc.PAUSE else TlIc.PLAY,
                    onClick = {
                        TimelineHub.curMapPlaying = !playingNow
                        onFrameOp(4, 0)
                    },
                    modifier = Modifier.weight(1.1f),
                    selected = playingNow,
                    height = btnH, iconSize = iconBtn, fontSize = btnFont,
                )
                TlActionButton(
                    label = i18n("+帧", "+Frame", "+Bingkai", "+Кадр"),
                    icon = TlIc.FRAME_ADD,
                    onClick = { onFrameOp(0, 0) },
                    modifier = Modifier.weight(1f),
                    enabled = !playingNow,
                    height = btnH, iconSize = iconBtn, fontSize = btnFont,
                )
                TlActionButton(
                    label = i18n("复制", "Copy", "Salin", "Копия"),
                    icon = TlIc.FRAME_COPY,
                    onClick = { onFrameOp(1, 0) },
                    modifier = Modifier.weight(1f),
                    enabled = !playingNow,
                    height = btnH, iconSize = iconBtn, fontSize = btnFont,
                )
                TlActionButton(
                    label = i18n("删帧", "Delete", "Hapus", "Удалить"),
                    icon = TlIc.FRAME_DEL,
                    onClick = { confirmDelFrame = true },
                    modifier = Modifier.weight(1f),
                    enabled = !playingNow,
                    danger = true,
                    height = btnH, iconSize = iconBtn, fontSize = btnFont,
                )
            }
            Spacer(Modifier.height(gapH))

            // 层组: 层增删 + 洋葱皮 + 播放画笔 + 拖拽重排/交换
            TlGroupRow(Modifier.fillMaxWidth()) {
                TlActionButton(
                    label = i18n("+层", "+Layer", "+Lapisan", "+Слой"),
                    icon = TlIc.LAYER_ADD,
                    onClick = { onLayerOp(0, 0) },
                    modifier = Modifier.weight(1f),
                    enabled = !playingNow,
                    height = btnH, iconSize = iconBtn, fontSize = btnFont,
                )
                TlActionButton(
                    label = i18n("−层", "−Layer", "−Lapisan", "−Слой"),
                    icon = TlIc.LAYER_DEL,
                    onClick = { if (layers > 1) confirmDelLayer = true },
                    modifier = Modifier.weight(1f),
                    enabled = !playingNow && layers > 1,
                    danger = true,
                    height = btnH, iconSize = iconBtn, fontSize = btnFont,
                )
                TlActionButton(
                    label = i18n("洋葱", "Onion", "Bawang", "Лук"),
                    icon = TlIc.ONION,
                    onClick = { onOnion(!onion) },
                    modifier = Modifier.weight(1f),
                    selected = onion,
                    height = btnH, iconSize = iconBtn, fontSize = btnFont,
                )
                TlActionButton(
                    label = i18n("播放画笔", "Play brush", "Kuas putar", "Кисть воспр."),
                    icon = TlIc.PLAY_BRUSH,
                    onClick = { onPlayBrush(!playBrush) },
                    modifier = Modifier.weight(1.15f),
                    selected = playBrush,
                    height = btnH, iconSize = iconBtn, fontSize = btnFont,
                )
                TlActionButton(
                    label = if (swapMode) i18n("交换", "Swap", "Tukar", "Обмен")
                    else i18n("重排", "Reorder", "Susun", "Порядок"),
                    icon = if (swapMode) TlIc.SWAP else TlIc.REORDER,
                    onClick = {
                        swapMode = !swapMode
                        uiPrefs.edit().putBoolean("uiSwapMode", swapMode).apply()
                    },
                    modifier = Modifier.weight(1.15f),
                    enabled = !playingNow,
                    selected = swapMode,
                    height = btnH, iconSize = iconBtn, fontSize = btnFont,
                )
            }
            Spacer(Modifier.height(gapH))

            // 速度行: 图标 + 标签 + 滑条 + 数值
            Row(Modifier.fillMaxWidth().height(rowH), verticalAlignment = Alignment.CenterVertically) {
                TlIcon(TlIc.SPEED, Ep.Sub, size = 13.dp)
                Spacer(Modifier.width(4.dp))
                Text(i18n("速度"), color = Ep.Sub, fontSize = 10.sp)
                Spacer(Modifier.width(6.dp))
                EpSlider(
                    value = dragSpeed, valueRange = 1f..60f,
                    onChange = { speedDragging = true; dragSpeed = it },
                    onChangeFinished = {
                        speedDragging = false
                        onFrameOp(5, dragSpeed.roundToInt())
                    },
                    height = rowH,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                Text("${dragSpeed.roundToInt()} fps", color = Ep.Text, fontSize = 10.sp,
                    maxLines = 1, textAlign = TextAlign.End,
                    modifier = Modifier.width(48.dp))
            }
            Spacer(Modifier.height(gapH))

            // 循环行(旧 TLLoopDrag1035): 拖两端改起终点, 拖中间整段平移; 右侧数值按钮打开精确设置
            Row(Modifier.fillMaxWidth().height(rowH), verticalAlignment = Alignment.CenterVertically) {
                TlIcon(TlIc.LOOP, Ep.Sub, size = 13.dp)
                Spacer(Modifier.width(4.dp))
                Text(i18n("循环"), color = Ep.Sub, fontSize = 10.sp)
                Spacer(Modifier.width(6.dp))
                TlLoopTrack(
                    loopA = loopA, loopB = loopB, frameCount = frameCount,
                    onA = { loopA = it }, onB = { loopB = it },
                    onDragChange = { loopDragging = true },
                    onDragEnd = { loopDragging = false; onLoopRange(loopA, loopB) },
                    modifier = Modifier.weight(1f).height(rowH)
                )
                Spacer(Modifier.width(6.dp))
                val all = loopA <= 0 && loopB >= frameCount - 1
                Box(
                    Modifier.width(58.dp).height(rowH - 2.dp)
                        .background(Ep.Panel2, RoundedCornerShape(3.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                        .epClickable(interactionSource = null, indication = null) { showLoopMenu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (all) i18n("全部") else "${loopA + 1}–${loopB + 1}",
                        color = Ep.Text, fontSize = 9.5.sp, maxLines = 1
                    )
                }
            }
            Spacer(Modifier.height(gapH))

            // 矩阵
            Row(Modifier.fillMaxWidth().weight(1f)) {
                // 图层列
                Column(Modifier.width(layerW).fillMaxHeight()) {
                    Row(Modifier.fillMaxWidth().height(headH), verticalAlignment = Alignment.CenterVertically) {
                        TlIcon(TlIc.LAYER, Ep.Sub, size = 11.dp)
                        Spacer(Modifier.width(4.dp))
                        Text(i18n("图层"), color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.weight(1f))
                        TlToolButton(
                            TlIc.LAYER_ADD,
                            onClick = { onLayerOp(0, 0) },
                            size = 18.dp, iconSize = 11.dp,
                            tint = Ep.Text, background = Ep.Panel2, borderColor = Ep.Line,
                        )
                        Spacer(Modifier.width(2.dp))
                        TlToolButton(
                            TlIc.LAYER_DEL,
                            onClick = { if (layers > 1) confirmDelLayer = true },
                            size = 18.dp, iconSize = 11.dp,
                            enabled = layers > 1,
                            tint = Ep.DangerSoft, background = Ep.Panel2, borderColor = Ep.Line,
                        )
                    }
                    Box(
                        Modifier.fillMaxWidth().weight(1f)
                            .onGloballyPositioned {
                                val p = it.positionInRoot()
                                layerViewTop = p.y - panelOrigin.y
                                layerViewBottom = layerViewTop + it.size.height
                            }
                            .pointerInput(layers, maxWinL) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    var acc = 0f
                                    var startWin = winL
                                    var scrolling = false
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (dragKindLatest.value == 2) break   // 长按图层拖拽优先
                                        acc += ch.positionChange().y
                                        if (!scrolling && kotlin.math.abs(acc) > 8f) scrolling = true
                                        if (scrolling) {
                                            val d = (acc / cellPx).roundToInt()
                                            winL = (startWin - d).coerceIn(0, maxWinL)
                                            ch.consume()
                                        }
                                        if (!ch.pressed) break
                                    }
                                }
                            }
                    ) {
                        Column {
                            for (r in 0 until rowsWin) {
                                val l = layers - 1 - (winL + r)
                                if (l < 0) {
                                    Box(Modifier.fillMaxWidth().height(cell).padding(vertical = 1.dp)
                                        .background(Color(0xFF14181E), RoundedCornerShape(2.dp)))
                                } else {
                                    val on = l == layerNow
                                    val vis = (visBits and (1L shl l)) != 0L
                                    val lck = (lckBits and (1L shl l)) != 0L
                                    Column(
                                        Modifier.fillMaxWidth().height(cell).padding(vertical = 1.dp)
                                            .background(if (on) Ep.HighlightSel else Ep.Panel2,
                                                RoundedCornerShape(2.dp))
                                            .clip(RoundedCornerShape(2.dp))
                                            .onGloballyPositioned { origins["row:$l"] = it.positionInRoot() }
                                            .border(if (on) 1.dp else 0.dp,
                                                if (on) Ep.HighlightSel else Color.Transparent, RoundedCornerShape(2.dp))
                                            .epClickable(interactionSource = null, indication = null) {
                                                TimelineHub.curLayer = l
                                                onLayerOp(2, l)
                                            }
                                            // 长按拖拽: 手势键固定 Unit(不是 l), 自动滚动改 winL 时这一槽位的
                                            // 行内容会换成别的层, 但手势节点不重建 -> 拖拽不会"滚一下就断开";
                                            // 目标层按最新 winL + 幽灵所在行实时换算。
                                            .pointerInput(Unit) {
                                                detectDragGesturesAfterLongPress(
                                                    onDragStart = { p ->
                                                        if (!playingLatest.value) {
                                                            val lNow = layersLatest.value - 1 -
                                                                (winLLatest.value + r)
                                                            if (lNow in 0 until layersLatest.value)
                                                                beginDrag(2, lNow, i18n("图层 ${lNow + 1}", "Layer ${lNow + 1}", "Lapisan ${lNow + 1}", "Слой ${lNow + 1}"),
                                                                    "row:$lNow", p)
                                                        }
                                                    },
                                                    onDrag = { ch, delta ->
                                                        if (dragKind == 2) {
                                                            ch.consume()
                                                            ghostPos.value += delta
                                                            val now = android.os.SystemClock.uptimeMillis()
                                                            if (now - lastAutoScrollMs > 110L) {
                                                                val gy = ghostPos.value.y
                                                                val rowsNow = rowsWinLatest.value
                                                                val rowF = (gy - layerViewTop) / cellPx
                                                                if (rowF < 0.9f && winLLatest.value > 0) {
                                                                    winL = (winLLatest.value - 1).coerceAtLeast(0)
                                                                    lastAutoScrollMs = now
                                                                } else if (rowF > rowsNow - 0.9f &&
                                                                    winLLatest.value < maxLLatest.value) {
                                                                    winL = (winLLatest.value + 1)
                                                                        .coerceAtMost(maxLLatest.value)
                                                                    lastAutoScrollMs = now
                                                                }
                                                            }
                                                            val rowsNow = rowsWinLatest.value.coerceAtLeast(1)
                                                            val rowNow = ((ghostPos.value.y - layerViewTop) / cellPx)
                                                                .toInt().coerceIn(0, rowsNow - 1)
                                                            dragTo = (layersLatest.value - 1 -
                                                                (winLLatest.value + rowNow))
                                                                .coerceIn(0, layersLatest.value - 1)
                                                        }
                                                    },
                                                    onDragEnd = { if (dragKind == 2) endDrag() },
                                                    onDragCancel = {
                                                        if (dragKind == 2) {
                                                            dragKind = 0
                                                            dragFrom = -1
                                                            dragTo = -1
                                                        }
                                                    }
                                                )
                                            },
                                        verticalArrangement = Arrangement.Top
                                    ) {
                                        val meta = layerMeta.getOrNull(l)
                                        val nm = meta?.first?.ifBlank { i18n("图层 ${l + 1}", "Layer ${l + 1}", "Lapisan ${l + 1}", "Слой ${l + 1}") }
                                            ?: i18n("图层 ${l + 1}", "Layer ${l + 1}", "Lapisan ${l + 1}", "Слой ${l + 1}")
                                        val op = meta?.second ?: 1000
                                        // 行内两行: 上 = 缩略图 + 名称 + 设置入口; 下 = 显隐 + 锁 + 状态文字
                                        val fg = if (on) Color.Black else Ep.Text
                                        val fgDim = if (on) Color.Black.copy(alpha = 0.5f) else Ep.Sub.copy(alpha = 0.7f)
                                        val nameH = 20.dp
                                        val statH = (cell - nameH - 2.dp).coerceAtLeast(14.dp)
                                        val btnS = statH.coerceAtMost(20.dp)
                                        // 图层状态: 透明度 · 图层模式 · 混合模式 · 当前层(Lx 加粗)
                                        val lm = TimelineHub.layerModes.getOrElse(l) { 0 }
                                        val lb = TimelineHub.layerBlends.getOrElse(l) { 0 }
                                        val status = buildAnnotatedString {
                                            withStyle(SpanStyle(color = if (on) Color.Black.copy(alpha = 0.72f) else Ep.Sub)) {
                                                append("${op / 10}% · ${tlLayerModeName(lm)} · ${tlBlendName(lb)} · ")
                                            }
                                            withStyle(
                                                SpanStyle(
                                                    color = if (on) Color.Black else Ep.Sub,
                                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal
                                                )
                                            ) { append("L${l + 1}") }
                                        }
                                        Row(
                                            Modifier.fillMaxWidth().height(nameH),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            TlCellThumb(
                                                frameNow, l, if (l == layerNow) thumbRev else structRev, frameThumb,
                                                Modifier.size(18.dp).padding(start = 2.dp)
                                            )
                                            Spacer(Modifier.width(3.dp))
                                            Text(
                                                nm,
                                                color = fg,
                                                fontSize = 9.sp, maxLines = 1,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            // 图层设置入口(名称/不透明度/模式/混合/2.5D)
                                            TlToolButton(
                                                TlIc.SETTINGS,
                                                onClick = {
                                                    settingsLayerOp0 = layerMeta.getOrNull(l)?.second ?: 1000
                                                    settingsLayer = l
                                                },
                                                size = 20.dp, iconSize = 12.dp,
                                                tint = fgDim, onTint = fg,
                                            )
                                        }
                                        Row(
                                            Modifier.fillMaxWidth().height(statH),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            // 可见: 眼睛(睁开/闭眼), 点击区比旧版 16dp 大
                                            TlToolButton(
                                                if (vis) TlIc.EYE_ON else TlIc.EYE_OFF,
                                                onClick = { onLayerOp(4, l) },
                                                size = btnS, iconSize = 12.dp,
                                                tint = fgDim, onTint = fg, active = vis,
                                            )
                                            // 锁定: 锁(锁定用红色提示/解锁压暗)
                                            TlToolButton(
                                                if (lck) TlIc.LOCK else TlIc.UNLOCK,
                                                onClick = { onLayerOp(5, l) },
                                                size = btnS, iconSize = 12.dp,
                                                tint = fgDim,
                                                onTint = if (on) Color.Black else Ep.DangerSoft,
                                                active = lck,
                                            )
                                            Spacer(Modifier.width(2.dp))
                                            Text(
                                                status, fontSize = 6.5.sp, lineHeight = 7.5.sp,
                                                maxLines = 1, softWrap = false,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))

                // 帧网格
                Box(Modifier.weight(1f).fillMaxHeight()
                    .onGloballyPositioned { matrixOrigin = it.positionInRoot() - panelOrigin }) {
                    Column {
                        // 帧头
                        Row(Modifier.height(headH), verticalAlignment = Alignment.CenterVertically) {
                            for (c in 0 until TL_COLS) {
                                val f = winF + c
                                if (f >= frameCount) {
                                    Box(Modifier.width(cell).height(headH).padding(1.dp)
                                        .background(Color(0xFF14181E), RoundedCornerShape(2.dp)))
                                } else {
                                    val on = f == frameNow
                                    Box(
                                        Modifier.width(cell).height(headH).padding(1.dp)
                                            .background(if (on) Ep.HighlightSel else Ep.Panel2,
                                                RoundedCornerShape(2.dp))
                                            .onGloballyPositioned { origins["head:$f"] = it.positionInRoot() }
                                            .epClickable(interactionSource = null, indication = null) {
                                                TimelineHub.curFrame = f
                                                onFrameOp(3, f)
                                            }
                                            .pointerInput(f, playingNow) {
                                                var total = Offset.Zero
                                                detectDragGesturesAfterLongPress(
                                                    onDragStart = { p ->
                                                        total = Offset.Zero
                                                        beginDrag(1, f, i18n("帧 ${f + 1}", "Frame ${f + 1}", "Bingkai ${f + 1}", "Кадр ${f + 1}"), "head:$f", p)
                                                    },
                                                    onDrag = { ch, delta ->
                                                        if (dragKind == 1) {
                                                            ch.consume()
                                                            ghostPos.value += delta
                                                            total += delta
                                                            val curWin = winFLatest.value
                                                            val dCols = (total.x / cellPx).roundToInt()
                                                            dragTo = (dragFrom + dCols).coerceIn(0, frameCount - 1)
                                                        }
                                                    },
                                                    onDragEnd = { if (dragKind == 1) endDrag() },
                                                    onDragCancel = { dragKind = 0 }
                                                )
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("${f + 1}", color = if (on) Color.Black else Ep.Sub,
                                            fontSize = 9.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                                        // 当前帧: 底部一条播放头色条, 一眼看出"现在是第几帧"
                                        if (on) {
                                            Box(
                                                Modifier.align(Alignment.BottomCenter)
                                                    .fillMaxWidth().height(2.dp)
                                                    .background(Ep.Accent, RoundedCornerShape(1.dp))
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        // 格子 + 右侧竖向滚动条: 尺寸按 列×行 精确贴合, 不随网格容器拉伸留空隙
                        Row {
                            Box(Modifier.width(cell * TL_COLS).height(cell * rowsWin)) {
                                for (r in 0 until rowsWin) {
                                    val l = layers - 1 - (winL + r)
                                    for (c in 0 until TL_COLS) {
                                        val f = winF + c
                                        if (f >= frameCount || l < 0) {
                                            Box(
                                                Modifier.offset(x = cell * c, y = cell * r)
                                                    .size(cell).padding(1.dp)
                                                    .background(Color(0xFF14181E), RoundedCornerShape(2.dp))
                                            )
                                        } else {
                                            val sel = f == frameNow && l == layerNow
                                            val fCur = f == frameNow
                                            TlCell(
                                                frame = f, layer = l, selected = sel, currentFrame = fCur,
                                                thumbRev = if (sel) thumbRev else structRev,
                                                frameThumb = frameThumb,
                                                cellSize = cell,
                                                onSelect = {
                                                    TimelineHub.curFrame = f
                                                    TimelineHub.curLayer = l
                                                    onFrameOp(3, f); onLayerOp(2, l)
                                                },
                                                onDragStart = { p ->
                                                    beginDrag(1, f, i18n("帧 ${f + 1}", "Frame ${f + 1}", "Bingkai ${f + 1}", "Кадр ${f + 1}"), "cell:$f:$l", p)
                                                },
                                                onDrag = { dx, dy ->
                                                    if (dragKind == 1) {
                                                        ghostPos.value += Offset(dx, dy)
                                                        dragAccX += dx
                                                        dragTo = (dragFrom + (dragAccX / cellPx).roundToInt())
                                                            .coerceIn(0, frameCount - 1)
                                                    }
                                                },
                                                onDragEnd = { if (dragKind == 1) endDrag() },
                                                onDragCancel = { dragKind = 0 },
                                                playing = playingNow,
                                                modifier = Modifier.offset(x = cell * c, y = cell * r)
                                                    .onGloballyPositioned {
                                                        origins["cell:${f}:$l"] = it.positionInRoot()
                                                    }
                                            )
                                        }
                                    }
                                }
                            }
                            if (layers > rowsWin) {
                                Spacer(Modifier.width(TL_SCROLL_GAP_DP.dp))
                                TlScrollbar(
                                    vertical = true,
                                    thumbFraction = rowsWin.toFloat() / layers,
                                    startFraction = if (maxWinL <= 0) 0f else winL.toFloat() / maxWinL,
                                    onFraction = { fr ->
                                        winL = (fr * maxWinL).roundToInt().coerceIn(0, maxWinL)
                                    },
                                    modifier = Modifier.width(TL_SCROLL_DP.dp).height(cell * rowsWin)
                                )
                            }
                        }
                        // 水平滚动条: 与网格留 6dp 间距, 宽度贴合整个网格列(含竖条占位)
                        if (frameCount > TL_COLS) {
                            Spacer(Modifier.height(TL_SCROLL_GAP_DP.dp))
                            TlScrollbar(
                                vertical = false,
                                thumbFraction = TL_COLS.toFloat() / frameCount,
                                startFraction = if (maxWinF <= 0) 0f else winF.toFloat() / maxWinF,
                                onFraction = { fr ->
                                    winF = (fr * maxWinF).roundToInt().coerceIn(0, maxWinF)
                                },
                                modifier = Modifier.fillMaxWidth().height(TL_SCROLL_DP.dp)
                            )
                        }
                    }
                }
            }
        }

        // 拖拽目标高亮 + 幽灵标签
        if (dragKind == 1) {
            val col = dragTo - winF
            if (col in 0 until TL_COLS) {
                Box(
                    Modifier.offset {
                        androidx.compose.ui.unit.IntOffset(
                            (matrixOrigin.x + col * cellPx).roundToInt(),
                            matrixOrigin.y.roundToInt()
                        )
                    }.size(cell, headH).padding(1.dp)
                        .background(Ep.Accent.copy(alpha = 0.35f), RoundedCornerShape(2.dp))
                        .border(1.dp, Ep.Accent, RoundedCornerShape(2.dp))
                )
            }
        } else if (dragKind == 2) {
            val row = (layers - 1 - dragTo) - winL
            if (row in 0 until rowsWin) {
                Box(
                    Modifier.offset {
                        androidx.compose.ui.unit.IntOffset(
                            (matrixOrigin.x - layerW.toPx() - 4.dp.toPx()).roundToInt(),
                            (matrixOrigin.y + headH.toPx() + 2.dp.toPx() + row * cellPx).roundToInt()
                        )
                    }.size(layerW, cell).padding(vertical = 1.dp)
                        .background(Ep.Accent.copy(alpha = 0.30f), RoundedCornerShape(2.dp))
                        .border(1.dp, Ep.Accent, RoundedCornerShape(2.dp))
                )
            }
        }
        if (dragKind != 0) {
            TlDragGhost(ghostPos, dragLabel)
        }

        // 循环区间精确设置
        if (showLoopMenu) {
            TlLoopMenu(
                frameCount = frameCount, loopA = loopA, loopB = loopB,
                onChange = { a, b -> loopA = a; loopB = b; onLoopRange(a, b) },
                onClose = { showLoopMenu = false }
            )
        }
        if (settingsLayer >= 0 && settingsLayer < layers) {
            val sl = settingsLayer
            val meta = layerMeta.getOrNull(sl)
            LayerSettingsOverlay(
                layer = sl,
                initialName = meta?.first?.ifBlank { i18n("图层 ${sl + 1}", "Layer ${sl + 1}", "Lapisan ${sl + 1}", "Слой ${sl + 1}") }
                    ?: i18n("图层 ${sl + 1}", "Layer ${sl + 1}", "Lapisan ${sl + 1}", "Слой ${sl + 1}"),
                initialOpacity = settingsLayerOp0,
                onRename = onRenameLayer,
                onOpacity = onLayerOpacity,
                onClose = { settingsLayer = -1 }
            )
        }
    }
    if (confirmDelFrame) {
        EpConfirmDialog(
            title = i18n("确认删除帧", "Delete frame?", "Hapus bingkai?", "Удалить кадр?"),
            message = i18n(
                "将删除当前帧在所有图层上的像素。",
                "All pixels on the current frame across every layer will be deleted.",
                "Semua piksel pada bingkai saat ini di semua lapisan akan dihapus."
            , "Все пиксели текущего кадра на каждом слое будут удалены."),
            onDismiss = { confirmDelFrame = false },
            onConfirm = {
                confirmDelFrame = false
                onFrameOp(2, 0)
            }
        )
    }
    if (confirmDelLayer) {
        EpConfirmDialog(
            title = i18n("确认删除图层", "Delete layer?", "Hapus lapisan?", "Удалить слой?"),
            message = i18n(
                "将删除当前图层在所有帧上的像素。",
                "All pixels on the current layer across every frame will be deleted.",
                "Semua piksel pada lapisan saat ini di semua bingkai akan dihapus."
            , "Все пиксели текущего слоя в каждом кадре будут удалены."),
            onDismiss = { confirmDelLayer = false },
            onConfirm = {
                confirmDelLayer = false
                if (layers > 1) onLayerOp(1, 0)
            }
        )
    }
}

// 图层设置: 名称 + 不透明度 + 模式(正常/平铺/蒙版) + 平铺参数 + 2.5D
@Composable
private fun LayerSettingsOverlay(
    layer: Int,
    initialName: String,
    initialOpacity: Int,
    onRename: (Int, String) -> Unit,
    onOpacity: (Int, Int) -> Unit,
    onClose: () -> Unit,
) {
    val props = remember(layer) { LayerOps.propsFor(layer) }
    val uiCtx = androidx.compose.ui.platform.LocalContext.current
    var name by remember(layer, initialName) { mutableStateOf(initialName) }
    var op by remember(layer, initialOpacity) { mutableFloatStateOf(initialOpacity / 1000f) }
    var lastPush by remember { mutableLongStateOf(0L) }
    // 图层模式/平铺
    var mode by remember(layer) { mutableIntStateOf(props.getOrElse(0) { 0 }) }
    var tw by remember(layer) { mutableIntStateOf(props.getOrElse(1) { 16 }) }
    var th by remember(layer) { mutableIntStateOf(props.getOrElse(2) { 16 }) }
    var offX by remember(layer) { mutableIntStateOf(props.getOrElse(3) { 0 }) }
    var offY by remember(layer) { mutableIntStateOf(props.getOrElse(4) { 0 }) }
    var showGrid by remember(layer) { mutableStateOf(props.getOrElse(5) { 0 } != 0) }
    var gridColor by remember(layer) { mutableIntStateOf(props.getOrElse(6) { 0x66FFFFFF }) }
    val indep0 = props.getOrElse(7) { 0 } != 0
    val lock0 = props.getOrElse(8) { 0 }
    var blend by remember(layer) { mutableIntStateOf(props.getOrElse(9) { 0 }) }
    // 2.5D(全局)
    val st25 = remember { LayerOps.state25D() }
    var on25 by remember { mutableStateOf(st25.getOrElse(0) { 0 } != 0) }
    var dep25 by remember { mutableIntStateOf(st25.getOrElse(1) { 5 }) }
    fun cancel() {
        onOpacity(layer, initialOpacity)
        onClose()
    }
    fun apply() {
        val nm = name.trim()
        if (nm.isNotEmpty()) onRename(layer, nm)
        onOpacity(layer, (op * 1000).roundToInt())
        LayerOps.setProps?.invoke(layer, mode, tw, th, offX, offY, showGrid, gridColor, indep0, lock0, blend)
        LayerOps.set25D?.invoke(on25, dep25, 0)
        onClose()
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
            .clickable(interactionSource = null, indication = null) { cancel() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.width(330.dp).heightIn(max = 620.dp)
                .epMenuBackground(RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .clickable(interactionSource = null, indication = null) {}
                .padding(12.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(i18n("图层设置"), color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("名称"), color = Ep.Sub, fontSize = 10.sp, modifier = Modifier.width(40.dp))
                androidx.compose.foundation.text.BasicTextField(
                    value = name,
                    onValueChange = { name = it.take(24) },   // 粘贴超长名字时截断
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp),
                    modifier = Modifier.weight(1f).height(32.dp)
                        .background(Ep.Panel2, RoundedCornerShape(3.dp))
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(i18n("不透明度 ${(op * 100).roundToInt()}%", "Opacity ${(op * 100).roundToInt()}%", "Opasitas ${(op * 100).roundToInt()}%", "Непрозрачность ${(op * 100).roundToInt()}%"), color = Ep.Sub, fontSize = 10.sp)
            EpSlider(
                value = op,
                onChange = {
                    op = it
                    val now = System.currentTimeMillis()
                    if (now - lastPush >= 50) {
                        lastPush = now
                        onOpacity(layer, (it * 1000).roundToInt())
                    }
                },
                onChangeFinished = { onOpacity(layer, (op * 1000).roundToInt()) },
                valueRange = 0f..1f,
                height = 26.dp,
                modifier = Modifier.fillMaxWidth()
            )
            // ---- 图层模式 ----
            LpSep()
            Text(i18n("图层模式"), color = Ep.Sub, fontSize = 10.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LpChip(i18n("正常"), mode == 0) { mode = 0 }
                LpChip(i18n("平铺"), mode == 1) { mode = 1 }
                LpChip(i18n("蒙版"), mode == 2) { mode = 2 }
            }
            if (mode == 2) {
                Spacer(Modifier.height(3.dp))
                Text(i18n("蒙版层不显示, 用自身 alpha 裁剪紧邻下方图层"), color = Ep.Sub, fontSize = 9.sp)
            }
            // ---- 混合模式(与正常/平铺/蒙版互不冲突) ----
            Spacer(Modifier.height(8.dp))
            Text(i18n("混合模式"), color = Ep.Sub, fontSize = 10.sp)
            Spacer(Modifier.height(4.dp))
            for (row in LP_BLEND_ROWS) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((idx, label) in row) LpChip(label, blend == idx) { blend = idx }
                }
                Spacer(Modifier.height(4.dp))
            }
            if (mode == 1) {
                Spacer(Modifier.height(6.dp))
                Text(i18n("网格大小"), color = Ep.Sub, fontSize = 10.sp)
                NumRow(i18n("宽"), tw, 1, 512) { tw = it }
                NumRow(i18n("高"), th, 1, 512) { th = it }
                Spacer(Modifier.height(4.dp))
                Text(i18n("网格偏移"), color = Ep.Sub, fontSize = 10.sp)
                NumRow("X", offX, -2048, 2048) { offX = it }
                NumRow("Y", offY, -2048, 2048) { offY = it }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("显示网格"), color = Ep.Sub, fontSize = 10.sp, modifier = Modifier.weight(1f))
                    LpChip(if (showGrid) i18n("开") else i18n("关"), showGrid) { showGrid = !showGrid }
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("网格颜色"), color = Ep.Sub, fontSize = 10.sp, modifier = Modifier.width(52.dp))
                    for (c in LP_GRID_COLORS) {
                        Box(
                            Modifier.padding(end = 5.dp).size(18.dp)
                                .background(Color(lpToArgb(c)), RoundedCornerShape(2.dp))
                                .border(if (gridColor == c) 2.dp else 1.dp,
                                    if (gridColor == c) Ep.HighlightSel else Ep.Line, RoundedCornerShape(2.dp))
                                .epClickable(interactionSource = null, indication = null) { gridColor = c }
                        )
                    }
                }
            }
            // ---- 2.5D 叠层 ----
            LpSep()
            val tooBig25 = maxOf(TimelineHub.canvasW, TimelineHub.canvasH) > 500
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("2.5D 叠层"), color = Ep.Sub, fontSize = 10.sp, modifier = Modifier.weight(1f))
                if (tooBig25) {
                    // 大画布不支持: 开关不可启用, 点击只提示
                    Box(
                        Modifier.height(24.dp)
                            .background(Ep.Panel2, RoundedCornerShape(3.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                android.widget.Toast.makeText(uiCtx,
                                    i18n("画布当前大小不支持 2.5D（最大 500×500）"),
                                    android.widget.Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 9.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("不支持"), color = Ep.Sub, fontSize = 10.sp) }
                } else {
                    LpChip(if (on25) i18n("开") else i18n("关"), on25) { on25 = !on25 }
                }
            }
            if (on25 && !tooBig25) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("叠层高度 $dep25", "Stack height $dep25", "Tinggi tumpukan $dep25", "Высота стека $dep25"), color = Ep.Text, fontSize = 10.sp, modifier = Modifier.width(74.dp))
                    EpSlider(
                        value = dep25.toFloat(),
                        onChange = { dep25 = it.roundToInt().coerceIn(1, 20) },
                        valueRange = 1f..20f,
                        height = 26.dp,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("旋转视角"), color = Ep.Sub, fontSize = 9.sp)
                    LpChip(i18n("复位"), false) { LayerOps.reset25DView?.invoke() }
                    Text(i18n("单指拖动画布可环绕查看"), color = Ep.Sub, fontSize = 8.5.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().height(30.dp), horizontalArrangement = Arrangement.End) {
                TlBtn(i18n("取消"), 52.dp, true) { cancel() }
                Spacer(Modifier.width(6.dp))
                TlBtn(i18n("确认"), 52.dp, true) { apply() }
            }
        }
    }
}

// 混合模式预设: 索引与 native raster::blendPixel 对齐
private val LP_BLEND_ROWS = listOf(
    listOf(0 to i18n("正常"), 1 to i18n("正片叠底"), 2 to i18n("滤色"), 3 to i18n("叠加")),
    listOf(4 to i18n("变暗"), 5 to i18n("变亮"), 6 to i18n("差值"), 7 to i18n("相加")),
    listOf(8 to i18n("柔光"), 9 to i18n("强光"))
)

// 平铺网格颜色预设(native ABGR, 半透明预乘)
private val LP_GRID_COLORS = intArrayOf(
    0x66FFFFFF, 0x66000000, 0x66000066, 0x66006600, 0x66660000, 0x66006666, 0x66666600
)

private fun lpToArgb(abgr: Int): Int {
    val a = (abgr ushr 24) and 0xFF
    val b = (abgr ushr 16) and 0xFF
    val g = (abgr ushr 8) and 0xFF
    val r = abgr and 0xFF
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

@Composable
private fun LpChip(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(24.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (on) Color.Black else Ep.Text, fontSize = 10.sp) }
}

@Composable
private fun LpSep() {
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))
    Spacer(Modifier.height(6.dp))
}

// 数字输入: − / 输入框 / + ; 只允许数字和负号
@Composable
private fun NumRow(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    fun commit(t: String) {
        val v = t.toIntOrNull()
        if (v != null) onChange(v.coerceIn(min, max))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 10.sp, modifier = Modifier.width(22.dp))
        TlSmall("−") { val nv = (value - 1).coerceAtLeast(min); onChange(nv); text = nv.toString() }
        androidx.compose.foundation.text.BasicTextField(
            value = text,
            onValueChange = { t ->
                text = t.filter { ch -> ch.isDigit() || (ch == '-' && text.isEmpty()) }.take(5)
                commit(text)
            },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 11.sp),
            modifier = Modifier.width(52.dp).height(24.dp).padding(horizontal = 6.dp, vertical = 5.dp)
                .background(Ep.Panel2, RoundedCornerShape(2.dp))
        )
        TlSmall("+") { val nv = (value + 1).coerceAtMost(max); onChange(nv); text = nv.toString() }
        Spacer(Modifier.width(10.dp))
    }
}

@Composable
private fun TlBtn(
    label: String,
    width: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    selected: Boolean = false,
    icon: Int = -1,
    onClick: () -> Unit,
) {
    Box(
        Modifier.width(width).fillMaxHeight()
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(2.dp))
            .border(if (selected) 1.dp else 0.dp,
                if (selected) Ep.HighlightSel else Color.Transparent, RoundedCornerShape(2.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        val fg = if (!enabled) Ep.Sub.copy(alpha = 0.5f) else if (selected) Color.Black else Ep.Text
        if (icon >= 0) EpIcon(icon, fg, size = 14.dp, enabled = enabled)
        else Text(label, color = fg, fontSize = 9.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun TlSmall(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(18.dp).background(Ep.Panel2, RoundedCornerShape(2.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (enabled) Ep.Text else Ep.Sub, fontSize = 11.sp) }
}

@Composable
private fun TlCellThumb(
    frame: Int, layer: Int, rev: Int,
    frameThumb: (Int, Int) -> IntArray,
    modifier: Modifier = Modifier,
    // 缩略图容器底色: 选中格传选中色, 让"当前帧×当前层"在透明像素处也一眼可辨
    bg: Color = Color(0xFF171B21),
) {
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, frame, layer, rev) {
        value = try {
            val px = frameThumb(frame, layer)
            val argb = IntArray(48 * 48)
            for (i in 0 until minOf(px.size, argb.size)) {
                val c = px[i]
                val a = (c ushr 24) and 0xFF
                argb[i] = (a shl 24) or (c and 0xFF00FF00.toInt()) or
                    ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
            }
            android.graphics.Bitmap.createBitmap(argb, 48, 48,
                android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        } catch (_: Throwable) { null }
    }
    Box(modifier.background(bg, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) {
        bmp?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(1.dp))
        }
    }
}

@Composable
private fun TlCell(
    frame: Int, layer: Int, selected: Boolean, currentFrame: Boolean,
    thumbRev: Int,
    frameThumb: (Int, Int) -> IntArray,
    onSelect: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    playing: Boolean,
    cellSize: androidx.compose.ui.unit.Dp = 38.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.size(cellSize).padding(1.dp)
            .background(if (selected) Ep.HighlightSel else Color(0xFF1A1F27),
                RoundedCornerShape(2.dp))
            .border(
                if (selected) 2.dp else 1.dp,
                when {
                    selected -> Ep.Accent                      // 当前帧×当前层: 蓝色描边最醒目
                    currentFrame -> Ep.HighlightSel.copy(alpha = 0.6f)  // 当前帧整列
                    else -> Color(0xFF2A323D)
                },
                RoundedCornerShape(2.dp)
            )
            .epClickable(interactionSource = null, indication = null) { onSelect() }
            .pointerInput(frame, layer, playing) {
                var total = Offset.Zero
                detectDragGesturesAfterLongPress(
                    onDragStart = { p -> total = Offset.Zero; onDragStart(p) },
                    onDrag = { ch, delta ->
                        if (!playing) {
                            total += delta
                            ch.consume()
                            onDrag(delta.x, delta.y)
                        }
                    },
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragCancel
                )
            },
        contentAlignment = Alignment.Center
    ) {
        // 选中格: 缩略图容器本身用选中底色(原来被深色底盖住, 只剩描边), 透明像素处直接露出选中色
        TlCellThumb(
            frame, layer, thumbRev, frameThumb,
            Modifier.fillMaxSize().padding(1.dp),
            bg = if (selected) Ep.HighlightSel else Color(0xFF171B21),
        )
    }
}

// 循环条: 两端手柄+中间整段拖动
@Composable
private fun TlLoopTrack(
    loopA: Int, loopB: Int, frameCount: Int,
    onA: (Int) -> Unit, onB: (Int) -> Unit,
    onDragChange: () -> Unit, onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val aState = rememberUpdatedState(loopA)
    val bState = rememberUpdatedState(loopB)
    Canvas(
        modifier.pointerInput(frameCount) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (frameCount <= 1) return@awaitEachGesture
                val w = size.width.toFloat().coerceAtLeast(1f)
                val a0 = aState.value.coerceIn(0, frameCount - 1)
                val b0 = bState.value.coerceIn(a0, frameCount - 1)
                val x0 = a0.toFloat() / frameCount * w
                val x1 = (b0 + 1).toFloat() / frameCount * w
                val edge = 20.dp.toPx()
                val mode = if (abs(down.position.x - x0) <= edge) 0
                else if (abs(down.position.x - x1) <= edge) 1 else 2
                var a = a0
                var b = b0
                val downFrame = down.position.x / w * (frameCount - 1)
                onDragChange()
                down.consume()
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    val at = (ch.position.x.coerceIn(0f, w) / w * (frameCount - 1))
                        .roundToInt().coerceIn(0, frameCount - 1)
                    when (mode) {
                        0 -> a = at.coerceIn(0, b0)
                        1 -> b = at.coerceIn(a0, frameCount - 1)
                        else -> {
                            val len = b0 - a0
                            val ns = (a0 + (at - downFrame).roundToInt())
                                .coerceIn(0, (frameCount - 1 - len).coerceAtLeast(0))
                            a = ns; b = ns + len
                        }
                    }
                    onA(a); onB(b)
                    ch.consume()
                }
                onDragEnd()
            }
        }
    ) {
        val w = size.width
        val h = size.height
        drawRoundRect(Color(0xFF2A323D), Offset(0f, h * 0.35f), Size(w, h * 0.3f),
            androidx.compose.ui.geometry.CornerRadius(h * 0.15f))
        val x0 = loopA.toFloat() / frameCount * w
        val x1 = (loopB + 1).toFloat() / frameCount * w
        drawRoundRect(Color(0xFF58A6FF).copy(alpha = 0.55f),
            Offset(x0, h * 0.35f), Size((x1 - x0).coerceAtLeast(2f), h * 0.3f),
            androidx.compose.ui.geometry.CornerRadius(h * 0.15f))
        drawRoundRect(Color(0xFF58A6FF), Offset(x0 - 2f, h * 0.08f), Size(4f, h * 0.84f),
            androidx.compose.ui.geometry.CornerRadius(2f))
        drawRoundRect(Color(0xFF58A6FF), Offset(x1 - 2f, h * 0.08f), Size(4f, h * 0.84f),
            androidx.compose.ui.geometry.CornerRadius(2f))
    }
}

@Composable
private fun TlScrollbar(
    vertical: Boolean,
    thumbFraction: Float,
    startFraction: Float,
    onFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fracState = rememberUpdatedState(thumbFraction)
    BoxWithConstraints(
        modifier.background(Color(0xFF20262E), RoundedCornerShape(4.dp))
            .pointerInput(vertical) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    fun apply(p: Offset) {
                        val track = if (vertical) size.height.toFloat() else size.width.toFloat()
                        val thumb = track * fracState.value.coerceIn(0.05f, 1f)
                        val travel = (track - thumb).coerceAtLeast(1f)
                        val pos = if (vertical) p.y else p.x
                        val f = ((pos - thumb * 0.5f) / travel).coerceIn(0f, 1f)
                        onFraction(f)
                    }
                    apply(down.position)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        apply(ch.position)
                        ch.consume()
                    }
                }
            }
    ) {
        val trackPx = if (vertical) constraints.maxHeight.toFloat() else constraints.maxWidth.toFloat()
        val thumbPx = (trackPx * thumbFraction.coerceIn(0.05f, 1f)).coerceAtLeast(14f)
        val startPx = startFraction.coerceIn(0f, 1f) * (trackPx - thumbPx).coerceAtLeast(0f)
        if (vertical) {
            Box(
                Modifier.width(maxWidth)
                    .height(with(LocalDensity.current) { thumbPx.toDp() })
                    .offset { androidx.compose.ui.unit.IntOffset(0, startPx.roundToInt()) }
                    .background(Ep.Accent.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
            )
        } else {
            Box(
                Modifier.height(maxHeight)
                    .width(with(LocalDensity.current) { thumbPx.toDp() })
                    .offset { androidx.compose.ui.unit.IntOffset(startPx.roundToInt(), 0) }
                    .background(Ep.Accent.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
            )
        }
    }
}

@Composable
private fun TlDragGhost(pos: State<Offset>, label: String) {
    Box(
        Modifier.offset {
            androidx.compose.ui.unit.IntOffset(
                (pos.value.x - 42.dp.toPx()).roundToInt(),
                (pos.value.y - 34.dp.toPx()).roundToInt()
            )
        }.height(24.dp).widthIn(min = 72.dp)
            .background(Color(0xFF152437), RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Accent, RoundedCornerShape(3.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 10.sp, maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp))
    }
}

@Composable
private fun TlLoopMenu(
    frameCount: Int, loopA: Int, loopB: Int,
    onChange: (Int, Int) -> Unit,
    onClose: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
        .clickable(interactionSource = null, indication = null) { onClose() },
        contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(280.dp).epMenuBackground(RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .clickable(interactionSource = null, indication = null) {}
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("循环区间"), color = Ep.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f))
                EpIcon(36, Ep.DangerSoft, modifier = Modifier.epClickable(interactionSource = null, indication = null) { onClose() }, size = 14.dp)
            }
            Spacer(Modifier.height(10.dp))
            for (isStart in listOf(true, false)) {
                val value = if (isStart) loopA else loopB
                Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (isStart) i18n("起点 ${value + 1}", "Start ${value + 1}", "Awal ${value + 1}", "Начало ${value + 1}")
                        else i18n("终点 ${value + 1}", "End ${value + 1}", "Akhir ${value + 1}", "Конец ${value + 1}"),
                        color = Ep.Text, fontSize = 11.sp, modifier = Modifier.weight(1f)
                    )
                    TlSmall("−") {
                        if (isStart) onChange((loopA - 1).coerceIn(0, loopB), loopB)
                        else onChange(loopA, (loopB - 1).coerceIn(loopA, frameCount - 1))
                    }
                    Spacer(Modifier.width(8.dp))
                    TlSmall("+") {
                        if (isStart) onChange((loopA + 1).coerceIn(0, loopB), loopB)
                        else onChange(loopA, (loopB + 1).coerceIn(loopA, frameCount - 1))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().height(32.dp)
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .epClickable(interactionSource = null, indication = null) {
                    onChange(0, frameCount - 1)
                }, contentAlignment = Alignment.Center) {
                Text(i18n("重置为全部帧"), color = Ep.Text, fontSize = 11.sp)
            }
            Spacer(Modifier.height(6.dp))
            Text(i18n("导出与播放只针对这个区间"), color = Ep.Sub, fontSize = 9.sp)
        }
    }
}
