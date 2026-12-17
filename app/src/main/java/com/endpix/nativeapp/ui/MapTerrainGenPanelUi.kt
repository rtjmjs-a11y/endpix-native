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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

private const val TerrainRatioMin = 0.05f
private const val TerrainRatioMax = 0.75f
private val TerrainWarnColor = Color(0xFFFFC107)

/**
 * 地图编辑器抽屉「地形生成」内容(由 MapDrawerPanel 提供外框):
 *  - 头部: 标题「地形生成」+ 副标题 + 右侧关闭;
 *  - 两个地块选择槽(主地块 A / 次地块 B, 44dp 缩略图: 已选 TilingTileSwatch + Ep.Accent 边框,
 *    未选虚线占位 + 「点选地块」), 点整个槽回调 onPickA / onPickB;
 *  - 次地块比例滑条 0.05..0.75(复用 SubSlider, 右侧显示百分比);
 *  - 种子行: 只读种子框 + 「随机」按钮;
 *  - 信息行「目标：图层名 · W×H 格」; !canGenerate 时显示提示
 *    (A/B 未选或相同 →「请选择两个不同的地块」, 否则提示图层/尺寸不可用);
 *  - 底部主按钮「生成地形…」/ busy「生成中…」, 点击仅回调 onGenerate(由父级弹二次确认).
 *  整体宽度 fillMaxWidth(抽屉内约 280dp), 高度约 290dp, 扁平 Ep 风格无阴影/渐变/ripple.
 */
@Composable
fun MapTerrainGenContent(
    tileA: Int,
    tileB: Int,
    ratio: Float,
    seed: Long,
    busy: Boolean,
    canGenerate: Boolean,
    layerName: String,
    mapW: Int,
    mapH: Int,
    onPickA: () -> Unit,
    onPickB: () -> Unit,
    onRatio: (Float) -> Unit,
    onNewSeed: () -> Unit,
    onGenerate: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(3.dp)
    val normalized = ((ratio - TerrainRatioMin) / (TerrainRatioMax - TerrainRatioMin)).coerceIn(0f, 1f)
    val pct = (ratio * 100f).roundToInt()
    val invalidPair = tileA <= 0 || tileB <= 0 || tileA == tileB
    val layerLabel = layerName.ifBlank { i18n("未指定图层") }
    val genEnabled = canGenerate && !busy

    Column(modifier.fillMaxWidth()) {
        // ---- 头部: 强调条 + 标题 + 关闭 ----
        Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(3.dp).height(14.dp)
                    .background(Ep.Accent, RoundedCornerShape(1.dp))
            )
            Spacer(Modifier.width(6.dp))
            Text(
                i18n("地形生成"),
                color = Ep.Text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(24.dp)
                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .epClickable(interactionSource = null, indication = null) { onClose() },
                contentAlignment = Alignment.Center
            ) {
                EpIcon(36, Ep.Sub, size = 14.dp)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            i18n("用两个地块生成 RTS 地形（后续支持多地块混合）"),
            color = Ep.Sub,
            fontSize = 8.5.sp,
            lineHeight = 11.sp
        )
        Spacer(Modifier.height(8.dp))

        // ---- 主/次地块选择槽 ----
        Row(
            Modifier.fillMaxWidth().height(84.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TerrainTileSlot(
                title = i18n("主地块 A"),
                tileId = tileA,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onPick = onPickA
            )
            TerrainTileSlot(
                title = i18n("次地块 B"),
                tileId = tileB,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onPick = onPickB
            )
        }
        Spacer(Modifier.height(8.dp))

        // ---- 次地块比例滑条 ----
        Row(Modifier.fillMaxWidth().height(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n("次地块比例（目标占比）"),
                color = Ep.Text,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.weight(1f))
            Text(
                i18n("5% – 75%"),
                color = Ep.Sub,
                fontSize = 7.5.sp,
                maxLines = 1,
                softWrap = false
            )
        }
        SubSlider(
            label = i18n("比例"),
            value = normalized,
            valueText = "$pct%",
            onChange = { t ->
                val raw = TerrainRatioMin + t * (TerrainRatioMax - TerrainRatioMin)
                val rounded = (raw * 100f).roundToInt() / 100f
                onRatio(rounded.coerceIn(TerrainRatioMin, TerrainRatioMax))
            },
            gestureKey = TerrainRatioMin to TerrainRatioMax,
            track = {
                val cr = 2.dp.toPx()
                drawRoundRect(
                    color = Ep.Panel2,
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = CornerRadius(cr, cr)
                )
                val fw = size.width * normalized
                if (fw > 0f) {
                    drawRoundRect(
                        color = Ep.Accent,
                        topLeft = Offset.Zero,
                        size = Size(fw, size.height),
                        cornerRadius = CornerRadius(cr, cr)
                    )
                }
                drawRoundRect(
                    color = Ep.Line,
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = CornerRadius(cr, cr),
                    style = Stroke(1.dp.toPx())
                )
            }
        )
        Spacer(Modifier.height(6.dp))

        // ---- 种子行 ----
        Row(
            Modifier.fillMaxWidth().height(26.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("种子"),
                color = Ep.Sub,
                fontSize = 9.sp,
                modifier = Modifier.width(28.dp),
                maxLines = 1,
                softWrap = false
            )
            Box(
                Modifier.weight(1f).height(26.dp)
                    .background(Ep.Panel2, shape)
                    .border(1.dp, Ep.Line, shape)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    "$seed",
                    color = Ep.Text,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.height(26.dp)
                    .background(Ep.Panel2, shape)
                    .border(1.dp, Ep.Line, shape)
                    .epClickable(interactionSource = null, indication = null) { onNewSeed() }
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    i18n("随机"),
                    color = Ep.Text,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        // ---- 目标信息行 ----
        Text(
            i18n("目标：$layerLabel · ${mapW}×${mapH} 格"),
            color = Ep.Sub,
            fontSize = 8.5.sp,
            lineHeight = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        // ---- 不可生成提示 ----
        if (!canGenerate) {
            Spacer(Modifier.height(5.dp))
            val prompt = if (invalidPair) {
                i18n("请选择两个不同的地块")
            } else {
                i18n("当前图层不可编辑或地图尺寸无效，暂时无法生成")
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.width(3.dp).height(11.dp)
                        .background(TerrainWarnColor, RoundedCornerShape(1.dp))
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    prompt,
                    color = TerrainWarnColor,
                    fontSize = 8.5.sp,
                    lineHeight = 11.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        // ---- 生成按钮(仅打开二次确认, 不直接生成) ----
        Box(
            Modifier.fillMaxWidth().height(34.dp)
                .background(if (genEnabled) Ep.Accent else Ep.Panel2, RoundedCornerShape(4.dp))
                .border(
                    1.dp,
                    if (genEnabled) Ep.Accent else Ep.Line,
                    RoundedCornerShape(4.dp)
                )
                .epClickable(
                    enabled = genEnabled,
                    interactionSource = null,
                    indication = null
                ) { onGenerate() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (busy) i18n("生成中…") else i18n("生成地形…"),
                color = if (genEnabled) Ep.Bg else Ep.Sub,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/** 地块选择槽: 整槽可点; 已选显示 44dp 缩略图 + #id + Accent 边框, 未选显示虚线占位 + 点选地块. */
@Composable
private fun TerrainTileSlot(
    title: String,
    tileId: Int,
    modifier: Modifier = Modifier,
    onPick: () -> Unit,
) {
    val selected = tileId > 0
    val shape = RoundedCornerShape(5.dp)
    Column(
        modifier
            .background(
                if (selected) Ep.Panel2 else Ep.Panel.copy(alpha = 0.55f),
                shape
            )
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onPick() }
            .padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                Modifier.size(5.dp)
                    .background(
                        if (selected) Ep.Accent else Ep.Sub.copy(alpha = 0.65f),
                        CircleShape
                    )
            )
            Text(
                title,
                color = if (selected) Ep.Accent else Ep.Sub,
                fontSize = 8.sp,
                lineHeight = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
        Spacer(Modifier.height(4.dp))
        if (selected) {
            TilingTileSwatch(tileId, 44.dp)
        } else {
            TerrainEmptySwatch(44.dp)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            if (selected) "#$tileId" else i18n("点选地块"),
            color = if (selected) Ep.Text else Ep.Sub,
            fontSize = 8.5.sp,
            lineHeight = 10.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** 未选地块占位: 44dp 虚线圆角框 + 中央加号(扁平 Canvas, 不依赖资源). */
@Composable
private fun TerrainEmptySwatch(size: Dp) {
    Canvas(Modifier.size(size)) {
        val inset = 0.5.dp.toPx()
        val cr = 4.dp.toPx()
        val w = this.size.width - inset * 2f
        val h = this.size.height - inset * 2f
        drawRoundRect(
            color = Ep.Panel,
            topLeft = Offset(inset, inset),
            size = Size(w, h),
            cornerRadius = CornerRadius(cr, cr)
        )
        drawRoundRect(
            color = Ep.Sub.copy(alpha = 0.75f),
            topLeft = Offset(inset, inset),
            size = Size(w, h),
            cornerRadius = CornerRadius(cr, cr),
            style = Stroke(
                width = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(4.dp.toPx(), 3.dp.toPx()), 0f
                )
            )
        )
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val arm = 6.dp.toPx()
        val sw = 1.6.dp.toPx()
        drawLine(Ep.Sub, Offset(cx - arm, cy), Offset(cx + arm, cy), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(Ep.Sub, Offset(cx, cy - arm), Offset(cx, cy + arm), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

/**
 * 地形生成二次确认弹窗: 0.55 黑遮罩 + 居中 300dp 扁平面板(epMenuBackground + 1dp Ep.Line).
 *  - 标题「确认生成地形」; 摘要卡: 主地块 #A(含 18dp 缩略图) / 次地块 #B / 比例 / 种子 / 目标图层与尺寸;
 *  - 黄色提醒条「将覆盖当前图层地形，可用撤销恢复」;
 *  - 「取消」「确认生成」; busy 时按钮禁用且确认按钮显示「生成中…」, 遮罩/返回键不可关闭.
 */
@Composable
fun MapTerrainConfirmDialog(
    tileA: Int,
    tileB: Int,
    ratio: Float,
    seed: Long,
    mapW: Int,
    mapH: Int,
    layerName: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val pct = (ratio * 100f).roundToInt()
    val layerLabel = layerName.ifBlank { i18n("未指定图层") }
    Dialog(
        onDismissRequest = { if (!busy) onCancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(
                    interactionSource = null,
                    indication = null,
                    enabled = !busy
                ) { onCancel() },
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier.width(300.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                // 标题
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.width(3.dp).height(14.dp)
                            .background(Ep.Accent, RoundedCornerShape(1.dp))
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        i18n("确认生成地形"),
                        color = Ep.Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Spacer(Modifier.height(8.dp))

                // 摘要卡
                Column(
                    Modifier.fillMaxWidth()
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                        .padding(horizontal = 9.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TerrainSummaryRow(
                        label = i18n("主地块"),
                        value = "#$tileA",
                        swatchId = tileA
                    )
                    TerrainSummaryRow(
                        label = i18n("次地块"),
                        value = "#$tileB",
                        swatchId = tileB
                    )
                    TerrainSummaryRow(
                        label = i18n("次地块比例"),
                        value = "$pct%"
                    )
                    TerrainSummaryRow(
                        label = i18n("种子"),
                        value = "$seed"
                    )
                    TerrainSummaryRow(
                        label = i18n("目标"),
                        value = i18n("$layerLabel（${mapW}×${mapH} 格）")
                    )
                }
                Spacer(Modifier.height(8.dp))

                // 黄色覆盖提醒
                Row(
                    Modifier.fillMaxWidth()
                        .background(TerrainWarnColor.copy(alpha = 0.10f), RoundedCornerShape(4.dp))
                        .border(1.dp, TerrainWarnColor.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        Modifier.padding(top = 1.dp)
                            .width(3.dp).height(11.dp)
                            .background(TerrainWarnColor, RoundedCornerShape(1.dp))
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        i18n("将覆盖当前图层地形，可用撤销恢复"),
                        color = TerrainWarnColor,
                        fontSize = 8.5.sp,
                        lineHeight = 11.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))

                // 按钮行
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    TerrainDialogBtn(
                        label = i18n("取消"),
                        primary = false,
                        enabled = !busy
                    ) { onCancel() }
                    Spacer(Modifier.width(6.dp))
                    TerrainDialogBtn(
                        label = if (busy) i18n("生成中…") else i18n("确认生成"),
                        primary = true,
                        enabled = !busy
                    ) { onConfirm() }
                }
            }
        }
    }
}

/** 确认弹窗摘要行: 标签 + 可选小缩略图 + 值. */
@Composable
private fun TerrainSummaryRow(
    label: String,
    value: String,
    swatchId: Int = 0,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = Ep.Sub,
            fontSize = 9.sp,
            modifier = Modifier.width(62.dp),
            maxLines = 1,
            softWrap = false
        )
        if (swatchId > 0) {
            TilingTileSwatch(swatchId, 18.dp)
            Spacer(Modifier.width(5.dp))
        }
        Text(
            value,
            color = Ep.Text,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** 弹窗扁平按钮: 主按钮 Ep.Accent 底 Ep.Bg 字, 次按钮 Ep.Panel2 底 Ep.Text; 禁用 Panel2+Ep.Sub. */
@Composable
private fun TerrainDialogBtn(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(3.dp)
    val bg = when {
        !enabled -> Ep.Panel2
        primary -> Ep.Accent
        else -> Ep.Panel2
    }
    val fg = when {
        !enabled -> Ep.Sub
        primary -> Ep.Bg
        else -> Ep.Text
    }
    val edge = when {
        !enabled -> Ep.Line
        primary -> Ep.Accent
        else -> Ep.Line
    }
    Box(
        Modifier.height(28.dp)
            .background(bg, shape)
            .border(1.dp, edge, shape)
            .epClickable(
                enabled = enabled,
                interactionSource = null,
                indication = null
            ) { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = fg,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}
