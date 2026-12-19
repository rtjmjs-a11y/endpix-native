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
    val group: String,
)

private const val RW_GROUP_BASE = "基础图层"
private const val RW_GROUP_MAP = "映射设定层"

/** 写死的 RW 图层信息模板列表(只读展示). */
private val RW_LAYER_TEMPLATES: List<RwLayerTemplate> = listOf(
    RwLayerTemplate(
        raw = "Set",
        zh = "映射层",
        desc = "用于自动映射，地图编辑器根据此层生成地面层。属于辅助图层，删除不会对游戏有影响，也不会在游戏中显示。",
        group = RW_GROUP_BASE,
    ),
    RwLayerTemplate(
        raw = "Ground",
        zh = "地面层",
        desc = "地面层。必须存在且必须填满所有地块，否则无法使用地图。不建议使用透明图块，会导致显示异常。",
        group = RW_GROUP_BASE,
    ),
    RwLayerTemplate(
        raw = "Units",
        zh = "单位层",
        desc = "不可见图层，不显示任何图像，只用于生成单位。游戏根据地块属性生成单位。",
        group = RW_GROUP_BASE,
    ),
    RwLayerTemplate(
        raw = "Items",
        zh = "物品层",
        desc = "多功能图层，可以有多个，出现在地面层之上，允许使用透明素材。只有最顶层的资源池属性有效，不在小地图显示。",
        group = RW_GROUP_BASE,
    ),
    RwLayerTemplate(
        raw = "Triggers",
        zh = "对象触发层",
        desc = "不可见图层，用于设置地图参数、执行触发、生成单位。",
        group = RW_GROUP_BASE,
    ),
    RwLayerTemplate(
        raw = "Grounddetails",
        zh = "地面细节层",
        desc = "单位可转换，但其它属性无效；覆盖优先级比 Items 低。",
        group = RW_GROUP_BASE,
    ),
    RwLayerTemplate(
        raw = "PathingOverride",
        zh = "路径覆盖",
        desc = "单位可转换，覆盖地面层的属性，但不显示图像。",
        group = RW_GROUP_BASE,
    ),
    RwLayerTemplate(
        raw = "UnitObjects",
        zh = "单位对象层",
        desc = "刷单位图层。如果只用于放置单位，则任意其它名称都可以。",
        group = RW_GROUP_BASE,
    ),
    RwLayerTemplate(
        raw = "Regions",
        zh = "区域",
        desc = "设定参与映射计算的区域，例如 regions、regions_ground（不填则默认为全部图层）。",
        group = RW_GROUP_MAP,
    ),
    RwLayerTemplate(
        raw = "Input_",
        zh = "输入",
        desc = "设定输入数据，如 input_set（_ 后面填写图层名称）。",
        group = RW_GROUP_MAP,
    ),
    RwLayerTemplate(
        raw = "InputNot_",
        zh = "不输入",
        desc = "反向输入，例子：InputNot_set。",
        group = RW_GROUP_MAP,
    ),
    RwLayerTemplate(
        raw = "Output_",
        zh = "输出",
        desc = "设定输入数据在运算后输出的类型，如 output_Ground 输出到 Ground。",
        group = RW_GROUP_MAP,
    ),
)

private val RW_LAYER_TEMPLATE_GROUPS: List<String> =
    RW_LAYER_TEMPLATES.map { it.group }.distinct()

/**
 * 只读「属性模板」弹窗: 展示 Rusted Warfare 的固定图层属性模板,
 * 可将某一项的 raw 名称应用到当前图层.
 *
 * 扁平 Ep 风格: 全屏遮罩(0.55 黑) + 320dp 居中面板, 点遮罩/返回不关闭, 仅关闭按钮关闭.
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
                        size = 15.5.dp,
                    )
                }
                Text(
                    i18n("RW 图层固定属性（点击「设为图层名」应用到当前图层）"),
                    color = Ep.Sub,
                    fontSize = 8.5.sp,
                    lineHeight = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
                Spacer(Modifier.height(8.dp))

                // 模板列表: 按 group 分组, 屏内滚动
                Column(
                    Modifier.fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    RW_LAYER_TEMPLATE_GROUPS.forEachIndexed { index, group ->
                        Text(
                            i18n(group),
                            color = Ep.Sub,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = if (index == 0) 0.dp else 5.dp),
                        )
                        RW_LAYER_TEMPLATES
                            .filter { it.group == group }
                            .forEach { tpl ->
                                RwLayerTemplateCard(
                                    tpl = tpl,
                                    canApply = canApply,
                                    onApplyName = onApplyName,
                                )
                            }
                    }
                }

                Spacer(Modifier.height(10.dp))
                // 底部: 红色系关闭按钮
                Box(
                    Modifier.fillMaxWidth().height(30.dp)
                        .background(Ep.Danger.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Danger, RoundedCornerShape(4.dp))
                        .epClickable(interactionSource = null, indication = null) { onClose() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        i18n("关闭"),
                        color = Ep.DangerSoft,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/** 单个模板卡片: raw 名 + zh 胶囊 / zh · desc / 右下角「设为图层名」按钮. */
@Composable
private fun RwLayerTemplateCard(
    tpl: RwLayerTemplate,
    canApply: Boolean,
    onApplyName: (String) -> Unit,
) {
    val cardShape = RoundedCornerShape(4.dp)
    Column(
        Modifier.fillMaxWidth()
            .background(Ep.Panel2, cardShape)
            .border(1.dp, Ep.Line, cardShape)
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
                tpl.zh,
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
            "${tpl.zh} · ${tpl.desc}",
            color = Ep.Sub,
            fontSize = 9.sp,
            lineHeight = 13.sp,
            modifier = Modifier.fillMaxWidth(),
        )
        // 第三行: 右下角「设为图层名」按钮(整卡不可点, 避免误触)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            val btnShape = RoundedCornerShape(4.dp)
            val btnBg = if (canApply) Ep.Accent.copy(alpha = 0.16f) else Ep.Disabled.copy(alpha = 0.10f)
            val btnBorder = if (canApply) Ep.Accent else Ep.Line
            val btnText = if (canApply) Ep.Accent else Ep.Sub.copy(alpha = 0.55f)
            Box(
                Modifier.height(24.dp)
                    .background(btnBg, btnShape)
                    .border(1.dp, btnBorder, btnShape)
                    .epClickable(
                        interactionSource = null,
                        indication = null,
                        enabled = canApply,
                    ) { onApplyName(tpl.raw) }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    i18n("设为图层名"),
                    color = btnText,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
