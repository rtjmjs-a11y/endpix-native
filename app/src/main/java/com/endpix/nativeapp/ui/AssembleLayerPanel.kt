package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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

/**
 * 组装块工作区「图层」悬浮面板(仅组装块使用, 右下角图层按钮打开).
 *
 * 结构自上而下:
 *  - 头部: 标题「组装块图层」+ 层数 + 关闭 ✕(只有 ✕ 调 onClose)
 *  - 醒目按钮「+ 创建组装块」
 *  - 图层显示模式: 单个按钮循环切换 全部 → 堆积 → 单层 + 当前模式说明
 *  - 组装块图层列表: 顶层→底层显示(MapHub.extraTilesets 倒序), 点击切换当前层,
 *    长按编辑(名称/宽/高/删除); 列表可垂直滚动
 *
 * 扁平 Ep 风格: 纯色块 + 1dp 描边 + 小圆角, 无 Material Card/阴影/渐变.
 */
@Composable
fun AssembleLayerPanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val items = MapHub.extraTilesets
    val enabledId = MapHub.enabledExtraTilesetId
    val mode = MapHub.assembleViewMode

    val cfg = LocalConfiguration.current
    // 顶部 104dp 由调用方留出; 底部为地图底栏(约 150dp)让位; 上限 520dp, 下限 240dp
    val maxPanelH = (cfg.screenHeightDp - 104 - 150).coerceIn(240, 520).dp
    val showDraftNotice = enabledId <= 0 && items.isNotEmpty()
    // 固定区(头部/创建按钮/显示模式)约 144dp + 草稿提示 16dp; 行高 42dp + 3dp 间距
    val fixedH = 144.dp + if (showDraftNotice) 16.dp else 0.dp
    val listH = if (items.isEmpty()) 44.dp else (items.size * 45 - 3).dp
    val targetH = (fixedH + listH).coerceIn(240.dp, maxPanelH)

    var creating by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier.width(252.dp).heightIn(max = maxPanelH).height(targetH)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            // 面板吃点击: 点空白不会落到下面视口(空 clickable 不震, 沿用 MapLayerPanel)
            .clickable(interactionSource = null, indication = null) { }
            .padding(8.dp)
    ) {
        // ---- 头部 ----
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n("组装块图层", "Assembly layers", "Lapisan rakitan"),
                color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, softWrap = false
            )
            Spacer(Modifier.weight(1f))
            Text(
                i18n("${items.size} 层", "${items.size} layers", "${items.size} lapisan"),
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
                i18n("+ 创建组装块", "+ Create assembly", "+ Buat rakitan"),
                color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, softWrap = false
            )
        }

        // ---- 图层显示模式 ----
        Spacer(Modifier.height(8.dp))
        Text(
            i18n("图层显示模式", "Layer display mode", "Mode tampilan lapisan"),
            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1
        )
        Spacer(Modifier.height(3.dp))
        // 单个按钮: 点击循环 全部(0) -> 堆积(1) -> 单层(2)
        Box(
            Modifier.fillMaxWidth().height(30.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .epClickable(interactionSource = null, indication = null) {
                    MapHub.changeAssembleViewMode((mode + 1) % 3)
                },
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (mode) {
                        1 -> i18n("堆积", "Stack", "Tumpuk")
                        2 -> i18n("单层", "Single", "Tunggal")
                        else -> i18n("全部", "All", "Semua")
                    },
                    color = Ep.Text, fontSize = 10.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, softWrap = false
                )
                Spacer(Modifier.width(5.dp))
                EpIcon(103, Ep.Sub, size = 12.dp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            when (mode) {
                1 -> i18n(
                    "当前层及以下可见",
                    "Current layer and below visible",
                    "Lapisan saat ini dan di bawahnya terlihat"
                )
                2 -> i18n(
                    "只显示当前层",
                    "Only show the current layer",
                    "Hanya tampilkan lapisan saat ini"
                )
                else -> i18n(
                    "显示全部图层",
                    "Show all layers",
                    "Tampilkan semua lapisan"
                )
            },
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
        )

        // ---- 图层列表 ----
        Spacer(Modifier.height(6.dp))
        if (showDraftNotice) {
            Text(
                i18n(
                    "当前：草稿（未选层）",
                    "Current: draft (no layer selected)",
                    "Saat ini: draf (tanpa lapisan terpilih)"
                ),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
        }
        if (items.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
                Text(
                    i18n(
                        "还没有组装块图层：点「+ 创建组装块」创建",
                        "No assembly layers yet: tap “+ Create assembly” to create one",
                        "Belum ada lapisan rakitan: ketuk “+ Buat rakitan” untuk membuatnya"
                    ),
                    color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp
                )
            }
        } else {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                // 数据顺序为 底层→顶层(索引 0 最底层); 列表从上到下显示为 顶层→底层
                for (o in items.reversed()) {
                    AssembleLayerRow(
                        o = o,
                        selected = o.id == enabledId,
                        onTap = { MapHub.selectExtraTileset(o.id) },
                        onLongPress = { editingId = o.id }
                    )
                }
            }
        }
    }

    // ---- 创建对话框 ----
    if (creating) {
        val nextId = (items.maxOfOrNull { it.id } ?: 0) + 1
        val defSize = remember { MapHub.activeAssembleLayerSize() }
        var name by remember {
            mutableStateOf(
                i18n("组装块$nextId", "Assembly $nextId", "Rakitan $nextId")
            )
        }
        var cols by remember { mutableStateOf(defSize.first.toString()) }
        var rows by remember { mutableStateOf(defSize.second.toString()) }
        AssembleDialogFrame(onDismiss = { creating = false }) {
            AssembleDialogHeader(
                title = i18n("创建组装块", "Create assembly", "Buat rakitan"),
                onClose = { creating = false }
            )
            Spacer(Modifier.height(8.dp))
            AssembleTextField(i18n("名称", "Name", "Nama"), name) { name = it.take(24) }
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("宽（格）", "Width (tiles)", "Lebar (ubin)"),
                        cols
                    ) { cols = it }
                }
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("高（格）", "Height (tiles)", "Tinggi (ubin)"),
                        rows
                    ) { rows = it }
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(
                i18n(
                    "每个组装块层可独立尺寸（1–2048 格）、独立数据存档，创建后自动设为当前层。",
                    "Each assembly layer can have its own size (1–2048 tiles) and its own saved data; after creation it becomes the current layer.",
                    "Setiap lapisan rakitan dapat memiliki ukuran sendiri (1–2048 ubin) dan data tersimpan sendiri; setelah dibuat otomatis menjadi lapisan saat ini."
                ),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                AssembleDialogBtn(i18n("取消", "Cancel", "Batal"), primary = false) {
                    creating = false
                }
                Spacer(Modifier.width(5.dp))
                AssembleDialogBtn(i18n("创建", "Create", "Buat"), primary = true) {
                    val c = cols.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: defSize.first
                    val r = rows.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: defSize.second
                    MapHub.createAndSelectExtraTileset(c, r, name)
                    creating = false
                }
            }
        }
    }

    // ---- 编辑对话框 ----
    val editObj = editingId?.let { id -> items.firstOrNull { it.id == id } }
    if (editObj != null) {
        var name by remember(editObj.id) { mutableStateOf(editObj.name) }
        var cols by remember(editObj.id) { mutableStateOf(editObj.cols.toString()) }
        var rows by remember(editObj.id) { mutableStateOf(editObj.rows.toString()) }
        var confirmDelete by remember(editObj.id) { mutableStateOf(false) }
        AssembleDialogFrame(onDismiss = { editingId = null }) {
            AssembleDialogHeader(
                title = i18n("编辑组装块", "Edit assembly", "Edit rakitan"),
                onClose = { editingId = null }
            )
            Spacer(Modifier.height(8.dp))
            AssembleTextField(i18n("名称", "Name", "Nama"), name) { name = it.take(24) }
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("宽（格）", "Width (tiles)", "Lebar (ubin)"),
                        cols
                    ) { cols = it }
                }
                Box(Modifier.weight(1f)) {
                    AssembleNumField(
                        i18n("高（格）", "Height (tiles)", "Tinggi (ubin)"),
                        rows
                    ) { rows = it }
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(
                i18n(
                    "修改尺寸按左上角保留已有地块；每个组装块层独立存档。",
                    "Resizing keeps existing tiles anchored at the top-left; each assembly layer stores its own data.",
                    "Ubah ukuran mempertahankan ubin yang ada dari kiri atas; tiap lapisan rakitan punya data sendiri."
                ),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AssembleDialogBtn(
                    i18n("删除", "Delete", "Hapus"),
                    primary = false,
                    danger = true
                ) {
                    confirmDelete = true
                }
                Spacer(Modifier.weight(1f))
                AssembleDialogBtn(i18n("取消", "Cancel", "Batal"), primary = false) {
                    editingId = null
                }
                Spacer(Modifier.width(5.dp))
                AssembleDialogBtn(i18n("保存", "Save", "Simpan"), primary = true) {
                    val c = cols.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: editObj.cols
                    val r = rows.toIntOrNull()?.coerceIn(1, MapHub.EXTRA_MAX_DIM) ?: editObj.rows
                    MapHub.updateExtraTileset(editObj.id, name, c, r)
                    editingId = null
                }
            }
        }
        if (confirmDelete) {
            EpConfirmDialog(
                title = i18n("确认删除组装块图层", "Delete assembly layer?", "Hapus lapisan rakitan?"),
                message = i18n(
                    "确定删除组装块图层「${editObj.name}」？该层的全部地块数据将被删除且不可恢复。",
                    "Delete assembly layer “${editObj.name}”? All tile data on this layer will be permanently removed.",
                    "Hapus lapisan rakitan “${editObj.name}”? Semua data ubin di lapisan ini akan dihapus permanen."
                ),
                onDismiss = { confirmDelete = false },
                onConfirm = {
                    confirmDelete = false
                    MapHub.deleteExtraTileset(editObj.id)
                    editingId = null
                }
            )
        }
    }
}

/** 组装块图层行: 图层图标 + 名称 + 尺寸; 当前层整行 HighlightSel 高亮; 点击切换, 长按编辑. */
@Composable
private fun AssembleLayerRow(
    o: ExtraTileset,
    selected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val mainTint = if (selected) Color.Black else Ep.Text
    val subTint = if (selected) Color.Black.copy(alpha = 0.65f) else Ep.Sub
    Row(
        Modifier.fillMaxWidth().height(42.dp)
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
            Text(
                o.name.ifBlank { i18n("未命名", "Unnamed", "Tanpa nama") },
                color = mainTint,
                fontSize = 10.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                i18n(
                    "${o.cols}×${o.rows} 格",
                    "${o.cols}×${o.rows} tiles",
                    "${o.cols}×${o.rows} ubin"
                ),
                color = subTint,
                fontSize = 7.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (selected) {
            Spacer(Modifier.width(4.dp))
            Text(
                i18n("当前", "Active", "Aktif"),
                color = Color.Black, fontSize = 7.5.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, softWrap = false
            )
        }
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
