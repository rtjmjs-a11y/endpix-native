package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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
 * - 标准 UI 下方柔和黑色投影(多层轮廓叠加模拟高斯渐隐, 向下偏移, 可见于任何画布背景);
 * - 按钮底色用纵向三段渐变(顶部微亮 → 本体 → 底部压暗), 保持扁平轮廓但有体积感.
 */
fun Modifier.epSoftShadow(
    shape: Shape = RoundedCornerShape(4.dp),
    elevation: Dp = 6.dp,
    strong: Boolean = false,
): Modifier = this.drawBehind {
    // 用 elevation 推出投影半径和向下偏移: 按钮小、面板大, 光从上方来
    val radius = elevation.toPx() * 0.78f
    val dy = elevation.toPx() * 0.36f
    val maxAlpha = if (strong) 0.82f else 0.68f
    if (radius <= 0f) return@drawBehind
    val outline = shape.createOutline(size, layoutDirection, this)
    val n = 12
    // 逐层外扩轮廓, 用望远镜式 alpha 叠加出 C(t)=maxAlpha*(1-t)^2 的平滑衰减
    for (k in n downTo 1) {
        val tPrev = (k - 1).toFloat() / n
        val tCur = k.toFloat() / n
        val cPrev = maxAlpha * (1f - tPrev) * (1f - tPrev)
        val cCur = maxAlpha * (1f - tCur) * (1f - tCur)
        val a = (1f - (1f - cPrev) / (1f - cCur)).coerceIn(0f, 1f)
        if (a <= 0.0005f) continue
        val spread = radius * tCur
        val path = Path()
        when (outline) {
            is Outline.Rounded -> {
                val r = outline.roundRect
                path.addRoundRect(
                    RoundRect(
                        left = r.left - spread, top = r.top - spread + dy,
                        right = r.right + spread, bottom = r.bottom + spread + dy,
                        topLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(
                            (r.topLeftCornerRadius.x + spread).coerceAtLeast(0f),
                            (r.topLeftCornerRadius.y + spread).coerceAtLeast(0f)),
                        topRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(
                            (r.topRightCornerRadius.x + spread).coerceAtLeast(0f),
                            (r.topRightCornerRadius.y + spread).coerceAtLeast(0f)),
                        bottomRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(
                            (r.bottomRightCornerRadius.x + spread).coerceAtLeast(0f),
                            (r.bottomRightCornerRadius.y + spread).coerceAtLeast(0f)),
                        bottomLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(
                            (r.bottomLeftCornerRadius.x + spread).coerceAtLeast(0f),
                            (r.bottomLeftCornerRadius.y + spread).coerceAtLeast(0f)),
                    )
                )
            }
            is Outline.Rectangle -> {
                val r = outline.rect
                path.addRect(
                    androidx.compose.ui.geometry.Rect(
                        left = r.left - spread, top = r.top - spread + dy,
                        right = r.right + spread, bottom = r.bottom + spread + dy
                    )
                )
            }
            else -> return@drawBehind
        }
        drawPath(path, Color.Black, alpha = a)
    }
}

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
    .epSoftShadow(shape, elevation = elevation + 4.dp)
    .background(epButtonBrush(base), shape)
