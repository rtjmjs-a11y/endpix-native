package com.endpix.nativeapp.ui

import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * 地块集总览(真正全屏): 总览态/放大态两层交互.
 *
 * - 总览态: 按 MapHub.tilesetBlocks 把每张源地块集整块 fit 显示, 点块进入放大态(不直接选地块);
 *   顶部为标题/图集信息/✕, 底部一排悬浮胶囊按钮, 窄屏时整行横向滚动.
 * - 放大态: 只显示该块并尽量铺满中间区域, 顶部改为 返回/块名/提示 + ✕, 底部按钮隐藏;
 *   点地块选中后自动回总览, 点块外边缘/返回键回总览, 只有 ✕ 或总览态返回键关闭整个总览.
 * - 外层只有 0.68 黑遮罩, 地块直接画在遮罩上; 除块自身蓝框/格线外无任何总览边框或底板.
 * - 多块用**可滚动大块网格**: 每行块数由顶部滑动条控制(2..10, 且不超过地块集数量/2; 数量≤5 时固定 2 不显示滑动条),
 *   每块按原始宽高比(高宽比 0.5..3 夹取)放大显示; 地块集名称放在块边界**上方**(单行省略), 不再压在地块画面上.
 * - 每块只裁源矩形(block.x/y/w/h), 不拆 tile、不做单片预览.
 * - 块外框用 Ep.Accent 1.5dp; 块内按 tileW/H/margin/spacing 画地块格线(含最后行/列).
 * - 点击按 local col/row 换算全局 id = (atlasRow + localRow)*atlasCols + localCol + 1.
 */
/** 地块集总览的持久选择状态(关闭/重开、切换地块集/组装块时保留上次选择). */
object TilesetOverviewHub {
    var boardMode by mutableStateOf(false)              // 上次显示: false=地块集 true=组装块
    var unitPanelMode by mutableStateOf(false)          // 二级切换: true=加载单位面板 false=地面面板
    var mergeMode by mutableStateOf(false)              // 合并集视图
    var innerOnlyView by mutableStateOf(false)          // 平铺编辑·内四显示切换: false=八格内四(外八+内四) true=四格内四(仅四角)
    var sourceFocus by mutableStateOf<MapTilesetBlock?>(null)  // 上次放大的源地块集块
    var asmFocusId by mutableStateOf<Int?>(null)        // 上次放大的组装地块集 id
    var sourceScroll by mutableIntStateOf(0)            // 源视图滚动位置(px)
    var asmScroll by mutableIntStateOf(0)               // 组装块视图滚动位置(px)
    // 合并集 / 组装块视图的缩放与位置(关闭重开、切视图后保留; 进程内)
    var mergeZoom by mutableFloatStateOf(1f)
    var mergePanX by mutableFloatStateOf(0f)
    var mergePanY by mutableFloatStateOf(0f)
    val asmViewById = HashMap<Int, FloatArray>()        // 组装块 id -> [zoom, panX, panY]
}

@Composable
fun TilesetOverviewDialog() {
    if (!MapHub.showTilesetOverview) return

    // 每行显示几块地块集: 滑动条范围 2..地块集数量/2(数量≤5、除不尽时上下限都为 2 则不显示滑动条);
    // 全局记忆, 默认每行 2 块
    val ctx = LocalContext.current
    val sp = remember(ctx) { ctx.getSharedPreferences("endpix", android.content.Context.MODE_PRIVATE) }
    var tsPerRow by remember { mutableIntStateOf(sp.getInt("mapTsPerRow", 2).coerceAtLeast(2)) }
    val setPerRow: (Int) -> Unit = { v ->
        if (v != tsPerRow) {
            tsPerRow = v
            sp.edit().putInt("mapTsPerRow", v).apply()
        }
    }
    // 当前放大的块(null=总览态); 与 TilesetOverviewHub 同步, 关闭/重开/切视图都保留上次选择
    var focused by remember { mutableStateOf(TilesetOverviewHub.sourceFocus) }
    // 地块集 / 组装块 / 合并集 视图(保留上次选择)
    var boardMode by remember { mutableStateOf(TilesetOverviewHub.boardMode) }
    var mergeMode by remember { mutableStateOf(TilesetOverviewHub.mergeMode) }
    if (boardMode && mergeMode) mergeMode = false
    // 二级切换面板: false=地面面板(地块集/组装块/合并集) true=加载单位面板(Units 层 Base64 单位地块)
    var unitPanelMode by remember { mutableStateOf(TilesetOverviewHub.unitPanelMode) }
    LaunchedEffect(unitPanelMode) { TilesetOverviewHub.unitPanelMode = unitPanelMode }
    var mergeTool by remember { mutableIntStateOf(0) }        // 合并集模式: 0=选取地块; 1=外八 2=内四 3=中心(平铺编辑); 4=地块属性
    var lastEditTool by remember { mutableIntStateOf(1) }     // 平铺编辑模式上次使用的工具(1=外八 2=内四 3=中心)
    var innerOnlyView by remember { mutableStateOf(TilesetOverviewHub.innerOnlyView) } // 内四: 八格内四/四格内四切换
    LaunchedEffect(innerOnlyView) { TilesetOverviewHub.innerOnlyView = innerOnlyView }
    var mergeTilingPanel by remember { mutableStateOf(false) } // 合并集页平铺对象面板(含中心地块列表)
    var mergePropPanel by remember { mutableStateOf(false) }   // 合并集页地块属性列表面板
    var propSelectedId by remember { mutableStateOf<String?>("props") }
    var propAdjustMode by remember { mutableStateOf(false) }
    var propRev by remember { mutableIntStateOf(0) }
    var propEditTileId by remember { mutableIntStateOf(0) } // >0=正在查看/编辑该单个地块属性
    var blockDeleteMode by remember { mutableStateOf(false) } // 删除地块: 点总览块删除该地块集
    var deleteConfirmBlock by remember { mutableStateOf<MapTilesetBlock?>(null) }
    var centerSelected by remember { mutableStateOf<Set<Int>>(emptySet()) } // 中心工具多选的地块 tileId
    var centerLastPick by remember { mutableIntStateOf(0) } // 中心工具最近点选的地块(自动同类参考)
    var editingCenterId by remember { mutableIntStateOf(0) } // >0=正在重新选择该中心类型的地块
    // 组装块聚焦页: 搬用合并集底部工具(除地块属性). 0=选取地块; 1=外八 2=内四 3=中心(平铺编辑)
    var asmTool by remember { mutableIntStateOf(0) }
    var asmLastEditTool by remember { mutableIntStateOf(1) }
    var asmInnerOnlyView by remember { mutableStateOf(false) }
    var asmTilingPanel by remember { mutableStateOf(false) }
    var asmCenterSelected by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var asmCenterLastPick by remember { mutableIntStateOf(0) }
    var asmEditingCenterId by remember { mutableIntStateOf(0) }
    var boardSel by remember { mutableIntStateOf(-1) }
    var boardPicking by remember { mutableStateOf(false) }
    // 组装块·创建集视图: 读取全部创建集的网格快照 Map<tsId,[w,h,count,idx,id,...]>
    // 组装块不需要草稿, 默认自动存在一个单层创建集
    val assembledList = MapHub.extraTilesets.toList()
    val boardList = assembledList
    // 只有一个组装块时直接进入与合并集同款的全幅显示, 不再经过缩略块列表
    val autoFocusId = if (boardMode && boardList.size == 1) boardList[0].id else null
    var asmGrids by remember { mutableStateOf<Map<Int, IntArray>>(emptyMap()) }
    var asmLoading by remember { mutableStateOf(false) }
    var asmFocusId by remember { mutableStateOf(TilesetOverviewHub.asmFocusId) }
    // 两个视图各自保持滚动位置/放大块状态, 切换/重开都保持当前显示
    val sourceScrollState = rememberScrollState(initial = TilesetOverviewHub.sourceScroll)
    val asmScrollState = rememberScrollState(initial = TilesetOverviewHub.asmScroll)
    LaunchedEffect(focused) { TilesetOverviewHub.sourceFocus = focused }
    LaunchedEffect(boardMode) { TilesetOverviewHub.boardMode = boardMode }
    LaunchedEffect(mergeMode) { TilesetOverviewHub.mergeMode = mergeMode }
    LaunchedEffect(asmFocusId) { TilesetOverviewHub.asmFocusId = asmFocusId }
    LaunchedEffect(sourceScrollState.value) { TilesetOverviewHub.sourceScroll = sourceScrollState.value }
    LaunchedEffect(asmScrollState.value) { TilesetOverviewHub.asmScroll = asmScrollState.value }
    LaunchedEffect(assembledList.map { it.id }) {
        val id = asmFocusId
        if (id != null && id != 0 && assembledList.none { it.id == id }) asmFocusId = null
    }
    LaunchedEffect(boardMode, assembledList.size, MapHub.enabledExtraTilesetId, MapHub.draftKind) {
        if (boardMode) {
            asmLoading = true
            val list = MapHub.extraTilesets.toList()
            val mapId = MapHub.activeId
            val activeTs = MapHub.enabledExtraTilesetId
            val dk = MapHub.draftKind
            asmGrids = try {
                withContext(Dispatchers.IO) {
                    MapInput.assembledGrids?.invoke(list, mapId, activeTs, dk)
                } ?: emptyMap()
            } catch (_: Throwable) { emptyMap() }
            asmLoading = false
        }
    }
    var boardSwapMode by remember { mutableStateOf(false) }
    var boardSwapFirst by remember { mutableIntStateOf(-1) }
    // 打开/关闭进度: 系统 animator_duration_scale=0 时 Compose 动画会瞬间跳到终点,
    // 这里改用 withFrameNanos 逐帧插值, 不依赖系统动画缩放
    var openProgress by remember { mutableFloatStateOf(0f) }
    var closeProgress by remember { mutableFloatStateOf(0f) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        animateProgress(0f, 1f, 180, { p -> FastOutSlowInEasing.transform(p) }) { openProgress = it }
    }
    val scope = rememberCoroutineScope()
    // 放大态淡入进度(0=总览网格, 1=放大块). 总览网格改为可滚动大块列表后,
    // 不再围绕点击格做场景缩放(滚动坐标会让缩放原点错位), 改为干净的淡入淡出.
    var focusP by remember {
        mutableFloatStateOf(if (TilesetOverviewHub.sourceFocus != null) 1f else 0f)
    }
    var focusing by remember { mutableStateOf(false) }
    var focusJob by remember { mutableStateOf<Job?>(null) }
    val enterFocus: (MapTilesetBlock) -> Unit = { block ->
        focusJob?.cancel()
        focused = block
        focusing = true
        focusJob = scope.launch {
            animateProgress(0f, 1f, 140, { p -> FastOutSlowInEasing.transform(p) }) { focusP = it }
            focusing = false
        }
    }
    // 回总览: 淡出后清 focused
    val exitFocus: () -> Unit = {
        if (focused != null) {
            focusJob?.cancel()
            focusing = false
            focusJob = scope.launch {
                animateProgress(1f, 0f, 120, { p -> FastOutSlowInEasing.transform(p) }) { focusP = it }
                focused = null
            }
        }
    }
    // 选中地块后立即回总览(不做淡出动画), 方便连续选片
    val returnNow: () -> Unit = {
        focusJob?.cancel()
        focusJob = null
        focusP = 0f
        focusing = false
        focused = null
    }
    // 打开 0→1 与关闭 0→1 叠加: 遮罩 0→0.68→0, 内容 alpha 1→0, 关闭时 scale 轻缩到 0.98
    val appear = openProgress * (1f - closeProgress)
    val contentScale = 0.96f + 0.04f * openProgress - 0.02f * closeProgress
    // 关闭总览: 先逐帧播放 140ms 淡出再真正关闭; closing 防重复触发(✕/返回键/点遮罩共用)
    val requestClose: () -> Unit = {
        if (!closing) {
            closing = true
            MapHub.terrainPickSlot = -1
            scope.launch {
                animateProgress(0f, 1f, 140, { p -> FastOutSlowInEasing.transform(p) }) { closeProgress = it }
                MapHub.showTilesetOverview = false
            }
        }
    }
    // 不用 Dialog 窗口: 直接在 MainScreen 顶层铺满, 避免 Dialog 被系统栏顶出屏幕导致底部按钮被裁
    // 返回键: 放大态先缩回总览, 总览态才播放淡出并关闭整个总览
    BackHandler {
        when {
            mergeMode -> mergeMode = false
            boardMode && asmFocusId != null -> asmFocusId = null
            boardMode -> boardMode = false
            focused != null -> exitFocus()
            else -> requestClose()
        }
    }

    val bmp = MapHub.tileset
    val img = remember(bmp) { bmp?.asImageBitmap() }
    // 仅平铺对象的中间地块: 格中心标白色 AUTO(外八/内四不标)
    val autoIds = MapHub.allTilingCenterIds()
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
    // 导入/换图导致块变化: 只有上次放大的块已不存在才回总览, 否则保留当前选择
    LaunchedEffect(blocks) {
        val cur = focused
        if (cur != null && blocks.none { it == cur }) {
            focusJob?.cancel()
            focusJob = null
            focused = null
            focusP = 0f
            focusing = false
        }
    }
    val focus = focused
    // 合并集布局: 仅合并集视图需要时计算(所有源地块集块按面积拼成近 1:1 大板块)
    val mergeLayout = remember(blocks, tileW, tileH, mergeMode) {
        if (mergeMode) packTilesetBlocks(blocks) else null
    }
    // 当前合并集包含的全部地块 tileId 集合(所有源地块集块)
    val mergedTileIds: Set<Int> = remember(blocks) {
        if (blocks.isEmpty()) emptySet()
        else {
            val out = HashSet<Int>()
            for (b in blocks) out.addAll(MapHub.tilingBlockIds(b))
            out
        }
    }
    // 合并集「地块属性」模式: 原版 TSX 属性(只读) + 用户自定义属性(可编辑), 仅统计合并集内全部地块
    val allTsTileProps = MapHub.tsTileProps
    val allCustomTileProps = MapHub.tsCustomTileProps
    // 合并集内拥有属性(原版+自定义)的地块
    val mergedProps: Map<Int, List<TsTileProp>> = remember(allTsTileProps, allCustomTileProps, mergedTileIds) {
        val out = LinkedHashMap<Int, List<TsTileProp>>()
        for (id in mergedTileIds) {
            val list = TileTsProps.combined(allTsTileProps[id], allCustomTileProps[id])
            if (list.isNotEmpty()) out[id] = list
        }
        out
    }
    // 属性列表: 全部属性地块 / 每个属性(名+值) / 全部地块 / 无属性
    val propItems: List<TilePropListItem> = remember(mergedTileIds, mergedProps, propRev) {
        buildTilePropItems(mergedTileIds, mergedProps)
    }
    LaunchedEffect(propItems) {
        if (propSelectedId != null && propItems.none { it.id == propSelectedId }) {
            propSelectedId = "props"
        }
    }
    // 只有选中单个具体属性时才允许调整地块属性; 全部属性地块/全部地块/无属性时强制回到检查模式
    LaunchedEffect(propSelectedId, mergeTool) {
        if (mergeTool != 4 || propSelectedId?.startsWith("prop:") != true) propAdjustMode = false
    }
    // 当前选中的具体属性对(名+值), 用于合并集格内标签; 非属性项时为 null
    val propSelectedPair: TsTileProp? = remember(propSelectedId) {
        val sel = propSelectedId ?: return@remember null
        if (!sel.startsWith("prop:")) return@remember null
        val raw = sel.removePrefix("prop:")
        val sep = raw.indexOf('\u0000')
        if (sep < 0) null else TsTileProp(raw.substring(0, sep), raw.substring(sep + 1))
    }
    // 当前选中属性对应的地块 id 集合:
    //   props=全部属性地块; all=合并集全部地块; none=无属性地块; prop:名称\0值=携带该 TSX 属性的地块
    val propMatchedIds: Set<Int> = remember(mergedTileIds, mergedProps, propSelectedId) {
        val sel = propSelectedId
        when {
            sel == null || sel == "props" -> mergedProps.keys
            sel == "all" -> mergedTileIds
            sel == "none" -> mergedTileIds - mergedProps.keys
            sel.startsWith("prop:") -> {
                val raw = sel.removePrefix("prop:")
                val sep = raw.indexOf('\u0000')
                val pn = if (sep >= 0) raw.substring(0, sep) else raw
                val pv = if (sep >= 0) raw.substring(sep + 1) else ""
                mergedProps.filterValues { list ->
                    list.any { it.name == pn && it.value == pv }
                }.keys
            }
            else -> mergedProps.keys
        }
    }
    // 每行块数上限 = min(10, 当前地块集数量 / 2)(数量 ≤ 5 时上限就是 2, 不显示滑动条)
    val maxPerRow = minOf(10, maxOf(2, blocks.size / 2))
    val perRow = tsPerRow.coerceIn(2, maxPerRow)

    Box(Modifier.fillMaxSize()) {
        // 遮罩层: 只负责背景与点空白关闭; 透明度随打开/关闭动画同步 0→0.68→0
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.68f * appear))
                // 放大态点遮罩缩回总览, 总览态点遮罩播放淡出后关闭
                .epClickable(interactionSource = null, indication = null) {
                    if (focused != null) exitFocus() else requestClose()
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
            // 标题条: 60dp 深色条, 无边框; 总览态显示标题/图集信息, 放大态显示返回/块名/提示
            // 两行布局: 第一行 32dp 只放左右控件(中间留空给前摄充电环), 第二行 26dp 放二级切换 + 提示文字
            Column(
                Modifier.fillMaxWidth().height(60.dp)
                    // 半透明标题条: 从屏幕顶端开始盖住性能栏文字, 不画边框
                    .background(Color.Black.copy(alpha = 0.95f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp)
                    // 标题行吃点击, 避免点标题旁空白误关总览
                    .clickable(interactionSource = null, indication = null) { }
            ) {
                Row(
                    Modifier.fillMaxWidth().height(32.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (unitPanelMode) {
                        // 加载单位面板: 标题固定, 关闭 ✕ 照旧
                        Text(
                            i18n("加载单位面板", "Load units panel", "Panel muat unit", "Панель загрузки юнитов"),
                            color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.weight(1f))
                    } else if (boardMode) {
                        // 30dp 半透明方钮: 回总览
                        Box(
                            Modifier.size(30.dp)
                                .epButtonSurface(Ep.Panel.copy(alpha = 0.55f), RoundedCornerShape(4.dp), 4.dp)
                                .border(1.dp, Ep.Line.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                                .epClickable(interactionSource = null, indication = null) {
                                    if (asmFocusId != null) {
                                        asmFocusId = null
                                    } else {
                                        boardMode = false; boardSel = -1
                                        boardSwapMode = false; boardSwapFirst = -1
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) { EpIcon(95, Ep.Sub, size = 15.dp) }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            i18n("组装块 · 地块集"),
                            color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.weight(1f))
                    } else if (mergeMode) {
                        // 30dp 半透明方钮: 回地块集
                        Box(
                            Modifier.size(30.dp)
                                .epButtonSurface(Ep.Panel.copy(alpha = 0.55f), RoundedCornerShape(4.dp), 4.dp)
                                .border(1.dp, Ep.Line.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                                .epClickable(interactionSource = null, indication = null) {
                                    mergeMode = false
                                },
                            contentAlignment = Alignment.Center
                        ) { EpIcon(95, Ep.Sub, size = 15.dp) }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            i18n("合并集"),
                            color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.weight(1f))
                    } else if (focus != null) {
                        // 30dp 半透明方钮: 回总览
                        Box(
                            Modifier.size(30.dp)
                                .epButtonSurface(Ep.Panel.copy(alpha = 0.55f), RoundedCornerShape(4.dp), 4.dp)
                                .border(1.dp, Ep.Line.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                                .epClickable(interactionSource = null, indication = null) { exitFocus() },
                            contentAlignment = Alignment.Center
                        ) { EpIcon(95, Ep.Sub, size = 15.dp) }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            focus.name.ifBlank { i18n("地块集") },
                            color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 110.dp)
                        )
                        Spacer(Modifier.weight(1f))
                    } else {
                        Text(i18n("地块集总览"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                    }
                    // 地块集 / 组装块 / 合并集 切换按钮: 始终显示, 切换时保留各方当前显示(放大块/滚动位置)
                    // 「加载单位面板」下隐藏这三段切换(由第二行的 地面面板/加载单位面板 二级切换负责)
                    if (!unitPanelMode) {
                        Row(
                            Modifier.height(26.dp)
                                .background(Ep.Panel.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                                .border(1.dp, Ep.Line.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                                .padding(1.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            ViewSwitchSeg(i18n("地块集", "Tilesets", "Tileset", "Тайлсеты"), !boardMode && !mergeMode) {
                                boardMode = false
                                mergeMode = false
                            }
                            ViewSwitchSeg(i18n("组装块", "Assembly", "Rakitan", "Сборка"), boardMode) {
                                boardMode = true
                                mergeMode = false
                            }
                            ViewSwitchSeg(i18n("合并集", "Merged", "Gabungan", "Объединено"), mergeMode) {
                                boardMode = false
                                mergeMode = true
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    // 30dp 半透明方钮: 关闭整个总览(先播放淡出)
                    Box(
                        Modifier.size(30.dp)
                            .background(Ep.Panel.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) { requestClose() },
                        contentAlignment = Alignment.Center
                    ) { EpIcon(36, Ep.DangerSoft, size = 14.dp) }
                }
                Row(
                    Modifier.fillMaxWidth().height(26.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 二级切换面板: 地面面板 / 加载单位面板(Units 层 Base64 单位地块)
                    // 与第一行 ViewSwitchSeg 同规格(外框 26dp / 段高 22dp / 10sp), 清晰可点、不被裁切
                    Row(
                        Modifier.height(26.dp)
                            .background(Ep.Panel.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                            .padding(1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        UnitPanelSeg(i18n("地面面板", "Ground panel", "Panel tanah", "Панель земли"), !unitPanelMode) {
                            unitPanelMode = false
                        }
                        UnitPanelSeg(i18n("加载单位面板", "Load units", "Muat unit", "Загрузка юнитов"), unitPanelMode) {
                            unitPanelMode = true
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    if (unitPanelMode) {
                        Text(
                            i18n("Units 层 · 选中单位后在地图 Units 层点击放置",
                                "Units layer · tap the map on the Units layer to place",
                                "Lapisan Units · ketuk peta pada lapisan Units untuk menempatkan",
                                "Слой Units · нажмите на карту в слое Units для размещения"),
                            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else if (boardMode) {
                        val ft = (asmFocusId ?: autoFocusId)?.let { fid -> boardList.firstOrNull { it.id == fid } }
                        val text = if (asmLoading) {
                            i18n("读取组装地块集中…", "Loading assembled tilesets…", "Memuat tileset rakitan…", "Загрузка собранных наборов тайлов…")
                        } else if (ft != null) {
                            val g = asmGrids[ft.id] ?: intArrayOf(ft.cols, ft.rows, 0)
                            val gw = g.getOrNull(0) ?: ft.cols
                            val gh = g.getOrNull(1) ?: ft.rows
                            val gc = g.getOrNull(2) ?: 0
                            val toolHint = when (asmTool) {
                                1 -> i18n("外八：点地块绑定当前平铺对象", "Outer: tap a tile to bind current tiling object", "Luar: ketuk ubin untuk mengikat objek pemataan saat ini", "Внешний: коснитесь плитки, чтобы связать текущий объект плитки.")
                                2 -> i18n("内四：点地块绑定当前平铺对象", "Inner: tap a tile to bind current tiling object", "Dalam: ketuk ubin untuk mengikat objek pemataan saat ini", "Внутренний: коснитесь плитки, чтобы связать текущий объект плитки.")
                                3 -> i18n("中心：点选地块后保存类型", "Center: tap tiles then save type", "Tengah: ketuk ubin lalu simpan tipe", "В центре: коснитесь плиток, затем сохраните тип.")
                                else -> i18n("点地块选用 / 长按拖选印章", "tap to use / long-press to stamp", "ketuk untuk pakai / tekan lama untuk stempel", "нажмите, чтобы использовать / нажмите и удерживайте, чтобы поставить штамп")
                            }
                            val setTitle = MapHub.assembleSetTitle(ft)
                            i18n("$setTitle · ${gw}×${gh} 格 · ${gc} 块 · $toolHint",
                                "$setTitle · ${gw}×${gh} tiles · $gc tiles · $toolHint",
                                "$setTitle · ${gw}×${gh} ubin · $gc ubin · $toolHint", "$setTitle · ${gw}×${gh} плитки · $gc плитки · $toolHint")
                        } else {
                            i18n("组装块 · ${boardList.size} 个 · 点块查看/选用",
                                "Assemblies · ${boardList.size} · tap a block to view/use",
                                "Rakitan · ${boardList.size} · ketuk blok untuk lihat/pakai", "Сборки · ${boardList.size} · коснитесь блока, чтобы просмотреть/использовать")
                        }
                        Text(
                            text,
                            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else if (mergeMode) {
                        val lay = mergeLayout
                        Text(
                            if (lay == null) i18n("无地块集")
                            else i18n("合并集 · ${lay.cols}×${lay.rows} 格 · ${blocks.size} 块 · 点选地块选用",
                                "Merged · ${lay.cols}×${lay.rows} tiles · ${blocks.size} blocks · tap to use",
                                "Gabungan · ${lay.cols}×${lay.rows} ubin · ${blocks.size} blok · ketuk untuk pakai", "Объединено · ${lay.cols}×${lay.rows} плиток · ${blocks.size} блоков · коснитесь, чтобы использовать"),
                            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else if (focus != null) {
                        Text(
                            if (boardPicking) i18n("点选地块放入组装块选中格")
                            else i18n("点选地块（留在当前地块集）· 长按拖选印章"),
                            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else if (bmp != null) {
                        Text(
                            if (boardPicking)
                                i18n("组装块选片：先点一个地块集块 → 在放大块里点选要放入的地块")
                            else i18n("${blocks.size} 块 · ${cols}×${rows} 格 · ${bmp.width}×${bmp.height}px",
                                "${blocks.size} blocks · ${cols}×${rows} · ${bmp.width}×${bmp.height}px",
                                "${blocks.size} blok · ${cols}×${rows} · ${bmp.width}×${bmp.height}px", "${blocks.size} блоков · ${cols}×${rows} · ${bmp.width}×${bmp.height}px"),
                            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 当前选中地块属性条(地面面板 · 地块集总览与放大聚焦态): 编号 + 原版 TSX 属性 + 自定义属性
            // 放在标题条下方, 不占标题栏高度、不遮挡地块与底部按钮; 点按打开单地块属性弹窗
            if (!unitPanelMode && !boardMode && !mergeMode) {
                CurrentTilePropBar(
                    onOpen = { tid -> if (tid > 0) propEditTileId = tid }
                )
                Spacer(Modifier.height(3.dp))
            }

            // 每行地块集数量滑动条: 2..10(且不超过地块集数量/2; 数量≤5 时上限=2, 不显示)
            if (!unitPanelMode && !boardMode && !mergeMode && focus == null && img != null && blocks.isNotEmpty() && maxPerRow > 2) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                    SubSlider(
                        i18n("每行"),
                        ((perRow - 2).toFloat() / (maxPerRow - 2).toFloat()).coerceIn(0f, 1f),
                        "$perRow",
                        { f ->
                            setPerRow(2 + (f * (maxPerRow - 2)).roundToInt().coerceIn(0, maxPerRow - 2))
                        },
                        gestureKey = maxPerRow
                    ) { drawRect(Color(0xFF30363D)) }
                }
            }

            Spacer(Modifier.height(4.dp))

            // 中间内容: 可滚动的大块网格 + 放大层叠加
            Box(Modifier.fillMaxWidth().weight(1f).padding(2.dp)) {
                if (unitPanelMode) {
                    // 加载单位面板: 只显示单位列表, 不显示地块集/组装块/合并集内容
                    RwUnitLoadPanel(Modifier.fillMaxSize())
                } else if (boardMode) {
                    val focusTs = (asmFocusId ?: autoFocusId)?.let { fid -> boardList.firstOrNull { it.id == fid } }
                    if (asmLoading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(i18n("读取组装地块集中…", "Loading assembled tilesets…", "Memuat tileset rakitan…", "Загрузка собранных наборов тайлов…"),
                                color = Ep.Sub, fontSize = 11.sp)
                        }
                    } else if (boardList.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(i18n("还没有组装地块集", "No assembled tilesets yet", "Belum ada tileset rakitan", "Собранных тайлсетов пока нет."),
                                color = Ep.Sub, fontSize = 11.sp)
                        }
                    } else if (focusTs != null) {
                        // 放大单个组装块: 双指缩放 / 单指拖动平移 / 点瓦片选用并关闭总览 / 长按拖选印章
                        // 底部控制(除地块属性外)与合并集对齐: 选取地块 / 平铺编辑(外八/内四/中心/平铺对象)
                        val grid = asmGrids[focusTs.id] ?: intArrayOf(focusTs.cols, focusTs.rows, 0)
                        val gw = (grid.getOrNull(0) ?: focusTs.cols).coerceAtLeast(1)
                        val gh = (grid.getOrNull(1) ?: focusTs.rows).coerceAtLeast(1)
                        val asmDense = remember(grid) { MapHub.assembledGridDense(grid) }
                        val asmTileIds = remember(grid) { asmDense.filter { it > 0 }.distinct() }
                        val asmEnabledObj = MapHub.tilingObjects.firstOrNull { it.id == MapHub.enabledTilingId }
                        val asmTilingActive = asmTool in 1..3
                        val asmRoleMask = if (asmEnabledObj == null) 0 else {
                            val outerBits = if (asmEnabledObj.outerSet) 0x1FF else 0
                            val innerBits = if (asmEnabledObj.innerSet) 0x1E00 else 0
                            outerBits or innerBits
                        }
                        LaunchedEffect(asmEnabledObj?.id, asmEnabledObj?.inner2x2, asmTool) {
                            if (asmTool == 2) asmInnerOnlyView = asmEnabledObj?.inner2x2 ?: false
                        }
                        Box(Modifier.fillMaxSize()) {
                            AssembledFocusView(
                                viewKey = focusTs.id,
                                grid = grid,
                                atlas = img,
                                tsCols = cols,
                                tileW = tileW, tileH = tileH,
                                margin = margin, spacing = spacing,
                                onPick = { id ->
                                    if (id > 0) {
                                        MapHub.chooseTile(id)
                                        requestClose()
                                    }
                                },
                                onCellPick = { id, c, r ->
                                    if (id > 0) {
                                        when (asmTool) {
                                            0 -> {
                                                MapHub.chooseTile(id)
                                                requestClose()
                                            }
                                            3 -> {
                                                asmCenterLastPick = id
                                                asmCenterSelected = if (id in asmCenterSelected)
                                                    asmCenterSelected - id else asmCenterSelected + id
                                            }
                                            else -> {
                                                val target = MapHub.tilingObjects.firstOrNull {
                                                    it.id == MapHub.enabledTilingId
                                                }
                                                if (target == null) {
                                                    android.widget.Toast.makeText(
                                                        ctx,
                                                        i18n("先在平铺对象里选择或新建一个平铺对象"),
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                } else {
                                                    val mode = if (asmTool == 2) 1 else 0
                                                    MapHub.bindTilingObjectAssembled(
                                                        target.id, focusTs.id, focusTs.name,
                                                        gw, gh, asmDense, id, c, r,
                                                        mode, inner2x2 = asmInnerOnlyView
                                                    )
                                                    val ct = MapHub.findCenterTypeForTile(id)
                                                        ?: MapHub.centerTypes.firstOrNull {
                                                            it.id == MapHub.selectedCenterId
                                                        }
                                                    if (ct != null) {
                                                        MapHub.setTilingObjectCenterType(target.id, mode, ct.id)
                                                    } else {
                                                        android.widget.Toast.makeText(
                                                            ctx,
                                                            i18n("先用「中心」工具选择并保存该地块类型"),
                                                            android.widget.Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                                onStampPicked = if (asmTool == 0) { { c0, r0, c1, r1, sw, sh, ids ->
                                    // 全层印章: 落笔各层只写自己对应层, 不干扰其它层
                                    applyAssembledStamp(focusTs.id, c0, r0, c1, r1, sw, sh, ids)
                                    requestClose()
                                } } else null,
                                tilingObj = if (asmTilingActive) asmEnabledObj else null,
                                tilingRoleMask = if (asmTilingActive) asmRoleMask else 0,
                                selectedCenterTiles = if (asmTool == 3) asmCenterSelected else emptySet(),
                                onExit = { if (asmFocusId != null) asmFocusId = null else boardMode = false },
                                modifier = Modifier.fillMaxSize()
                            )
                            if (asmTilingPanel && asmTool in 1..3) {
                                MapTilingObjectsPanel(
                                    onClose = { asmTilingPanel = false },
                                    onNewCenter = {
                                        asmEditingCenterId = 0
                                        asmCenterSelected = emptySet()
                                        asmCenterLastPick = 0
                                        asmTool = 3
                                        asmLastEditTool = 3
                                        asmTilingPanel = false
                                    },
                                    onReselectCenter = { ct ->
                                        asmEditingCenterId = ct.id
                                        asmCenterSelected = ct.tileIds.toSet()
                                        asmCenterLastPick = ct.tileIds.firstOrNull() ?: 0
                                        asmTool = 3
                                        asmLastEditTool = 3
                                        asmTilingPanel = false
                                    },
                                    modifier = Modifier.align(Alignment.CenterEnd)
                                        .padding(end = 8.dp)
                                )
                            }
                            // 左下角: 选取地块模式 → 选取整个(把整个组装块当印章用)
                            if (asmTool == 0) {
                                MergeSelectAllButton(
                                    modifier = Modifier.align(Alignment.BottomStart)
                                        .padding(start = 8.dp, bottom = 10.dp)
                                ) {
                                    val gw = grid.getOrNull(0) ?: 0
                                    val gh = grid.getOrNull(1) ?: 0
                                    val ids = if (gw > 0 && gh > 0) assembledStampIds(grid, 0, 0, gw - 1, gh - 1) else null
                                    if (ids != null) {
                                        applyAssembledStamp(focusTs.id, 0, 0, gw - 1, gh - 1, gw, gh, ids)
                                        requestClose()
                                    } else {
                                        android.widget.Toast.makeText(
                                            ctx,
                                            i18n("没有可用地块", "No tiles available", "Tidak ada ubin tersedia", "Нет доступных плиток"),
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                            // 左下角竖排: 平铺编辑模式下的 中心 / 外八 / 内四(与合并集对齐)
                            if (asmTool in 1..3) {
                                Column(
                                    Modifier.align(Alignment.BottomStart)
                                        .padding(start = 8.dp, bottom = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    horizontalAlignment = Alignment.Start
                                ) {
                                    MergeToolBtn(i18n("中心", "Center", "Tengah", "Центр"), 95, asmTool == 3) {
                                        asmTool = 3
                                        asmLastEditTool = 3
                                        asmEditingCenterId = 0
                                    }
                                    MergeToolBtn(i18n("外八", "Outer", "Luar", "Внешний"), 96, asmTool == 1) {
                                        if (asmTool == 3) {
                                            asmEditingCenterId = 0
                                            asmCenterSelected = emptySet()
                                        }
                                        asmTool = 1
                                        asmLastEditTool = 1
                                    }
                                    MergeToolBtn(i18n("内四", "Inner", "Dalam", "Внутренний"), 97, asmTool == 2) {
                                        if (asmTool == 3) {
                                            asmEditingCenterId = 0
                                            asmCenterSelected = emptySet()
                                        }
                                        asmTool = 2
                                        asmLastEditTool = 2
                                    }
                                    if (asmTool == 2) {
                                        MergeToolBtn(
                                            if (asmInnerOnlyView)
                                                i18n("四格内四", "4-cell inner", "Dalam 4 sel", "4-ячеечный внутренний")
                                            else
                                                i18n("九格内四", "9-cell inner", "Dalam 9 sel", "9-ячеечный внутренний"),
                                            -1, asmInnerOnlyView
                                        ) {
                                            asmInnerOnlyView = !asmInnerOnlyView
                                            MapHub.setTilingInnerLayout(MapHub.enabledTilingId, asmInnerOnlyView)
                                        }
                                    }
                                    if (asmTool == 3) {
                                        MergeToolBtn(i18n("自动同类", "Auto same", "Otomatis sama", "Авто то же самое"), -1, false) {
                                            val ref = if (asmCenterLastPick > 0) asmCenterLastPick else MapHub.selectedTile
                                            if (ref <= 0) {
                                                android.widget.Toast.makeText(
                                                    ctx,
                                                    i18n("先点选一个参考地块", "Tap a reference tile first", "Ketuk ubin referensi terlebih dahulu", "Сначала коснитесь контрольной плитки"),
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            } else {
                                                scope.launch {
                                                    val same = withContext(Dispatchers.Default) {
                                                        samePixelTileIds(
                                                            ref, asmTileIds.toSet(), bmp, cols,
                                                            tw = tileW, th = tileH,
                                                            margin = margin, spacing = spacing
                                                        )
                                                    }
                                                    if (same.isNotEmpty()) {
                                                        asmCenterSelected = asmCenterSelected + same
                                                        asmCenterLastPick = ref
                                                        android.widget.Toast.makeText(
                                                            ctx,
                                                            i18n("已自动选取 ${same.size} 个同像素类型地块", "Auto-selected ${same.size} same-pixel tiles", "Otomatis memilih ${same.size} ubin bertipe piksel sama", "Автоматически выбранные плитки с одинаковым пикселем ${same.size}"),
                                                            android.widget.Toast.LENGTH_SHORT
                                                        ).show()
                                                    } else {
                                                        android.widget.Toast.makeText(
                                                            ctx,
                                                            i18n("未找到同像素类型的地块", "No same-pixel tiles found", "Tidak ditemukan ubin bertipe piksel sama", "Однопиксельные плитки не найдены"),
                                                            android.widget.Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    MergeToolBtn(i18n("自动生成平铺", "Auto tiling", "Buat pemataan otomatis", "Автоматическая укладка плитки"), -1, false) {
                                        scope.launch {
                                            val res = withContext(Dispatchers.Default) {
                                                try {
                                                    MapHub.autoGenerateTiling()
                                                } catch (_: Throwable) {
                                                    null
                                                }
                                            }
                                            if (res != null) {
                                                android.widget.Toast.makeText(
                                                    ctx,
                                                    i18n("已根据全部地块集生成平铺：${res.objects} 个对象（新建 ${res.createdObjects}）· ${res.types} 种地块类型（新建 ${res.createdTypes}）",
                                                        "Generated tiling from all tilesets: ${res.objects} objects (${res.createdObjects} new) · ${res.types} tile types (${res.createdTypes} new)",
                                                        "Pemataan dibuat dari semua tileset: ${res.objects} objek (${res.createdObjects} baru) · ${res.types} tipe ubin (${res.createdTypes} baru)", "Сгенерированные тайлы из всех наборов тайлов: ${res.objects} объекты (${res.createdObjects} новые) · ${res.types} типы тайлов (${res.createdTypes} новые)"),
                                                    android.widget.Toast.LENGTH_LONG
                                                ).show()
                                            } else {
                                                android.widget.Toast.makeText(
                                                    ctx,
                                                    i18n("自动生成平铺失败", "Auto tiling failed", "Gagal membuat pemataan otomatis", "Не удалось выполнить автоматическое разбиение"),
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    }
                                }
                            }
                            // 右下角竖排: 平铺对象 + 模式切换(两段, 无地块属性) + 中心工具保存类型/清空
                            Column(
                                Modifier.align(Alignment.BottomEnd)
                                    .padding(end = 8.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                horizontalAlignment = Alignment.End
                            ) {
                                if (asmTool in 1..3) {
                                    MergeToolBtn(i18n("平铺对象", "Tiling objects", "Objek pemataan", "Мозаичное размещение объектов"), 98, asmTilingPanel) {
                                        asmTilingPanel = !asmTilingPanel
                                    }
                                }
                                AssembleModeSwitch(
                                    mode = if (asmTool == 0) 0 else 1,
                                    onSelect = { m ->
                                        when (m) {
                                            0 -> {
                                                asmTool = 0
                                                asmEditingCenterId = 0
                                                asmCenterSelected = emptySet()
                                                asmTilingPanel = false
                                            }
                                            else -> {
                                                asmTool = asmLastEditTool
                                            }
                                        }
                                    }
                                )
                                if (asmTool == 3) {
                                    MergeToolBtn(
                                        if (asmEditingCenterId > 0)
                                            i18n("保存修改(${asmCenterSelected.size})", "Save changes (${asmCenterSelected.size})", "Simpan perubahan (${asmCenterSelected.size})", "Сохранить изменения (${asmCenterSelected.size})")
                                        else
                                            i18n("保存类型(${asmCenterSelected.size})", "Save type (${asmCenterSelected.size})", "Simpan tipe (${asmCenterSelected.size})", "Тип сохранения (${asmCenterSelected.size})"),
                                        -1, false
                                    ) {
                                        if (asmCenterSelected.isNotEmpty()) {
                                            if (asmEditingCenterId > 0) {
                                                val ct = MapHub.updateCenterType(
                                                    asmEditingCenterId, null, asmCenterSelected.toList()
                                                )
                                                asmEditingCenterId = 0
                                                asmCenterSelected = emptySet()
                                                if (ct != null) {
                                                    android.widget.Toast.makeText(
                                                        ctx,
                                                        i18n("已更新地块类型：${ct.name}（${ct.tileIds.size} 个地块）",
                                                            "Updated tile type: ${ct.name} (${ct.tileIds.size} tiles)",
                                                            "Tipe ubin diperbarui: ${ct.name} (${ct.tileIds.size} ubin)", "Обновлен тип плитки: ${ct.name} (${ct.tileIds.size} плитки)"),
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            } else {
                                                val ct = MapHub.addCenterType(asmCenterSelected.toList())
                                                asmCenterSelected = emptySet()
                                                if (ct != null) {
                                                    android.widget.Toast.makeText(
                                                        ctx,
                                                        i18n("已保存地块类型：${ct.name}（${ct.tileIds.size} 个地块）",
                                                            "Saved tile type: ${ct.name} (${ct.tileIds.size} tiles)",
                                                            "Tipe ubin disimpan: ${ct.name} (${ct.tileIds.size} ubin)", "Тип сохраненной плитки: ${ct.name} (${ct.tileIds.size} плитки)"),
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        } else {
                                            android.widget.Toast.makeText(
                                                ctx,
                                                i18n("先点选至少一个地块", "Select at least one tile first", "Pilih setidaknya satu ubin terlebih dahulu", "Сначала выберите хотя бы одну плитку"),
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                    MergeToolBtn(i18n("清空", "Clear", "Kosongkan", "Прозрачный"), -1, false) {
                                        asmCenterSelected = emptySet()
                                    }
                                }
                            }
                            // 底部居中: 仅在平铺编辑模式显示当前平铺对象名
                            if (asmTool in 1..3) {
                                Text(
                                    if (asmEnabledObj != null)
                                        i18n("当前：${asmEnabledObj.name}", "Current: ${asmEnabledObj.name}", "Saat ini: ${asmEnabledObj.name}", "Текущий: ${asmEnabledObj.name}")
                                    else
                                        i18n("未选择平铺对象", "No tiling object selected", "Belum ada objek pemataan dipilih", "Объект мозаики не выбран"),
                                    color = if (asmEnabledObj != null) Ep.Text else Ep.Sub,
                                    fontSize = 8.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 12.dp)
                                        .widthIn(max = 140.dp)
                                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                        }
                    } else {
                        // 与地块集总览同款块网格: 显示 组装块草稿 + 全部组装地块集
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val areaH = maxHeight
                            val gridCols = if (boardList.size <= 1) 1 else 2
                            val gap = 8.dp
                            val rowsN = boardList.chunked(gridCols)
                            val scrollState = asmScrollState
                            Column(
                                Modifier.fillMaxWidth()
                                    .verticalScroll(scrollState)
                                    .heightIn(min = areaH)
                                    .epClickable(interactionSource = null, indication = null) {
                                        requestClose()
                                    }
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.Center
                            ) {
                                rowsN.forEachIndexed { ri, row ->
                                    if (ri > 0) Spacer(Modifier.height(10.dp))
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(gap)
                                    ) {
                                        row.forEach { ts ->
                                            val grid = asmGrids[ts.id]
                                                ?: intArrayOf(ts.cols, ts.rows, 0)
                                            val gw = (grid.getOrNull(0) ?: ts.cols).coerceAtLeast(1)
                                            val gh = (grid.getOrNull(1) ?: ts.rows).coerceAtLeast(1)
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    MapHub.assembleSetTitle(ts),
                                                    color = Ep.Text,
                                                    fontSize = 8.5.sp,
                                                    lineHeight = 8.5.sp,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.fillMaxWidth()
                                                        .background(Color.Black.copy(alpha = 0.55f))
                                                        .padding(horizontal = 2.dp)
                                                )
                                                val ratio = ((gw.toFloat() * tileW) /
                                                    (gh.toFloat() * tileH).coerceAtLeast(1f))
                                                    .coerceIn(0.5f, 3f)
                                                Box(
                                                    Modifier.fillMaxWidth()
                                                        .aspectRatio(ratio)
                                                        .epClickable(
                                                            interactionSource = null,
                                                            indication = null
                                                        ) { asmFocusId = ts.id }
                                                ) {
                                                    AssembledBlockView(
                                                        grid = grid,
                                                        atlas = img,
                                                        tsCols = cols,
                                                        tileW = tileW, tileH = tileH,
                                                        margin = margin, spacing = spacing,
                                                        interactive = false,
                                                        onPick = {},
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                            }
                                        }
                                        repeat(gridCols - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }
                } else if (mergeMode) {
                    val lay = mergeLayout
                    val enabledObj = MapHub.tilingObjects.firstOrNull { it.id == MapHub.enabledTilingId }
                    val roleMask = if (enabledObj == null) 0 else {
                        val outerBits = if (enabledObj.outerSet) 0x1FF else 0
                        val innerBits = if (enabledObj.innerSet) 0x1E00 else 0
                        // 当前对象已设置的外八与内四必须一起显示
                        outerBits or innerBits
                    }
                    if (img == null || blocks.isEmpty() || lay == null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(i18n("无地块集"), color = Ep.Sub, fontSize = 12.sp)
                        }
                    } else {
                        Box(Modifier.fillMaxSize()) {
                            MergedTilesetView(
                                layout = lay,
                                blocks = blocks,
                                atlas = img,
                                tileW = tileW,
                                tileH = tileH,
                                autoIds = autoIds,
                                tilingObj = if (mergeTool == 1 || mergeTool == 2 || mergeTool == 3) enabledObj else null,
                                tilingRoleMask = if (mergeTool == 1 || mergeTool == 2 || mergeTool == 3) roleMask else 0,
                                selectedCenterTiles = centerSelected,
                                propTiles = if (mergeTool == 4) mergedProps else emptyMap(),
                                propMarkedIds = if (mergeTool == 4) propMatchedIds else emptySet(),
                                propSelectedPair = if (mergeTool == 4) propSelectedPair else null,
                                onPick = { id, blockIdx ->
                                    if (mergeTool == 3) {
                                        // 中心工具: 多选地块(tileId)合并为同一地块类型(待保存)
                                        if (id > 0) {
                                            centerLastPick = id
                                            centerSelected = if (id in centerSelected)
                                                centerSelected - id else centerSelected + id
                                        }
                                    } else if (mergeTool == 0) {
                                        if (id > 0) {
                                            val pickSlot = MapHub.terrainPickSlot
                                            if (pickSlot >= 0) {
                                                if (pickSlot == 0) MapHub.terrainTileA = id
                                                else MapHub.terrainTileB = id
                                                MapHub.terrainPickSlot = -1
                                                requestClose()
                                            } else {
                                                MapHub.chooseTile(id)
                                            }
                                        }
                                    } else if (mergeTool == 4) {
                                        // 地块属性模式: 检查=打开该地块属性; 调整=点击地块切换当前选中属性
                                        if (id > 0) {
                                            val pair = propSelectedPair
                                            if (propAdjustMode && propSelectedId?.startsWith("prop:") == true && pair != null) {
                                                MapHub.toggleCustomTileProp(id, pair)
                                            } else {
                                                propEditTileId = id
                                            }
                                        }
                                    } else {
                                        val target = MapHub.tilingObjects.firstOrNull {
                                            it.id == MapHub.enabledTilingId
                                        }
                                        if (target == null) {
                                            android.widget.Toast.makeText(
                                                ctx,
                                                i18n("先在平铺对象里选择或新建一个平铺对象"),
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            val b = blocks.getOrNull(blockIdx)
                                            if (b == null) {
                                                android.widget.Toast.makeText(
                                                    ctx,
                                                    i18n("找不到这个地块集块"),
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            } else {
                                                MapHub.bindTilingObjectBlock(
                                                    target.id, b, id, if (mergeTool == 2) 1 else 0,
                                                    inner2x2 = innerOnlyView
                                                )
                                                val blockCenter = MapHub.tilingBlockCenter(b, id)
                                                val ct = MapHub.findCenterTypeForTile(id)
                                                    ?: MapHub.findCenterTypeForTile(blockCenter)
                                                    ?: MapHub.centerTypes.firstOrNull {
                                                        it.id == MapHub.selectedCenterId
                                                    }
                                                if (ct != null) {
                                                    MapHub.setTilingObjectCenterType(
                                                        target.id, if (mergeTool == 2) 1 else 0, ct.id
                                                    )
                                                } else {
                                                    android.widget.Toast.makeText(
                                                        ctx,
                                                        i18n("先用「中心」工具选择并保存该地块类型"),
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        }
                                    }
                                },
                                // 地块属性模式下不允许点地块外区域关闭合并集
                                onOutsideTap = { if (mergeTool != 4) requestClose() },
                                onStampPicked = if (mergeTool == 0) { { sw, sh, ids ->
                                    // 合并集长按拖选印章: 与地块集放大态一致, 松手生成印章并回地图
                                    MapHub.setStamp(sw, sh, ids)
                                    requestClose()
                                } } else null,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (mergeTilingPanel && (mergeTool == 1 || mergeTool == 2 || mergeTool == 3)) {
                                MapTilingObjectsPanel(
                                    onClose = { mergeTilingPanel = false },
                                    onNewCenter = {
                                        editingCenterId = 0
                                        centerSelected = emptySet()
                                        centerLastPick = 0
                                        mergeTool = 3
                                        lastEditTool = 3
                                        mergeTilingPanel = false
                                        mergePropPanel = false
                                    },
                                    onReselectCenter = { ct ->
                                        editingCenterId = ct.id
                                        centerSelected = ct.tileIds.toSet()
                                        centerLastPick = ct.tileIds.firstOrNull() ?: 0
                                        mergeTool = 3
                                        lastEditTool = 3
                                        mergeTilingPanel = false
                                        mergePropPanel = false
                                    },
                                    modifier = Modifier.align(Alignment.CenterEnd)
                                        .padding(end = 8.dp)
                                )
                            }
                            if (mergePropPanel && mergeTool == 4) {
                                MapTilePropListPanel(
                                    items = propItems,
                                    selectedId = propSelectedId,
                                    totalTiles = mergedTileIds.size,
                                    adjustMode = propAdjustMode,
                                    adjustEnabled = propSelectedId?.startsWith("prop:") == true,
                                    onAdjustMode = { propAdjustMode = it },
                                    onSelect = { propSelectedId = it },
                                    onRefresh = {
                                        MapHub.refreshTileProps()
                                        propRev++
                                    },
                                    onClose = { mergePropPanel = false },
                                    modifier = Modifier.align(Alignment.CenterEnd)
                                        .padding(end = 8.dp)
                                )
                            }
                            // 左下角: 选取地块模式 → 选取整个(把整个合并集当印章用)
                            if (mergeTool == 0) {
                                MergeSelectAllButton(
                                    modifier = Modifier.align(Alignment.BottomStart)
                                        .padding(start = 8.dp, bottom = 10.dp)
                                ) {
                                    val lay = mergeLayout
                                    if (lay != null) {
                                        val ids = mergedStampIds(lay, blocks)
                                        if (ids != null) {
                                            MapHub.setStamp(lay.cols, lay.rows, ids)
                                            requestClose()
                                        } else {
                                            android.widget.Toast.makeText(
                                                ctx,
                                                i18n("没有可用地块", "No tiles available", "Tidak ada ubin tersedia", "Нет доступных плиток"),
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            }
                            // 左下角竖排: 平铺编辑模式下的 中心 / 外八 / 内四
                            if (mergeTool == 1 || mergeTool == 2 || mergeTool == 3) {
                                Column(
                                    Modifier.align(Alignment.BottomStart)
                                        .padding(start = 8.dp, bottom = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    horizontalAlignment = Alignment.Start
                                ) {
                                    MergeToolBtn(i18n("中心"), 95, mergeTool == 3) {
                                        mergeTool = 3
                                        lastEditTool = 3
                                        editingCenterId = 0
                                    }
                                    MergeToolBtn(i18n("外八"), 96, mergeTool == 1) {
                                        if (mergeTool == 3) {
                                            editingCenterId = 0
                                            centerSelected = emptySet()
                                        }
                                        mergeTool = 1
                                        lastEditTool = 1
                                    }
                                    MergeToolBtn(i18n("内四"), 97, mergeTool == 2) {
                                        if (mergeTool == 3) {
                                            editingCenterId = 0
                                            centerSelected = emptySet()
                                        }
                                        mergeTool = 2
                                        lastEditTool = 2
                                    }
                                    if (mergeTool == 2) {
                                        MergeToolBtn(
                                            if (innerOnlyView) i18n("四格内四") else i18n("九格内四"),
                                            -1, innerOnlyView
                                        ) {
                                            innerOnlyView = !innerOnlyView
                                            MapHub.setTilingInnerLayout(MapHub.enabledTilingId, innerOnlyView)
                                        }
                                    }
                                    if (mergeTool == 3) {
                                        MergeToolBtn(i18n("自动同类"), -1, false) {
                                            val ref = if (centerLastPick > 0) centerLastPick else MapHub.selectedTile
                                            if (ref <= 0) {
                                                android.widget.Toast.makeText(
                                                    ctx, i18n("先点选一个参考地块"),
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            } else {
                                                scope.launch {
                                                    val same = withContext(Dispatchers.Default) {
                                                        samePixelTileIds(
                                                            ref, mergedTileIds, bmp, cols,
                                                            tw = tileW, th = tileH,
                                                            margin = margin, spacing = spacing
                                                        )
                                                    }
                                                    if (same.isNotEmpty()) {
                                                        centerSelected = centerSelected + same
                                                        centerLastPick = ref
                                                        android.widget.Toast.makeText(
                                                            ctx,
                                                            i18n("已自动选取 ${same.size} 个同像素类型地块", "${same.size} tiles of the same pixel type have been automatically selected", "${same.size} paket dengan jenis piksel yang sama telah dipilih secara otomatis", "${same.size} автоматически выбраны тайлы одного типа пикселей"),
                                                            android.widget.Toast.LENGTH_SHORT
                                                        ).show()
                                                    } else {
                                                        android.widget.Toast.makeText(
                                                            ctx, i18n("未找到同像素类型的地块"),
                                                            android.widget.Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (mergeTool == 1 || mergeTool == 2 || mergeTool == 3) {
                                        MergeToolBtn(i18n("自动生成平铺"), -1, false) {
                                            scope.launch {
                                                val res = withContext(Dispatchers.Default) {
                                                    try {
                                                        MapHub.autoGenerateTiling()
                                                    } catch (_: Throwable) {
                                                        null
                                                    }
                                                }
                                                if (res != null) {
                                                    android.widget.Toast.makeText(
                                                        ctx,
                                                        i18n("已根据全部地块集生成平铺：${res.objects} 个对象（新建 ${res.createdObjects}）· ${res.types} 种地块类型（新建 ${res.createdTypes}）", "Tiles generated from all tilesets: ${res.objects} objects (new ${res.createdObjects}) · ${res.types} tile types (new ${res.createdTypes})", "Ubin yang dihasilkan dari semua kumpulan parsel: ${res.objects} objek (baru ${res.createdObjects}) · ${res.types} jenis parsel (baru ${res.createdTypes})", "Тайлы, созданные из всех наборов тайлов: ${res.objects} объекты (новый ${res.createdObjects}) · ${res.types} типы тайлов (новый ${res.createdTypes})"),
                                                        android.widget.Toast.LENGTH_LONG
                                                    ).show()
                                                } else {
                                                    android.widget.Toast.makeText(
                                                        ctx, i18n("自动生成平铺失败"),
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            // 右下角竖排: 模式切换新 UI 在「平铺对象」上方; 选取地块模式隐藏平铺对象按钮; 中心工具时追加保存类型/清空
                            Column(
                                Modifier.align(Alignment.BottomEnd)
                                    .padding(end = 8.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                horizontalAlignment = Alignment.End
                            ) {
                                if (mergeTool == 1 || mergeTool == 2 || mergeTool == 3) {
                                    MergeToolBtn(i18n("平铺对象"), 98, mergeTilingPanel) {
                                        mergeTilingPanel = !mergeTilingPanel
                                    }
                                } else if (mergeTool == 4) {
                                    MergeToolBtn(i18n("属性列表"), -1, mergePropPanel) {
                                        mergePropPanel = !mergePropPanel
                                    }
                                }
                                MergeModeSwitch(
                                    mode = when (mergeTool) {
                                        0 -> 0
                                        4 -> 2
                                        else -> 1
                                    },
                                    onSelect = { m ->
                                        when (m) {
                                            0 -> {
                                                // 选取地块: 隐藏平铺对象/属性面板/标记并清空未保存状态
                                                mergeTool = 0
                                                editingCenterId = 0
                                                centerSelected = emptySet()
                                                mergeTilingPanel = false
                                                mergePropPanel = false
                                                propEditTileId = 0
                                            }
                                            1 -> {
                                                // 平铺编辑: 恢复上次使用的编辑工具(默认外八)
                                                mergeTool = lastEditTool
                                                mergePropPanel = false
                                                propEditTileId = 0
                                            }
                                            else -> {
                                                // 地块属性: 打开属性列表并加载当前地块属性
                                                mergeTool = 4
                                                editingCenterId = 0
                                                centerSelected = emptySet()
                                                mergeTilingPanel = false
                                                mergePropPanel = true
                                            }
                                        }
                                    }
                                )
                                if (mergeTool == 3) {
                                    MergeToolBtn(
                                        if (editingCenterId > 0)
                                            i18n("保存修改(${centerSelected.size})", "Save changes(${centerSelected.size})", "Simpan perubahan (${centerSelected.size})", "Сохранить изменения(${centerSelected.size})")
                                        else
                                            i18n("保存类型(${centerSelected.size})", "Save type(${centerSelected.size})", "Simpan jenis (${centerSelected.size})", "Тип сохранения(${centerSelected.size})"),
                                        -1, false
                                    ) {
                                        if (centerSelected.isNotEmpty()) {
                                            if (editingCenterId > 0) {
                                                val ct = MapHub.updateCenterType(
                                                    editingCenterId, null, centerSelected.toList()
                                                )
                                                editingCenterId = 0
                                                centerSelected = emptySet()
                                                if (ct != null) {
                                                    android.widget.Toast.makeText(
                                                        ctx,
                                                        i18n("已更新地块类型：${ct.name}（${ct.tileIds.size} 个地块）", "Updated tile type: ${ct.name} (${ct.tileIds.size} tiles)", "Jenis paket yang diperbarui: ${ct.name} (${ct.tileIds.size} paket)", "Обновлен тип посылки: ${ct.name} (${ct.tileIds.size} посылки)"),
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            } else {
                                                val ct = MapHub.addCenterType(centerSelected.toList())
                                                centerSelected = emptySet()
                                                if (ct != null) {
                                                    android.widget.Toast.makeText(
                                                        ctx,
                                                        i18n("已保存地块类型：${ct.name}（${ct.tileIds.size} 个地块）", "Saved tile types: ${ct.name} (${ct.tileIds.size} tiles)", "Jenis paket yang disimpan: ${ct.name} (${ct.tileIds.size} paket)", "Сохраненные типы посылок: ${ct.name} (${ct.tileIds.size} посылки)"),
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        } else {
                                            android.widget.Toast.makeText(
                                                ctx, i18n("先点选至少一个地块"),
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                    MergeToolBtn(i18n("清空"), -1, false) { centerSelected = emptySet() }
                                }
                            }
                            // 底部居中: 仅在平铺编辑模式显示当前平铺对象名
                            if (mergeTool == 1 || mergeTool == 2 || mergeTool == 3) {
                                Text(
                                    if (enabledObj != null) i18n("当前：${enabledObj.name}", "Current:${enabledObj.name}", "Saat ini: ${enabledObj.name}", "Текущий:${enabledObj.name}") else i18n("未选择平铺对象"),
                                    color = if (enabledObj != null) Ep.Text else Ep.Sub,
                                    fontSize = 8.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 12.dp)
                                        .widthIn(max = 140.dp)
                                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                } else if (img == null || blocks.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(i18n("无地块集"), color = Ep.Sub, fontSize = 12.sp)
                    }
                } else {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val areaW = maxWidth
                        val areaH = maxHeight
                        // 总览网格: 每行块数由滑动条控制(2..10, 且不超过地块集数量/2); 可滚动
                        // 地块集名称紧贴块边界上方(中间不留空), 列数越多字体越小、贴得越紧;
                        // 内容不足一屏时(高列数)垂直居中
                        val gridCols = perRow
                        // 列数多时缩小块间距, 保证每块仍可见
                        val gap = when {
                            gridCols >= 8 -> 2.dp
                            gridCols >= 5 -> 4.dp
                            else -> 8.dp
                        }
                        val nameFont = if (gridCols >= 6) 7.sp else 8.5.sp
                        val rowsN = blocks.chunked(gridCols)
                        val scrollState = sourceScrollState
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(scrollState)
                                .heightIn(min = areaH)
                                .graphicsLayer { alpha = 1f - focusP }
                                // 点地块外(空白/间隙)关闭整个地块集总览
                                .epClickable(interactionSource = null, indication = null) { requestClose() }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            rowsN.forEachIndexed { ri, row ->
                                if (ri > 0) Spacer(Modifier.height(if (gridCols >= 8) 6.dp else 10.dp))
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(gap)
                                ) {
                                    row.forEachIndexed { ci, block ->
                                        val blockIdx = ri * gridCols + ci
                                        Column(Modifier.weight(1f)) {
                                            // 名称标签紧贴块上边界(无间隔)
                                            Text(
                                                block.name.ifBlank { i18n("地块集") },
                                                color = Ep.Text,
                                                fontSize = nameFont,
                                                lineHeight = nameFont,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.fillMaxWidth()
                                                    .background(Color.Black.copy(alpha = 0.55f))
                                                    .padding(horizontal = 2.dp)
                                            )
                                            Box(
                                                Modifier.fillMaxWidth()
                                                    .aspectRatio(
                                                        (block.w.toFloat() / block.h.coerceAtLeast(1))
                                                            .coerceIn(0.5f, 3f)
                                                    )
                                                    .epClickable(interactionSource = null, indication = null) {
                                                        if (blockDeleteMode) {
                                                            deleteConfirmBlock = block
                                                        } else {
                                                            enterFocus(block)
                                                        }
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
                                                    interactive = false,
                                                    autoIds = autoIds,
                                                    // 所有地块集块(内置地形/units 单位/Base64)都显示地块属性
                                                    propTiles = mergedProps
                                                )
                                            }
                                        }
                                    }
                                    repeat(gridCols - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                        // 放大层: 全幅 Canvas + 双指缩放/单指平移(与合并集/组装块一致)
                        val f = focused
                        if (f != null) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                val settled = !focusing && focusP > 0.9f
                                TilesetBlockView(
                                    atlas = img,
                                    block = f,
                                    tileW = tileW,
                                    tileH = tileH,
                                    margin = margin,
                                    spacing = spacing,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer { alpha = focusP },
                                    interactive = settled,
                                    autoIds = autoIds,
                                    // 放大聚焦态同样显示全部属性(不限定 external 块)
                                    propTiles = mergedProps,
                                    onOutsideTap = { exitFocus() },
                                    onPicked = {
                                        if (boardPicking) {
                                            // 组装块选片: 把点中的地块放入选中格, 回到草稿板
                                            val picked = MapHub.selectedTile
                                            if (boardSel >= 0 && picked > 0) MapHub.setAssembledCell(boardSel, picked)
                                            boardPicking = false
                                            boardSel = -1
                                            boardMode = true
                                            returnNow()
                                        }
                                        // 平时: 点选地块留在当前地块集, 不自动返回总览
                                    },
                                    onStampPicked = { c0, r0, c1, r1 ->
                                        val sw = (c1 - c0 + 1).coerceAtLeast(1)
                                        val sh = (r1 - r0 + 1).coerceAtLeast(1)
                                        val ids = IntArray(sw * sh)
                                        for (yy in 0 until sh) {
                                            for (xx in 0 until sw) {
                                                val c = c0 + xx
                                                val r = r0 + yy
                                                ids[yy * sw + xx] = (f.atlasRow + r) * f.atlasCols + c + 1
                                            }
                                        }
                                        MapHub.setStamp(sw, sh, ids)
                                        returnNow()
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 点击放大查看的地块集块是 Base64 时, 下方显示「画布编辑」
            val focusBlock = focus
            AnimatedVisibility(
                visible = !unitPanelMode && focusBlock?.isBase64Block == true && !boardMode && !mergeMode,
                enter = fadeIn(tween(160)) + expandVertically(),
                exit = fadeOut(tween(120)) + shrinkVertically(),
                label = "base64CanvasEditBar"
            ) {
                val fb = focusBlock ?: return@AnimatedVisibility
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier.fillMaxWidth().height(44.dp)
                            .clickable(interactionSource = null, indication = null) { },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OverviewToolBtn(
                                i18n("画布编辑", "Edit canvas", "Edit kanvas", "Правка холста"), 104
                            ) {
                                val idx = blocks.indexOf(fb)
                                if (idx >= 0) {
                                    MapHub.showTilesetOverview = false
                                    MapHub.onBase64CanvasEdit?.invoke(idx)
                                }
                            }
                        }
                    }
                }
            }

            // 底部按钮简化: 「导入地块」「删除地块」
            AnimatedVisibility(
                visible = !unitPanelMode && focus == null && !boardMode && !mergeMode,
                enter = fadeIn(tween(160)) + expandVertically(),
                exit = fadeOut(tween(120)) + shrinkVertically(),
                label = "tilesetTools"
            ) {
                Column(Modifier.fillMaxWidth()) {
                    if (blockDeleteMode) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            i18n("删除地块：点选要删除的地块集块", "Delete tiles: tap a tileset block to delete it",
                                "Hapus ubin: ketuk blok set ubin untuk menghapus", "Удалить плитки: коснитесь блока набора плиток"),
                            color = Ep.DangerSoft, fontSize = 8.5.sp, maxLines = 1,
                            modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier.fillMaxWidth().height(44.dp)
                            .clickable(interactionSource = null, indication = null) { },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OverviewToolBtn(
                                i18n("导入地块", "Import tiles", "Impor ubin", "Импорт плиток"), 46
                            ) {
                                blockDeleteMode = false
                                MapHub.showTilesetImport = true
                                MapHub.tilesetImportInitialTab = 0
                                MapHub.showBase64 = false
                            }
                            OverviewToolBtn(
                                i18n("删除地块", "Delete tiles", "Hapus ubin", "Удалить плитки"), 36,
                                selected = blockDeleteMode, danger = true
                            ) {
                                blockDeleteMode = !blockDeleteMode
                            }
                        }
                    }
                }
            }
        }
        // 单地块属性弹窗: 先显示该地块全部属性(原版 TSX 固定只读 + 自定义属性可编辑)
        if (propEditTileId > 0) {
            val tid = propEditTileId
            TsTilePropDialog(
                tileId = tid,
                originalProps = MapHub.tsTileProps[tid].orEmpty(),
                customProps = MapHub.tsCustomTileProps[tid].orEmpty(),
                onSave = { list ->
                    MapHub.setCustomTileProps(tid, list)
                    propRev++
                },
                onClose = { propEditTileId = 0 },
                external = MapHub.isExternalTile(tid),
            )
        }
        // 删除地块集确认
        val delB = deleteConfirmBlock
        if (delB != null) {
            Dialog(
                onDismissRequest = { deleteConfirmBlock = null },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.width(300.dp).epMenuBackground(RoundedCornerShape(6.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                            .clickable(interactionSource = null, indication = null) { }
                            .padding(14.dp)
                    ) {
                        Text(
                            i18n("删除地块集", "Delete tileset", "Hapus set ubin", "Удалить набор плиток"),
                            color = Ep.DangerSoft, fontSize = 14.sp, fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(8.dp))
                        if (img != null) {
                            Canvas(
                                Modifier.fillMaxWidth().height(132.dp)
                                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                    .clipToBounds()
                            ) {
                                // 棋盘格底: 显示透明区域
                                val cs = 8.dp.toPx()
                                var yy = 0f
                                var row = 0
                                while (yy < size.height) {
                                    var xx = 0f
                                    var col = 0
                                    while (xx < size.width) {
                                        drawRect(
                                            if ((row + col) % 2 == 0) Color(0xFF2A2F37) else Color(0xFF232830),
                                            Offset(xx, yy),
                                            Size(minOf(cs, size.width - xx), minOf(cs, size.height - yy))
                                        )
                                        xx += cs
                                        col++
                                    }
                                    yy += cs
                                    row++
                                }
                                val fit = fitBlockInset(size.width, size.height, delB.w, delB.h, true)
                                if (fit.width > 0f && fit.height > 0f) {
                                    drawImage(
                                        img,
                                        srcOffset = IntOffset(delB.x, delB.y),
                                        srcSize = IntSize(delB.w, delB.h),
                                        dstOffset = IntOffset(fit.left.roundToInt(), fit.top.roundToInt()),
                                        dstSize = IntSize(
                                            fit.width.roundToInt().coerceAtLeast(1),
                                            fit.height.roundToInt().coerceAtLeast(1)
                                        ),
                                        filterQuality = FilterQuality.None
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        Text(
                            i18n(
                                "确定从地块集总览删除「${delB.name.ifBlank { i18n("地块集", "Tileset", "Set ubin", "Набор плиток") }}」？地图上该地块集已绘制的地块也会一并移除。",
                                "Remove \"${delB.name.ifBlank { "Tileset" }}\" from the tileset overview? Tiles from this tileset already painted on the map will also be removed.",
                                "Hapus \"${delB.name.ifBlank { "Set ubin" }}\" dari ringkasan set ubin? Ubin dari set ini yang sudah dilukis di peta juga akan dihapus.",
                                "Удалить «${delB.name.ifBlank { "Набор плиток" }}» из обзора наборов плиток? Уже нарисованные на карте плитки этого набора тоже будут удалены."
                            ),
                            color = Ep.Text, fontSize = 9.5.sp, lineHeight = 13.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Box(
                                Modifier.height(28.dp)
                                    .epButtonSurface(Ep.Panel2, RoundedCornerShape(4.dp), 0.dp)
                                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                    .epClickable(interactionSource = null, indication = null) {
                                        deleteConfirmBlock = null
                                    }
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(i18n("取消", "Cancel", "Batal", "Отмена"), color = Ep.Text, fontSize = 10.sp)
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                Modifier.height(28.dp)
                                    .epButtonSurface(Ep.DangerSoft, RoundedCornerShape(4.dp), 0.dp)
                                    .epClickable(interactionSource = null, indication = null) {
                                        val idx = MapHub.tilesetBlocks.indexOf(delB)
                                        val ok = if (idx >= 0) MapHub.deleteTilesetBlock(idx) else false
                                        deleteConfirmBlock = null
                                        blockDeleteMode = false
                                        if (!ok) {
                                            android.widget.Toast.makeText(
                                                ctx,
                                                i18n("至少保留一个地块集", "At least one tileset must remain",
                                                    "Setidaknya satu set ubin harus tersisa", "Должен остаться хотя бы один набор плиток"),
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(i18n("删除", "Delete", "Hapus", "Удалить"), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                            }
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

/** 放大聚焦态: 与合并集/组装块一致留 3% 边距 fit 整个显示区域. */
private fun fitBlockInset(areaW: Float, areaH: Float, srcW: Int, srcH: Int, inset: Boolean): BlockFit {
    if (!inset) return fitBlock(areaW, areaH, srcW, srcH)
    val padX = areaW * 0.03f
    val padY = areaH * 0.03f
    val b = fitBlock(areaW - padX * 2f, areaH - padY * 2f, srcW, srcH)
    return BlockFit(b.scale, b.left + padX, b.top + padY, b.width, b.height)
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
    autoIds: Set<Int> = emptySet(),
    onPicked: () -> Unit = {},
    onStampPicked: ((Int, Int, Int, Int) -> Unit)? = null,
    onOutsideTap: (() -> Unit)? = null,
    propTiles: Map<Int, List<TsTileProp>> = emptyMap(),
) {
    // 选中片号标签用原生 Paint 画在选中框旁边(不改布局)
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    }
    val autoFill = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }
    val autoStroke = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC000000.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
    }
    val stepX = (tileW + spacing).coerceAtLeast(1)
    val stepY = (tileH + spacing).coerceAtLeast(1)
    // 手势不随重组重启, 始终调用最新的回调
    val currentOnPicked by rememberUpdatedState(onPicked)
    val currentOnStamp by rememberUpdatedState(onStampPicked)
    val currentOnOutside by rememberUpdatedState(onOutsideTap)
    val zoomState = remember(block) { mutableFloatStateOf(1f) }
    val panState = remember(block) { mutableStateOf(Offset.Zero) }
    // 长按拖选中的矩形(块内列/行, 含端点): [c0,r0,c1,r1], null=未在框选
    var selRect by remember { mutableStateOf<IntArray?>(null) }
    // 总览态不注册地块手势: 点击交给外层块 Box 进入放大态
    val tapModifier = if (interactive) {
        Modifier.pointerInput(block, atlas, tileW, tileH, margin, spacing) {
            fun cellAt(pos: Offset): IntArray? {
                val areaW = size.width.toFloat()
                val areaH = size.height.toFloat()
                if (areaW <= 0f || areaH <= 0f) return null
                val fit = fitBlockInset(areaW, areaH, block.w, block.h, true)
                if (fit.width <= 0f || fit.height <= 0f) return null
                val zoom = zoomState.floatValue.coerceAtLeast(0.01f)
                val pan = panState.value
                val cx = areaW * 0.5f
                val cy = areaH * 0.5f
                val bx = cx + (pos.x - cx - pan.x) / zoom
                val by = cy + (pos.y - cy - pan.y) / zoom
                val lx = (bx - fit.left) / fit.scale
                val ly = (by - fit.top) / fit.scale
                if (lx < 0f || ly < 0f || lx >= block.w || ly >= block.h) return null
                if (lx < margin || ly < margin) return null
                val c = ((lx - margin) / stepX).toInt()
                val r = ((ly - margin) / stepY).toInt()
                if (c !in 0 until block.cols || r !in 0 until block.rows) return null
                val x0 = margin + c * stepX
                val y0 = margin + r * stepY
                if (lx >= x0 + tileW || ly >= y0 + tileH) return null
                return intArrayOf(c, r)
            }
            fun handleTap(pos: Offset) {
                val cell = cellAt(pos)
                if (cell == null) {
                    currentOnOutside?.invoke()
                    return
                }
                val globalId = (block.atlasRow + cell[1]) * block.atlasCols + cell[0] + 1
                MapHub.chooseTile(globalId)
                currentOnPicked()
            }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val slop = viewConfiguration.touchSlop
                // 印章长按判定: 320ms 内抬手=点选; 超时=进入印章框选; 期间滑动/第二指加入=普通平移/缩放
                val stampStart = if (currentOnStamp != null) cellAt(down.position) else null
                var stamping = false
                var earlyMoved = false
                var earlyMulti = false
                var earlyCentroid: Offset? = null
                var earlyDist = 0f
                if (stampStart != null) {
                    val early = withTimeoutOrNull(320) {
                        var res = 0
                        while (true) {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.isEmpty()) { res = 1; break }
                            if (pressed.size >= 2) {
                                earlyMulti = true
                                val p1 = pressed[0]
                                val p2 = pressed[1]
                                earlyCentroid = (p1.position + p2.position) * 0.5f
                                earlyDist = (p1.position - p2.position).getDistance().coerceAtLeast(1f)
                                res = 0
                                break
                            }
                            val ch = pressed[0]
                            if ((ch.position - down.position).getDistance() > slop) {
                                earlyMoved = true
                                earlyCentroid = ch.position
                                res = 0
                                break
                            }
                        }
                        res
                    }
                    if (early == 1) {
                        handleTap(down.position)
                        return@awaitEachGesture
                    }
                    stamping = early == null
                }
                if (stamping && stampStart != null) {
                    val c0 = stampStart[0]
                    val r0 = stampStart[1]
                    selRect = intArrayOf(c0, r0, c0, r0)
                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                val rect = selRect
                                selRect = null
                                if (rect != null) currentOnStamp?.invoke(rect[0], rect[1], rect[2], rect[3])
                                return@awaitEachGesture
                            }
                            if (pressed.size >= 2) {
                                // 双指加入: 放弃本次印章框选
                                selRect = null
                                waitForUpOrCancellation()
                                return@awaitEachGesture
                            }
                            val ch = pressed[0]
                            val cur = cellAt(ch.position)
                            if (cur != null) {
                                selRect = intArrayOf(
                                    minOf(c0, cur[0]), minOf(r0, cur[1]),
                                    maxOf(c0, cur[0]), maxOf(r0, cur[1])
                                )
                            }
                            ch.consume()
                        }
                    } finally {
                        selRect = null
                    }
                }
                var lastCentroid: Offset? = earlyCentroid ?: down.position
                var lastDist = earlyDist
                var multi = earlyMulti
                var dragged = earlyMoved || earlyMulti
                var moving = earlyMoved || earlyMulti
                while (true) {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.filter { it.pressed }
                    if (pressed.isEmpty()) {
                        if (!multi && !dragged && !moving) handleTap(down.position)
                        break
                    }
                    if (pressed.size >= 2) {
                        multi = true
                        dragged = true
                        moving = true
                        val p1 = pressed[0]
                        val p2 = pressed[1]
                        val c = (p1.position + p2.position) * 0.5f
                        val d = (p1.position - p2.position).getDistance().coerceAtLeast(1f)
                        val prevC = lastCentroid
                        if (lastDist > 0f && prevC != null) {
                            val oldZoom = zoomState.floatValue.coerceAtLeast(0.01f)
                            val newZoom = (oldZoom * (d / lastDist)).coerceIn(0.5f, 16f)
                            val realF = newZoom / oldZoom
                            val areaW = size.width.toFloat()
                            val areaH = size.height.toFloat()
                            val cx = areaW * 0.5f
                            val cy = areaH * 0.5f
                            val oldPan = panState.value
                            panState.value = Offset(
                                oldPan.x + (c.x - prevC.x) - (realF - 1f) * (prevC.x - cx - oldPan.x),
                                oldPan.y + (c.y - prevC.y) - (realF - 1f) * (prevC.y - cy - oldPan.y)
                            )
                            zoomState.floatValue = newZoom
                        }
                        lastDist = d
                        lastCentroid = c
                        ev.changes.forEach { it.consume() }
                    } else {
                        val ch = pressed[0]
                        if (multi) {
                            // 双指→单指: 结束缩放, 从当前手指位置重新开始平移
                            multi = false
                            lastCentroid = ch.position
                            lastDist = 0f
                            ch.consume()
                            continue
                        }
                        val prev = lastCentroid
                        if (prev == null) {
                            lastCentroid = ch.position
                        } else {
                            val dx = ch.position.x - prev.x
                            val dy = ch.position.y - prev.y
                            if (!moving && (ch.position - down.position).getDistance() > slop) moving = true
                            if (moving) {
                                panState.value = Offset(panState.value.x + dx, panState.value.y + dy)
                                dragged = true
                                ch.consume()
                            }
                            lastCentroid = ch.position
                        }
                    }
                }
            }
        }
    } else {
        Modifier
    }

    Box(modifier) {
        Canvas(
            Modifier.fillMaxSize().padding(if (interactive) 0.dp else 2.dp).then(tapModifier)
        ) {
            val areaW = size.width
            val areaH = size.height
            val baseFit = fitBlockInset(areaW, areaH, block.w, block.h, interactive)
            if (baseFit.width <= 0f || baseFit.height <= 0f) return@Canvas
            val zoom = if (interactive) zoomState.floatValue.coerceAtLeast(0.01f) else 1f
            val pan = if (interactive) panState.value else Offset.Zero
            val cx = areaW * 0.5f
            val cy = areaH * 0.5f
            fun tx(x: Float): Float = cx + pan.x + zoom * (x - cx)
            fun ty(y: Float): Float = cy + pan.y + zoom * (y - cy)
            val screenLeft = tx(baseFit.left)
            val screenTop = ty(baseFit.top)
            val screenW = baseFit.width * zoom
            val screenH = baseFit.height * zoom
            val scale = baseFit.scale * zoom
            // 只裁源块矩形, 整块 fit, 不拆 tile
            drawImage(
                atlas,
                srcOffset = IntOffset(block.x, block.y),
                srcSize = IntSize(block.w, block.h),
                dstOffset = IntOffset(screenLeft.roundToInt(), screenTop.roundToInt()),
                dstSize = IntSize(
                    screenW.roundToInt().coerceAtLeast(1),
                    screenH.roundToInt().coerceAtLeast(1)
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
                    val dx = tx(baseFit.left + sx0 * baseFit.scale)
                    drawLine(
                        gridColor, Offset(dx, screenTop),
                        Offset(dx, screenTop + screenH), gridStroke
                    )
                }
                if (sx1 in 0..block.w) {
                    val dx = tx(baseFit.left + sx1 * baseFit.scale)
                    drawLine(
                        gridColor, Offset(dx, screenTop),
                        Offset(dx, screenTop + screenH), gridStroke
                    )
                }
            }
            for (r in 0 until block.rows) {
                val sy0 = margin + r * stepY
                val sy1 = sy0 + tileH
                if (sy0 in 0..block.h) {
                    val dy = ty(baseFit.top + sy0 * baseFit.scale)
                    drawLine(
                        gridColor, Offset(screenLeft, dy),
                        Offset(screenLeft + screenW, dy), gridStroke
                    )
                }
                if (sy1 in 0..block.h) {
                    val dy = ty(baseFit.top + sy1 * baseFit.scale)
                    drawLine(
                        gridColor, Offset(screenLeft, dy),
                        Offset(screenLeft + screenW, dy), gridStroke
                    )
                }
            }

            // 块外框: 比地块格线更粗更亮, 多块时边界清楚
            drawRect(
                Ep.Accent,
                topLeft = Offset(screenLeft, screenTop),
                size = Size(screenW, screenH),
                style = Stroke(1.5.dp.toPx())
            )

            // 具备平铺对象的瓦片: 格中心写白色 AUTO; 总览小缩略图格内放不下时改为块右上角清晰 AUTO 标签
            if (autoIds.isNotEmpty() && block.atlasCols > 0) {
                val cellW = tileW * scale
                val cellH = tileH * scale
                if (cellW > 2f && cellH > 2f) {
                    val autoCells = ArrayList<IntArray>()
                    for (r in 0 until block.rows) {
                        for (c in 0 until block.cols) {
                            val gid = (block.atlasRow + r) * block.atlasCols + c + 1
                            if (gid in autoIds) autoCells.add(intArrayOf(c, r))
                        }
                    }
                    if (autoCells.isNotEmpty()) {
                        val nc = drawContext.canvas.nativeCanvas
                        val cellSmall = minOf(cellW, cellH) < 34.dp.toPx()
                        if (cellSmall) {
                            // 小缩略图: 块内 AUTO 角标(半透明黑底 + 白字), 一眼可见
                            val txt = "AUTO"
                            val fontPx = 8.sp.toPx().coerceAtLeast(7.dp.toPx())
                            autoFill.textSize = fontPx
                            val fm = autoFill.fontMetrics
                            val textW = autoFill.measureText(txt)
                            val padH = 3.dp.toPx()
                            val padV = 1.5.dp.toPx()
                            val bw = (textW + padH * 2f).coerceAtMost(screenW)
                            val bh = (fm.descent - fm.ascent) + padV * 2f
                            val edge = 2.dp.toPx()
                            val bx = (screenLeft + screenW - bw - edge).coerceAtLeast(screenLeft)
                            val by = (screenTop + edge).coerceAtMost(screenTop + screenH - bh)
                            drawRoundRect(
                                Color.Black.copy(alpha = 0.72f),
                                topLeft = Offset(bx, by),
                                size = Size(bw, bh),
                                cornerRadius = CornerRadius(3.dp.toPx())
                            )
                            nc.drawText(txt, bx + padH, by + padV - fm.ascent, autoFill)
                        } else {
                            // 大图/放大态: 格中心 AUTO, 字号按格宽自适应避免溢出
                            var fontPx = (minOf(cellW, cellH) * 0.34f)
                                .coerceIn(2.5.dp.toPx(), 16.dp.toPx())
                            autoFill.textSize = fontPx
                            val maxTextW = cellW * 0.94f
                            val tw = autoFill.measureText("AUTO")
                            if (tw > maxTextW && tw > 0f) fontPx *= maxTextW / tw
                            autoFill.textSize = fontPx
                            autoStroke.textSize = fontPx
                            autoStroke.strokeWidth = (fontPx * 0.14f).coerceAtLeast(1.2f)
                            val fm = autoFill.fontMetrics
                            val baseOff = -(fm.ascent + fm.descent) * 0.5f
                            for (cell in autoCells) {
                                val c = cell[0]
                                val r = cell[1]
                                val dx = tx(baseFit.left + (margin + c * stepX) * baseFit.scale)
                                val dy = ty(baseFit.top + (margin + r * stepY) * baseFit.scale)
                                val ccx = dx + cellW * 0.5f
                                val ccy = dy + cellH * 0.5f
                                nc.drawText("AUTO", ccx, ccy + baseOff, autoStroke)
                                nc.drawText("AUTO", ccx, ccy + baseOff, autoFill)
                            }
                        }
                    }
                }
            }

            // 全部地块集块(内置地形/units 单位/Base64): 显示地块属性色框 + 左上色块 + 短标签
            // (短标签同合并集地块属性模式; 小缩略图格太小时只画色框/色块, 不写文字, 避免糊成一团)
            if (propTiles.isNotEmpty() && block.atlasCols > 0) {
                val propEdge = 1.5.dp.toPx().coerceAtLeast(1f)
                val propNc = drawContext.canvas.nativeCanvas
                for (r in 0 until block.rows) {
                    for (c in 0 until block.cols) {
                        val gid = (block.atlasRow + r) * block.atlasCols + c + 1
                        val tileProps = propTiles[gid] ?: continue
                        if (tileProps.isEmpty()) continue
                        val dx = tx(baseFit.left + (margin + c * stepX) * baseFit.scale)
                        val dy = ty(baseFit.top + (margin + r * stepY) * baseFit.scale)
                        val dw = tileW * scale
                        val dh = tileH * scale
                        if (dw <= 0f || dh <= 0f) continue
                        val cellPx = minOf(dw, dh)
                        // 小格用更细的描边(下限 1px), 多块小缩略图不会连成一片
                        val edge = propEdge.coerceAtMost((cellPx * 0.12f).coerceAtLeast(1f))
                        val col = Color(propMarkerColor(tileProps))
                        drawRect(col.copy(alpha = 0.80f), Offset(dx, dy), Size(dw, dh), style = Stroke(edge))
                        val dot = cellPx * 0.19f
                        if (dot >= 3f) {
                            drawRect(col, Offset(dx + 1f, dy + 1f), Size(dot, dot))
                        }
                        if (cellPx >= 20f) {
                            val label = propCellLabel(tileProps, false, null)
                            if (label.isNotEmpty()) {
                                val fontPx = (cellPx * 0.26f).coerceIn(2.5.dp.toPx(), 11.dp.toPx())
                                autoFill.textSize = fontPx
                                autoStroke.textSize = fontPx
                                autoStroke.strokeWidth = (fontPx * 0.14f).coerceAtLeast(1.2f)
                                val fm = autoFill.fontMetrics
                                val baseOff = -(fm.ascent + fm.descent) * 0.5f
                                val ccx = dx + dw * 0.5f
                                val ccy = dy + dh * 0.62f
                                propNc.drawText(label, ccx, ccy + baseOff, autoStroke)
                                propNc.drawText(label, ccx, ccy + baseOff, autoFill)
                            }
                        }
                    }
                }
            }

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
                    val left = tx(baseFit.left + sx0 * baseFit.scale)
                    val top = ty(baseFit.top + sy0 * baseFit.scale)
                    val w = tileW * scale
                    val h = tileH * scale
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
                    if (lx + labelW > screenLeft + screenW) lx = left - labelW - edge
                    if (lx < screenLeft) lx = screenLeft
                    if (ly < screenTop) ly = screenTop
                    if (ly + labelH > screenTop + screenH) {
                        ly = (screenTop + screenH - labelH).coerceAtLeast(screenTop)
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

            // 长按框选印章: 高亮选区
            selRect?.let { rr ->
                val sx0 = margin + rr[0] * stepX
                val sy0 = margin + rr[1] * stepY
                val sx1 = margin + rr[2] * stepX + tileW
                val sy1 = margin + rr[3] * stepY + tileH
                val dl = tx(baseFit.left + sx0 * baseFit.scale)
                val dt = ty(baseFit.top + sy0 * baseFit.scale)
                val dw = (sx1 - sx0) * baseFit.scale * zoom
                val dh = (sy1 - sy0) * baseFit.scale * zoom
                drawRect(Ep.Accent.copy(alpha = 0.30f), Offset(dl, dt), Size(dw, dh))
                drawRect(Ep.Accent, Offset(dl, dt), Size(dw, dh), style = Stroke(2.dp.toPx()))
            }
        }
    }
}

private fun mergeGeom(areaW: Float, areaH: Float, cols: Int, rows: Int, tw: Int, th: Int): FloatArray {
    val bw = cols.toFloat() * tw
    val bh = rows.toFloat() * th
    if (areaW <= 0f || areaH <= 0f || bw <= 0f || bh <= 0f) {
        return floatArrayOf(0f, 0f, 0f, 0f)
    }
    val scale = minOf(areaW / bw, areaH / bh).coerceAtLeast(0.00001f)
    val cw = tw * scale
    val ch = th * scale
    val left = (areaW - cw * cols) * 0.5f
    val top = (areaH - ch * rows) * 0.5f
    return floatArrayOf(left, top, cw, ch)
}

private fun mergeGeomInset(areaW: Float, areaH: Float, cols: Int, rows: Int, tw: Int, th: Int): FloatArray {
    val padX = areaW * 0.03f
    val padY = areaH * 0.03f
    val g = mergeGeom(areaW - padX * 2f, areaH - padY * 2f, cols, rows, tw, th)
    g[0] += padX
    g[1] += padY
    return g
}

/**
 * 合并集大板块: 所有源地块集块按 packTilesetBlocks 布局画在同一张板块上(共享格线/外框/选中片).
 * 支持双指缩放、单指移动; 点击板块外边缘仍返回画布(关闭总览), 点击板块内地块选用该地块。
 */
@Composable
private fun MergedTilesetView(
    layout: MergeLayout,
    blocks: List<MapTilesetBlock>,
    atlas: ImageBitmap,
    tileW: Int,
    tileH: Int,
    autoIds: Set<Int>,
    tilingObj: TilingObject?,
    tilingRoleMask: Int,
    selectedCenterTiles: Set<Int>,
    propTiles: Map<Int, List<TsTileProp>> = emptyMap(),
    propMarkedIds: Set<Int> = emptySet(),
    propSelectedPair: TsTileProp? = null,
    onPick: (Int, Int) -> Unit,
    onOutsideTap: () -> Unit,
    onStampPicked: ((Int, Int, IntArray) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val cols = layout.cols.coerceAtLeast(1)
    val rows = layout.rows.coerceAtLeast(1)
    val tw = tileW.coerceAtLeast(1)
    val th = tileH.coerceAtLeast(1)
    val zoomState = remember(layout) { mutableFloatStateOf(TilesetOverviewHub.mergeZoom) }
    val panState = remember(layout) { mutableStateOf(Offset(TilesetOverviewHub.mergePanX, TilesetOverviewHub.mergePanY)) }
    LaunchedEffect(zoomState.floatValue, panState.value) {
        TilesetOverviewHub.mergeZoom = zoomState.floatValue
        TilesetOverviewHub.mergePanX = panState.value.x
        TilesetOverviewHub.mergePanY = panState.value.y
    }
    val markerIconImg = remember { TilingMarkerIcons.buildAtlas().asImageBitmap() }
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    }
    val autoFill = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }
    val autoStroke = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC000000.toInt()
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
    }
    val currentOnPick by rememberUpdatedState(onPick)
    val currentOnOutside by rememberUpdatedState(onOutsideTap)
    val currentOnStamp by rememberUpdatedState(onStampPicked)
    // 长按拖选印章的合并格矩形 [c0,r0,c1,r1] (合并集格坐标); null=不在框选
    var stampRect by remember { mutableStateOf<IntArray?>(null) }
    val tapModifier = Modifier.pointerInput(layout, blocks, atlas, tw, th) {
        fun cellAt(pos: Offset, requireBlock: Boolean = false): IntArray? {
            val areaW = size.width.toFloat()
            val areaH = size.height.toFloat()
            if (areaW <= 0f || areaH <= 0f) return null
            val g = mergeGeomInset(areaW, areaH, cols, rows, tw, th)
            val cw = g[2]
            val ch = g[3]
            if (cw <= 0f || ch <= 0f) return null
            val cx = areaW * 0.5f
            val cy = areaH * 0.5f
            val zoom = zoomState.floatValue.coerceAtLeast(0.01f)
            val pan = panState.value
            val bx = cx + (pos.x - cx - pan.x) / zoom
            val by = cy + (pos.y - cy - pan.y) / zoom
            val bc = kotlin.math.floor(((bx - g[0]) / cw).toDouble()).toInt()
            val br = kotlin.math.floor(((by - g[1]) / ch).toDouble()).toInt()
            if (bc !in 0 until cols || br !in 0 until rows) return null
            if (requireBlock) {
                var inBlock = false
                for (p in layout.placements) {
                    val b = blocks.getOrNull(p.index) ?: continue
                    if (bc >= p.x && bc < p.x + b.cols && br >= p.y && br < p.y + b.rows) {
                        inBlock = true
                        break
                    }
                }
                if (!inBlock) return null
            }
            return intArrayOf(bc, br)
        }
        fun handleTap(pos: Offset) {
            val cell = cellAt(pos)
            if (cell == null) {
                currentOnOutside()
                return
            }
            val bc = cell[0]
            val br = cell[1]
            for (p in layout.placements) {
                val b = blocks.getOrNull(p.index) ?: continue
                if (bc >= p.x && bc < p.x + b.cols && br >= p.y && br < p.y + b.rows) {
                    val lc = bc - p.x
                    val lr = br - p.y
                    val id = (b.atlasRow + lr) * b.atlasCols + lc + 1
                    if (id > 0) currentOnPick(id, p.index)
                    return
                }
            }
        }
        fun buildStamp(rect: IntArray) {
            val bc0 = rect[0]
            val br0 = rect[1]
            val bc1 = rect[2]
            val br1 = rect[3]
            val sw = bc1 - bc0 + 1
            val sh = br1 - br0 + 1
            if (sw <= 0 || sh <= 0) return
            val ids = IntArray(sw * sh)
            var any = false
            for (p in layout.placements) {
                val b = blocks.getOrNull(p.index) ?: continue
                if (b.cols <= 0 || b.rows <= 0) continue
                for (r in 0 until b.rows) {
                    val mbr = p.y + r
                    if (mbr < br0 || mbr > br1) continue
                    for (c in 0 until b.cols) {
                        val mbc = p.x + c
                        if (mbc < bc0 || mbc > bc1) continue
                        val id = (b.atlasRow + r) * b.atlasCols + c + 1
                        if (id <= 0) continue
                        ids[(mbr - br0) * sw + (mbc - bc0)] = id
                        any = true
                    }
                }
            }
            if (!any) return
            currentOnStamp?.invoke(sw, sh, ids)
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            // 印章长按判定(仅合并集选取地块模式): 320ms 内抬手=点选; 超时=进入印章框选;
            // 期间明显滑动/第二指加入=按普通平移/缩放处理
            val stampStart = if (currentOnStamp != null) cellAt(down.position, requireBlock = true) else null
            var stamping = false
            var earlyMoved = false
            var earlyMulti = false
            var earlyCentroid: Offset? = null
            var earlyDist = 0f
            if (stampStart != null) {
                val early = withTimeoutOrNull(320) {
                    var res = 0
                    while (true) {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.isEmpty()) { res = 1; break }
                        if (pressed.size >= 2) {
                            earlyMulti = true
                            val p1 = pressed[0]
                            val p2 = pressed[1]
                            earlyCentroid = (p1.position + p2.position) * 0.5f
                            earlyDist = (p1.position - p2.position).getDistance().coerceAtLeast(1f)
                            res = 0
                            break
                        }
                        val ch = pressed[0]
                        if ((ch.position - down.position).getDistance() > slop) {
                            earlyMoved = true
                            earlyCentroid = ch.position
                            res = 0
                            break
                        }
                    }
                    res
                }
                if (early == 1) {
                    handleTap(down.position)
                    return@awaitEachGesture
                }
                stamping = early == null
            }
            if (stamping && stampStart != null) {
                // 长按成立: 在合并集内拖选印章矩形(松手生效, 跨块/空隙位置留 0)
                val c0 = stampStart[0]
                val r0 = stampStart[1]
                stampRect = intArrayOf(c0, r0, c0, r0)
                try {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            val rect = stampRect
                            stampRect = null
                            if (rect != null) buildStamp(rect)
                            return@awaitEachGesture
                        }
                        if (pressed.size >= 2) {
                            // 双指加入: 放弃本次印章框选
                            stampRect = null
                            waitForUpOrCancellation()
                            return@awaitEachGesture
                        }
                        val ch = pressed[0]
                        val cur = cellAt(ch.position)
                        if (cur != null) {
                            stampRect = intArrayOf(
                                minOf(c0, cur[0]), minOf(r0, cur[1]),
                                maxOf(c0, cur[0]), maxOf(r0, cur[1])
                            )
                        }
                        ch.consume()
                    }
                } finally {
                    stampRect = null
                }
            }
            var lastCentroid: Offset? = earlyCentroid ?: down.position
            var lastDist = earlyDist
            var multi = earlyMulti
            var dragged = earlyMoved || earlyMulti
            var moving = earlyMoved || earlyMulti
            while (true) {
                val ev = awaitPointerEvent()
                val pressed = ev.changes.filter { it.pressed }
                if (pressed.isEmpty()) {
                    if (!multi && !dragged && !moving) handleTap(down.position)
                    break
                }
                if (pressed.size >= 2) {
                    multi = true
                    dragged = true
                    moving = true
                    val p1 = pressed[0]
                    val p2 = pressed[1]
                    val c = (p1.position + p2.position) * 0.5f
                    val d = (p1.position - p2.position).getDistance().coerceAtLeast(1f)
                    val prevC = lastCentroid
                    if (lastDist > 0f && prevC != null) {
                        val oldZoom = zoomState.floatValue.coerceAtLeast(0.01f)
                        val newZoom = (oldZoom * (d / lastDist)).coerceIn(0.5f, 8f)
                        val realF = newZoom / oldZoom
                        val areaW = size.width.toFloat()
                        val areaH = size.height.toFloat()
                        val cx = areaW * 0.5f
                        val cy = areaH * 0.5f
                        val oldPan = panState.value
                        panState.value = Offset(
                            oldPan.x + (c.x - prevC.x) - (realF - 1f) * (prevC.x - cx - oldPan.x),
                            oldPan.y + (c.y - prevC.y) - (realF - 1f) * (prevC.y - cy - oldPan.y)
                        )
                        zoomState.floatValue = newZoom
                    }
                    lastDist = d
                    lastCentroid = c
                    ev.changes.forEach { it.consume() }
                } else {
                    val ch = pressed[0]
                    if (multi) {
                        // 双指→单指: 结束缩放, 从当前手指位置重新开始平移
                        multi = false
                        lastCentroid = ch.position
                        lastDist = 0f
                        ch.consume()
                        continue
                    }
                    val prev = lastCentroid
                    if (prev == null) {
                        lastCentroid = ch.position
                    } else {
                        val dx = ch.position.x - prev.x
                        val dy = ch.position.y - prev.y
                        if (!moving && (ch.position - down.position).getDistance() > slop) moving = true
                        if (moving) {
                            panState.value = Offset(panState.value.x + dx, panState.value.y + dy)
                            dragged = true
                            ch.consume()
                        }
                        lastCentroid = ch.position
                    }
                }
            }
        }
    }
    Box(modifier.clipToBounds()) {
        Canvas(Modifier.fillMaxSize().then(tapModifier)) {
            val areaW = size.width
            val areaH = size.height
            val g = mergeGeomInset(areaW, areaH, cols, rows, tw, th)
            val left = g[0]; val top = g[1]; val cw = g[2]; val ch = g[3]
            val bw = cw * cols
            val bh = ch * rows
            if (bw <= 0f || bh <= 0f) return@Canvas
            val zoom = zoomState.floatValue.coerceAtLeast(0.01f)
            val pan = panState.value
            val cx = areaW * 0.5f
            val cy = areaH * 0.5f
            fun sx(x: Float): Float = cx + pan.x + zoom * (x - cx)
            fun sy(y: Float): Float = cy + pan.y + zoom * (y - cy)
            // 每个源地块集整块贴到自己的矩形区域(左右拼接、不重叠)
            for (p in layout.placements) {
                val b = blocks.getOrNull(p.index) ?: continue
                if (b.w <= 0 || b.h <= 0) continue
                val dx = sx(left + p.x * cw)
                val dy = sy(top + p.y * ch)
                drawImage(
                    atlas,
                    srcOffset = IntOffset(b.x, b.y),
                    srcSize = IntSize(b.w, b.h),
                    dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()),
                    dstSize = IntSize(
                        (b.cols * cw * zoom).roundToInt().coerceAtLeast(1),
                        (b.rows * ch * zoom).roundToInt().coerceAtLeast(1)
                    ),
                    filterQuality = FilterQuality.None
                )
            }
            // 合并大板块统一地块格线(白色细线, 包含最后一行/列)
            val gridColor = Color.White.copy(alpha = 0.28f)
            val gridStroke = 0.7.dp.toPx().coerceAtLeast(1f)
            for (c in 0..cols) {
                val dx = sx(left + c * cw)
                drawLine(gridColor, Offset(dx, sy(top)), Offset(dx, sy(top + bh)), gridStroke)
            }
            for (r in 0..rows) {
                val dy = sy(top + r * ch)
                drawLine(gridColor, Offset(sx(left), dy), Offset(sx(left + bw), dy), gridStroke)
            }
            // 各地块集块的分界蓝框, 显示华容道式拼块区域
            val blockStroke = 1.dp.toPx().coerceAtLeast(1f)
            for (p in layout.placements) {
                val b = blocks.getOrNull(p.index) ?: continue
                val dx = sx(left + p.x * cw)
                val dy = sy(top + p.y * ch)
                drawRect(
                    Ep.Accent.copy(alpha = 0.72f),
                    Offset(dx, dy), Size(b.cols * cw * zoom, b.rows * ch * zoom),
                    style = Stroke(blockStroke)
                )
            }
            // 印章框选: 长按拖选的合并格矩形高亮
            stampRect?.let { sr ->
                val rx0 = sx(left + sr[0] * cw)
                val ry0 = sy(top + sr[1] * ch)
                val rx1 = sx(left + (sr[2] + 1) * cw)
                val ry1 = sy(top + (sr[3] + 1) * ch)
                if (rx1 > rx0 && ry1 > ry0) {
                    drawRect(Ep.Accent.copy(alpha = 0.22f), Offset(rx0, ry0), Size(rx1 - rx0, ry1 - ry0))
                    drawRect(Ep.Accent, Offset(rx0, ry0), Size(rx1 - rx0, ry1 - ry0),
                        style = Stroke(2.dp.toPx()))
                }
            }
            // 当前平铺对象的 13 块角色标记(外八/内四)叠加在合并集对应源地块上
            // 按角色实际瓦片 id 定位到源块内对应格子(自定义块按点击位置部署也能跟随)
            if (tilingObj != null && tilingRoleMask != 0) {
                val roles = MapHub.tilingRoleTileIds(tilingObj)
                val roleColors = longArrayOf(
                    0xFF43A047L,
                    0xFF2196F3L, 0xFF2196F3L, 0xFF2196F3L, 0xFF2196F3L,
                    0xFFFF9800L, 0xFFFF9800L, 0xFFFF9800L, 0xFFFF9800L,
                    0xFFE040FBL, 0xFFE040FBL, 0xFFE040FBL, 0xFFE040FBL
                )
                for (p in layout.placements) {
                    val b = blocks.getOrNull(p.index) ?: continue
                    val ids = MapHub.tilingBlockIds(b)
                    if (ids.size != tilingObj.tileIds.size || ids != tilingObj.tileIds) continue
                    for (role in 0 until 13) {
                        if ((tilingRoleMask and (1 shl role)) == 0) continue
                        val tid = roles.getOrElse(role) { 0 }
                        if (tid <= 0) continue
                        val local = ids.indexOf(tid)
                        if (local < 0) continue
                        val lc = local % b.cols
                        val lr = local / b.cols
                        if (lc >= b.cols || lr >= b.rows) continue
                        val rx = sx(left + (p.x + lc) * cw)
                        val ry = sy(top + (p.y + lr) * ch)
                        val rw = cw * zoom
                        val rh = ch * zoom
                        drawRect(Color(roleColors[role]).copy(alpha = 0.40f), Offset(rx, ry), Size(rw, rh))
                        val cs = minOf(cw, ch) * zoom
                        if (cs >= 11f) {
                            val ac = role % 4
                            val ar = role / 4
                            val side = (cs * 0.78f).roundToInt().coerceAtLeast(1)
                            val ix = (rx + rw * 0.5f - side * 0.5f).roundToInt()
                            val iy = (ry + rh * 0.5f - side * 0.5f).roundToInt()
                            drawImage(
                                markerIconImg,
                                srcOffset = IntOffset(ac * TilingMarkerIcons.CELL, ar * TilingMarkerIcons.CELL),
                                srcSize = IntSize(TilingMarkerIcons.CELL, TilingMarkerIcons.CELL),
                                dstOffset = IntOffset(ix, iy),
                                dstSize = IntSize(side, side),
                                filterQuality = FilterQuality.None
                            )
                        }
                    }
                }
            }
            // 地块属性模式: 显示拥有属性的地块并标记(全部属性地块/选中属性匹配的地块)
            if (propTiles.isNotEmpty()) {
                val propEdge = 1.5.dp.toPx().coerceAtLeast(1f)
                val propMarkStroke = 2.2.dp.toPx().coerceAtLeast(1.5f)
                val propNc = drawContext.canvas.nativeCanvas
                for (p in layout.placements) {
                    val b = blocks.getOrNull(p.index) ?: continue
                    for (r in 0 until b.rows) {
                        for (c in 0 until b.cols) {
                            val gid = (b.atlasRow + r) * b.atlasCols + c + 1
                            val tileProps = propTiles[gid] ?: continue
                            if (tileProps.isEmpty()) continue
                            val dx = sx(left + (p.x + c) * cw)
                            val dy = sy(top + (p.y + r) * ch)
                            val dw = cw * zoom
                            val dh = ch * zoom
                            if (dw <= 0f || dh <= 0f) continue
                            val marked = gid in propMarkedIds
                            val col = Color(propMarkerColor(tileProps))
                            if (marked) {
                                drawRect(col.copy(alpha = 0.30f), Offset(dx, dy), Size(dw, dh))
                                drawRect(col, Offset(dx, dy), Size(dw, dh), style = Stroke(propMarkStroke))
                            } else {
                                drawRect(col.copy(alpha = 0.80f), Offset(dx, dy), Size(dw, dh), style = Stroke(propEdge))
                            }
                            // 左上角属性色块标记
                            val dot = minOf(dw, dh) * 0.19f
                            if (dot >= 3f) {
                                drawRect(col, Offset(dx + 1f, dy + 1f), Size(dot, dot))
                            }
                            val cellPx = minOf(dw, dh)
                            if (cellPx >= 20f) {
                                val label = propCellLabel(tileProps, marked, propSelectedPair)
                                if (label.isNotEmpty()) {
                                    val fontPx = (cellPx * 0.26f)
                                        .coerceIn(2.5.dp.toPx(), 11.dp.toPx())
                                    autoFill.textSize = fontPx
                                    autoStroke.textSize = fontPx
                                    autoStroke.strokeWidth = (fontPx * 0.14f).coerceAtLeast(1.2f)
                                    val fm = autoFill.fontMetrics
                                    val baseOff = -(fm.ascent + fm.descent) * 0.5f
                                    val cx = dx + dw * 0.5f
                                    val cy = dy + dh * 0.62f
                                    propNc.drawText(label, cx, cy + baseOff, autoStroke)
                                    propNc.drawText(label, cx, cy + baseOff, autoFill)
                                }
                            }
                        }
                    }
                }
            }
            // 中心工具多选中的地块: 黄色描边高亮
            if (selectedCenterTiles.isNotEmpty()) {
                val selStroke = 2.dp.toPx().coerceAtLeast(1f)
                for (p in layout.placements) {
                    val b = blocks.getOrNull(p.index) ?: continue
                    for (r in 0 until b.rows) {
                        for (c in 0 until b.cols) {
                            val gid = (b.atlasRow + r) * b.atlasCols + c + 1
                            if (gid !in selectedCenterTiles) continue
                            drawRect(
                                Color(0xFFFFC107),
                                Offset(sx(left + (p.x + c) * cw), sy(top + (p.y + r) * ch)),
                                Size(cw * zoom, ch * zoom),
                                style = Stroke(selStroke)
                            )
                        }
                    }
                }
            }
            // 平铺对象中间地块: 白色 AUTO 标记(与其他地块集视图一致)
            val cellScreen = minOf(cw, ch) * zoom
            if (autoIds.isNotEmpty() && cellScreen > 2f) {
                val fontPx = (cellScreen * 0.30f)
                    .coerceIn(2.5.dp.toPx(), 14.dp.toPx())
                autoFill.textSize = fontPx
                autoStroke.textSize = fontPx
                autoStroke.strokeWidth = (fontPx * 0.14f).coerceAtLeast(1.2f)
                val fm = autoFill.fontMetrics
                val baseOff = -(fm.ascent + fm.descent) * 0.5f
                val nc = drawContext.canvas.nativeCanvas
                for (p in layout.placements) {
                    val b = blocks.getOrNull(p.index) ?: continue
                    for (r in 0 until b.rows) {
                        for (c in 0 until b.cols) {
                            val gid = (b.atlasRow + r) * b.atlasCols + c + 1
                            if (gid !in autoIds) continue
                            val tx = sx(left + (p.x + c) * cw) + cw * zoom * 0.5f
                            val ty = sy(top + (p.y + r) * ch) + ch * zoom * 0.5f
                            nc.drawText("AUTO", tx, ty + baseOff, autoStroke)
                            nc.drawText("AUTO", tx, ty + baseOff, autoFill)
                        }
                    }
                }
            }
            // 当前选中片: 黑底粗框 + 白框 + #id 标签
            val selZero = MapHub.selectedTile - 1
            if (selZero >= 0) {
                for (p in layout.placements) {
                    val b = blocks.getOrNull(p.index) ?: continue
                    val gr = selZero / b.atlasCols
                    val gc = selZero % b.atlasCols
                    if (gr >= b.atlasRow && gr < b.atlasRow + b.rows && gc in 0 until b.cols) {
                        val lr = gr - b.atlasRow
                        val lc = gc
                        val dx = sx(left + (p.x + lc) * cw)
                        val dy = sy(top + (p.y + lr) * ch)
                        val dw = cw * zoom
                        val dh = ch * zoom
                        drawRect(
                            Color.Black.copy(alpha = 0.85f),
                            Offset(dx, dy), Size(dw, dh),
                            style = Stroke(3.5.dp.toPx())
                        )
                        drawRect(
                            Color.White,
                            Offset(dx, dy), Size(dw, dh),
                            style = Stroke(2.dp.toPx())
                        )
                        val text = "#${MapHub.selectedTile}"
                        labelPaint.textSize = 9.sp.toPx()
                        val fm = labelPaint.fontMetrics
                        val padH = 3.dp.toPx()
                        val padV = 1.5.dp.toPx()
                        val labelW = labelPaint.measureText(text) + padH * 2f
                        val labelH = (fm.descent - fm.ascent) + padV * 2f
                        val edge = 4.dp.toPx()
                        val leftS = sx(left)
                        val rightS = sx(left + bw)
                        val topS = sy(top)
                        val bottomS = sy(top + bh)
                        var lx = dx + dw + edge
                        var ly = dy + dh - labelH
                        if (lx + labelW > rightS) lx = dx - labelW - edge
                        if (lx < leftS) lx = leftS
                        if (ly < topS) ly = topS
                        if (ly + labelH > bottomS) ly = (bottomS - labelH).coerceAtLeast(topS)
                        drawRect(
                            Color.Black.copy(alpha = 0.78f),
                            Offset(lx, ly), Size(labelW, labelH)
                        )
                        drawContext.canvas.nativeCanvas.drawText(
                            text, lx + padH, ly + padV - fm.ascent, labelPaint
                        )
                        break
                    }
                }
            }
            // 合并大板块外框
            drawRect(
                Ep.Accent,
                Offset(sx(left), sy(top)),
                Size(bw * zoom, bh * zoom),
                style = Stroke(1.5.dp.toPx())
            )
        }
    }
}



// 同像素类型地块: 在当前合并集候选中找出与参考地块像素完全一致的地块(全透明像素统一归一化为 0)
private fun samePixelTileIds(
    refId: Int,
    candidates: Set<Int>,
    bmp: android.graphics.Bitmap?,
    cols: Int,
    tw: Int,
    th: Int,
    margin: Int,
    spacing: Int,
): Set<Int> {
    if (bmp == null || cols <= 0 || tw <= 0 || th <= 0 || refId <= 0) return emptySet()
    val n = tw * th
    if (n <= 0) return emptySet()
    val stepX = tw + spacing.coerceAtLeast(0)
    val stepY = th + spacing.coerceAtLeast(0)
    val m = margin.coerceAtLeast(0)

    fun load(id: Int, out: IntArray): Boolean {
        val zero = id - 1
        if (zero < 0) return false
        val c = zero % cols
        val r = zero / cols
        val sx = m + c * stepX
        val sy = m + r * stepY
        if (sx < 0 || sy < 0 || sx + tw > bmp.width || sy + th > bmp.height) return false
        try {
            bmp.getPixels(out, 0, tw, sx, sy, tw, th)
        } catch (_: Throwable) {
            return false
        }
        for (i in out.indices) {
            if ((out[i] ushr 24) == 0) out[i] = 0
        }
        return true
    }

    val ref = IntArray(n)
    if (!load(refId, ref)) return emptySet()
    val buf = IntArray(n)
    val out = HashSet<Int>()
    for (id in candidates) {
        if (id <= 0) continue
        if (!load(id, buf)) continue
        if (buf.contentEquals(ref)) out.add(id)
    }
    return out
}

// ---- 合并集「地块属性」: 原版 TSX 地块属性(翻译/说明来自 RW 代码表)与标记 ----
private fun buildTilePropItems(
    allIds: Set<Int>,
    map: Map<Int, List<TsTileProp>>,
): List<TilePropListItem> {
    val merged = map.filter { (id, list) -> id in allIds && list.isNotEmpty() }
    val total = allIds.size
    val items = ArrayList<TilePropListItem>()
    // 全部属性地块(点击显示全部拥有 TSX 属性的地块)
    items.add(TilePropListItem(
        id = "props",
        name = i18n("全部属性地块"),
        count = merged.size,
        kind = TilePropCatalog.KIND_ALL_PROPS,
        code = "",
        description = i18n(
            "带 TSX 属性的地块",
            "Tiles with TSX properties",
            "Ubin dengan properti TSX"
        , "Плитки со свойствами TSX"),
        valueType = "",
    ))
    // 原版 TSX 的每个 property(name, value) 逐项列出, 按 代码表分类→代码表顺序→属性值 排序
    val pairCounts = LinkedHashMap<TsTileProp, Int>()
    for (id in allIds.sorted()) {
        val list = merged[id] ?: continue
        val seen = HashSet<TsTileProp>()
        for (p in list) {
            if (!seen.add(p)) continue
            pairCounts[p] = (pairCounts[p] ?: 0) + 1
        }
    }
    val sortedPairs = pairCounts.entries.sortedWith(
        compareBy(
            { TilePropCatalog.kindOf(it.key.name) },
            { TilePropCatalog.orderOf(it.key.name) },
            { it.key.name.lowercase() },
            { it.key.value.lowercase() }
        )
    )
    for ((p, n) in sortedPairs) {
        items.add(TilePropListItem(
            id = "prop:" + p.name + "\u0000" + p.value,
            name = TilePropCatalog.displayName(p.name, p.value),
            count = n,
            kind = TilePropCatalog.kindOf(p.name),
            code = TilePropCatalog.rawLine(p.name, p.value),
            description = TilePropCatalog.descriptionOf(p.name),
            valueType = TilePropCatalog.valueTypeOf(p.name),
        ))
    }
    items.add(TilePropListItem(
        id = "all",
        name = i18n("全部地块"),
        count = total,
        kind = TilePropCatalog.KIND_ALL_TILES,
        code = "",
        description = i18n("合并集全部地块", "All merged tiles", "Semua ubin gabungan", "Все объединенные плитки"),
        valueType = "",
    ))
    items.add(TilePropListItem(
        id = "none",
        name = i18n("无属性"),
        count = (total - merged.size).coerceAtLeast(0),
        kind = TilePropCatalog.KIND_NO_PROPS,
        code = "",
        description = i18n(
            "没有任何属性的地块",
            "Tiles without properties",
            "Ubin tanpa properti"
        , "Плитки без свойств"),
        valueType = "",
    ))
    return items
}

private fun propMarkerColor(props: List<TsTileProp>): Long {
    val kind = TilePropCatalog.kindOf(props.firstOrNull()?.name ?: "")
    return when (kind) {
        TilePropCatalog.KIND_TERRAIN -> 0xFFF0883EL
        TilePropCatalog.KIND_RESOURCE -> 0xFF4CC9F0L
        TilePropCatalog.KIND_UNIT -> 0xFFBC8CFFL
        else -> 0xFF8FA3BFL
    }
}

private fun propCellLabel(
    props: List<TsTileProp>,
    marked: Boolean,
    selected: TsTileProp?,
): String {
    if (props.isEmpty()) return ""
    if (marked && selected != null &&
        props.any { it.name == selected.name && it.value == selected.value }) {
        return TilePropCatalog.shortLabel(selected.name, selected.value).take(12)
    }
    val preferred = props.firstOrNull {
        it.name.equals("unit", ignoreCase = true) || it.name.equals("customUnit", ignoreCase = true)
    } ?: props.firstOrNull { it.value.isNotBlank() } ?: props.first()
    return TilePropCatalog.shortLabel(preferred.name, preferred.value).take(12)
}

/**
 * 地面面板「当前地块」属性条: 显示当前选中地块(MapHub.selectedTile)的编号与全部属性
 * (原版 TSX 属性 + 自定义属性合并), 每项显示 `name=value`(value 为空只显示 name).
 * - 没有属性显示「无属性」; 未选中地块显示「未选中地块」(点按无动作, 但不会误关总览).
 * - 单行贴边, 属性多时横向滚动; 点按打开单地块属性弹窗查看/编辑.
 * - 状态直接读 MapHub.selectedTile / tsTileProps / tsCustomTileProps,
 *   换选中地块(右侧栏/聚焦视图点选/单位地块)或保存属性后实时刷新.
 */
@Composable
private fun CurrentTilePropBar(onOpen: (Int) -> Unit) {
    val tid = MapHub.selectedTile
    val orig = MapHub.tsTileProps
    val custom = MapHub.tsCustomTileProps
    val props = remember(orig, custom, tid) {
        if (tid <= 0) emptyList() else TileTsProps.combined(orig[tid], custom[tid])
    }
    val scroll = rememberScrollState()
    // 换地块时回到条首, 不停留在上一个地块的滚动位置
    LaunchedEffect(tid) { scroll.scrollTo(0) }
    val enabled = tid > 0
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 6.dp)
            .heightIn(min = 18.dp)
            // 实色底(不透底): 半透明会让后面的地图/标签栏文字透出来, 看起来花
            .background(Ep.Panel, RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            // 始终吃点击: 避免点属性条空白处误关总览
            .epClickable(interactionSource = null, indication = null) { onOpen(tid) }
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (enabled)
                i18n("当前地块 #$tid", "Tile #$tid", "Ubin #$tid", "Плитка #$tid")
            else
                i18n("未选中地块", "No tile selected", "Belum ada ubin dipilih", "Плитка не выбрана"),
            color = if (enabled) Ep.Accent else Ep.Sub,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1, softWrap = false
        )
        if (enabled) {
            Spacer(Modifier.width(6.dp))
            Row(
                Modifier.weight(1f).horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (props.isEmpty()) {
                    Text(
                        i18n("无属性", "No properties", "Tanpa properti", "Нет свойств"),
                        color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1, softWrap = false
                    )
                } else {
                    props.forEach { p ->
                        Text(
                            if (p.value.isBlank()) p.name else "${p.name}=${p.value}",
                            color = Ep.Text, fontSize = 8.5.sp, maxLines = 1, softWrap = false
                        )
                    }
                }
            }
        }
    }
}

/** 合并集「选取地块」左下角按钮: 选取整个(把整个合并集当印章用). */
@Composable
private fun MergeSelectAllButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(36.dp)
            .epButtonSurface(Ep.Panel.copy(alpha = 0.88f), RoundedCornerShape(6.dp), 8.dp)
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Canvas(Modifier.size(17.dp)) {
                val u = size.minDimension / 24f
                val sw = 1.9f * u
                val tint = Ep.Text
                fun o(x: Float, y: Float) = Offset(x * u, y * u)
                fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
                    drawLine(tint, o(x1, y1), o(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)
                }
                line(4f, 9.6f, 4f, 4f)
                line(4f, 4f, 9.6f, 4f)
                line(14.4f, 4f, 20f, 4f)
                line(20f, 4f, 20f, 9.6f)
                line(4f, 14.4f, 4f, 20f)
                line(4f, 20f, 9.6f, 20f)
                line(14.4f, 20f, 20f, 20f)
                line(20f, 20f, 20f, 14.4f)
                for (gy in 0..2) {
                    for (gx in 0..2) {
                        drawRect(
                            tint,
                            topLeft = o(8.4f + gx * 2.7f, 8.4f + gy * 2.7f),
                            size = Size(2.1f * u, 2.1f * u)
                        )
                    }
                }
            }
            Text(
                i18n("选取整个", "Select all", "Pilih semua", "Выбрать все"),
                color = Ep.Text, fontSize = 10.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, softWrap = false
            )
        }
    }
}

/** 合并集页的平铺工具按钮(外八/内四/平铺对象): 扁平胶囊 + 图标 + 选中高亮, 放在屏幕底部导航栏上方. */
@Composable
private fun MergeToolBtn(label: String, icon: Int, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(36.dp)
            .epButtonSurface(
                if (active) Ep.HighlightSel else Ep.Panel.copy(alpha = 0.88f),
                RoundedCornerShape(6.dp), 6.dp
            )
            .border(
                1.dp,
                if (active) Ep.HighlightSel else Ep.Line,
                RoundedCornerShape(6.dp)
            )
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon > 0) SubIcon(icon, if (active) Color.Black else Ep.Text, size = 17.dp)
            Text(
                label,
                color = if (active) Color.Black else Ep.Text,
                fontSize = 10.sp,
                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1, softWrap = false
            )
        }
    }
}

/** 顶部「地块集 / 组装块」切换按钮的一段: 当前显示高亮, 点击切换视图并保持各自状态. */
@Composable
private fun ViewSwitchSeg(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(22.dp)
            .background(if (selected) Ep.HighlightSel else Color.Transparent, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Color.Black else Ep.Text,
            fontSize = 9.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1, softWrap = false
        )
    }
}

/**
 * 二级面板切换「地面面板 / 加载单位面板」的一段.
 * 与 [ViewSwitchSeg] 同规格: 段高 22dp / 文字 10sp / 横向 padding 8dp / 圆角 3dp / 选中 Ep.HighlightSel 黑字,
 * 外框 26dp 高(见标题第二行), 清晰可点、不会被裁切.
 */
@Composable
private fun UnitPanelSeg(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(22.dp)
            .background(if (selected) Ep.HighlightSel else Color.Transparent, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Color.Black else Ep.Text,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1, softWrap = false
        )
    }
}

/** 底部条上的悬浮胶囊按钮: 半透明面板 + 1dp 细边, 64×36dp, 无阴影/渐变. */
@Composable
private fun OverviewToolBtn(
    label: String,
    icon: Int,
    selected: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val accent = when {
        !selected -> Ep.Line
        danger -> Ep.DangerSoft
        else -> Ep.Accent
    }
    val tint = if (selected) accent else Color.White
    Box(
        Modifier.size(width = 92.dp, height = 36.dp)
            .epButtonSurface(
                if (selected) (if (danger) Ep.DangerSoft else Ep.Accent).copy(alpha = 0.16f)
                else Ep.Panel.copy(alpha = 0.88f),
                RoundedCornerShape(6.dp), 7.dp
            )
            .border(1.dp, accent, RoundedCornerShape(6.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EpIcon(icon, tint, size = 14.dp)
            Spacer(Modifier.width(4.dp))
            Text(
                label,
                color = if (selected && danger) Ep.DangerSoft else Ep.Text,
                fontSize = 9.sp, maxLines = 1, softWrap = false
            )
        }
    }
}

/**
 * 按帧插值进度(0..1): 用 withFrameNanos 自己驱动, 不依赖系统动画缩放.
 * 设备 animator_duration_scale=0 时 Animatable/animateFloatAsState 会瞬间跳到终点, 这里仍逐帧播放.
 */
private suspend fun animateProgress(
    from: Float,
    to: Float,
    durationMs: Int,
    easing: (Float) -> Float = { it },
    set: (Float) -> Unit
) {
    val start = withFrameNanos { it }
    while (true) {
        val now = withFrameNanos { it }
        val t = ((now - start) / 1_000_000f / durationMs.toFloat()).coerceIn(0f, 1f)
        val e = easing(t).coerceIn(0f, 1f)
        set(from + (to - from) * e)
        if (t >= 1f) break
    }
}

/**
 * 单个组装地块集块: 与地块集总览里的 TilesetBlockView 同款视觉
 * (透明叠在黑遮罩上, 名称由外层块网格显示, Ep.Accent 蓝框, 白色细格线, 选中片高亮).
 * interactive=true 时点非空格块选用该地块; grid 为稀疏快照 [w,h,count, idx,id,...].
 */
@Composable
private fun AssembledBlockView(
    grid: IntArray,
    atlas: ImageBitmap?,
    tsCols: Int,
    tileW: Int,
    tileH: Int,
    margin: Int,
    spacing: Int,
    interactive: Boolean,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    zoom: Float = 1f,
    pan: Offset = Offset.Zero,
) {
    val w = grid.getOrNull(0) ?: 1
    val h = grid.getOrNull(1) ?: 1
    if (w <= 0 || h <= 0) return
    val count = grid.getOrNull(2)?.coerceIn(0, ((grid.size - 3) / 2).coerceAtLeast(0)) ?: 0
    val tw = tileW.coerceAtLeast(1)
    val th = tileH.coerceAtLeast(1)
    // 显示用内容包围盒: 只显示放置了地块的区域(与合并集紧凑拼块观感一致), 原始网格尺寸不变
    var bx0 = w; var by0 = h; var bx1 = -1; var by1 = -1
    for (k in 0 until count) {
        val idx = grid[3 + k * 2]
        val id = grid[4 + k * 2]
        if (id <= 0 || idx < 0 || idx >= w * h) continue
        val c = idx % w
        val r = idx / w
        if (c < bx0) bx0 = c
        if (c > bx1) bx1 = c
        if (r < by0) by0 = r
        if (r > by1) by1 = r
    }
    val hasBox = bx1 >= bx0 && by1 >= by0
    val vw = if (hasBox) bx1 - bx0 + 1 else w
    val vh = if (hasBox) by1 - by0 + 1 else h
    val ox = if (hasBox) bx0 else 0
    val oy = if (hasBox) by0 else 0
    val tapModifier = if (interactive) {
        Modifier.pointerInput(grid, w, h, count, atlas, tsCols, vw, vh, ox, oy) {
            detectTapGestures { pos ->
                if (count <= 0) return@detectTapGestures
                val g = assembledTilesetGeom(size.width.toFloat(), size.height.toFloat(), vw, vh, tw, th)
                val c = ((pos.x - g[0]) / g[2]).toInt()
                val r = ((pos.y - g[1]) / g[3]).toInt()
                if (c in 0 until vw && r in 0 until vh) {
                    val idx = (r + oy) * w + (c + ox)
                    for (k in 0 until count) {
                        if (grid[3 + k * 2] == idx) {
                            val id = grid[4 + k * 2]
                            if (id > 0) onPick(id)
                            break
                        }
                    }
                }
            }
        }
    } else Modifier
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().padding(2.dp).then(tapModifier)) {
            val g = assembledTilesetGeom(size.width, size.height, vw, vh, tw, th)
            val centerX = size.width * 0.5f
            val centerY = size.height * 0.5f
            val z = zoom.coerceAtLeast(0.01f)
            val cw = g[2] * z
            val ch = g[3] * z
            val left = centerX + pan.x + z * (g[0] - centerX)
            val top = centerY + pan.y + z * (g[1] - centerY)
            val bw = cw * vw; val bh = ch * vh
            if (bw <= 0f || bh <= 0f) return@Canvas
            // 只画屏内可见的格子, 放大/平移时不浪费绘制
            val areaW = size.width
            val areaH = size.height
            val visC0 = kotlin.math.floor(((0f - left) / cw).toDouble()).toInt().coerceIn(0, vw)
            val visC1 = kotlin.math.floor(((areaW - left) / cw).toDouble()).toInt().coerceIn(-1, vw - 1)
            val visR0 = kotlin.math.floor(((0f - top) / ch).toDouble()).toInt().coerceIn(0, vh)
            val visR1 = kotlin.math.floor(((areaH - top) / ch).toDouble()).toInt().coerceIn(-1, vh - 1)
            if (atlas != null && tsCols > 0 && count > 0) {
                val stepX = (tw + spacing).coerceAtLeast(1)
                val stepY = (th + spacing).coerceAtLeast(1)
                val dw = cw.roundToInt().coerceAtLeast(1)
                val dh = ch.roundToInt().coerceAtLeast(1)
                for (k in 0 until count) {
                    val idx = grid[3 + k * 2]
                    val id = grid[4 + k * 2]
                    if (idx < 0 || idx >= w * h || id <= 0) continue
                    val cx = idx % w - ox
                    val cy = idx / w - oy
                    if (cx < 0 || cy < 0 || cx >= vw || cy >= vh) continue
                    if (cx < visC0 || cx > visC1 || cy < visR0 || cy > visR1) continue
                    val zero = id - 1
                    val sc = zero % tsCols
                    val sr = zero / tsCols
                    val sx = margin + sc * stepX
                    val sy = margin + sr * stepY
                    if (sx < 0 || sy < 0 || sx + tw > atlas.width || sy + th > atlas.height) continue
                    drawImage(
                        image = atlas,
                        srcOffset = IntOffset(sx, sy),
                        srcSize = IntSize(tw, th),
                        dstOffset = IntOffset(
                            (left + cx * cw).roundToInt(),
                            (top + cy * ch).roundToInt()
                        ),
                        dstSize = IntSize(dw, dh),
                        filterQuality = FilterQuality.None
                    )
                }
            }
            // 地块格线(白色 0.28 细线, 同地块集总览): 格子足够大才画, 大网格缩略时白线不盖住地块
            val gridStroke = 0.7.dp.toPx().coerceAtLeast(1f)
            if (cw >= 10f && ch >= 10f && vw + vh <= 1024) {
                val gridColor = Color.White.copy(alpha = 0.28f)
                for (c in visC0..minOf(visC1 + 1, vw)) {
                    val dx = left + c * cw
                    drawLine(gridColor, Offset(dx, maxOf(top, 0f)), Offset(dx, minOf(top + bh, areaH)), gridStroke)
                }
                for (r in visR0..minOf(visR1 + 1, vh)) {
                    val dy = top + r * ch
                    drawLine(gridColor, Offset(maxOf(left, 0f), dy), Offset(minOf(left + bw, areaW), dy), gridStroke)
                }
            }
            // 选中片高亮(黑底粗框 + 2dp 白框): 格子够大才画
            if (count > 0 && cw >= 10f && ch >= 10f) {
                for (k in 0 until count) {
                    val idx = grid[3 + k * 2]
                    val id = grid[4 + k * 2]
                    if (id != MapHub.selectedTile) continue
                    if (idx < 0 || idx >= w * h) continue
                    val cx = idx % w - ox
                    val cy = idx / w - oy
                    if (cx < 0 || cy < 0 || cx >= vw || cy >= vh) continue
                    val sx0 = left + cx * cw
                    val sy0 = top + cy * ch
                    drawRect(
                        Color.Black.copy(alpha = 0.85f),
                        topLeft = Offset(sx0, sy0), size = Size(cw, ch),
                        style = Stroke(3.5.dp.toPx())
                    )
                    drawRect(
                        Color.White,
                        topLeft = Offset(sx0, sy0), size = Size(cw, ch),
                        style = Stroke(2.dp.toPx())
                    )
                    break
                }
            }
            // 块外框: Ep.Accent 蓝框
            drawRect(
                Ep.Accent,
                topLeft = Offset(left, top),
                size = Size(bw, bh),
                style = Stroke(1.5.dp.toPx())
            )
        }
    }
}

/**
 * 组装块放大查看: 与合并集同款全幅 Canvas 显示(3% 边距 fit + 双指缩放/单指平移 + 细格线/蓝框).
 * 轻点瓦片选用并关闭总览, 点块外空白返回组装块列表.
 */
@Composable
private fun AssembledFocusView(
    viewKey: Int,
    grid: IntArray,
    atlas: ImageBitmap?,
    tsCols: Int,
    tileW: Int,
    tileH: Int,
    margin: Int,
    spacing: Int,
    onPick: (Int) -> Unit,
    onExit: () -> Unit,
    /** 组装块印章回调: (网格 c0, r0, c1, r1, 宽, 高, 显示用合并 ids). */
    onStampPicked: ((Int, Int, Int, Int, Int, Int, IntArray) -> Unit)? = null,
    onCellPick: ((Int, Int, Int) -> Unit)? = null,
    tilingObj: TilingObject? = null,
    tilingRoleMask: Int = 0,
    selectedCenterTiles: Set<Int> = emptySet(),
    modifier: Modifier = Modifier,
) {
    val gw = (grid.getOrNull(0) ?: 1).coerceAtLeast(1)
    val gh = (grid.getOrNull(1) ?: 1).coerceAtLeast(1)
    val count = grid.getOrNull(2)?.coerceIn(0, ((grid.size - 3) / 2).coerceAtLeast(0)) ?: 0
    val tw = tileW.coerceAtLeast(1)
    val th = tileH.coerceAtLeast(1)
    // 显示用内容包围盒: 只显示放置了地块的区域(与合并集紧凑拼块观感一致), 原始网格尺寸不变
    var bx0 = gw; var by0 = gh; var bx1 = -1; var by1 = -1
    for (k in 0 until count) {
        val idx = grid[3 + k * 2]
        val id = grid[4 + k * 2]
        if (id <= 0 || idx < 0 || idx >= gw * gh) continue
        val c = idx % gw
        val r = idx / gw
        if (c < bx0) bx0 = c
        if (c > bx1) bx1 = c
        if (r < by0) by0 = r
        if (r > by1) by1 = r
    }
    val hasBox = bx1 >= bx0 && by1 >= by0
    val vw = if (hasBox) bx1 - bx0 + 1 else gw
    val vh = if (hasBox) by1 - by0 + 1 else gh
    val ox = if (hasBox) bx0 else 0
    val oy = if (hasBox) by0 else 0
    val savedView = remember(viewKey) { TilesetOverviewHub.asmViewById[viewKey] }
    val zoomState = remember(viewKey) { mutableFloatStateOf(savedView?.getOrNull(0) ?: 1f) }
    val panState = remember(viewKey) {
        mutableStateOf(Offset(savedView?.getOrNull(1) ?: 0f, savedView?.getOrNull(2) ?: 0f))
    }
    LaunchedEffect(zoomState.floatValue, panState.value) {
        TilesetOverviewHub.asmViewById[viewKey] = floatArrayOf(
            zoomState.floatValue, panState.value.x, panState.value.y
        )
    }
    val currentOnPick by rememberUpdatedState(onPick)
    val currentOnExit by rememberUpdatedState(onExit)
    val currentOnStamp by rememberUpdatedState(onStampPicked)
    val currentOnCellPick by rememberUpdatedState(onCellPick)
    val markerIconImg = remember { TilingMarkerIcons.buildAtlas().asImageBitmap() }
    var stampRect by remember { mutableStateOf<IntArray?>(null) }
    val tapModifier = Modifier.pointerInput(grid, atlas, tsCols, gw, gh, count) {
        fun cellAt(pos: Offset): IntArray? {
            val areaW = size.width.toFloat()
            val areaH = size.height.toFloat()
            if (areaW <= 0f || areaH <= 0f) return null
            val g = mergeGeomInset(areaW, areaH, vw, vh, tw, th)
            val cw = g[2]
            val ch = g[3]
            if (cw <= 0f || ch <= 0f) return null
            val cx = areaW * 0.5f
            val cy = areaH * 0.5f
            val zoom = zoomState.floatValue.coerceAtLeast(0.01f)
            val pan = panState.value
            val bx = cx + (pos.x - cx - pan.x) / zoom
            val by = cy + (pos.y - cy - pan.y) / zoom
            val c = kotlin.math.floor(((bx - g[0]) / cw).toDouble()).toInt()
            val r = kotlin.math.floor(((by - g[1]) / ch).toDouble()).toInt()
            if (c !in 0 until vw || r !in 0 until vh) return null
            return intArrayOf(c, r)
        }
        fun handleTap(pos: Offset) {
            val cell = cellAt(pos)
            if (cell == null) {
                currentOnExit()
                return
            }
            if (count <= 0) return
            val idx = (cell[1] + oy) * gw + (cell[0] + ox)
            for (k in 0 until count) {
                if (grid[3 + k * 2] == idx) {
                    val id = grid[4 + k * 2]
                    if (id > 0) {
                        val cb = currentOnCellPick
                        if (cb != null) cb(id, cell[0] + ox, cell[1] + oy)
                        else currentOnPick(id)
                    }
                    break
                }
            }
        }
        fun buildStamp(c0: Int, r0: Int, c1: Int, r1: Int) {
            val sw = c1 - c0 + 1
            val sh = r1 - r0 + 1
            if (sw <= 0 || sh <= 0) return
            val ids = IntArray(sw * sh)
            var any = false
            for (k in 0 until count) {
                val idx = grid[3 + k * 2]
                val id = grid[4 + k * 2]
                if (id <= 0 || idx < 0 || idx >= gw * gh) continue
                val c = idx % gw
                val r = idx / gw
                if (c < c0 || c > c1 || r < r0 || r > r1) continue
                ids[(r - r0) * sw + (c - c0)] = id
                any = true
            }
            if (any) currentOnStamp?.invoke(c0, r0, c1, r1, sw, sh, ids)
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            // 印章长按判定: 320ms 内抬手=点选; 超时=进入印章框选; 期间明显滑动/第二指加入=按普通平移/缩放处理
            val stampStart = if (currentOnStamp != null) cellAt(down.position) else null
            var stamping = false
            var earlyMoved = false
            var earlyMulti = false
            var earlyCentroid: Offset? = null
            var earlyDist = 0f
            if (stampStart != null) {
                val early = withTimeoutOrNull(320) {
                    var res = 0
                    while (true) {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.isEmpty()) { res = 1; break }
                        if (pressed.size >= 2) {
                            earlyMulti = true
                            val p1 = pressed[0]
                            val p2 = pressed[1]
                            earlyCentroid = (p1.position + p2.position) * 0.5f
                            earlyDist = (p1.position - p2.position).getDistance().coerceAtLeast(1f)
                            res = 0
                            break
                        }
                        val ch = pressed[0]
                        if ((ch.position - down.position).getDistance() > slop) {
                            earlyMoved = true
                            earlyCentroid = ch.position
                            res = 0
                            break
                        }
                    }
                    res
                }
                if (early == 1) {
                    handleTap(down.position)
                    return@awaitEachGesture
                }
                stamping = early == null
            }
            if (stamping && stampStart != null) {
                val gc0 = stampStart[0] + ox
                val gr0 = stampStart[1] + oy
                stampRect = intArrayOf(gc0, gr0, gc0, gr0)
                try {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            val rect = stampRect
                            stampRect = null
                            if (rect != null) buildStamp(rect[0], rect[1], rect[2], rect[3])
                            return@awaitEachGesture
                        }
                        if (pressed.size >= 2) {
                            stampRect = null
                            waitForUpOrCancellation()
                            return@awaitEachGesture
                        }
                        val ch = pressed[0]
                        val cur = cellAt(ch.position)
                        if (cur != null) {
                            val gc = cur[0] + ox
                            val gr = cur[1] + oy
                            stampRect = intArrayOf(
                                minOf(gc0, gc), minOf(gr0, gr),
                                maxOf(gc0, gc), maxOf(gr0, gr)
                            )
                        }
                        ch.consume()
                    }
                } finally {
                    stampRect = null
                }
            }
            var lastCentroid: Offset? = earlyCentroid ?: down.position
            var lastDist = earlyDist
            var multi = earlyMulti
            var dragged = earlyMoved || earlyMulti
            var moving = earlyMoved || earlyMulti
            while (true) {
                val ev = awaitPointerEvent()
                val pressed = ev.changes.filter { it.pressed }
                if (pressed.isEmpty()) {
                    if (!multi && !dragged && !moving) handleTap(down.position)
                    break
                }
                if (pressed.size >= 2) {
                    multi = true
                    dragged = true
                    moving = true
                    val p1 = pressed[0]
                    val p2 = pressed[1]
                    val c = (p1.position + p2.position) * 0.5f
                    val d = (p1.position - p2.position).getDistance().coerceAtLeast(1f)
                    val prevC = lastCentroid
                    if (lastDist > 0f && prevC != null) {
                        val oldZoom = zoomState.floatValue.coerceAtLeast(0.01f)
                        val newZoom = (oldZoom * (d / lastDist)).coerceIn(0.5f, 16f)
                        val realF = newZoom / oldZoom
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f
                        val oldPan = panState.value
                        panState.value = Offset(
                            oldPan.x + (c.x - prevC.x) - (realF - 1f) * (prevC.x - cx - oldPan.x),
                            oldPan.y + (c.y - prevC.y) - (realF - 1f) * (prevC.y - cy - oldPan.y)
                        )
                        zoomState.floatValue = newZoom
                    }
                    lastDist = d
                    lastCentroid = c
                    ev.changes.forEach { it.consume() }
                } else {
                    val ch = pressed[0]
                    if (multi) {
                        multi = false
                        lastCentroid = ch.position
                        lastDist = 0f
                        ch.consume()
                        continue
                    }
                    val prev = lastCentroid
                    if (prev == null) {
                        lastCentroid = ch.position
                    } else {
                        val dx = ch.position.x - prev.x
                        val dy = ch.position.y - prev.y
                        if (!moving && (ch.position - down.position).getDistance() > slop) moving = true
                        if (moving) {
                            panState.value = Offset(panState.value.x + dx, panState.value.y + dy)
                            dragged = true
                            ch.consume()
                        }
                        lastCentroid = ch.position
                    }
                }
            }
        }
    }
    Box(modifier.clipToBounds()) {
        Canvas(Modifier.fillMaxSize().then(tapModifier)) {
            val areaW = size.width
            val areaH = size.height
            val g = mergeGeomInset(areaW, areaH, vw, vh, tw, th)
            val cw0 = g[2]
            val ch0 = g[3]
            if (cw0 <= 0f || ch0 <= 0f) return@Canvas
            val zoom = zoomState.floatValue.coerceAtLeast(0.01f)
            val pan = panState.value
            val cx0 = areaW * 0.5f
            val cy0 = areaH * 0.5f
            val cw = cw0 * zoom
            val ch = ch0 * zoom
            val left = cx0 + pan.x + zoom * (g[0] - cx0)
            val top = cy0 + pan.y + zoom * (g[1] - cy0)
            val bw = cw * vw
            val bh = ch * vh
            if (bw <= 0f || bh <= 0f) return@Canvas
            val visC0 = kotlin.math.floor(((0f - left) / cw).toDouble()).toInt().coerceIn(0, vw)
            val visC1 = kotlin.math.floor(((areaW - left) / cw).toDouble()).toInt().coerceIn(-1, vw - 1)
            val visR0 = kotlin.math.floor(((0f - top) / ch).toDouble()).toInt().coerceIn(0, vh)
            val visR1 = kotlin.math.floor(((areaH - top) / ch).toDouble()).toInt().coerceIn(-1, vh - 1)
            if (atlas != null && tsCols > 0 && count > 0) {
                val stepX = (tw + spacing).coerceAtLeast(1)
                val stepY = (th + spacing).coerceAtLeast(1)
                val dw = cw.roundToInt().coerceAtLeast(1)
                val dh = ch.roundToInt().coerceAtLeast(1)
                for (k in 0 until count) {
                    val idx = grid[3 + k * 2]
                    val id = grid[4 + k * 2]
                    if (idx < 0 || idx >= gw * gh || id <= 0) continue
                    val c = idx % gw - ox
                    val r = idx / gw - oy
                    if (c < 0 || r < 0 || c >= vw || r >= vh) continue
                    if (c < visC0 || c > visC1 || r < visR0 || r > visR1) continue
                    val zero = id - 1
                    val sc = zero % tsCols
                    val sr = zero / tsCols
                    val sx = margin + sc * stepX
                    val sy = margin + sr * stepY
                    if (sx < 0 || sy < 0 || sx + tw > atlas.width || sy + th > atlas.height) continue
                    drawImage(
                        image = atlas,
                        srcOffset = IntOffset(sx, sy),
                        srcSize = IntSize(tw, th),
                        dstOffset = IntOffset(
                            (left + c * cw).roundToInt(),
                            (top + r * ch).roundToInt()
                        ),
                        dstSize = IntSize(dw, dh),
                        filterQuality = FilterQuality.None
                    )
                }
            }
            // 格线(同合并集: 白色 0.28 细线): 格子够大才画, 只画可见范围
            val gridStroke = 0.7.dp.toPx().coerceAtLeast(1f)
            if (cw >= 10f && ch >= 10f && vw + vh <= 1024) {
                val gridColor = Color.White.copy(alpha = 0.28f)
                for (c in visC0..minOf(visC1 + 1, vw)) {
                    val dx = left + c * cw
                    drawLine(gridColor, Offset(dx, maxOf(top, 0f)), Offset(dx, minOf(top + bh, areaH)), gridStroke)
                }
                for (r in visR0..minOf(visR1 + 1, vh)) {
                    val dy = top + r * ch
                    drawLine(gridColor, Offset(maxOf(left, 0f), dy), Offset(minOf(left + bw, areaW), dy), gridStroke)
                }
            }
            // 选中片高亮: 格子够大才画
            if (count > 0 && cw >= 10f && ch >= 10f) {
                for (k in 0 until count) {
                    val idx = grid[3 + k * 2]
                    val id = grid[4 + k * 2]
                    if (id != MapHub.selectedTile) continue
                    if (idx < 0 || idx >= gw * gh) continue
                    val c = idx % gw - ox
                    val r = idx / gw - oy
                    if (c < 0 || r < 0 || c >= vw || r >= vh) continue
                    val sx0 = left + c * cw
                    val sy0 = top + r * ch
                    drawRect(
                        Color.Black.copy(alpha = 0.85f),
                        topLeft = Offset(sx0, sy0), size = Size(cw, ch),
                        style = Stroke(3.5.dp.toPx())
                    )
                    drawRect(
                        Color.White,
                        topLeft = Offset(sx0, sy0), size = Size(cw, ch),
                        style = Stroke(2.dp.toPx())
                    )
                    break
                }
            }
            // 中心工具多选中的地块: 黄色描边高亮
            if (selectedCenterTiles.isNotEmpty()) {
                val selStroke = 2.dp.toPx().coerceAtLeast(1f)
                for (k in 0 until count) {
                    val idx = grid[3 + k * 2]
                    val id = grid[4 + k * 2]
                    if (id <= 0 || id !in selectedCenterTiles) continue
                    if (idx < 0 || idx >= gw * gh) continue
                    val c = idx % gw - ox
                    val r = idx / gw - oy
                    if (c < 0 || r < 0 || c >= vw || r >= vh) continue
                    if (c < visC0 || c > visC1 || r < visR0 || r > visR1) continue
                    drawRect(
                        Color(0xFFFFC107),
                        Offset(left + c * cw, top + r * ch),
                        Size(cw, ch),
                        style = Stroke(selStroke)
                    )
                }
            }
            // 平铺编辑角色标记(仅绑定当前组装块创建集的对象)
            if (tilingObj != null && tilingRoleMask != 0 &&
                tilingObj.gridCols == gw && tilingObj.gridRows == gh &&
                tilingObj.assembledSetId == viewKey && tilingObj.roleCells.size == 13
            ) {
                val roleColors = longArrayOf(
                    0xFF43A047L,
                    0xFF2196F3L, 0xFF2196F3L, 0xFF2196F3L, 0xFF2196F3L,
                    0xFFFF9800L, 0xFFFF9800L, 0xFFFF9800L, 0xFFFF9800L,
                    0xFFE040FBL, 0xFFE040FBL, 0xFFE040FBL, 0xFFE040FBL
                )
                val roles = MapHub.tilingRoleTileIds(tilingObj)
                for (role in 0..12) {
                    if ((tilingRoleMask and (1 shl role)) == 0) continue
                    if (roles.getOrElse(role) { 0 } <= 0) continue
                    val cellIdx = tilingObj.roleCells[role]
                    if (cellIdx < 0 || cellIdx >= gw * gh) continue
                    val c = cellIdx % gw - ox
                    val r = cellIdx / gw - oy
                    if (c < 0 || r < 0 || c >= vw || r >= vh) continue
                    if (c < visC0 || c > visC1 || r < visR0 || r > visR1) continue
                    val rx = left + c * cw
                    val ry = top + r * ch
                    drawRect(Color(roleColors[role]).copy(alpha = 0.40f), Offset(rx, ry), Size(cw, ch))
                    val cs = minOf(cw, ch)
                    if (cs >= 11f) {
                        val ac = role % 4
                        val ar = role / 4
                        val side = (cs * 0.78f).roundToInt().coerceAtLeast(1)
                        val ix = (rx + cw * 0.5f - side * 0.5f).roundToInt()
                        val iy = (ry + ch * 0.5f - side * 0.5f).roundToInt()
                        drawImage(
                            markerIconImg,
                            srcOffset = IntOffset(ac * TilingMarkerIcons.CELL, ar * TilingMarkerIcons.CELL),
                            srcSize = IntSize(TilingMarkerIcons.CELL, TilingMarkerIcons.CELL),
                            dstOffset = IntOffset(ix, iy),
                            dstSize = IntSize(side, side),
                            filterQuality = FilterQuality.None
                        )
                    }
                }
            }
            // 印章框选高亮
            val sr = stampRect
            if (sr != null) {
                val sc0 = (sr[0] - ox).coerceIn(0, vw - 1)
                val sr0 = (sr[1] - oy).coerceIn(0, vh - 1)
                val sc1 = (sr[2] - ox).coerceIn(0, vw - 1)
                val sr1 = (sr[3] - oy).coerceIn(0, vh - 1)
                val x0 = left + minOf(sc0, sc1) * cw
                val y0 = top + minOf(sr0, sr1) * ch
                val w0 = (kotlin.math.abs(sc1 - sc0) + 1) * cw
                val h0 = (kotlin.math.abs(sr1 - sr0) + 1) * ch
                drawRect(Ep.Accent.copy(alpha = 0.22f), Offset(x0, y0), Size(w0, h0))
                drawRect(Color.White.copy(alpha = 0.9f), Offset(x0, y0), Size(w0, h0),
                    style = Stroke(2.dp.toPx()))
            }
            // 蓝色外框(同合并集块分界蓝框)
            drawRect(
                Ep.Accent.copy(alpha = 0.72f),
                topLeft = Offset(left, top),
                size = Size(bw, bh),
                style = Stroke(1.dp.toPx().coerceAtLeast(1f))
            )
        }
    }
}

/** 组装块网格快照 [w,h,count,idx,id,...] 的指定矩形区域转为印章 ids(行优先, 0=空/无块); 无地块返回 null. */
private fun assembledStampIds(grid: IntArray, c0: Int, r0: Int, c1: Int, r1: Int): IntArray? {
    val w = grid.getOrNull(0) ?: 0
    val h = grid.getOrNull(1) ?: 0
    if (w <= 0 || h <= 0) return null
    val cc0 = minOf(c0, c1).coerceIn(0, w - 1)
    val cc1 = maxOf(c0, c1).coerceIn(0, w - 1)
    val rr0 = minOf(r0, r1).coerceIn(0, h - 1)
    val rr1 = maxOf(r0, r1).coerceIn(0, h - 1)
    val sw = cc1 - cc0 + 1
    val sh = rr1 - rr0 + 1
    val count = grid.getOrNull(2)?.coerceIn(0, ((grid.size - 3) / 2).coerceAtLeast(0)) ?: 0
    val ids = IntArray(sw * sh)
    var any = false
    for (k in 0 until count) {
        val idx = grid[3 + k * 2]
        val id = grid[4 + k * 2]
        if (id <= 0 || idx < 0 || idx >= w * h) continue
        val c = idx % w
        val r = idx / w
        if (c < cc0 || c > cc1 || r < rr0 || r > rr1) continue
        ids[(r - rr0) * sw + (c - cc0)] = id
        any = true
    }
    return if (any) ids else null
}

/**
 * 组装块分层网格 [w,h,count,idx,id,...] 的指定矩形区域转为 w*h 密集 ids(行优先, 0=空/无块);
 * 该层在区域内没有任何地块时返回 null(该层不参与本次印章).
 */
private fun assembledLayerStampIds(grid: IntArray, c0: Int, r0: Int, c1: Int, r1: Int): IntArray? {
    val w = grid.getOrNull(0) ?: 0
    val h = grid.getOrNull(1) ?: 0
    if (w <= 0 || h <= 0) return null
    val cc0 = minOf(c0, c1).coerceIn(0, w - 1)
    val cc1 = maxOf(c0, c1).coerceIn(0, w - 1)
    val rr0 = minOf(r0, r1).coerceIn(0, h - 1)
    val rr1 = maxOf(r0, r1).coerceIn(0, h - 1)
    val sw = cc1 - cc0 + 1
    val sh = rr1 - rr0 + 1
    if (sw <= 0 || sh <= 0) return null
    val count = grid.getOrNull(2)?.coerceIn(0, ((grid.size - 3) / 2).coerceAtLeast(0)) ?: 0
    val ids = IntArray(sw * sh)
    var any = false
    for (k in 0 until count) {
        val idx = grid[3 + k * 2]
        val id = grid[4 + k * 2]
        if (id <= 0 || idx < 0 || idx >= w * h) continue
        val c = idx % w
        val r = idx / w
        if (c < cc0 || c > cc1 || r < rr0 || r > rr1) continue
        ids[(r - rr0) * sw + (c - cc0)] = id
        any = true
    }
    return if (any) ids else null
}

/**
 * 下发组装块全层印章: 按 [MapInput.assembledLayerGrids] 把矩形区域拆成各地图层自己的密集 ids,
 * 落笔时各层只写自己对应层、不干扰其它层; 取不到分层数据时回退单层印章 [MapHub.setStamp].
 */
private fun applyAssembledStamp(
    tsId: Int,
    c0: Int,
    r0: Int,
    c1: Int,
    r1: Int,
    sw: Int,
    sh: Int,
    ids: IntArray,
) {
    val layerMap = MapInput.assembledLayerGrids?.invoke(tsId, MapHub.activeId, MapHub.draftKind)
    val layers = ArrayList<Pair<Int, IntArray>>()
    if (layerMap != null) for ((lid, g) in layerMap) {
        val sub = assembledLayerStampIds(g, c0, r0, c1, r1) ?: continue
        if (sub.size == sw * sh && sub.any { it != 0 }) layers.add(lid to sub)
    }
    if (layers.isEmpty()) MapHub.setStamp(sw, sh, ids) else MapHub.setStampLayers(sw, sh, ids, layers)
}

private fun assembledTilesetGeom(areaW: Float, areaH: Float, w: Int, h: Int, tw: Int, th: Int): FloatArray {
    val scale = minOf(areaW / (w.toFloat() * tw), areaH / (h.toFloat() * th)).coerceAtLeast(0.00001f)
    val cw = tw * scale
    val ch = th * scale
    return floatArrayOf(
        (areaW - cw * w) * 0.5f,
        (areaH - ch * h) * 0.5f,
        cw, ch
    )
}

/**
 * 草稿板·组装块视图: 把当前总览地块集里散落的地块重新组装到一块 5×5 网格里,
 * 仅用于快捷显示/选片, 不会修改原图集或原地块集分块.
 * 点格选中 → 选片(从原地块集放大块点一片填入) / 交换(点两格互换) / 清空格 / 选用(选为画笔瓦片并关闭总览).
 */
@Composable
private fun AssembledBoardView(
    board: AssembledBoard,
    sel: Int,
    swapMode: Boolean,
    swapFirst: Int,
    onCell: (Int) -> Unit,
    onPick: () -> Unit,
    onClear: () -> Unit,
    onSwapToggle: () -> Unit,
    onUse: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(2.dp))
        Text(
            if (swapMode) {
                if (swapFirst >= 0) i18n("交换：再点另一格与第 ${swapFirst + 1} 格互换", "Exchange: Click another cell to exchange with the ${swapFirst + 1} cell", "Pertukaran: Klik sel lain untuk bertukar dengan sel ${swapFirst + 1}", "Обмен: щелкните другую ячейку, чтобы обменять ее на ячейку ${swapFirst + 1}.")
                else i18n("交换：点两格互换位置")
            } else {
                i18n("点一格选中，再选片 / 交换 / 清空 / 选用")
            },
            color = if (swapMode) Ep.HighlightSel else Ep.Sub, fontSize = 8.5.sp, maxLines = 1
        )
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f),
            contentAlignment = Alignment.Center
        ) {
            val cols = board.cols.coerceAtLeast(1)
            val rows = board.rows.coerceAtLeast(1)
            val gap = 3.dp
            val cell = minOf(
                (maxWidth - gap * (cols - 1)) / cols,
                (maxHeight - gap * (rows - 1)) / rows,
                66.dp
            ).coerceAtLeast(28.dp)
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                for (r in 0 until rows) {
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (c in 0 until cols) {
                            val idx = r * cols + c
                            val id = board.cells.getOrElse(idx) { 0 }
                            val isSel = sel == idx
                            val isSwap = swapFirst == idx
                            val hot = isSel || isSwap
                            Box(
                                Modifier.size(cell)
                                    .background(
                                        if (hot) Ep.HighlightSel else Ep.Panel2,
                                        RoundedCornerShape(3.dp)
                                    )
                                    .border(
                                        if (hot) 2.dp else 1.dp,
                                        if (hot) Color.Black else Ep.Line,
                                        RoundedCornerShape(3.dp)
                                    )
                                    .epClickable(interactionSource = null, indication = null) { onCell(idx) }
                                    .padding(3.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (id > 0) {
                                    TilingTileSwatch(id, (cell - 8.dp).coerceAtLeast(16.dp))
                                } else {
                                    Text(
                                        "+", color = Ep.Sub.copy(alpha = 0.5f), fontSize = 10.sp,
                                        fontWeight = FontWeight.Light
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val hasTile = board.cells.getOrElse(sel) { 0 } > 0
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BoardBtn(i18n("选片"), sel >= 0 && !swapMode, onPick)
            BoardBtn(i18n("交换"), true, onSwapToggle, active = swapMode)
            BoardBtn(i18n("清空格"), sel >= 0 && !swapMode && hasTile, onClear)
            BoardBtn(i18n("选用"), sel >= 0 && !swapMode && hasTile, onUse)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            i18n("组装块只用于快捷显示与选片，不会修改当前地块集"),
            color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1
        )
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun BoardBtn(
    label: String, enabled: Boolean, onClick: () -> Unit, active: Boolean = false,
) {
    Box(
        Modifier.height(30.dp)
            .background(
                when {
                    active -> Ep.HighlightSel
                    enabled -> Ep.Panel2
                    else -> Ep.Panel2.copy(alpha = 0.4f)
                },
                RoundedCornerShape(4.dp)
            )
            .border(
                1.dp,
                when {
                    active -> Ep.HighlightSel
                    enabled -> Ep.Line
                    else -> Ep.Line.copy(alpha = 0.4f)
                },
                RoundedCornerShape(4.dp)
            )
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                active -> Color.Black
                enabled -> Ep.Text
                else -> Ep.Sub.copy(alpha = 0.5f)
            },
            fontSize = 9.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false
        )
    }
}
