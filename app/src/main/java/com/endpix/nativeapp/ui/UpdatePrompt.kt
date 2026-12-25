package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 有更新时显示在按钮右上角的绿点(设置按钮/调整设置按钮/更新按钮共用). */
@Composable
fun UpdateDotBadge(modifier: Modifier = Modifier, size: Dp = 8.dp) {
    Box(modifier.size(size)
        .background(Color(0xFF3FB950), RoundedCornerShape(50))
        .border(1.dp, Ep.Bg, RoundedCornerShape(50)))
}

/** 自动检查更新开关(默认开): 进入应用时检查 GitHub Releases, 有更新自动弹提示. */
object UpdatePrefs {
    var autoCheck by mutableStateOf(true)
    var onAutoCheck: (Boolean) -> Unit = {}
}

/** 自动更新提示(全局): MainActivity 检查到新版本时 show, 避免给 MainScreen 加参数. */
object UpdatePromptHub {
    var visible by mutableStateOf(false)
    var tag by mutableStateOf("")
    var current by mutableStateOf("")

    fun show(tag: String, current: String) {
        this.tag = tag
        this.current = current
        visible = true
    }

    fun hide() { visible = false }
}

/** 发现新版本/下载中/已下完的悬浮提示(GitHub 下载, 不走 endpix.com).
 *  不再用全屏遮罩弹窗: 顶部悬浮卡片, 不挡画布操作, 点空白处也不会关闭. */
@Composable
fun UpdatePromptHost() {
    if (!UpdatePromptHub.visible) return
    val ctx = LocalContext.current
    val ready = UpdateHub.readyToInstall
    val busy = UpdateHub.downloading || UpdateHub.checking
    val partial = UpdateHub.pausedPartial
    val downloading = UpdateHub.downloading
    val pct = UpdateHub.progress.coerceIn(0, 100)
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.TopCenter)
                .padding(top = 96.dp, start = 14.dp, end = 14.dp)
                .widthIn(max = 380.dp)
                .epMenuBackground(RoundedCornerShape(6.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                // 吃掉卡片内的点击, 不让它落到底下画布(点卡片空白处不关闭)
                .clickable(interactionSource = null, indication = null) { }
                .padding(12.dp)
        ) {
            Text(
                when {
                    ready -> i18n("更新已下载")
                    downloading -> i18n("正在下载更新")
                    partial -> i18n("更新下载已中断")
                    else -> i18n("发现新版本")
                },
                color = Ep.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(5.dp))
            Text(
                i18n("最新 ${UpdateHub.latestTag.ifBlank { UpdatePromptHub.tag }}（当前 ${UpdatePromptHub.current}）",
                    "Latest ${UpdateHub.latestTag.ifBlank { UpdatePromptHub.tag }} (current ${UpdatePromptHub.current})",
                    "Terbaru ${UpdateHub.latestTag.ifBlank { UpdatePromptHub.tag }} (saat ini ${UpdatePromptHub.current})", "Последний ${UpdateHub.latestTag.ifBlank { UpdatePromptHub.tag }} (текущий ${UpdatePromptHub.current})"),
                color = Ep.Text, fontSize = 10.sp
            )
            Spacer(Modifier.height(3.dp))
            Text(UpdateHub.status, color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 11.sp)
            if (downloading || partial) {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(4.dp)
                    .background(Ep.Panel2, RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth(pct / 100f).height(4.dp)
                        .background(Ep.Accent, RoundedCornerShape(2.dp)))
                }
            }
            Spacer(Modifier.height(9.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.weight(1f).height(30.dp)
                        .background(Ep.Panel2, RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                        .epClickable(interactionSource = null, indication = null) {
                            UpdatePromptHub.hide()
                        },
                    contentAlignment = Alignment.Center
                ) { Text(i18n("稍后"), color = Ep.Text, fontSize = 10.sp) }
                val primaryText = when {
                    ready -> i18n("立即安装")
                    downloading -> i18n("下载中 $pct%", "Downloading $pct%",
                        "Mengunduh $pct%", "Скачивание $pct%")
                    partial -> if (pct > 0) i18n("继续下载 $pct%", "Resume $pct%",
                        "Lanjutkan unduhan $pct%", "Резюме $pct%") else i18n("继续下载")
                    else -> i18n("立即更新")
                }
                Box(
                    Modifier.weight(1.3f).height(30.dp)
                        .background(if (busy && !ready) Ep.Panel2 else Ep.Accent,
                            RoundedCornerShape(4.dp))
                        .epClickable(enabled = !busy || ready) {
                            when {
                                ready -> {
                                    UpdatePromptHub.hide()
                                    UpdateHub.installNow(ctx)
                                }
                                // 不关闭卡片: 直接留在卡片上显示下载进度/速度
                                else -> UpdateHub.downloadAndInstall(ctx)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(primaryText,
                        color = if (busy && !ready) Ep.Sub else Ep.Bg, fontSize = 10.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                i18n("下载状态会被保存；退出应用再回来可继续下载或直接安装"),
                color = Ep.Sub, fontSize = 7.5.sp, lineHeight = 10.sp
            )
        }
    }
}
