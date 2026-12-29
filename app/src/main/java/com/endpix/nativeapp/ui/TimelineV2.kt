package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

// ---- 面板高度预算(单位 dp; 布局代码与可视行数公式共用同一组常量, 保证不溢出/不重叠) ----
private const val TL_LAYER_W = 142f       // 图层列固定宽(名称 + 显隐/锁/设置 + 状态文字整行)
private const val TL_PAD_DP = 16f         // 面板左右内边距 8+8(只参与宽度预算, 不参与高度)
private const val TL_VPAD_DP = 6f         // 面板上下内边距 3+3
private const val TL_HANDLE_DP = 10f      // 顶部拖把手(紧凑版热区)
private const val TL_TITLE_DP = 30f       // 标题行: 标题 + 状态 + 翻页 + ✕
private const val TL_PRIMARY_DP = 30f     // 主操作行(6 个按钮, 图标 + 文字)
private const val TL_STRIP_DP = 30f       // 可横滑工具条(洋葱/画笔/重排/循环快捷/格子)
private const val TL_SPEED_DP = 24f       // 速度行
private const val TL_LOOP_DP = 28f        // 循环行(数字输入框 + 拖动条)
private const val TL_GAP_DP = 3f          // 行间距
private const val TL_HEAD_DP = 20f        // 帧头行高
private const val TL_HEAD_GAP_DP = 2f     // 帧头与网格间距
private const val TL_SCROLL_DP = 14f      // 滚动条粗细(加粗, 好拖; 参与宽度预算, 不压缩网格)
private const val TL_SCROLL_GAP_DP = 6f   // 滚动条与网格间距
private const val TL_GRID_GAP_DP = 6f     // 图层列与网格间距

// 控制区 + 矩阵固定开销(不含可视行) = 215dp(旧版 298dp)
private const val TL_FIXED_DP =
    TL_VPAD_DP + TL_HANDLE_DP + TL_TITLE_DP + TL_PRIMARY_DP + TL_STRIP_DP + TL_SPEED_DP +
        TL_LOOP_DP + 5f * TL_GAP_DP + TL_HEAD_DP + TL_HEAD_GAP_DP + TL_SCROLL_GAP_DP + TL_SCROLL_DP

// 面板高度存储版本: v4 = 紧凑控制区; v3 = 旧控制区(298dp), 迁移时按差值把旧高度减下来
private const val TL_PANEL_H_VER = 4
private const val TL_FIXED_DP_V3 = 298f

// 格子大小三档(目标最小边长 dp; 实际边长 = 可用宽 / 列数)
private val TL_CELL_TARGETS = floatArrayOf(34f, 40f, 54f)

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
    var curLayerCount by mutableIntStateOf(0)
    var curMapPlaying by mutableStateOf(false)
    // 时间轴面板当前高度(dp): TimelineSheet 实时写入; MainActivity 的
    // fitCanvasAboveTimeline 用它把画布居中到"性能栏下～时间轴上沿"的空区域
    var panelHDp by mutableFloatStateOf(394f)
    // 面板首帧量出真实高度后回调(时间轴刚打开且尚未按真实高度 fit 时, MainActivity 用来精确重摆画布)
    var onPanelMeasured: ((Float) -> Unit)? = null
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

private fun tlFrameWord(f1: Int): String =
    i18n("帧 $f1", "Frame $f1", "Bingkai $f1", "Кадр $f1")

private fun tlLayerWord(l1: Int): String =
    i18n("图层 $l1", "Layer $l1", "Lapisan $l1", "Слой $l1")

private fun tlFastRefresh() {
    // 动作走引擎队列; 引擎处理完 structRev 才 +1, 这里把 stats/缩略图轮询加快, 不让格子等 500ms
    StatsHub.fastUntilMs = android.os.SystemClock.elapsedRealtime() + 1500L
}

// [m4 时间轴重设计] 大按钮 + 可横滑工具条 + 循环数字输入 + 单层帧重排/交换 + 缩略图不闪白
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
    onReorderFrame: (Int, Int, Int) -> Unit,
    onSwapFrames: (Int, Int, Int) -> Unit,
    onReorderLayer: (Int, Int) -> Unit,
    onOnion: (Boolean) -> Unit,
    onPlayBrush: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val d = LocalDensity.current
    val uiCtx = androidx.compose.ui.platform.LocalContext.current
    val uiPrefs = remember(uiCtx) {
        uiCtx.getSharedPreferences("endpix", android.content.Context.MODE_PRIVATE)
    }
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val view = androidx.compose.ui.platform.LocalView.current
    val screenHdp = if (view.height > 0) view.height / d.density else cfg.screenHeightDp.toFloat()
    // 固定比例铺满左右: 格子边长按"实际可用宽度"均分.
    // 不能用 cfg.screenWidthDp —— 界面大小会通过 LocalDensity 缩放, 配置里的 dp 宽度是未缩放的,
    // 会导致格子算大、面板右侧溢出. 这里用 View 像素宽 / 当前(已缩放的)density.
    val screenWdp = if (view.width > 0) view.width / d.density else cfg.screenWidthDp.toFloat()

    // ---- 格子大小(可切换, 记住) → 列数按可用宽度自动算, 保证格子够大够好点 ----
    var zoom by remember { mutableIntStateOf(uiPrefs.getInt("tlCellZoom", 1).coerceIn(0, 2)) }
    val gridWdp = (screenWdp - TL_PAD_DP - TL_LAYER_W - TL_GRID_GAP_DP -
        TL_SCROLL_GAP_DP - TL_SCROLL_DP).coerceAtLeast(60f)
    val cols = (gridWdp / TL_CELL_TARGETS[zoom]).toInt().coerceIn(2, 8)
    val cellDp = (gridWdp / cols).coerceIn(26f, 72f)
    val cell = cellDp.dp
    val cellPx = with(d) { cell.toPx() }

    // ---- 面板高度: 拖把手上下拉伸, 记住高度 ----
    val minPanelH = TL_FIXED_DP + cellDp
    val maxPanelH = kotlin.math.max(minPanelH + 8f, kotlin.math.min(screenHdp * 0.86f, 760f))
    val defPanelH = (TL_FIXED_DP + 4f * cellDp).coerceIn(minPanelH, maxPanelH)
    var panelH by remember {
        mutableFloatStateOf(
            run {
                val ver = uiPrefs.getInt("tlPanelHVer", 0)
                val saved = uiPrefs.getFloat("tlPanelHDp3", 0f)
                when {
                    // v4+: 直接沿用存的高度
                    ver >= TL_PANEL_H_VER -> if (saved < minPanelH) defPanelH else saved
                    // v3 旧用户: 控制区变矮了 → 面板按差值减下来, 底部可见行数尽量不变
                    ver == 3 && saved > 0f -> saved - (TL_FIXED_DP_V3 - TL_FIXED_DP)
                    // 没存过 / 更早版本: 用新默认(控制区 + 4 行格子)
                    else -> defPanelH
                }.coerceIn(minPanelH, maxPanelH)
            }
        )
    }
    LaunchedEffect(Unit) {
        if (uiPrefs.getInt("tlPanelHVer", 0) < TL_PANEL_H_VER) {
            uiPrefs.edit().putInt("tlPanelHVer", TL_PANEL_H_VER)
                .putFloat("tlPanelHDp3", panelH).apply()
        }
    }
    LaunchedEffect(minPanelH, maxPanelH) { panelH = panelH.coerceIn(minPanelH, maxPanelH) }
    // 面板高度变化 → 立刻同步给 MainActivity(画布居中) + 去抖落盘(后台/旋转/重建不丢)
    LaunchedEffect(panelH) {
        TimelineHub.panelHDp = panelH
        TimelineHub.onPanelMeasured?.invoke(panelH)
        kotlinx.coroutines.delay(200)
        uiPrefs.edit().putInt("tlPanelHVer", TL_PANEL_H_VER)
            .putFloat("tlPanelHDp3", panelH).apply()
    }
    // 面板被移除(关闭/后台/重建)时再兜底存一次, 防止去抖还没来得及写
    val panelHLatest = rememberUpdatedState(panelH)
    DisposableEffect(Unit) {
        onDispose {
            uiPrefs.edit().putInt("tlPanelHVer", TL_PANEL_H_VER)
                .putFloat("tlPanelHDp3", panelHLatest.value).apply()
        }
    }

    // 矩阵可视行数: 由面板实际剩余高度算, 向下取整 → 网格永远刚好填满, 不溢出面板
    val rowsWin = ((panelH - TL_FIXED_DP) / cellDp + 0.05f).toInt().coerceIn(1, 16)
    val maxWinF = (frameCount - cols).coerceAtLeast(0)
    val maxWinL = (layers - rowsWin).coerceAtLeast(0)
    // 矩阵滚动窗口: 后台/Activity 重建后从 prefs 恢复; 用引擎 tick 的真实帧/层数夹紧,
    // 避免冷启动 stats 还没到(默认 1 帧)时把恢复值夹成 0; 就绪前不让 TlWindowFollow 抢窗口
    val savedWinF = remember { uiPrefs.getInt("tlWinF", 0).coerceAtLeast(0) }
    val savedWinL = remember { uiPrefs.getInt("tlWinL", 0).coerceAtLeast(0) }
    val tickCountsReady = TimelineHub.tickSeen && TimelineHub.curFrameCount > 0 && TimelineHub.curLayerCount > 0
    var winF by remember {
        mutableIntStateOf(
            if (tickCountsReady) savedWinF.coerceIn(0, (TimelineHub.curFrameCount - cols).coerceAtLeast(0))
            else 0
        )
    }
    var winL by remember {
        mutableIntStateOf(
            if (tickCountsReady) savedWinL.coerceIn(0, (TimelineHub.curLayerCount - rowsWin).coerceAtLeast(0))
            else 0
        )
    }
    var winRestored by remember { mutableStateOf(tickCountsReady) }
    LaunchedEffect(TimelineHub.tickSeen, TimelineHub.curFrameCount, TimelineHub.curLayerCount) {
        if (!winRestored && TimelineHub.tickSeen &&
            TimelineHub.curFrameCount > 0 && TimelineHub.curLayerCount > 0
        ) {
            winF = savedWinF.coerceIn(0, (TimelineHub.curFrameCount - cols).coerceAtLeast(0))
            winL = savedWinL.coerceIn(0, (TimelineHub.curLayerCount - rowsWin).coerceAtLeast(0))
            winRestored = true
        }
    }
    LaunchedEffect(winF, winL, winRestored, frameCount, layers) {
        if (!winRestored || frameCount <= 0 || layers <= 0) return@LaunchedEffect
        kotlinx.coroutines.delay(200)
        uiPrefs.edit().putInt("tlWinF", winF).putInt("tlWinL", winL).apply()
    }
    val winFLatest = rememberUpdatedState(winF)
    val winLLatest = rememberUpdatedState(winL)
    val winRestoredLatest = rememberUpdatedState(winRestored)
    DisposableEffect(Unit) {
        onDispose {
            if (winRestoredLatest.value) {
                uiPrefs.edit().putInt("tlWinF", winFLatest.value).putInt("tlWinL", winLLatest.value).apply()
            }
        }
    }

    // ---- 活状态(引擎 40ms tick): 只在子组件里读, 避免整面板每 tick 重组 ----
    fun frameNow(): Int =
        if (TimelineHub.tickSeen && TimelineHub.curFrame in 0 until frameCount) TimelineHub.curFrame
        else frameIdx

    fun layerNow(): Int =
        if (TimelineHub.tickSeen && TimelineHub.curLayer in 0 until layers) TimelineHub.curLayer
        else active

    val playingNow = if (TimelineHub.tickSeen) TimelineHub.curMapPlaying else playing

    // ---- 循环区间本地状态(拖动跟手, 50ms 节流下发; 数字输入立即下发) ----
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
    val onLoopRangeLatest = rememberUpdatedState(onLoopRange)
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
            onLoopRangeLatest.value(loopALatest.value, loopBLatest.value)
            kotlinx.coroutines.delay(50)
        }
    }
    var showLoopMenu by remember { mutableStateOf(false) }

    // 循环输入校验: 1-based 输入 → clamp 到 1..frameCount, 且保证 起点 ≤ 终点(夹到另一端, 不互换)
    fun commitLoopStart(v1: Int) {
        val hi = (frameCount - 1).coerceAtLeast(0)
        val a = (v1 - 1).coerceIn(0, hi).coerceAtMost(loopB)
        loopA = a
        onLoopRange(a, loopB)
    }

    fun commitLoopEnd(v1: Int) {
        val hi = (frameCount - 1).coerceAtLeast(0)
        val b = (v1 - 1).coerceIn(0, hi).coerceAtLeast(loopA)
        loopB = b
        onLoopRange(loopA, b)
    }

    fun loopStartToCurrent() {
        val hi = (frameCount - 1).coerceAtLeast(0)
        val f = frameNow().coerceIn(0, hi)
        loopA = f
        if (loopB < f) loopB = f
        onLoopRange(loopA, loopB)
    }

    fun loopEndToCurrent() {
        val hi = (frameCount - 1).coerceAtLeast(0)
        val f = frameNow().coerceIn(0, hi)
        loopB = f
        if (loopA > f) loopA = f
        onLoopRange(loopA, loopB)
    }

    fun loopAll() {
        val hi = (frameCount - 1).coerceAtLeast(0)
        loopA = 0
        loopB = hi
        onLoopRange(0, hi)
    }

    // 重排/交换开关也是工具子菜单选项, 后台回来必须保持
    var swapMode by remember { mutableStateOf(uiPrefs.getBoolean("uiSwapMode", false)) }
    var settingsLayer by remember { mutableIntStateOf(-1) }
    var settingsLayerOp0 by remember { mutableIntStateOf(1000) }
    var confirmDelFrame by remember { mutableStateOf(false) }
    var confirmDelLayer by remember { mutableStateOf(false) }
    // 结构版本直接读引擎的: 引擎处理完重排/交换/增删后才 +1, 避免先刷新读到旧缩略图
    val structRev = TimelineHub.structRev
    // 删除/新增图层后设置浮层可能越界 → 安全关闭
    LaunchedEffect(layers) { if (settingsLayer >= layers) settingsLayer = -1 }

    // ---- 拖拽状态(只在子组件/回调里读, 避免矩阵每帧重组) ----
    var dragKind by remember { mutableIntStateOf(0) }     // 1=单层帧 2=图层
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragTo by remember { mutableIntStateOf(-1) }
    var dragLayer by remember { mutableIntStateOf(-1) }   // kind==1 时作用的图层
    var dragLabel by remember { mutableStateOf("") }
    val ghostPos = remember { mutableStateOf(Offset.Zero) }
    val origins = remember { mutableStateMapOf<String, Offset>() }
    var panelOrigin by remember { mutableStateOf(Offset.Zero) }
    var gridOrigin by remember { mutableStateOf(Offset.Zero) }
    var layerColOrigin by remember { mutableStateOf(Offset.Zero) }
    var lastAutoScrollMs by remember { mutableLongStateOf(0L) }

    // 平移(直接拖网格滚窗口)
    var panActive by remember { mutableStateOf(false) }
    var panStartF by remember { mutableIntStateOf(0) }
    var panStartL by remember { mutableIntStateOf(0) }
    var panAccX by remember { mutableFloatStateOf(0f) }
    var panAccY by remember { mutableFloatStateOf(0f) }

    fun beginDrag(kind: Int, from: Int, layer: Int, label: String, key: String, local: Offset): Boolean {
        if (playingNow) return false
        dragKind = kind
        dragFrom = from
        dragTo = from
        dragLayer = layer
        dragLabel = label
        val o = origins[key] ?: Offset.Zero
        ghostPos.value = o + local
        return true
    }

    fun endDrag() {
        val kind = dragKind
        val a = dragFrom
        val b = dragTo
        val l = dragLayer
        dragKind = 0
        dragFrom = -1
        dragTo = -1
        dragLayer = -1
        if (a < 0 || b < 0 || a == b) return
        if (kind == 1) {
            // 单层: 只动 layer 这一层的帧, 其它层原地不动
            if (swapMode) onSwapFrames(l, a, b) else onReorderFrame(l, a, b)
        } else if (kind == 2) {
            onReorderLayer(a, b)
        }
        tlFastRefresh()
    }

    fun cancelDrag() {
        dragKind = 0
        dragFrom = -1
        dragTo = -1
        dragLayer = -1
    }

    // 帧拖拽: 目标帧 = 幽灵所在列(自动滚动时窗口移动, 目标跟着手指走)
    fun frameDragMove(delta: Offset) {
        if (dragKind != 1) return
        ghostPos.value += delta
        val gx = ghostPos.value.x
        val left = gridOrigin.x
        val right = gridOrigin.x + cols * cellPx
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastAutoScrollMs > 110L) {
            if (gx < left + cellPx * 0.55f && winF > 0) {
                winF -= 1; lastAutoScrollMs = now
            } else if (gx > right - cellPx * 0.55f && winF < maxWinF) {
                winF += 1; lastAutoScrollMs = now
            }
        }
        val col = ((gx - left) / cellPx).toInt().coerceIn(0, cols - 1)
        val to = (winF + col).coerceIn(0, (frameCount - 1).coerceAtLeast(0))
        dragTo = to
        dragLabel = "L${dragLayer + 1} · " + tlFrameWord(dragFrom + 1) +
            (if (to != dragFrom) " → " + tlFrameWord(to + 1) else "")
    }

    // 图层拖拽: 目标层 = 幽灵所在行
    fun layerDragMove(delta: Offset) {
        if (dragKind != 2) return
        ghostPos.value += delta
        val gy = ghostPos.value.y
        val top = layerColOrigin.y
        val bottom = top + rowsWin * cellPx
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastAutoScrollMs > 110L) {
            if (gy < top + cellPx * 0.55f && winL > 0) {
                winL -= 1; lastAutoScrollMs = now
            } else if (gy > bottom - cellPx * 0.55f && winL < maxWinL) {
                winL += 1; lastAutoScrollMs = now
            }
        }
        val row = ((gy - top) / cellPx).toInt().coerceIn(0, (rowsWin - 1).coerceAtLeast(0))
        val to = (layers - 1 - (winL + row)).coerceIn(0, (layers - 1).coerceAtLeast(0))
        dragTo = to
        dragLabel = tlLayerWord(dragFrom + 1) +
            (if (to != dragFrom) " → " + tlLayerWord(to + 1) else "")
    }

    fun panBegin() {
        panActive = true
        panStartF = winF
        panStartL = winL
        panAccX = 0f
        panAccY = 0f
    }

    fun panMove(dx: Float, dy: Float) {
        panAccX += dx
        panAccY += dy
        val nf = (panStartF - (panAccX / cellPx).roundToInt()).coerceIn(0, maxWinF)
        val nl = (panStartL - (panAccY / cellPx).roundToInt()).coerceIn(0, maxWinL)
        if (nf != winF) winF = nf
        if (nl != winL) winL = nl
    }

    val stripScroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    // 窗口自动跟随当前帧/当前层(在子组件里读 tick; 用户正在拖拽/平移时不抢窗口)
    TlWindowFollow(
        frameNow = ::frameNow, layerNow = ::layerNow,
        frameCount = frameCount, layers = layers, cols = cols, rowsWin = rowsWin,
        maxWinF = maxWinF, maxWinL = maxWinL,
        winF = winF, winL = winL,
        hold = panActive || dragKind != 0 || !winRestored,
        onWin = { f, l -> winF = f; winL = l },
    )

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
                .background(Ep.Panel, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                .padding(horizontal = 8.dp, vertical = (TL_VPAD_DP / 2f).dp)
        ) {
            // 活动把手: 上下拖动改时间轴高度(记住高度), 松手落盘; 热区 10dp, 整条可拖
            Box(
                Modifier.fillMaxWidth().height(TL_HANDLE_DP.dp)
                    .pointerInput(minPanelH, maxPanelH) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                uiPrefs.edit().putInt("tlPanelHVer", TL_PANEL_H_VER)
                                    .putFloat("tlPanelHDp3", panelH).apply()
                            },
                            onVerticalDrag = { _, dy ->
                                panelH = (panelH - dy / d.density)
                                    .coerceIn(minPanelH, maxPanelH)
                                TimelineHub.panelHDp = panelH
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.width(44.dp).height(4.dp)
                    .background(Ep.Sub.copy(alpha = 0.6f), RoundedCornerShape(2.dp)))
            }

            // ---- 标题行: 标题 + 帧/层状态 + 播放中 + 帧窗口翻页 + 关闭(只能点 ✕ 关闭) ----
            Row(
                Modifier.fillMaxWidth().height(TL_TITLE_DP.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(i18n("时间轴"), color = Ep.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(6.dp))
                TlStatusChips(
                    frameNow = ::frameNow, layerNow = ::layerNow,
                    frameCount = frameCount, layers = layers, playing = playingNow,
                    modifier = Modifier.weight(1f),
                )
                TlToolButton(
                    TlIc.PAGE_PREV,
                    onClick = { winF = (winF - cols).coerceAtLeast(0) },
                    size = 26.dp, iconSize = 14.dp, enabled = winF > 0, tint = Ep.Text,
                    background = Ep.Panel2, borderColor = Ep.Line,
                )
                Text(
                    "${winF + 1}–${minOf(frameCount, winF + cols)}",
                    color = Ep.Sub, fontSize = 10.sp, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                TlToolButton(
                    TlIc.PAGE_NEXT,
                    onClick = { winF = (winF + cols).coerceAtMost(maxWinF) },
                    size = 26.dp, iconSize = 14.dp, enabled = winF < maxWinF, tint = Ep.Text,
                    background = Ep.Panel2, borderColor = Ep.Line,
                )
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier.size(26.dp)
                        .background(Ep.Danger.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Danger.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                        .epClickable(interactionSource = null, indication = null) { onClose() },
                    contentAlignment = Alignment.Center
                ) { TlIcon(TlIc.CLOSE, Ep.DangerSoft, size = 14.dp) }
            }
            Spacer(Modifier.height(TL_GAP_DP.dp))

            // ---- 主操作行: 播放/暂停 + 帧增删复制 + 层增删(6 个 30dp 紧凑按钮, 图标 + 文字) ----
            Row(
                Modifier.fillMaxWidth().height(TL_PRIMARY_DP.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TlBigButton(
                    label = if (playingNow) i18n("暂停", "Pause", "Jeda", "Пауза")
                    else i18n("播放", "Play", "Putar", "Пуск"),
                    icon = if (playingNow) TlIc.PAUSE else TlIc.PLAY,
                    onClick = {
                        TimelineHub.curMapPlaying = !playingNow
                        onFrameOp(4, 0)
                    },
                    modifier = Modifier.weight(1.25f),
                    selected = playingNow,
                    height = TL_PRIMARY_DP.dp, iconSize = 15.dp, fontSize = 10.sp,
                )
                TlBigButton(
                    label = i18n("+帧", "+Frame", "+Bingkai", "+Кадр"),
                    icon = TlIc.FRAME_ADD,
                    onClick = { onFrameOp(0, 0); tlFastRefresh() },
                    modifier = Modifier.weight(1f),
                    enabled = !playingNow,
                    height = TL_PRIMARY_DP.dp, iconSize = 15.dp, fontSize = 10.sp,
                )
                TlBigButton(
                    label = i18n("复制", "Copy", "Salin", "Копия"),
                    icon = TlIc.FRAME_COPY,
                    onClick = { onFrameOp(1, 0); tlFastRefresh() },
                    modifier = Modifier.weight(1f),
                    enabled = !playingNow,
                    height = TL_PRIMARY_DP.dp, iconSize = 15.dp, fontSize = 10.sp,
                )
                TlBigButton(
                    label = i18n("删帧", "Delete", "Hapus", "Удалить"),
                    icon = TlIc.FRAME_DEL,
                    onClick = { confirmDelFrame = true },
                    modifier = Modifier.weight(1f),
                    enabled = !playingNow,
                    danger = true,
                    height = TL_PRIMARY_DP.dp, iconSize = 15.dp, fontSize = 10.sp,
                )
                TlBigButton(
                    label = i18n("+层", "+Layer", "+Lapisan", "+Слой"),
                    icon = TlIc.LAYER_ADD,
                    onClick = { onLayerOp(0, 0); tlFastRefresh() },
                    modifier = Modifier.weight(1f),
                    enabled = !playingNow,
                    height = TL_PRIMARY_DP.dp, iconSize = 15.dp, fontSize = 10.sp,
                )
                TlBigButton(
                    label = i18n("−层", "−Layer", "−Lapisan", "−Слой"),
                    icon = TlIc.LAYER_DEL,
                    onClick = { if (layers > 1) confirmDelLayer = true },
                    modifier = Modifier.weight(1f),
                    enabled = !playingNow && layers > 1,
                    danger = true,
                    height = TL_PRIMARY_DP.dp, iconSize = 15.dp, fontSize = 10.sp,
                )
            }
            Spacer(Modifier.height(TL_GAP_DP.dp))

            // ---- 工具条(可横滑): 洋葱 / 播放画笔 / 单层重排·交换 / 图层设置 / 格子 / 循环快捷 ----
            Row(
                Modifier.fillMaxWidth().height(TL_STRIP_DP.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier.weight(1f).horizontalScroll(stripScroll),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TlChip(
                        label = i18n("洋葱", "Onion", "Bawang", "Лук"),
                        icon = TlIc.ONION,
                        onClick = { onOnion(!onion) },
                        selected = onion,
                        height = 28.dp, iconSize = 14.dp, fontSize = 10.sp,
                    )
                    TlChip(
                        label = i18n("播放画笔", "Play brush", "Kuas putar", "Кисть воспр."),
                        icon = TlIc.PLAY_BRUSH,
                        onClick = { onPlayBrush(!playBrush) },
                        selected = playBrush,
                        height = 28.dp, iconSize = 14.dp, fontSize = 10.sp,
                    )
                    TlChip(
                        label = if (swapMode)
                            i18n("交换(当前层)", "Swap (layer)", "Tukar (lapisan)", "Обмен (слой)")
                        else
                            i18n("重排(当前层)", "Reorder (layer)", "Susun (lapisan)", "Порядок (слой)"),
                        icon = if (swapMode) TlIc.SWAP else TlIc.REORDER,
                        onClick = {
                            swapMode = !swapMode
                            uiPrefs.edit().putBoolean("uiSwapMode", swapMode).apply()
                            android.widget.Toast.makeText(
                                uiCtx,
                                i18n(
                                    "长按拖动帧: 只影响当前图层",
                                    "Long-press drag a frame: affects the current layer only",
                                    "Tekan lama & seret bingkai: hanya memengaruhi lapisan saat ini",
                                    "Долгое нажатие и перетаскивание кадра: только текущий слой"
                                ),
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        },
                        enabled = !playingNow,
                        selected = swapMode,
                        height = 28.dp, iconSize = 14.dp, fontSize = 10.sp,
                    )
                    TlChip(
                        label = i18n("图层设置", "Layer settings", "Setelan lapisan", "Настройки слоя"),
                        icon = TlIc.SETTINGS,
                        onClick = {
                            val l = layerNow().coerceIn(0, (layers - 1).coerceAtLeast(0))
                            settingsLayerOp0 = layerMeta.getOrNull(l)?.second ?: 1000
                            settingsLayer = l
                        },
                        enabled = layers > 0,
                        height = 28.dp, iconSize = 14.dp, fontSize = 10.sp,
                    )
                    TlChip(
                        label = i18n("格子", "Cells", "Sel", "Ячейки") + "·" + when (zoom) {
                            0 -> i18n("小", "S", "Kecil", "М")
                            2 -> i18n("大", "L", "Besar", "Б")
                            else -> i18n("中", "M", "Sedang", "С")
                        },
                        icon = TlIc.CELL,
                        onClick = {
                            zoom = (zoom + 1) % 3
                            uiPrefs.edit().putInt("tlCellZoom", zoom).apply()
                        },
                        height = 28.dp, iconSize = 14.dp, fontSize = 10.sp,
                    )
                    TlChip(
                        label = i18n("起点=当前", "Start=current", "Awal=saat ini", "Нач.=текущий"),
                        icon = TlIc.LOOP_IN,
                        onClick = { loopStartToCurrent() },
                        height = 28.dp, iconSize = 14.dp, fontSize = 10.sp,
                    )
                    TlChip(
                        label = i18n("终点=当前", "End=current", "Akhir=saat ini", "Кон.=текущий"),
                        icon = TlIc.LOOP_OUT,
                        onClick = { loopEndToCurrent() },
                        height = 28.dp, iconSize = 14.dp, fontSize = 10.sp,
                    )
                    TlChip(
                        label = i18n("全部帧", "All frames", "Semua bingkai", "Все кадры"),
                        icon = TlIc.LOOP_ALL,
                        onClick = { loopAll() },
                        height = 28.dp, iconSize = 14.dp, fontSize = 10.sp,
                    )
                }
                Spacer(Modifier.width(4.dp))
                TlToolButton(
                    TlIc.STRIP_NEXT,
                    onClick = {
                        val maxV = stripScroll.maxValue
                        val target = if (stripScroll.value >= maxV - 4) 0
                        else (stripScroll.value + 260).coerceAtMost(maxV)
                        scope.launch { stripScroll.animateScrollTo(target) }
                    },
                    size = 26.dp, iconSize = 14.dp, tint = Ep.Text,
                    background = Ep.Panel2, borderColor = Ep.Line,
                )
            }
            Spacer(Modifier.height(TL_GAP_DP.dp))

            // ---- 速度行: 图标 + 标签 + 滑条 + 数值(状态收在子组件里, 拖动不重组整面板) ----
            TlSpeedRow(
                speed = speed,
                onSpeed = { v -> onFrameOp(5, v) },
                modifier = Modifier.fillMaxWidth().height(TL_SPEED_DP.dp),
            )
            Spacer(Modifier.height(TL_GAP_DP.dp))

            // ---- 循环行: 区间读数(点开精确面板) + 起点/终点数字输入框 + 拖动条 ----
            Row(
                Modifier.fillMaxWidth().height(TL_LOOP_DP.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val all = loopA <= 0 && loopB >= frameCount - 1
                Box(
                    Modifier.width(86.dp).height(26.dp)
                        .background(Ep.Panel2, RoundedCornerShape(3.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                        .epClickable(interactionSource = null, indication = null) { showLoopMenu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TlIcon(TlIc.LOOP, Ep.Sub, size = 13.dp)
                        Spacer(Modifier.width(3.dp))
                        Text(
                            if (all) i18n("循环·全部", "Loop·All", "Ulang·Semua", "Цикл·Все")
                            else i18n("循环 ${loopA + 1}–${loopB + 1}", "Loop ${loopA + 1}–${loopB + 1}",
                                "Ulang ${loopA + 1}–${loopB + 1}", "Цикл ${loopA + 1}–${loopB + 1}"),
                            color = Ep.Text, fontSize = 10.sp, maxLines = 1, softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
                TlNumField(
                    value = loopA + 1, min = 1, max = frameCount.coerceAtLeast(1),
                    onCommit = { v -> commitLoopStart(v) },
                    width = 48.dp, height = 26.dp, fontSize = 12.sp,
                )
                Text("–", color = Ep.Sub, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 3.dp))
                TlNumField(
                    value = loopB + 1, min = 1, max = frameCount.coerceAtLeast(1),
                    onCommit = { v -> commitLoopEnd(v) },
                    width = 48.dp, height = 26.dp, fontSize = 12.sp,
                )
                Spacer(Modifier.width(4.dp))
                TlLoopTrack(
                    loopA = loopA, loopB = loopB, frameCount = frameCount,
                    onA = { loopA = it }, onB = { loopB = it },
                    onDragChange = { loopDragging = true },
                    onDragEnd = { loopDragging = false; onLoopRange(loopA, loopB) },
                    modifier = Modifier.weight(1f).height(TL_LOOP_DP.dp)
                )
            }
            Spacer(Modifier.height(TL_GAP_DP.dp))

            // ---- 矩阵: 图层列 + 帧头 + 格子窗口 + 竖/横滚动条 ----
            Row(Modifier.fillMaxWidth().weight(1f)) {
                // 图层列
                Column(Modifier.width(TL_LAYER_W.dp).fillMaxHeight()) {
                    Row(
                        Modifier.fillMaxWidth().height(TL_HEAD_DP.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TlIcon(TlIc.LAYER, Ep.Sub, size = 12.dp)
                        Spacer(Modifier.width(4.dp))
                        Text(i18n("图层"), color = Ep.Sub, fontSize = 10.sp, maxLines = 1,
                            modifier = Modifier.weight(1f))
                        TlToolButton(
                            TlIc.PAGE_UP,
                            onClick = { winL = (winL - 1).coerceAtLeast(0) },
                            size = 18.dp, iconSize = 11.dp, enabled = winL > 0,
                            tint = Ep.Text, background = Ep.Panel2, borderColor = Ep.Line,
                        )
                        Spacer(Modifier.width(3.dp))
                        TlToolButton(
                            TlIc.PAGE_DOWN,
                            onClick = { winL = (winL + 1).coerceAtMost(maxWinL) },
                            size = 18.dp, iconSize = 11.dp, enabled = winL < maxWinL,
                            tint = Ep.Text, background = Ep.Panel2, borderColor = Ep.Line,
                        )
                    }
                    Spacer(Modifier.height(TL_HEAD_GAP_DP.dp))
                    Column(
                        Modifier.fillMaxWidth().weight(1f)
                            .onGloballyPositioned { layerColOrigin = it.positionInRoot() - panelOrigin }
                    ) {
                        for (r in 0 until rowsWin) {
                            val l = layers - 1 - (winL + r)
                            if (l < 0) {
                                Box(
                                    Modifier.fillMaxWidth().height(cell).padding(vertical = 1.dp)
                                        .background(Color(0xFF14181E), RoundedCornerShape(3.dp))
                                )
                            } else {
                                TlLayerRow(
                                    layer = l,
                                    layerNow = ::layerNow,
                                    frameNow = ::frameNow,
                                    cell = cell,
                                    vis = (visBits and (1L shl l)) != 0L,
                                    lck = (lckBits and (1L shl l)) != 0L,
                                    name = layerMeta.getOrNull(l)?.first?.ifBlank { tlLayerWord(l + 1) }
                                        ?: tlLayerWord(l + 1),
                                    opacity = layerMeta.getOrNull(l)?.second ?: 1000,
                                    mode = TimelineHub.layerModes.getOrElse(l) { 0 },
                                    blend = TimelineHub.layerBlends.getOrElse(l) { 0 },
                                    thumbRev = thumbRev,
                                    structRev = structRev,
                                    frameThumb = frameThumb,
                                    onSelect = {
                                        TimelineHub.curLayer = l
                                        onLayerOp(2, l)
                                    },
                                    onToggleVis = { onLayerOp(4, l) },
                                    onToggleLock = { onLayerOp(5, l) },
                                    onSettings = {
                                        settingsLayerOp0 = layerMeta.getOrNull(l)?.second ?: 1000
                                        settingsLayer = l
                                    },
                                    onDown = { panActive = false },
                                    onLongStart = { p ->
                                        beginDrag(2, l, l, tlLayerWord(l + 1), "row:$l", p)
                                    },
                                    onDrag = { delta -> layerDragMove(delta) },
                                    onDragEnd = { if (dragKind == 2) endDrag() },
                                    onDragCancel = { if (dragKind == 2) cancelDrag() },
                                    onPanStart = { panBegin() },
                                    onPan = { dx, dy -> panMove(dx, dy) },
                                    onPanEnd = { panActive = false },
                                    modifier = Modifier.onGloballyPositioned {
                                        origins["row:$l"] = it.positionInRoot() - panelOrigin
                                    },
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.width(TL_GRID_GAP_DP.dp))

                // 帧头 + 格子 + 滚动条
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    // 帧头: 点选帧; 长按拖动 = 当前层单层重排/交换; 直接拖 = 滚窗口
                    Row(Modifier.height(TL_HEAD_DP.dp)) {
                        for (c in 0 until cols) {
                            val f = winF + c
                            if (f >= frameCount) {
                                Box(
                                    Modifier.width(cell).height(TL_HEAD_DP.dp).padding(1.dp)
                                        .background(Color(0xFF14181E), RoundedCornerShape(3.dp))
                                )
                            } else {
                                TlFrameHead(
                                    frame = f,
                                    width = cell,
                                    frameNow = ::frameNow,
                                    inLoop = f in loopA..loopB,
                                    onSelect = {
                                        TimelineHub.curFrame = f
                                        onFrameOp(3, f)
                                    },
                                    onDown = { panActive = false },
                                    onLongStart = { p ->
                                        val ln = layerNow().coerceIn(0, (layers - 1).coerceAtLeast(0))
                                        beginDrag(
                                            1, f, ln,
                                            i18n("当前层", "Current layer", "Lapisan saat ini", "Текущий слой") +
                                                " L${ln + 1} · " + tlFrameWord(f + 1),
                                            "head:$f", p
                                        )
                                    },
                                    onDrag = { delta -> frameDragMove(delta) },
                                    onDragEnd = { if (dragKind == 1) endDrag() },
                                    onDragCancel = { if (dragKind == 1) cancelDrag() },
                                    onPanStart = { panBegin() },
                                    onPan = { dx, dy -> panMove(dx, dy) },
                                    onPanEnd = { panActive = false },
                                    modifier = Modifier.onGloballyPositioned {
                                        origins["head:$f"] = it.positionInRoot() - panelOrigin
                                    },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(TL_HEAD_GAP_DP.dp))
                    // 格子 + 右侧竖向滚动条: 尺寸按 列×行 精确贴合, 不随网格容器拉伸留空隙
                    Row {
                        Box(
                            Modifier.width(cell * cols).height(cell * rowsWin)
                                .onGloballyPositioned { gridOrigin = it.positionInRoot() - panelOrigin }
                        ) {
                            for (r in 0 until rowsWin) {
                                val l = layers - 1 - (winL + r)
                                for (c in 0 until cols) {
                                    val f = winF + c
                                    if (f >= frameCount || l < 0) {
                                        Box(
                                            Modifier.offset(x = cell * c, y = cell * r)
                                                .size(cell).padding(1.dp)
                                                .background(Color(0xFF14181E), RoundedCornerShape(3.dp))
                                        )
                                    } else {
                                        TlCell(
                                            frame = f, layer = l,
                                            frameNow = ::frameNow, layerNow = ::layerNow,
                                            thumbRev = thumbRev, structRev = structRev,
                                            frameThumb = frameThumb,
                                            cellSize = cell,
                                            onSelect = {
                                                TimelineHub.curFrame = f
                                                TimelineHub.curLayer = l
                                                onFrameOp(3, f); onLayerOp(2, l)
                                            },
                                            onDown = { panActive = false },
                                            onLongStart = { p ->
                                                beginDrag(
                                                    1, f, l,
                                                    "L${l + 1} · " + tlFrameWord(f + 1),
                                                    "cell:$f:$l", p
                                                )
                                            },
                                            onDrag = { delta -> frameDragMove(delta) },
                                            onDragEnd = { if (dragKind == 1) endDrag() },
                                            onDragCancel = { if (dragKind == 1) cancelDrag() },
                                            onPanStart = { panBegin() },
                                            onPan = { dx, dy -> panMove(dx, dy) },
                                            onPanEnd = { panActive = false },
                                            modifier = Modifier.offset(x = cell * c, y = cell * r)
                                                .onGloballyPositioned {
                                                    origins["cell:$f:$l"] = it.positionInRoot() - panelOrigin
                                                },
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
                    // 水平滚动条: 与网格留 6dp 间距
                    if (frameCount > cols) {
                        Spacer(Modifier.height(TL_SCROLL_GAP_DP.dp))
                        TlScrollbar(
                            vertical = false,
                            thumbFraction = cols.toFloat() / frameCount,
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

        // 拖拽目标高亮 + 幽灵标签(只在子组件里读拖拽状态)
        TlDragOverlay(
            dragKind = { dragKind }, dragTo = { dragTo }, dragLayer = { dragLayer },
            dragLabel = { dragLabel }, ghostPos = ghostPos,
            winF = { winF }, winL = { winL },
            cols = cols, rowsWin = rowsWin, layers = layers, frameCount = frameCount,
            cell = cell, cellPx = cellPx,
            gridOrigin = { gridOrigin }, layerColOrigin = { layerColOrigin },
        )

        // 循环区间精确设置(大输入框 + 快捷按钮, 居中弹窗, 不被软键盘挡住)
        if (showLoopMenu) {
            TlLoopMenu(
                frameCount = frameCount, loopA = loopA, loopB = loopB,
                onChange = { a, b ->
                    loopA = a; loopB = b; onLoopRange(a, b)
                },
                onStartToCurrent = { loopStartToCurrent() },
                onEndToCurrent = { loopEndToCurrent() },
                onClose = { showLoopMenu = false }
            )
        }
        if (settingsLayer in 0 until layers) {
            val sl = settingsLayer
            val meta = layerMeta.getOrNull(sl)
            LayerSettingsOverlay(
                layer = sl,
                initialName = meta?.first?.ifBlank { tlLayerWord(sl + 1) } ?: tlLayerWord(sl + 1),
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
                tlFastRefresh()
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
            , "Все пиксели текущего слоя на каждом кадре будут удалены."),
            onDismiss = { confirmDelLayer = false },
            onConfirm = {
                confirmDelLayer = false
                if (layers > 1) {
                    onLayerOp(1, 0)
                    tlFastRefresh()
                }
            }
        )
    }
}

// ---------------------------------------------------------------------------
// 触屏统一手势: 轻点 / 长按拖拽 / 直接拖动平移
//  - 长按(380ms 不动) → onLongStart, 返回 true 才进入拖拽
//  - 超过 touchSlop 才动 → 平移(滚窗口), 不触发长按
//  - 没动就抬手 → 轻点
// 第一个 down 要求"未被消费": 行内的显隐/锁/设置按钮先吃掉点击, 不会连带选中图层。
// 回调用 rememberUpdatedState 包住, pointerInput(Unit) 不会因为重组失效。
// ---------------------------------------------------------------------------
@Composable
private fun Modifier.tlTouch(
    onDown: () -> Unit = {},
    onTap: () -> Unit = {},
    onLongStart: (Offset) -> Boolean = { false },
    onDrag: (Offset) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragCancel: () -> Unit = {},
    onPanStart: () -> Unit = {},
    onPan: (Float, Float) -> Unit = { _, _ -> },
    onPanEnd: () -> Unit = {},
): Modifier {
    val downCb = rememberUpdatedState(onDown)
    val tapCb = rememberUpdatedState(onTap)
    val longCb = rememberUpdatedState(onLongStart)
    val dragCb = rememberUpdatedState(onDrag)
    val endCb = rememberUpdatedState(onDragEnd)
    val cancelCb = rememberUpdatedState(onDragCancel)
    val panStartCb = rememberUpdatedState(onPanStart)
    val panCb = rememberUpdatedState(onPan)
    val panEndCb = rememberUpdatedState(onPanEnd)
    return this.pointerInput(Unit) {
        awaitEachGesture {
            val down0 = awaitFirstDown()
            downCb.value()
            val slop = viewConfiguration.touchSlop
            var acc = 0f
            // 0 = 长按超时, 1 = 抬手(轻点), 2 = 超过 slop(平移), 3 = 指针丢失(什么都不做)
            val mode = withTimeoutOrNull(380L) {
                var m = 0
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down0.id }
                    if (ch == null) { m = 3; break }
                    if (!ch.pressed) { m = 1; break }
                    acc += ch.positionChange().getDistance()
                    if (acc > slop) { m = 2; break }
                }
                m
            } ?: 0
            if (mode == 1) {
                tapCb.value()
                return@awaitEachGesture
            }
            if (mode == 3) return@awaitEachGesture
            var dragging = false
            if (mode == 0) {
                dragging = longCb.value(down0.position)
            } else {
                panStartCb.value()
            }
            var lost = false
            while (true) {
                val ev = awaitPointerEvent()
                val ch = ev.changes.firstOrNull { it.id == down0.id }
                if (ch == null) { lost = true; break }
                if (!ch.pressed) break
                val delta = ch.positionChange()
                if (dragging) {
                    ch.consume()
                    dragCb.value(delta)
                } else if (mode == 2) {
                    ch.consume()
                    panCb.value(delta.x, delta.y)
                }
            }
            if (dragging) {
                if (lost) cancelCb.value() else endCb.value()
            } else if (mode == 0) {
                cancelCb.value()
            } else {
                panEndCb.value()
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 窗口自动跟随: 当前帧/当前层离开窗口时最小平移。
// 放在子组件里读 tick 状态 → 播放时只重组这一小块, 不会拖着整面板一起重组。
// ---------------------------------------------------------------------------
@Composable
private fun TlWindowFollow(
    frameNow: () -> Int,
    layerNow: () -> Int,
    frameCount: Int,
    layers: Int,
    cols: Int,
    rowsWin: Int,
    maxWinF: Int,
    maxWinL: Int,
    winF: Int,
    winL: Int,
    hold: Boolean,
    onWin: (Int, Int) -> Unit,
) {
    val f = frameNow()
    val l = layerNow()
    LaunchedEffect(f, l, frameCount, layers, cols, rowsWin, hold) {
        if (hold) return@LaunchedEffect
        val nf = when {
            frameCount <= cols -> 0
            f < winF -> f.coerceIn(0, maxWinF)
            f >= winF + cols -> (f - cols + 1).coerceIn(0, maxWinF)
            else -> winF.coerceIn(0, maxWinF)
        }
        val actRow = layers - 1 - l
        val nl = when {
            layers <= rowsWin -> 0
            actRow < winL -> actRow.coerceIn(0, maxWinL)
            actRow >= winL + rowsWin -> (actRow - rowsWin + 1).coerceIn(0, maxWinL)
            else -> winL.coerceIn(0, maxWinL)
        }
        if (nf != winF || nl != winL) onWin(nf, nl)
    }
}

// ---------------------------------------------------------------------------
// 标题行状态: 帧 x/N · 层 y/M(在子组件里读 tick, 播放时只重组这一小块)
// ---------------------------------------------------------------------------
@Composable
private fun TlStatusChips(
    frameNow: () -> Int,
    layerNow: () -> Int,
    frameCount: Int,
    layers: Int,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val f = frameNow()
    val l = layerNow()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        TlMiniChip(
            i18n("帧 ${f + 1}/$frameCount", "Frame ${f + 1}/$frameCount",
                "Bingkai ${f + 1}/$frameCount", "Кадр ${f + 1}/$frameCount"),
            hi = false,
        )
        Spacer(Modifier.width(4.dp))
        TlMiniChip(
            i18n("层 ${l + 1}/$layers", "Layer ${l + 1}/$layers",
                "Lapisan ${l + 1}/$layers", "Слой ${l + 1}/$layers"),
            hi = true,
        )
        if (playing) {
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier.height(22.dp)
                    .background(Ep.Accent.copy(alpha = 0.18f), RoundedCornerShape(3.dp))
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) { Text(i18n("播放中"), color = Ep.Accent, fontSize = 10.sp, maxLines = 1) }
        }
    }
}

@Composable
private fun TlMiniChip(text: String, hi: Boolean) {
    Box(
        Modifier.height(22.dp)
            .background(if (hi) Ep.Panel2 else Color(0xFF11161C), RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (hi) Ep.Text else Ep.Sub, fontSize = 10.5.sp, maxLines = 1,
            softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------------------
// 速度行: 状态收在自己身上, 拖滑条不会重组整面板
// ---------------------------------------------------------------------------
@Composable
private fun TlSpeedRow(
    speed: Int,
    onSpeed: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragSpeed by remember { mutableFloatStateOf(speed.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    val cb = rememberUpdatedState(onSpeed)
    LaunchedEffect(speed) { if (!dragging) dragSpeed = speed.toFloat() }
    LaunchedEffect(dragging) {
        if (!dragging) return@LaunchedEffect
        while (true) {
            cb.value(dragSpeed.roundToInt())
            kotlinx.coroutines.delay(50)
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        TlIcon(TlIc.SPEED, Ep.Sub, size = 14.dp)
        Spacer(Modifier.width(4.dp))
        Text(i18n("速度"), color = Ep.Sub, fontSize = 10.sp, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        EpSlider(
            value = dragSpeed, valueRange = 1f..60f,
            onChange = { dragging = true; dragSpeed = it },
            onChangeFinished = {
                dragging = false
                cb.value(dragSpeed.roundToInt())
            },
            height = TL_SPEED_DP.dp,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "${dragSpeed.roundToInt()} fps", color = Ep.Text, fontSize = 10.sp,
            maxLines = 1, textAlign = TextAlign.End,
            modifier = Modifier.width(52.dp)
        )
    }
}

// ---------------------------------------------------------------------------
// 图层行: 缩略图 + 名称 + 设置 / 显隐 + 锁 + 状态
// ---------------------------------------------------------------------------
@Composable
private fun TlLayerRow(
    layer: Int,
    layerNow: () -> Int,
    frameNow: () -> Int,
    cell: Dp,
    vis: Boolean,
    lck: Boolean,
    name: String,
    opacity: Int,
    mode: Int,
    blend: Int,
    thumbRev: Int,
    structRev: Int,
    frameThumb: (Int, Int) -> IntArray,
    onSelect: () -> Unit,
    onToggleVis: () -> Unit,
    onToggleLock: () -> Unit,
    onSettings: () -> Unit,
    onDown: () -> Unit,
    onLongStart: (Offset) -> Boolean,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onPanStart: () -> Unit,
    onPan: (Float, Float) -> Unit,
    onPanEnd: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val on = layer == layerNow()
    val f = frameNow()
    val rowH = ((cell - 2.dp) / 2).coerceAtLeast(16.dp)
    val btnS = rowH.coerceAtMost(22.dp)
    // 状态字: 字号随行高自适应(默认 9sp), 最多两行 → 常见组合(带混合模式的长文案)也不出省略号
    val stFont = if (rowH >= 18.dp) 9.sp else 8.sp
    val stLine = if (rowH >= 18.dp) 10.sp else 8.5.sp
    val fg = if (on) Color.Black else Ep.Text
    val fgDim = if (on) Color.Black.copy(alpha = 0.55f) else Ep.Sub
    val status = buildAnnotatedString {
        withStyle(SpanStyle(color = if (on) Color.Black.copy(alpha = 0.75f) else Ep.Sub)) {
            append("${opacity / 10}% · ${tlLayerModeName(mode)}")
            if (blend != 0) append(" · ${tlBlendName(blend)}")
            append(" · ")
        }
        withStyle(
            SpanStyle(
                color = if (on) Color.Black else Ep.Sub,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal
            )
        ) { append("L${layer + 1}") }
    }
    Column(
        modifier.fillMaxWidth().height(cell).padding(vertical = 1.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .clip(RoundedCornerShape(3.dp))
            .border(if (on) 1.dp else 0.dp, if (on) Ep.HighlightSel else Color.Transparent,
                RoundedCornerShape(3.dp))
            .tlTouch(
                onDown = onDown,
                onTap = { UiFeedback.button(); onSelect() },
                onLongStart = onLongStart,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
                onDragCancel = onDragCancel,
                onPanStart = onPanStart,
                onPan = onPan,
                onPanEnd = onPanEnd,
            ),
        verticalArrangement = Arrangement.Center,
    ) {
        // 第一行: 缩略图 + 名称(留足宽度) + 显隐 + 锁
        Row(
            Modifier.fillMaxWidth().height(rowH),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TlCellThumb(
                f, layer, if (on) thumbRev else structRev, frameThumb,
                Modifier.size(rowH.coerceAtMost(20.dp)).padding(start = 2.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                name, color = fg, fontSize = 11.sp, maxLines = 1, softWrap = false,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            TlToolButton(
                if (vis) TlIc.EYE_ON else TlIc.EYE_OFF,
                onClick = onToggleVis,
                size = btnS, iconSize = 14.dp,
                tint = fgDim, onTint = fg, active = vis,
            )
            Spacer(Modifier.width(2.dp))
            TlToolButton(
                if (lck) TlIc.LOCK else TlIc.UNLOCK,
                onClick = onToggleLock,
                size = btnS, iconSize = 14.dp,
                tint = fgDim,
                onTint = if (on) Color.Black else Ep.DangerSoft,
                active = lck,
            )
            Spacer(Modifier.width(3.dp))
        }
        // 第二行: 图层设置 + 状态文字(独占整行宽度, 最多两行, 常见组合不出省略号)
        Row(
            Modifier.fillMaxWidth().heightIn(min = rowH),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TlToolButton(
                TlIc.SETTINGS, onClick = onSettings,
                size = btnS, iconSize = 14.dp, tint = fgDim, onTint = fg,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                status, fontSize = stFont, lineHeight = stLine,
                maxLines = 2, softWrap = true,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 3.dp)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 帧头: 帧号 + 循环区间标记 + 播放头; 点选 / 长按拖(当前层) / 拖动滚窗口
// ---------------------------------------------------------------------------
@Composable
private fun TlFrameHead(
    frame: Int,
    width: Dp,
    frameNow: () -> Int,
    inLoop: Boolean,
    onSelect: () -> Unit,
    onDown: () -> Unit,
    onLongStart: (Offset) -> Boolean,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onPanStart: () -> Unit,
    onPan: (Float, Float) -> Unit,
    onPanEnd: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val on = frame == frameNow()
    Box(
        modifier.width(width).height(TL_HEAD_DP.dp).padding(1.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (inLoop) Ep.Accent.copy(alpha = 0.55f) else Ep.Line,
                RoundedCornerShape(3.dp))
            .tlTouch(
                onDown = onDown,
                onTap = { UiFeedback.button(); onSelect() },
                onLongStart = onLongStart,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
                onDragCancel = onDragCancel,
                onPanStart = onPanStart,
                onPan = onPan,
                onPanEnd = onPanEnd,
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "${frame + 1}",
            color = if (on) Color.Black else Ep.Text,
            fontSize = 10.sp,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
        // 循环区间内: 顶部细条; 当前帧: 底部播放头色条
        if (inLoop) {
            Box(
                Modifier.align(Alignment.TopCenter)
                    .fillMaxWidth().height(2.dp)
                    .background(Ep.Accent.copy(alpha = 0.75f), RoundedCornerShape(1.dp))
            )
        }
        if (on) {
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth().height(3.dp)
                    .background(Ep.Accent, RoundedCornerShape(1.dp))
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 矩阵格子: 缩略图 + 选中/当前帧/当前层描边; 点选 / 长按拖(单层帧) / 拖动滚窗口
// ---------------------------------------------------------------------------
@Composable
private fun TlCell(
    frame: Int,
    layer: Int,
    frameNow: () -> Int,
    layerNow: () -> Int,
    thumbRev: Int,
    structRev: Int,
    frameThumb: (Int, Int) -> IntArray,
    onSelect: () -> Unit,
    onDown: () -> Unit,
    onLongStart: (Offset) -> Boolean,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onPanStart: () -> Unit,
    onPan: (Float, Float) -> Unit,
    onPanEnd: () -> Unit = {},
    cellSize: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val sel = frame == frameNow() && layer == layerNow()
    val fCur = frame == frameNow()
    val lCur = layer == layerNow()
    Box(
        modifier.size(cellSize).padding(1.dp)
            .background(if (sel) Ep.HighlightSel else Color(0xFF1A1F27), RoundedCornerShape(3.dp))
            .border(
                when {
                    sel -> 2.dp
                    fCur || lCur -> 1.5.dp
                    else -> 1.dp
                },
                when {
                    sel -> Ep.Accent                               // 当前帧×当前层: 最醒目
                    fCur -> Ep.Accent.copy(alpha = 0.55f)          // 当前帧整列
                    lCur -> Ep.HighlightSel.copy(alpha = 0.6f)    // 当前层整行
                    else -> Color(0xFF2A323D)
                },
                RoundedCornerShape(3.dp)
            )
            .tlTouch(
                onDown = onDown,
                onTap = { UiFeedback.button(); onSelect() },
                onLongStart = onLongStart,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
                onDragCancel = onDragCancel,
                onPanStart = onPanStart,
                onPan = onPan,
                onPanEnd = onPanEnd,
            ),
        contentAlignment = Alignment.Center
    ) {
        // 选中格: 缩略图容器本身用选中底色, 透明像素处直接露出选中色
        // 只有"当前帧×当前层"跟画布笔触走 thumbRev, 其余格子只在结构变化时重读
        TlCellThumb(
            frame, layer, if (sel) thumbRev else structRev, frameThumb,
            Modifier.fillMaxSize().padding(1.dp),
            bg = if (sel) Ep.HighlightSel else Color(0xFF171B21),
        )
    }
}

// 缩略图: 记住上一张图, 新图就绪才替换 —— rev 变化(删层/重排/交换)不再闪白。
// 注意: 这里刻意不用 key(frame, layer): 那样每逢格子身份变化就把记住的图清空,
// 恰好把"删层闪白"重新引回来; 槽位稳定 + 保留旧图 = 不闪白、不错位。
@Composable
private fun TlCellThumb(
    frame: Int, layer: Int, rev: Int,
    frameThumb: (Int, Int) -> IntArray,
    modifier: Modifier = Modifier,
    // 缩略图容器底色: 选中格传选中色, 让"当前帧×当前层"在透明像素处也一眼可辨
    bg: Color = Color(0xFF171B21),
) {
    val thumb = rememberUpdatedState(frameThumb)
    var bmp by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(frame, layer, rev) {
        val nb = try {
            val px = thumb.value(frame, layer)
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
        if (nb != null) bmp = nb
    }
    Box(modifier.background(bg, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) {
        bmp?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(1.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// 拖拽反馈: 目标格/目标行高亮 + 幽灵标签(只在自身重组)
// ---------------------------------------------------------------------------
@Composable
private fun TlDragOverlay(
    dragKind: () -> Int,
    dragTo: () -> Int,
    dragLayer: () -> Int,
    dragLabel: () -> String,
    ghostPos: State<Offset>,
    winF: () -> Int,
    winL: () -> Int,
    cols: Int,
    rowsWin: Int,
    layers: Int,
    frameCount: Int,
    cell: Dp,
    cellPx: Float,
    gridOrigin: () -> Offset,
    layerColOrigin: () -> Offset,
) {
    val kind = dragKind()
    if (kind == 1) {
        val col = dragTo() - winF()
        val row = (layers - 1 - dragLayer()) - winL()
        if (col in 0 until cols && row in 0 until rowsWin) {
            val o = gridOrigin()
            Box(
                Modifier.offset {
                    IntOffset(
                        (o.x + col * cellPx).roundToInt(),
                        (o.y + row * cellPx).roundToInt()
                    )
                }.size(cell).padding(1.dp)
                    .background(Ep.Accent.copy(alpha = 0.30f), RoundedCornerShape(3.dp))
                    .border(2.dp, Ep.Accent, RoundedCornerShape(3.dp))
            )
        }
    } else if (kind == 2) {
        val row = (layers - 1 - dragTo()) - winL()
        if (row in 0 until rowsWin) {
            val o = layerColOrigin()
            Box(
                Modifier.offset {
                    IntOffset(
                        o.x.roundToInt(),
                        (o.y + row * cellPx).roundToInt()
                    )
                }.width(TL_LAYER_W.dp).height(cell).padding(vertical = 1.dp)
                    .background(Ep.Accent.copy(alpha = 0.28f), RoundedCornerShape(3.dp))
                    .border(2.dp, Ep.Accent, RoundedCornerShape(3.dp))
            )
        }
    }
    if (kind != 0) {
        TlDragGhost(ghostPos, dragLabel())
    }
}

@Composable
private fun TlDragGhost(pos: State<Offset>, label: String) {
    Box(
        Modifier.offset {
            IntOffset(
                (pos.value.x - 48.dp.toPx()).roundToInt(),
                (pos.value.y - 42.dp.toPx()).roundToInt()
            )
        }.height(28.dp).widthIn(min = 84.dp)
            .background(Color(0xFF152437), RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Accent, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 11.sp, maxLines = 1, softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp))
    }
}

// ---------------------------------------------------------------------------
// 循环条: 两端手柄 + 中间整段拖动(手柄加大, 好抓)
// ---------------------------------------------------------------------------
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
                val edge = 24.dp.toPx()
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
        val bandTop = h * 0.34f
        val bandH = h * 0.32f
        drawRoundRect(Color(0xFF2A323D), Offset(0f, bandTop), Size(w, bandH),
            androidx.compose.ui.geometry.CornerRadius(bandH / 2f))
        val x0 = loopA.toFloat() / frameCount.coerceAtLeast(1) * w
        val x1 = (loopB + 1).toFloat() / frameCount.coerceAtLeast(1) * w
        drawRoundRect(Ep.Accent.copy(alpha = 0.55f),
            Offset(x0, bandTop), Size((x1 - x0).coerceAtLeast(3f), bandH),
            androidx.compose.ui.geometry.CornerRadius(bandH / 2f))
        // 两端手柄: 加粗到 6dp, 高度几乎占满, 一眼能看出"这里能拖"
        drawRoundRect(Ep.Accent, Offset(x0 - 3.dp.toPx(), h * 0.10f),
            Size(6.dp.toPx(), h * 0.80f),
            androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
        drawRoundRect(Ep.Accent, Offset(x1 - 3.dp.toPx(), h * 0.10f),
            Size(6.dp.toPx(), h * 0.80f),
            androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
    }
}

// ---------------------------------------------------------------------------
// 滚动条: 加粗到 14dp, 整条可点可拖
// ---------------------------------------------------------------------------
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
        modifier.background(Color(0xFF20262E), RoundedCornerShape(5.dp))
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
        val thumbPx = (trackPx * thumbFraction.coerceIn(0.05f, 1f)).coerceAtLeast(20f)
        val startPx = startFraction.coerceIn(0f, 1f) * (trackPx - thumbPx).coerceAtLeast(0f)
        if (vertical) {
            Box(
                Modifier.width(maxWidth)
                    .height(with(LocalDensity.current) { thumbPx.toDp() })
                    .offset { IntOffset(0, startPx.roundToInt()) }
                    .background(Ep.Accent.copy(alpha = 0.75f), RoundedCornerShape(5.dp))
            )
        } else {
            Box(
                Modifier.height(maxHeight)
                    .width(with(LocalDensity.current) { thumbPx.toDp() })
                    .offset { IntOffset(startPx.roundToInt(), 0) }
                    .background(Ep.Accent.copy(alpha = 0.75f), RoundedCornerShape(5.dp))
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 循环区间精确面板: 大输入框 + ± + 快捷按钮(居中弹窗, 不被软键盘挡)
// ---------------------------------------------------------------------------
@Composable
private fun TlLoopMenu(
    frameCount: Int, loopA: Int, loopB: Int,
    onChange: (Int, Int) -> Unit,
    onStartToCurrent: () -> Unit,
    onEndToCurrent: () -> Unit,
    onClose: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
        .clickable(interactionSource = null, indication = null) { onClose() },
        contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(300.dp).epMenuBackground(RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .clickable(interactionSource = null, indication = null) {}
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("循环区间"), color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(30.dp)
                        .background(Ep.Danger.copy(alpha = 0.14f), RoundedCornerShape(3.dp))
                        .border(1.dp, Ep.Danger.copy(alpha = 0.5f), RoundedCornerShape(3.dp))
                        .epClickable(interactionSource = null, indication = null) { onClose() },
                    contentAlignment = Alignment.Center
                ) { TlIcon(TlIc.CLOSE, Ep.DangerSoft, size = 16.dp) }
            }
            Spacer(Modifier.height(10.dp))
            val hi1 = frameCount.coerceAtLeast(1)
            // 起点
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("起点"), color = Ep.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TlSmall("−") {
                    onChange((loopA - 1).coerceIn(0, loopB), loopB)
                }
                Spacer(Modifier.width(6.dp))
                TlNumField(
                    value = loopA + 1, min = 1, max = hi1,
                    onCommit = { v -> onChange((v - 1).coerceIn(0, loopB), loopB) },
                    width = 58.dp, height = 36.dp, fontSize = 14.sp,
                )
                Spacer(Modifier.width(6.dp))
                TlSmall("+") {
                    onChange((loopA + 1).coerceIn(0, loopB), loopB)
                }
            }
            Spacer(Modifier.height(6.dp))
            // 终点
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("终点"), color = Ep.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TlSmall("−") {
                    onChange(loopA, (loopB - 1).coerceIn(loopA, frameCount - 1))
                }
                Spacer(Modifier.width(6.dp))
                TlNumField(
                    value = loopB + 1, min = 1, max = hi1,
                    onCommit = { v -> onChange(loopA, (v - 1).coerceIn(loopA, frameCount - 1)) },
                    width = 58.dp, height = 36.dp, fontSize = 14.sp,
                )
                Spacer(Modifier.width(6.dp))
                TlSmall("+") {
                    onChange(loopA, (loopB + 1).coerceIn(loopA, frameCount - 1))
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TlChip(
                    label = i18n("起点=当前帧", "Start = current", "Awal = saat ini", "Начало = текущий"),
                    icon = TlIc.LOOP_IN, onClick = onStartToCurrent,
                    height = 38.dp, minWidth = 0.dp, fontSize = 10.5.sp,
                    modifier = Modifier.weight(1f),
                )
                TlChip(
                    label = i18n("终点=当前帧", "End = current", "Akhir = saat ini", "Конец = текущий"),
                    icon = TlIc.LOOP_OUT, onClick = onEndToCurrent,
                    height = 38.dp, minWidth = 0.dp, fontSize = 10.5.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            TlChip(
                label = i18n("重置为全部帧", "Reset to all frames", "Setel ke semua bingkai", "Сбросить на все кадры"),
                icon = TlIc.LOOP_ALL,
                onClick = { onChange(0, frameCount - 1) },
                height = 38.dp, minWidth = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Text(i18n("导出与播放只针对这个区间"), color = Ep.Sub, fontSize = 10.sp)
        }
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
        Modifier.size(30.dp).background(Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (enabled) Ep.Text else Ep.Sub, fontSize = 14.sp) }
}
