package com.endpix.nativeapp.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 时间轴按钮组(扁平: 纯色块 + 1dp 描边 + 3dp 圆角, 无阴影/渐变)。
 * 一组按钮共处一条深色底槽里, 视觉上"这几个是一类操作"。
 */
@Composable
fun TlGroupRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .background(Color(0xFF11161C), RoundedCornerShape(4.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * 时间轴主按钮: 上图标 + 下短文字, 触控高度 ≥28dp。
 * 状态: 默认(深灰底) / 选中(蓝色实底, 含义"已开启") / 危险(红描边红字) / 禁用(整体压暗)。
 * 按下时底色轻微提亮(克制, 无水波纹)。
 */
@Composable
fun TlActionButton(
    label: String,
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    danger: Boolean = false,
    height: Dp = 32.dp,
    iconSize: Dp = 15.dp,
    fontSize: TextUnit = 9.5.sp,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val rest = when {
        !enabled -> Ep.Panel2.copy(alpha = 0.5f)
        selected -> Ep.Accent
        danger -> Ep.Danger.copy(alpha = 0.14f)
        else -> Ep.Panel2
    }
    val pressedBg = when {
        !enabled -> rest
        selected -> Ep.Accent.copy(alpha = 0.80f)
        danger -> Ep.Danger.copy(alpha = 0.26f)
        else -> Color(0xFF2E3641)
    }
    val bg by animateColorAsState(if (pressed) pressedBg else rest, label = "tlBtnBg")
    val line = when {
        selected -> Ep.Accent
        danger -> Ep.Danger.copy(alpha = 0.55f)
        else -> Ep.Line
    }
    val fg = when {
        !enabled -> Ep.Sub.copy(alpha = 0.45f)
        selected -> Ep.Bg
        danger -> Ep.DangerSoft
        else -> Ep.Text
    }
    Box(
        modifier
            .height(height)
            .background(bg, RoundedCornerShape(3.dp))
            .border(1.dp, line, RoundedCornerShape(3.dp))
            .epClickable(enabled = enabled, interactionSource = src, indication = null) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            TlIcon(icon, fg, size = iconSize)
            Spacer(Modifier.height(1.dp))
            Text(
                label,
                color = fg,
                fontSize = fontSize,
                lineHeight = (fontSize.value * 1.12f).sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
    }
}

/**
 * 时间轴小图标按钮(图层行的显隐/锁/设置、标题行的翻页/关闭)。
 * 触控区默认 20dp(比旧 16dp 大), 图标 12dp; [tint]/[onTint] 由调用方按所在行底色给色。
 */
@Composable
fun TlToolButton(
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    iconSize: Dp = 12.dp,
    enabled: Boolean = true,
    tint: Color = Ep.Sub,
    onTint: Color = Ep.Text,
    active: Boolean = false,
    background: Color = Color.Transparent,
    borderColor: Color = Color.Transparent,
) {
    Box(
        modifier
            .size(size)
            .background(background, RoundedCornerShape(2.dp))
            .border(1.dp, borderColor, RoundedCornerShape(2.dp))
            .epClickable(enabled = enabled, interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        TlIcon(
            icon,
            when {
                !enabled -> Ep.Sub.copy(alpha = 0.4f)
                active -> onTint
                else -> tint
            },
            size = iconSize,
        )
    }
}

/**
 * m4 主按钮: 大热区(默认 46dp 高)、大图标(20dp)、可读字号(11sp)。
 * [sub] 为第二行小字(可选, 用来说明"作用于当前层"这类限定)。
 */
@Composable
fun TlBigButton(
    label: String,
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    danger: Boolean = false,
    height: Dp = 46.dp,
    iconSize: Dp = 20.dp,
    fontSize: TextUnit = 11.sp,
    sub: String = "",
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val rest = when {
        !enabled -> Ep.Panel2.copy(alpha = 0.45f)
        selected -> Ep.Accent
        danger -> Ep.Danger.copy(alpha = 0.14f)
        else -> Ep.Panel2
    }
    val pressedBg = when {
        !enabled -> rest
        selected -> Ep.Accent.copy(alpha = 0.82f)
        danger -> Ep.Danger.copy(alpha = 0.26f)
        else -> Color(0xFF2E3641)
    }
    val bg by animateColorAsState(if (pressed) pressedBg else rest, label = "tlBigBg")
    val line = when {
        !enabled -> Ep.Line.copy(alpha = 0.5f)
        selected -> Ep.Accent
        danger -> Ep.Danger.copy(alpha = 0.6f)
        else -> Ep.Line
    }
    val fg = when {
        !enabled -> Ep.Sub.copy(alpha = 0.5f)
        selected -> Ep.Bg
        danger -> Ep.DangerSoft
        else -> Ep.Text
    }
    Box(
        modifier
            .height(height)
            .background(bg, RoundedCornerShape(4.dp))
            .border(1.dp, line, RoundedCornerShape(4.dp))
            .epClickable(enabled = enabled, interactionSource = src, indication = null) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            TlIcon(icon, fg, size = iconSize)
            Spacer(Modifier.height(2.dp))
            Text(
                label,
                color = fg,
                fontSize = fontSize,
                lineHeight = (fontSize.value * 1.15f).sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 3.dp),
            )
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    color = if (selected) Ep.Bg.copy(alpha = 0.75f) else Ep.Sub,
                    fontSize = 8.5.sp,
                    lineHeight = 9.5.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }
        }
    }
}

/**
 * m4 工具条文字按钮: 图标(可选) + 文字横排, 高度 40dp, 最小宽度 68dp, 好点好认。
 * 用于可横向滚动的工具条(洋葱/画笔/重排/循环快捷/格子大小...)。
 */
@Composable
fun TlChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int = -1,
    enabled: Boolean = true,
    selected: Boolean = false,
    danger: Boolean = false,
    height: Dp = 40.dp,
    minWidth: Dp = 68.dp,
    fontSize: TextUnit = 11.sp,
    iconSize: Dp = 16.dp,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val rest = when {
        !enabled -> Ep.Panel2.copy(alpha = 0.45f)
        selected -> Ep.Accent
        danger -> Ep.Danger.copy(alpha = 0.14f)
        else -> Ep.Panel2
    }
    val pressedBg = when {
        !enabled -> rest
        selected -> Ep.Accent.copy(alpha = 0.82f)
        danger -> Ep.Danger.copy(alpha = 0.26f)
        else -> Color(0xFF2E3641)
    }
    val bg by animateColorAsState(if (pressed) pressedBg else rest, label = "tlChipBg")
    val line = when {
        !enabled -> Ep.Line.copy(alpha = 0.5f)
        selected -> Ep.Accent
        danger -> Ep.Danger.copy(alpha = 0.6f)
        else -> Ep.Line
    }
    val fg = when {
        !enabled -> Ep.Sub.copy(alpha = 0.5f)
        selected -> Ep.Bg
        danger -> Ep.DangerSoft
        else -> Ep.Text
    }
    Box(
        modifier
            .height(height)
            .defaultMinSize(minWidth = minWidth)
            .background(bg, RoundedCornerShape(4.dp))
            .border(1.dp, line, RoundedCornerShape(4.dp))
            .epClickable(enabled = enabled, interactionSource = src, indication = null) { onClick() }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon >= 0) {
                TlIcon(icon, fg, size = iconSize)
                Spacer(Modifier.width(4.dp))
            }
            Text(
                label,
                color = fg,
                fontSize = fontSize,
                lineHeight = (fontSize.value * 1.15f).sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * m4 数字输入框(循环起/终点):
 * - 数字键盘, 只收数字;
 * - 每次键入立即解析 → clamp 到 [min]..[max] → [onCommit](已 clamp 的值), 越界时框内文本立即改成 clamp 结果;
 * - 空/非法输入不提交, 失焦时回退成当前值(不留下空白框);
 * - 调用方再做二次 clamp(起点 ≤ 终点)时, 回传值与本地提交值不同 → 文本跟着回传值纠正。
 */
@Composable
fun TlNumField(
    value: Int,
    min: Int,
    max: Int,
    onCommit: (Int) -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 50.dp,
    height: Dp = 34.dp,
    fontSize: TextUnit = 13.sp,
) {
    val fm = LocalFocusManager.current
    var text by remember { mutableStateOf(value.toString()) }
    var focused by remember { mutableStateOf(false) }
    var lastCommit by remember { mutableIntStateOf(value) }
    // 调用方把值改了(拖动循环条 / 二次 clamp) → 文本跟过去
    LaunchedEffect(value) {
        if (value != lastCommit) {
            lastCommit = value
            text = value.toString()
        }
    }
    // 失焦: 空/非法输入回退成当前值
    LaunchedEffect(focused) {
        if (!focused) text = value.toString()
    }
    Box(
        modifier
            .width(width)
            .height(height)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (focused) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { raw ->
                val t = raw.filter { ch -> ch.isDigit() }.take(4)
                text = t
                val v = t.toIntOrNull()
                if (v != null) {
                    val c = v.coerceIn(min, max)
                    if (c != v) text = c.toString()   // 越界: 立刻显示 clamp 结果
                    if (c != value) {
                        lastCommit = c
                        onCommit(c)
                    }
                }
            },
            singleLine = true,
            textStyle = TextStyle(
                color = Ep.Text,
                fontSize = fontSize,
                textAlign = TextAlign.Center,
            ),
            cursorBrush = SolidColor(Ep.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            keyboardActions = KeyboardActions(onDone = { fm.clearFocus() }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { st ->
                    focused = st.isFocused
                    if (!st.isFocused) text = value.toString()
                },
        )
    }
}
