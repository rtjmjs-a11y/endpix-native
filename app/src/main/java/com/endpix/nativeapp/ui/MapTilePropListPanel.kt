package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 合并集「地块属性」列表项(对应原版 TSX <tile><properties><property/>).
 * kind: 0=全部属性地块; 1=地块类型; 2=资源; 3=单位/队伍/迷雾; 4=自定义 TSX 属性; 6=全部地块; 7=无属性.
 * code/description/valueType: 来自 RW 代码表的原始 TSX 代码行、说明与值类型.
 */
data class TilePropListItem(
    val id: String,               // 唯一 id，如 "props" / "prop:name\0value" / "all" / "none"
    val name: String,             // 显示名：中文翻译（如「岩浆-悬崖」「单位：树」）
    val count: Int,               // 拥有该属性的地块数量(或范围内地块总数)
    val kind: Int,                // 0=全部属性地块 1=地块类型 2=资源 3=单位/队伍/迷雾 4=自定义TSX属性 6=全部地块 7=无属性
    val code: String = "",        // 原版 TSX 原始代码行, 如 "lava-cliff" / "unit = tree"
    val description: String = "", // RW 代码表说明
    val valueType: String = "",   // 值类型, 如 "不需要填写" / "unit name" / "integer"
)

// 分组类别: 0=总览(全部属性地块) 1=地块类型 2=资源 3=单位/队伍/迷雾 4=自定义属性 5=地块范围(全部/无属性)
private const val TCAT_OVERVIEW = 0
private const val TCAT_TERRAIN = 1
private const val TCAT_RESOURCE = 2
private const val TCAT_UNIT = 3
private const val TCAT_CUSTOM = 4
private const val TCAT_RANGE = 5

private fun tilePropCategory(kind: Int): Int = when (kind) {
    0 -> TCAT_OVERVIEW
    1 -> TCAT_TERRAIN
    2 -> TCAT_RESOURCE
    3 -> TCAT_UNIT
    6, 7 -> TCAT_RANGE
    else -> TCAT_CUSTOM
}

private data class TilePropSection(
    val category: Int,
    val title: String,
    val items: List<TilePropListItem>,
)

/** 按语义分组固定顺序(总览/地块类型/资源/单位·队伍·迷雾/自定义属性/地块范围)聚合同类项, 空组不输出. */
private fun buildTilePropSections(items: List<TilePropListItem>): List<TilePropSection> {
    if (items.isEmpty()) return emptyList()
    val defs: List<Pair<Int, String>> = listOf(
        TCAT_OVERVIEW to i18n("总览", "Overview", "Ringkasan", "Обзор"),
        TCAT_TERRAIN to i18n("地块类型", "Terrain Type", "Jenis Medan", "Тип местности"),
        TCAT_RESOURCE to i18n("资源", "Resource", "Sumber Daya", "Ресурс"),
        TCAT_UNIT to i18n("单位 / 队伍 / 迷雾", "Units / Teams / Fog", "Unit / Tim / Kabut", "Юниты/Команды/Туман"),
        TCAT_CUSTOM to i18n("自定义属性", "Custom Properties", "Properti Kustom", "Пользовательские свойства"),
        TCAT_RANGE to i18n("地块范围", "Tile Range", "Rentang Ubin", "Диапазон плитки"),
    )
    val grouped = LinkedHashMap<Int, MutableList<TilePropListItem>>()
    for (item in items) {
        val cat = tilePropCategory(item.kind)
        val list = grouped[cat]
        if (list != null) list.add(item) else grouped[cat] = arrayListOf(item)
    }
    val out = ArrayList<TilePropSection>()
    for ((cat, title) in defs) {
        val list = grouped[cat]
        if (list.isNullOrEmpty()) continue
        out.add(TilePropSection(cat, title, list))
    }
    return out
}

/**
 * 合并集「地块属性」检查器面板(浮在右侧, 扁平 Ep 风格, 无阴影/渐变/ripple/图标):
 *  - 260dp 宽 / max 470dp 高, epMenuBackground(6dp) + 1dp Ep.Line 边框, 纵向滚动, 面板吃点击不穿透.
 *  - 头部: 标题「地块属性」+ 刷新胶囊 + ✕, 下接一行极简提示.
 *  - 统计卡(Ep.Panel2): 总地块 / 有属性 / 无属性 三列数字.
 *  - 分组固定顺序: 总览/地块类型/资源/单位·队伍·迷雾/自定义属性/地块范围, 空组不显示.
 *  - 极简卡片(min 44dp): 中文属性名 + 代码表说明(是什么/含义) + 数量胶囊 + 圆形选中标记.
 *  - 选中: Ep.HighlightSel 底 + 黑字; 未选中: Ep.Panel2 底 + Ep.Text; 边框 1dp Ep.Line.
 */
@Composable
fun MapTilePropListPanel(
    items: List<TilePropListItem>,
    selectedId: String?,
    totalTiles: Int,
    adjustMode: Boolean = false,
    adjustEnabled: Boolean = false,
    onAdjustMode: (Boolean) -> Unit = {},
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val total = if (totalTiles > 0) totalTiles
    else items.firstOrNull { it.kind == 6 }?.count ?: 0
    val hasProps = items.firstOrNull { it.kind == 0 }?.count ?: 0
    val noProps = items.firstOrNull { it.kind == 7 }?.count ?: 0
    val sections = buildTilePropSections(items)

    Column(
        modifier
            .width(260.dp)
            .heightIn(max = 470.dp)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .clickable(interactionSource = null, indication = null) { }
            .verticalScroll(rememberScrollState())
            .padding(8.dp)
    ) {
        // ---- 头部: 标题 + 刷新 + ✕ ----
        Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(3.dp).height(14.dp)
                    .background(Ep.Accent, RoundedCornerShape(1.dp))
            )
            Spacer(Modifier.width(6.dp))
            Text(
                i18n("地块属性"),
                color = Ep.Text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.height(22.dp)
                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                    .epClickable(interactionSource = null, indication = null) { onRefresh() }
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    i18n("刷新"),
                    color = Ep.Text,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Spacer(Modifier.width(4.dp))
            EpIcon(
                36, Ep.Sub,
                modifier = Modifier
                    .epClickable(interactionSource = null, indication = null) { onClose() }
                    .padding(horizontal = 5.dp),
                size = 12.dp
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            i18n(
                "点击属性标记对应地块",
                "Tap a property to mark matching tiles",
                "Ketuk properti untuk menandai ubin"
            , "Коснитесь свойства, чтобы отметить совпадающие плитки."),
            color = Ep.Sub,
            fontSize = 8.sp,
            lineHeight = 11.sp
        )
        Spacer(Modifier.height(6.dp))

        // ---- 统计卡: 总地块 / 有属性 / 无属性 ----
        Row(
            Modifier.fillMaxWidth()
                .background(Ep.Panel2, RoundedCornerShape(5.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(5.dp))
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TilePropStatCell(
                value = total,
                label = i18n("总地块"),
                valueColor = Ep.Text,
                modifier = Modifier.weight(1f)
            )
            Box(Modifier.width(1.dp).height(26.dp).background(Ep.Line))
            TilePropStatCell(
                value = hasProps,
                label = i18n("有属性"),
                valueColor = Ep.Accent,
                modifier = Modifier.weight(1f)
            )
            Box(Modifier.width(1.dp).height(26.dp).background(Ep.Line))
            TilePropStatCell(
                value = noProps,
                label = i18n("无属性"),
                valueColor = Ep.Sub,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PropModeBtn(
                label = i18n("检查地块属性", "Inspect props", "Periksa properti", "Проверить"),
                selected = !adjustMode,
                enabled = true,
                modifier = Modifier.weight(1f)
            ) { onAdjustMode(false) }
            PropModeBtn(
                label = i18n("调整地块属性", "Adjust props", "Ubah properti", "Настроить"),
                selected = adjustMode && adjustEnabled,
                enabled = adjustEnabled,
                modifier = Modifier.weight(1f)
            ) { if (adjustEnabled) onAdjustMode(true) }
        }
        if (adjustMode && adjustEnabled) {
            Spacer(Modifier.height(3.dp))
            Text(
                i18n("点击地块添加/取消当前属性", "Tap a tile to add/remove this property",
                    "Ketuk ubin untuk menambah/menghapus properti ini",
                    "Коснитесь плитки, чтобы добавить/убрать свойство"),
                color = Ep.Sub, fontSize = 7.5.sp, lineHeight = 10.sp
            )
        }
        Spacer(Modifier.height(8.dp))

        // ---- 属性分组列表(全部直接显示, 随面板滚动) ----
        if (sections.isEmpty()) {
            Column(
                Modifier.fillMaxWidth()
                    .background(Ep.Panel2, RoundedCornerShape(5.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(5.dp))
                    .padding(horizontal = 12.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    i18n(
                        "当前合并集中没有 TSX 地块属性",
                        "No TSX tile properties in this merged set",
                        "Tidak ada properti ubin TSX di set gabungan ini"
                    , "В этом объединенном наборе нет свойств плитки TSX."),
                    color = Ep.Text,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    i18n(
                        "请在地块集中导入带 <properties> 的 TSX 属性",
                        "Import TSX properties with <properties> in the tileset",
                        "Impor properti TSX dengan <properties> di tileset"
                    , "Импортируйте свойства TSX с помощью <properties> в наборе плиток."),
                    color = Ep.Sub,
                    fontSize = 8.sp,
                    lineHeight = 11.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            for ((si, section) in sections.withIndex()) {
                if (si > 0) Spacer(Modifier.height(8.dp))
                TilePropSectionHeader(
                    title = section.title,
                    count = section.items.size
                )
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (item in section.items) {
                        TilePropCard(
                            item = item,
                            selected = item.id == selectedId,
                            onSelect = { onSelect(item.id) }
                        )
                    }
                }
            }
        }
    }
}

/** 统计卡单列: 大数字 + 小字说明. */
@Composable
private fun TilePropStatCell(
    value: Int,
    label: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "$value",
            color = valueColor,
            fontSize = 15.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
        Spacer(Modifier.height(1.dp))
        Text(
            label,
            color = Ep.Sub,
            fontSize = 7.5.sp,
            lineHeight = 9.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** 分组标题: 强调条 + 标题 + 细横线 + 项数. */
@Composable
private fun TilePropSectionHeader(title: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.width(3.dp).height(11.dp)
                .background(Ep.HighlightSel, RoundedCornerShape(1.dp))
        )
        Spacer(Modifier.width(5.dp))
        Text(
            title,
            color = Ep.Text,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier.weight(1f).height(1.dp)
                .background(Ep.Line.copy(alpha = 0.7f))
        )
        Spacer(Modifier.width(6.dp))
        Text(
            i18n("$count 项", "$count items", "$count item", "$count предметов"),
            color = Ep.Sub,
            fontSize = 7.5.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** 极简属性卡(min 44dp): 中文属性名 + 说明(是什么/含义) + 数量胶囊 + 圆形选中标记. */
@Composable
private fun TilePropCard(
    item: TilePropListItem,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, shape)
            .border(1.dp, Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onSelect() }
            .padding(horizontal = 7.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            if (item.code.isNotBlank()) {
                Text(
                    item.code,
                    color = if (selected) Color.Black else Ep.Text,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(1.dp))
                val sub = if (item.description.isNotBlank())
                    item.name + " · " + item.description else item.name
                Text(
                    sub,
                    color = if (selected) Color.Black.copy(alpha = 0.72f) else Ep.Sub,
                    fontSize = 8.5.sp,
                    lineHeight = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Text(
                    item.name,
                    color = if (selected) Color.Black else Ep.Text,
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.description.isNotBlank()) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        item.description,
                        color = if (selected) Color.Black.copy(alpha = 0.72f) else Ep.Sub,
                        fontSize = 8.5.sp,
                        lineHeight = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(Modifier.width(5.dp))
        TilePropCountPill(count = item.count, selected = selected)
        Spacer(Modifier.width(6.dp))
        TilePropSelectDot(selected = selected)
    }
}

/** 右侧数量胶囊「N 块」. */
@Composable
private fun TilePropCountPill(count: Int, selected: Boolean) {
    Box(
        Modifier.height(22.dp)
            .background(
                if (selected) Color.Black.copy(alpha = 0.14f) else Ep.Panel,
                RoundedCornerShape(11.dp)
            )
            .border(
                1.dp,
                if (selected) Color.Black.copy(alpha = 0.32f) else Ep.Line,
                RoundedCornerShape(11.dp)
            )
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            i18n("$count 块", "$count tiles", "$count ubin", "$count плитки"),
            color = if (selected) Color.Black else Ep.Text,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** 圆形选中标记: 未选中空心环, 选中黑圆白勾. */
@Composable
private fun TilePropSelectDot(selected: Boolean) {
    Box(
        Modifier.size(16.dp)
            .background(if (selected) Color.Black else Color.Transparent, CircleShape)
            .border(1.dp, if (selected) Color.Black else Ep.Line, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Text(
                "✓",
                color = Color.White,
                fontSize = 9.sp,
                lineHeight = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/** 地块属性面板模式按钮: 检查地块属性 / 调整地块属性. */
@Composable
private fun PropModeBtn(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier.height(28.dp)
            .background(
                when {
                    selected -> Ep.HighlightSel
                    !enabled -> Ep.Panel2.copy(alpha = 0.5f)
                    else -> Ep.Panel2
                }, shape
            )
            .border(1.dp, if (selected) Ep.HighlightSel else Ep.Line, shape)
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                selected -> Color.Black
                !enabled -> Ep.Sub.copy(alpha = 0.5f)
                else -> Ep.Text
            },
            fontSize = 8.5.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
