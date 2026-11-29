package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 小地图 2.5D 小图标（子 AI 设计，24×24，Y 向下）。
 * 路径与 docs/icons 下的同名 SVG 同源；用 PathParser 直接画，避免额外位图资源。
 */
object MapIcons {
    const val AUTO_ARC = "M19.70 9.20 A8.20 8.20 0 1 1 14.12 4.08"
    const val AUTO_ARROW = "M15.96 4.57 L14.56 2.44 L13.68 5.72 Z"
    const val AUTO_TOP = "M12 6.80 L16.80 9.20 L12 11.60 L7.20 9.20 Z"
    const val AUTO_LEFT = "M7.20 9.20 L12 11.60 L12 15.20 L7.20 12.80 Z"
    const val AUTO_RIGHT = "M12 11.60 L16.80 9.20 L16.80 12.80 L12 15.20 Z"

    const val MAN_PLANE = "M11.18 9.50 L17.30 11.98 L14.82 18.10 L8.70 15.62 Z"
    const val MAN_ARC = "M15.74 21.32 A8.00 8.00 0 0 0 20.52 11.06"
    const val MAN_ARROW = "M19.84 9.18 L18.83 11.68 L22.21 10.44 Z"
    const val MAN_FINGER = "M11.53 4.85 A1.70 1.70 0 0 1 14.85 4.15 L16.01 9.63 A1.70 1.70 0 0 1 12.69 10.33 Z"

    const val DEPTH_TOP = "M12 2.00 L20 4.60 L12 7.20 L4 4.60 Z"
    const val DEPTH_MID = "M12 9.60 L20 12.20 L12 14.80 L4 12.20 Z"
    const val DEPTH_BOT = "M12 17.20 L20 19.80 L12 22.40 L4 19.80 Z"
}

private fun mapPath(d: String): Path = PathParser().parsePathString(d).toPath()

/** kind: 0=自动旋转 1=手动旋转(2.5D) 2=叠层高度 */
@Composable
fun MapIcon(kind: Int, size: Dp = 14.dp, tint: Color = Color.White,
            modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / 24f
        scale(k, pivot = Offset.Zero) {
            val stroke = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (kind) {
                0 -> {
                    drawPath(mapPath(MapIcons.AUTO_ARC), tint, style = stroke)
                    drawPath(mapPath(MapIcons.AUTO_ARROW), tint)
                    drawPath(mapPath(MapIcons.AUTO_TOP), tint)
                    drawPath(mapPath(MapIcons.AUTO_LEFT), tint.copy(alpha = tint.alpha * 0.55f))
                    drawPath(mapPath(MapIcons.AUTO_RIGHT), tint.copy(alpha = tint.alpha * 0.35f))
                }
                1 -> {
                    drawPath(mapPath(MapIcons.MAN_PLANE), tint, style = stroke)
                    drawPath(mapPath(MapIcons.MAN_ARC), tint, style = stroke)
                    drawPath(mapPath(MapIcons.MAN_ARROW), tint)
                    drawPath(mapPath(MapIcons.MAN_FINGER), tint.copy(alpha = tint.alpha * 0.75f))
                }
                else -> {
                    drawPath(mapPath(MapIcons.DEPTH_TOP), tint, style = stroke)
                    drawPath(mapPath(MapIcons.DEPTH_MID), tint, style = stroke)
                    drawPath(mapPath(MapIcons.DEPTH_BOT), tint, style = stroke)
                }
            }
        }
    }
}
