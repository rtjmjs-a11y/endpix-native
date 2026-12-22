package com.endpix.nativeapp.ui

import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.launch
import java.io.File

// 「画布」合并对话框: 新建画布 / 创建地图 / 调整画布大小 / 模板库 / 缓存列表 放在同一窗口,
// 左上角用展开菜单切换; 外部各入口(设置菜单、标签栏 +、调整设置)仍打开各自对应的模式。
enum class StudioMode(val label: String) {
    NEW(i18n("新建画布")), RESIZE(i18n("调整画布大小")), TEMPLATES(i18n("模板库")), CACHE(i18n("缓存列表")), MAP(i18n("创建地图"));
    companion object {
        // 数值顺序与 StudioHub.mode 的既有约定保持一致(0 新建 / 1 调整 / 2 模板 / 3 缓存),
        // MAP 只能从对话框内的模式菜单进入, 不占用外部数字入口。
        fun of(index: Int) = entries.getOrElse(index) { NEW }
    }
}

data class TemplateEntry(
    val id: String,          // 内置 "a1".."a4"; 自定义 "u:<文件名>"
    val name: String,
    val w: Int,
    val h: Int,
    val builtin: Boolean,
    val preview: ImageBitmap?,
)

@Composable
fun CanvasStudioDialog(
    initialMode: StudioMode,
    defaultW: Int,
    defaultH: Int,
    currentW: Int,
    currentH: Int,
    resizeThumb: IntArray?,
    templateRev: Int,
    onDismiss: () -> Unit,
    onCreateCanvas: (Int, Int) -> Unit,
    onCreateMap: (Int, Int, Int, Int, Int) -> Unit,
    onResizeCanvas: (Int, Int, Int, Int) -> Unit,
    onPickTemplate: (String) -> Unit,
    onImportTemplate: () -> Unit,
    onExportTemplate: (String) -> Unit,
    onDeleteTemplate: (String, Boolean) -> Unit,
) {
    var mode by remember { mutableStateOf(initialMode) }
    var menuOpen by remember { mutableStateOf(false) }
    val dens = LocalDensity.current
    val subtitle = when (mode) {
        StudioMode.NEW -> i18n("像素尺寸 1 – 16834")
        StudioMode.RESIZE -> i18n(
            "当前 ${currentW} × ${currentH} · 调整不可撤销",
            "Current ${currentW} × ${currentH} · Cannot be undone",
            "Saat ini ${currentW} × ${currentH} · Tidak dapat dibatalkan"
        , "Текущее ${currentW} × ${currentH} · Невозможно отменить")
        StudioMode.TEMPLATES -> i18n("点击模板创建画布 · 支持导入 / 导出 / 删除")
        StudioMode.CACHE -> i18n("点击打开缓存项目 · 含画布状态与步骤 · 可删除")
        StudioMode.MAP -> i18n("地块地图 · 空格不占内存 · 最多 8 层")
    }
    Dialog(onDismissRequest = { }) {
        Column(
            Modifier.width(300.dp).epMenuBackground(RoundedCornerShape(6.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(6.dp)).padding(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    Row(
                        Modifier.height(30.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) { menuOpen = !menuOpen }
                            .padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(mode.label, color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(5.dp))
                        EpIcon(92, Ep.Sub, size = 12.dp)
                    }
                    if (menuOpen) {
                        Popup(
                            alignment = Alignment.TopStart,
                            offset = IntOffset(0, with(dens) { 36.dp.roundToPx() }),
                            onDismissRequest = { menuOpen = false },
                            properties = PopupProperties(focusable = true)
                        ) {
                            Column(
                                Modifier.width(132.dp).background(Ep.Panel, RoundedCornerShape(5.dp))
                                    .border(1.dp, Ep.Line, RoundedCornerShape(5.dp)).padding(4.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                StudioMode.entries.forEach { m ->
                                    val on = m == mode
                                    Box(
                                        Modifier.fillMaxWidth().height(30.dp)
                                            .background(if (on) Ep.HighlightSel else Color.Transparent,
                                                RoundedCornerShape(3.dp))
                                            .epClickable(interactionSource = null, indication = null) {
                                                mode = m; menuOpen = false
                                            }
                                            .padding(horizontal = 8.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Text(m.label, color = if (on) Color.Black else Ep.Text, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.width(9.dp))
                Text(subtitle, color = Ep.Sub, fontSize = 8.sp, maxLines = 2,
                    modifier = Modifier.weight(1f))
                DlgCloseLocal(onDismiss)
            }
            Spacer(Modifier.height(10.dp))
            when (mode) {
                StudioMode.NEW -> NewCanvasPanel(
                    defaultW = defaultW, defaultH = defaultH,
                    onDismiss = onDismiss, onCreate = onCreateCanvas
                )
                StudioMode.RESIZE -> ResizeCanvasPanel(
                    currentW = currentW, currentH = currentH,
                    onDismiss = onDismiss, onApply = onResizeCanvas,
                    thumb = resizeThumb
                )
                StudioMode.TEMPLATES -> TemplateGalleryPanel(
                    rev = templateRev,
                    onPick = onPickTemplate,
                    onImport = onImportTemplate,
                    onExport = onExportTemplate,
                    onDelete = onDeleteTemplate
                )
                StudioMode.CACHE -> CacheGalleryPanel()
                StudioMode.MAP -> MapCreatePanel(
                    onDismiss = onDismiss, onCreate = onCreateMap
                )
            }
        }
    }
}

@Composable
private fun DlgCloseLocal(onClose: () -> Unit) {
    Box(Modifier.size(24.dp).background(Ep.Panel2, RoundedCornerShape(4.dp))
        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
        .epClickable(interactionSource = null, indication = null) { onClose() },
        contentAlignment = Alignment.Center) {
        EpIcon(36, Ep.DangerSoft, size = 13.5.dp)
    }
}

// ---------------- 创建地图 ----------------
// 与 NewCanvasPanel 同款紧凑扁平面板: 数字行 + 说明 + 取消/创建, 不加滚动。
@Composable
private fun MapCreatePanel(
    onDismiss: () -> Unit,
    onCreate: (Int, Int, Int, Int, Int) -> Unit,
) {
    var w by remember { mutableStateOf("64") }
    var h by remember { mutableStateOf("64") }
    var tw by remember { mutableStateOf("16") }
    var layers by remember { mutableStateOf("2") }
    Column(Modifier.fillMaxWidth()) {
        MapNumRow(i18n("宽（格）"), w) { w = it }
        MapNumRow(i18n("高（格）"), h) { h = it }
        MapNumRow(i18n("地块（px）"), tw) { tw = it }
        MapNumRow(i18n("图层数"), layers) { layers = it }
        Spacer(Modifier.height(6.dp))
        Text(i18n("上限 8192×8192 格；空格不占内存，地图可以开很大。"),
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            DlgBtn(i18n("取消"), width = 62.dp) { onDismiss() }
            Spacer(Modifier.width(8.dp))
            DlgBtn(i18n("创建"), accent = true, width = 62.dp) {
                val ww = (w.toIntOrNull() ?: 64).coerceIn(1, 8192)
                val hh = (h.toIntOrNull() ?: 64).coerceIn(1, 8192)
                val tt = (tw.toIntOrNull() ?: 16).coerceIn(4, 256)
                val ll = (layers.toIntOrNull() ?: 2).coerceIn(1, 8)
                // 关闭对话框由调用方负责(StudioHub.mode = -1), 这里只发出创建请求
                onCreate(ww, hh, tt, tt, ll)
            }
        }
    }
}

// 下划线数字输入行(与 NewCanvasPanel 的 DialogField 样式一致, 标签在左)
@Composable
private fun MapNumRow(label: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(64.dp))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth().height(26.dp), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = value,
                    onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(5)) },
                    singleLine = true,
                    textStyle = TextStyle(color = Ep.Text, fontSize = 13.sp),
                    cursorBrush = SolidColor(Ep.Accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))
        }
    }
}

// ---------------- 模板库 ----------------
@Composable
fun TemplateGalleryPanel(
    rev: Int,
    onPick: (String) -> Unit,
    onImport: () -> Unit,
    onExport: (String) -> Unit,
    onDelete: (String, Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("endpix", android.content.Context.MODE_PRIVATE) }
    var hidden by remember(rev) {
        mutableStateOf(prefs.getStringSet("hiddenTemplates", emptySet()) ?: emptySet())
    }
    val items = remember(rev, hidden) { loadTemplates(ctx, hidden) }
    var pendingDelete by remember { mutableStateOf<TemplateEntry?>(null) }
    var pendingExport by remember { mutableStateOf<TemplateEntry?>(null) }
    var tab by remember { mutableIntStateOf(0) }   // 0=画布模板 1=地图模板

    Column(Modifier.fillMaxWidth()) {
        // 模板库分类: 画布 / 地图
        Row(Modifier.fillMaxWidth().height(28.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TemplateTab(i18n("画布"), tab == 0) { tab = 0 }
            TemplateTab(i18n("地图"), tab == 1) { tab = 1 }
        }
        Spacer(Modifier.height(6.dp))
        if (tab == 1) {
            RwMapTemplateContent()
        } else {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 356.dp).verticalScroll(rememberScrollState())
        ) {
            items.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { t ->
                        TemplateCard(
                            t = t, modifier = Modifier.weight(1f),
                            onPick = { onPick(t.id) },
                            onExport = { pendingExport = t },
                            onDelete = { pendingDelete = t }
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
            }
            if (items.isEmpty()) {
                Text(i18n("还没有模板"), color = Ep.Sub, fontSize = 9.sp,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    textAlign = TextAlign.Center)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.height(30.dp)
                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) { onImport() }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) { Text(i18n("导入模板"), color = Ep.Text, fontSize = 10.sp) }
            if (hidden.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.height(30.dp)
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                        .epClickable(interactionSource = null, indication = null) {
                            prefs.edit().remove("hiddenTemplates").apply()
                            hidden = emptySet()
                        }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) { Text(i18n("恢复内置"), color = Ep.Sub, fontSize = 9.sp) }
            }
            Spacer(Modifier.weight(1f))
            Text(i18n("${items.size} 个", "${items.size} templates", "${items.size} templat", "${items.size} шаблоны"), color = Ep.Sub, fontSize = 8.5.sp)
        }
        }
    }

    pendingDelete?.let { t ->
        Dialog(onDismissRequest = { }) {
            Column(
                Modifier.width(240.dp).epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp)).padding(14.dp)
            ) {
                Text(i18n("删除模板"), color = Ep.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (t.builtin) i18n(
                        "「${t.name}」是内置模板，删除后可用「恢复内置」找回。",
                        "“${t.name}” is a built-in template. Use “Restore built-in” to recover it.",
                        "“${t.name}” adalah templat bawaan. Gunakan “Pulihkan bawaan” untuk memulihkannya."
                    , "«${t.name}» — встроенный шаблон. Используйте «Восстановить встроенное», чтобы восстановить его.")
                    else i18n(
                        "确定删除「${t.name}」？文件会从模板库移除。",
                        "Delete “${t.name}”? The file will be removed from the template library.",
                        "Hapus “${t.name}”? File akan dihapus dari pustaka templat."
                    , "Удалить «${t.name}»? Файл будет удален из библиотеки шаблонов."),
                    color = Ep.Sub, fontSize = 9.sp, lineHeight = 13.sp
                )
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    DlgBtn(i18n("取消"), width = 62.dp) { pendingDelete = null }
                    Spacer(Modifier.width(8.dp))
                    DlgBtn(i18n("删除"), danger = true, width = 62.dp) {
                        pendingDelete = null
                        if (t.builtin) hidden = hidden + t.id
                        onDelete(t.id, t.builtin)
                    }
                }
            }
        }
    }

    pendingExport?.let { t ->
        ExportModeDialog(
            title = i18n("导出「${t.name}」", "Export “${t.name}”", "Ekspor “${t.name}”", "Экспортировать «${t.name}»"),
            exportText = i18n("导出模板文件"),
            onExport = {
                pendingExport = null
                onExport(t.id)
            },
            onShare = {
                pendingExport = null
                StudioShareHub.shareTemplate?.invoke(t.id)
            },
            onDismiss = { pendingExport = null }
        )
    }
}

@Composable
private fun TemplateCard(
    t: TemplateEntry,
    modifier: Modifier = Modifier,
    onPick: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier
            .background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onPick() }
            .padding(6.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().height(84.dp)
                .background(Color(0xFF0B0E13), RoundedCornerShape(3.dp))
        ) {
            if (t.preview != null) {
                Image(t.preview, contentDescription = null,
                    modifier = Modifier.fillMaxSize().padding(3.dp),
                    contentScale = ContentScale.Fit)
            } else {
                Text(i18n("载入失败"), color = Ep.Sub, fontSize = 9.sp,
                    modifier = Modifier.align(Alignment.Center))
            }
            Row(
                Modifier.align(Alignment.TopEnd).padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                TinyAction("↑") { onExport() }
                TinyAction("✕") { onDelete() }
            }
            if (t.builtin) {
                Box(
                    Modifier.align(Alignment.BottomStart).padding(3.dp)
                        .background(Color(0xAA000000), RoundedCornerShape(2.dp))
                        .padding(horizontal = 3.dp, vertical = 1.dp)
                ) { Text(i18n("内置"), color = Ep.Sub, fontSize = 7.sp) }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(t.name, color = Ep.Text, fontSize = 9.5.sp, maxLines = 1)
        Text("${t.w}×${t.h}", color = Ep.Sub, fontSize = 8.sp)
    }
}

@Composable
private fun TinyAction(text: String, onClick: () -> Unit) {
    Box(
        Modifier.size(17.dp)
            .background(Color(0xCC10141A), RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line.copy(alpha = 0.7f), RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(text, color = Ep.Sub, fontSize = 8.sp) }
}

@Composable
private fun TemplateTab(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(28.dp)
            .background(if (active) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (active) Ep.HighlightSel else Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (active) Color.Black else Ep.Text, fontSize = 10.sp, maxLines = 1) }
}

/** 模板库「地图」分类: 只读 Rusted Warfare 安装包里的 TMX 地图, 不采用其它地图格式. */
object RwTemplateBridge {
    var onPickApk: (() -> Unit)? = null
    // 上次选过的安装包缓存(cacheDir/rw_game.apk): 打开地图分类时自动读取, 无需再选
    var ensureCachedApk: (() -> Unit)? = null
    // 我的地图模板(m_*.tmx): 打开 / 导出文件 / 删除
    var onOpenTemplate: ((String) -> Unit)? = null
    var onExportTemplate: ((String) -> Unit)? = null
    var onDeleteTemplate: ((String) -> Unit)? = null
    // 空地图模板: 用安装包里的全部地块集生成一张 RW 空地图并自动存为模板
    var onCreateBlankMap: (() -> Unit)? = null
}

@Composable
private fun RwMapTemplateContent() {
    val ctx = LocalContext.current
    val rev = RwImport.rev
    val hasApk = RwImport.apk != null
    val myTemplates = remember(rev) { MapTemplateFiles.list(ctx) }
    val maps = remember(rev) { RwImport.choices }
    LaunchedEffect(rev, hasApk) {
        if (!hasApk) RwTemplateBridge.ensureCachedApk?.invoke()
    }
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 356.dp).verticalScroll(rememberScrollState())
        ) {
            if (myTemplates.isNotEmpty()) {
                Text(i18n("我的地图模板", "My map templates", "Templat peta saya", "Мои шаблоны карт"),
                    color = Ep.Sub, fontSize = 8.5.sp,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp))
                myTemplates.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { t ->
                            MyMapTemplateCard(
                                t = t, modifier = Modifier.weight(1f),
                                onPick = { RwTemplateBridge.onOpenTemplate?.invoke(t.id) },
                                onExport = { RwTemplateBridge.onExportTemplate?.invoke(t.id) },
                                onDelete = { RwTemplateBridge.onDeleteTemplate?.invoke(t.id) }
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (maps.isNotEmpty()) {
                Text(i18n("安装包地图（Rusted Warfare）", "APK maps (Rusted Warfare)", "Peta APK (Rusted Warfare)", "APK карты (Rusted Warfare)"),
                    color = Ep.Sub, fontSize = 8.5.sp,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp))
            }
            maps.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { m ->
                        RwMapCard(m, Modifier.weight(1f)) {
                            StudioHub.mode = -1
                            RwImport.onPickMap?.invoke(m)
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
            }
            if (myTemplates.isEmpty() && maps.isEmpty()) {
                Text(
                    if (hasApk) i18n("安装包里没有找到地图（assets/maps/*.tmx）",
                        "No maps found in the APK (assets/maps/*.tmx)",
                        "Tidak ada peta di APK (assets/maps/*.tmx)", "В APK (assets/maps/*.tmx) не найдены карты.")
                    else i18n(
                        "地图模板只使用 Rusted Warfare 的地图格式（TMX/TSX/PNG）。选择游戏安装包后直接读取里面的地图；地图编辑器 ⚙→存为模板 也会出现在这里。",
                        "Map templates use the Rusted Warfare map format only (TMX/TSX/PNG). Pick the game APK to read its maps; maps saved via ⚙→Save as template appear here.",
                        "Templat peta hanya memakai format Rusted Warfare (TMX/TSX/PNG). Pilih APK game untuk membaca petanya; peta dari ⚙→Simpan sebagai templat muncul di sini.", "Шаблоны карт используют только формат карт Rusted Warfare (TMX/TSX/PNG). Выберите APK-файл игры, чтобы прочитать карты; Здесь отображаются карты, сохраненные с помощью ⚙→Сохранить как шаблон."),
                    color = Ep.Sub, fontSize = 9.sp, lineHeight = 13.sp,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.height(30.dp)
                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) {
                        RwTemplateBridge.onPickApk?.invoke()
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (hasApk) i18n("更换安装包", "Change APK", "Ganti APK", "Изменить АПК")
                    else i18n("选择 RW 安装包", "Pick RW APK", "Pilih APK RW", "Выберите RW APK"),
                    color = Ep.Text, fontSize = 10.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.height(30.dp)
                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) {
                        StudioHub.mode = -1
                        RwTemplateBridge.onCreateBlankMap?.invoke()
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(i18n("空地图模板", "Blank map template", "Templat peta kosong", "Пустой шаблон карты"),
                    color = Ep.Text, fontSize = 10.sp)
            }
            Spacer(Modifier.weight(1f))
            Text(i18n("${myTemplates.size + maps.size} 个", "${myTemplates.size + maps.size} items", "${myTemplates.size + maps.size} item", "${myTemplates.size + maps.size} шт."), color = Ep.Sub, fontSize = 8.5.sp)
        }
    }
}

@Composable
private fun MyMapTemplateCard(
    t: MyMapTemplateEntry,
    modifier: Modifier = Modifier,
    onPick: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier
            .background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onPick() }
            .padding(6.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().height(84.dp)
                .background(Color(0xFF0B0E13), RoundedCornerShape(3.dp))
        ) {
            EpIcon(9, Ep.Sub, size = 24.dp, modifier = Modifier.align(Alignment.Center))
            Row(
                Modifier.align(Alignment.TopEnd).padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                TinyAction("↑") { onExport() }
                TinyAction("✕") { onDelete() }
            }
            Box(
                Modifier.align(Alignment.BottomStart).padding(3.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(2.dp))
                    .padding(horizontal = 3.dp, vertical = 1.dp)
            ) { Text(i18n("模板"), color = Ep.Sub, fontSize = 7.sp) }
        }
        Spacer(Modifier.height(4.dp))
        Text(t.name, color = Ep.Text, fontSize = 9.5.sp, maxLines = 1)
        Text("${t.w}×${t.h} · ${t.tileW}px", color = Ep.Sub, fontSize = 8.sp)
    }
}

@Composable
private fun RwMapCard(m: RwMapEntry, modifier: Modifier = Modifier, onPick: () -> Unit) {
    Column(
        modifier
            .background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onPick() }
            .padding(6.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().height(84.dp)
                .background(Color(0xFF0B0E13), RoundedCornerShape(3.dp))
        ) {
            val img = remember(m.thumb) { m.thumb?.asImageBitmap() }
            if (img != null) {
                Image(img, contentDescription = null,
                    modifier = Modifier.fillMaxSize().padding(3.dp),
                    contentScale = ContentScale.Fit)
            } else {
                EpIcon(9, Ep.Sub, size = 24.dp, modifier = Modifier.align(Alignment.Center))
            }
            Box(
                Modifier.align(Alignment.BottomStart).padding(3.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(2.dp))
                    .padding(horizontal = 3.dp, vertical = 1.dp)
            ) { Text("RW", color = Ep.Sub, fontSize = 7.sp) }
        }
        Spacer(Modifier.height(4.dp))
        Text(m.name, color = Ep.Text, fontSize = 9.5.sp, maxLines = 1)
        Text("${m.w}×${m.h} · ${m.tile}px", color = Ep.Sub, fontSize = 8.sp)
        if (m.category.isNotBlank()) {
            Text(m.category, color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1)
        }
    }
}

private fun loadTemplates(ctx: android.content.Context, hidden: Set<String>): List<TemplateEntry> {
    val out = mutableListOf<TemplateEntry>()
    for (i in 1..4) {
        val id = "a$i"
        if (id in hidden) continue
        val path = "templates/t$i.webp"
        var w = 0
        var h = 0
        var bmp: android.graphics.Bitmap? = null
        try {
            val o1 = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.assets.open(path).use { android.graphics.BitmapFactory.decodeStream(it, null, o1) }
            w = o1.outWidth; h = o1.outHeight
            val o2 = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = maxOf(1, maxOf(w, h) / 240)
            }
            bmp = ctx.assets.open(path).use { android.graphics.BitmapFactory.decodeStream(it, null, o2) }
        } catch (_: Throwable) { }
        out += TemplateEntry(id, i18n("模板$i", "Template $i", "Templat $i", "Шаблон $i"), w, h, true, bmp?.asImageBitmap())
    }
    val dir = File(ctx.filesDir, "templates")
    dir.listFiles()?.filter { it.isFile && it.name.startsWith("u_") && it.name.endsWith(".webp") }
        ?.sortedByDescending { it.lastModified() }
        ?.forEach { f ->
            var w = 0
            var h = 0
            var bmp: android.graphics.Bitmap? = null
            try {
                val o1 = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(f.absolutePath, o1)
                w = o1.outWidth; h = o1.outHeight
                val o2 = android.graphics.BitmapFactory.Options().apply {
                    inSampleSize = maxOf(1, maxOf(w, h) / 240)
                }
                bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath, o2)
            } catch (_: Throwable) { }
            out += TemplateEntry("u:${f.name}", templateDisplayName(f.name), w, h, false, bmp?.asImageBitmap())
        }
    return out
}

// 文件名 u_<millis>_<名称>.webp → 显示名称
internal fun templateDisplayName(fileName: String): String {
    var n = fileName.removeSuffix(".webp").removePrefix("u_")
    val us = n.indexOf('_')
    if (us >= 0) n = n.substring(us + 1)
    return n.ifBlank { i18n("自定义模板") }
}

// ---------------- 缓存项目列表(模板库同款卡片, 不显示导入按钮) ----------------
@Composable
private fun CacheGalleryPanel() {
    val ctx = LocalContext.current
    var localRev by remember { mutableIntStateOf(0) }
    val hubRev = ProjectCacheHub.rev
    val items = remember(localRev, hubRev) { loadCacheProjects(ctx) }
    val canvasItems = remember(items) { items.filter { !it.isReplay && !it.isMap } }
    val mapItems = remember(items) { items.filter { it.isMap } }
    val replayItems = remember(items) { items.filter { it.isReplay } }
    val scope = rememberCoroutineScope()
    // 打开缓存列表时再补一次公共备份恢复(启动时那次可能早于 MediaStore 就绪)
    LaunchedEffect(Unit) {
        val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            CacheBackup.restore(ctx)
        }
        if (n > 0) localRev++
    }
    var pendingDelete by remember { mutableStateOf<CacheProject?>(null) }
    var pendingExport by remember { mutableStateOf<CacheProject?>(null) }
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 356.dp).verticalScroll(rememberScrollState())
        ) {
            if (items.isEmpty()) {
                Text(
                    i18n("还没有缓存项目\n关闭画布时选「保留缓存」、设置 → 导出 → 导出为缓存项目，\n或 过程 / 回放 → 导出到缓存；\n地图标签的 .emap 也会列在这里"),
                    color = Ep.Sub, fontSize = 9.sp, lineHeight = 13.sp,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    textAlign = TextAlign.Center
                )
            } else {
                if (canvasItems.isNotEmpty()) {
                    CacheSectionTitle(i18n("画布缓存"), canvasItems.size)
                    CacheGrid(canvasItems,
                        onOpen = { c -> ProjectCacheHub.open(c.id) },
                        onExport = { c -> pendingExport = c },
                        onDelete = { c -> pendingDelete = c })
                }
                if (mapItems.isNotEmpty()) {
                    CacheSectionTitle(i18n("地图缓存"), mapItems.size)
                    CacheGrid(mapItems,
                        onOpen = { c -> ProjectCacheHub.openMap(c.id) },
                        onExport = { c -> pendingExport = c },
                        onDelete = { c -> pendingDelete = c })
                }
                if (replayItems.isNotEmpty()) {
                    CacheSectionTitle(i18n("回放缓存"), replayItems.size)
                    CacheGrid(replayItems,
                        onOpen = { c -> ProjectCacheHub.openReplay(c.id) },
                        onExport = { c -> pendingExport = c },
                        onDelete = { c -> pendingDelete = c })
                }
            }
        }
        // Android 11+: 重装后读 Download 里的缓存备份需要「所有文件访问」; 引导一次
        if (android.os.Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("重装后保留缓存需允许「所有文件访问」"), color = Ep.Sub, fontSize = 8.sp,
                    lineHeight = 11.sp, modifier = Modifier.weight(1f))
                CacheDlgBtn(i18n("去授权")) {
                    val pkg = android.net.Uri.parse("package:" + ctx.packageName)
                    try {
                        ctx.startActivity(android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg))
                    } catch (_: Throwable) {
                        try {
                            ctx.startActivity(android.content.Intent(
                                android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        } catch (_: Throwable) { }
                    }
                }
                Spacer(Modifier.width(6.dp))
                CacheDlgBtn(i18n("恢复")) {
                    scope.launch {
                        val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            CacheBackup.restore(ctx)
                        }
                        if (n > 0) localRev++
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n(
                    "${items.size} 个 · ${formatCacheSize(items.sumOf { it.sizeBytes })}",
                    "${items.size} items · ${formatCacheSize(items.sumOf { it.sizeBytes })}",
                    "${items.size} item · ${formatCacheSize(items.sumOf { it.sizeBytes })}"
                , "${items.size} предметов · ${formatCacheSize(items.sumOf { it.sizeBytes })}"),
                color = Ep.Sub, fontSize = 8.5.sp
            )
            Spacer(Modifier.weight(1f))
        }
    }
    pendingDelete?.let { c ->
        Dialog(onDismissRequest = { }) {
            Column(
                Modifier.width(240.dp).epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp)).padding(14.dp)
            ) {
                Text(i18n("删除缓存项目"), color = Ep.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    when {
                        c.isMap -> i18n(
                            "确定删除「${c.name}」？地图文件；如果它仍在标签栏，会一并关闭该地图标签。",
                            "Delete “${c.name}”? This deletes the map file and closes its tab if it is still open.",
                            "Hapus “${c.name}”? File peta; jika tabnya masih terbuka, tab peta itu ikut ditutup."
                        , "Удалить «${c.name}»? Это удалит файл карты и закроет его вкладку, если она все еще открыта.")
                        c.isReplay -> i18n(
                            "确定删除「${c.name}」？回放文件和缩略图会一起删除。",
                            "Delete “${c.name}”? The replay file and thumbnail will be deleted too.",
                            "Hapus “${c.name}”? File putar ulang dan miniaturnya ikut dihapus."
                        , "Удалить «${c.name}»? Файл записи и миниатюра также будут удалены.")
                        else -> i18n(
                            "确定删除「${c.name}」？缓存快照和缩略图会一起删除。",
                            "Delete “${c.name}”? The cache snapshot and thumbnail will be deleted too.",
                            "Hapus “${c.name}”? Snapshot cache dan miniaturnya ikut dihapus."
                        , "Удалить «${c.name}»? Снимок кэша и миниатюра также будут удалены.")
                    },
                    color = Ep.Sub, fontSize = 9.sp, lineHeight = 13.sp
                )
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    CacheDlgBtn(i18n("取消")) { pendingDelete = null }
                    Spacer(Modifier.width(8.dp))
                    CacheDlgBtn(i18n("删除"), danger = true) {
                        pendingDelete = null
                        ProjectCacheHub.delete(c.id)
                        localRev++
                    }
                }
            }
        }
    }
    pendingExport?.let { c ->
        ExportModeDialog(
            title = i18n("导出「${c.name}」", "Export “${c.name}”", "Ekspor “${c.name}”", "Экспортировать «${c.name}»"),
            exportText = when {
                c.isMap -> i18n("导出地图文件")
                c.isReplay -> i18n("导出回放文件")
                else -> i18n("导出缓存快照")
            },
            onExport = {
                pendingExport = null
                StudioShareHub.exportCache?.invoke(c.id)
            },
            onShare = {
                pendingExport = null
                StudioShareHub.shareCache?.invoke(c.id)
            },
            onDismiss = { pendingExport = null }
        )
    }
}

@Composable
private fun ExportModeDialog(
    title: String,
    exportText: String,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = { }) {
        Column(
            Modifier.width(250.dp).epMenuBackground(RoundedCornerShape(6.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(6.dp)).padding(14.dp)
        ) {
            Text(title, color = Ep.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(i18n("选择导出模式"), color = Ep.Sub, fontSize = 9.sp)
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportModeRow(i18n("导出到文件"), i18n("保存到本机或网盘"), exportText, onExport)
                ExportModeRow(i18n("分享到应用"), i18n("发送到微信 / QQ 等聊天软件"), i18n("分享"), onShare)
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                DlgBtn(i18n("取消"), width = 62.dp, onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun ExportModeRow(title: String, subtitle: String, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Ep.Text, fontSize = 10.sp)
            Text(subtitle, color = Ep.Sub, fontSize = 8.sp)
        }
        Text(action, color = Ep.Accent, fontSize = 9.sp)
    }
}

@Composable
private fun CacheDlgBtn(text: String, danger: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.height(28.dp)
            .background(if (danger) Color(0xFF3A2024) else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (danger) Color(0xFF8A3B44) else Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = if (danger) Color(0xFFFF8A8A) else Ep.Text, fontSize = 10.sp) }
}

@Composable
private fun CacheSectionTitle(text: String, count: Int) {
    Text(
        i18n("$text（$count）", "$text ($count)", "$text ($count)", "$text ($count)"), color = Ep.Sub, fontSize = 10.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
    )
}

@Composable
private fun CacheGrid(
    items: List<CacheProject>,
    onOpen: (CacheProject) -> Unit,
    onExport: (CacheProject) -> Unit,
    onDelete: (CacheProject) -> Unit,
) {
    items.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { c ->
                CacheCard(c, Modifier.weight(1f), { onOpen(c) }, { onExport(c) }, { onDelete(c) })
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CacheCard(
    c: CacheProject,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val bmp = remember(c.id, c.thumb?.absolutePath) {
        try {
            val f = c.thumb
            if (f == null) null else {
                val o1 = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(f.absolutePath, o1)
                val o2 = android.graphics.BitmapFactory.Options().apply {
                    inSampleSize = maxOf(1, maxOf(o1.outWidth, o1.outHeight) / 240)
                }
                android.graphics.BitmapFactory.decodeFile(f.absolutePath, o2)?.asImageBitmap()
            }
        } catch (_: Throwable) { null }
    }
    val date = remember(c.timeMs) {
        java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(c.timeMs))
    }
    Column(
        modifier.background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onOpen() }
            .padding(6.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().height(84.dp)
                .background(Color(0xFF0B0E13), RoundedCornerShape(3.dp))
        ) {
            if (bmp != null) {
                Image(bmp, contentDescription = null,
                    modifier = Modifier.fillMaxSize().padding(3.dp),
                    contentScale = ContentScale.Fit)
            } else {
                Text(i18n("无预览"), color = Ep.Sub, fontSize = 9.sp,
                    modifier = Modifier.align(Alignment.Center))
            }
            Row(
                Modifier.align(Alignment.TopEnd).padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                TinyAction("↑") { onExport() }
                TinyAction("✕") { onDelete() }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(c.name, color = Ep.Text, fontSize = 9.5.sp, maxLines = 1)
        if (c.isReplay) {
            Text(
                i18n(
                    "回放 · ${c.extra.ifBlank { "${c.w}×${c.h}" }} · ${formatCacheSize(c.sizeBytes)}",
                    "Replay · ${c.extra.ifBlank { "${c.w}×${c.h}" }} · ${formatCacheSize(c.sizeBytes)}",
                    "Putar ulang · ${c.extra.ifBlank { "${c.w}×${c.h}" }} · ${formatCacheSize(c.sizeBytes)}"
                , "Воспроизведение · ${c.extra.ifBlank { "${c.w}×${c.h}" }} · ${formatCacheSize(c.sizeBytes)}"),
                color = Ep.Sub, fontSize = 8.sp, maxLines = 1
            )
        } else if (c.isMap) {
            Text(
                i18n(
                    "地图 · ${c.w}×${c.h} · ${c.extra.ifBlank { "地图" }} · ${formatCacheSize(c.sizeBytes)}",
                    "Map · ${c.w}×${c.h} · ${c.extra.ifBlank { "Map" }} · ${formatCacheSize(c.sizeBytes)}",
                    "Peta · ${c.w}×${c.h} · ${c.extra.ifBlank { "Peta" }} · ${formatCacheSize(c.sizeBytes)}"
                , "Карта · ${c.w}×${c.h} · ${c.extra.ifBlank { "Map" }} · ${formatCacheSize(c.sizeBytes)}"),
                color = Ep.Sub, fontSize = 8.sp, maxLines = 1
            )
        } else {
            Text("${c.w}×${c.h} · ${formatCacheSize(c.sizeBytes)}", color = Ep.Sub, fontSize = 8.sp, maxLines = 1)
        }
        Text(date, color = Ep.Sub, fontSize = 7.5.sp, maxLines = 1)
    }
}
