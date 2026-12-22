package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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

/**
 * 地图「中心地块类型」显示/管理面板:
 *  - 列出已保存的中心地块类型(名称 + 合并的地块缩略图 + 块数), 点行切换当前类型
 *  - 右侧「+ 新建」创建新类型, 最右 ✕ 关闭面板
 */
@Composable
fun MapCenterPanel(
    centerTypes: List<CenterType>,
    selectedCenterId: Int,
    onSelect: (Int) -> Unit,
    onNew: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(252.dp).heightIn(max = 360.dp)
            .epMenuBackground(RoundedCornerShape(6.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
            .epClickable(interactionSource = null, indication = null) { }
            .verticalScroll(rememberScrollState())
            .padding(8.dp)
    ) {
        // ---- 标题行: 标题 + 「+ 新建」 + 关闭 ----
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(i18n("中心地块"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.height(30.dp)
                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                    .epClickable(interactionSource = null, indication = null) { onNew() }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    i18n("+ 新建"), color = Ep.Text, fontSize = 9.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false
                )
            }
            Spacer(Modifier.width(4.dp))
            EpIcon(36, Ep.DangerSoft, modifier = Modifier
                .epClickable(interactionSource = null, indication = null) { onClose() }
                .padding(horizontal = 5.dp), size = 12.dp)
        }
        Spacer(Modifier.height(4.dp))

        // ---- 提示小字 ----
        Text(
            i18n("点行选择当前中心地块；点「+ 新建」后在合并集多选地块再点底部「保存类型」"),
            color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp
        )
        Spacer(Modifier.height(5.dp))

        // ---- 类型列表 / 空态 ----
        if (centerTypes.isEmpty()) {
            Text(
                i18n("还没有中心地块：点「+ 新建」，在合并集点选多个地块后点底部「保存类型」创建"),
                color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (ct in centerTypes) {
                    MapCenterTypeRow(
                        ct = ct,
                        selected = ct.id == selectedCenterId,
                        onSelect = { onSelect(ct.id) }
                    )
                }
            }
        }
    }
}

// 中心地块类型行: 类型名 + 最多 6 个地块缩略图(+N) + 总块数; 点行选择当前中心地块类型
@Composable
private fun MapCenterTypeRow(
    ct: CenterType,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val fgSelected = Color.Black
    Row(
        Modifier.fillMaxWidth().height(36.dp)
            .background(
                if (selected) Ep.HighlightSel else Ep.Panel2,
                RoundedCornerShape(3.dp)
            )
            .border(
                1.dp,
                if (selected) Ep.HighlightSel else Ep.Line,
                RoundedCornerShape(3.dp)
            )
            .epClickable(interactionSource = null, indication = null) { onSelect() }
            .padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            ct.name.ifBlank { i18n("类型${ct.id}", "Type${ct.id}", "Ketik${ct.id}", "Введите${ct.id}") },
            color = if (selected) fgSelected else Ep.Text,
            fontSize = 9.5.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 72.dp)
        )
        Spacer(Modifier.width(5.dp))
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (tid in ct.tileIds.take(6)) TilingTileSwatch(tid, 20.dp)
            if (ct.tileIds.size > 6) {
                Text(
                    "+${ct.tileIds.size - 6}",
                    color = if (selected) Color.Black.copy(alpha = 0.7f) else Ep.Sub,
                    fontSize = 8.sp, maxLines = 1, softWrap = false
                )
            }
        }
        Spacer(Modifier.width(5.dp))
        Text(
            i18n("${ct.tileIds.size} 块", "${ct.tileIds.size} blocks", "${ct.tileIds.size} blok", "${ct.tileIds.size} блоков"),
            color = if (selected) Color.Black.copy(alpha = 0.7f) else Ep.Sub,
            fontSize = 8.sp, maxLines = 1, softWrap = false
        )
    }
}
