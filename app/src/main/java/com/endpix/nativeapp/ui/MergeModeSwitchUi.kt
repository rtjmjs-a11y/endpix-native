package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 合并集页模式切换控件: 96×70dp 扁平三段式.
 *  - 上→下三段占满整个控件宽度: 选取地块(0) / 平铺编辑(1) / 地块属性(2).
 *  - 当前模式: Ep.HighlightSel 纯色高亮 + 黑色图标/文字(与 MergeToolBtn 选中态一致);
 *    非当前模式: 透明底 + Ep.Text 文字 + Ep.Sub 图标.
 *  - 面板 Ep.Panel(0.88) + 1dp Ep.Line 边框, 6dp 外圆角 / 4dp 分段圆角; 无阴影/渐变/ripple.
 *  - 点非当前段触发 onSelect(对应下标 0/1/2); 点当前段不重复触发(避免误触把模式切走).
 */
@Composable
fun MergeModeSwitch(
    mode: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .width(96.dp)
            .height(70.dp)
            .background(Ep.Panel.copy(alpha = 0.88f), ModeSwitchShape)
            .border(1.dp, Ep.Line, ModeSwitchShape)
            .clip(ModeSwitchShape)
    ) {
        // 上下三段占满控件宽度: 选取地块 / 平铺编辑 / 地块属性
        Column(
            Modifier
                .fillMaxSize()
                .padding(3.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ModeSwitchSegment(
                label = i18n("选取地块", "Select tiles", "Pilih ubin", "Выбор тайлов"),
                selected = mode == 0,
                glyph = ModeGlyph.Select,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onClick = { onSelect(0) }
            )
            ModeSwitchSegment(
                label = i18n("平铺编辑", "Tiling edit", "Edit penataan", "Редактирование мощения"),
                selected = mode == 1,
                glyph = ModeGlyph.Tiling,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onClick = { onSelect(1) }
            )
            ModeSwitchSegment(
                label = i18n("地块属性", "Tile properties", "Properti ubin", "Свойства тайлов"),
                selected = mode == 2,
                glyph = ModeGlyph.Attr,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onClick = { onSelect(2) }
            )
        }
    }
}

/**
 * 组装块聚焦页模式切换控件: 96×48dp 扁平两段式(合并集 MergeModeSwitch 的组装页变体).
 *  - 上→下两段: 选取地块(0) / 平铺编辑(1); 无地块属性段.
 *  - 当前模式: Ep.HighlightSel 纯色高亮 + 黑色图标/文字; 非当前: 透明底 + Ep.Text / Ep.Sub 图标.
 *  - 面板 Ep.Panel(0.88) + 1dp Ep.Line 边框, 6dp 外圆角 / 4dp 分段圆角; 无阴影/渐变/ripple.
 */
@Composable
fun AssembleModeSwitch(
    mode: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .width(96.dp)
            .height(48.dp)
            .background(Ep.Panel.copy(alpha = 0.88f), ModeSwitchShape)
            .border(1.dp, Ep.Line, ModeSwitchShape)
            .clip(ModeSwitchShape)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(3.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ModeSwitchSegment(
                label = i18n("选取地块", "Select tiles", "Pilih ubin", "Выберите плитки"),
                selected = mode == 0,
                glyph = ModeGlyph.Select,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onClick = { onSelect(0) }
            )
            ModeSwitchSegment(
                label = i18n("平铺编辑", "Tiling edit", "Edit pemataan", "Редактирование плитки"),
                selected = mode == 1,
                glyph = ModeGlyph.Tiling,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onClick = { onSelect(1) }
            )
        }
    }
}

private val ModeSwitchShape = RoundedCornerShape(6.dp)
private val ModeSwitchSegShape = RoundedCornerShape(4.dp)

/** 单个模式分段: 图标 + 文字; 当前模式高亮纯色底 + 黑字, 点击仅非当前段生效. */
@Composable
private fun ModeSwitchSegment(
    label: String,
    selected: Boolean,
    glyph: ModeGlyph,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .background(
                if (selected) Ep.HighlightSel else Color.Transparent,
                ModeSwitchSegShape
            )
            .epClickable(
                interactionSource = null,
                indication = null,
                enabled = !selected
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ModeGlyphIcon(
                glyph = glyph,
                tint = if (selected) Color.Black else Ep.Sub,
                size = 14.dp
            )
            Text(
                label,
                color = if (selected) Color.Black else Ep.Text,
                fontSize = 9.5.sp,
                lineHeight = 12.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

private enum class ModeGlyph { Select, Tiling, Attr }

/** 自绘扁平图标(24×24 视口, 1.9 描边, 圆头圆角), 不依赖资源 id. */
@Composable
private fun ModeGlyphIcon(glyph: ModeGlyph, tint: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val sw = 1.9f * u
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun off(x: Float, y: Float) = Offset(x * u, y * u)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(tint, off(x1, y1), off(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)
        }
        when (glyph) {
            ModeGlyph.Select -> {
                // 四角选框 + 中央实心地块(选取地块)
                line(4f, 9.6f, 4f, 4f)
                line(4f, 4f, 9.6f, 4f)
                line(14.4f, 4f, 20f, 4f)
                line(20f, 4f, 20f, 9.6f)
                line(4f, 14.4f, 4f, 20f)
                line(4f, 20f, 9.6f, 20f)
                line(14.4f, 20f, 20f, 20f)
                line(20f, 20f, 20f, 14.4f)
                drawRect(
                    tint,
                    topLeft = off(8.6f, 8.6f),
                    size = Size(6.8f * u, 6.8f * u)
                )
            }
            ModeGlyph.Tiling -> {
                // 2×2 拼块网格, 右下角换成斜置铅笔(平铺编辑)
                drawRect(
                    tint,
                    topLeft = off(4f, 4f),
                    size = Size(6.8f * u, 6.8f * u),
                    style = stroke
                )
                drawRect(
                    tint,
                    topLeft = off(13.2f, 4f),
                    size = Size(6.8f * u, 6.8f * u),
                    style = stroke
                )
                drawRect(
                    tint,
                    topLeft = off(4f, 13.2f),
                    size = Size(6.8f * u, 6.8f * u),
                    style = stroke
                )
                val pencil = Path().apply {
                    moveTo(13.8f * u, 18.2f * u)
                    lineTo(18.2f * u, 13.8f * u)
                    lineTo(20.2f * u, 15.8f * u)
                    lineTo(15.8f * u, 20.2f * u)
                    lineTo(13.8f * u, 20.2f * u)
                    close()
                }
                drawPath(pencil, tint, style = stroke)
            }
            ModeGlyph.Attr -> {
                // 吊牌标签 + 挂孔 + 两条属性线(地块属性)
                val tag = Path().apply {
                    moveTo(3.8f * u, 12f * u)
                    lineTo(8.6f * u, 7.2f * u)
                    lineTo(20f * u, 7.2f * u)
                    lineTo(20f * u, 16.8f * u)
                    lineTo(8.6f * u, 16.8f * u)
                    close()
                }
                drawPath(tag, tint, style = stroke)
                drawCircle(tint, radius = 1.25f * u, center = off(10.4f, 12f))
                line(14.2f, 10.2f, 17.4f, 10.2f)
                line(14.2f, 13.8f, 17.4f, 13.8f)
            }
        }
    }
}
