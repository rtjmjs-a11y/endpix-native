package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val EP_SHADOW_RADIUS = 4.5.dp
private val EP_SHADOW_DY = 2.16.dp

/**
 * 子菜单/按钮外部柔和黑色投影(只画在元素外部下方; 不做内部渐变/内阴影):
 * 多层外扩轮廓叠加模拟高斯渐隐, 整体略向下偏移, 尺寸保持克制.
 */
fun Modifier.epSoftShadow(
    shape: Shape = RoundedCornerShape(4.dp),
    elevation: Dp = 6.dp,
    strong: Boolean = false,
): Modifier = this.drawBehind {
    // 所有 UI(按钮/工具栏/标签栏/子菜单/面板)统一使用与工具栏相同的阴影长度
    val radius = EP_SHADOW_RADIUS.toPx()
    val dy = EP_SHADOW_DY.toPx()
    val maxAlpha = if (strong) 0.70f else 0.58f
    if (elevation <= 0.dp) return@drawBehind
    val outline = shape.createOutline(size, layoutDirection, this)
    val n = 12
    // 逐层外扩轮廓, 用望远镜式 alpha 叠加逼近 C(t)=maxAlpha*(1-t)^2 的平滑衰减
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
                        topLeftCornerRadius = CornerRadius(
                            (r.topLeftCornerRadius.x + spread).coerceAtLeast(0f),
                            (r.topLeftCornerRadius.y + spread).coerceAtLeast(0f)),
                        topRightCornerRadius = CornerRadius(
                            (r.topRightCornerRadius.x + spread).coerceAtLeast(0f),
                            (r.topRightCornerRadius.y + spread).coerceAtLeast(0f)),
                        bottomRightCornerRadius = CornerRadius(
                            (r.bottomRightCornerRadius.x + spread).coerceAtLeast(0f),
                            (r.bottomRightCornerRadius.y + spread).coerceAtLeast(0f)),
                        bottomLeftCornerRadius = CornerRadius(
                            (r.bottomLeftCornerRadius.x + spread).coerceAtLeast(0f),
                            (r.bottomLeftCornerRadius.y + spread).coerceAtLeast(0f)),
                    )
                )
            }
            is Outline.Rectangle -> {
                val r = outline.rect
                path.addRect(
                    Rect(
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

/**
 * 按钮表面: 可选外部柔和投影 + 纯色底(无内部阴影/渐变).
 * elevation <= 0 时不画阴影, 用于子菜单/面板内部条目, 避免面板内出现内阴影.
 */
fun Modifier.epButtonSurface(
    base: Color,
    shape: Shape = RoundedCornerShape(3.dp),
    elevation: Dp = 5.dp,
): Modifier {
    val shadowed = if (elevation > 0.dp) epSoftShadow(shape, elevation = elevation + 4.dp) else this
    return shadowed.background(base, shape)
}
