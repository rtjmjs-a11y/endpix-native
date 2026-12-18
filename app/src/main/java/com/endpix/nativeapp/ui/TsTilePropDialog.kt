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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 原版 TSX 地块属性查看弹窗: 列出 <tile> 的 <properties><property name value/>.
 * 扁平 Ep 风格(无阴影/渐变/ripple/内容图标): 全屏遮罩 + 300dp 居中面板,
 * 每张属性卡只显示中文属性名(含值翻译) + 简短含义说明.
 */
@Composable
fun TsTilePropDialog(tileId: Int, props: List<TsTileProp>, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(300.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                // ---- 标题行: 地块属性 #id + 关闭图标 ----
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        i18n("地块属性 #$tileId", "Tile Properties #$tileId", "Properti Ubin #$tileId"),
                        color = Ep.Text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.weight(1f))
                    EpIcon(
                        36, Ep.Sub,
                        modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) { onClose() }
                            .padding(horizontal = 6.dp),
                        size = 15.5.dp
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    i18n(
                        "原版 TSX 地块属性",
                        "Original TSX tile properties",
                        "Properti ubin TSX asli"
                    ),
                    color = Ep.Sub,
                    fontSize = 8.sp,
                    lineHeight = 11.sp
                )
                Spacer(Modifier.height(8.dp))

                if (props.isEmpty()) {
                    // ---- 空状态卡片 ----
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 72.dp)
                            .background(Ep.Panel2, RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                            .padding(horizontal = 12.dp, vertical = 18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            i18n(
                                "该地块没有 TSX 属性",
                                "This tile has no TSX properties",
                                "Ubin ini tidak memiliki properti TSX"
                            ),
                            color = Ep.Sub,
                            fontSize = 9.5.sp
                        )
                    }
                } else {
                    // ---- 属性卡列表(最多 420dp, 纵向滚动) ----
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        for (p in props) {
                            TsTilePropCard(p)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier.fillMaxWidth().height(30.dp)
                        .background(Ep.Accent, RoundedCornerShape(4.dp))
                        .epClickable(interactionSource = null, indication = null) { onClose() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        i18n("关闭", "Close", "Tutup"),
                        color = Ep.Bg,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

/** 极简属性卡: 中文属性名(含值翻译) + 简短含义说明. */
@Composable
private fun TsTilePropCard(p: TsTileProp) {
    val shape = RoundedCornerShape(4.dp)
    Column(
        Modifier.fillMaxWidth()
            .background(Ep.Panel2, shape)
            .border(1.dp, Ep.Line, shape)
            .padding(8.dp)
    ) {
        Text(
            TilePropCatalog.displayName(p.name, p.value),
            color = Ep.Text,
            fontSize = 10.5.sp,
            lineHeight = 13.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            TilePropCatalog.descriptionOf(p.name),
            color = Ep.Sub,
            fontSize = 9.sp,
            lineHeight = 12.5.sp
        )
    }
}
