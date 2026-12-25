package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 世纪工艺品牌标识: 图标 + 两行文本 ("Century Craftsmanship" / "世纪工艺"),
 * 与 endpix 默认个性签名同一套绘制 (drawBrandIconNative in Watermark.kt).
 */
@Composable
fun CenturyBrandLockup(
    modifier: Modifier = Modifier,
    iconSize: Dp = 36.dp,
    alpha: Float = 1f,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(iconSize)) {
            drawBrandIconNative(
                drawContext.canvas.nativeCanvas,
                0f, 0f, size.width, (255 * alpha).toInt().coerceIn(0, 255),
            )
        }
        Column(Modifier.padding(start = 8.dp)) {
            Text(
                "Century Craftsmanship",
                color = Color.White.copy(alpha = alpha),
                fontSize = 14.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                "世纪工艺",
                color = Color.White.copy(alpha = alpha * 0.92f),
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
            )
        }
    }
}
