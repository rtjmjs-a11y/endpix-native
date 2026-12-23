package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 自定义属性编辑行(仅弹窗内部使用). */
private data class EditRow(
    val code: String,
    val value: String,
    val error: Boolean = false,
)

/** 弹窗面板当前显示的子视图. */
private enum class PanelView { MAIN, PICK_PROP, PICK_UNIT, PICK_TEAM }

/**
 * 单个地块属性查看 + 编辑弹窗.
 * 扁平 Ep 风格(无阴影/渐变/ripple/图片): 全屏遮罩 + 320dp 居中面板, 内容纵向滚动.
 *  - 原版 TSX 属性: 只读卡片(displayName + descriptionOf), 固定不可修改.
 *  - 自定义属性: 从 RW 代码表挑选属性, 右侧按值类型自适应填写(无需填写/单位/队伍/整数/小数/文本).
 *  - 属性挑选、单位挑选、队伍挑选都在同一面板内部切换, 不额外弹 Dialog.
 */
@Composable
fun TsTilePropDialog(
    tileId: Int,
    originalProps: List<TsTileProp>,
    customProps: List<TsTileProp>,
    onSave: (List<TsTileProp>) -> Unit,
    onClose: () -> Unit,
    external: Boolean = false,
) {
    // 切换地块/输入变化时重置可编辑行
    val rows = remember(tileId, originalProps, customProps) {
        mutableStateListOf<EditRow>().apply {
            customProps.forEach { p ->
                val v = if (!external && TilePropCatalog.valueKind(p.name) == TilePropCatalog.VAL_NONE) {
                    ""
                } else {
                    p.value
                }
                add(EditRow(p.name, v))
            }
        }
    }
    var view by remember(tileId) { mutableStateOf(PanelView.MAIN) }
    var panelRow by remember(tileId) { mutableStateOf(-1) } // 属性/单位/队伍视图当前操作的行; -1=新增属性
    var unitQuery by remember(tileId) { mutableStateOf("") }
    var freeCode by remember(tileId) { mutableStateOf("") }
    val scroll = rememberScrollState()
    val pickerScroll = rememberScrollState()
    val unitScroll = rememberScrollState()
    val teamScroll = rememberScrollState()
    LaunchedEffect(tileId) { scroll.scrollTo(0) }
    LaunchedEffect(view) {
        when (view) {
            PanelView.PICK_PROP -> pickerScroll.scrollTo(0)
            PanelView.PICK_UNIT -> unitScroll.scrollTo(0)
            PanelView.PICK_TEAM -> teamScroll.scrollTo(0)
            PanelView.MAIN -> {}
        }
    }

    val doSave: () -> Unit = {
        val originalNames = originalProps.mapTo(HashSet<String>()) { it.name.trim() }
        var hasBad = false
        for (i in rows.indices) {
            val n = rows[i].code.trim()
            val bad = n.isNotEmpty() && n in originalNames
            if (bad) hasBad = true
            if (rows[i].error != bad) rows[i] = rows[i].copy(error = bad)
        }
        if (!hasBad) {
            val out = rows.mapNotNull { r ->
                val n = r.code.trim()
                if (n.isEmpty()) {
                    null
                } else {
                    val value = if (!external && TilePropCatalog.valueKind(n) == TilePropCatalog.VAL_NONE) {
                        ""
                    } else {
                        r.value.trim()
                    }
                    TsTileProp(n, value)
                }
            }
            onSave(out)
            onClose()
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().imePadding().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(320.dp)
                    .heightIn(max = 500.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                // ---- 标题行: 主视图显示地块属性 #id; 挑选视图显示标题 + 返回 ----
                val pickerTitle = when (view) {
                    PanelView.PICK_PROP -> i18n("选择属性", "Choose property", "Pilih properti", "Выбрать свойство")
                    PanelView.PICK_UNIT -> i18n("选择单位", "Choose unit", "Pilih unit", "Выберите единицу измерения")
                    PanelView.PICK_TEAM -> i18n("选择队伍", "Choose team", "Pilih tim", "Выбрать команду")
                    PanelView.MAIN -> ""
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (view != PanelView.MAIN) {
                        Box(
                            Modifier.height(24.dp)
                                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                .epClickable(interactionSource = null, indication = null) {
                                    view = PanelView.MAIN
                                }
                                .padding(horizontal = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                i18n("返回", "Back", "Kembali", "Назад"),
                                color = Ep.Text,
                                fontSize = 9.5.sp
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        if (view == PanelView.MAIN) {
                            i18n("地块属性 #$tileId", "Tile Properties #$tileId", "Properti Ubin #$tileId", "Свойства плитки #$tileId")
                        } else {
                            pickerTitle
                        },
                        color = Ep.Text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    EpIcon(
                        36, Ep.Sub,
                        modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) { onClose() }
                            .padding(horizontal = 6.dp),
                        size = 15.5.dp
                    )
                }
                Spacer(Modifier.height(8.dp))

                when (view) {
                    PanelView.MAIN -> {
                        // ---- 可滚动内容区 ----
                        Column(
                            Modifier.fillMaxWidth().weight(1f, fill = false)
                                .verticalScroll(scroll)
                        ) {
                            // ===== 原版 TSX 属性(只读); 外置地块集(Base64等)无内置原版属性时不显示该区 =====
                            if (!external || originalProps.isNotEmpty()) {
                                SectionHeader(
                                    title = if (external)
                                        i18n("TSX 属性", "TSX Properties", "Properti TSX", "Свойства TSX")
                                    else i18n("原版 TSX 属性", "Original TSX Properties", "Properti TSX Asli", "Исходные свойства TSX"),
                                    subtitle = if (external)
                                        i18n("来自外置地块集的 TSX 属性", "TSX properties from the external tileset",
                                            "Properti TSX dari set ubin eksternal", "Свойства TSX из внешнего набора плиток")
                                    else i18n(
                                        "固定不可修改",
                                        "Fixed, read-only",
                                        "Tetap, tidak dapat diubah"
                                    , "Исправлено, только для чтения")
                                )
                                Spacer(Modifier.height(5.dp))
                                if (originalProps.isEmpty()) {
                                    Box(
                                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                            .padding(horizontal = 12.dp, vertical = 14.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            i18n(
                                                "无原版 TSX 属性",
                                                "No original TSX properties",
                                                "Tidak ada properti TSX asli"
                                            , "Нет оригинальных свойств TSX"),
                                            color = Ep.Sub,
                                            fontSize = 9.5.sp
                                        )
                                    }
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        for (p in originalProps) {
                                            TsTilePropCard(p)
                                        }
                                    }
                                }

                                Spacer(Modifier.height(12.dp))
                            }

                            // ===== 自定义属性(可编辑) =====
                            SectionHeader(
                                title = i18n("自定义属性", "Custom Properties", "Properti Kustom", "Пользовательские свойства"),
                                subtitle = i18n(
                                    "可编辑",
                                    "Editable",
                                    "Dapat diedit"
                                , "Редактируемый")
                            )
                            Spacer(Modifier.height(5.dp))
                            if (rows.isEmpty()) {
                                Box(
                                    Modifier.fillMaxWidth().heightIn(min = 40.dp)
                                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        i18n("暂无自定义属性", "No custom properties yet", "Belum ada properti kustom", "Пользовательских свойств пока нет"),
                                        color = Ep.Sub,
                                        fontSize = 9.sp
                                    )
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    rows.forEachIndexed { i, row ->
                                        val err = row.error
                                        val kind = TilePropCatalog.valueKind(row.code)
                                        Column {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                PropPickerButton(
                                                    code = row.code,
                                                    translation = TilePropCatalog.titleOf(row.code),
                                                    placeholder = i18n(
                                                        "选择属性",
                                                        "Choose property",
                                                        "Pilih properti"
                                                    , "Выбрать свойство"),
                                                    error = err,
                                                    modifier = Modifier.weight(0.85f),
                                                    onClick = {
                                                        panelRow = i
                                                        if (external) freeCode = row.code
                                                        view = PanelView.PICK_PROP
                                                    }
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                if (external) {
                                                    // 外置地块集不受内置值类型限束: 任意文本值
                                                    PropInput(
                                                        value = row.value,
                                                        placeholder = i18n("值", "Value", "Nilai", "Значение"),
                                                        error = err,
                                                        modifier = Modifier.weight(1f),
                                                        onChange = { t ->
                                                            rows[i] = rows[i].copy(value = t)
                                                        }
                                                    )
                                                } else when (kind) {
                                                    TilePropCatalog.VAL_NONE -> PropStaticBox(
                                                        text = i18n(
                                                            "无需填写",
                                                            "Not required",
                                                            "Tidak perlu diisi"
                                                        , "Не требуется"),
                                                        error = err,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    TilePropCatalog.VAL_UNIT -> PropSelectBox(
                                                        text = TilePropCatalog.valueLabel(row.code, row.value),
                                                        placeholder = i18n("选择单位", "Choose unit", "Pilih unit", "Выберите единицу измерения"),
                                                        error = err,
                                                        modifier = Modifier.weight(1f),
                                                        onClick = {
                                                            panelRow = i
                                                            unitQuery = ""
                                                            view = PanelView.PICK_UNIT
                                                        }
                                                    )
                                                    TilePropCatalog.VAL_TEAM -> PropSelectBox(
                                                        text = TilePropCatalog.valueLabel(row.code, row.value),
                                                        placeholder = i18n("选择队伍", "Choose team", "Pilih tim", "Выбрать команду"),
                                                        error = err,
                                                        modifier = Modifier.weight(1f),
                                                        onClick = {
                                                            panelRow = i
                                                            view = PanelView.PICK_TEAM
                                                        }
                                                    )
                                                    TilePropCatalog.VAL_INT -> PropInput(
                                                        value = row.value,
                                                        placeholder = i18n("整数", "Integer", "Bilangan bulat", "Целое число"),
                                                        error = err,
                                                        modifier = Modifier.weight(1f),
                                                        onChange = { t ->
                                                            rows[i] = rows[i].copy(
                                                                value = t.filter { ch -> ch.isDigit() }
                                                            )
                                                        }
                                                    )
                                                    TilePropCatalog.VAL_FLOAT -> PropInput(
                                                        value = row.value,
                                                        placeholder = i18n("小数", "Decimal", "Desimal", "десятичный"),
                                                        error = err,
                                                        modifier = Modifier.weight(1f),
                                                        onChange = { t ->
                                                            rows[i] = rows[i].copy(
                                                                value = t.filter { ch -> ch.isDigit() || ch == '.' }
                                                            )
                                                        }
                                                    )
                                                    else -> PropInput(
                                                        value = row.value,
                                                        placeholder = i18n("值", "Value", "Nilai", "Ценить"),
                                                        error = err,
                                                        modifier = Modifier.weight(1f),
                                                        onChange = { t ->
                                                            rows[i] = rows[i].copy(value = t)
                                                        }
                                                    )
                                                }
                                                Spacer(Modifier.width(4.dp))
                                                Box(
                                                    Modifier.width(26.dp).height(34.dp)
                                                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                                        .epClickable(interactionSource = null, indication = null) {
                                                            rows.removeAt(i)
                                                        },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text("✕", color = Ep.Danger, fontSize = 10.sp)
                                                }
                                            }
                                            if (err) {
                                                Spacer(Modifier.height(3.dp))
                                                Text(
                                                    if (external) i18n(
                                                        "属性名与原版属性冲突",
                                                        "Name conflicts with an original property",
                                                        "Nama bertentangan dengan properti asli",
                                                        "Имя конфликтует с исходным свойством"
                                                    ) else i18n(
                                                        "原版属性固定，不可修改",
                                                        "Original property is fixed",
                                                        "Properti asli tetap"
                                                    , "Исходное свойство зафиксировано"),
                                                    color = Ep.Danger,
                                                    fontSize = 8.5.sp,
                                                    lineHeight = 11.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Box(
                                Modifier.fillMaxWidth().height(28.dp)
                                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                    .epClickable(interactionSource = null, indication = null) {
                                        panelRow = -1
                                        if (external) freeCode = ""
                                        view = PanelView.PICK_PROP
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    i18n("＋ 添加属性", "+ Add property", "+ Tambah properti", "+ Добавить свойство"),
                                    color = Ep.Text,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        // ---- 底部按钮: 取消 / 保存 ----
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.weight(1f).height(30.dp)
                                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                    .epClickable(interactionSource = null, indication = null) { onClose() },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    i18n("取消", "Cancel", "Batal", "Отмена"),
                                    color = Ep.Text,
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier.weight(1f).height(30.dp)
                                    .background(Ep.Accent, RoundedCornerShape(4.dp))
                                    .epClickable(interactionSource = null, indication = null) { doSave() },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    i18n("保存", "Save", "Simpan", "Сохранять"),
                                    color = Ep.Bg,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    PanelView.PICK_PROP -> {
                        val originalNames = originalProps.mapTo(HashSet<String>()) { it.name.trim() }
                        val addedCodes = rows.withIndex()
                            .filter { (idx, r) -> idx != panelRow && r.code.isNotBlank() }
                            .mapTo(HashSet<String>()) { it.value.code.trim() }
                        val groupDefs = listOf(
                            TilePropCatalog.CAT_TERRAIN to i18n(
                                "地块类型", "Terrain Type", "Jenis Medan"
                            , "Тип местности"),
                            TilePropCatalog.CAT_RESOURCE to i18n(
                                "资源", "Resource", "Sumber Daya"
                            , "Ресурс"),
                            TilePropCatalog.CAT_UNIT to i18n(
                                "单位 · 队伍 · 迷雾", "Units · Teams · Fog", "Unit · Tim · Kabut"
                            , "Юниты · Команды · Туман"),
                            TilePropCatalog.CAT_CUSTOM to i18n(
                                "自定义", "Custom", "Kustom"
                            , "Обычай"),
                        )
                        Column(
                            Modifier.fillMaxWidth().weight(1f, fill = false)
                                .verticalScroll(pickerScroll)
                        ) {
                            if (external) {
                                Text(
                                    i18n("自定义属性名", "Custom property name", "Nama properti kustom", "Пользовательское имя свойства"),
                                    color = Ep.Sub, fontSize = 9.5.sp, fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    PropInput(
                                        value = freeCode,
                                        placeholder = i18n("输入任意属性名", "Enter any property name", "Masukkan nama properti apa pun", "Введите любое имя свойства"),
                                        error = false,
                                        modifier = Modifier.weight(1f),
                                        onChange = { freeCode = it }
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Box(
                                        Modifier.width(52.dp).height(34.dp)
                                            .background(
                                                if (freeCode.isNotBlank()) Ep.Accent else Ep.Panel2,
                                                RoundedCornerShape(4.dp)
                                            )
                                            .border(1.dp, if (freeCode.isNotBlank()) Ep.Accent else Ep.Line, RoundedCornerShape(4.dp))
                                            .epClickable(interactionSource = null, indication = null) {
                                                val code = freeCode.trim()
                                                if (code.isNotEmpty()) {
                                                    if (panelRow == -1) {
                                                        rows.add(EditRow(code, ""))
                                                    } else if (panelRow in rows.indices) {
                                                        rows[panelRow] = EditRow(code, rows[panelRow].value)
                                                    }
                                                    view = PanelView.MAIN
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            i18n("使用", "Use", "Pakai", "Использовать"),
                                            color = if (freeCode.isNotBlank()) Ep.Bg else Ep.Sub,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    i18n("或从内置代码表选择", "Or choose from the built-in table", "Atau pilih dari tabel bawaan", "Или выберите из встроенной таблицы"),
                                    color = Ep.Sub, fontSize = 9.5.sp, fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(4.dp))
                            }
                            groupDefs.forEachIndexed { gi, (cat, title) ->
                                val items = TilePropCatalog.all
                                    .filter { it.category == cat }
                                    .sortedBy { it.order }
                                if (items.isNotEmpty()) {
                                    if (gi > 0) Spacer(Modifier.height(8.dp))
                                    Text(
                                        title,
                                        color = Ep.Sub,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        items.forEach { meta ->
                                            val fixed = meta.code in originalNames
                                            val added = !fixed && meta.code in addedCodes
                                            val enabled = !fixed && !added
                                            val tag = when {
                                                fixed -> i18n("固定", "Fixed", "Tetap", "Зафиксированный")
                                                added -> i18n("已添加", "Added", "Ditambahkan", "Добавлен")
                                                else -> null
                                            }
                                            PropPickItem(
                                                code = meta.code,
                                                title = meta.title,
                                                description = meta.description,
                                                tag = tag,
                                                enabled = enabled,
                                                onClick = {
                                                    if (panelRow == -1) {
                                                        rows.add(
                                                            EditRow(
                                                                meta.code,
                                                                TilePropCatalog.defaultValueFor(meta.code)
                                                            )
                                                        )
                                                    } else if (panelRow in rows.indices) {
                                                        rows[panelRow] = EditRow(
                                                            meta.code,
                                                            TilePropCatalog.defaultValueFor(meta.code)
                                                        )
                                                    }
                                                    view = PanelView.MAIN
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                        }
                    }

                    PanelView.PICK_UNIT -> {
                        val current = if (panelRow in rows.indices) rows[panelRow].value.trim() else ""
                        val q = unitQuery.trim().lowercase()
                        val visible = if (q.isEmpty()) {
                            TilePropCatalog.unitOptions
                        } else {
                            TilePropCatalog.unitOptions.filter { (code, name) ->
                                val ln = i18n(name)
                                ln.lowercase().contains(q) || name.lowercase().contains(q) || code.lowercase().contains(q)
                            }
                        }
                        PropInput(
                            value = unitQuery,
                            placeholder = i18n("筛选单位", "Filter units", "Saring unit", "Фильтрующие блоки"),
                            error = false,
                            modifier = Modifier.fillMaxWidth(),
                            onChange = { unitQuery = it }
                        )
                        Spacer(Modifier.height(6.dp))
                        Column(
                            Modifier.fillMaxWidth().weight(1f, fill = false)
                                .verticalScroll(unitScroll)
                        ) {
                            if (visible.isEmpty()) {
                                Box(
                                    Modifier.fillMaxWidth().heightIn(min = 40.dp)
                                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        i18n(
                                            "无匹配单位",
                                            "No matching units",
                                            "Tidak ada unit yang cocok"
                                        , "Нет подходящих единиц"),
                                        color = Ep.Sub,
                                        fontSize = 9.sp
                                    )
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    visible.forEach { (code, name) ->
                                        val selected = code == current
                                        val shape = RoundedCornerShape(4.dp)
                                        Row(
                                            Modifier.fillMaxWidth().height(28.dp)
                                                .background(
                                                    if (selected) Ep.HighlightSel else Ep.Panel2,
                                                    shape
                                                )
                                                .border(
                                                    1.dp,
                                                    if (selected) Ep.HighlightSel else Ep.Line,
                                                    shape
                                                )
                                                .epClickable(
                                                    interactionSource = null,
                                                    indication = null
                                                ) {
                                                    if (panelRow in rows.indices) {
                                                        rows[panelRow] = rows[panelRow].copy(value = code)
                                                    }
                                                    view = PanelView.MAIN
                                                }
                                                .padding(horizontal = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                i18n(name),
                                                color = Ep.Text,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                code,
                                                color = if (selected) Ep.Text else Ep.Sub,
                                                fontSize = 8.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.End,
                                                modifier = Modifier.weight(0.8f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    PanelView.PICK_TEAM -> {
                        val current = if (panelRow in rows.indices) rows[panelRow].value.trim() else ""
                        Column(
                            Modifier.fillMaxWidth().weight(1f, fill = false)
                                .verticalScroll(teamScroll),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            TilePropCatalog.teamOptions.chunked(3).forEach { chunk ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    chunk.forEach { opt ->
                                        val selected = opt.equals(current, ignoreCase = true)
                                        val label = if (opt == "none") {
                                            i18n("无", "None", "Tidak ada", "Никто")
                                        } else {
                                            opt
                                        }
                                        val shape = RoundedCornerShape(4.dp)
                                        Box(
                                            Modifier.weight(1f).height(32.dp)
                                                .background(
                                                    if (selected) Ep.HighlightSel else Ep.Panel2,
                                                    shape
                                                )
                                                .border(
                                                    1.dp,
                                                    if (selected) Ep.HighlightSel else Ep.Line,
                                                    shape
                                                )
                                                .epClickable(
                                                    interactionSource = null,
                                                    indication = null
                                                ) {
                                                    if (panelRow in rows.indices) {
                                                        rows[panelRow] = rows[panelRow].copy(value = opt)
                                                    }
                                                    view = PanelView.MAIN
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(label, color = Ep.Text, fontSize = 10.sp)
                                        }
                                    }
                                    repeat(3 - chunk.size) {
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

/** 分区标题 + 小字副标题. */
@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Text(
        title,
        color = Ep.Text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium
    )
    Spacer(Modifier.height(1.dp))
    Text(
        subtitle,
        color = Ep.Sub,
        fontSize = 8.sp,
        lineHeight = 10.5.sp
    )
}

/** 极简原版属性卡: 中文属性名(含值翻译) + 简短含义说明, 无任何编辑控件. */
@Composable
private fun TsTilePropCard(p: TsTileProp) {
    val shape = RoundedCornerShape(4.dp)
    Column(
        Modifier.fillMaxWidth()
            .background(Ep.Panel2, shape)
            .border(1.dp, Ep.Line, shape)
            .padding(8.dp)
    ) {
        Text(
            TilePropCatalog.rawLine(p.name, p.value),
            color = Ep.Text,
            fontSize = 10.5.sp,
            lineHeight = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            TilePropCatalog.displayName(p.name, p.value) + " · " +
                TilePropCatalog.descriptionOf(p.name),
            color = Ep.Sub,
            fontSize = 9.sp,
            lineHeight = 12.5.sp
        )
    }
}

/** 扁平输入框: Ep.Panel2 底 + 1dp 边框 + Ep.Text 文字 + Ep.Accent 光标. */
@Composable
private fun PropInput(
    value: String,
    placeholder: String,
    error: Boolean,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier.height(34.dp)
            .background(Ep.Panel2, shape)
            .border(1.dp, if (error) Ep.Danger else Ep.Line, shape),
        contentAlignment = Alignment.CenterStart
    ) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Ep.Text, fontSize = 10.sp),
            cursorBrush = SolidColor(Ep.Accent),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 7.dp),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            color = Ep.Sub,
                            fontSize = 9.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    inner()
                }
            }
        )
    }
}

/** 自定义属性左侧的属性选择按钮: 上面原英文属性名, 下面翻译名; 点击打开属性挑选视图. */
@Composable
private fun PropPickerButton(
    code: String,
    translation: String,
    placeholder: String,
    error: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Row(
        modifier.height(34.dp)
            .background(Ep.Panel2, shape)
            .border(1.dp, if (error) Ep.Danger else Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                code.ifBlank { placeholder },
                color = if (code.isBlank()) Ep.Sub else Ep.Text,
                fontSize = if (code.isBlank()) 9.sp else 9.5.sp,
                lineHeight = 10.5.sp,
                fontWeight = if (code.isBlank()) FontWeight.Normal else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (code.isNotBlank() && translation.isNotBlank() &&
                !translation.equals(code, ignoreCase = true)) {
                Spacer(Modifier.height(1.dp))
                Text(
                    translation,
                    color = Ep.Sub,
                    fontSize = 8.sp,
                    lineHeight = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(3.dp))
        Text("▾", color = Ep.Sub, fontSize = 8.sp)
    }
}

/** 右侧可点选的取值框(单位/队伍): 显示当前值或占位, 点击打开对应挑选视图. */
@Composable
private fun PropSelectBox(
    text: String,
    placeholder: String,
    error: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Row(
        modifier.height(34.dp)
            .background(Ep.Panel2, shape)
            .border(1.dp, if (error) Ep.Danger else Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text.ifBlank { placeholder },
            color = if (text.isBlank()) Ep.Sub else Ep.Text,
            fontSize = if (text.isBlank()) 9.sp else 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(3.dp))
        Text("▾", color = Ep.Sub, fontSize = 8.sp)
    }
}

/** 右侧静态框(无需填写的属性): 灰字提示, 无输入控件. */
@Composable
private fun PropStaticBox(
    text: String,
    error: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier.height(34.dp)
            .background(Ep.Panel2, shape)
            .border(1.dp, if (error) Ep.Danger else Ep.Line, shape)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text,
            color = Ep.Sub,
            fontSize = 9.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 属性挑选列表项: 上面原英文属性, 下面翻译属性 + 简短说明; 原版固定/已添加项置灰禁用. */
@Composable
private fun PropPickItem(
    code: String,
    title: String,
    description: String,
    tag: String?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    val bg = if (enabled) Ep.Panel2 else Ep.Panel2.copy(alpha = 0.45f)
    Row(
        Modifier.fillMaxWidth()
            .background(bg, shape)
            .border(1.dp, Ep.Line, shape)
            .epClickable(
                interactionSource = null,
                indication = null,
                enabled = enabled
            ) { onClick() }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                code,
                color = if (enabled) Ep.Text else Ep.Sub,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                if (description.isBlank()) title else "$title · $description",
                color = if (enabled) Ep.Sub else Ep.Disabled,
                fontSize = 8.5.sp,
                lineHeight = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (tag != null) {
            Spacer(Modifier.width(6.dp))
            Text(tag, color = Ep.Sub, fontSize = 8.5.sp)
        }
    }
}
