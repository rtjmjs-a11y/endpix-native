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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Rusted Warfare 固定图层属性模板条目. */
data class RwLayerTemplate(
    val raw: String,
    val zh: String,
    val desc: String,
)

/** 写死的 RW 基础图层信息模板列表(只读展示). */
private val RW_LAYER_TEMPLATES: List<RwLayerTemplate> = listOf(
    RwLayerTemplate(
        raw = "Set",
        zh = "映射层",
        desc = "用于自动映射，地图编辑器根据此层生成地面层。属于辅助图层，删除不会对游戏有影响，也不会在游戏中显示。",
    ),
    RwLayerTemplate(
        raw = "Ground",
        zh = "地面层",
        desc = "地面层。必须存在且必须填满所有地块，否则无法使用地图。不建议使用透明图块，会导致显示异常。",
    ),
    RwLayerTemplate(
        raw = "Units",
        zh = "单位层",
        desc = "不可见图层，不显示任何图像，只用于生成单位。游戏根据地块属性生成单位。",
    ),
    RwLayerTemplate(
        raw = "Items",
        zh = "物品层",
        desc = "多功能图层，可以有多个，出现在地面层之上，允许使用透明素材。只有最顶层的资源池属性有效，不在小地图显示。",
    ),
    RwLayerTemplate(
        raw = "Triggers",
        zh = "对象触发层",
        desc = "不可见图层，用于设置地图参数、执行触发、生成单位。",
    ),
    RwLayerTemplate(
        raw = "Grounddetails",
        zh = "地面细节层",
        desc = "单位可转换，但其它属性无效；覆盖优先级比 Items 低。",
    ),
    RwLayerTemplate(
        raw = "PathingOverride",
        zh = "路径覆盖",
        desc = "单位可转换，覆盖地面层的属性，但不显示图像。",
    ),
    RwLayerTemplate(
        raw = "UnitObjects",
        zh = "单位对象层",
        desc = "刷单位图层。如果只用于放置单位，则任意其它名称都可以。",
    ),
)

/**
 * 「属性模板」弹窗: 展示 Rusted Warfare 的基础图层属性模板,
 * 点击卡片可将某一项的 raw 名称应用到当前图层.
 *
 * 扁平 Ep 风格: 全屏遮罩(0.55 黑) + 320dp 居中面板, 点遮罩/返回不关闭, 仅右上角 ✕ 关闭.
 * 点击遮罩与面板空白处都会吃掉点击, 避免落到下层视口.
 */
@Composable
fun MapLayerTemplateDialog(
    canApply: Boolean,
    onApplyName: (String) -> Unit,
    onClose: () -> Unit,
) {
    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val cfg = LocalConfiguration.current
        // 面板高度不超过屏幕安全高度(留出上下边距), 内容区在内部滚动
        val maxPanelH = (cfg.screenHeightDp * 0.92f).dp
        val scroll = rememberScrollState()

        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                // 吃点击: 点遮罩不关闭
                .clickable(interactionSource = null, indication = null) { },
        ) {
            Column(
                Modifier.align(Alignment.Center)
                    .width(320.dp)
                    .heightIn(max = maxPanelH)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    // 面板吃点击: 点空白处不关闭
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp),
            ) {
                // 标题行: 标题 + 红色 ✕ 关闭
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        i18n("属性模板"),
                        color = Ep.Text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.weight(1f))
                    EpIcon(
                        36, Ep.DangerSoft,
                        modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) { onClose() }
                            .padding(horizontal = 6.dp),
                        size = 16.dp,
                    )
                }
                Text(
                    i18n(
                        "点击模板设为当前图层名",
                        "Tap a template to set the layer name",
                        "Ketuk templat untuk mengatur nama lapisan",
                        "Коснитесь шаблона, чтобы установить имя слоя.",
                    ),
                    color = Ep.Sub,
                    fontSize = 8.5.sp,
                    lineHeight = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
                Spacer(Modifier.height(8.dp))

                // 模板列表: 屏内滚动
                Column(
                    Modifier.fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    RW_LAYER_TEMPLATES.forEach { tpl ->
                        RwLayerTemplateCard(
                            tpl = tpl,
                            canApply = canApply,
                            onApplyName = onApplyName,
                        )
                    }
                }
            }
        }
    }
}

/** 单个模板卡片: 整卡可点, raw 名 + zh 胶囊 / zh · desc. */
@Composable
private fun RwLayerTemplateCard(
    tpl: RwLayerTemplate,
    canApply: Boolean,
    onApplyName: (String) -> Unit,
) {
    val cardShape = RoundedCornerShape(4.dp)
    Column(
        Modifier.fillMaxWidth()
            .alpha(if (canApply) 1f else 0.5f)
            .background(Ep.Panel2, cardShape)
            .border(1.dp, Ep.Line, cardShape)
            .epClickable(
                interactionSource = null,
                indication = null,
                enabled = canApply,
            ) { onApplyName(tpl.raw) }
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // 第一行: raw 英文名 + zh 翻译胶囊
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                tpl.raw,
                color = Ep.Text,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.weight(1f))
            val chipShape = RoundedCornerShape(3.dp)
            Text(
                i18n(tpl.zh),
                color = Ep.Accent,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .background(Ep.Accent.copy(alpha = 0.12f), chipShape)
                    .border(1.dp, Ep.Accent.copy(alpha = 0.35f), chipShape)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        // 第二行: zh 中文名 · 完整描述(换行不截断)
        Text(
            "${i18n(tpl.zh)} · ${i18n(tpl.desc)}",
            color = Ep.Sub,
            fontSize = 9.sp,
            lineHeight = 13.sp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
