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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 触发器属性内容的一行: key 为 null 表示该行不是 key=value 形式. */
private data class TriggerPropEntry(val key: String?, val value: String)

/**
 * 把触发器属性文本按行拆分(\r\n 或 \n), 每行 trim 后:
 *  - 形如 key=value (按第一个 '=' 拆, key 非空): key/value 两项, value 中的 '=' 原样保留;
 *  - 其余非空行: key=null, value 保留整行原文;
 *  - 空行/全空白: 忽略.
 */
private fun parseTriggerProps(props: String): List<TriggerPropEntry> {
    if (props.isBlank()) return emptyList()
    return props.replace("\r\n", "\n").replace('\r', '\n')
        .split('\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { line ->
            val eq = line.indexOf('=')
            if (eq > 0) {
                val key = line.substring(0, eq).trim()
                if (key.isNotEmpty()) {
                    TriggerPropEntry(key, line.substring(eq + 1).trim())
                } else {
                    TriggerPropEntry(null, line)
                }
            } else {
                TriggerPropEntry(null, line)
            }
        }
}

/**
 * 只读「显示属性」触发器属性内容弹窗.
 * 扁平 Ep 风格: 全屏遮罩(0.55 黑) + 300dp 居中面板, 点遮罩/返回不关闭, 只能点关闭按钮.
 * 不修改任何数据, 仅展示名称/类型与属性内容.
 */
@Composable
fun MapTriggerPropsDialog(obj: MapObjMeta?, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                // 吃点击: 点遮罩不关闭
                .clickable(interactionSource = null, indication = null) { }
        ) {
            Column(
                Modifier.align(Alignment.Center).width(300.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                // 标题行: 标题 + 红色 ✕ 关闭
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        i18n("显示属性"),
                        color = Ep.Text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.weight(1f))
                    EpIcon(
                        36, Ep.DangerSoft,
                        modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) { onClose() }
                            .padding(horizontal = 6.dp),
                        size = 15.5.dp
                    )
                }
                Spacer(Modifier.height(8.dp))

                val meta = obj
                if (meta == null) {
                    // 空状态: 尚未选中触发器
                    Text(
                        i18n("先在地图上点选一个触发器"),
                        color = Ep.Sub,
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp)
                    )
                } else {
                    // 概要卡片: 名称 + 类型
                    val name = meta.name.trim().ifBlank { i18n("未命名") }
                    val type = meta.type.trim().ifBlank { i18n("未设置") }
                    Column(
                        Modifier.fillMaxWidth()
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        SummaryLine(i18n("名称"), name)
                        SummaryLine(i18n("类型"), type)
                    }
                    Spacer(Modifier.height(9.dp))

                    // 属性内容
                    Text(
                        i18n("属性内容"),
                        color = Ep.Sub,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(4.dp))

                    val entries = remember(meta.props) { parseTriggerProps(meta.props) }
                    if (entries.isEmpty()) {
                        Text(
                            i18n("无属性内容"),
                            color = Ep.Sub,
                            fontSize = 9.sp,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                        )
                    } else {
                        val scroll = rememberScrollState()
                        LaunchedEffect(meta.layer, meta.id, meta.props) { scroll.scrollTo(0) }
                        Column(
                            Modifier.fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(scroll),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            entries.forEach { entry ->
                                PropEntryCard(entry)
                            }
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
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        i18n("关闭"),
                        color = Ep.DangerSoft,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            label,
            color = Ep.Sub,
            fontSize = 8.5.sp,
            lineHeight = 14.sp,
            modifier = Modifier.width(40.dp)
        )
        Text(
            value,
            color = Ep.Text,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PropEntryCard(entry: TriggerPropEntry) {
    val shape = RoundedCornerShape(3.dp)
    Column(
        Modifier.fillMaxWidth()
            .background(Ep.Panel2, shape)
            .border(1.dp, Ep.Line, shape)
            .padding(horizontal = 7.dp, vertical = 6.dp)
    ) {
        val key = entry.key
        if (key != null) {
            Text(
                key,
                color = Ep.Accent,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Medium
            )
            if (entry.value.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    entry.value,
                    color = Ep.Text,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }
        } else {
            Text(
                entry.value,
                color = Ep.Text,
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
        }
    }
}
