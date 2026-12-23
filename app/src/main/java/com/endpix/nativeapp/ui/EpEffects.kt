package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 子菜单/按钮统一的渐变与阴影效果:
 * - 按钮/子菜单正下方有黑色渐变投影(底部最深、向下渐隐到透明);
 * - 叠加轻微 elevation 软阴影, 让投影边缘更柔和;
 * - 按钮底色用纵向三段渐变(顶部微亮 → 本体 → 底部压暗), 保持扁平轮廓但有体积感.
 */
fun Modifier.epSoftShadow(
    shape: Shape = RoundedCornerShape(4.dp),
    elevation: Dp = 6.dp,
    strong: Boolean = false,
): Modifier = this.shadow(
    elevation = elevation,
    shape = shape,
    clip = false,
    ambientColor = Color.Black.copy(alpha = if (strong) 0.88f else 0.72f),
    spotColor = Color.Black.copy(alpha = if (strong) 1f else 0.9f),
)

fun Color.epLighten(amount: Float): Color = Color(
    red = red + (1f - red) * amount,
    green = green + (1f - green) * amount,
    blue = blue + (1f - blue) * amount,
    alpha = alpha,
)

fun Color.epDarken(amount: Float): Color = Color(
    red = red * (1f - amount),
    green = green * (1f - amount),
    blue = blue * (1f - amount),
    alpha = alpha,
)

/**
 * 正下方黑色渐变投影: 把形状轮廓向下平移 offset 后填充纵向渐变,
 * 紧贴元素底边最黑, 向下逐渐透明; 只突出元素下方, 不在四周散开.
 */
fun Modifier.epBottomGradientShadow(
    shape: Shape = RoundedCornerShape(4.dp),
    offset: Dp = 6.dp,
    alpha: Float = 0.72f,
): Modifier = this.drawBehind {
    val off = offset.toPx()
    if (off <= 0f) return@drawBehind
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path()
    when (outline) {
        is Outline.Rounded -> {
            val r = outline.roundRect
            path.addRoundRect(
                RoundRect(
                    left = r.left, top = r.top + off, right = r.right, bottom = r.bottom + off,
                    topLeftCornerRadius = r.topLeftCornerRadius,
                    topRightCornerRadius = r.topRightCornerRadius,
                    bottomRightCornerRadius = r.bottomRightCornerRadius,
                    bottomLeftCornerRadius = r.bottomLeftCornerRadius,
                )
            )
        }
        is Outline.Rectangle -> {
            val r = outline.rect
            path.addRect(
                androidx.compose.ui.geometry.Rect(
                    left = r.left, top = r.top + off, right = r.right, bottom = r.bottom + off
                )
            )
        }
        else -> return@drawBehind
    }
    val brush = Brush.verticalGradient(
        colorStops = arrayOf(
            0f to Color.Black.copy(alpha = alpha),
            0.45f to Color.Black.copy(alpha = alpha * 0.55f),
            1f to Color.Black.copy(alpha = 0f),
        ),
        startY = size.height,
        endY = size.height + off,
    )
    drawPath(path, brush)
}

/** 按钮/条目的纵向渐变底色: 顶部提亮, 本体色, 底部压暗. */
fun epButtonBrush(base: Color): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0f to base.epLighten(0.16f),
        0.48f to base,
        1f to base.epDarken(0.22f),
    )
)

/** 按钮表面: 渐隐软阴影 + 纵向渐变底色(替代单纯 background(base, shape)). */
fun Modifier.epButtonSurface(
    base: Color,
    shape: Shape = RoundedCornerShape(3.dp),
    elevation: Dp = 5.dp,
): Modifier = this
    .epSoftShadow(shape, elevation = elevation + 2.dp)
    .epBottomGradientShadow(shape, offset = elevation + 1.dp, alpha = 0.72f)
    .background(epButtonBrush(base), shape)
