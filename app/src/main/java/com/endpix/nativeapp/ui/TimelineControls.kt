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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
    fontSize: androidx.compose.ui.unit.TextUnit = 9.5.sp,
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
