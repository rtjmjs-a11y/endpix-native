package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 合并集「地块属性」列表项(直接对应原版 TSX <tile><properties><property/>).
 * kind: 0=全部带属性地块; 1..5=按 TSX 属性名哈希分配的 5 种颜色变体; 6=全部地块; 7=无属性
 */
data class TilePropListItem(
    val id: String,     // 唯一 id，如 "all" / "prop:large-cliff" / "alltiles" / "none"
    val name: String,   // 显示名：全部带属性地块 / 原始 TSX 属性名 / 全部地块 / 无属性
    val count: Int,     // 拥有该 TSX 属性的地块数量(或范围内地块总数)
    val kind: Int,      // 0=全部带属性地块 1..5=TSX 属性名哈希颜色变体 6=全部地块 7=无属性
)

// 类型色: 全部带属性地块=Accent, 1..5=TSX 属性名哈希色变体(仅视觉区分), 全部地块=灰蓝, 无属性=灰
private val TilePropAllPropsColor = Ep.Accent
private val TilePropTsxColor1 = Color(0xFFF0883E)
private val TilePropTsxColor2 = Color(0xFF4CC9F0)
private val TilePropTsxColor3 = Color(0xFFF85149)
private val TilePropTsxColor4 = Color(0xFFBC8CFF)
private val TilePropTsxColor5 = Color(0xFF3FB950)
private val TilePropAllTilesColor = Color(0xFF8FA3BF)
private val TilePropNoneColor = Ep.Sub

private fun tilePropKindColor(kind: Int): Color = when (kind) {
    0 -> TilePropAllPropsColor
    1 -> TilePropTsxColor1
    2 -> TilePropTsxColor2
    3 -> TilePropTsxColor3
    4 -> TilePropTsxColor4
    5 -> TilePropTsxColor5
    6 -> TilePropAllTilesColor
    else -> TilePropNoneColor
}

private fun tilePropKindCaption(kind: Int): String = when (kind) {
    0 -> i18n("全部带 TSX 属性的地块", "Tiles with TSX properties", "Ubin dengan properti TSX")
    in 1..5 -> i18n("TSX 地块属性", "TSX tile property", "Properti ubin TSX")
    6 -> i18n("合并集全部地块", "All merged tiles", "Semua ubin gabungan")
    7 -> i18n("没有任何属性的地块", "Tiles without properties", "Ubin tanpa properti")
    else -> i18n("地块属性", "Tile property", "Properti ubin")
}

// 分组类别: 0=总览(全部带属性) 1=TSX 地块属性(颜色变体) 2=地块范围(全部/无属性) 3=其他
private fun tilePropCategory(kind: Int): Int = when (kind) {
    0 -> 0
    in 1..5 -> 1
    6, 7 -> 2
    else -> 3
}

private fun tilePropCategoryTitle(cat: Int): String = when (cat) {
    0 -> i18n("总览", "Overview", "Ringkasan")
    1 -> i18n("TSX 地块属性", "TSX Tile Properties", "Properti Ubin TSX")
    2 -> i18n("地块范围", "Tile Range", "Rentang Ubin")
    else -> i18n("其他", "Other", "Lainnya")
}

private data class TilePropSection(
    val category: Int,
    val items: List<TilePropListItem>,
)

/** 按输入顺序做连续分组(不重排、不隐藏), 类别变化时开启新分组. */
private fun buildTilePropSections(items: List<TilePropListItem>): List<TilePropSection> {
    if (items.isEmpty()) return emptyList()
    val out = ArrayList<TilePropSection>()
    var curCat = tilePropCategory(items[0].kind)
    val cur = ArrayList<TilePropListItem>()
    cur.add(items[0])
    for (i in 1 until items.size) {
        val item = items[i]
        val cat = tilePropCategory(item.kind)
        if (cat != curCat) {
            out.add(TilePropSection(curCat, cur.toList()))
            cur.clear()
            curCat = cat
        }
        cur.add(item)
    }
    out.add(TilePropSection(curCat, cur.toList()))
    return out
}

/**
 * 合并集「地块属性」检查器面板(浮在右侧, 与 MapTilingObjectsPanel 同风格但为卡片分组新 UI):
 *  - 260dp 宽 / max 470dp 高, epMenuBackground(6dp) + 1dp Ep.Line 边框, 纵向滚动, 面板吃点击不穿透.
 *  - 头部: 标题「地块属性」+ 刷新胶囊 + ✕.
 *  - 统计卡(Ep.Panel2): 总地块 / 有属性 / 无属性 三列数字.
 *  - 属性项按 kind 分段(总览/TSX 地块属性/地块范围), 全部直接显示; 每项为 48dp 卡片:
 *    左侧 30dp 彩色类型图标块, 中间属性名 + 类型说明, 右侧「N 块」胶囊 + 圆形选中标记(选中黑圆白勾).
 *  - 选中卡片: Ep.HighlightSel 底 + 黑字 + 黑色图标块; 未选中: Ep.Panel2 底 + Ep.Text.
 */
@Composable
fun MapTilePropListPanel(
    items: List<TilePropListItem>,
    selectedId: String?,
    totalTiles: Int,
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
        Spacer(Modifier.height(5.dp))
        Text(
            i18n("点击属性可在合并集直接显示并标记拥有该属性的地块"),
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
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
                TilePropKindIcon(kind = 7, tint = Ep.Sub, size = 24.dp)
                Spacer(Modifier.height(7.dp))
                Text(
                    i18n("当前合并集中没有 TSX 地块属性", "No TSX tile properties in this merged set", "Tidak ada properti ubin TSX di set gabungan ini"),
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
                    ),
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
                    title = tilePropCategoryTitle(section.category),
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
            i18n("$count 项"),
            color = Ep.Sub,
            fontSize = 7.5.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** 属性卡片: 48dp; 彩色图标块 + 属性名/类型说明 + 「N 块」胶囊 + 圆形选中标记. */
@Composable
private fun TilePropCard(
    item: TilePropListItem,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    val accent = tilePropKindColor(item.kind)
    Row(
        Modifier.fillMaxWidth().height(48.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, shape)
            .border(
                1.dp,
                if (selected) Color.Black.copy(alpha = 0.30f) else Ep.Line,
                shape
            )
            .epClickable(interactionSource = null, indication = null) { onSelect() }
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧彩色类型图标块
        Box(
            Modifier.size(30.dp)
                .background(
                    if (selected) Color.Black else accent.copy(alpha = 0.15f),
                    RoundedCornerShape(4.dp)
                )
                .border(
                    1.dp,
                    if (selected) Color.Black else accent.copy(alpha = 0.55f),
                    RoundedCornerShape(4.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            TilePropKindIcon(
                kind = item.kind,
                tint = if (selected) Ep.Text else accent,
                size = 17.dp
            )
        }
        Spacer(Modifier.width(8.dp))
        // 中间: 属性名 + 类型说明
        Column(Modifier.weight(1f)) {
            Text(
                item.name,
                color = if (selected) Color.Black else Ep.Text,
                fontSize = 10.5.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                tilePropKindCaption(item.kind),
                color = if (selected) Color.Black.copy(alpha = 0.68f) else Ep.Sub,
                fontSize = 7.5.sp,
                lineHeight = 9.5.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(5.dp))
        // 右侧数量胶囊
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
                i18n("${item.count} 块"),
                color = if (selected) Color.Black else Ep.Text,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
        Spacer(Modifier.width(6.dp))
        // 圆形选中标记: 未选中空心环, 选中黑圆白勾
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
}

/** 自绘扁平类型图标(24×24 视口, 2.0 描边, 圆头圆角), 覆盖 kind 0..7. */
@Composable
private fun TilePropKindIcon(kind: Int, tint: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val sw = 2.0f * u
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun off(x: Float, y: Float) = Offset(x * u, y * u)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(tint, off(x1, y1), off(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)
        }
        fun poly(vararg pts: Pair<Float, Float>, close: Boolean = true) {
            val p = Path()
            pts.forEachIndexed { i, (x, y) ->
                if (i == 0) p.moveTo(x * u, y * u) else p.lineTo(x * u, y * u)
            }
            if (close) p.close()
            drawPath(p, tint, style = stroke)
        }
        when (kind) {
            0 -> {
                // 全部带属性地块: 叠层(三层菱形)
                poly(12f to 4.5f, 20f to 9f, 12f to 13.5f, 4f to 9f)
                poly(4f to 13f, 12f to 17.5f, 20f to 13f, close = false)
                poly(4f to 17f, 12f to 21.5f, 20f to 17f, close = false)
            }
            1 -> {
                // TSX 属性色变体 1: 方块外框 + 中央方块
                drawRect(
                    tint,
                    topLeft = off(4f, 4f),
                    size = Size(16f * u, 16f * u),
                    style = stroke
                )
                drawRect(tint, topLeft = off(8.5f, 8.5f), size = Size(7f * u, 7f * u))
            }
            2 -> {
                // TSX 属性色变体 2: 下尖轮廓图形
                val drop = Path().apply {
                    moveTo(12f * u, 3.5f * u)
                    cubicTo(12f * u, 3.5f * u, 5.5f * u, 10.2f * u, 5.5f * u, 14.6f * u)
                    cubicTo(5.5f * u, 18.2f * u, 8.4f * u, 21f * u, 12f * u, 21f * u)
                    cubicTo(15.6f * u, 21f * u, 18.5f * u, 18.2f * u, 18.5f * u, 14.6f * u)
                    cubicTo(18.5f * u, 10.2f * u, 12f * u, 3.5f * u, 12f * u, 3.5f * u)
                    close()
                }
                drawPath(drop, tint, style = stroke)
            }
            3 -> {
                // TSX 属性色变体 3: 三角形 + 感叹号
                poly(12f to 4.5f, 21f to 19.5f, 3f to 19.5f)
                line(12f, 9.8f, 12f, 14.2f)
                drawCircle(tint, radius = 1.25f * u, center = off(12f, 17.2f))
            }
            4 -> {
                // TSX 属性色变体 4: 吊牌 + 挂孔 + 短横线
                poly(4.5f to 12f, 9f to 7.5f, 19.5f to 7.5f, 19.5f to 16.5f, 9f to 16.5f)
                drawCircle(tint, radius = 1.2f * u, center = off(11.2f, 12f))
                line(14.2f, 12f, 17.2f, 12f)
            }
            5 -> {
                // TSX 属性色变体 5: 长短不一的三行文本线
                line(5f, 7.5f, 19f, 7.5f)
                line(5f, 12f, 16f, 12f)
                line(5f, 16.5f, 12.5f, 16.5f)
            }
            6 -> {
                // 全部地块: 2×2 网格
                for (x in floatArrayOf(4f, 13.2f)) {
                    for (y in floatArrayOf(4f, 13.2f)) {
                        drawRect(
                            tint,
                            topLeft = off(x, y),
                            size = Size(6.8f * u, 6.8f * u),
                            style = stroke
                        )
                    }
                }
            }
            else -> {
                // 无属性/未知: 禁用圆环 + 斜线
                drawCircle(
                    tint,
                    radius = 7.6f * u,
                    center = off(12f, 12f),
                    style = stroke
                )
                line(6.8f, 17.2f, 17.2f, 6.8f)
            }
        }
    }
}
