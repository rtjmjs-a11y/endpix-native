package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** 地图框选剪贴板的一段: layer=来源地块层号, ids 行优先(0=空). */
data class MapClipLayer(val layer: Int, val ids: IntArray)

/** 地图框选剪贴板(上次裁剪/复制的地块区域; 每张地图各自保存, 不跨地图).
 *  allLayers=false: 单层剪贴板(layers 只有当前层一段, 粘贴时写到当时的活动层);
 *  allLayers=true: 全部地块层剪贴板(layers 每段记录来源层号, 粘贴时按层号回写). */
data class MapClip(
    val w: Int, val h: Int,
    val ox: Int = 0, val oy: Int = 0,
    val allLayers: Boolean = false,
    val layers: List<MapClipLayer>,
)

/** Units 层 Base64 空图像单位地块池: 图集中一段透明连续行(row 起 rows 行, 每行 cols 个). */
data class UnitPool(
    val row: Int,
    val cols: Int,
    val rows: Int,
)

/** 最近加载过的安装包/文件夹快捷路径. */
data class RecentLoad(val name: String, val uri: String, val folder: Boolean, val pinned: Boolean = false)

/** 一张地图标签(与画布标签完全隔离的 id/文件空间). */
data class MapTabInfo(
    val id: Int,
    var name: String,
    var wTiles: Int,
    var hTiles: Int,
    var tileW: Int,
    var tileH: Int,
    val createdAt: Long,
    // 当前地图图集的源地块集分块(JSON; 手工导入时为空 → 单块覆盖整张 atlas)
    var blocksJson: String = "",
    // 自动拼接/宏瓷砖元数据(JSON: wangsets/terrains/macros; 空=tileset 无此信息)
    var autoJson: String = "",
    // 原版 TSX 地块属性(JSON: tileId -> [[name,value],...]; 来自源 TSX/tile 属性)
    var tilePropsJson: String = "",
    // 用户自定义地块属性(JSON 同上格式; 可编辑, 原版 TSX 属性仍只读固定)
    var customTilePropsJson: String = "",
    // 平铺对象列表(JSON: 名称/属性/使用层/源地块集/中间地块/整块瓦片 id; 用于 AUTO 标记与平铺化面板)
    var tilingJson: String = "",
    // 当前启用(勾选)的平铺对象 id; -1=未启用(外八/内四工具不可用)
    var tilingEnabledId: Int = -1,
    // 中心地块类型定义(JSON: id/name/tileIds; 多选地块合并为同一类型)
    var centerJson: String = "",
    // 当前列表选中的中心地块类型 id; -1=未选择
    var centerSelectedId: Int = -1,
    // 草稿板·组装块(JSON: cols/rows/cells 瓦片 id; 仅快捷显示与选片, 不改原图集/分块)
    var assembledJson: String = "",
    // 组装块·额外地块集列表(JSON) + 当前启用 id
    var extraTilesetsJson: String = "",
    var extraTilesetEnabledId: Int = -1,
    // Units 层 Base64 空图像单位地块池(JSON: [{row,cols,rows},...]); 不进入地块集块列表
    var unitPoolJson: String = "",
    // 草稿工作区各自独立的尺寸(格): 平铺化 / 组装块, 与当前地图尺寸完全独立
    var draftTilingW: Int = 32,
    var draftTilingH: Int = 32,
    var draftAssembleW: Int = 32,
    var draftAssembleH: Int = 32,
    // 该地图标签上次的视口(0=还没记录, 首次打开按适配显示)
    var viewZ: Float = 0f,
    var viewX: Float = 0f,
    var viewY: Float = 0f,
)

/** 当前地图图集里的一张源地块集块(像素矩形 + 网格信息). */
data class MapTilesetBlock(
    val name: String = "",
    val x: Int = 0,
    val y: Int = 0,
    val w: Int = 0,
    val h: Int = 0,
    val cols: Int = 0,
    val rows: Int = 0,
    val atlasCols: Int = 0,
    val atlasRow: Int = 0,
    val external: Boolean = false,
    /** 来自 Base64 导入(可在地块集总览用「画布编辑」打开编辑, 并在画布重新导入回地图). */
    val base64: Boolean = false,
    /** 原版 TSX 相对路径(相对 game APK 的 assets/tilesets/, 如 terrain/Dirt.tsx); 非空=导出时挂 TSX 引用. */
    val tsx: String = "",
    /** TSX 自然网格列/行(用于导出把本地砖块坐标映射到 TSX 局部 id). */
    val tsxCols: Int = 0,
    val tsxRows: Int = 0,
    /** 原版 TMX 内联 tileset 的图片源路径/trans(无匹配 TSX 时导出保留原版内联引用, 不内嵌图片). */
    val image: String = "",
    val trans: String = "",
    val srcMargin: Int = 0,
    val srcSpacing: Int = 0,
)

/** 当前块是否可作为 Base64 画布编辑对象(新数据直接标记, 旧数据按常见名称推断). */
val MapTilesetBlock.isBase64Block: Boolean
    get() = base64 || (external && name.trim().lowercase().let { it == "base64" || it == "база64" })

/** 从其它地图读取的地块集块来源信息(供导入地块界面选择). */
data class MapTilesetSourceBlock(
    val index: Int,
    val name: String,
    val cols: Int,
    val rows: Int,
    val preview: Bitmap?,
    val duplicate: Boolean = false,
    val base64: Boolean = false,
    val margin: Int = 0,
    val spacing: Int = 0,
)

/** 读取地图的地块集: 一张其它地图图集的源信息. */
data class MapTilesetSource(
    val tabId: Int,
    val mapName: String,
    val tileW: Int,
    val tileH: Int,
    val blocks: List<MapTilesetSourceBlock>,
)

/** 图层属性(名称/类型/透明度‰/对象数). */
data class MapLayerMeta(val name: String, val type: Int, val opacity: Int, val objects: Int)

/** 草稿板·组装块: 基于当前图集把散落的地块重新组装进一块小网格, 不改原图集/分块, 仅快捷显示与选片. */
data class AssembledBoard(
    val cols: Int = 5,
    val rows: Int = 5,
    val cells: List<Int> = List(25) { 0 },
)

/** 平铺对象: 绑定一块源地块集(中间地块 + 十三块布局), 有名称/属性/使用层分类. */
data class TilingObject(
    val id: Int,
    val name: String = "",
    val props: String = "",
    val layerIndex: Int = -1,          // 使用层分类: 地图图层下标; -1=未分类
    val blockName: String = "",
    val centerId: Int = 0,             // 中间地块瓦片 id(列表缩略图)
    val tileIds: List<Int> = emptyList(), // 源地块集整块瓦片 id(AUTO 标记判定)
    val outerSet: Boolean = false,     // 外八角已设置(在 外八/内四 工具里点过外八角)
    val innerSet: Boolean = false,     // 内四角已设置(在 外八/内四 工具里点过内四角)
    val outerType: Int = -1,           // 外八工具选择的外部中心定义类型 id (-1=未设置)
    val innerType: Int = -1,           // 内四工具选择的内部中心定义类型 id (-1=未设置)
    val inner2x2: Boolean = false,     // 内四布局: false=九格(3×3)内四, true=四格(2×2)内四
    val innerAnchor: Int = 0,          // 内四点击锚点瓦片 id(切换布局时按此位置重新部署)
    val roleIds: List<Int> = emptyList(), // 13 个角色实际瓦片(自定义块按点击位置部署; 空=按源块标准角色)
    val gridCols: Int = 0,             // >0=绑定到组装块创建集的自定义网格宽(格)
    val gridRows: Int = 0,             // 组装块自定义网格高(格)
    val assembledSetId: Int = 0,       // 绑定的组装块创建集 id(0=源地块集块)
    val roleCells: List<Int> = emptyList(), // 13 个角色在组装块密集网格里的格子下标(-1=越界)
) {
    val previewReady: Boolean get() = outerSet && innerSet
}

/**
 * 平铺单位类型(面板名「中心地块类型」): 以平铺对象周围外八+内四角色地块作为单位(unitIds)匹配;
 * 中间地块(tileIds)只是平铺绘制工具, 可以为相同地块, 使用时视为平铺周围单位.
 */
data class CenterType(
    val id: Int,
    val name: String = "",
    val tileIds: List<Int> = emptyList(),   // 中间地块(绘制工具)
    val unitIds: List<Int> = emptyList(),   // 周围外八+内四角色地块(平铺单位)
)

/** 自动生成平铺结果: 对象总数 / 地块类型总数 / 新建对象数 / 新建类型数. */
data class AutoTilingGenResult(
    val objects: Int,
    val types: Int,
    val createdObjects: Int,
    val createdTypes: Int,
)

/**
 * 组装块·创建集: 集独立; 图层固定按地图地块层(排除触发器层)来, 每个集在每个地图地块层上分别存数据.
 * viewMode: 该集显示模式 0=全部图层 1=堆积 2=单层(创建时可选单层/全部图层, 右侧按钮可循环).
 * 瓦片数据按地图层下标存到 assemble_<地图id>_<集id>[_<地图层下标>].eps (下标 0 沿用旧文件名).
 */
data class ExtraTileset(
    val id: Int,
    val name: String = "",
    val cols: Int = 5,
    val rows: Int = 5,
    // 使用层: 地图图层下标(旧数据兼容字段, 当前不再使用)
    val layerIndex: Int = -1,
    // 该集包含的地图地块层下标(空=全部地块层, 旧数据兼容)
    val layerIds: List<Int> = emptyList(),
    val viewMode: Int = 2,
    val createdAt: Long = 0L,
)

/** 当前选中的触发器对象(千分之一 tile 坐标). 原生缓存用反斜杠转义换行/制表符, 这里还原. */
data class MapObjMeta(
    val layer: Int, val id: Int, val x: Int, val y: Int,
    val w: Int, val h: Int,
    private val rawName: String, private val rawType: String, private val rawProps: String,
) {
    val name: String get() = unescapeObjField(rawName)
    val type: String get() = unescapeObjField(rawType)
    val props: String get() = unescapeObjField(rawProps)
}

private fun unescapeObjField(s: String): String {
    if (s.indexOf('\\') < 0) return s
    val sb = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '\\' && i + 1 < s.length) {
            when (s[i + 1]) {
                'n' -> { sb.append('\n'); i += 2 }
                'r' -> { sb.append('\r'); i += 2 }
                't' -> { sb.append('\t'); i += 2 }
                '\\' -> { sb.append('\\'); i += 2 }
                else -> { sb.append(c); i++ }
            }
        } else { sb.append(c); i++ }
    }
    return sb.toString()
}

/** 导入地图前的属性摘要(用于确认加载项目属性). */
data class MapImportInfo(
    val name: String,
    val wTiles: Int,
    val hTiles: Int,
    val tileW: Int,
    val tileH: Int,
    val layers: Int,
    val atlasW: Int = 0,
    val atlasH: Int = 0,
    val source: String = "",
    val extra: String = "",
)

/**
 * 地图编辑器全局状态(避免给 MainScreen 加参数撞 64K 方法上限).
 * 文档本体在原生 MapDoc; 这里只保存标签元数据/UI 镜像/回调.
 */
object MapHub {
    var visible by mutableStateOf(false)
    var activeId by mutableIntStateOf(0)
    val tabs = mutableStateListOf<MapTabInfo>()

    // 工具: 0 画笔 1 橡皮 2 油漆桶 3 图形(直线/矩形/椭圆) 4 移动 5 触发器 10 框选
    // 地图第 5 个按钮是切换工具: 框选(10)/触发器(5), mapSwitchMode 0=框选 1=触发器
    // 平铺化专用: 7 中心地块 8 八向衔接 9 四内角(见 MapEditorChrome 的平铺化工具栏)
    var tool by mutableIntStateOf(0)
    var mapSwitchMode by mutableIntStateOf(1)
    // 移动工具是临时态; 再点一次底部移动要回到这个画笔/橡皮/桶/触发工具
    var lastDrawTool by mutableIntStateOf(0)
    var selectedTile by mutableIntStateOf(0)
    var pickedTile by mutableIntStateOf(0)
    // 地图地块吸色器: 长按右侧快捷地块槽后进入, >=0 = 正在吸色要写入的槽位 (0..2), -1=未吸色
    var tilePickSlot by mutableIntStateOf(-1)
    // 画笔/橡皮方形大小(格): 1..8, 只作用于地图画笔/橡皮
    var brushSize by mutableIntStateOf(1)
    var eraseSize by mutableIntStateOf(1)
    // 图形工具(左栏第 4 项): 0 直线 1 矩形 2 椭圆; fill=空心/填充
    var shapeType by mutableIntStateOf(0)
    var shapeFill by mutableStateOf(false)
    // 自动平铺(Wang 衔接): 画笔/橡皮落笔后按 8 邻域自动换块; 仅当前地图有 Wang 元数据时可用
    var autoTile by mutableStateOf(false)
    // 画笔子菜单「单位长移」: 开启后画笔工具在 Units 层长按已有单位可拖动移动(单次点击仍正常放置单位地块)
    var unitLongMove by mutableStateOf(true)
    // 框选模式: 0=基础框选(矩形) 1=套索框选
    var selMode by mutableIntStateOf(0)
    // 框选作用层: false=当前地块层 true=全部地块层(只含可见且未锁定的地块层, 跳过触发器层)
    var selAllLayers by mutableStateOf(false)
    // 上次裁剪/复制剪贴板: 按地图标签(+草稿工作区)各自独立保存, 不跨地图; clipRev 触发 UI 刷新
    private val lastCrops = HashMap<String, MapClip>()
    var clipRev by mutableIntStateOf(0)
        private set

    fun clipKey(): String = "$activeId:$draftKind"
    fun currentClip(): MapClip? = lastCrops[clipKey()]

    fun changeSelMode(m: Int) {
        val v = if (m == 1) 1 else 0
        if (selMode == v) return
        selMode = v
        MapInput.selModeSet?.invoke(v)
    }

    fun changeSelAllLayers(all: Boolean) {
        if (selAllLayers == all) return
        selAllLayers = all
        MapInput.selAllLayersSet?.invoke(all)
    }

    /** 裁剪(cut=true 清空选区, 一步撤销)或复制当前框选区域到本图剪贴板;
     *  res=[w,h,x0,y0,allLayers,entryCount,(layer,ids[w*h])...]. */
    fun captureSelection(cut: Boolean): Boolean {
        val res = MapInput.selCapture?.invoke(cut) ?: return false
        if (res.size < 6) return false
        val w = res[0]; val h = res[1]
        val ox = res[2]; val oy = res[3]
        val allL = res[4] != 0
        val entryN = res[5]
        if (w <= 0 || h <= 0 || entryN <= 0) return false
        val cellN = w * h
        var p = 6
        val layers = ArrayList<MapClipLayer>(entryN)
        var any = false
        for (i in 0 until entryN) {
            if (p + 1 + cellN > res.size) return false
            val layer = res[p]; p++
            val ids = res.copyOfRange(p, p + cellN); p += cellN
            if (ids.any { it != 0 }) any = true
            layers.add(MapClipLayer(layer, ids))
        }
        if (!any) return false
        lastCrops[clipKey()] = MapClip(w, h, ox, oy, allL, layers)
        clipRev++
        return true
    }

    /** 进入「上次裁剪/复制」粘贴放置态: 幽灵立即出现在剪贴板原位置, 可拖动, 由 确认/取消 结束. */
    fun pasteLastClip(): Boolean {
        val c = currentClip() ?: return false
        val lw = if (scratchMode) scratchW else (activeTab()?.wTiles ?: 0)
        val lh = if (scratchMode) scratchH else (activeTab()?.hTiles ?: 0)
        val ax = if (lw > 0) c.ox.coerceIn(0, maxOf(0, lw - c.w)) else c.ox
        val ay = if (lh > 0) c.oy.coerceIn(0, maxOf(0, lh - c.h)) else c.oy
        // data = [entryCount, (layer, ids[w*h])...]
        val cellN = c.w * c.h
        val data = IntArray(1 + c.layers.size * (1 + cellN))
        data[0] = c.layers.size
        var p = 1
        for (ly in c.layers) {
            data[p++] = ly.layer
            for (v in ly.ids) data[p++] = v
        }
        MapInput.pasteBegin?.invoke(c.w, c.h, ax, ay, c.allLayers, data)
        return true
    }

    /** 删除当前框选区域内的地块(一步撤销, 清选区). */
    fun deleteSelection(): Boolean = MapInput.selDelete?.invoke() ?: false

    /** 取消选区(不改地图内容). */
    fun cancelSelection() { MapInput.selCancel?.invoke() }

    /** 确认粘贴幽灵当前落点(一步撤销). */
    fun confirmPaste() { MapInput.pasteConfirm?.invoke() }

    /** 取消粘贴放置(放弃本次粘贴). */
    fun cancelPaste() { MapInput.pasteCancel?.invoke() }


    // 地块集(UI 显示用; 原生另有图集像素)
    var tileset by mutableStateOf<Bitmap?>(null)
    var tsTileW by mutableIntStateOf(16)
    var tsTileH by mutableIntStateOf(16)
    var tsCols by mutableIntStateOf(0)
    var tsRows by mutableIntStateOf(0)
    var tsMargin by mutableIntStateOf(0)
    var tsSpacing by mutableIntStateOf(0)
    // 源地块集分块(总览按块整图显示; 空时由 reloadMapAtlas 补默认整图块)
    var tilesetBlocks by mutableStateOf<List<MapTilesetBlock>>(emptyList())
    // 当前地图的原版 TSX 地块属性表(tileId -> 属性名/值列表), 供合并集属性模式与地块属性弹窗读取
    var tsTileProps by mutableStateOf<Map<Int, List<TsTileProp>>>(emptyMap())
    // 当前地图的用户自定义地块属性表(原版 TSX 保持只读, 自定义属性可编辑)
    var tsCustomTileProps by mutableStateOf<Map<Int, List<TsTileProp>>>(emptyMap())
    // Units 层 Base64 单位地块池版本(增池/重载时递增)
    var unitPoolsRev by mutableIntStateOf(0)
    // 选中单位后由 MainActivity 分配 Base64 地块并切换到 Units 层
    var onPickUnit: ((String, Int) -> Unit)? = null

    // 单位放置「显示单位体积」: true=整体单位真实图像+体积框/占地(footprint); false=单格地块显示(缩进一格)
    var showUnitVolume by mutableStateOf(true)
    var onUnitVolumeChanged: ((Boolean) -> Unit)? = null

    fun toggleUnitVolume() {
        val v = !showUnitVolume
        showUnitVolume = v
        onUnitVolumeChanged?.invoke(v)
    }

    // 单位放置「显示单位射程」: true=为地图单位叠层/放置幽灵画有效射程白色细圆圈(原游戏白色细圆圈同款)
    var showUnitRange by mutableStateOf(true)
    var onUnitRangeChanged: ((Boolean) -> Unit)? = null

    fun toggleUnitRange() {
        val v = !showUnitRange
        showUnitRange = v
        onUnitRangeChanged?.invoke(v)
    }

    // Units 层单位放置幽灵(手指按住/拖动时显示目标格、精确生成点与位置标签)
    var unitGhostActive by mutableStateOf(false)
    var unitGhostDragging by mutableStateOf(false)
    var unitGhostTileId by mutableIntStateOf(0)
    var unitGhostTx by mutableIntStateOf(0)
    var unitGhostTy by mutableIntStateOf(0)

    fun beginUnitGhost(tileId: Int, tx: Int, ty: Int) {
        unitGhostTileId = tileId
        unitGhostTx = tx
        unitGhostTy = ty
        unitGhostActive = true
        unitGhostDragging = true
    }

    fun moveUnitGhost(tx: Int, ty: Int) {
        if (!unitGhostActive) return
        if (tx != unitGhostTx || ty != unitGhostTy) {
            unitGhostTx = tx
            unitGhostTy = ty
        }
    }

    fun hideUnitGhost() {
        unitGhostActive = false
        unitGhostDragging = false
    }

    /** 松手落位后保持幽灵显示(unitGhostDragging=false), 等 MapUnitOverlay 确认新单位已进 items 再隐藏, 避免闪一下. */
    fun endUnitGhostDrag() {
        unitGhostDragging = false
    }

    // 图层镜像
    var layerCount by mutableIntStateOf(0)
    var activeLayer by mutableIntStateOf(0)
    var visMask by mutableIntStateOf(0)
    var lockMask by mutableIntStateOf(0)

    var undoCount by mutableIntStateOf(0)
    var redoCount by mutableIntStateOf(0)
    var dirty by mutableStateOf(false)
    var status by mutableStateOf("")

    // 对话框
    var showNew by mutableStateOf(false)
    var showTileset by mutableStateOf(false)
    var showBase64 by mutableStateOf(false)
    var showTilesetImport by mutableStateOf(false)
    var tilesetImportInitialTab by mutableIntStateOf(0)
    var showLdtkLevels by mutableStateOf(false)
    var showRwMaps by mutableStateOf(false)
    var showRwApks by mutableStateOf(false)
    var showLoadFile by mutableStateOf(false)
    var onLoadFilePick: (() -> Unit)? = null
    var onLoadFilePickFolder: (() -> Unit)? = null
    // 地图编辑器 ⚙ 菜单「加载地图」: 打开文件选择器加载 .tmx/.emap 地图
    var onLoadMap: (() -> Unit)? = null
    var onRecentLoad: ((RecentLoad) -> Unit)? = null
    var persistRecentLoads: ((List<RecentLoad>) -> Unit)? = null
    // 地图导入前的属性确认
    var layerMeta by mutableStateOf<List<MapLayerMeta>>(emptyList())
    // Ground 底图层填充状态(图层行显示已满/未满; 导出前检查)
    var groundLayer by mutableIntStateOf(-1)
    var groundMissing by mutableIntStateOf(0)
    var groundTotal by mutableIntStateOf(0)
    // Ground 未填充区域闪烁范围: 扁平 [y, x0, x1] 连续横向段(地块坐标, 闭区间)
    var groundFlashRuns by mutableStateOf<IntArray?>(null)
    var groundFlashSeq by mutableIntStateOf(0)
    // 图层面板「Ground 未满闪烁」开关: 开启不依赖是否已满/不移动视角, 未满时持续慢速红白闪烁, 满了保持开启;
    // 开启期间地块增删/补填会实时刷新闪烁范围; 点击标签栏「未满」只移动视角, 不影响已开启的闪烁
    var groundFlashEnabled by mutableStateOf(false)
    var onFocusGroundMissing: (() -> Unit)? = null
    var onToggleGroundFlash: (() -> Unit)? = null

    fun stopGroundFlash() {
        if (!groundFlashEnabled && groundFlashRuns == null) return
        groundFlashEnabled = false
        groundFlashRuns = null
        groundFlashSeq = groundFlashSeq + 1
    }
    var selectedObject by mutableStateOf<MapObjMeta?>(null)
    // 全部触发器对象(小字标签/选中框用), 随原生对象版本号刷新
    var triggerObjs by mutableStateOf<List<MapObjMeta>>(emptyList())
    var objRev by mutableIntStateOf(-1)
    var showTileProp by mutableStateOf(false)
    var importInfo by mutableStateOf<MapImportInfo?>(null)
    var showImportInfo by mutableStateOf(false)
    var onConfirmImport: (() -> Unit)? = null
    var base64Text by mutableStateOf("")
    var pendingTileset by mutableStateOf<Bitmap?>(null)
    // 导入地块集模式: false=作为独立地块集追加到现有图集, true=换图(替换整个图集)
    var tilesetImportReplace by mutableStateOf(false)
    // 新增独立地块集的块名称(如 "Base64")
    var pendingTilesetName by mutableStateOf("")
    var showLayers by mutableStateOf(false)
    var showMinimap by mutableStateOf(true)
    // 源地块集分块总览(整块 fit 显示, 块内只叠地块格线)
    var showTilesetOverview by mutableStateOf(false)
    // 最近加载的安装包/文件夹(去重, 最新在前, 最多 10 条)
    var recentLoads by mutableStateOf<List<RecentLoad>>(emptyList())
    // 最近使用的地块 id(最多 3 片; 右侧快捷列与总览面板共用)
    val recentTiles = mutableStateListOf<Int>()
    // 右侧 3 个快捷片槽位: 选取新地块时替换原选中片所在槽位(原选中不在快捷片则替换第 1 槽)
    var quickRailKey by mutableStateOf("")
    var quickRailMapId by mutableIntStateOf(-1)
    var quickRailIds by mutableStateOf<List<Int>>(emptyList())
    var showInfo by mutableStateOf(false)
    // 地图编辑器内 ⚙ 子菜单(调整设置 / 保存) / 快速显示抽屉 / 调整设置对话框
    var showSettingsMenu by mutableStateOf(false)
    // 更多工具(左栏第 6 项): 地图显示开关集合
    var showMoreTools by mutableStateOf(false)
    // 左下抽屉
    var showDrawer by mutableStateOf(false)
    // 抽屉·地形生成(第一个功能): 双地块 RTS 地形生成
    var terrainTileA by mutableIntStateOf(0)
    var terrainTileB by mutableIntStateOf(0)
    var terrainRatio by mutableFloatStateOf(0.45f)
    var terrainSeed by mutableLongStateOf(20261218L)
    var terrainPickSlot by mutableIntStateOf(-1)   // 0=选主地块A 1=选次地块B; >=0 时合并集选片写回槽位并关闭
    var terrainConfirm by mutableStateOf(false)
    var terrainBusy by mutableStateOf(false)
    // 左栏工具对应子菜单(画笔/橡皮大小、油漆桶清层、触发器提示)
    var showToolSub by mutableStateOf(false)
    // 触发器子菜单「显示属性」: 只读属性内容新UI
    var showTriggerProps by mutableStateOf(false)
    // 触发器选择: 展开选择列表; 锁定模式只允许拖曳/控制选定触发器, 自由模式恢复任意拖曳
    var showTriggerPicker by mutableStateOf(false)
    var trigLockLayer by mutableIntStateOf(-1)
    var trigLockId by mutableIntStateOf(0)
    val trigLockActive: Boolean get() = trigLockId > 0 && trigLockLayer >= 0
    fun setTriggerLock(layer: Int, id: Int) {
        trigLockLayer = layer
        trigLockId = id
        showTriggerPicker = false
        MapInput.trigLock?.invoke(layer, id)
    }
    fun clearTriggerLock() {
        trigLockLayer = -1
        trigLockId = 0
        showTriggerPicker = false
        MapInput.trigLock?.invoke(-1, 0)
    }
    // 图层属性「属性模板」: RW 固定图层属性模板新UI
    var showLayerTemplate by mutableStateOf(false)
    var showAdjust by mutableStateOf(false)
    // 地图视口缩放百分比(性能栏显示, MapEditorScreen 轻量轮询)
    var viewZoomPct by mutableIntStateOf(100)
    // 草稿工作区: draftKind 0=当前地图 1=平铺化 2=组装块(各自独立草稿地图/独立 EPS 文件)
    // scratchMode 兼容旧 UI 判断: 任一草稿工作区激活时为 true
    var draftKind by mutableIntStateOf(0)
    val scratchMode: Boolean get() = draftKind != 0
    var onDraftSwitch: ((Int, Int) -> Unit)? = null
    // 草稿地图自身尺寸(格, 与当前地图无关, 默认与引擎一致 32×32; 标尺等 UI 用)
    var scratchW by mutableIntStateOf(32)
    var scratchH by mutableIntStateOf(32)
    // 印章(多格瓦片): 在地块集放大态长按拖选的一块瓦片; 0×0=未启用(普通单瓦片)
    var stampW by mutableIntStateOf(0)
    var stampH by mutableIntStateOf(0)
    var onStampChanged: ((Int, Int, IntArray?) -> Unit)? = null
    // 多图层印章(组装块全层印章): 每段 [地图层下标, w*h ids]; 落笔时各层分别写入对应地图层, 不干扰其它层
    private var stampLayerIdx: IntArray = IntArray(0)
    private var stampLayerIds: Array<IntArray> = emptyArray()
    var onStampLayersChanged: ((Int, Int, IntArray, IntArray) -> Unit)? = null
    var onScratchMode: ((Boolean) -> Unit)? = null
    var onScratchApply: (() -> Unit)? = null
    var onScratchClear: (() -> Unit)? = null
    var onClearMapContent: (() -> Unit)? = null
    // 平铺化 13 块自动衔接(中心/8方向/4内角): 模板数组下发 + 四内角开关
    var tilingInner by mutableStateOf(true)
    var onTilingInnerChanged: ((Boolean) -> Unit)? = null
    var onTilingMeta: ((IntArray) -> Unit)? = null
    // 平铺化视图下右下「图层」按钮改为显示平铺衔接对象(平铺对象列表/可平铺图层)
    var showTilingObjects by mutableStateOf(false)
    // 组装块视图下右下「图层」按钮(组装块自己的分层面板)
    var showExtraTilesets by mutableStateOf(false)
    // 显示模式(0=全部 1=堆积 2=单层): 组装草稿(无创建集)兜底 / 地图图层
    var assembleViewMode by mutableIntStateOf(0)
    var mapLayerViewMode by mutableIntStateOf(0)
    var onAssembleViewModeChanged: ((Int) -> Unit)? = null
    var onMapLayerViewModeChanged: ((Int) -> Unit)? = null
    var onAssembleOverlaysDirty: (() -> Unit)? = null
    // 右侧三个地块快捷片下方的「切换工作区」面板(地图/平铺化/组装块)
    var showWorkspaceSwitch by mutableStateOf(false)
    var showResize by mutableStateOf(false)
    var onResizeMap: ((Int, Int, Int, Int) -> Unit)? = null
    val extraTilesets = mutableStateListOf<ExtraTileset>()
    var enabledExtraTilesetId by mutableIntStateOf(-1)
    // 组装块当前编辑的地图地块层下标(独立于地图编辑器 activeLayer; 排除触发器层)
    var assembleActiveLayer by mutableIntStateOf(0)
    // 长按滑动快速切换中的临时选中 id (未松手前只改高亮, 松手才提交切换)
    val EXTRA_QUICK_NONE: Int = Int.MIN_VALUE
    var extraQuickSelId by mutableIntStateOf(Int.MIN_VALUE)
    // 按 id 切换当前组装块到对应尺寸的组装地块集(独立数据文件); 尺寸修改/删除回调
    var onExtraTilesetSwitch: ((Int) -> Unit)? = null
    var onExtraTilesetResize: ((Int, Int, Int) -> Unit)? = null
    var onExtraTilesetDelete: ((Int) -> Unit)? = null
    const val EXTRA_MAX_DIM: Int = 2048
    // 当前地图标签的平铺对象列表 + 给原生下发 AUTO 标记瓦片 id 集合
    val tilingObjects = mutableStateListOf<TilingObject>()
    val centerTypes = mutableStateListOf<CenterType>()
    var selectedCenterId by mutableIntStateOf(-1)
    var onTilingAutoIds: ((IntArray) -> Unit)? = null
    // 当前启用的平铺对象(勾选后外八/内四工具才可用) + 外八/内四切换模式(0=外八 1=内四)
    var enabledTilingId by mutableIntStateOf(-1)
    var tilingMode by mutableIntStateOf(0)
    var requestNewTilingObject by mutableStateOf(false)
    var onTilingForced: ((Int) -> Unit)? = null
    var onTilingModeChanged: ((Int) -> Unit)? = null
    var onTilingMapConfig: ((IntArray) -> Unit)? = null   // 真实地图自动平铺配置 [count,(tpl,layer,flags)*]
    // 草稿板·组装块
    var assembledBoard by mutableStateOf(AssembledBoard())

    // ---- 由 MainActivity 注入 ----
    var onCreate: ((Int, Int, Int, Int, Int) -> Unit)? = null       // w,h,tw,th,layers
    var onSelect: ((Int) -> Unit)? = null
    var onClose: ((Int) -> Unit)? = null
    var onExit: (() -> Unit)? = null
    var onSave: (() -> Unit)? = null
    var onExportSave: (() -> Unit)? = null       // 导出子菜单: 导出（保存）(.emap 到用户选择位置)
    var onSaveAsTemplate: (() -> Unit)? = null   // 存模板: 自包含 TMX 存到模板库
    var onSaveCache: (() -> Unit)? = null        // 存缓存: 当前地图复制进缓存列表
    var onUndo: (() -> Unit)? = null
    var onRedo: (() -> Unit)? = null
    var onLayerOp: ((Int, Int, Int) -> Unit)? = null                // op 0 vis 1 lock 2 active
    var onPickTileset: (() -> Unit)? = null
    // 换图选图回调(替换整个图集)
    var onReplaceTileset: (() -> Unit)? = null
    var onImportTileset: ((Bitmap, Int, Int, Int, Int, Int) -> Unit)? = null // bmp,tw,th,margin,spacing,cols
    // 新导入地块界面: Base64 直接导入 / 读取其它地图地块集 / 内置地块库导出
    var onImportTilesetDirect: ((String, Bitmap, Int, Int, Int) -> Unit)? = null // name,bmp,offsetX,offsetY,spacing
    var onLoadMapTilesetSources: (() -> List<MapTilesetSource>)? = null
    var onImportMapTilesetBlocks: ((Int, List<Int>) -> Unit)? = null
    // 从地图文件导入(Base64 地块集): 选择 .tmx 地图文件 → 解析其中 Base64 地块集
    var onPickMapFileSource: (() -> Unit)? = null
    var onImportMapFileSourceBlocks: ((List<Int>) -> Unit)? = null
    var mapFileSourceName by mutableStateOf("")
    var mapFileSource by mutableStateOf<MapTilesetSource?>(null)
    var mapFileSourceLoading by mutableStateOf(false)
    var mapFileSourceError by mutableStateOf("")
    fun resetMapFileSource() {
        mapFileSourceName = ""
        mapFileSource = null
        mapFileSourceLoading = false
        mapFileSourceError = ""
    }
    var onImportLibraryTilesets: ((List<LibraryTileset>) -> Unit)? = null
    // Base64 地块集总览「画布编辑」: 参数为地块集块下标
    var onBase64CanvasEdit: ((Int) -> Unit)? = null
    var onPickBase64File: (() -> Unit)? = null
    var onPickTilesetFromCanvas: (() -> Unit)? = null
    var onPickTilesetFromLastCut: (() -> Unit)? = null
    // 外置/Base64 地块集填充块通知原生(flat=[atlasCols,colOff,atlasRow,cols,rows]*): 块内透明地块也算已填充
    var onFillRects: ((IntArray) -> Unit)? = null
    var onImportLdtk: (() -> Unit)? = null
    var onImportRw: (() -> Unit)? = null
    var onToolChanged: ((Int) -> Unit)? = null
    var onTileChanged: ((Int) -> Unit)? = null
    var onBrushSizeChanged: ((Int) -> Unit)? = null
    var onEraseSizeChanged: ((Int) -> Unit)? = null
    // 图形工具参数(type 0..2, fill 0/1)
    var onShapeParamsChanged: ((Int, Boolean) -> Unit)? = null
    // 自动平铺: 开关 + Wang 元数据下发(JSON)
    var onAutoTileChanged: ((Boolean) -> Unit)? = null
    var pushAutoMeta: ((String) -> Unit)? = null
    var onRefresh: (() -> Unit)? = null
    var persist: ((String) -> Unit)? = null

    fun tab(id: Int): MapTabInfo? = tabs.firstOrNull { it.id == id }
    fun activeTab(): MapTabInfo? = tab(activeId)

    fun layerVisible(i: Int): Boolean = ((visMask shr i) and 1) == 1
    fun layerLocked(i: Int): Boolean = ((lockMask shr i) and 1) == 1
    // 图层类型: 1 = 触发器(对象)层
    fun isTriggerLayer(i: Int): Boolean = layerMeta.getOrNull(i)?.type == 1
    fun activeLayerIsTrigger(): Boolean = isTriggerLayer(activeLayer)

    // 地图上显示触发器属性内容的屏幕阈值: 地块屏幕高度 >= 该值(放大后)才显示完整属性, 否则只显示名称
    const val TRIGGER_PROPS_MIN_CELL_PX = 28f

    fun changeBrushSize(v: Int) {
        brushSize = v.coerceIn(1, 8)
        onBrushSizeChanged?.invoke(brushSize)
    }

    fun changeEraseSize(v: Int) {
        eraseSize = v.coerceIn(1, 8)
        onEraseSizeChanged?.invoke(eraseSize)
    }

    fun changeShapeType(v: Int) {
        shapeType = v.coerceIn(0, 4)
        onShapeParamsChanged?.invoke(shapeType, shapeFill)
    }

    fun changeShapeFill(v: Boolean) {
        shapeFill = v
        onShapeParamsChanged?.invoke(shapeType, shapeFill)
    }

    fun changeAutoTile(v: Boolean) {
        autoTile = v
        onAutoTileChanged?.invoke(v)
    }

    fun pushAuto(json: String) { pushAutoMeta?.invoke(json) }

    fun chooseTool(t: Int) {
        hideUnitGhost()
        val v = t.coerceIn(0, 10)
        if (v == 5) mapSwitchMode = 1
        else if (v == 10) mapSwitchMode = 0
        if (v == 7) changeTilingMode(0)
        else if (v == 8) changeTilingMode(1)
        if (v != 4) lastDrawTool = v
        tool = v
        tilePickSlot = -1
        onToolChanged?.invoke(tool)
    }

    /** 切换工具激活: 直接选中当前模式(组装块强制框选, 禁用触发器). */
    fun activateMapSwitchTool() {
        if (draftKind == 2) mapSwitchMode = 0
        chooseTool(if (mapSwitchMode == 1) 5 else 10)
    }

    /** 切换工具在 框选(10) 与 触发器(5) 间切换; 组装块禁用触发器返回 false. */
    fun toggleMapSwitchTool(): Boolean {
        if (draftKind == 2) {
            mapSwitchMode = 0
            if (tool != 10) chooseTool(10)
            return false
        }
        mapSwitchMode = if (mapSwitchMode == 1) 0 else 1
        chooseTool(if (mapSwitchMode == 1) 5 else 10)
        return true
    }

    // ---- 草稿空地图 ----
    private fun toolAllowedInScratch(t: Int): Boolean =
        t == 0 || t == 1 || t == 4 || t == 7 || t == 8

    // 组装块(组装块)工具栏与地图一致, 但禁用触发器(5); 允许框选(10)/油漆桶/图形
    private fun toolAllowedInAssemble(t: Int): Boolean =
        t == 0 || t == 1 || t == 2 || t == 3 || t == 4 || t == 10

    fun switchDraft(target: Int) {
        val t = target.coerceIn(0, 2)
        if (t == draftKind) return
        val prev = draftKind
        draftKind = t
        tilePickSlot = -1
        syncDraftDims()
        showTilingObjects = false
        showExtraTilesets = false
        showWorkspaceSwitch = false
        showResize = false
        extraQuickSelId = EXTRA_QUICK_NONE
        showDrawer = false
        if (t == 1) {
            // 平铺化专用工具栏: 不支持油漆桶/图形/触发器/框选, 换回画笔
            if (!toolAllowedInScratch(tool)) chooseTool(0)
            if (!toolAllowedInScratch(lastDrawTool)) lastDrawTool = 0
            showLayers = false
        } else if (t == 2) {
            // 组装块工具栏同地图(画笔/橡皮/油漆桶/图形/切换工具/更多工具), 禁用触发器
            mapSwitchMode = 0
            if (!toolAllowedInAssemble(tool)) chooseTool(if (tool == 5) 10 else 0)
            if (!toolAllowedInAssemble(lastDrawTool)) lastDrawTool = if (lastDrawTool == 5) 10 else 0
            showLayers = false
            ensureDefaultAssembleSet()
            ensureAssembleLayerValid(false)
        } else {
            if (tool == 7 || tool == 8 || tool == 9) chooseTool(0)
            if (lastDrawTool == 7 || lastDrawTool == 8 || lastDrawTool == 9) lastDrawTool = 0
        }
        showToolSub = false
        onDraftSwitch?.invoke(prev, t)
    }

    /** 同步当前工作区草稿尺寸到 UI 镜像(标尺/调整尺寸对话框使用). */
    fun syncDraftDims() {
        val t = activeTab()
        val (w, h) = when (draftKind) {
            1 -> (t?.draftTilingW ?: 32) to (t?.draftTilingH ?: 32)
            2 -> {
                val ts = extraTilesets.firstOrNull { it.id == enabledExtraTilesetId }
                if (ts != null) ts.cols to ts.rows
                else (t?.draftAssembleW ?: 32) to (t?.draftAssembleH ?: 32)
            }
            else -> 32 to 32
        }
        scratchW = w.coerceAtLeast(1)
        scratchH = h.coerceAtLeast(1)
    }

    fun changeScratchMode(v: Boolean) {
        switchDraft(if (v) 1 else 0)
    }

    // ---- 平铺化 13 块自动衔接 ----
    fun changeTilingInner(v: Boolean) {
        if (v == tilingInner) return
        tilingInner = v
        onTilingInnerChanged?.invoke(v)
    }

    /** 可作为 13 块平铺模板的地块集块(3×7 / 3×10), 顺序与 buildTilingMeta 一致. */
    fun tilingTemplateBlocks(): List<MapTilesetBlock> = tilesetBlocks.filter {
        it.cols == 3 && (it.rows == 7 || it.rows == 10) &&
            it.atlasCols > 0 && it.atlasRow >= 0 && it.w > 0 && it.h > 0
    }

    /**
     * 当前地图可用于「新建平铺对象」的源块:
     * 有标准 3×7 / 3×10 模板块时用模板块; 没有时(如 base64 自定义图集/任意尺寸地块集)
     * 退回任意有效地块集块, 仍可创建平铺对象并编辑.
     */
    fun tilingSourceBlocks(): List<MapTilesetBlock> {
        val std = tilingTemplateBlocks()
        if (std.isNotEmpty()) return std
        return tilesetBlocks.filter {
            it.cols > 0 && it.rows > 0 && it.atlasCols > 0 && it.atlasRow >= 0 &&
                it.w > 0 && it.h > 0
        }
    }

    /** 平铺对象默认中间地块: 标准块固定 3 列第 2 行; 自定义块优先当前选中片, 否则取块中心. */
    fun tilingBlockCenter(block: MapTilesetBlock, preferTile: Int = 0): Int {
        val ids = tilingBlockIds(block)
        if (ids.isEmpty()) return 0
        val standard = block.cols == 3 && (block.rows == 7 || block.rows == 10)
        if (standard) return ids.getOrElse(1 * block.cols + 1) { ids[0] }
        if (preferTile > 0 && ids.contains(preferTile)) return preferTile
        val r = (block.rows / 2).coerceIn(0, block.rows - 1)
        val c = (block.cols / 2).coerceIn(0, block.cols - 1)
        return ids.getOrElse(r * block.cols + c) { ids[0] }
    }

    /** 由当前图集分块生成 13 块模板(3×7 / 3×10 地块集整块): flat=[count,(cols,rows,id...)*]. */
    /** 地块是否属于外置地块集(Base64/画布/手工导入的独立图集, 不受内置属性代码表限束). */
    fun isExternalTile(tileId: Int): Boolean {
        if (tileId <= 0) return false
        val base = tileId and 0x1FFFFFFF
        if (base <= 0) return false
        val tw = tsTileW.coerceAtLeast(1)
        val z = base - 1
        for (b in tilesetBlocks) {
            if (b.atlasCols <= 0 || b.cols <= 0 || b.rows <= 0) continue
            val row = z / b.atlasCols
            if (row < b.atlasRow || row >= b.atlasRow + b.rows) continue
            val col = z % b.atlasCols
            val colOff = b.x / tw
            if (col >= colOff && col < colOff + b.cols) return b.external
        }
        return false
    }

    fun tilingBlockIds(block: MapTilesetBlock): ArrayList<Int> {
        val tw = tsTileW.coerceAtLeast(1)
        val colOff = block.x / tw
        val ids = ArrayList<Int>(block.cols * block.rows)
        for (r in 0 until block.rows) {
            for (c in 0 until block.cols) {
                ids.add((block.atlasRow + r) * block.atlasCols + (colOff + c) + 1)
            }
        }
        return ids
    }

    fun buildTilingMeta(): IntArray {
        val list = tilingTemplateBlocks()
        if (list.isEmpty()) return IntArray(0)
        val out = ArrayList<Int>(1 + list.size * 32)
        out.add(list.size)
        for (b in list) {
            out.add(b.cols); out.add(b.rows)
            out.addAll(tilingBlockIds(b))
        }
        return out.toIntArray()
    }

    fun pushTilingMeta() {
        onTilingMeta?.invoke(buildTilingMeta())
    }

    /** 外置/Base64 地块集填充块: flat=[atlasCols,colOff,atlasRow,cols,rows]* (仅 external/base64 块). */
    fun buildFillRects(): IntArray {
        val tw = tsTileW.coerceAtLeast(1)
        val out = ArrayList<Int>()
        for (b in tilesetBlocks) {
            if (!(b.external || b.isBase64Block)) continue
            if (b.atlasCols <= 0 || b.cols <= 0 || b.rows <= 0) continue
            out.add(b.atlasCols)
            out.add(b.x / tw)
            out.add(b.atlasRow)
            out.add(b.cols)
            out.add(b.rows)
        }
        return out.toIntArray()
    }

    fun pushFillRects() {
        onFillRects?.invoke(buildFillRects())
    }

    /** 真实地图自动平铺配置: 每个已设外八/内四的平铺对象 -> (模板下标, 使用层, flags=bit0外八|bit1内四). */
    fun buildTilingMapConfigs(): IntArray {
        val blocks = tilingTemplateBlocks()
        val out = ArrayList<Int>()
        out.add(0)
        var count = 0
        // 平铺单位: 各类型使用的外八+内四角色地块(来自平铺对象; 类型自身 unitIds 也会带上)
        val unitsByType = HashMap<Int, LinkedHashSet<Int>>()
        for (o in tilingObjects) {
            if (!o.outerSet && !o.innerSet) continue
            if (o.gridCols > 0 && o.gridRows > 0) continue
            val first = o.tileIds.firstOrNull() ?: continue
            val tpl = blocks.indexOfFirst { tilingBlockIds(it).firstOrNull() == first }
            if (tpl < 0) continue
            out.add(tpl)
            out.add(o.layerIndex)
            out.add((if (o.outerSet) 1 else 0) or (if (o.innerSet) 2 else 0))
            out.add(o.outerType)
            out.add(o.innerType)
            count++
            if (o.innerType > 0) {
                val roles = tilingRoleTileIds(o)
                val set = unitsByType.getOrPut(o.innerType) { LinkedHashSet() }
                for (ri in 1 until roles.size) {
                    val tid = roles[ri]
                    if (tid > 0) set.add(tid)
                }
            }
        }
        out[0] = count
        // 类型: [typeCount, (typeId, toolCount, toolIds..., unitCount, unitIds...)*]
        // toolIds=中间地块(绘制工具), unitIds=周围外八+内四角色地块(平铺单位)
        out.add(centerTypes.size)
        for (ct in centerTypes) {
            out.add(ct.id)
            val tools = LinkedHashSet<Int>()
            for (v in ct.tileIds) if (v > 0) tools.add(v)
            out.add(tools.size)
            for (v in tools) out.add(v)
            val units = LinkedHashSet<Int>()
            for (v in ct.unitIds) if (v > 0) units.add(v)
            unitsByType[ct.id]?.let { units.addAll(it) }
            out.add(units.size)
            for (v in units) out.add(v)
        }
        return out.toIntArray()
    }

    /** 点击地图地块时, 由草稿稀疏网格 [w,h,count, idx,id,...] 识别该地块所属的源地块集模板下标; -1=不是平铺地块. */
    fun tilingTemplateAtTile(tx: Int, ty: Int, grid: IntArray): Int {
        if (grid.size < 3) return -1
        val w = grid[0]; val h = grid[1]; val n = grid[2]
        if (w <= 0 || h <= 0 || tx < 0 || ty < 0 || tx >= w || ty >= h) return -1
        var clickedId = 0
        val target = ty * w + tx
        var i = 3
        var k = 0
        while (k < n && i + 1 < grid.size) {
            if (grid[i] == target) { clickedId = grid[i + 1]; break }
            i += 2; k++
        }
        if (clickedId <= 0) return -1
        return tilingTemplateBlocks().indexOfFirst { tilingBlockIds(it).contains(clickedId) }
    }

    private fun isStandardTilingBlock(b: MapTilesetBlock): Boolean =
        b.cols == 3 && (b.rows == 7 || b.rows == 10)

    /**
     * 平铺对象 13 个角色实际瓦片 id, 顺序与引擎角色一致:
     * [0]中心 [1]上 [2]右 [3]下 [4]左 [5]左上 [6]右上 [7]左下 [8]右下
     * [9]内左上 [10]内右上 [11]内左下 [12]内右下
     */
    fun tilingRoleTileIds(o: TilingObject): List<Int> {
        if (o.roleIds.size == 13 && o.roleIds.any { it > 0 }) return o.roleIds
        if (o.gridCols > 0 && o.gridRows > 0) return List(13) { 0 }
        val blk = tilesetBlocks.firstOrNull { tilingBlockIds(it) == o.tileIds }
        if (blk != null && !isStandardTilingBlock(blk)) {
            val ids = tilingBlockIds(blk)
            val center = o.centerId.takeIf { ids.contains(it) } ?: ids.firstOrNull() ?: 0
            val idx = ids.indexOf(center)
            if (idx >= 0 && blk.cols > 0) {
                val c = idx % blk.cols
                val r = idx / blk.cols
                fun at(cc: Int, rr: Int): Int =
                    if (cc in 0 until blk.cols && rr in 0 until blk.rows) ids[rr * blk.cols + cc] else 0
                return listOf(
                    center,
                    at(c, r - 1), at(c + 1, r), at(c, r + 1), at(c - 1, r),
                    at(c - 1, r - 1), at(c + 1, r - 1), at(c - 1, r + 1), at(c + 1, r + 1),
                    at(c - 1, r - 1), at(c + 1, r - 1), at(c - 1, r + 1), at(c + 1, r + 1)
                )
            }
        }
        return tilingRoleLocals.map { o.tileIds.getOrElse(it) { 0 } }
    }

    /**
     * 把当前选中的平铺对象绑定到点击处的任意源地块集块, 并设置对应外八(mode=0)/内四(mode=1)标记; 不动其他对象.
     * 标准 3×7/3×10 块沿用固定 13 角色; 自定义块按点击位置部署:
     *  - 外八: 以点击格为中心的 3×3 (中心+外八)
     *  - 内四九格: 以点击格为中心的 3×3 四角
     *  - 内四四格(inner2x2): 以点击格为左上的 2×2 四格
     */
    fun bindTilingObjectBlock(id: Int, b: MapTilesetBlock, clickedTile: Int, mode: Int, inner2x2: Boolean = false) {
        if (id <= 0) return
        val i = tilingObjects.indexOfFirst { it.id == id }
        if (i < 0) return
        val ids = tilingBlockIds(b)
        val o = tilingObjects[i]
        val same = o.tileIds == ids
        val outer = if (same) (o.outerSet || mode == 0) else (mode == 0)
        val inner = if (same) (o.innerSet || mode == 1) else (mode == 1)
        if (isStandardTilingBlock(b)) {
            val center = tilingBlockCenter(b)
            val n = o.copy(
                blockName = b.name, centerId = center, tileIds = ids,
                outerSet = outer, innerSet = inner,
                outerType = if (same) o.outerType else -1,
                innerType = if (same) o.innerType else -1,
                roleIds = emptyList(), innerAnchor = 0, inner2x2 = false
            )
            if (n == o) return
            tilingObjects[i] = n
            persistTilingObjects()
            return
        }
        val idx = ids.indexOf(clickedTile)
        if (idx < 0) return
        val c = idx % b.cols
        val r = idx / b.cols
        fun at(cc: Int, rr: Int): Int =
            if (cc in 0 until b.cols && rr in 0 until b.rows) ids[rr * b.cols + cc] else 0
        val roles = if (same) tilingRoleTileIds(o).toMutableList() else MutableList(13) { 0 }
        if (roles.size != 13) {
            while (roles.size < 13) roles.add(0)
        }
        var newInnerAnchor = if (same) o.innerAnchor else 0
        var newInner2x2 = if (same) o.inner2x2 else false
        if (mode == 0) {
            // 外八: 以当前点击位置为中心部署 3×3
            roles[0] = clickedTile
            roles[1] = at(c, r - 1)
            roles[2] = at(c + 1, r)
            roles[3] = at(c, r + 1)
            roles[4] = at(c - 1, r)
            roles[5] = at(c - 1, r - 1)
            roles[6] = at(c + 1, r - 1)
            roles[7] = at(c - 1, r + 1)
            roles[8] = at(c + 1, r + 1)
        } else {
            // 内四: 九格=以点击为中心的 3×3 四角; 四格=以点击为左上的 2×2
            if (inner2x2) {
                roles[9] = at(c, r)
                roles[10] = at(c + 1, r)
                roles[11] = at(c, r + 1)
                roles[12] = at(c + 1, r + 1)
            } else {
                roles[9] = at(c - 1, r - 1)
                roles[10] = at(c + 1, r - 1)
                roles[11] = at(c - 1, r + 1)
                roles[12] = at(c + 1, r + 1)
            }
            newInnerAnchor = clickedTile
            newInner2x2 = inner2x2
        }
        val center = if (roles[0] > 0) roles[0] else clickedTile
        val n = o.copy(
            blockName = b.name, centerId = center, tileIds = ids, roleIds = roles,
            outerSet = outer, innerSet = inner,
            outerType = if (same) o.outerType else -1,
            innerType = if (same) o.innerType else -1,
            innerAnchor = newInnerAnchor, inner2x2 = newInner2x2
        )
        if (n == o) return
        tilingObjects[i] = n
        persistTilingObjects()
    }

    /** 切换当前对象内四布局(九格 3×3 / 四格 2×2), 用保存的点击锚点重新部署内四角色. */
    fun setTilingInnerLayout(id: Int, inner2x2: Boolean) {
        val i = tilingObjects.indexOfFirst { it.id == id }
        if (i < 0) return
        val o = tilingObjects[i]
        if (o.gridCols > 0 && o.gridRows > 0 && o.tileIds.size == o.gridCols * o.gridRows) {
            val cols = o.gridCols
            val rows = o.gridRows
            val ids = o.tileIds
            val anchorRaw = if (o.innerAnchor > 0) o.innerAnchor else if (o.innerSet) o.centerId else 0
            val idx = if (anchorRaw > 0) ids.indexOf(anchorRaw) else -1
            if (idx < 0) {
                if (o.inner2x2 != inner2x2) {
                    tilingObjects[i] = o.copy(inner2x2 = inner2x2)
                    persistTilingObjects()
                }
                return
            }
            val c = idx % cols
            val r = idx / cols
            fun at(cc: Int, rr: Int): Int =
                if (cc in 0 until cols && rr in 0 until rows) ids[rr * cols + cc] else 0
            fun cellOf(cc: Int, rr: Int): Int =
                if (cc in 0 until cols && rr in 0 until rows) rr * cols + cc else -1
            val roles = tilingRoleTileIds(o).toMutableList()
            while (roles.size < 13) roles.add(0)
            val cells = if (o.roleCells.size == 13) o.roleCells.toMutableList() else MutableList(13) { -1 }
            while (cells.size < 13) cells.add(-1)
            if (inner2x2) {
                roles[9] = at(c, r); cells[9] = cellOf(c, r)
                roles[10] = at(c + 1, r); cells[10] = cellOf(c + 1, r)
                roles[11] = at(c, r + 1); cells[11] = cellOf(c, r + 1)
                roles[12] = at(c + 1, r + 1); cells[12] = cellOf(c + 1, r + 1)
            } else {
                roles[9] = at(c - 1, r - 1); cells[9] = cellOf(c - 1, r - 1)
                roles[10] = at(c + 1, r - 1); cells[10] = cellOf(c + 1, r - 1)
                roles[11] = at(c - 1, r + 1); cells[11] = cellOf(c - 1, r + 1)
                roles[12] = at(c + 1, r + 1); cells[12] = cellOf(c + 1, r + 1)
            }
            val n = o.copy(
                roleIds = roles, roleCells = cells,
                inner2x2 = inner2x2, innerSet = true, innerAnchor = anchorRaw
            )
            if (n == o) return
            tilingObjects[i] = n
            persistTilingObjects()
            return
        }
        val blk = tilesetBlocks.firstOrNull { tilingBlockIds(it) == o.tileIds } ?: run {
            if (o.inner2x2 != inner2x2) {
                tilingObjects[i] = o.copy(inner2x2 = inner2x2)
                persistTilingObjects()
            }
            return
        }
        if (isStandardTilingBlock(blk)) return
        val ids = tilingBlockIds(blk)
        val anchorRaw = if (o.innerAnchor > 0) o.innerAnchor else if (o.innerSet) o.centerId else 0
        val anchor = anchorRaw.takeIf { ids.contains(it) }
        if (anchor == null) {
            if (o.inner2x2 != inner2x2) {
                tilingObjects[i] = o.copy(inner2x2 = inner2x2)
                persistTilingObjects()
            }
            return
        }
        val idx = ids.indexOf(anchor)
        val c = idx % blk.cols
        val r = idx / blk.cols
        fun at(cc: Int, rr: Int): Int =
            if (cc in 0 until blk.cols && rr in 0 until blk.rows) ids[rr * blk.cols + cc] else 0
        val roles = tilingRoleTileIds(o).toMutableList()
        while (roles.size < 13) roles.add(0)
        if (inner2x2) {
            roles[9] = at(c, r)
            roles[10] = at(c + 1, r)
            roles[11] = at(c, r + 1)
            roles[12] = at(c + 1, r + 1)
        } else {
            roles[9] = at(c - 1, r - 1)
            roles[10] = at(c + 1, r - 1)
            roles[11] = at(c - 1, r + 1)
            roles[12] = at(c + 1, r + 1)
        }
        val n = o.copy(roleIds = roles, inner2x2 = inner2x2, innerSet = true, innerAnchor = anchor)
        if (n == o) return
        tilingObjects[i] = n
        persistTilingObjects()
    }

    /** 组装块稀疏网格快照 [w,h,count,idx,id,...] → 密集网格 ids(w*h, 空=0). */
    fun assembledGridDense(grid: IntArray): IntArray {
        val w = grid.getOrNull(0) ?: 0
        val h = grid.getOrNull(1) ?: 0
        if (w <= 0 || h <= 0 || w > 4096 || h > 4096 || w * h > 4_000_000) return IntArray(0)
        val out = IntArray(w * h)
        val count = grid.getOrNull(2)?.coerceIn(0, ((grid.size - 3) / 2).coerceAtLeast(0)) ?: 0
        for (k in 0 until count) {
            val idx = grid[3 + k * 2]
            val id = grid[4 + k * 2]
            if (id > 0 && idx >= 0 && idx < out.size) out[idx] = id
        }
        return out
    }

    /** 从组装块创建集新建一个平铺对象(绑定该创建集的自定义网格; 之后用外八/内四工具点格子部署角色). */
    fun createTilingObjectFromAssembled(
        setId: Int, setName: String, cols: Int, rows: Int, dense: IntArray
    ): TilingObject? {
        if (setId <= 0 || cols <= 0 || rows <= 0 || dense.size != cols * rows) return null
        val id = (tilingObjects.maxOfOrNull { it.id } ?: 0) + 1
        val centerCell = (rows / 2) * cols + (cols / 2)
        val center = dense.getOrNull(centerCell)?.takeIf { it > 0 }
            ?: dense.firstOrNull { it > 0 } ?: 0
        val name = setName.trim().ifBlank { i18n("平铺对象$id", "tiling object$id", "Objek ubin$id", "Объект плитки$id") }.take(40)
        val o = TilingObject(
            id = id, name = name, props = "", layerIndex = -1,
            blockName = setName, centerId = center,
            tileIds = dense.toList(),
            gridCols = cols, gridRows = rows, assembledSetId = setId,
        )
        tilingObjects.add(o)
        val ordered = tilingObjectsInPanelOrder()
        if (ordered.none { it.id == enabledTilingId }) {
            enabledTilingId = o.id
            activeTab()?.tilingEnabledId = enabledTilingId
        }
        persistTilingObjects()
        return o
    }

    /**
     * 把当前平铺对象绑定到组装块创建集网格的点击格并部署外八(mode=0)/内四(mode=1)角色.
     * 与源地块集自定义块同语义: 外八以点击格为中心 3×3; 内四九格以点击格为中心 3×3 四角 / 四格以点击格为左上 2×2.
     */
    fun bindTilingObjectAssembled(
        id: Int, setId: Int, setName: String, cols: Int, rows: Int, dense: IntArray,
        clickedTile: Int, clickedCol: Int, clickedRow: Int, mode: Int, inner2x2: Boolean = false
    ) {
        if (id <= 0 || cols <= 0 || rows <= 0 || dense.size != cols * rows) return
        if (clickedTile <= 0 || clickedCol !in 0 until cols || clickedRow !in 0 until rows) return
        val i = tilingObjects.indexOfFirst { it.id == id }
        if (i < 0) return
        val o = tilingObjects[i]
        val ids = dense.toList()
        val same = o.gridCols == cols && o.gridRows == rows &&
            o.assembledSetId == setId && o.tileIds == ids
        val outer = if (same) (o.outerSet || mode == 0) else (mode == 0)
        val inner = if (same) (o.innerSet || mode == 1) else (mode == 1)
        fun cellOf(cc: Int, rr: Int): Int =
            if (cc in 0 until cols && rr in 0 until rows) rr * cols + cc else -1
        fun at(cc: Int, rr: Int): Int {
            val k = cellOf(cc, rr)
            return if (k >= 0) dense[k] else 0
        }
        val roles = if (same) tilingRoleTileIds(o).toMutableList() else MutableList(13) { 0 }
        while (roles.size < 13) roles.add(0)
        val cells = if (same && o.roleCells.size == 13) o.roleCells.toMutableList() else MutableList(13) { -1 }
        while (cells.size < 13) cells.add(-1)
        var newInnerAnchor = if (same) o.innerAnchor else 0
        var newInner2x2 = if (same) o.inner2x2 else false
        if (mode == 0) {
            roles[0] = clickedTile
            cells[0] = clickedRow * cols + clickedCol
            val offs = intArrayOf(0, -1, 1, 0, 0, 1, -1, 0, -1, -1, 1, -1, -1, 1, 1, 1)
            for (role in 1..8) {
                val dc = offs[(role - 1) * 2]
                val dr = offs[(role - 1) * 2 + 1]
                roles[role] = at(clickedCol + dc, clickedRow + dr)
                cells[role] = cellOf(clickedCol + dc, clickedRow + dr)
            }
        } else {
            if (inner2x2) {
                roles[9] = at(clickedCol, clickedRow); cells[9] = cellOf(clickedCol, clickedRow)
                roles[10] = at(clickedCol + 1, clickedRow); cells[10] = cellOf(clickedCol + 1, clickedRow)
                roles[11] = at(clickedCol, clickedRow + 1); cells[11] = cellOf(clickedCol, clickedRow + 1)
                roles[12] = at(clickedCol + 1, clickedRow + 1); cells[12] = cellOf(clickedCol + 1, clickedRow + 1)
            } else {
                roles[9] = at(clickedCol - 1, clickedRow - 1); cells[9] = cellOf(clickedCol - 1, clickedRow - 1)
                roles[10] = at(clickedCol + 1, clickedRow - 1); cells[10] = cellOf(clickedCol + 1, clickedRow - 1)
                roles[11] = at(clickedCol - 1, clickedRow + 1); cells[11] = cellOf(clickedCol - 1, clickedRow + 1)
                roles[12] = at(clickedCol + 1, clickedRow + 1); cells[12] = cellOf(clickedCol + 1, clickedRow + 1)
            }
            newInnerAnchor = clickedTile
            newInner2x2 = inner2x2
        }
        val center = if (roles[0] > 0) roles[0] else clickedTile
        val n = o.copy(
            blockName = setName.ifBlank { o.blockName }, centerId = center, tileIds = ids,
            roleIds = roles, roleCells = cells,
            gridCols = cols, gridRows = rows, assembledSetId = setId,
            outerSet = outer, innerSet = inner,
            outerType = if (same) o.outerType else -1,
            innerType = if (same) o.innerType else -1,
            innerAnchor = newInnerAnchor, inner2x2 = newInner2x2
        )
        if (n == o) return
        tilingObjects[i] = n
        persistTilingObjects()
    }

    /** 把当前选中的平铺对象绑定到点击处的源地块集模板, 并设置对应外八(mode=0)/内四(mode=1)标记; 不动其他对象. */
    fun bindTilingObjectTemplate(id: Int, tplIdx: Int, mode: Int) {
        val b = tilingTemplateBlocks().getOrNull(tplIdx) ?: return
        bindTilingObjectBlock(id, b, 0, mode)
    }

    // ---- 平铺对象(可平铺处理单元) ----
    private fun tilingObjectFromBlock(block: MapTilesetBlock, id: Int, name: String, preferTile: Int = 0): TilingObject {
        val ids = tilingBlockIds(block)
        val center = tilingBlockCenter(block, preferTile)
        return TilingObject(
            id = id, name = name, props = "", layerIndex = -1,
            blockName = block.name, centerId = center, tileIds = ids
        )
    }

    fun createTilingObject(block: MapTilesetBlock, preferTile: Int = 0): TilingObject {
        val id = (tilingObjects.maxOfOrNull { it.id } ?: 0) + 1
        val o = tilingObjectFromBlock(block, id, i18n("平铺对象$id", "tiling object$id", "Objek ubin$id", "Объект плитки$id"), preferTile)
        tilingObjects.add(o)
        // 平铺对象单选: 若当前没有有效选中对象, 默认选中列表第一个
        val ordered = tilingObjectsInPanelOrder()
        if (ordered.none { it.id == enabledTilingId }) {
            enabledTilingId = ordered.first().id
            activeTab()?.tilingEnabledId = enabledTilingId
        }
        persistTilingObjects()
        return o
    }

    /** 左栏「新建平铺对象」: 打开平铺衔接对象面板并请求新建(识别到源地块集后自动弹编辑框). */
    fun openNewTilingObject() {
        showTilingObjects = true
        requestNewTilingObject = true
        showLayers = false
        showMinimap = false
        showMoreTools = false
        showAdjust = false
        showSettingsMenu = false
        showToolSub = false
    }

    /** 平铺对象单选: 兼容旧调用, 永远只选中当前这一个(不可取消成未选). */
    fun toggleTilingEnabled(id: Int) {
        selectTilingEnabled(id)
    }

    /** 点击平铺对象行: 直接切换当前选中/启用的平铺对象(全局单选, 不取消). */
    fun selectTilingEnabled(id: Int) {
        if (id <= 0 || id == enabledTilingId) return
        if (tilingObjects.none { it.id == id }) return
        enabledTilingId = id
        activeTab()?.tilingEnabledId = id
        saveNow()
        pushTilingForced()
    }

    /** 平铺对象必须始终单选: 列表非空且当前选中失效时自动选第一个; 列表为空时清空选中. */
    fun ensureTilingSelection() {
        val ordered = tilingObjectsInPanelOrder()
        if (ordered.isEmpty()) {
            if (enabledTilingId != -1) {
                enabledTilingId = -1
                activeTab()?.tilingEnabledId = -1
                saveNow()
                pushTilingForced()
            }
            return
        }
        if (ordered.none { it.id == enabledTilingId }) {
            enabledTilingId = ordered.first().id
            activeTab()?.tilingEnabledId = enabledTilingId
            saveNow()
            pushTilingForced()
        }
    }

    /** 平铺衔接对象面板的显示顺序(各平铺层位分到的对象, 再未分类); 长按上下滑切换按此顺序. */
    fun tilingObjectsInPanelOrder(): List<TilingObject> {
        val meta = layerMeta
        if (meta.isEmpty()) return tilingObjects.toList()
        val out = ArrayList<TilingObject>(tilingObjects.size)
        for (i in meta.indices) out += tilingObjects.filter { it.layerIndex == i }
        out += tilingObjects.filter { it.layerIndex < 0 || it.layerIndex >= meta.size }
        return out
    }

    /** 列表长按切换开始: 若当前没有有效选中对象, 默认选中列表第一个. */
    fun beginQuickTilingSelect() {
        val ordered = tilingObjectsInPanelOrder()
        if (ordered.isNotEmpty() && ordered.none { it.id == enabledTilingId }) {
            selectTilingEnabled(ordered.first().id)
        }
    }

    /** 对象列表长按上下滑: 按面板显示顺序切换当前平铺对象(上滑=-1 上一个, 下滑=+1 下一个). */
    fun quickStepTiling(delta: Int) {
        val ordered = tilingObjectsInPanelOrder()
        if (ordered.isEmpty()) return
        val cur = ordered.indexOfFirst { it.id == enabledTilingId }
        val next = if (cur < 0) {
            if (delta >= 0) 0 else ordered.lastIndex
        } else {
            (cur + delta).coerceIn(0, ordered.lastIndex)
        }
        if (ordered[next].id != enabledTilingId) selectTilingEnabled(ordered[next].id)
    }

    /**
     * 每块 13 角色在源块内的局部瓦片下标(中心/外八/内四), 与引擎 kTilingRoles 一致.
     * 局部 4 = 中心; 0,1,2,3,5,6,7,8 = 外八; 12,14,18,20 = 内四.
     */
    private val tilingRoleLocals = intArrayOf(4, 1, 5, 7, 3, 0, 2, 6, 8, 12, 14, 18, 20)

    /** 取瓦片平均颜色(仅不透明像素); 全透明/无像素返回 null. */
    private fun tileColorSignature(tileId: Int): FloatArray? {
        val bmp = tileset ?: return null
        val cols = tsCols
        val tw = tsTileW
        val th = tsTileH
        if (tileId <= 0 || cols <= 0 || tw <= 0 || th <= 0) return null
        val zero = tileId - 1
        val c = zero % cols
        val r = zero / cols
        val m = tsMargin.coerceAtLeast(0)
        val sp = tsSpacing.coerceAtLeast(0)
        val sx = m + c * (tw + sp)
        val sy = m + r * (th + sp)
        if (sx < 0 || sy < 0 || sx + tw > bmp.width || sy + th > bmp.height) return null
        val px = IntArray(tw * th)
        try {
            bmp.getPixels(px, 0, tw, sx, sy, tw, th)
        } catch (_: Throwable) {
            return null
        }
        var cnt = 0
        var sr = 0f
        var sg = 0f
        var sb = 0f
        for (v in px) {
            val a = v ushr 24
            if (a < 8) continue
            cnt++
            sr += (v shr 16) and 0xFF
            sg += (v shr 8) and 0xFF
            sb += v and 0xFF
        }
        if (cnt == 0) return null
        return floatArrayOf(sr / cnt, sg / cnt, sb / cnt)
    }

    private fun colorDistance(a: FloatArray, b: FloatArray): Float =
        (kotlin.math.abs(a[0] - b[0]) + kotlin.math.abs(a[1] - b[1]) + kotlin.math.abs(a[2] - b[2])) / 3f

    private fun minColorDistance(sig: FloatArray, refs: List<FloatArray>): Float {
        var best = Float.MAX_VALUE
        for (r in refs) {
            val d = colorDistance(sig, r)
            if (d < best) best = d
        }
        return best
    }

    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > 3) return 99
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = tmp
            }
        }
        return dp[b.length]
    }

    /** 瓦片精确像素哈希(全透明归一为 0, 其余逐像素完全一致才算同图); 越界/无图返回 null. */
    private fun exactTileHash(
        id: Int, bmp: android.graphics.Bitmap?, cols: Int, tw: Int, th: Int,
        margin: Int, spacing: Int, buf: IntArray,
    ): Long? {
        if (id <= 0 || bmp == null || cols <= 0 || tw <= 0 || th <= 0) return null
        if (tw * th > buf.size) return null
        val zero = id - 1
        val c = zero % cols
        val r = zero / cols
        val sx = margin + c * (tw + spacing)
        val sy = margin + r * (th + spacing)
        if (sx < 0 || sy < 0 || sx + tw > bmp.width || sy + th > bmp.height) return null
        try {
            bmp.getPixels(buf, 0, tw, sx, sy, tw, th)
        } catch (_: Throwable) { return null }
        var h = -3750763034362895579L
        for (i in 0 until tw * th) {
            val v = buf[i]
            val nv = if ((v ushr 24) < 8) 0 else v
            h = (h xor nv.toLong()) * 1099511628211L
        }
        return h
    }

    /** 合并集里所有地块 id(按源地块集块顺序). */
    private fun allMergedTileIds(): List<Int> {
        val out = LinkedHashSet<Int>()
        for (b in tilesetBlocks) out.addAll(tilingBlockIds(b))
        return out.toList()
    }

    /**
     * 归一化中心地块类型地块列表: 中心地块类型必须是完全一样图像的地块.
     * 多选里若混入不同图像, 自动挑选数量最多的一组同图像地块, 并自动补全合并集里所有同图像副本;
     * 无图集/异常时退回原去重列表.
     */
    private fun normalizeSameImageCenterIds(ids: List<Int>): List<Int> {
        val uniq = ids.filter { it > 0 }.distinct()
        if (uniq.isEmpty()) return emptyList()
        val bmp = tileset ?: return uniq
        val cols = tsCols; val tw = tsTileW; val th = tsTileH
        if (cols <= 0 || tw <= 0 || th <= 0) return uniq
        val mg = tsMargin.coerceAtLeast(0); val sp = tsSpacing.coerceAtLeast(0)
        val buf = IntArray(tw * th)
        val hashCache = HashMap<Int, Long>()
        fun h(id: Int): Long? = hashCache.getOrPut(id) {
            exactTileHash(id, bmp, cols, tw, th, mg, sp, buf) ?: Long.MIN_VALUE
        }.let { if (it == Long.MIN_VALUE) null else it }
        // 先按选中地块自身分组, 选数量最多的一组(并列取先出现)
        val groups = LinkedHashMap<Long, ArrayList<Int>>()
        for (id in uniq) {
            val hh = h(id) ?: continue
            groups.getOrPut(hh) { ArrayList() }.add(id)
        }
        if (groups.isEmpty()) return uniq
        var bestGroup: ArrayList<Int>? = null
        for (g in groups.values) if (bestGroup == null || g.size > bestGroup!!.size) bestGroup = g
        val ref = bestGroup!!.firstOrNull() ?: return uniq
        val refHash = h(ref) ?: return uniq
        // 自动挑选合并集里全部同图像地块(包括不同块的复制品)
        val expanded = ArrayList<Int>()
        for (id in allMergedTileIds()) {
            if (h(id) == refHash) expanded.add(id)
        }
        if (expanded.isEmpty()) return uniq
        // 参考地块放第一位, 保证引擎 centerOfType 取到的规范中心就是它
        if (expanded.remove(ref)) expanded.add(0, ref)
        return expanded
    }

    /**
     * 根据当前全部源地块集块一键自动生成平铺:
     *  - 只接受 3×7 / 3×10 且 13 个角色瓦片都有不透明像素的块(跳过 Nothing/透明无像素块);
     *  - 解析块名 "<A> <B> - 形状", 用中心瓦片颜色与各同名地形块(如 X X)参考色比对来修正
     *    实际内部/外部地形(部分块名字顺序与中心瓦片实际地形相反); 合并拼写近似地形名;
     *  - 中心地块类型必须是完全一样图像的地块: 每种地形自动挑选最通用/纯地形块的中心图像,
     *    类型只收该图像完全一致(精确像素哈希)的全部地块副本, 不混入其它外观变体;
     *  - 为每个有效块创建/更新平铺对象并自动设置外八+内四、outerType/innerType, 并自动挑选
     *    块内与中心类型同图像的中心瓦片(块内没有时取合并集里的同图像地块);
     *  - 清理上次自动生成但已失效的对象/命名地形类型; 自定义对象保留并同样只保留同图像中心.
     */
    fun autoGenerateTiling(): AutoTilingGenResult {
        val allBlocks = tilingTemplateBlocks()
        if (allBlocks.isEmpty()) return AutoTilingGenResult(0, 0, 0, 0)
        val allTemplateIds: Set<List<Int>> = allBlocks.map { tilingBlockIds(it) }.toSet()
        val roleLocals = tilingRoleLocals

        data class BlkInfo(
            val block: MapTilesetBlock,
            val ids: List<Int>,
            val rawA: String,
            val rawB: String,
            val centerId: Int,
            val centerSig: FloatArray,
        )

        // 原始地形名解析(外部名在前, 中心名在后)
        fun rawTokens(name: String): Pair<String, String> {
            val base = name.substringBefore(" - ").trim()
            val toks = base.split(Regex("\\s+")).filter { it.isNotBlank() }
            val a = toks.getOrNull(0) ?: "默认地形"
            val b = toks.getOrNull(1) ?: a
            return Pair(a, b)
        }
        val tokenCounts = HashMap<String, Int>()
        for (b in allBlocks) {
            val (a, c) = rawTokens(b.name)
            tokenCounts[a] = (tokenCounts[a] ?: 0) + 1
            tokenCounts[c] = (tokenCounts[c] ?: 0) + 1
        }
        // 相近拼写合并(如 ShalowWater→ShallowWater, LandGrass→LongGrass)
        val canonical = HashMap<String, String>()
        for (t in tokenCounts.keys) {
            var best = t
            var bestD = 99
            for (u in tokenCounts.keys) {
                if (u == t) continue
                if ((tokenCounts[u] ?: 0) < (tokenCounts[t] ?: 0)) continue
                val d = editDistance(t, u)
                if (d in 1..2 && d < bestD) {
                    bestD = d
                    best = u
                }
            }
            canonical[t] = best
        }
        fun canon(t: String): String = canonical[t] ?: t

        // 读取每块 13 个角色瓦片; 任一角色全透明/无像素则视为无效块跳过
        val infos = ArrayList<BlkInfo>()
        for (b in allBlocks) {
            val ids = tilingBlockIds(b)
            var valid = true
            var centerSig: FloatArray? = null
            for ((ri, loc) in roleLocals.withIndex()) {
                val tid = ids.getOrNull(loc) ?: 0
                val sig = tileColorSignature(tid)
                if (sig == null) {
                    valid = false
                    break
                }
                if (ri == 0) centerSig = sig
            }
            if (!valid || centerSig == null) continue
            val centerId = ids.getOrNull(b.cols + 1) ?: 0
            if (centerId <= 0) continue
            val (ra, rb) = rawTokens(b.name)
            infos.add(BlkInfo(b, ids, canon(ra), canon(rb), centerId, centerSig))
        }
        if (infos.isEmpty()) return AutoTilingGenResult(0, 0, 0, 0)

        // 参考色初始化: 同名地形块(X X)的中心瓦片必然是地形 X
        val refs = HashMap<String, MutableList<FloatArray>>()
        fun addRef(name: String, sig: FloatArray) {
            val list = refs.getOrPut(name) { ArrayList() }
            // 避免重复参考过多
            if (list.size < 12) list.add(sig)
        }
        for (info in infos) {
            if (info.rawA == info.rawB) addRef(info.rawA, info.centerSig)
        }
        // 迭代判断每块真实的内部/外部地形: 中心瓦片颜色更接近哪个地形参考
        val orientation = arrayOfNulls<Pair<String, String>>(infos.size)
        var changed = true
        while (changed) {
            changed = false
            for (i in infos.indices) {
                if (orientation[i] != null) continue
                val info = infos[i]
                val a = info.rawA
                val b = info.rawB
                if (a == b) {
                    orientation[i] = Pair(a, b)
                    changed = true
                    continue
                }
                val ra = refs[a]
                val rb = refs[b]
                if (ra != null && rb != null) {
                    val da = minColorDistance(info.centerSig, ra)
                    val db = minColorDistance(info.centerSig, rb)
                    val inner = if (da + 6f < db) a else b
                    val outer = if (inner == a) b else a
                    orientation[i] = Pair(outer, inner)
                    addRef(inner, info.centerSig)
                    changed = true
                } else if (ra != null || rb != null) {
                    val knownName = if (ra != null) a else b
                    val knownRefs = (ra ?: rb)!!
                    val d = minColorDistance(info.centerSig, knownRefs)
                    val inner = if (d < 28f) knownName else (if (knownName == a) b else a)
                    val outer = if (inner == a) b else a
                    orientation[i] = Pair(outer, inner)
                    addRef(inner, info.centerSig)
                    changed = true
                }
            }
        }
        for (i in infos.indices) {
            if (orientation[i] == null) {
                val info = infos[i]
                orientation[i] = Pair(info.rawA, info.rawB)
                addRef(info.rawB, info.centerSig)
            }
        }

        // 有效地形顺序 + 每种地形的真实中心瓦片(只取有效不透明块的中心)
        val terrainOrder = LinkedHashSet<String>()
        val centerTiles = HashMap<String, LinkedHashSet<Int>>()
        for (i in infos.indices) {
            val (outer, inner) = orientation[i]!!
            terrainOrder.add(outer)
            terrainOrder.add(inner)
            centerTiles.getOrPut(inner) { LinkedHashSet() }.add(infos[i].centerId)
        }

        // 平铺单位 = 周围外八+内四角色地块(不含中心); 中心只是绘制工具, 可为相同地块
        val terrainUnits = HashMap<String, LinkedHashSet<Int>>()
        for (i in infos.indices) {
            val (_, inner) = orientation[i]!!
            val ids = infos[i].ids
            val set = terrainUnits.getOrPut(inner) { LinkedHashSet() }
            for (ri in 1 until roleLocals.size) {
                val tid = ids.getOrElse(roleLocals[ri]) { 0 }
                if (tid > 0) set.add(tid)
            }
        }

        // ---- 图像去重: 精确像素哈希 + 合并集同图像分组(中间工具地块保持完全一样图像) ----
        val bmp = tileset
        val pxBuf = IntArray(tsTileW * tsTileH)
        val hashCache = HashMap<Int, Long?>()
        fun th(id: Int): Long? {
            if (hashCache.containsKey(id)) return hashCache[id]
            val h = exactTileHash(id, bmp, tsCols, tsTileW, tsTileH,
                tsMargin.coerceAtLeast(0), tsSpacing.coerceAtLeast(0), pxBuf)
            hashCache[id] = h
            return h
        }
        val hashToIds = HashMap<Long, ArrayList<Int>>()
        if (bmp != null) {
            for (id in allMergedTileIds()) {
                val h = th(id) ?: continue
                hashToIds.getOrPut(h) { ArrayList() }.add(id)
            }
        }
        // 每种地形自动挑选一个规范中心图像: 优先同名纯地形块(X X)的中心; 否则候选块数最多者
        val terrainCenterHash = HashMap<String, Long>()
        val centerIdsForType = HashMap<String, List<Int>>()
        for (name in terrainOrder) {
            val counts = LinkedHashMap<Long, Int>()
            var pureHash: Long? = null
            for (i in infos.indices) {
                val (_, inner) = orientation[i]!!
                if (inner != name) continue
                val h = th(infos[i].centerId) ?: continue
                counts[h] = (counts[h] ?: 0) + 1
                val info = infos[i]
                if (pureHash == null && info.rawA == info.rawB && info.rawA == name) pureHash = h
            }
            var bestHash: Long? = null
            var bestScore = Long.MIN_VALUE
            for ((h, cnt) in counts) {
                val score = cnt.toLong() * 10L +
                    (if (h == pureHash) 100L else 0L) +
                    (hashToIds[h]?.size ?: 0).toLong()
                if (score > bestScore) { bestScore = score; bestHash = h }
            }
            if (bestHash != null) {
                terrainCenterHash[name] = bestHash
                val same = hashToIds[bestHash]
                if (same != null && same.isNotEmpty()) centerIdsForType[name] = same.toList()
            }
        }

        // 所有可能由自动生成产生的旧命名地形类型(含被跳过/拼写变体)
        val oldAutoNames = HashSet<String>()
        for (b in allBlocks) {
            val (a, c) = rawTokens(b.name)
            oldAutoNames.add(a); oldAutoNames.add(c)
            oldAutoNames.add(canon(a)); oldAutoNames.add(canon(c))
        }
        val retained = centerTypes.filter { it.name !in oldAutoNames }
        val oldTypesByName = centerTypes.filter { it.name !in oldAutoNames }.associateBy { it.name } // none of auto names
        val oldAutoByName = centerTypes.filter { it.name in oldAutoNames }.associateBy { it.name }
        val newTypes = ArrayList<CenterType>()
        val typeIdByName = HashMap<String, Int>()
        var nextTypeId = (centerTypes.maxOfOrNull { it.id } ?: 0) + 1
        var createdTypes = 0
        for (name in terrainOrder) {
            val ids = (centerIdsForType[name] ?: centerTiles[name]?.toList() ?: emptyList())
                .ifEmpty { centerTiles[name]?.toList() ?: emptyList() }
            val existing = oldAutoByName[name] ?: oldTypesByName[name]
            val unitIds = terrainUnits[name]?.toList() ?: emptyList()
            if (existing != null) {
                newTypes.add(CenterType(existing.id, name, ids, unitIds))
                typeIdByName[name] = existing.id
            } else {
                val id = nextTypeId++
                newTypes.add(CenterType(id, name, ids, unitIds))
                typeIdByName[name] = id
                createdTypes++
            }
        }
        // 同名旧类型(可能多条)只保留最新合并后的一条; 其余旧手动类型保留在后
        val mergedIds = newTypes.map { it.id }.toSet()
        val extraRetained = retained.filter { it.id !in mergedIds && it.name !in terrainOrder }
            .map { ct ->
                val norm = normalizeSameImageCenterIds(ct.tileIds)
                if (norm != ct.tileIds) ct.copy(tileIds = norm) else ct
            }
        centerTypes.clear()
        centerTypes.addAll(newTypes)
        centerTypes.addAll(extraRetained)

        // 平铺对象: 现有匹配模板块的全部重建/更新; 失效块对象删除; 自定义对象保留
        val existingTemplateObjs = LinkedHashMap<List<Int>, TilingObject>()
        val keptCustom = ArrayList<TilingObject>()
        for (o in tilingObjects) {
            if (o.gridCols == 0 && o.gridRows == 0 && o.tileIds in allTemplateIds) {
                if (!existingTemplateObjs.containsKey(o.tileIds)) existingTemplateObjs[o.tileIds] = o
            } else {
                keptCustom.add(o)
            }
        }
        var nextObjId = (tilingObjects.maxOfOrNull { it.id } ?: 0) + 1
        val usedNames = HashMap<String, Int>()
        for (o in keptCustom) {
            val nm = o.name.trim()
            if (nm.isNotEmpty()) usedNames[nm] = (usedNames[nm] ?: 0) + 1
        }
        val generated = ArrayList<TilingObject>()
        var created = 0
        for (i in infos.indices) {
            val info = infos[i]
            val (outerName, innerName) = orientation[i]!!
            val outerType = typeIdByName[outerName] ?: -1
            val innerType = typeIdByName[innerName] ?: -1
            // 自动挑选块内与中心类型规范图像完全一致的中心瓦片; 块内没有则取合并集同图像地块
            val innerHash = terrainCenterHash[innerName]
            var centerId = info.centerId
            if (innerHash != null) {
                val local4Ok = th(info.centerId) == innerHash
                if (!local4Ok) {
                    var picked = 0
                    for (loc in tilingRoleLocals) {
                        val tid = info.ids.getOrNull(loc) ?: 0
                        if (tid > 0 && th(tid) == innerHash) { picked = tid; break }
                    }
                    if (picked == 0) picked = hashToIds[innerHash]?.firstOrNull() ?: 0
                    if (picked > 0) centerId = picked
                }
            }
            val roleList = if (centerId != info.centerId) {
                tilingRoleLocals.mapIndexed { idx, loc ->
                    if (idx == 0) centerId else info.ids.getOrElse(loc) { 0 }
                }
            } else emptyList()
            val old = existingTemplateObjs[info.ids]
            if (old != null) {
                generated.add(
                    old.copy(
                        blockName = info.block.name,
                        centerId = centerId,
                        tileIds = info.ids,
                        outerSet = true,
                        innerSet = true,
                        outerType = outerType,
                        innerType = innerType,
                        inner2x2 = false,
                        innerAnchor = 0,
                        roleIds = roleList,
                    )
                )
                val nm = old.name.trim()
                if (nm.isNotEmpty()) usedNames[nm] = (usedNames[nm] ?: 0) + 1
            } else {
                val id = nextObjId++
                val baseName = info.block.name.trim().ifBlank { i18n("平铺对象$id", "tiling object$id", "Objek ubin$id", "Объект плитки$id") }.take(40)
                val seen = usedNames[baseName] ?: 0
                val name = if (seen == 0) baseName else "${baseName} (${seen + 1})".take(48)
                usedNames[baseName] = seen + 1
                generated.add(
                    TilingObject(
                        id = id,
                        name = name,
                        props = "",
                        layerIndex = -1,
                        blockName = info.block.name,
                        centerId = centerId,
                        tileIds = info.ids,
                        outerSet = true,
                        innerSet = true,
                        outerType = outerType,
                        innerType = innerType,
                        roleIds = roleList,
                    )
                )
                created++
            }
        }
        tilingObjects.clear()
        tilingObjects.addAll(keptCustom)
        tilingObjects.addAll(generated)

        val ordered = tilingObjectsInPanelOrder()
        if (ordered.none { it.id == enabledTilingId }) {
            enabledTilingId = ordered.firstOrNull()?.id ?: -1
        }
        activeTab()?.tilingEnabledId = enabledTilingId
        if (centerTypes.none { it.id == selectedCenterId }) {
            selectedCenterId = centerTypes.firstOrNull { it.tileIds.isNotEmpty() }?.id
                ?: centerTypes.firstOrNull()?.id ?: -1
            activeTab()?.centerSelectedId = selectedCenterId
        }
        persistTilingObjects()
        return AutoTilingGenResult(
            objects = tilingObjects.size,
            types = centerTypes.size,
            createdObjects = created,
            createdTypes = createdTypes,
        )
    }

    fun changeTilingMode(m: Int) {
        val v = if (m == 1) 1 else 0
        if (v == tilingMode) return
        tilingMode = v
        onTilingModeChanged?.invoke(v)
    }

    /** 启用的平铺对象对应的模板下标(与 buildTilingMeta / tilingTemplateBlocks 顺序一致); -1=未启用/找不到. */
    fun enabledTilingTemplateIndex(): Int {
        val o = tilingObjects.firstOrNull { it.id == enabledTilingId } ?: return -1
        if (o.gridCols > 0 && o.gridRows > 0) return -1
        val first = o.tileIds.firstOrNull() ?: return -1
        val tw = tsTileW.coerceAtLeast(1)
        return tilingTemplateBlocks().indexOfFirst { b ->
            (b.atlasRow * b.atlasCols + (b.x / tw) + 1) == first
        }
    }

    fun pushTilingForced() {
        onTilingForced?.invoke(enabledTilingTemplateIndex())
        onTilingMapConfig?.invoke(buildTilingMapConfigs())
    }

    fun updateTilingObject(
        id: Int,
        name: String,
        props: String,
        layerIndex: Int,
        outerType: Int? = null,
        innerType: Int? = null,
    ) {
        val i = tilingObjects.indexOfFirst { it.id == id }
        if (i < 0) return
        val old = tilingObjects[i]
        // null=保持原值; 显式选择时校验中心类型存在(<=0 或无效=清空并关闭对应外/内标记)
        val newOuter = if (outerType != null) {
            if (outerType > 0 && centerTypes.any { it.id == outerType }) outerType else -1
        } else old.outerType
        val newInner = if (innerType != null) {
            if (innerType > 0 && centerTypes.any { it.id == innerType }) innerType else -1
        } else old.innerType
        tilingObjects[i] = old.copy(
            name = name, props = props, layerIndex = layerIndex.coerceAtLeast(-1),
            outerType = newOuter,
            innerType = newInner,
            outerSet = if (outerType != null) newOuter > 0 else old.outerSet,
            innerSet = if (innerType != null) newInner > 0 else old.innerSet,
        )
        persistTilingObjects()
    }

    fun deleteTilingObject(id: Int) {
        val i = tilingObjects.indexOfFirst { it.id == id }
        if (i < 0) return
        tilingObjects.removeAt(i)
        // 删除后仍保持单选: 若删的是当前对象, 自动改选剩余列表第一个
        val ordered = tilingObjectsInPanelOrder()
        enabledTilingId = when {
            ordered.isEmpty() -> -1
            ordered.any { it.id == enabledTilingId } -> enabledTilingId
            else -> ordered.first().id
        }
        activeTab()?.tilingEnabledId = enabledTilingId
        persistTilingObjects()
    }

    /** 重新解析当前地图标签保存的 TSX 地块属性与自定义属性到 UI 镜像. */
    fun refreshTileProps() {
        tsTileProps = TileTsProps.fromJson(activeTab()?.tilePropsJson)
        tsCustomTileProps = TileTsProps.fromJson(activeTab()?.customTilePropsJson)
    }

    /** 设置当前地图标签的原版 TSX 地块属性(JSON)并刷新镜像. */
    fun setTilePropsJson(raw: String?) {
        activeTab()?.tilePropsJson = raw ?: ""
        tsTileProps = TileTsProps.fromJson(raw)
    }

    /** 设置当前地图标签的用户自定义地块属性(JSON)并刷新镜像. */
    fun setCustomTilePropsJson(raw: String?) {
        activeTab()?.customTilePropsJson = raw ?: ""
        tsCustomTileProps = TileTsProps.fromJson(raw)
    }

    // ---- Units 层 / Base64 空图像单位地块 ----

    /** 当前地图的 Units 瓦片层下标(优先精确 Units, 其次名称含 unit 的普通图层); 没有返回 -1. */
    fun unitsLayerIndex(): Int {
        val meta = layerMeta
        val exact = meta.indexOfFirst { it.type == 0 && it.name.equals("Units", true) }
        if (exact >= 0) return exact
        return meta.indexOfFirst { it.type == 0 && it.name.contains("unit", true) }
    }

    fun parseUnitPools(raw: String?): List<UnitPool> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<UnitPool>(arr.length())
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val row = j.optInt("row", -1)
                val cols = j.optInt("cols", 0)
                val rows = j.optInt("rows", 0)
                if (row >= 0 && cols > 0 && rows > 0) out.add(UnitPool(row, cols, rows))
            }
            out
        } catch (_: Throwable) { emptyList() }
    }

    fun unitPoolsToJson(list: List<UnitPool>): String {
        if (list.isEmpty()) return ""
        val arr = JSONArray()
        for (p in list) {
            arr.put(JSONObject().apply {
                put("row", p.row); put("cols", p.cols); put("rows", p.rows)
            })
        }
        return arr.toString()
    }

    fun unitPools(): List<UnitPool> = parseUnitPools(activeTab()?.unitPoolJson)

    fun addUnitPool(pool: UnitPool) {
        val tab = activeTab() ?: return
        val next = unitPools().toMutableList()
        next.add(pool)
        tab.unitPoolJson = unitPoolsToJson(next)
        unitPoolsRev++
        saveNow()
    }

    /** 恢复导出的单位地块池元数据(行/列布局按重新导入后的图集换算). */
    fun setUnitPoolJson(raw: String?) {
        val tab = activeTab() ?: return
        tab.unitPoolJson = raw.orEmpty()
        unitPoolsRev++
        saveNow()
    }

    /** 当前地图全部单位地块池占用的 tileId(1-based, 按当前图集列数计算). */
    fun unitPoolIds(): IntArray {
        val pools = unitPools()
        if (pools.isEmpty() || tsCols <= 0) return IntArray(0)
        val out = ArrayList<Int>()
        val cols = tsCols
        for (p in pools) {
            for (r in 0 until p.rows) {
                val base = (p.row + r) * cols
                for (c in 0 until p.cols) out.add(base + c + 1)
            }
        }
        return out.toIntArray()
    }

    /** tileId 的 TSX 单位属性: (unit/customUnit 名称, team id; none/缺失为 -1). */
    fun unitTileEntity(tileId: Int): Pair<String, Int>? {
        if (tileId <= 0) return null
        val props = TileTsProps.combined(tsTileProps[tileId], tsCustomTileProps[tileId])
        if (props.isEmpty()) return null
        var unit = ""
        var team = -1
        for (p in props) {
            val n = p.name.trim()
            val v = p.value.trim()
            if (n.equals("unit", true) || n.equals("customUnit", true)) {
                if (v.isNotEmpty()) unit = v
            } else if (n.equals("team", true)) {
                team = if (v.equals("none", true)) -1 else (v.toIntOrNull() ?: -1)
            }
        }
        if (unit.isEmpty()) return null
        return unit to team
    }

    private var transpCacheBmp: Bitmap? = null
    private val transpCache = HashMap<Int, Boolean>()

    /** 该地块在图集中的图像是否全透明(空图像单位地块/空块). */
    fun isTileTransparent(tileId: Int): Boolean {
        val bmp = tileset ?: return true
        if (bmp !== transpCacheBmp) { transpCache.clear(); transpCacheBmp = bmp }
        transpCache[tileId]?.let { return it }
        val cols = tsCols; val tw = tsTileW; val th = tsTileH
        if (tileId <= 0 || cols <= 0 || tw <= 0 || th <= 0) return true
        val z = tileId - 1
        val sx = tsMargin.coerceAtLeast(0) + (z % cols) * (tw + tsSpacing.coerceAtLeast(0))
        val sy = tsMargin.coerceAtLeast(0) + (z / cols) * (th + tsSpacing.coerceAtLeast(0))
        var empty = true
        if (sx >= 0 && sy >= 0 && sx + tw <= bmp.width && sy + th <= bmp.height) {
            val px = IntArray(tw * th)
            try {
                bmp.getPixels(px, 0, tw, sx, sy, tw, th)
                for (v in px) if ((v ushr 24) >= 8) { empty = false; break }
            } catch (_: Throwable) { empty = true }
        }
        transpCache[tileId] = empty
        return empty
    }

    /** 是否为需要叠画真实单位实体的地图地块(有 unit/customUnit 属性且地块图像为空). */
    fun isUnitEntityTile(tileId: Int): Boolean =
        unitTileEntity(tileId) != null && isTileTransparent(tileId)

    /** 给 Base64 空图像单位地块写入默认 TSX 属性: unit + team. */
    fun assignUnitTileProps(tileId: Int, unitName: String, teamId: Int) {
        if (tileId <= 0 || unitName.isBlank()) return
        val tab = activeTab() ?: return
        val m = LinkedHashMap(tsTileProps)
        // -2/-1 与 0..9 都直接写数值(与 RW units.tsx 一致; none=-1)
        val teamVal = if (RwUnitCatalog.isValidTeam(teamId)) teamId.toString() else "none"
        m[tileId] = listOf(
            TsTileProp("unit", unitName),
            TsTileProp("team", teamVal),
        )
        tab.tilePropsJson = TileTsProps.toJson(m)
        tsTileProps = m
        saveNow()
    }

    fun requestPickUnit(unitName: String, teamId: Int) {
        onPickUnit?.invoke(unitName.trim(), teamId)
    }

    /** 把当前地图标签的 TSX 地块属性序列化为 TMX 模板元数据用字符串. */
    fun currentTilePropsJson(): String = activeTab()?.tilePropsJson ?: ""

    /** 把当前地图标签的自定义地块属性序列化为 TMX 模板元数据用字符串. */
    fun currentCustomTilePropsJson(): String = activeTab()?.customTilePropsJson ?: ""

    /**
     * 保存单个地块的自定义属性(可编辑部分). 原版 TSX 属性只读:
     * 与原版属性同名的自定义项会被忽略(不允许修改原版固定属性), 空名去重.
     */
    fun setCustomTileProps(tileId: Int, props: List<TsTileProp>) {
        if (tileId <= 0) return
        val tab = activeTab() ?: return
        val lockedNames = tsTileProps[tileId].orEmpty().map { it.name }.toHashSet()
        val clean = ArrayList<TsTileProp>(props.size)
        val usedNames = HashSet<String>()
        for (p in props) {
            val n = p.name.trim()
            if (n.isEmpty() || n in lockedNames || !usedNames.add(n)) continue
            clean.add(TsTileProp(n, p.value.trim()))
        }
        val next = LinkedHashMap(tsCustomTileProps)
        if (clean.isEmpty()) next.remove(tileId) else next[tileId] = clean
        tsCustomTileProps = next
        tab.customTilePropsJson = TileTsProps.toJson(next)
        saveNow()
    }

    /**
     * 合并集「地块属性·调整」模式点击地块: 当前选中属性不存在则添加, 已存在则取消.
     * 同属性名不同值视为替换为当前属性值; 原版 TSX 已有该属性时保持只读不重复添加.
     */
    /** 删除当前地图的一个地块集块: 移除总览块与对应属性, 并清除地图上属于该块的已绘制地块(不改图集像素). */
    fun deleteTilesetBlock(index: Int): Boolean {
        if (index !in tilesetBlocks.indices || tilesetBlocks.size <= 1) return false
        val b = tilesetBlocks[index]
        val ids = tilingBlockIds(b).toHashSet()
        val next = tilesetBlocks.filterIndexed { i, _ -> i != index }
        // 仍需保留的块所占 tile id 不删(避免重叠块误清)
        val keepIds = HashSet<Int>()
        for (nb in next) keepIds.addAll(tilingBlockIds(nb))
        val removeIds = ids.filter { it !in keepIds }.toIntArray()
        updateTilesetBlocks(next)
        if (removeIds.isNotEmpty()) MapInput.clearTilesByIds?.invoke(removeIds)
        Base64EditHub.removeBlock(activeId, index)
        if (tsTileProps.isNotEmpty()) {
            val m = LinkedHashMap(tsTileProps)
            var changed = false
            for (id in ids) if (m.remove(id) != null) changed = true
            if (changed) setTilePropsJson(TileTsProps.toJson(m))
        }
        if (tsCustomTileProps.isNotEmpty()) {
            val m = LinkedHashMap(tsCustomTileProps)
            var changed = false
            for (id in ids) if (m.remove(id) != null) changed = true
            if (changed) setCustomTilePropsJson(TileTsProps.toJson(m))
        }
        saveNow()
        return true
    }

    fun toggleCustomTileProp(tileId: Int, prop: TsTileProp) {
        if (tileId <= 0) return
        val cur = tsCustomTileProps[tileId].orEmpty().toMutableList()
        val exact = cur.indexOfFirst { it.name == prop.name && it.value == prop.value }
        if (exact >= 0) {
            cur.removeAt(exact)
            setCustomTileProps(tileId, cur)
            return
        }
        val orig = tsTileProps[tileId].orEmpty()
        if (orig.any { it.name == prop.name && it.value == prop.value }) return
        val sameName = cur.indexOfFirst { it.name == prop.name }
        if (sameName >= 0) {
            cur[sameName] = prop
        } else {
            cur.add(prop)
        }
        setCustomTileProps(tileId, cur)
    }

    /** 切地图标签/新建: 从标签 JSON 恢复平铺对象并刷新 AUTO 标记/启用模板. */
    fun loadTilingObjects(tab: MapTabInfo?) {
        tilePickSlot = -1
        tilingObjects.clear()
        centerTypes.clear()
        tsTileProps = TileTsProps.fromJson(tab?.tilePropsJson)
        tsCustomTileProps = TileTsProps.fromJson(tab?.customTilePropsJson)
        if (tab != null) {
            tilingObjects.addAll(tilingObjectsFromJson(tab.tilingJson))
            centerTypes.addAll(centerTypesFromJson(tab.centerJson))
        }
        selectedCenterId = tab?.centerSelectedId ?: -1
        if (centerTypes.none { it.id == selectedCenterId }) selectedCenterId = -1
        val en = tab?.tilingEnabledId ?: -1
        val orderedObjs = tilingObjectsInPanelOrder()
        enabledTilingId = when {
            orderedObjs.isEmpty() -> -1
            orderedObjs.any { it.id == en } -> en
            else -> orderedObjs.first().id
        }
        tab?.tilingEnabledId = enabledTilingId
        assembledBoard = assembledFromJson(tab?.assembledJson)
        loadExtraTilesets(tab)
        if (draftKind != 0) syncDraftDims()
        pushTilingAutoIds()
        pushTilingForced()
        onTilingModeChanged?.invoke(tilingMode)
    }

    // ---- 组装块·创建集与地图地块层 ----
    /** 组装草稿(无创建集)兜底显示模式: 0=全部 1=堆积(当前层及以下可见) 2=单层. */
    fun changeAssembleViewMode(m: Int) {
        val v = m.coerceIn(0, 2)
        if (assembleViewMode == v) return
        assembleViewMode = v
        onAssembleViewModeChanged?.invoke(v)
        if (draftKind == 2) onAssembleOverlaysDirty?.invoke()
    }

    /** 地图地块层下标列表(排除触发器层): 组装块图层固定按这些地图层来. */
    fun tileLayerIndices(): List<Int> {
        if (layerCount <= 0) return emptyList()
        if (layerMeta.isEmpty()) return (0 until layerCount).toList()
        val out = ArrayList<Int>(layerCount)
        for (i in 0 until layerCount) {
            val tp = layerMeta.getOrNull(i)?.type ?: 0
            if (tp != 1) out.add(i)
        }
        return out
    }

    fun tileLayerName(layerIdx: Int): String {
        val m = layerMeta.getOrNull(layerIdx)
        return m?.name?.takeIf { it.isNotBlank() }
            ?: i18n("图层${layerIdx + 1}", "Layer ${layerIdx + 1}", "Lapisan ${layerIdx + 1}", "Слой ${layerIdx + 1}")
    }

    /** 指定创建集包含的地图地块层: 组装块显示全部地图地块层(排除触发器层). */
    fun setLayerIndices(set: ExtraTileset): List<Int> = tileLayerIndices()

    /** 组装块层类型: 单层 / 全部层(名称显示用). */
    fun assembleLayerTypeLabel(set: ExtraTileset): String =
        if (setLayerIndices(set).size <= 1)
            i18n("单层", "Single-layer", "Satu lapisan", "Однослойный")
        else i18n("全部层", "All layers", "Semua lapisan", "Все слои")

    /** 组装块层分配方式: 单层 / 全部地块层. */
    fun assembleLayerAssignLabel(set: ExtraTileset): String =
        if (setLayerIndices(set).size <= 1)
            i18n("单层", "Single-layer", "Satu lapisan", "Однослойный")
        else i18n("全部地块层", "All map tile layers", "Semua lapisan ubin peta", "Все слои тайлов карты")

    /** 组装块显示名称: 名称 + 层类型(单层 / 多层). */
    fun assembleSetTitle(set: ExtraTileset): String {
        val base = set.name.ifBlank {
            i18n("组装地块集${set.id}", "Assembled tileset ${set.id}", "Tileset rakitan ${set.id}", "Собранный тайлсет ${set.id}")
        }
        return "$base · ${assembleLayerTypeLabel(set)}"
    }

    /** 指定创建集实际显示的图层列表: 当前集=它包含的地图层; 无集=全部地图地块层. */
    fun activeAssembleLayerList(): List<Int> {
        val set = activeAssembleSet()
        return if (set != null) setLayerIndices(set) else tileLayerIndices()
    }

    /** 指定创建集有效显示模式: 单图层集固定为单层(2); 多层集用自身 viewMode. */
    fun setViewModeEffective(set: ExtraTileset): Int =
        if (setLayerIndices(set).size <= 1) 2 else set.viewMode.coerceIn(0, 2)

    /** 确保组装块当前层在(当前集包含的)地图地块层列表内; 返回是否发生修正. */
    fun ensureAssembleLayerValid(notify: Boolean = true): Boolean {
        val tiles = activeAssembleLayerList()
        if (tiles.isEmpty()) return false
        if (assembleActiveLayer in tiles) return false
        assembleActiveLayer = tiles.first()
        if (notify && draftKind == 2) {
            onExtraTilesetSwitch?.invoke(enabledExtraTilesetId)
            onAssembleOverlaysDirty?.invoke()
        }
        return true
    }

    /** 组装块切换当前地图地块层(仅组装块使用, 不影响地图编辑器当前层). */
    fun selectAssembleLayer(layerIdx: Int) {
        if (layerIdx !in activeAssembleLayerList()) return
        if (assembleActiveLayer == layerIdx) return
        assembleActiveLayer = layerIdx
        if (draftKind == 2) onExtraTilesetSwitch?.invoke(enabledExtraTilesetId)
        else onAssembleOverlaysDirty?.invoke()
    }

    fun activeAssembleSet(): ExtraTileset? =
        extraTilesets.firstOrNull { it.id == enabledExtraTilesetId }

    /** 当前生效的组装块显示模式: 当前创建集自己的模式(单图层集固定单层), 无集时用草稿兜底. */
    fun effectiveAssembleViewMode(): Int {
        val set = activeAssembleSet()
        return if (set != null) setViewModeEffective(set) else assembleViewMode.coerceIn(0, 2)
    }

    /** 右侧图层显示模式按钮当前应显示的数值: 组装块=当前集模式; 其它=地图图层显示模式. */
    fun currentDisplayViewMode(): Int =
        if (draftKind == 2) effectiveAssembleViewMode() else mapLayerViewMode.coerceIn(0, 2)

    /** 右侧显示模式按钮文案: 单层集写「单层」; 多层集按显示模式 全部/堆积/单层. */
    fun currentDisplayViewModeLabel(): String {
        if (draftKind == 2) {
            val set = activeAssembleSet()
            if (set != null && setLayerIndices(set).size <= 1)
                return i18n("单层", "Single", "Tunggal", "Одинокий")
        }
        return assembleViewModeShort(currentDisplayViewMode())
    }

    fun assembleViewModeShort(mode: Int): String = when (mode) {
        1 -> i18n("堆积", "Stack", "Tumpuk", "Куча")
        2 -> i18n("单层", "Single", "Tunggal", "Одинокий")
        else -> i18n("全部", "All", "Semua", "Все")
    }

    fun assembleViewModeLong(mode: Int): String = when (mode) {
        1 -> i18n("堆积", "Stack", "Tumpuk", "Куча")
        2 -> i18n("单层", "Single", "Tunggal", "Одинокий")
        else -> i18n("全部图层", "All layers", "Semua lapisan", "Все слои")
    }

    /** 右侧显示模式单按钮: 地图=循环地图图层显示模式; 组装块=循环当前集模式(单图层集固定单层). */
    fun cycleLayerDisplayMode() {
        if (draftKind == 2) {
            val si = extraTilesets.indexOfFirst { it.id == enabledExtraTilesetId }
            if (si >= 0) {
                val set = extraTilesets[si]
                val ops = setLayerIndices(set)
                if (ops.size <= 1) {
                    if (set.viewMode != 2) {
                        extraTilesets[si] = set.copy(viewMode = 2)
                        persistExtraTilesets()
                        onAssembleOverlaysDirty?.invoke()
                    }
                } else {
                    val v = (set.viewMode.coerceIn(0, 2) + 1) % 3
                    extraTilesets[si] = set.copy(viewMode = v)
                    persistExtraTilesets()
                    onAssembleOverlaysDirty?.invoke()
                }
            } else {
                val v = (assembleViewMode.coerceIn(0, 2) + 1) % 3
                assembleViewMode = v
                onAssembleViewModeChanged?.invoke(v)
                onAssembleOverlaysDirty?.invoke()
            }
        } else {
            val v = (mapLayerViewMode.coerceIn(0, 2) + 1) % 3
            mapLayerViewMode = v
            onMapLayerViewModeChanged?.invoke(v)
        }
    }

    /** 当前创建集在列表中的下标; 无集返回 -1. */
    fun activeExtraLayerIndex(): Int =
        extraTilesets.indexOfFirst { it.id == enabledExtraTilesetId }

    /**
     * 当前创建集内要叠加显示的其它地图地块层下标:
     * Pair(当前层下方 bottom→top, 当前层上方 bottom→top); 全部=集内全部层, 堆积=当前层及以下, 单层=无.
     */
    fun assembleOverlayLayers(): Pair<List<Int>, List<Int>> {
        if (draftKind != 2) return Pair(emptyList(), emptyList())
        val set = activeAssembleSet() ?: return Pair(emptyList(), emptyList())
        val layers = setLayerIndices(set)
        if (layers.isEmpty()) return Pair(emptyList(), emptyList())
        val active = assembleActiveLayer.takeIf { it in layers } ?: layers.first()
        val hi = when (setViewModeEffective(set)) {
            0 -> Int.MAX_VALUE
            1 -> active
            else -> return Pair(emptyList(), emptyList())
        }
        val below = layers.filter { it < active }
        val above = layers.filter { it > active && it <= hi }
        return Pair(below, above)
    }

    /** 创建新组装块集用的默认尺寸: 当前集尺寸优先, 否则标签草稿尺寸. */
    fun activeAssembleLayerSize(): Pair<Int, Int> {
        val ts = activeAssembleSet()
        val t = activeTab()
        val c = (ts?.cols ?: t?.draftAssembleW ?: scratchW).coerceIn(1, EXTRA_MAX_DIM)
        val r = (ts?.rows ?: t?.draftAssembleH ?: scratchH).coerceIn(1, EXTRA_MAX_DIM)
        return Pair(c, r)
    }

    /** 追加一个默认创建集(包含地图全部地块层, 显示全部层)并设为当前集. */
    private fun addDefaultAssembleSet(): ExtraTileset {
        val id = (extraTilesets.maxOfOrNull { it.id } ?: 0) + 1
        val t = activeTab()
        val c = (t?.draftAssembleW ?: scratchW).coerceIn(1, EXTRA_MAX_DIM)
        val r = (t?.draftAssembleH ?: scratchH).coerceIn(1, EXTRA_MAX_DIM)
        val tiles = tileLayerIndices()
        val o = ExtraTileset(
            id = id,
            name = i18n("组装块$id", "Assembly $id", "Rakitan $id", "Сборка $id"),
            cols = c,
            rows = r,
            layerIndex = -1,
            layerIds = tiles,
            viewMode = 0,
            createdAt = System.currentTimeMillis(),
        )
        extraTilesets.add(o)
        enabledExtraTilesetId = o.id
        return o
    }

    /** 保证至少存在一个创建集且当前集有效(默认自动存在一个单层集, 不使用草稿). */
    fun ensureDefaultAssembleSet(): ExtraTileset {
        var changed = false
        var sel = activeAssembleSet()
        if (extraTilesets.isEmpty()) {
            sel = addDefaultAssembleSet()
            changed = true
        } else if (sel == null) {
            sel = extraTilesets.last()
            enabledExtraTilesetId = sel.id
            changed = true
        }
        ensureAssembleLayerValid(false)
        if (changed) persistExtraTilesets()
        return sel!!
    }

    /** 新建创建集: 固定包含地图全部地块层(不含触发器层)并显示全部层; viewMode 参数保留兼容. */
    fun createExtraTileset(
        cols: Int,
        rows: Int,
        name: String = "",
        layerIndex: Int = -1,
        viewMode: Int = 0,
    ): ExtraTileset {
        val id = (extraTilesets.maxOfOrNull { it.id } ?: 0) + 1
        val c = cols.coerceIn(1, EXTRA_MAX_DIM)
        val r = rows.coerceIn(1, EXTRA_MAX_DIM)
        val nm = name.trim().ifBlank {
            i18n("组装块$id", "Assembly $id", "Rakitan $id", "Сборка $id")
        }
        val tiles = tileLayerIndices()
        val chosenLayers = tiles
        val vm = 0
        val o = ExtraTileset(
            id = id,
            name = nm.take(24),
            cols = c,
            rows = r,
            layerIndex = layerIndex.coerceAtLeast(-1),
            layerIds = chosenLayers,
            viewMode = vm,
            createdAt = System.currentTimeMillis(),
        )
        extraTilesets.add(o)
        persistExtraTilesets()
        return o
    }

    /** 编辑创建集名称/尺寸/模式; 尺寸变化时同步原生草稿(当前层)并通知. */
    fun updateExtraTileset(
        id: Int,
        name: String,
        cols: Int,
        rows: Int,
        layerIndex: Int? = null,
        viewMode: Int? = null,
    ) {
        val i = extraTilesets.indexOfFirst { it.id == id }
        if (i < 0) return
        val old = extraTilesets[i]
        val c = cols.coerceIn(1, EXTRA_MAX_DIM)
        val r = rows.coerceIn(1, EXTRA_MAX_DIM)
        val li = (layerIndex ?: old.layerIndex).coerceAtLeast(-1)
        val vm = (viewMode ?: old.viewMode).coerceIn(0, 2)
        val resized = c != old.cols || r != old.rows
        extraTilesets[i] = old.copy(
            name = name.trim().ifBlank { old.name }.take(24),
            cols = c, rows = r, layerIndex = li, viewMode = vm
        )
        persistExtraTilesets()
        if (resized && enabledExtraTilesetId == id) {
            syncDraftDims()
            if (draftKind == 2) onExtraTilesetResize?.invoke(id, c, r)
        }
        if (draftKind == 2) onAssembleOverlaysDirty?.invoke()
    }

    /** 图层生效来源: 1=平铺化对象(优先), 2=组装地块集, 0=无. */
    fun layerSourceKind(layerIdx: Int): Int {
        if (layerIdx < 0) return 0
        if (tilingObjects.any { it.layerIndex == layerIdx }) return 1
        if (extraTilesets.any { it.layerIndex == layerIdx }) return 2
        return 0
    }

    /** 指定图层生效的组装地块集: 若该层有平铺对象则返回 null(平铺化优先). */
    fun activeExtraTilesetForLayer(layerIdx: Int): ExtraTileset? {
        if (layerIdx < 0) return null
        if (tilingObjects.any { it.layerIndex == layerIdx }) return null
        return extraTilesets.firstOrNull { it.layerIndex == layerIdx }
    }

    fun isLayerTilingPriority(layerIdx: Int): Boolean =
        layerIdx >= 0 && tilingObjects.any { it.layerIndex == layerIdx }

    /** 组装块「调整尺寸」应用后同步更新当前创建集宽高(原生已 resize 当前层). */
    fun resizeExtraTilesetByWorkspace(id: Int, cols: Int, rows: Int) {
        val i = extraTilesets.indexOfFirst { it.id == id }
        if (i < 0) return
        val old = extraTilesets[i]
        val c = cols.coerceIn(1, EXTRA_MAX_DIM)
        val r = rows.coerceIn(1, EXTRA_MAX_DIM)
        if (c == old.cols && r == old.rows) return
        extraTilesets[i] = old.copy(cols = c, rows = r)
        persistExtraTilesets()
        syncDraftDims()
        if (draftKind == 2) onAssembleOverlaysDirty?.invoke()
    }

    fun renameExtraTileset(id: Int, name: String) {
        val old = extraTilesets.firstOrNull { it.id == id } ?: return
        updateExtraTileset(id, name, old.cols, old.rows, old.layerIndex)
    }

    fun deleteExtraTileset(id: Int) {
        val i = extraTilesets.indexOfFirst { it.id == id }
        if (i < 0) return
        val wasActive = enabledExtraTilesetId == id
        extraTilesets.removeAt(i)
        if (extraTilesets.isEmpty()) {
            // 没有草稿: 删掉最后一个集后自动保留一个默认单层集
            val o = addDefaultAssembleSet()
            if (extraQuickSelId == id) extraQuickSelId = EXTRA_QUICK_NONE
            ensureAssembleLayerValid(false)
            persistExtraTilesets()
            onExtraTilesetDelete?.invoke(id)
            syncDraftDims()
            if (draftKind == 2) onExtraTilesetSwitch?.invoke(o.id)
            else onAssembleOverlaysDirty?.invoke()
            return
        }
        if (wasActive) {
            val li = (i - 1).coerceIn(0, extraTilesets.size - 1)
            enabledExtraTilesetId = extraTilesets[li].id
            ensureAssembleLayerValid(false)
        }
        if (extraQuickSelId == id) extraQuickSelId = EXTRA_QUICK_NONE
        persistExtraTilesets()
        onExtraTilesetDelete?.invoke(id)
        if (wasActive) {
            syncDraftDims()
            if (draftKind == 2) onExtraTilesetSwitch?.invoke(enabledExtraTilesetId)
            else onAssembleOverlaysDirty?.invoke()
        } else onAssembleOverlaysDirty?.invoke()
    }

    /** 切换当前组装块创建集(读取该集当前地图层数据/尺寸); 不存在则保持不变(不使用草稿). */
    fun selectExtraTileset(id: Int) {
        val target = if (id > 0 && extraTilesets.any { it.id == id }) id else return
        if (target == enabledExtraTilesetId) return
        enabledExtraTilesetId = target
        extraQuickSelId = EXTRA_QUICK_NONE
        ensureAssembleLayerValid(false)
        syncDraftDims()
        persistExtraTilesets()
        if (draftKind == 2) onExtraTilesetSwitch?.invoke(target)
        else onAssembleOverlaysDirty?.invoke()
    }

    /** 新建创建集并立即切换为当前集. */
    fun createAndSelectExtraTileset(
        cols: Int,
        rows: Int,
        name: String,
        viewMode: Int = 2,
    ): ExtraTileset {
        val o = createExtraTileset(cols, rows, name, viewMode = viewMode)
        selectExtraTileset(o.id)
        return o
    }

    fun toggleExtraTilesetEnabled(id: Int) {
        selectExtraTileset(id)
    }

    /** 长按滑动切换: 当前高亮项(拖动中为临时项). */
    fun displayExtraTilesetId(): Int =
        if (extraQuickSelId != EXTRA_QUICK_NONE) extraQuickSelId else enabledExtraTilesetId

    fun beginQuickSelectExtra() {
        val cur = enabledExtraTilesetId.takeIf { eid -> extraTilesets.any { it.id == eid } }
        extraQuickSelId = cur ?: extraTilesets.firstOrNull()?.id ?: EXTRA_QUICK_NONE
    }

    /** 长按滑动一步: dir=+1 下一个(更新集), -1 上一个(更旧集). */
    fun quickStepExtra(dir: Int) {
        val list = extraTilesets
        if (list.isEmpty()) return
        val curId = displayExtraTilesetId()
        var idx = list.indexOfFirst { it.id == curId }
        if (idx < 0) idx = list.indexOfFirst { it.id == enabledExtraTilesetId }.let { if (it < 0) 0 else it }
        val ni = (idx + dir).coerceIn(0, list.size - 1)
        val target = list[ni].id
        extraQuickSelId = target
        if (target != enabledExtraTilesetId) {
            enabledExtraTilesetId = target
            ensureAssembleLayerValid(false)
            syncDraftDims()
            persistExtraTilesets()
            if (draftKind == 2) onExtraTilesetSwitch?.invoke(target)
            else onAssembleOverlaysDirty?.invoke()
        }
    }

    /**
     * 组装块图层长按上下滑动: 切换当前地图地块层.
     * 仅在多层集内切换(单层集除外, 直接忽略); 顺序按图层列表显示顺序(顶层→底层)循环.
     * dir=+1 = 更下层(列表下一个), -1 = 更上层(列表上一个).
     */
    fun quickStepAssembleLayer(dir: Int) {
        val ordered = activeAssembleLayerList().reversed()
        if (ordered.size <= 1) return
        val cur = ordered.indexOfFirst { it == assembleActiveLayer }.let { if (it < 0) 0 else it }
        val step = if (dir >= 0) 1 else -1
        val next = ((cur + step) % ordered.size + ordered.size) % ordered.size
        val target = ordered[next]
        if (target != assembleActiveLayer) selectAssembleLayer(target)
    }

    fun commitQuickSelectExtra() {
        val target = extraQuickSelId
        extraQuickSelId = EXTRA_QUICK_NONE
        if (target > 0 && target != enabledExtraTilesetId) selectExtraTileset(target)
    }

    fun cancelQuickSelectExtra() {
        extraQuickSelId = EXTRA_QUICK_NONE
    }

    private fun loadExtraTilesets(tab: MapTabInfo?) {
        extraTilesets.clear()
        if (tab != null) extraTilesets.addAll(extraTilesetsFromJson(tab.extraTilesetsJson))
        val en = tab?.extraTilesetEnabledId ?: -1
        enabledExtraTilesetId = if (extraTilesets.any { it.id == en }) en else -1
        extraQuickSelId = EXTRA_QUICK_NONE
        // 迁移旧数据: 组装块始终包含并显示全部地图地块层(不含触发器层); 显示模式默认全部层
        val tiles = tileLayerIndices()
        var migrated = false
        for (i in extraTilesets.indices) {
            val o = extraTilesets[i]
            if (o.viewMode != 0 || (tiles.isNotEmpty() && o.layerIds != tiles)) {
                extraTilesets[i] = o.copy(
                    layerIds = if (tiles.isNotEmpty()) tiles else o.layerIds,
                    viewMode = 0
                )
                migrated = true
            }
        }
        if (migrated && tab != null) {
            tab.extraTilesetsJson = extraTilesetsToJson()
        }
        ensureDefaultAssembleSet()
    }

    private fun persistExtraTilesets() {
        val tab = activeTab()
        if (tab != null) {
            tab.extraTilesetsJson = extraTilesetsToJson()
            tab.extraTilesetEnabledId = enabledExtraTilesetId
        }
        saveNow()
    }

    private fun extraTilesetsToJson(): String {
        if (extraTilesets.isEmpty()) return ""
        val arr = JSONArray()
        for (o in extraTilesets) {
            arr.put(JSONObject().apply {
                put("id", o.id); put("name", o.name)
                put("cols", o.cols); put("rows", o.rows)
                put("layer", o.layerIndex)
                put("mapLayers", JSONArray().apply { for (l in o.layerIds) put(l) })
                put("view", o.viewMode)
                put("created", o.createdAt)
            })
        }
        return arr.toString()
    }

    private fun extraTilesetsFromJson(raw: String?): List<ExtraTileset> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<ExtraTileset>(arr.length())
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val id = j.optInt("id", 0)
                if (id <= 0) continue
                val mapLayers = ArrayList<Int>()
                val mla = j.optJSONArray("mapLayers")
                if (mla != null) {
                    for (k in 0 until mla.length()) {
                        val li = mla.optInt(k, -1)
                        if (li >= 0 && li !in mapLayers) mapLayers.add(li)
                    }
                    mapLayers.sort()
                }
                out.add(ExtraTileset(
                    id = id,
                    name = j.optString("name", ""),
                    cols = j.optInt("cols", 5).coerceIn(1, EXTRA_MAX_DIM),
                    rows = j.optInt("rows", 5).coerceIn(1, EXTRA_MAX_DIM),
                    layerIndex = j.optInt("layer", -1).coerceAtLeast(-1),
                    layerIds = mapLayers,
                    viewMode = j.optInt("view", 2).coerceIn(0, 2),
                    createdAt = j.optLong("created", 0L),
                ))
            }
            out
        } catch (_: Throwable) { emptyList() }
    }

    // ---- 草稿板·组装块 ----
    fun setAssembledCell(idx: Int, tileId: Int) {
        val b = assembledBoard
        if (idx < 0 || idx >= b.cols * b.rows) return
        val cs = b.cells.toMutableList()
        while (cs.size < b.cols * b.rows) cs.add(0)
        cs[idx] = tileId.coerceAtLeast(0)
        assembledBoard = b.copy(cells = cs)
        persistAssembled()
    }

    fun swapAssembledCells(a: Int, bIdx: Int) {
        val b = assembledBoard
        val n = b.cols * b.rows
        if (a < 0 || bIdx < 0 || a >= n || bIdx >= n || a == bIdx) return
        val cs = b.cells.toMutableList()
        while (cs.size < n) cs.add(0)
        val t = cs[a]; cs[a] = cs[bIdx]; cs[bIdx] = t
        assembledBoard = b.copy(cells = cs)
        persistAssembled()
    }

    fun clearAssembledCell(idx: Int) {
        val b = assembledBoard
        if (idx < 0 || idx >= b.cols * b.rows) return
        val cs = b.cells.toMutableList()
        while (cs.size < b.cols * b.rows) cs.add(0)
        if (cs[idx] == 0) return
        cs[idx] = 0
        assembledBoard = b.copy(cells = cs)
        persistAssembled()
    }

    private fun persistAssembled() {
        activeTab()?.assembledJson = assembledToJson()
        saveNow()
    }

    private fun assembledToJson(): String {
        val b = assembledBoard
        return JSONObject().apply {
            put("cols", b.cols); put("rows", b.rows)
            put("cells", JSONArray().apply { for (v in b.cells) put(v) })
        }.toString()
    }

    private fun assembledFromJson(raw: String?): AssembledBoard {
        if (raw.isNullOrBlank()) return AssembledBoard()
        return try {
            val o = JSONObject(raw)
            val cols = o.optInt("cols", 5).coerceIn(1, 16)
            val rows = o.optInt("rows", 5).coerceIn(1, 16)
            val arr = o.optJSONArray("cells") ?: JSONArray()
            val cells = ArrayList<Int>(cols * rows)
            for (i in 0 until cols * rows) cells.add(arr.optInt(i, 0))
            AssembledBoard(cols, rows, cells)
        } catch (_: Throwable) { AssembledBoard() }
    }

    private fun persistTilingObjects() {
        val tab = activeTab()
        if (tab != null) {
            tab.tilingJson = tilingObjectsToJson()
            tab.tilingEnabledId = enabledTilingId
            tab.centerJson = centerTypesToJson()
            tab.centerSelectedId = selectedCenterId
        }
        saveNow()
        pushTilingAutoIds()
        pushTilingForced()
    }

    fun pushTilingAutoIds() {
        val ids = LinkedHashSet<Int>()
        for (o in tilingObjects) {
            for (v in o.tileIds) if (v > 0) ids.add(v)
        }
        onTilingAutoIds?.invoke(ids.toIntArray())
    }

    /** 平铺对象的中间地块 id 集合(仅已设置外八+内四的对象): 地块集界面给中间地块标白色 AUTO. */
    fun allTilingCenterIds(): Set<Int> {
        if (tilingObjects.isEmpty()) return emptySet()
        val out = HashSet<Int>()
        for (o in tilingObjects) {
            if (!o.previewReady) continue
            val c = if (o.centerId > 0) o.centerId else o.tileIds.getOrElse(4) { 0 }
            if (c > 0) out.add(c)
        }
        return out
    }

    /** 查找包含该瓦片 id 的中心地块类型; 无则 null. */
    fun findCenterTypeForTile(tileId: Int): CenterType? {
        if (tileId <= 0) return null
        return centerTypes.firstOrNull { tileId in it.tileIds }
    }

    /** 新建中心地块类型(多选地块合并为同一类型); 保存并同步给原生. */
    fun addCenterType(tileIds: List<Int>): CenterType? {
        val ids = normalizeSameImageCenterIds(tileIds)
        if (ids.isEmpty()) return null
        val id = (centerTypes.maxOfOrNull { it.id } ?: 0) + 1
        val ct = CenterType(id, i18n("类型$id", "Type$id", "Ketik$id", "Введите$id"), ids)
        centerTypes.add(ct)
        selectedCenterId = id
        activeTab()?.let {
            it.centerJson = centerTypesToJson()
            it.centerSelectedId = id
        }
        saveNow()
        pushTilingForced()
        return ct
    }

    /** 从中心地块类型列表选择当前中心地块类型; -1=取消选择. */
    fun selectCenterType(id: Int) {
        val next = if (id > 0 && centerTypes.any { it.id == id }) id else -1
        selectedCenterId = next
        activeTab()?.centerSelectedId = next
        saveNow()
    }

    /** 编辑中心地块类型: name=null 保留原名, tileIds=null 保留原地块; 空地块列表视为不修改. */
    fun updateCenterType(id: Int, name: String? = null, tileIds: List<Int>? = null): CenterType? {
        val i = centerTypes.indexOfFirst { it.id == id }
        if (i < 0) return null
        val old = centerTypes[i]
        val newIds = tileIds?.let { normalizeSameImageCenterIds(it) }?.takeIf { it.isNotEmpty() }
            ?: old.tileIds
        val newName = name?.trim()?.takeIf { it.isNotEmpty() } ?: old.name
        val n = old.copy(name = newName, tileIds = newIds)
        if (n == old) return old
        centerTypes[i] = n
        activeTab()?.let {
            it.centerJson = centerTypesToJson()
            it.centerSelectedId = selectedCenterId
        }
        saveNow()
        pushTilingForced()
        return n
    }

    /** 删除中心地块类型: 同步清理平铺对象对它的外/内类型引用. */
    fun deleteCenterType(id: Int) {
        val i = centerTypes.indexOfFirst { it.id == id }
        if (i < 0) return
        centerTypes.removeAt(i)
        if (selectedCenterId == id) {
            selectedCenterId = centerTypes.firstOrNull()?.id ?: -1
        }
        var objChanged = false
        for (k in tilingObjects.indices) {
            val o = tilingObjects[k]
            if (o.outerType == id || o.innerType == id) {
                tilingObjects[k] = o.copy(
                    outerType = if (o.outerType == id) -1 else o.outerType,
                    innerType = if (o.innerType == id) -1 else o.innerType
                )
                objChanged = true
            }
        }
        activeTab()?.let {
            it.centerJson = centerTypesToJson()
            it.centerSelectedId = selectedCenterId
            if (objChanged) it.tilingJson = tilingObjectsToJson()
        }
        saveNow()
        pushTilingForced()
    }

    /** 外八/内四工具选择外部/内部中心定义类型: mode=0 外部(外八), mode=1 内部(内四). */
    fun setTilingObjectCenterType(id: Int, mode: Int, typeId: Int) {
        if (id <= 0) return
        val i = tilingObjects.indexOfFirst { it.id == id }
        if (i < 0) return
        val o = tilingObjects[i]
        val n = if (mode == 1) o.copy(innerType = typeId, innerSet = true)
                else o.copy(outerType = typeId, outerSet = true)
        if (n == o) return
        tilingObjects[i] = n
        persistTilingObjects()
    }

    private fun centerTypesToJson(): String {
        val arr = JSONArray()
        for (ct in centerTypes) {
            arr.put(JSONObject().apply {
                put("id", ct.id); put("name", ct.name)
                put("ids", JSONArray().apply { for (v in ct.tileIds) put(v) })
                put("unitIds", JSONArray().apply { for (v in ct.unitIds) put(v) })
            })
        }
        return arr.toString()
    }

    private fun centerTypesFromJson(raw: String?): List<CenterType> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<CenterType>(arr.length())
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val id = j.optInt("id", 0)
                if (id <= 0) continue
                val ia = j.optJSONArray("ids") ?: JSONArray()
                val ids = ArrayList<Int>(ia.length())
                for (k in 0 until ia.length()) {
                    val v = ia.optInt(k, 0)
                    if (v > 0) ids.add(v)
                }
                val ua = j.optJSONArray("unitIds") ?: JSONArray()
                val units = ArrayList<Int>(ua.length())
                for (k in 0 until ua.length()) {
                    val v = ua.optInt(k, 0)
                    if (v > 0) units.add(v)
                }
                out.add(CenterType(id, j.optString("name", ""), ids, units))
            }
            out
        } catch (_: Throwable) { emptyList() }
    }

    /** 在 外八/内四 工具里设置当前启用平铺对象的外八角(mode=0) / 内四角(mode=1). */
    fun markTilingRoleSet(mode: Int) {
        val id = enabledTilingId
        if (id <= 0) return
        val i = tilingObjects.indexOfFirst { it.id == id }
        if (i < 0) return
        val o = tilingObjects[i]
        val n = if (mode == 1) o.copy(innerSet = true) else o.copy(outerSet = true)
        if (n == o) return
        tilingObjects[i] = n
        persistTilingObjects()
    }

    private fun tilingObjectsToJson(): String {
        val arr = JSONArray()
        for (o in tilingObjects) {
            arr.put(JSONObject().apply {
                put("id", o.id); put("name", o.name); put("props", o.props)
                put("layer", o.layerIndex); put("block", o.blockName)
                put("center", o.centerId)
                put("outerSet", o.outerSet); put("innerSet", o.innerSet)
                put("outerType", o.outerType); put("innerType", o.innerType)
                put("inner2x2", o.inner2x2); put("innerAnchor", o.innerAnchor)
                put("gridCols", o.gridCols); put("gridRows", o.gridRows)
                put("assembledSetId", o.assembledSetId)
                put("roles", JSONArray().apply { for (v in o.roleIds) put(v) })
                put("roleCells", JSONArray().apply { for (v in o.roleCells) put(v) })
                put("ids", JSONArray().apply { for (v in o.tileIds) put(v) })
            })
        }
        return arr.toString()
    }

    private fun tilingObjectsFromJson(raw: String?): List<TilingObject> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<TilingObject>(arr.length())
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val id = j.optInt("id", 0)
                if (id <= 0) continue
                val idsArr = j.optJSONArray("ids") ?: JSONArray()
                val ids = ArrayList<Int>(idsArr.length())
                for (k in 0 until idsArr.length()) ids.add(idsArr.optInt(k, 0))
                val rolesArr = j.optJSONArray("roles") ?: JSONArray()
                val roles = ArrayList<Int>(rolesArr.length())
                for (k in 0 until rolesArr.length()) roles.add(rolesArr.optInt(k, 0))
                val cellsArr = j.optJSONArray("roleCells") ?: JSONArray()
                val cells = ArrayList<Int>(cellsArr.length())
                for (k in 0 until cellsArr.length()) cells.add(cellsArr.optInt(k, -1))
                out.add(TilingObject(
                    id = id,
                    name = j.optString("name", ""),
                    props = j.optString("props", ""),
                    layerIndex = j.optInt("layer", -1),
                    blockName = j.optString("block", ""),
                    centerId = j.optInt("center", 0),
                    tileIds = ids,
                    outerSet = j.optBoolean("outerSet", false),
                    innerSet = j.optBoolean("innerSet", false),
                    outerType = j.optInt("outerType", -1),
                    innerType = j.optInt("innerType", -1),
                    inner2x2 = j.optBoolean("inner2x2", false),
                    innerAnchor = j.optInt("innerAnchor", 0),
                    roleIds = roles,
                    gridCols = j.optInt("gridCols", 0),
                    gridRows = j.optInt("gridRows", 0),
                    assembledSetId = j.optInt("assembledSetId", 0),
                    roleCells = cells,
                ))
            }
            out
        } catch (_: Throwable) { emptyList() }
    }

    fun applyScratch() { onScratchApply?.invoke() }

    fun clearScratch() { onScratchClear?.invoke() }

    /** 清空当前工作区版面(地图=全部图层地块+触发器对象; 草稿=当前草稿层). */
    fun clearWorkspaceContent() {
        if (draftKind == 0) onClearMapContent?.invoke() else clearScratch()
    }

    // ---- 印章(多块瓦片) ----
    fun setStamp(w: Int, h: Int, ids: IntArray) {
        stampLayerIdx = IntArray(0)
        stampLayerIds = emptyArray()
        if (w <= 0 || h <= 0 || ids.size != w * h) { clearStamp(); return }
        stampW = w
        stampH = h
        onStampChanged?.invoke(w, h, ids)
    }

    /** 多图层印章: layers 每段 (地图层下标, w*h 格 ids); 各层落笔只写自己对应层, 不影响其它层. */
    fun setStampLayers(w: Int, h: Int, ids: IntArray, layers: List<Pair<Int, IntArray>>) {
        if (w <= 0 || h <= 0 || ids.size != w * h) { clearStamp(); return }
        val valid = layers.filter { it.second.size == w * h }
        if (valid.size <= 1) {
            setStamp(w, h, ids)
            if (valid.size == 1) {
                stampLayerIdx = intArrayOf(valid[0].first)
                stampLayerIds = arrayOf(valid[0].second)
                invokeStampLayers()
            }
            return
        }
        stampW = w
        stampH = h
        stampLayerIdx = valid.map { it.first }.toIntArray()
        stampLayerIds = valid.map { it.second }.toTypedArray()
        onStampChanged?.invoke(w, h, ids)
        invokeStampLayers()
    }

    private fun invokeStampLayers() {
        if (stampLayerIdx.isEmpty() || stampLayerIds.isEmpty()) return
        val w = stampW; val h = stampH
        if (w <= 0 || h <= 0) return
        var total = 0
        for (g in stampLayerIds) total += g.size
        val flat = IntArray(total)
        var p = 0
        for (g in stampLayerIds) { System.arraycopy(g, 0, flat, p, g.size); p += g.size }
        onStampLayersChanged?.invoke(w, h, stampLayerIdx, flat)
    }

    fun clearStamp() {
        stampLayerIdx = IntArray(0)
        stampLayerIds = emptyArray()
        if (stampW == 0 && stampH == 0) return
        stampW = 0
        stampH = 0
        onStampChanged?.invoke(0, 0, null)
    }

    fun addRecentLoad(name: String, uri: String, folder: Boolean) {
        if (uri.isBlank()) return
        val old = recentLoads.firstOrNull { it.uri == uri }
        val item = RecentLoad(
            name.ifBlank { if (folder) i18n("文件夹") else i18n("安装包") },
            uri, folder, old?.pinned == true
        )
        val list = recentLoads.filterNot { it.uri == uri }.toMutableList()
        if (item.pinned) {
            list.add(0, item)
        } else {
            val at = list.indexOfFirst { !it.pinned }
            list.add(if (at < 0) list.size else at, item)
        }
        while (list.size > 10) {
            // 超限先淘汰最后一个未置顶项; 全是置顶才淘汰末尾
            val idx = list.indexOfLast { !it.pinned }
            list.removeAt(if (idx >= 0) idx else list.lastIndex)
        }
        recentLoads = list
        persistRecentLoads?.invoke(list)
    }

    /** 置顶/取消置顶: 置顶项排在所有未置顶项之前. */
    fun togglePinRecentLoad(uri: String) {
        val list = recentLoads.toMutableList()
        val i = list.indexOfFirst { it.uri == uri }
        if (i < 0) return
        val cur = list.removeAt(i)
        val item = cur.copy(pinned = !cur.pinned)
        if (item.pinned) {
            list.add(0, item)
        } else {
            val at = list.indexOfFirst { !it.pinned }
            list.add(if (at < 0) list.size else at, item)
        }
        recentLoads = list
        persistRecentLoads?.invoke(list)
    }

    fun removeRecentLoad(uri: String) {
        val list = recentLoads.filterNot { it.uri == uri }
        if (list.size == recentLoads.size) return
        recentLoads = list
        persistRecentLoads?.invoke(list)
    }

    fun clearRecentLoads() {
        recentLoads = emptyList()
        persistRecentLoads?.invoke(emptyList())
    }

    fun recentToJson(list: List<RecentLoad> = recentLoads): String {
        val arr = JSONArray()
        for (r in list) {
            arr.put(JSONObject().apply {
                put("name", r.name); put("uri", r.uri); put("folder", r.folder)
                put("pinned", r.pinned)
            })
        }
        return arr.toString()
    }

    fun recentFromJson(raw: String?): List<RecentLoad> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<RecentLoad>()
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val uri = j.optString("uri", "")
                if (uri.isBlank()) continue
                out.add(RecentLoad(
                    j.optString("name", i18n("最近加载")),
                    uri,
                    j.optBoolean("folder", false),
                    j.optBoolean("pinned", false)
                ))
            }
            out.distinctBy { it.uri }.sortedByDescending { it.pinned }.take(10)
        } catch (_: Throwable) { emptyList() }
    }

    /** 右侧快捷片基线(固定前 3 个非空地块)变更时同步槽位; 同一张地图图集尺寸变化(如追加单位池)保留已选单位槽位. */
    fun syncQuickRail(key: String, base: List<Int>, mapId: Int = activeId) {
        if (key == quickRailKey) return
        quickRailKey = key
        val sameMap = mapId == quickRailMapId && quickRailIds.isNotEmpty()
        quickRailMapId = mapId
        tilePickSlot = -1
        val maxTile = tsCols.coerceAtLeast(0) * tsRows.coerceAtLeast(0)
        if (sameMap && maxTile > 0) {
            val merged = ArrayList<Int>(3)
            val seen = HashSet<Int>()
            for (id in quickRailIds) {
                if (id > 0 && id <= maxTile && seen.add(id)) merged.add(id)
                if (merged.size >= 3) break
            }
            for (id in base) {
                if (merged.size >= 3) break
                if (id > 0 && id <= maxTile && seen.add(id)) merged.add(id)
            }
            quickRailIds = merged
            if (selectedTile > maxTile) selectedTile = 0
        } else {
            quickRailIds = base
        }
        persist?.invoke(toJson())
    }

    fun chooseTile(id: Int) {
        hideUnitGhost()
        val oldSel = selectedTile
        clearStamp()   // 点选单个瓦片: 退出印章模式
        selectedTile = id.coerceAtLeast(0)
        // 记录最近使用(去重, 最新在前, 最多 3 片)
        if (selectedTile > 0) {
            recentTiles.remove(selectedTile)
            recentTiles.add(0, selectedTile)
            while (recentTiles.size > 3) recentTiles.removeAt(recentTiles.lastIndex)
            // 右侧快捷片: 新选片不在槽位里时替换原选中片所在槽位(原选中不在则替换第 1 槽)
            val cur = quickRailIds
            if (cur.isNotEmpty() && selectedTile !in cur) {
                val m = cur.toMutableList()
                val slot = m.indexOf(oldSel).let { if (it >= 0) it else 0 }
                m[slot] = selectedTile
                quickRailIds = m
            }
        }
        onTileChanged?.invoke(selectedTile)
        persist?.invoke(toJson())
    }

    /** 长按右侧地块槽: 进入地块吸色器模式(再次长按/点槽位可取消). */
    fun beginTilePick(slot: Int) {
        if (slot !in 0 until 3) return
        tilePickSlot = slot
        showTilesetOverview = false
        showToolSub = false
        showLayers = false
        showTilingObjects = false
        showExtraTilesets = false
        showSettingsMenu = false
        showMoreTools = false
        showAdjust = false
        showWorkspaceSwitch = false
    }

    fun cancelTilePick() {
        tilePickSlot = -1
    }

    /** 点击地图吸到地块: 写入目标槽位并选中该地块; tid<=0 时返回 false 并保持吸色模式. */
    fun applyPickedTile(tid: Int): Boolean {
        val slot = tilePickSlot
        if (slot < 0 || tid <= 0) return false
        tilePickSlot = -1
        val cur = quickRailIds.toMutableList()
        while (cur.size <= slot) cur.add(0)
        cur[slot] = tid
        quickRailIds = cur
        chooseTile(tid)
        return true
    }

    /** 手工 PNG/base64/LDtk/追加地块没有分块时, 用一块覆盖整张 atlas. */
    fun defaultTilesetBlock(atlasW: Int, atlasH: Int, cols: Int, rows: Int,
                            external: Boolean = false, base64: Boolean = false): MapTilesetBlock {
        val c = cols.coerceAtLeast(1)
        val r = rows.coerceAtLeast(1)
        return MapTilesetBlock(
            name = "",
            x = 0, y = 0,
            w = atlasW.coerceAtLeast(1), h = atlasH.coerceAtLeast(1),
            cols = c, rows = r, atlasCols = c, atlasRow = 0,
            external = external, base64 = base64,
        )
    }

    /** 设置当前图集分块, 并写入当前地图标签的持久化 JSON. */
    fun updateTilesetBlocks(blocks: List<MapTilesetBlock>) {
        tilesetBlocks = blocks
        activeTab()?.blocksJson = tilesetBlocksToJson(blocks)
        pushTilingMeta()
        pushFillRects()
    }

    /**
     * 图集列数扩大(oldCols→newCols): 旧 tile id 按旧列宽重映射到新列宽, 同步更新所有本地图元数据.
     * 原生 MapDoc 的瓦片层/属性/撤销由 nativeMapRemapColumns 同步处理; 这里处理 UI 镜像与标签 JSON.
     */
    fun remapAtlasColumns(oldCols: Int, oldRows: Int, newCols: Int) {
        if (oldCols <= 0 || oldRows <= 0 || newCols <= oldCols) return
        fun rid(id: Int): Int {
            if (id <= 0) return id
            val hi = id and 0xE0000000.toInt()      // 翻转位保留(水平/垂直/对角翻转)
            val base = id and 0x1FFFFFFF
            if (base <= 0) return id
            val z = base - 1
            val r = z / oldCols
            val c = z % oldCols
            return if (r >= oldRows) id else hi or (r * newCols + c + 1)
        }
        if (tsTileProps.isNotEmpty()) {
            val m = LinkedHashMap<Int, List<TsTileProp>>()
            for ((k, v) in tsTileProps) m[rid(k)] = v
            tsTileProps = m
            activeTab()?.tilePropsJson = TileTsProps.toJson(m)
        }
        if (tsCustomTileProps.isNotEmpty()) {
            val m = LinkedHashMap<Int, List<TsTileProp>>()
            for ((k, v) in tsCustomTileProps) m[rid(k)] = v
            tsCustomTileProps = m
            activeTab()?.customTilePropsJson = TileTsProps.toJson(m)
        }
        for (i in tilingObjects.indices) {
            val o = tilingObjects[i]
            tilingObjects[i] = o.copy(
                centerId = rid(o.centerId),
                tileIds = o.tileIds.map { rid(it) },
                roleIds = o.roleIds.map { if (it > 0) rid(it) else it },
                innerAnchor = rid(o.innerAnchor)
            )
        }
        for (i in centerTypes.indices) {
            val ct = centerTypes[i]
            centerTypes[i] = ct.copy(
                tileIds = ct.tileIds.map { rid(it) },
                unitIds = ct.unitIds.map { rid(it) }
            )
        }
        selectedTile = rid(selectedTile)
        quickRailIds = quickRailIds.map { rid(it) }
        quickRailKey = ""
        val rt = recentTiles.map { rid(it) }.distinct()
        recentTiles.clear()
        recentTiles.addAll(rt)
        assembledBoard = assembledBoard.copy(cells = assembledBoard.cells.map { rid(it) })
        val tab = activeTab()
        if (tab != null) {
            tab.tilingJson = tilingObjectsToJson()
            tab.centerJson = centerTypesToJson()
            tab.assembledJson = assembledToJson()
            val am = TilesetAutoMeta.fromJson(tab.autoJson)
            if (!am.isEmpty) {
                fun aid(v: Int): Int = if (v > 0) rid(v) else v
                val next = TilesetAutoMeta(
                    wangSets = am.wangSets.map { ws ->
                        ws.copy(
                            tile = aid(ws.tile),
                            colors = ws.colors.map { it.copy(tile = aid(it.tile)) },
                            tiles = ws.tiles.map { it.copy(tileId = aid(it.tileId)) }
                        )
                    },
                    terrains = am.terrains.map { it.copy(tile = aid(it.tile)) },
                    macros = am.macros.map { it.copy(tileId = aid(it.tileId)) }
                )
                tab.autoJson = next.toJson()
            }
        }
        saveNow()
        pushTilingAutoIds()
        pushTilingForced()
    }

    /** 切地图/冷启动 reload 时从当前标签恢复分块; 空或越界则回退整图默认块. */
    fun restoreTilesetBlocks(atlasW: Int, atlasH: Int, cols: Int, rows: Int) {
        if (atlasW <= 0 || atlasH <= 0) {
            tilesetBlocks = emptyList()
            pushTilingMeta()
            pushFillRects()
            return
        }
        val parsed = tilesetBlocksFromJson(activeTab()?.blocksJson)
        val valid = parsed.isNotEmpty() && parsed.all { b ->
            b.w > 0 && b.h > 0 && b.x >= 0 && b.y >= 0 &&
                b.x + b.w <= atlasW && b.y + b.h <= atlasH &&
                b.cols > 0 && b.rows > 0 && b.atlasCols > 0 && b.atlasRow >= 0
        }
        tilesetBlocks = if (valid) parsed else listOf(
            defaultTilesetBlock(atlasW, atlasH, cols, rows)
        )
        if (!valid) activeTab()?.blocksJson = tilesetBlocksToJson(tilesetBlocks)
        pushTilingMeta()
        pushFillRects()
    }

    /** 当前图集分块 JSON(导出地图模板时写进 TMX, 重开模板时恢复分块总览). */
    fun currentBlocksJson(): String = tilesetBlocksToJson(tilesetBlocks)

    /** 将地块集块列表序列化为 blocksJson(供 Base64 重新导入更新块几何时写回标签). */
    fun encodeBlocksJson(blocks: List<MapTilesetBlock>): String = tilesetBlocksToJson(blocks)

    /** 解析 blocksJson(来自标签持久化或模板 TMX 的 endpix_blocks 属性). */
    fun parseBlocksJson(raw: String?): List<MapTilesetBlock> = tilesetBlocksFromJson(raw)

    private fun tilesetBlocksToJson(blocks: List<MapTilesetBlock>): String {
        if (blocks.isEmpty()) return ""
        val arr = JSONArray()
        for (b in blocks) {
            arr.put(JSONObject().apply {
                put("name", b.name)
                put("x", b.x); put("y", b.y); put("w", b.w); put("h", b.h)
                put("cols", b.cols); put("rows", b.rows)
                put("atlasCols", b.atlasCols); put("atlasRow", b.atlasRow)
                if (b.external) put("ext", true)
                if (b.isBase64Block) put("b64", true)
                if (b.tsx.isNotBlank()) {
                    put("tsx", b.tsx)
                    if (b.tsxCols > 0) put("tsxCols", b.tsxCols)
                    if (b.tsxRows > 0) put("tsxRows", b.tsxRows)
                }
                if (b.image.isNotBlank()) {
                    put("img", b.image)
                    if (b.trans.isNotBlank()) put("trans", b.trans)
                    if (b.srcMargin != 0) put("imgMargin", b.srcMargin)
                    if (b.srcSpacing != 0) put("imgSpacing", b.srcSpacing)
                }
            })
        }
        return arr.toString()
    }

    private fun tilesetBlocksFromJson(raw: String?): List<MapTilesetBlock> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<MapTilesetBlock>(arr.length())
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val w = j.optInt("w", 0)
                val h = j.optInt("h", 0)
                val cols = j.optInt("cols", 0)
                val rows = j.optInt("rows", 0)
                val atlasCols = j.optInt("atlasCols", 0)
                if (w <= 0 || h <= 0 || cols <= 0 || rows <= 0 || atlasCols <= 0) continue
                val rawName = j.optString("name", "")
                val lname = rawName.trim().lowercase()
                // 旧数据没有 ext 字段: 按外置导入地块集的常见名称推断(Base64/画布等)
                val ext = if (j.has("ext")) j.optBoolean("ext", false) else (
                    lname == "base64" || lname == "база64" || lname == "画布" ||
                    lname == "холст" || lname == "canvas" || lname == "kanvas"
                )
                val b64 = if (j.has("b64")) j.optBoolean("b64", false) else (
                    lname == "base64" || lname == "база64"
                )
                out.add(MapTilesetBlock(
                    name = rawName,
                    x = j.optInt("x", 0), y = j.optInt("y", 0),
                    w = w, h = h, cols = cols, rows = rows,
                    atlasCols = atlasCols, atlasRow = j.optInt("atlasRow", 0),
                    external = ext || b64, base64 = b64,
                    tsx = j.optString("tsx", ""),
                    tsxCols = j.optInt("tsxCols", 0),
                    tsxRows = j.optInt("tsxRows", 0),
                    image = j.optString("img", ""),
                    trans = j.optString("trans", ""),
                    srcMargin = j.optInt("imgMargin", 0),
                    srcSpacing = j.optInt("imgSpacing", 0),
                ))
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun chooseLayer(i: Int) {
        if (i < 0 || i >= layerCount) return
        hideUnitGhost()
        activeLayer = i
        onLayerOp?.invoke(2, i, 0)
    }

    fun toggleLayerVisible(i: Int) {
        if (i < 0 || i >= layerCount) return
        val on = !layerVisible(i)
        visMask = if (on) visMask or (1 shl i) else visMask and (1 shl i).inv()
        onLayerOp?.invoke(0, i, if (on) 1 else 0)
    }

    fun toggleLayerLocked(i: Int) {
        if (i < 0 || i >= layerCount) return
        val on = !layerLocked(i)
        lockMask = if (on) lockMask or (1 shl i) else lockMask and (1 shl i).inv()
        onLayerOp?.invoke(1, i, if (on) 1 else 0)
    }

    fun toJson(): String {
        val arr = JSONArray()
        for (t in tabs) {
            arr.put(JSONObject().apply {
                put("id", t.id); put("name", t.name)
                put("w", t.wTiles); put("h", t.hTiles)
                put("tw", t.tileW); put("th", t.tileH)
                put("created", t.createdAt)
                put("blocks", t.blocksJson)
                put("auto", t.autoJson)
                put("tprops", t.tilePropsJson)
                put("cprops", t.customTilePropsJson)
                put("tiling", t.tilingJson)
                put("tilingOn", t.tilingEnabledId)
                put("centers", t.centerJson)
                put("centerOn", t.centerSelectedId)
                put("assembled", t.assembledJson)
                put("extraTs", t.extraTilesetsJson)
                put("extraTsOn", t.extraTilesetEnabledId)
                put("upools", t.unitPoolJson)
                put("dTilingW", t.draftTilingW); put("dTilingH", t.draftTilingH)
                put("dAssembleW", t.draftAssembleW); put("dAssembleH", t.draftAssembleH)
                put("vz", t.viewZ); put("vx", t.viewX); put("vy", t.viewY)
            })
        }
        return JSONObject().apply {
            put("tabs", arr)
            put("active", activeId)
            // 当前选中的地块(含单位地块)与右侧 3 个快捷片槽位/画笔「单位长移」开关:
            // 切后台回前台/冷启动恢复, 避免被重置回地面地块
            put("selTile", selectedTile)
            put("railKey", quickRailKey)
            put("railMap", quickRailMapId)
            put("rail", JSONArray().apply { for (id in quickRailIds) put(id) })
            put("unitLongMove", unitLongMove)
        }.toString()
    }

    fun restore(raw: String?) {
        tabs.clear()
        activeId = 0
        tilesetBlocks = emptyList()
        selectedTile = 0
        quickRailKey = ""
        quickRailMapId = -1
        quickRailIds = emptyList()
        unitLongMove = true
        if (raw.isNullOrBlank()) return
        try {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("tabs") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val id = j.optInt("id", 0)
                if (id <= 0) continue
                tabs.add(MapTabInfo(
                    id = id,
                    name = j.optString("name", i18n("地图$id", "Map $id", "Peta $id", "Карта $id")),
                    wTiles = j.optInt("w", 64),
                    hTiles = j.optInt("h", 64),
                    tileW = j.optInt("tw", 16),
                    tileH = j.optInt("th", 16),
                    createdAt = j.optLong("created", System.currentTimeMillis()),
                    blocksJson = j.optString("blocks", ""),
                    autoJson = j.optString("auto", ""),
                    tilePropsJson = j.optString("tprops", ""),
                    customTilePropsJson = j.optString("cprops", ""),
                    tilingJson = j.optString("tiling", ""),
                    tilingEnabledId = j.optInt("tilingOn", -1),
                    centerJson = j.optString("centers", ""),
                    centerSelectedId = j.optInt("centerOn", -1),
                    assembledJson = j.optString("assembled", ""),
                    extraTilesetsJson = j.optString("extraTs", ""),
                    extraTilesetEnabledId = j.optInt("extraTsOn", -1),
                    unitPoolJson = j.optString("upools", ""),
                    draftTilingW = j.optInt("dTilingW", 32),
                    draftTilingH = j.optInt("dTilingH", 32),
                    draftAssembleW = j.optInt("dAssembleW", 32),
                    draftAssembleH = j.optInt("dAssembleH", 32),
                    viewZ = j.optDouble("vz", 0.0).toFloat(),
                    viewX = j.optDouble("vx", 0.0).toFloat(),
                    viewY = j.optDouble("vy", 0.0).toFloat(),
                ))
            }
            val act = o.optInt("active", 0)
            activeId = if (tabs.any { it.id == act }) act else (tabs.firstOrNull()?.id ?: 0)
            selectedTile = o.optInt("selTile", 0).coerceAtLeast(0)
            quickRailKey = o.optString("railKey", "")
            quickRailMapId = o.optInt("railMap", -1)
            val rail = o.optJSONArray("rail")
            if (rail != null) {
                val ids = ArrayList<Int>(rail.length())
                for (i in 0 until rail.length()) ids.add(rail.optInt(i, 0))
                quickRailIds = ids
            }
            unitLongMove = o.optBoolean("unitLongMove", true)
        } catch (_: Throwable) {
            tabs.clear(); activeId = 0
            selectedTile = 0; quickRailKey = ""; quickRailMapId = -1
            quickRailIds = emptyList(); unitLongMove = true
        }
    }

    fun saveNow() {
        persist?.invoke(toJson())
    }
}
