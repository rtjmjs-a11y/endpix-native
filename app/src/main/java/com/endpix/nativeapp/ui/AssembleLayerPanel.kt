package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 组装块工作区「图层」悬浮面板(仅组装块使用, 右下角图层按钮打开).
 *
 * 模型: 集是集, 图层是图层. 图层固定按地图地块层(排除触发器层)来,
 * 每个创建集在这些地图地块层上分别存独立数据.
 *
 * 结构自上而下(面板整体可滚动, 列表均为普通 Column 循环):
 *  - 头部: 标题「组装块图层」+ 集数 + 关闭 ✕(只有 ✕ 调 onClose)
 *  - 醒目按钮「+ 创建组装块」
 *  - 创建集列表: MapHub.extraTilesets 倒序(新集在上), 点击切换当前集, 长按编辑集
 *  - 集内图层列表(当前集): activeAssembleLayerList 倒序(顶层在上), 点击切换组装块当前层
 *    (单图层集只显示它那一个图层, 多层集显示它包含的全部地块层)
 *
 * 显示模式按钮在右侧工具栏, 本面板只负责创建时选择显示模式, 不重复放置.
 * 扁平 Ep 风格: 纯色块 + 1dp 描边 + 小圆角, 无 Material Card/阴影/渐变.
 */
@Composable
fun AssembleLayerPanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val items = MapHub.extraTilesets
    val enabledId = MapHub.enabledExtraTilesetId
    val activeSet = MapHub.activeAssembleSet()
    val layerList = MapHub.activeAssembleLayerList()
    val assembleActiveLayer = MapHub.assembleActiveLayer

    val cfg = LocalConfiguration.current
    // 顶部 104dp 由调用方留出; 底部为地图底栏(约 150dp)让位; 上限 520dp, 下限 240dp
    val maxPanelH = (cfg.screenHeightDp - 104 - 150).coerceIn(240, 520).dp
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    var creating by remember { mutableStateOf(false) }
    var editingSetId by remember { mutableStateOf<Int?>(null) }

    // 自定义横向划动手势: 水平占优才拦截(容忍轻微上下抖动), 竖直滑动仍交给面板滚动;
    // 解决 detectHorizontalDragGestures 在 scroll 容器里被竖向 slop 抢走、手指略斜就失效的问题.
    fun swipeZone(onSwipe: (Float) -> Unit): Modifier = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            var decided = false
            var horizontal = false
            var acc = 0f
            var fire = false
            while (true) {
                val ev = awaitPointerEvent()
                if (ev.changes.count { it.pressed } >= 2) break
                val ch = ev.changes.firstOrNull { it.id == down.id }
                    ?: ev.changes.firstOrNull() ?: break
                val dx = ch.position.x - down.position.x
                val dy = ch.position.y - down.position.y
                if (!decided) {
                    if (dx * dx + dy * dy > slop * slop) {
                        decided = true
                        horizontal = kotlin.math.abs(dx) >= kotlin.math.abs(dy) * 0.65f
                        if (!horizontal) break
                        acc = dx
                        if (ch.pressed) ch.consume()
                    }
                } else {
                    acc = dx
                    if (ch.pressed) ch.consume()
                }
                if (!ch.pressed) {
                    fire = decided && horizontal
                    break
                }
            }
            if (fire) {
                val threshold = 48.dp.toPx()
                if (kotlin.math.abs(acc) >= threshold) onSwipe(acc)
            }
        }
    }
    // 左滑=列表下一个, 右滑=上一个, 到头循环
    val switchSetBySwipe: (Float) -> Unit = { dx ->
        val ordered = MapHub.extraTilesets.reversed()
        if (ordered.size > 1) {
            val cur = ordered.indexOfFirst { it.id == MapHub.enabledExtraTilesetId }
            if (cur >= 0) {
                val step = if (dx < 0f) 1 else -1
                val next = ((cur + step) % ordered.size + ordered.size) % ordered.size
                MapHub.selectExtraTileset(ordered[next].id)
            }
        }
    }
    // 图层区划动: 多层集切换当前层; 单层集除外(回退为切换创建集)
    val switchLayerOrSetBySwipe: (Float) -> Unit = { dx ->
        val ordered = MapHub.activeAssembleLayerList().reversed()
        if (ordered.size > 1) {
            val cur = ordered.indexOfFirst { it == MapHub.assembleActiveLayer }
            if (cur >= 0) {
                val step = if (dx < 0f) 1 else -1
                val next = ((cur + step) % ordered.size + ordered.size) % ordered.size
                MapHub.selectAssembleLayer(ordered[next])
            }
        } else {
            switchSetBySwipe(dx)
        }
    }

    Column(
        modifier.width(252.dp).heightIn(min = 240.dp, max = maxPanelH)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            // 面板吃点击: 点空白不会落到下面视口(空 clickable 不震, 沿用 MapLayerPanel)
            .clickable(interactionSource = null, indication = null) { }
            .verticalScroll(rememberScrollState())
            .padding(8.dp)
    ) {
        Column(Modifier.fillMaxWidth().then(swipeZone(switchSetBySwipe))) {
        // ---- 头部 ----
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n("组装块图层", "Assembly layers", "Lapisan rakitan", "Слои сборки"),
                color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, softWrap = false
            )
            Spacer(Modifier.weight(1f))
            Text(
                i18n("${items.size} 集", "${items.size} sets", "${items.size} set", "${items.size} наборов"),
                color = Ep.Sub, fontSize = 8.sp, maxLines = 1, softWrap = false
            )
            Spacer(Modifier.width(8.dp))
            EpIcon(36, Ep.DangerSoft, modifier = Modifier
                .epClickable(interactionSource = null, indication = null) { onClose() }
                .padding(horizontal = 5.dp), size = 12.dp)
        }

        // ---- 创建组装块 ----
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.fillMaxWidth().height(30.dp)
                .background(Ep.HighlightSel, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.HighlightSel, RoundedCornerShape(4.dp))
                .epClickable(interactionSource = null, indication = null) { creating = true },
            contentAlignment = Alignment.Center
        ) {
            Text(
                i18n("+ 创建组装块", "+ Create assembly", "+ Buat rakitan", "+ Создать сборку"),
                color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, softWrap = false
            )
        }

        // ---- 创建集列表 ----
        Spacer(Modifier.height(10.dp))
        Text(
            i18n("创建集", "Creation sets", "Set pembuatan", "Наборы для создания"),
            color = Ep.Sub, fontSize = 8.5.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, softWrap = false
        )
        Spacer(Modifier.height(4.dp))
        if (items.isEmpty()) {
            Text(
                i18n(
                    "还没有创建集：点「+ 创建组装块」创建",
                    "No creation sets yet: tap “+ Create assembly” to create one",
                    "Belum ada set pembuatan: ketuk “+ Buat rakitan” untuk membuatnya"
                , "Наборов для создания пока нет: нажмите «+ Создать сборку», чтобы создать его."),
                color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp,
                modifier = Modifier.padding(vertical = 6.dp)
            )
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                // 数据顺序为旧→新; 列表从上到下显示为 新→旧
                for (o in items.reversed()) {
                    val layerCount = MapHub.setLayerIndices(o).size
                    val singleOnly = layerCount <= 1
                    val assignText = if (singleOnly)
                        i18n("单层", "Single-layer", "Satu lapisan", "Однослойный")
                    else i18n("自动分配层", "Auto-assigned layers", "Lapisan otomatis", "Автоматически назначенные слои")
                    val createdText = if (o.createdAt > 0) {
                        " · " + dateFmt.format(Date(o.createdAt))
                    } else ""
                    val subtitle = if (singleOnly) {
                        i18n(
                            "${o.cols}×${o.rows} 格 · $assignText$createdText",
                            "${o.cols}×${o.rows} tiles · $assignText$createdText",
                            "${o.cols}×${o.rows} ubin · $assignText$createdText"
                        , "${o.cols}×${o.rows} плитки · $assignText$createdText")
                    } else {
                        i18n(
                            "${o.cols}×${o.rows} 格 · $assignText · $layerCount 层$createdText",
                            "${o.cols}×${o.rows} tiles · $assignText · $layerCount layers$createdText",
                            "${o.cols}×${o.rows} ubin · $assignText · $layerCount lapisan$createdText"
                        , "${o.cols}×${o.rows} плитки · $assignText · $layerCount слои$createdText")
                    }
                    AssembleSetRow(
                        o = o,
                        selected = o.id == enabledId,
                        subtitle = subtitle,
                        onTap = { MapHub.selectExtraTileset(o.id) },
                        onLongPress = { editingSetId = o.id }
                    )
                }
            }
        }

        }
        // ---- 地图地块层 / 未选创建集提示 ----
        if (activeSet != null) {
            Column(Modifier.fillMaxWidth().then(swipeZone(switchLayerOrSetBySwipe))) {
            Spacer(Modifier.height(10.dp))
            Text(
                if (layerList.size <= 1)
                    i18n("地图地块层 · 单层", "Map tile layer · Single-layer", "Lapisan ubin peta · Satu lapisan", "Слой тайлов карты · Однослойный")
                else i18n("地图地块层", "Map tile layers", "Lapisan ubin peta", "Слои тайлов карты"),
                color = Ep.Sub, fontSize = 8.5.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, softWrap = false
            )
            Spacer(Modifier.height(4.dp))
            if (layerList.isEmpty()) {
                Text(
                    i18n(
                        "当前地图没有地块层（触发器层不参与组装块）",
                        "The current map has no tile layers (trigger layers do not participate in assembly).",
                        "Peta saat ini tidak memiliki lapisan ubin (lapisan pemicu tidak ikut dalam rakitan)."
                    , "На текущей карте нет слоёв тайлов (слои триггеров не участвуют в сборке)."),
                    color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    // 层下标升序为底→顶; 列表从上到下显示为 顶层→底层(与地图图层面板一致)
                    for (idx in layerList.reversed()) {
                        AssembleTileLayerRow(
                            name = MapHub.tileLayerName(idx),
                            subtitle = i18n(
                                "${activeSet.cols}×${activeSet.rows} 格",
                                "${activeSet.cols}×${activeSet.rows} tiles",
                                "${activeSet.cols}×${activeSet.rows} ubin"
                            , "${activeSet.cols}×${activeSet.rows} плитки"),
                            selected = idx == assembleActiveLayer,
                            onTap = { MapHub.selectAssembleLayer(idx) }
                        )
                    }
                }
            }
            }
        }
    }

    // ---- 创建集对话框(创建) ----
    if (creating) {
        val nextId = (items.maxOfOrNull { it.id } ?: 0) + 1
        val defSize = remember { MapHub.activeAssembleLayerSize() }
        var name by remember {
            mutableStateOf(
                i18n("组装块$nextId", "Assembly $nextId", "Rakitan $nextId", "Сборка $nextId")
            )
        }
        var cols by remember { mutableStateOf(defSize.first.toString()) }
        var rows by remember { mutableStateOf(defSize.second.toString()) }
        // 层类型: 单层=2; 多层=0(自动分配层: 映射地图全部地块层; 创建时不使用 1=堆积)
        var viewMode by remember { mutableStateOf(2) }
        AssembleDialogFrame(onDismiss = { creating = false }) {
            AssembleDialogHeader(
                title = i18n("创建组装块", "Create assembly", "Buat rakitan", "Создать сборку"),
                onClose = { creating = false }
            )
            Spacer(Modifier.height(8.dp))
            AssembleTextField(i18n("名称", "Name", "Nama", "Имя"), name) { name = it.take(24) }
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("宽（格）", "Width (tiles)", "Lebar (ubin)", "Ширина (плитки)"),
                        cols
                    ) { cols = it }
                }
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("高（格）", "Height (tiles)", "Tinggi (ubin)", "Высота (плитки)"),
                        rows
                    ) { rows = it }
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(
                i18n("层类型", "Layer type", "Tipe lapisan", "Тип слоя"),
                color = Ep.Sub, fontSize = 8.sp, maxLines = 1, softWrap = false
            )
            Spacer(Modifier.height(3.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssembleModeOption(
                    label = i18n("单层", "Single-layer", "Satu lapisan", "Однослойный"),
                    selected = viewMode == 2,
                    modifier = Modifier.weight(1f)
                ) { viewMode = 2 }
                AssembleModeOption(
                    label = i18n("多层", "Multi-layer", "Multi-lapisan", "Многослойный"),
                    selected = viewMode == 0,
                    modifier = Modifier.weight(1f)
                ) { viewMode = 0 }
            }
            Spacer(Modifier.height(5.dp))
            Text(
                i18n(
                    "单层=只创建当前地图地块层；多层=默认自动分配层：按地图全部地块层自动映射（不含触发器层），地块已分层只需映射属性。",
                    "Single-layer = create with only the active map tile layer; Multi-layer = defaults to auto-assigned layers: automatically mapped to all map tile layers (excluding trigger layers); tiles are already layered, only properties need mapping.",
                    "Satu lapisan = buat hanya dengan lapisan ubin peta aktif; Multi-lapisan = default lapisan otomatis: dipetakan otomatis ke semua lapisan ubin peta (tanpa lapisan pemicu); ubin sudah berlapis, hanya properti yang perlu dipetakan."
                , "Однослойный = создать только с активным слоем тайлов карты; Многослойный = по умолчанию автоматически назначаются слои: автоматически сопоставляются со всеми слоями тайлов карты (исключая триггерные слои); плитки уже многослойные, требуется сопоставление только свойств."),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                AssembleDialogBtn(i18n("取消", "Cancel", "Batal", "Отмена"), primary = false) {
                    creating = false
                }
                Spacer(Modifier.width(5.dp))
                AssembleDialogBtn(i18n("创建", "Create", "Buat", "Создавать"), primary = true) {
                    val c = cols.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: defSize.first
                    val r = rows.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: defSize.second
                    MapHub.createAndSelectExtraTileset(c, r, name, viewMode)
                    creating = false
                }
            }
        }
    }

    // ---- 创建集对话框(编辑) ----
    val editSet = editingSetId?.let { id -> items.firstOrNull { it.id == id } }
    if (editSet != null) {
        var name by remember(editSet.id) { mutableStateOf(editSet.name) }
        var cols by remember(editSet.id) { mutableStateOf(editSet.cols.toString()) }
        var rows by remember(editSet.id) { mutableStateOf(editSet.rows.toString()) }
        var confirmDelete by remember(editSet.id) { mutableStateOf(false) }
        AssembleDialogFrame(onDismiss = { editingSetId = null }) {
            AssembleDialogHeader(
                title = i18n("编辑创建集", "Edit creation set", "Edit set pembuatan", "Изменить набор создания"),
                onClose = { editingSetId = null }
            )
            Spacer(Modifier.height(8.dp))
            AssembleTextField(i18n("名称", "Name", "Nama", "Имя"), name) { name = it.take(24) }
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("宽（格）", "Width (tiles)", "Lebar (ubin)", "Ширина (плитки)"),
                        cols
                    ) { cols = it }
                }
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("高（格）", "Height (tiles)", "Tinggi (ubin)", "Высота (плитки)"),
                        rows
                    ) { rows = it }
                }
            }
            Spacer(Modifier.height(7.dp))
            val editLayerCount = MapHub.setLayerIndices(editSet).size
            val editSingle = editLayerCount <= 1
            AssembleInfoRow(
                i18n("层类型", "Layer type", "Tipe lapisan", "Тип слоя"),
                if (editSingle)
                    i18n("单层", "Single-layer", "Satu lapisan", "Однослойный")
                else i18n("多层", "Multi-layer", "Multi-lapisan", "Многослойный")
            )
            AssembleInfoRow(
                i18n("显示模式", "Display mode", "Mode tampilan", "Режим отображения"),
                if (editSingle)
                    i18n("单层", "Single", "Tunggal", "Одинокий")
                else MapHub.assembleViewModeLong(editSet.viewMode)
            )
            if (!editSingle) {
                AssembleInfoRow(
                    i18n("层分配", "Layer assignment", "Penugasan lapisan", "Назначение слоев"),
                    i18n("自动分配层", "Auto-assigned layers", "Lapisan otomatis", "Автоматически назначенные слои")
                )
            }
            AssembleInfoRow(
                i18n("创建时间", "Created", "Dibuat", "Созданный"),
                if (editSet.createdAt > 0) dateFmt.format(Date(editSet.createdAt)) else "—"
            )
            AssembleInfoRow(
                i18n("图层数", "Layers", "Jumlah lapisan", "Слои"),
                i18n(
                    "$editLayerCount 层",
                    "$editLayerCount layers",
                    "$editLayerCount lapisan"
                , "$editLayerCount слоев")
            )
            Spacer(Modifier.height(5.dp))
            Text(
                i18n(
                    "修改尺寸按左上角保留已有地块，并同步到该集全部地图地块层。",
                    "Resizing keeps existing tiles anchored at the top-left and applies to every map tile layer of this set.",
                    "Ubah ukuran mempertahankan ubin yang ada dari kiri atas dan diterapkan ke semua lapisan ubin peta set ini."
                , "При изменении размера существующие фрагменты остаются закрепленными в верхнем левом углу и применяются к каждому слою фрагментов карты в этом наборе."),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AssembleDialogBtn(
                    i18n("删除", "Delete", "Hapus", "Удалить"),
                    primary = false,
                    danger = true
                ) {
                    confirmDelete = true
                }
                Spacer(Modifier.weight(1f))
                AssembleDialogBtn(i18n("取消", "Cancel", "Batal", "Отмена"), primary = false) {
                    editingSetId = null
                }
                Spacer(Modifier.width(5.dp))
                AssembleDialogBtn(i18n("保存", "Save", "Simpan", "Сохранять"), primary = true) {
                    val c = cols.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: editSet.cols
                    val r = rows.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: editSet.rows
                    MapHub.updateExtraTileset(editSet.id, name, c, r)
                    editingSetId = null
                }
            }
        }
        if (confirmDelete) {
            EpConfirmDialog(
                title = i18n("确认删除创建集", "Delete creation set?", "Hapus set pembuatan?", "Удалить набор для создания?"),
                message = run {
                    val delTitle = MapHub.assembleSetTitle(editSet)
                    i18n(
                        "确定删除创建集「$delTitle」？该创建集的全部图层与地块数据将被删除且不可恢复。",
                        "Delete creation set “$delTitle”? All layers and tile data in this set will be permanently removed.",
                        "Hapus set pembuatan “$delTitle”? Semua lapisan dan data ubin dalam set ini akan dihapus permanen."
                    , "Удалить набор создания «$delTitle»? Все слои и данные тайлов в этом наборе будут безвозвратно удалены.")
                },
                onDismiss = { confirmDelete = false },
                onConfirm = {
                    confirmDelete = false
                    editingSetId = null
                    MapHub.deleteExtraTileset(editSet.id)
                }
            )
        }
    }
}

/** 创建集行: 组装块图标 + 名称/属性 + 当前标记; 当前集整行 HighlightSel 高亮; 点击切换, 长按编辑. */
@Composable
private fun AssembleSetRow(
    o: ExtraTileset,
    selected: Boolean,
    subtitle: String,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val mainTint = if (selected) Color.Black else Ep.Text
    val subTint = if (selected) Color.Black.copy(alpha = 0.65f) else Ep.Sub
    Row(
        Modifier.fillMaxWidth().height(48.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (selected) Color.Black else Ep.Line, RoundedCornerShape(4.dp))
            .pointerInput(o.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onLongPress = { onLongPress() }
                )
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EpIcon(9, mainTint, size = 15.dp)
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    MapHub.assembleSetTitle(o),
                    color = mainTint,
                    fontSize = 10.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (selected) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        i18n("当前", "Active", "Aktif", "Активный"),
                        color = Color.Black, fontSize = 7.5.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, softWrap = false
                    )
                }
            }
            Spacer(Modifier.height(1.dp))
            Text(
                subtitle,
                color = subTint,
                fontSize = 7.sp, lineHeight = 9.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 地图地块层行: 图层图标 + 名称/尺寸 + 当前层标记; 当前层整行 HighlightSel 高亮; 点击切换. */
@Composable
private fun AssembleTileLayerRow(
    name: String,
    subtitle: String,
    selected: Boolean,
    onTap: () -> Unit,
) {
    val mainTint = if (selected) Color.Black else Ep.Text
    val subTint = if (selected) Color.Black.copy(alpha = 0.65f) else Ep.Sub
    Row(
        Modifier.fillMaxWidth().height(42.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (selected) Color.Black else Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onTap() }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EpIcon(9, mainTint, size = 15.dp)
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                color = mainTint,
                fontSize = 10.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                subtitle,
                color = subTint,
                fontSize = 7.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (selected) {
            Spacer(Modifier.width(4.dp))
            Text(
                i18n("当前层", "Active layer", "Lapisan aktif", "Активный слой"),
                color = Color.Black, fontSize = 7.5.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, softWrap = false
            )
        }
    }
}

/** 创建集只读属性行: 左标签 + 右值, 全部 Ep.Sub 小字. */
@Composable
private fun AssembleInfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().height(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, color = Ep.Sub, fontSize = 8.sp, maxLines = 1, softWrap = false,
            modifier = Modifier.width(52.dp)
        )
        Text(
            value, color = Ep.Sub, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** 创建对话框显示模式选项: 选中 HighlightSel 底/黑字/黑边; 未选中 Panel2 底 + Line 边 + Ep.Text. */
@Composable
private fun AssembleModeOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier.height(28.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (selected) Color.Black else Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Color.Black else Ep.Text,
            fontSize = 9.5.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1, softWrap = false
        )
    }
}

/** 对话框统一外框: 全屏 0.55 黑色遮罩 + 居中 300dp 扁平面板. */
@Composable
private fun AssembleDialogFrame(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(300.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .padding(12.dp),
                content = content
            )
        }
    }
}

/** 对话框标题行: 标题 + 右上 ✕. */
@Composable
private fun AssembleDialogHeader(title: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title, color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(6.dp))
        EpIcon(36, Ep.DangerSoft, modifier = Modifier
            .epClickable(interactionSource = null, indication = null) { onClose() }
            .padding(horizontal = 6.dp), size = 15.5.dp)
    }
}

/** 名称输入行: 左标签 + 右扁平输入框. */
@Composable
private fun AssembleTextField(label: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(52.dp))
        Box(
            Modifier.weight(1f).height(24.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = Ep.Text, fontSize = 9.5.sp),
                cursorBrush = SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 宽/高数字输入: 仅数字且不超过 EXTRA_MAX_DIM(2048). */
@Composable
private fun AssembleNumField(label: String, value: String, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = Ep.Sub, fontSize = 8.sp, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier.fillMaxWidth().height(24.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = { raw -> onChange(assembleFilterDim(raw)) },
                singleLine = true,
                textStyle = TextStyle(color = Ep.Text, fontSize = 10.sp),
                cursorBrush = SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 尺寸输入过滤: 只保留数字并夹在 1..EXTRA_MAX_DIM; 空串保持为空(提交时回退默认值). */
private fun assembleFilterDim(raw: String): String {
    val digits = raw.filter { it.isDigit() }
    if (digits.isEmpty()) return ""
    val v = digits.toIntOrNull() ?: MapHub.EXTRA_MAX_DIM
    return v.coerceIn(1, MapHub.EXTRA_MAX_DIM).toString()
}

/** 对话框按钮: 主按钮 HighlightSel 黑字; 危险按钮 Danger 底/边 + DangerSoft 字; 普通 Panel2. */
@Composable
private fun AssembleDialogBtn(
    label: String,
    primary: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        Modifier.height(26.dp)
            .background(
                when {
                    danger -> Ep.Danger.copy(alpha = 0.16f)
                    primary -> Ep.HighlightSel
                    else -> Ep.Panel2
                },
                RoundedCornerShape(4.dp)
            )
            .border(1.dp, when {
                danger -> Ep.Danger
                primary -> Ep.HighlightSel
                else -> Ep.Line
            }, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                danger -> Ep.DangerSoft
                primary -> Color.Black
                else -> Ep.Text
            },
            fontSize = 9.5.sp,
            fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1, softWrap = false
        )
    }
}
