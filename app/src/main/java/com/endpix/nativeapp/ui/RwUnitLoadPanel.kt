package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 地块集总览里的「加载单位面板」(与「地面面板」二选一).
 *
 * - 只作用于地图 **Units 层**: 选中的单位由 MainActivity 分配/复用一个 Base64 空图像单位地块,
 *   并写入默认 TSX 属性 `unit` + `team`, 之后切到 Units 层即可在地图里放置.
 * - 单位精灵全部来自用户提供的游戏安装包样本(APK): [RwUnitCatalog.ensureLoaded] 解析 INI/DEX,
 *   [RwUnitCatalog.sprite] 返回已按队伍色着色的**真实实体精灵**(本体+背图+炮塔首帧).
 * - 队伍 id 0..9 直接对应 RW TSX `team` 属性原始值, 颜色取 [RwUnitCatalog.teamColor].
 * - 列表只对可见项解码精灵(produceState + Dispatchers.IO); 每张卡片画一个小的**地面格参考框**(40dp),
 *   精灵等比 fit 进这个格内(最长边 ≤ 格 * 0.9) → 预览很小、形状完整、绝不拉伸.
 */
@Composable
fun RwUnitLoadPanel(modifier: Modifier = Modifier, onClose: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    var specs by remember { mutableStateOf<List<RwUnitSpec>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var hasApk by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableIntStateOf(0) }   // 0=全部 1=单位 2=建筑 3=INI 4=DEX

    // 首次打开读 APK 解析单位目录(阻塞 IO, 放后台线程)
    LaunchedEffect(Unit) {
        loading = true
        RwUnitHub.loading = true
        RwUnitHub.error = ""
        val apk = withContext(Dispatchers.IO) {
            try { GameApkCache.latest(ctx) } catch (_: Throwable) { null }
        }
        hasApk = apk != null
        val list = withContext(Dispatchers.IO) {
            try { RwUnitCatalog.ensureLoaded(ctx) } catch (_: Throwable) { emptyList() }
        }
        specs = list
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
        RwUnitHub.rev++
    }

    val unitsIdx = MapHub.unitsLayerIndex()
    val team = RwUnitHub.teamId
    val busy = RwUnitHub.busy
    val picked = RwUnitHub.pickedName

    val filtered = remember(specs, query, filter) {
        val q = query.trim().lowercase()
        specs.filter { s ->
            val passFilter = when (filter) {
                1 -> !s.isBuilding
                2 -> s.isBuilding
                3 -> s.source.equals("ini", true)
                4 -> s.source.equals("dex", true)
                else -> true
            }
            passFilter && (q.isEmpty() ||
                s.displayName.lowercase().contains(q) ||
                s.name.lowercase().contains(q))
        }
    }

    Column(
        modifier.fillMaxSize()
            .background(Ep.Panel, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            // 面板自身吃掉点击, 避免点空白处误关总览
            .clickable(interactionSource = null, indication = null) { }
            .padding(8.dp)
    ) {
        // 顶部标题行
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n("加载单位面板", "Load units panel", "Panel muat unit", "Панель загрузки юнитов"),
                color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            if (busy) {
                Text(
                    i18n("分配单位地块…", "Allocating unit tile…", "Mengalokasikan ubin unit…", "Выделение плитки юнита…"),
                    color = Ep.Accent, fontSize = 8.5.sp, maxLines = 1
                )
                Spacer(Modifier.width(6.dp))
            }
            if (onClose != null) {
                EpIcon(36, Ep.DangerSoft, modifier = Modifier
                    .epClickable(interactionSource = null, indication = null) { onClose() }
                    .padding(horizontal = 5.dp), size = 12.dp)
            }
        }
        Spacer(Modifier.height(4.dp))

        // 信息条: 作用范围说明 + 缺 Units 层警告
        Column(
            Modifier.fillMaxWidth()
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            Text(
                i18n("作用于 Units 层 · Base64 空图像地块 · 默认属性 unit/team",
                    "Applies to the Units layer · Base64 empty-image tile · default props unit/team",
                    "Berlaku pada lapisan Units · ubin gambar kosong Base64 · properti bawaan unit/team",
                    "Применяется к слою Units · плитка с пустым изображением Base64 · свойства по умолчанию unit/team"),
                color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 10.5.sp
            )
            if (unitsIdx < 0) {
                Spacer(Modifier.height(2.dp))
                Text(
                    i18n("当前地图没有 Units 单位层", "This map has no Units layer",
                        "Peta ini tidak memiliki lapisan Units", "На этой карте нет слоя Units"),
                    color = Ep.DangerSoft, fontSize = 8.5.sp, lineHeight = 10.5.sp
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        // 队伍选择: 10 个队伍色块, 显示队伍 id 0..9
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (i in 0 until RwUnitCatalog.TEAM_COUNT) {
                val sel = team == i
                Box(
                    Modifier.size(26.dp)
                        .background(Color(RwUnitCatalog.teamColor(i)), RoundedCornerShape(3.dp))
                        .border(
                            if (sel) 2.dp else 1.dp,
                            if (sel) Color.White else Ep.Line,
                            RoundedCornerShape(3.dp)
                        )
                        .epClickable(interactionSource = null, indication = null) {
                            RwUnitHub.teamId = i
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        i.toString(),
                        color = rwTeamTextColor(RwUnitCatalog.teamColor(i)),
                        fontSize = 9.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1, softWrap = false
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        // 搜索框
        Box(
            Modifier.fillMaxWidth().height(24.dp)
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (query.isEmpty()) {
                Text(
                    i18n("搜索单位名称 / 代号", "Search unit name / code", "Cari nama / kode unit", "Поиск имени / кода юнита"),
                    color = Ep.Sub, fontSize = 9.sp, maxLines = 1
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
        Spacer(Modifier.height(4.dp))

        // 筛选 chips
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RwUnitChip(i18n("全部", "All", "Semua", "Все"), filter == 0) { filter = 0 }
            RwUnitChip(i18n("单位", "Units", "Unit", "Юниты"), filter == 1) { filter = 1 }
            RwUnitChip(i18n("建筑", "Buildings", "Bangunan", "Постройки"), filter == 2) { filter = 2 }
            RwUnitChip("INI", filter == 3) { filter = 3 }
            RwUnitChip("DEX", filter == 4) { filter = 4 }
        }
        Spacer(Modifier.height(6.dp))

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
                filtered.isEmpty() -> RwUnitCenterText(
                    i18n("没有匹配的单位", "No matching units", "Tidak ada unit yang cocok", "Нет подходящих юнитов")
                )
                else -> {
                    val rows = remember(filtered) { filtered.chunked(3) }
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(rows.size) { ri ->
                            val row = rows[ri]
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                for (spec in row) {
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
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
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

@Composable
private fun RwUnitChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(20.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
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

/** 单位列表单项: 真实实体精灵(等比居中) + 队伍 id 徽标 + 名称/代号/来源标签. */
@Composable
private fun RwUnitCell(
    spec: RwUnitSpec,
    team: Int,
    selected: Boolean,
    enabled: Boolean,
    onPick: () -> Unit,
) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, spec, team, RwUnitHub.rev) {
        value = withContext(Dispatchers.IO) {
            try { RwUnitCatalog.sprite(ctx, spec, team) } catch (_: Throwable) { null }
        }
    }
    val img: ImageBitmap? = remember(bmp) { bmp?.asImageBitmap() }
    val teamArgb = RwUnitCatalog.teamColor(team)
    val title = spec.displayName.ifBlank { spec.name }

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
            .padding(4.dp)
    ) {
        // 地面格参考框: 小预览(40dp), 精灵等比 fit 进格内(最长边 ≤ 格 * 0.9), 形状完整且很小
        Box(
            Modifier.align(Alignment.CenterHorizontally).size(40.dp)
                .background(Ep.Panel, RoundedCornerShape(2.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(2.dp))
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val availW = size.width
                val availH = size.height
                if (availW <= 0f || availH <= 0f) return@Canvas
                val i = img ?: return@Canvas
                val bw = i.width.coerceAtLeast(1)
                val bh = i.height.coerceAtLeast(1)
                val maxSide = minOf(availW, availH) * 0.9f
                if (maxSide < 1f) return@Canvas
                val scale = minOf(maxSide / bw.toFloat(), maxSide / bh.toFloat())
                val dstW = (bw * scale).roundToInt().coerceAtLeast(1)
                val dstH = (bh * scale).roundToInt().coerceAtLeast(1)
                drawImage(
                    i,
                    dstOffset = IntOffset(
                        ((availW - dstW) * 0.5f).roundToInt(),
                        ((availH - dstH) * 0.5f).roundToInt()
                    ),
                    dstSize = IntSize(dstW, dstH),
                    filterQuality = FilterQuality.Low
                )
            }
            // 队伍 id 徽标: 基于小格的小圆(10dp)放格角, 不遮单位形状
            Box(
                Modifier.align(Alignment.TopStart)
                    .size(10.dp)
                    .background(Color(teamArgb), CircleShape)
                    .border(1.dp, Color.Black.copy(alpha = 0.65f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    team.toString(),
                    color = rwTeamTextColor(teamArgb),
                    fontSize = 5.5.sp, lineHeight = 5.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1, softWrap = false
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            title, color = Ep.Text, fontSize = 9.sp, lineHeight = 10.5.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(
            spec.name, color = Ep.Sub, fontSize = 7.sp, lineHeight = 8.5.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            RwUnitTag(if (spec.isBuilding) i18n("建筑", "Bld", "Bgn", "Постр") else i18n("单位", "Unit", "Unit", "Юнит"))
            RwUnitTag(spec.source.uppercase())
        }
    }
}

@Composable
private fun RwUnitTag(label: String) {
    Box(
        Modifier.height(12.dp)
            .background(Ep.Panel, RoundedCornerShape(2.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(2.dp))
            .padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Ep.Sub, fontSize = 6.5.sp, lineHeight = 7.sp, maxLines = 1, softWrap = false)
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
