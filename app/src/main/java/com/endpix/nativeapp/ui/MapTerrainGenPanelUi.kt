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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

private const val TerrainRatioMin = 0.05f
private const val TerrainRatioMax = 0.75f
private val TerrainWarnColor = Color(0xFFFFC107)

/** 地形组合预览项: roleLabel=角色(主地形/水域/深水/山地/沙地/熔岩/次要地形), name=地形类型名, tileId=中心瓦片预览 id. */
data class TerrainGenPreviewItem(
    val roleLabel: String,
    val name: String,
    val tileId: Int,
)

private fun terrainIsPrimary(index: Int, item: TerrainGenPreviewItem): Boolean =
    index == 0 || item.roleLabel.contains("主")

/**
 * 地图编辑器抽屉「RTS 地形生成」内容(由 MapDrawerPanel 提供外框):
 *  - 头部: Accent 竖条 +「地形生成」+ 副标题「RTS 地形 · 根据地图大小自动选择地形组合」+ 关闭;
 *  - 地形组合: terrainItems 直接以 2 列卡片网格展示(不折叠/不下拉):
 *    每卡 36dp 缩略图 + roleLabel 小字(主地形用 Accent, 其余 Sub) + name 主文字; 空时显示引导提示;
 *  - 水域比例滑条 0.05..0.75(复用 SubSlider, 显示百分比);
 *  - 种子行(只读种子框 + 随机); 目标行「图层名 · W×H 格」+ 按 max(W,H) 的地图规模提示(小/中/大型);
 *  - 生成按钮「生成地形…」/ busy「生成中…」/ !canGenerate 禁用; 点击仅打开二次确认(onGenerate).
 *  宽 fillMaxWidth, 高不超过 420dp, 超出内部纵向滚动; 扁平 Ep 风格无阴影/渐变/ripple.
 */
@Composable
fun MapTerrainGenContent(
    terrainItems: List<TerrainGenPreviewItem>,
    waterRatio: Float,
    seed: Long,
    busy: Boolean,
    canGenerate: Boolean,
    layerName: String,
    mapW: Int,
    mapH: Int,
    onWaterRatio: (Float) -> Unit,
    onNewSeed: () -> Unit,
    onGenerate: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(3.dp)
    val normalized = ((waterRatio - TerrainRatioMin) / (TerrainRatioMax - TerrainRatioMin)).coerceIn(0f, 1f)
    val pct = (waterRatio * 100f).roundToInt()
    val layerLabel = layerName.ifBlank { i18n("未指定图层") }
    val genEnabled = canGenerate && !busy
    val maxDim = maxOf(mapW, mapH)

    Column(
        modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .verticalScroll(rememberScrollState())
    ) {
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
                EpIcon(36, Ep.DangerSoft, size = 14.dp)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            i18n("RTS 地形 · 根据地图大小自动选择地形组合"),
            color = Ep.Sub,
            fontSize = 8.5.sp,
            lineHeight = 11.sp
        )
        Spacer(Modifier.height(8.dp))

        // ---- 地形组合标题行 ----
        Row(
            Modifier.fillMaxWidth().height(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                i18n("地形组合"),
                color = Ep.Sub,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.weight(1f))
            if (terrainItems.isNotEmpty()) {
                Text(
                    i18n("${terrainItems.size} 种", "${terrainItems.size} species", "${terrainItems.size} spesies", "${terrainItems.size} виды"),
                    color = Ep.Sub,
                    fontSize = 7.5.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Spacer(Modifier.height(4.dp))

        // ---- 地形组合卡片网格(2 列, 全部直接展示) ----
        if (terrainItems.isEmpty()) {
            Box(
                Modifier.fillMaxWidth()
                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .padding(horizontal = 10.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    i18n("当前图集没有可用的 RTS 地形类型：请先在合并集「平铺编辑」点「自动生成平铺」"),
                    color = Ep.Sub,
                    fontSize = 8.5.sp,
                    lineHeight = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                terrainItems.chunked(2).forEachIndexed { rowIdx, rowItems ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        rowItems.forEachIndexed { colIdx, item ->
                            val index = rowIdx * 2 + colIdx
                            TerrainPreviewCard(
                                item = item,
                                primary = terrainIsPrimary(index, item),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        // ---- 水域比例滑条 ----
        Row(Modifier.fillMaxWidth().height(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n("水域比例（目标占比）"),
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
                onWaterRatio(rounded.coerceIn(TerrainRatioMin, TerrainRatioMax))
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

        // ---- 目标信息行 + 地图规模提示 ----
        Text(
            i18n("目标：$layerLabel · ${mapW}×${mapH} 格", "Target: $layerLabel · ${mapW}×${mapH} grid", "Target: $layerLabel · ${mapW}×${mapH} kisi", "Цель: сетка $layerLabel · ${mapW}×${mapH}"),
            color = Ep.Sub,
            fontSize = 8.5.sp,
            lineHeight = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (mapW > 0 && mapH > 0) {
            Spacer(Modifier.height(3.dp))
            val sizeHint = when {
                maxDim <= 130 -> i18n("小型地图 · 地形组合较精简，尺寸越大组合越丰富")
                maxDim <= 195 -> i18n("中型地图 · 自动包含水域/山地等多种地形")
                else -> i18n("大型地图 · 地形组合更丰富，自动生成过渡")
            }
            Text(
                sizeHint,
                color = Ep.Sub.copy(alpha = 0.85f),
                fontSize = 8.sp,
                lineHeight = 10.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        // ---- 不可生成提示(地形为空时已显示上方空提示, 不重复) ----
        if (!canGenerate && terrainItems.isNotEmpty()) {
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.width(3.dp).height(11.dp)
                        .background(TerrainWarnColor, RoundedCornerShape(1.dp))
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    i18n("当前图层不可编辑或地图尺寸无效，暂时无法生成"),
                    color = TerrainWarnColor,
                    fontSize = 8.5.sp,
                    lineHeight = 11.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        // ---- 生成按钮(仅打开二次确认) ----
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

/** 地形组合预览卡: 36dp 缩略图 + roleLabel 小字 + name 主文字; 主地形卡用 Accent 边与 Accent 角色字. */
@Composable
private fun TerrainPreviewCard(
    item: TerrainGenPreviewItem,
    primary: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(4.dp)
    Row(
        modifier.height(48.dp)
            .background(Ep.Panel2, shape)
            .border(
                1.dp,
                if (primary) Ep.Accent.copy(alpha = 0.55f) else Ep.Line,
                shape
            )
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TilingTileSwatch(item.tileId, 36.dp)
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Text(
                i18n(item.roleLabel),
                color = if (primary) Ep.Accent else Ep.Sub,
                fontSize = 7.sp,
                lineHeight = 9.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                item.name,
                color = Ep.Text,
                fontSize = 9.5.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 地形生成二次确认弹窗: 0.55 黑遮罩 + 居中 300dp 扁平面板(epMenuBackground + 1dp Ep.Line).
 *  - 标题「确认生成地形」; 摘要卡: 全部 terrainItems(roleLabel + 小缩略图 + name, 项多时卡内滚动),
 *    分隔线下列出 水域比例 / 种子 / 目标 图层名（W×H 格）;
 *  - 黄色提醒「将覆盖当前图层地形，可用撤销恢复；会按 RTS 地形自动拼接过渡」;
 *  - 「取消」「确认生成」; busy 时均禁用且确认按钮显示「生成中…」, 遮罩/返回键不可关闭.
 */
@Composable
fun MapTerrainConfirmDialog(
    terrainItems: List<TerrainGenPreviewItem>,
    waterRatio: Float,
    seed: Long,
    mapW: Int,
    mapH: Int,
    layerName: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val pct = (waterRatio * 100f).roundToInt()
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

                // 摘要卡: 地形组合 + 参数
                Column(
                    Modifier.fillMaxWidth()
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                        .padding(horizontal = 9.dp, vertical = 8.dp)
                ) {
                    Text(
                        i18n("本次生成的地形组合"),
                        color = Ep.Sub,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false
                    )
                    Spacer(Modifier.height(4.dp))
                    if (terrainItems.isEmpty()) {
                        Text(
                            i18n("当前图集没有可用的 RTS 地形类型"),
                            color = Ep.Sub,
                            fontSize = 8.5.sp,
                            lineHeight = 11.sp
                        )
                    } else {
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 210.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            terrainItems.forEachIndexed { index, item ->
                                TerrainSummaryTerrainRow(
                                    item = item,
                                    primary = terrainIsPrimary(index, item)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(
                        Modifier.fillMaxWidth().height(1.dp)
                            .background(Ep.Line.copy(alpha = 0.7f))
                    )
                    Spacer(Modifier.height(5.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TerrainSummaryRow(label = i18n("水域比例"), value = "$pct%")
                        TerrainSummaryRow(label = i18n("种子"), value = "$seed")
                        TerrainSummaryRow(
                            label = i18n("目标"),
                            value = i18n("$layerLabel（${mapW}×${mapH} 格）", "$layerLabel (${mapW}×${mapH} grid)", "$layerLabel (kotak ${mapW}×${mapH})", "$layerLabel (сетка ${mapW}×${mapH})")
                        )
                    }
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
                        i18n("将覆盖当前图层地形，可用撤销恢复；会按 RTS 地形自动拼接过渡"),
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

/** 摘要卡中的地形行: roleLabel + 20dp 缩略图 + name. */
@Composable
private fun TerrainSummaryTerrainRow(
    item: TerrainGenPreviewItem,
    primary: Boolean,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            i18n(item.roleLabel),
            color = if (primary) Ep.Accent else Ep.Sub,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(52.dp),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        TilingTileSwatch(item.tileId, 20.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            item.name,
            color = Ep.Text,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** 摘要卡中的参数行: 固定宽标签 + 值. */
@Composable
private fun TerrainSummaryRow(
    label: String,
    value: String,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = Ep.Sub,
            fontSize = 9.sp,
            modifier = Modifier.width(56.dp),
            maxLines = 1,
            softWrap = false
        )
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

/** 弹窗扁平按钮: 主按钮 Ep.Accent 底 Ep.Bg 字, 次按钮 Ep.Panel2 底 Ep.Text; 禁用 Panel2 + Ep.Sub. */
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
