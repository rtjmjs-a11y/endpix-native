package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 地块集总览里的「加载单位面板」(与「地面面板」二选一).
 *
 * - 只作用于地图 **Units 层**: 选中的单位由 MainActivity 分配/复用一个 Base64 空图像单位地块,
 *   并写入默认 TSX 属性 `unit` + `team`, 之后切到 Units 层即可在地图里放置.
 * - 单位精灵全部来自用户提供的游戏安装包样本(APK): [RwUnitCatalog.ensureLoaded] 解析 INI/DEX,
 *   [RwUnitCatalog.sprite] 返回已按队伍色着色的**完整实体精灵**(本体+背图+全部可见炮塔+腿段/脚+手臂).
 * - 队伍 id 取 [RwUnitCatalog.TEAM_IDS] 全部 12 个合法值(-2, -1, 0..9), 直接对应 RW TSX `team` 属性原始值,
 *   颜色统一走 [RwUnitCatalog.teamColor](-1/-2 返回中性色).
 * - 列表**固定一行 7 个卡片**([RW_UNIT_COLS], 手机竖屏 360dp 也是 7 个): 每行占满面板宽度、间距均匀,
 *   最后一行不足 7 个用等宽占位保持列宽一致; 预览画一个正方形地面格参考框, 精灵**完整整张**等比 fit
 *   (最长边 ≤ 格 * 0.9), 全部最近邻(FilterQuality.None), 绝不拉伸/裁剪.
 * - 分类筛选取 [RwUnitSpec.category](building/defense/land/amphibious/air/water/hover/other, 固定顺序);
 *   「全部」时按分类分组 + 小分组标题(分类名 · 数量), 组内按名称排序; 选中某分类只显示该分类.
 * - 来源筛选取 [RwUnitSpec.source](ini/dex/mod, 大小写忽略); 搜索匹配 displayName / name / iniEntry / modTitle.
 * - 顶部: 「加载模组」([RwUnitHub.requestPickMod]) 单独一行(右侧仅 ✕ 关闭) / 其下显示开关行
 *   「显示单位体积」([MapHub.toggleUnitVolume]) + 「显示单位射程」([MapHub.toggleUnitRange]) /
 *   [RwUnitHub.modMessage] / 已加载模组 chip([RwUnitCatalog.modInfos], 带 ✕ 移除) / 12 个队伍 /
 *   搜索框 + 来源 chips / 分类 chips(带数量, FlowRow 自动换行, 9 个分类全部直接可见) /
 *   「最近使用」快捷行([RwUnitHub.recentNames]).
 * - 性能: 预览解码一律 produceState + [Dispatchers.IO](命中 [RwUnitCatalog.sprite] 缓存), 不在主线程解码;
 *   行模型(标题行 + 7 列行)按 (列表, 分类) 预先 remember, LazyColumn 用稳定 key/contentType, 避免大量重组.
 * - 目录/模组只在 [RwUnitHub.rev] 变化时重读(不在加载结束后再 rev++, 否则无限重载).
 */

/** 单位列表固定列数: 一行 7 个卡片(360dp 竖屏也是 7 个). */
private const val RW_UNIT_COLS = 7

/** 分类筛选固定顺序(与 [RwUnitSpec.category] 取值一致, 未知值归 other). */
private val RW_UNIT_CATEGORIES = listOf(
    "building", "defense", "land", "amphibious", "air", "water", "hover", "other"
)

/** 单位来源筛选顺序(与 [RwUnitSpec.source] 取值一致, 大小写忽略匹配). */
private val RW_UNIT_SOURCES = listOf("ini", "dex", "mod")

/** 列表行模型: [headerCat] 非空 = 分组标题行, 否则 = 一行(最多 [RW_UNIT_COLS] 个)单位卡片. */
private class RwListRow(
    val key: String,
    val headerCat: String?,
    val count: Int,
    val items: List<RwUnitSpec>,
)

/** 规范化分类(未知/空值归 other). */
private fun rwCategoryOf(spec: RwUnitSpec): String {
    val c = spec.category.trim().lowercase()
    return if (c in RW_UNIT_CATEGORIES) c else "other"
}

/** 分类筛选 chip / 分组标题用的完整分类名(四语). */
private fun rwCategoryLabel(category: String): String = when (category) {
    "building" -> i18n("建筑", "Building", "Bangunan", "Постройки")
    "defense" -> i18n("防御", "Defense", "Pertahanan", "Оборона")
    "land" -> i18n("陆军", "Land", "Darat", "Сухопутные")
    "amphibious" -> i18n("两栖·越障", "Amphibious", "Amfibi", "Амфибии")
    "air" -> i18n("空军", "Air", "Udara", "Воздушные")
    "water" -> i18n("海军", "Navy", "Laut", "Морские")
    "hover" -> i18n("悬浮", "Hover", "Melayang", "Парящие")
    else -> i18n("其他", "Other", "Lainnya", "Прочие")
}

/** 卡片底部小标签用的**短**分类名(7 列窄卡片放得下; 中文两字, 英文/俄文缩写). */
private fun rwCategoryTagLabel(category: String): String = when (category) {
    "building" -> i18n("建筑", "Bld", "Bgn", "Постр")
    "defense" -> i18n("防御", "Def", "Tahan", "Обор")
    "land" -> i18n("陆军", "Land", "Darat", "Суша")
    "amphibious" -> i18n("两栖", "Amph", "Amf", "Амф")
    "air" -> i18n("空军", "Air", "Udara", "ВВ")
    "water" -> i18n("海军", "Sea", "Laut", "ВМФ")
    "hover" -> i18n("悬浮", "Hover", "Hover", "Пар")
    else -> i18n("其他", "Other", "Lain", "Проч")
}

/** 组内排序: 显示名优先(空则用单位名), 再按单位名. */
private val rwUnitOrder: Comparator<RwUnitSpec> = compareBy(
    { (it.displayName.ifBlank { it.name }).lowercase() },
    { it.name.lowercase() },
)

/** 由已按 搜索+来源 过滤的列表生成行模型(分类为空 = 全部分组; 否则只保留该分类). */
private fun rwBuildRows(base: List<RwUnitSpec>, categoryFilter: String): List<RwListRow> {
    val out = ArrayList<RwListRow>()
    val grouped = categoryFilter.isEmpty()
    val cats = if (grouped) RW_UNIT_CATEGORIES else listOf(categoryFilter)
    for (cat in cats) {
        val items = base.filter { rwCategoryOf(it) == cat }.sortedWith(rwUnitOrder)
        if (items.isEmpty()) continue
        if (grouped) out.add(RwListRow("h:$cat", cat, items.size, emptyList()))
        var i = 0
        var r = 0
        while (i < items.size) {
            val end = minOf(i + RW_UNIT_COLS, items.size)
            val slice = items.subList(i, end).toList()
            out.add(RwListRow("u:$cat:$r:${slice[0].name}", null, 0, slice))
            i = end
            r++
        }
    }
    return out
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RwUnitLoadPanel(modifier: Modifier = Modifier, onClose: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var specs by remember { mutableStateOf<List<RwUnitSpec>>(emptyList()) }
    var mods by remember { mutableStateOf<List<RwModInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var firstLoad by remember { mutableStateOf(true) }
    var hasApk by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf("") }  // ""=全部; RW_UNIT_CATEGORIES 之一
    var sourceFilter by remember { mutableStateOf("") }    // ""=全部; ini/dex/mod

    // 首次打开读 APK 解析单位目录(阻塞 IO, 放后台线程); 之后只在 RwUnitHub.rev 变化
    // (MainActivity 模组加载完成 / 本面板移除模组)时重读. 这里绝不能再 rev++, 否则无限重载循环.
    LaunchedEffect(RwUnitHub.rev) {
        if (firstLoad) {
            loading = true
            RwUnitHub.loading = true
        }
        RwUnitHub.error = ""
        val apk = withContext(Dispatchers.IO) {
            try { GameApkCache.latest(ctx) } catch (_: Throwable) { null }
        }
        hasApk = apk != null
        val list = withContext(Dispatchers.IO) {
            try { RwUnitCatalog.ensureLoaded(ctx) } catch (_: Throwable) { emptyList() }
        }
        val modList = withContext(Dispatchers.IO) {
            try { RwUnitCatalog.modInfos(ctx) } catch (_: Throwable) { emptyList() }
        }
        specs = list
        mods = modList
        if (list.isEmpty()) {
            RwUnitHub.error = if (apk == null) {
                i18n("未找到游戏安装包样本，请先在设置→游戏安装包添加")
            } else {
                i18n("安装包样本里没有解析到可放置的单位",
                    "No placeable units found in the APK sample",
                    "Tidak ada unit yang dapat ditempatkan di sampel APK",
                    "В образце APK не найдено юнитов для размещения")
            }
        }
        RwUnitHub.loading = false
        loading = false
        firstLoad = false
    }

    // 移除模组: IO 线程删文件+注销, 回主线程重读目录并刷新
    val removeMod: (RwModInfo) -> Unit = { info ->
        if (!RwUnitHub.modBusy) {
            RwUnitHub.modBusy = true
            scope.launch {
                withContext(Dispatchers.IO) {
                    try { RwUnitCatalog.removeMod(ctx, info.path) } catch (_: Throwable) { }
                }
                val list = withContext(Dispatchers.IO) {
                    try { RwUnitCatalog.ensureLoaded(ctx) } catch (_: Throwable) { emptyList() }
                }
                val modList = withContext(Dispatchers.IO) {
                    try { RwUnitCatalog.modInfos(ctx) } catch (_: Throwable) { emptyList() }
                }
                specs = list
                mods = modList
                RwUnitHub.modMessage = i18n(
                    "已移除模组：${info.title}",
                    "Mod removed: ${info.title}",
                    "Mod dihapus: ${info.title}",
                    "Мод удалён: ${info.title}"
                )
                RwUnitHub.modBusy = false
                RwUnitHub.rev++
            }
        }
    }

    val unitsIdx = MapHub.unitsLayerIndex()
    val team = RwUnitHub.teamId
    val busy = RwUnitHub.busy
    val modBusy = RwUnitHub.modBusy
    val modMessage = RwUnitHub.modMessage
    val showVolume = MapHub.showUnitVolume
    val showRange = MapHub.showUnitRange
    val picked = RwUnitHub.pickedName
    val recentNames = RwUnitHub.recentNames

    // 搜索(显示名/单位名/INI 条目/模组标题, 忽略大小写) + 来源筛选; 分类只影响分组与显示
    val base = remember(specs, query, sourceFilter) {
        val q = query.trim().lowercase()
        specs.filter { s ->
            val passSource = sourceFilter.isEmpty() || s.source.equals(sourceFilter, true)
            passSource && (q.isEmpty() ||
                s.displayName.lowercase().contains(q) ||
                s.name.lowercase().contains(q) ||
                s.iniEntry.lowercase().contains(q) ||
                s.modTitle.lowercase().contains(q))
        }
    }
    // 各分类数量(在当前 搜索+来源 结果里统计, 分类 chip 上直接显示, 方便判断该点哪个)
    val catCounts = remember(base) {
        val m = HashMap<String, Int>()
        for (s in base) {
            val c = rwCategoryOf(s)
            m[c] = (m[c] ?: 0) + 1
        }
        m
    }
    val rows = remember(base, categoryFilter) { rwBuildRows(base, categoryFilter) }
    val shownCount = remember(rows) { rows.sumOf { it.items.size } }
    // 最近使用: 只在当前加载出来的 specs 里找, 找不到的跳过
    val recentSpecs = remember(specs, recentNames) {
        if (recentNames.isEmpty() || specs.isEmpty()) {
            emptyList()
        } else {
            val byName = HashMap<String, RwUnitSpec>()
            for (s in specs) {
                val k = s.name.lowercase()
                if (!byName.containsKey(k)) byName[k] = s
            }
            recentNames.mapNotNull { byName[it.trim().lowercase()] }
        }
    }

    Column(
        modifier.fillMaxSize()
            .background(Ep.Panel, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            // 面板自身吃掉点击, 避免点空白处误关总览
            .clickable(interactionSource = null, indication = null) { }
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        // 加载模组单独一行(打开系统文件选择器), 右侧仅关闭 ✕
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RwUnitButton(
                label = if (modBusy) {
                    i18n("加载中…", "Loading…", "Memuat…", "Загрузка…")
                } else {
                    i18n("加载模组", "Load mod", "Muat mod", "Загрузить мод")
                },
                selected = false,
                enabled = !modBusy,
                modifier = Modifier.weight(1f)
            ) { RwUnitHub.requestPickMod() }
            if (onClose != null) {
                EpIcon(36, Ep.DangerSoft, modifier = Modifier
                    .epClickable(interactionSource = null, indication = null) { onClose() }
                    .padding(horizontal = 4.dp), size = 12.dp)
            }
        }
        Spacer(Modifier.height(4.dp))
        // 显示开关行: 显示单位体积(整体单位图像体积 ↔ 单格) / 显示单位射程(原游戏白色细圆圈)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RwUnitButton(
                label = i18n("显示单位体积", "Show unit volume", "Tampilkan volume unit", "Показать объём юнита"),
                selected = showVolume,
                enabled = true,
                modifier = Modifier.weight(1f)
            ) { MapHub.toggleUnitVolume() }
            RwUnitButton(
                label = i18n("显示单位射程", "Show unit range", "Tampilkan jangkauan unit", "Показать дальность юнита"),
                selected = showRange,
                enabled = true,
                modifier = Modifier.weight(1f)
            ) { MapHub.toggleUnitRange() }
        }
        Spacer(Modifier.height(4.dp))

        // 信息条(单行): 作用范围说明 + 右侧 忙碌/数量; 缺 Units 层时下面补一行警告
        Row(
            Modifier.fillMaxWidth()
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("Units 层 · Base64 空图像地块 · 属性 unit/team",
                    "Units layer · Base64 empty-image tile · props unit/team",
                    "Lapisan Units · ubin gambar kosong Base64 · properti unit/team",
                    "Слой Units · плитка с пустым изображением Base64 · свойства unit/team"),
                color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 10.5.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            if (busy) {
                Text(
                    i18n("分配单位地块…", "Allocating unit tile…", "Mengalokasikan ubin unit…", "Выделение плитки юнита…"),
                    color = Ep.Accent, fontSize = 8.5.sp, lineHeight = 10.5.sp,
                    maxLines = 1, softWrap = false
                )
            } else {
                Text(
                    i18n("显示 $shownCount / 共 ${specs.size}",
                        "Showing $shownCount / ${specs.size}",
                        "Menampilkan $shownCount / ${specs.size}",
                        "Показано $shownCount / ${specs.size}"),
                    color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 10.5.sp,
                    maxLines = 1, softWrap = false
                )
            }
        }
        if (unitsIdx < 0) {
            Spacer(Modifier.height(2.dp))
            Text(
                i18n("当前地图没有 Units 单位层", "This map has no Units layer",
                    "Peta ini tidak memiliki lapisan Units", "На этой карте нет слоя Units"),
                color = Ep.DangerSoft, fontSize = 8.5.sp, lineHeight = 10.5.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
            )
        }

        // 模组状态: 结果提示(成功/失败) + 已加载模组 chip(带 ✕ 移除)
        if (modBusy || modMessage.isNotEmpty()) {
            Spacer(Modifier.height(3.dp))
            Text(
                if (modBusy) {
                    i18n("正在处理模组…", "Processing mod…", "Memproses mod…", "Обработка мода…")
                } else modMessage,
                color = if (modBusy) Ep.Accent else Ep.Sub,
                fontSize = 8.5.sp, lineHeight = 10.5.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (mods.isNotEmpty()) {
            Spacer(Modifier.height(3.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (m in mods) {
                    RwModChip(info = m, enabled = !modBusy) { removeMod(m) }
                }
            }
        }
        Spacer(Modifier.height(4.dp))

        // 队伍选择: 全部 12 个合法队伍(-2, -1, 0..9), 颜色统一走 RwUnitCatalog.teamColor
        // 负号队伍用胶囊加宽 + 稍小字号, 保证 "-1"/"-2" 放得下; 行可横向滚动防窄屏挤掉
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (t in RwUnitCatalog.TEAM_IDS) {
                val sel = team == t
                val argb = RwUnitCatalog.teamColor(t)
                val shape = if (t < 0) RoundedCornerShape(12.dp) else RoundedCornerShape(3.dp)
                Box(
                    Modifier.height(24.dp).width(if (t < 0) 30.dp else 24.dp)
                        .background(Color(argb), shape)
                        .border(
                            if (sel) 2.dp else 1.dp,
                            if (sel) Color.White else Ep.Line,
                            shape
                        )
                        .epClickable(interactionSource = null, indication = null) {
                            RwUnitHub.teamId = t
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        t.toString(),
                        color = rwTeamTextColor(argb),
                        fontSize = if (t < 0) 8.sp else 9.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1, softWrap = false
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))

        // 搜索框(带放大镜/清空) + 来源筛选 chips(全部/INI/DEX/MOD) 同一行, 省高度
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.weight(1f).height(24.dp)
                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                    .padding(start = 4.dp, end = 3.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EpIcon(84, Ep.Sub, size = 10.dp)
                    Spacer(Modifier.width(3.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                i18n("搜索名称 / 代号 / INI", "Search name / code / INI",
                                    "Cari nama / kode / INI", "Поиск имени / кода / INI"),
                                color = Ep.Sub, fontSize = 9.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Ep.Text, fontSize = 9.5.sp),
                            cursorBrush = SolidColor(Ep.Accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (query.isNotEmpty()) {
                        EpIcon(36, Ep.Sub, modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) { query = "" }
                            .padding(horizontal = 2.dp), size = 9.dp)
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RwUnitChip(i18n("全部", "All", "Semua", "Все"), sourceFilter.isEmpty()) { sourceFilter = "" }
                for (s in RW_UNIT_SOURCES) {
                    RwUnitChip(s.uppercase(), sourceFilter == s) { sourceFilter = s }
                }
            }
        }
        Spacer(Modifier.height(4.dp))

        // 分类筛选 chips(带数量): 自动换行(FlowRow), 360dp 竖屏也**全部直接可见**, 不需要横向滑动
        // 全部 / 建筑 / 防御 / 陆军 / 两栖·越障 / 空军 / 海军 / 悬浮 / 其他
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            RwUnitChip(i18n("全部", "All", "Semua", "Все"), categoryFilter.isEmpty(), base.size) {
                categoryFilter = ""
            }
            for (c in RW_UNIT_CATEGORIES) {
                RwUnitChip(rwCategoryLabel(c), categoryFilter == c, catCounts[c] ?: 0) {
                    categoryFilter = c
                }
            }
        }

        // 最近使用快捷行(只在能解析到当前已加载单位时显示; 点一下直接选)
        if (recentSpecs.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    i18n("最近", "Recent", "Terbaru", "Недавние"),
                    color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1, softWrap = false
                )
                for (spec in recentSpecs) {
                    RwRecentChip(
                        spec = spec,
                        team = team,
                        selected = picked.isNotEmpty() && picked.equals(spec.name, true),
                        enabled = !busy
                    ) {
                        if (!RwUnitHub.busy) RwUnitHub.pick(spec, RwUnitHub.teamId)
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))

        // 主体
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                loading -> RwUnitCenterText(
                    i18n("正在读取游戏安装包单位资源…", "Reading unit resources from the game APK…",
                        "Membaca sumber daya unit dari APK game…", "Чтение ресурсов юнитов из APK игры…")
                )
                !hasApk -> RwUnitCenterText(
                    i18n("未找到游戏安装包样本，请先在设置→游戏安装包添加")
                )
                specs.isEmpty() -> RwUnitCenterText(
                    i18n("安装包样本里没有解析到可放置的单位",
                        "No placeable units found in the APK sample",
                        "Tidak ada unit yang dapat ditempatkan di sampel APK",
                        "В образце APK не найдено юнитов для размещения")
                )
                rows.isEmpty() -> RwUnitCenterText(
                    i18n("没有匹配的单位", "No matching units", "Tidak ada unit yang cocok", "Нет подходящих юнитов")
                )
                else -> {
                    // 固定 7 列: 每行占满宽度、间距均匀, 不足 7 个用等宽占位保持列宽一致
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        items(
                            count = rows.size,
                            key = { i -> rows[i].key },
                            contentType = { i -> if (rows[i].headerCat != null) 0 else 1 }
                        ) { i ->
                            val row = rows[i]
                            val cat = row.headerCat
                            if (cat != null) {
                                RwUnitGroupHeader(cat, row.count)
                            } else {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    for (spec in row.items) {
                                        Box(Modifier.weight(1f)) {
                                            RwUnitCell(
                                                spec = spec,
                                                team = team,
                                                selected = picked.isNotEmpty() &&
                                                    picked.equals(spec.name, true),
                                                enabled = !busy
                                            ) {
                                                if (!RwUnitHub.busy) {
                                                    RwUnitHub.pick(spec, RwUnitHub.teamId)
                                                }
                                            }
                                        }
                                    }
                                    repeat(RW_UNIT_COLS - row.items.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RwUnitCenterText(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text, color = Ep.Sub, fontSize = 10.sp, lineHeight = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
    }
}

/** 筛选 chip(20dp 扁平): 选中 HighlightSel 底/黑字; 可带数量(分类 chips 用). */
@Composable
private fun RwUnitChip(
    label: String,
    selected: Boolean,
    count: Int = -1,
    onClick: () -> Unit,
) {
    Box(
        Modifier.height(20.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                color = if (selected) Color.Black else Ep.Text,
                fontSize = 9.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1, softWrap = false
            )
            if (count >= 0) {
                Spacer(Modifier.width(3.dp))
                Text(
                    count.toString(),
                    color = if (selected) Color.Black.copy(alpha = 0.7f) else Ep.Sub,
                    fontSize = 8.sp,
                    maxLines = 1, softWrap = false
                )
            }
        }
    }
}

/** 分类小分组标题: 强调色竖条 + 分类名 + 「· 数量」+ 细分隔线. */
@Composable
private fun RwUnitGroupHeader(category: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.width(2.dp).height(9.dp)
                .background(Ep.Accent, RoundedCornerShape(1.dp))
        )
        Spacer(Modifier.width(4.dp))
        Text(
            rwCategoryLabel(category),
            color = Ep.Text, fontSize = 9.sp, lineHeight = 11.sp,
            fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false
        )
        Spacer(Modifier.width(3.dp))
        Text(
            "· $count",
            color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 11.sp,
            maxLines = 1, softWrap = false
        )
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Ep.Line))
    }
}

/** 面板操作按钮(24dp 扁平): 选中 HighlightSel 底/黑字; 未选中 Panel2 底 + Line 边 + Ep.Text; 禁用灰字. */
@Composable
private fun RwUnitButton(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier.height(24.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null, enabled = enabled) { onClick() }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                selected -> Color.Black
                enabled -> Ep.Text
                else -> Ep.Sub
            },
            fontSize = 9.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
        )
    }
}

/** 已加载模组 chip: 标题 + 单位数 + 小 ✕(点击移除该模组). */
@Composable
private fun RwModChip(info: RwModInfo, enabled: Boolean, onRemove: () -> Unit) {
    Row(
        Modifier.height(18.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            .padding(start = 5.dp, end = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            info.title + " · " + i18n(
                "${info.unitCount} 个单位",
                "${info.unitCount} units",
                "${info.unitCount} unit",
                "${info.unitCount} юнитов"
            ),
            color = Ep.Text, fontSize = 8.sp, lineHeight = 9.sp,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 140.dp)
        )
        Spacer(Modifier.width(2.dp))
        EpIcon(
            36, Ep.DangerSoft,
            modifier = Modifier.epClickable(
                interactionSource = null, indication = null, enabled = enabled
            ) { onRemove() },
            size = 10.dp,
            enabled = enabled
        )
    }
}

/**
 * 单位精灵预览: [RwUnitCatalog.sprite] 在 [Dispatchers.IO] 解码/合成(命中目录缓存),
 * **完整整张**精灵等比 fit 进给定区域(最长边 ≤ 区域 * 0.9), 最近邻采样, 绝不拉伸/裁剪.
 */
@Composable
private fun RwSpritePreview(spec: RwUnitSpec, team: Int, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, spec, team, RwUnitHub.rev) {
        value = withContext(Dispatchers.IO) {
            try { RwUnitCatalog.sprite(ctx, spec, team) } catch (_: Throwable) { null }
        }
    }
    val img: ImageBitmap? = remember(bmp) { bmp?.asImageBitmap() }
    Canvas(modifier) {
        val i = img ?: return@Canvas
        val availW = size.width
        val availH = size.height
        if (availW <= 0f || availH <= 0f) return@Canvas
        val bw = i.width.coerceAtLeast(1)
        val bh = i.height.coerceAtLeast(1)
        val maxSide = minOf(availW, availH) * 0.9f
        if (maxSide < 1f) return@Canvas
        val scale = minOf(maxSide / bw.toFloat(), maxSide / bh.toFloat())
        val dstW = (bw * scale).roundToInt().coerceAtLeast(1)
        val dstH = (bh * scale).roundToInt().coerceAtLeast(1)
        // 完整 sprite 整张绘制(不裁剪/不取局部), 最近邻采样保持像素锐利
        drawImage(
            i,
            dstOffset = IntOffset(
                ((availW - dstW) * 0.5f).roundToInt(),
                ((availH - dstH) * 0.5f).roundToInt()
            ),
            dstSize = IntSize(dstW, dstH),
            filterQuality = FilterQuality.None
        )
    }
}

/** 「最近使用」快捷胶囊: 小精灵 + 显示名, 点一下直接选. */
@Composable
private fun RwRecentChip(
    spec: RwUnitSpec,
    team: Int,
    selected: Boolean,
    enabled: Boolean,
    onPick: () -> Unit,
) {
    val title = remember(spec) { spec.displayName.ifBlank { spec.name } }
    Row(
        Modifier.height(22.dp)
            .background(
                if (selected) Ep.HighlightSel.copy(alpha = 0.35f) else Ep.Panel2,
                RoundedCornerShape(3.dp)
            )
            .border(
                1.dp,
                if (selected) Ep.Accent else Ep.Line,
                RoundedCornerShape(3.dp)
            )
            .epClickable(interactionSource = null, indication = null, enabled = enabled) { onPick() }
            .padding(start = 2.dp, end = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RwSpritePreview(spec, team, Modifier.size(18.dp))
        Spacer(Modifier.width(3.dp))
        Text(
            title, color = Ep.Text, fontSize = 8.sp, lineHeight = 10.sp,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 64.dp)
        )
    }
}

/** 单位列表单项(7 列窄卡片): 完整实体精灵(等比居中, 最近邻) + 队伍 id 徽标 + 名称/代号/分类+来源标签. */
@Composable
private fun RwUnitCell(
    spec: RwUnitSpec,
    team: Int,
    selected: Boolean,
    enabled: Boolean,
    onPick: () -> Unit,
) {
    val title = remember(spec) { spec.displayName.ifBlank { spec.name } }
    val catTag = remember(spec) { rwCategoryTagLabel(rwCategoryOf(spec)) }
    val srcTag = remember(spec) { spec.source.uppercase() }

    Column(
        Modifier.fillMaxWidth()
            .background(
                if (selected) Ep.HighlightSel.copy(alpha = 0.35f) else Ep.Panel2,
                RoundedCornerShape(3.dp)
            )
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) Ep.Accent else Ep.Line,
                RoundedCornerShape(3.dp)
            )
            .epClickable(
                interactionSource = null,
                indication = null,
                enabled = enabled
            ) { onPick() }
            .padding(2.dp)
    ) {
        // 地面格参考框: 随列宽自适应(正方形), 精灵等比 fit 进格内(最长边 ≤ 格 * 0.9), 形状完整且很小
        Box(
            Modifier.align(Alignment.CenterHorizontally).fillMaxWidth().aspectRatio(1f)
                .background(Ep.Panel, RoundedCornerShape(2.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(2.dp))
        ) {
            RwSpritePreview(spec, team, Modifier.fillMaxSize())
            // 队伍 id 徽标: 放格角, 不遮单位形状; -1/-2 用胶囊放得下负号
            RwTeamBadge(team = team, size = 9.dp, modifier = Modifier.align(Alignment.TopStart))
        }
        Spacer(Modifier.height(2.dp))
        Text(
            title, color = Ep.Text, fontSize = 8.sp, lineHeight = 9.5.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            spec.name, color = Ep.Sub, fontSize = 6.sp, lineHeight = 7.5.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(2.dp))
        // 底部两个标签: 左=分类短标签(自适应), 右=来源(INI/DEX/MOD, 按内容宽度)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            RwUnitTag(catTag, Modifier.weight(1f))
            RwUnitTag(srcTag)
        }
    }
}

/** 队伍 id 小徽标(Compose 版): 0..9 圆底, -1/-2 胶囊底(负号放得下), 颜色走 [RwUnitCatalog.teamColor]. */
@Composable
private fun RwTeamBadge(team: Int, size: Dp, modifier: Modifier = Modifier) {
    val argb = RwUnitCatalog.teamColor(team)
    val neg = team < 0
    Box(
        modifier.height(size)
            .width(if (neg) size * 1.7f else size)
            .background(Color(argb), CircleShape)
            .border(1.dp, Color.Black.copy(alpha = 0.65f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            team.toString(),
            color = rwTeamTextColor(argb),
            fontSize = if (neg) 5.sp else 5.5.sp,
            lineHeight = if (neg) 5.sp else 5.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1, softWrap = false
        )
    }
}

@Composable
private fun RwUnitTag(label: String, modifier: Modifier = Modifier) {
    Box(
        modifier.height(11.dp)
            .background(Ep.Panel, RoundedCornerShape(2.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(2.dp))
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = Ep.Sub, fontSize = 6.sp, lineHeight = 7.sp,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
        )
    }
}

/** 队伍色圆底上的文字对比色(亮底用黑字, 暗底用白字). */
internal fun rwTeamTextColor(argb: Int): Color {
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
    return if (lum > 0.55f) Color.Black else Color.White
}

/** Canvas 队伍 id 徽标用的画笔组(remember 一次复用, 避免每帧创建 Paint). */
internal class RwTeamBadgePaints {
    val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
    }
    val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = android.graphics.Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    val textStroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = android.graphics.Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        style = android.graphics.Paint.Style.STROKE
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
}

/**
 * 画队伍 id 徽标(地图叠层 / 右侧快捷条共用):
 * 0..9 画圆底, -1/-2 画胶囊底并按文字宽度自适应字号, 保证 "-1"/"-2" 不溢出;
 * 颜色统一走 [RwUnitCatalog.teamColor]; 非合法队伍直接不画.
 *
 * @param r 圆半径(px); 胶囊半宽 = r(单数字) 或按文字加宽(上限 2.2r).
 */
internal fun drawTeamBadge(
    nc: android.graphics.Canvas,
    cx: Float,
    cy: Float,
    r: Float,
    team: Int,
    p: RwTeamBadgePaints,
) {
    if (!RwUnitCatalog.isValidTeam(team)) return
    if (r <= 0f) return
    val argb = RwUnitCatalog.teamColor(team)
    val label = team.toString()
    var fontPx = (r * 1.3f).coerceAtLeast(3f)
    p.text.textSize = fontPx
    var tw = p.text.measureText(label)
    val halfW = if (team < 0) (tw * 0.5f + r * 0.45f).coerceIn(r, r * 2.2f) else r
    val innerW = halfW * 2f - r * 0.5f
    if (tw > innerW && tw > 0f) {
        fontPx *= (innerW / tw).coerceAtLeast(0.4f)
        p.text.textSize = fontPx
        tw = p.text.measureText(label)
    }
    p.bg.color = argb
    p.ring.color = 0xE6000000.toInt()
    p.ring.strokeWidth = (r * 0.2f).coerceAtLeast(0.6f)
    val rect = android.graphics.RectF(cx - halfW, cy - r, cx + halfW, cy + r)
    nc.drawRoundRect(rect, r, r, p.bg)
    nc.drawRoundRect(rect, r, r, p.ring)
    p.textStroke.textSize = fontPx
    p.textStroke.strokeWidth = (fontPx * 0.16f).coerceAtLeast(0.6f)
    p.textStroke.color = 0xE6000000.toInt()
    p.text.color = rwTeamTextColor(argb).toArgb()
    val fm = p.text.fontMetrics
    val baseY = cy - (fm.ascent + fm.descent) * 0.5f
    nc.drawText(label, cx, baseY, p.textStroke)
    nc.drawText(label, cx, baseY, p.text)
}
