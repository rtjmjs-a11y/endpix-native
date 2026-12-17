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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 合并集「地块属性」列表项.
 * kind: 0=全部 1=实心 2=水 3=危险 4=标签 5=名称
 */
data class TilePropListItem(
    val id: String,     // 唯一 id，如 "all" / "flag:1" / "tag:水" / "name:xx"
    val name: String,   // 显示名：全部 / 实心 / 水 / 危险 / 标签:xxx / 名称:xxx
    val count: Int,     // 拥有该属性的地块数量
    val kind: Int,      // 0=全部 1=实心 2=水 3=危险 4=标签 5=名称
)

// 属性类型色: 全部=Accent, 实心=橙, 水=蓝, 危险=红, 标签=紫, 名称=绿
private val TilePropAllColor = Ep.Accent
private val TilePropSolidColor = Color(0xFFF0883E)
private val TilePropWaterColor = Color(0xFF4CC9F0)
private val TilePropDangerColor = Ep.Danger
private val TilePropTagColor = Color(0xFFBC8CFF)
private val TilePropNameColor = Color(0xFF3FB950)

private fun tilePropKindColor(kind: Int): Color = when (kind) {
    1 -> TilePropSolidColor
    2 -> TilePropWaterColor
    3 -> TilePropDangerColor
    4 -> TilePropTagColor
    5 -> TilePropNameColor
    else -> TilePropAllColor
}

private fun tilePropKindLabel(kind: Int): String = when (kind) {
    0 -> i18n("全部地块")
    1 -> i18n("实心标志")
    2 -> i18n("水标志")
    3 -> i18n("危险标志")
    4 -> i18n("地块标签")
    5 -> i18n("地块名称")
    else -> ""
}

/**
 * 合并集「地块属性」列表面板(浮在右侧, 与 MapTilingObjectsPanel 同风格):
 *  - 252dp 宽 / max 470dp 高, epMenuBackground(6dp) + 1dp Ep.Line 边框, 纵向滚动, 面板本身吃点击不穿透.
 *  - 头部: 标题「地块属性」+ 刷新 + ✕; 下方提示与「共 N 个属性 · M 个地块」统计.
 *  - 属性行 40dp: 左侧按 kind 显示色条, 中间属性名 + 类型小字, 右侧「N 块」与选中 ✓.
 *  - 选中行 Ep.HighlightSel 底 + 黑字/黑色条; 未选中 Ep.Panel2 底 + Ep.Text.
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
    Column(
        modifier
            .width(252.dp)
            .heightIn(max = 470.dp)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .clickable(interactionSource = null, indication = null) { }
            .verticalScroll(rememberScrollState())
            .padding(8.dp)
    ) {
        // 头部: 标题 + 刷新 + ✕(与 MapTilingObjectsPanel 一致)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(i18n("地块属性"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(
                i18n("刷新"), color = Ep.Sub, fontSize = 8.sp,
                modifier = Modifier
                    .epClickable(interactionSource = null, indication = null) { onRefresh() }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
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
            i18n("点击属性可在合并集直接显示并标记拥有该属性的地块"),
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
        )
        Spacer(Modifier.height(6.dp))

        // 统计行: 属性数量 + 地块总数
        Row(
            Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.width(3.dp).height(12.dp)
                    .background(Ep.HighlightSel, RoundedCornerShape(1.dp))
            )
            Spacer(Modifier.width(6.dp))
            Text(
                i18n("属性列表"), color = Ep.Text, fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false
            )
            Spacer(Modifier.weight(1f))
            Text(
                i18n("共 ${items.size} 个属性 · $totalTiles 个地块"),
                color = Ep.Sub, fontSize = 8.sp, maxLines = 1, softWrap = false
            )
        }
        Spacer(Modifier.height(4.dp))

        if (items.isEmpty()) {
            Text(
                i18n("当前还没有地块属性：可在地块集/属性里给地块设置实心/水/危险/名称/标签"),
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp)
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (item in items) {
                    TilePropRow(
                        item = item,
                        selected = item.id == selectedId,
                        onSelect = { onSelect(item.id) }
                    )
                }
            }
        }
    }
}

/** 属性行: 40dp 扁平行; 左侧类型色条 + 属性名/类型 + 右侧数量与选中 ✓. */
@Composable
private fun TilePropRow(
    item: TilePropListItem,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val shape = RoundedCornerShape(3.dp)
    Row(
        Modifier.fillMaxWidth().height(40.dp)
            .background(if (selected) Ep.HighlightSel else Ep.Panel2, shape)
            .border(1.dp, if (selected) Ep.HighlightSel else Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onSelect() }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧类型色条(kind 区分): 选中行统一黑色, 与黑字一致
        Box(
            Modifier.width(4.dp).height(16.dp)
                .background(
                    if (selected) Color.Black else tilePropKindColor(item.kind),
                    RoundedCornerShape(2.dp)
                )
        )
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.name,
                color = if (selected) Color.Black else Ep.Text,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val kindLabel = tilePropKindLabel(item.kind)
            if (kindLabel.isNotEmpty()) {
                Text(
                    kindLabel,
                    color = if (selected) Color.Black.copy(alpha = 0.72f) else Ep.Sub,
                    fontSize = 7.sp,
                    lineHeight = 9.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(
            i18n("${item.count} 块"),
            color = if (selected) Color.Black.copy(alpha = 0.8f) else Ep.Sub,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
        // 固定 ✓ 槽位, 选中与否数量列都右对齐不跳动
        Box(Modifier.width(14.dp), contentAlignment = Alignment.Center) {
            if (selected) {
                Text(
                    "✓",
                    color = Color.Black,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
