package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * 关闭画布/地图标签的确认弹窗(两边同一套四个选项)。
 * 画布: 导出项目 / 保留缓存(完整快照) / 取消 / 关闭(删除内容);
 * 地图: 导出 .emap / 保留缓存(只关标签, 文件留在缓存列表) / 取消 / 关闭(删除 .emap)。
 * 独立文件是为了不再往 MainScreen 方法里加代码(已到 JVM 64K 方法大小上限)。
 */
object CloseTabHub {
    var pendingId by mutableIntStateOf(-1)
    var pendingName by mutableStateOf("")
    // true=地图标签
    var mapMode by mutableStateOf(false)
    var close: (Int) -> Unit = {}
    var closeMap: (Int) -> Unit = {}
    var export: () -> Unit = {}
    var keep: (Int) -> Unit = {}
    // 地图专用: 关闭并删除 .emap / 只关标签保留文件 / 导出 .emap
    var mapDelete: ((Int) -> Unit)? = null
    var mapKeep: ((Int) -> Unit)? = null
    var mapExport: ((Int) -> Unit)? = null

    fun request(id: Int, name: String) {
        mapMode = false
        pendingId = id
        pendingName = name
    }

    fun requestMap(id: Int, name: String) {
        mapMode = true
        pendingId = id
        pendingName = name
    }
}

@Composable
fun CloseTabDialogHost() {
    if (CloseTabHub.pendingId < 0) return
    val id = CloseTabHub.pendingId
    Dialog(onDismissRequest = { }) {
        Column(
            Modifier.width(272.dp).epMenuBackground(RoundedCornerShape(6.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(6.dp)).padding(14.dp)
        ) {
            val isMap = CloseTabHub.mapMode
            Text(if (isMap) i18n("关闭地图") else i18n("关闭画布"),
                color = Ep.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                if (isMap)
                    i18n(
                        "「${CloseTabHub.pendingName}」关闭会删除地图文件；可以先导出 .emap，或选「保留缓存」只关标签并保留文件（可随时重新打开）。",
                        "Closing “${CloseTabHub.pendingName}” deletes the map file. Export the .emap first, or use “Keep cache” to close the tab but keep the file (reopen anytime).",
                        "Menutup “${CloseTabHub.pendingName}” menghapus file peta. Ekspor .emap dulu, atau pilih “Simpan cache” untuk menutup tab tapi tetap menyimpan file."
                    , "Закрытие «${CloseTabHub.pendingName}» удаляет файл карты. Сначала экспортируйте .emap или используйте «Сохранить кеш», чтобы закрыть вкладку, но сохранить файл (открыть снова в любое время).")
                else
                    i18n(
                        "「${CloseTabHub.pendingName}」关闭后内容会删除。可以先导出项目，或保留到缓存列表（含全部画布状态与步骤）。",
                        "“${CloseTabHub.pendingName}” will be deleted when closed. Export the project first, or keep it in the cache list (with all canvas state and steps).",
                        "“${CloseTabHub.pendingName}” akan dihapus saat ditutup. Ekspor proyek dulu, atau simpan ke daftar cache (beserta seluruh status kanvas dan langkah)."
                    , "«${CloseTabHub.pendingName}» будет удалено при закрытии. Сначала экспортируйте проект или сохраните его в списке кеша (со всем состоянием холста и шагами)."),
                color = Ep.Sub, fontSize = 9.sp, lineHeight = 13.sp
            )
            Spacer(Modifier.height(12.dp))
            // 四个选项重新排列: 上排 导出 / 保留缓存, 下排 取消 / 关闭(两两等宽)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CloseTabBtn(i18n("导出", "Export", "Ekspor", "Экспорт"), modifier = Modifier.weight(1f)) {
                    CloseTabHub.pendingId = -1
                    if (isMap) CloseTabHub.mapExport?.invoke(id) else CloseTabHub.export()
                }
                CloseTabBtn(i18n("保留缓存", "Keep cache", "Simpan cache", "Сохранить кеш"),
                    accent = true, modifier = Modifier.weight(1f)) {
                    CloseTabHub.pendingId = -1
                    if (isMap) CloseTabHub.mapKeep?.invoke(id) else CloseTabHub.keep(id)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CloseTabBtn(i18n("取消", "Cancel", "Batal", "Отмена"), modifier = Modifier.weight(1f)) {
                    CloseTabHub.pendingId = -1
                }
                CloseTabBtn(i18n("关闭", "Close", "Tutup", "Закрывать"), danger = true, modifier = Modifier.weight(1f)) {
                    CloseTabHub.pendingId = -1
                    if (isMap) CloseTabHub.mapDelete?.invoke(id) else CloseTabHub.close(id)
                }
            }
        }
    }
}

@Composable
private fun CloseTabBtn(
    text: String, accent: Boolean = false, danger: Boolean = false,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    Box(
        modifier.height(30.dp)
            .background(
                when {
                    danger -> Ep.Danger.copy(alpha = 0.16f)
                    accent -> Ep.Accent.copy(alpha = 0.24f)
                    else -> Ep.Panel2
                },
                RoundedCornerShape(4.dp)
            )
            .border(1.dp, when {
                danger -> Ep.Danger
                accent -> Ep.Accent
                else -> Ep.Line
            }, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = when {
                danger -> Ep.DangerSoft
                accent -> Ep.Accent
                else -> Ep.Text
            },
            fontSize = 9.5.sp, maxLines = 1
        )
    }
}
