package com.endpix.nativeapp.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * 软件声明页(画布设置 / 地图设置共用, 内容完全一致):
 * 版本 + 自动检查更新 + 应用内更新 + 引擎 + 权限 + 免责声明.
 */
@Composable
fun DeclarationCategory(versionName: String) {
    val ctx = LocalContext.current
    var showThanks by remember { mutableStateOf(false) }
    Text(i18n("版本"), color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("endpix", color = Ep.Text, fontSize = 12.sp,
            modifier = Modifier.weight(1f))
        Text(versionName, color = Ep.Accent, fontSize = 11.sp)
    }
    // 自动检查更新: 每次进入应用查 GitHub Releases, 有更新弹提示(可关)
    DecRow(i18n("自动检查更新"), i18n("进入应用时检查新版本并弹提示")) {
        DecToggle(UpdatePrefs.autoCheck) {
            val v = !UpdatePrefs.autoCheck
            UpdatePrefs.autoCheck = v
            UpdatePrefs.onAutoCheck(v)
            if (!v) UpdatePromptHub.hide()
        }
    }
    // 应用内更新: GitHub Releases, 不走 endpix.com
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    UpdateHub.downloading -> i18n("正在下载更新")
                    UpdateHub.readyToInstall -> i18n("更新已下载")
                    UpdateHub.pausedPartial -> i18n("更新下载已中断")
                    UpdateHub.hasUpdate -> i18n("发现新版本 ${UpdateHub.latestTag}",
                        "New version ${UpdateHub.latestTag} found",
                        "Versi baru ${UpdateHub.latestTag} ditemukan")
                    else -> i18n("软件更新")
                },
                color = Ep.Text, fontSize = 12.sp
            )
            Text(
                UpdateHub.status,
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
            if (UpdateHub.downloading ||
                (UpdateHub.pausedPartial && UpdateHub.progress > 0)) {
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(3.dp)
                    .background(Ep.Panel2, RoundedCornerShape(2.dp))) {
                    Box(Modifier
                        .fillMaxWidth((UpdateHub.progress.coerceIn(0, 100)) / 100f)
                        .height(3.dp)
                        .background(Ep.Accent, RoundedCornerShape(2.dp)))
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        val busy = UpdateHub.checking || UpdateHub.downloading
        Box(
            Modifier.height(30.dp)
                .background(
                    if (busy) Ep.Panel2 else Ep.Accent,
                    RoundedCornerShape(4.dp)
                )
                .epClickable(enabled = !busy) {
                    when {
                        UpdateHub.readyToInstall ->
                            UpdateHub.installNow(ctx)
                        UpdateHub.hasUpdate ->
                            UpdateHub.downloadAndInstall(ctx)
                        else -> UpdateHub.check(ctx)
                    }
                }
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                when {
                    UpdateHub.downloading ->
                        "${UpdateHub.progress.coerceAtLeast(0)}%"
                    UpdateHub.readyToInstall -> i18n("立即安装")
                    UpdateHub.pausedPartial -> i18n("继续下载")
                    UpdateHub.hasUpdate -> i18n("下载更新")
                    else -> i18n("检查更新")
                },
                color = if (busy) Ep.Sub else Ep.Bg,
                fontSize = 10.sp
            )
        }
    }
    Text(i18n("引擎"), color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("C++20 / NEON / GLES3", color = Ep.Text, fontSize = 12.sp,
            modifier = Modifier.weight(1f))
        Text("v2", color = Ep.Accent, fontSize = 11.sp)
    }
    Text(i18n("项目链接", "Project link", "Tautan proyek"),
        color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)
        .clickable {
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://github.com/rtjmjs-a11y/endpix-native")))
            } catch (_: Throwable) { }
        },
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(i18n("GitHub 开源项目", "GitHub open-source project", "Proyek sumber terbuka GitHub"),
                color = Ep.Text, fontSize = 12.sp)
            Text("https://github.com/rtjmjs-a11y/endpix-native",
                color = Ep.Accent, fontSize = 8.5.sp, lineHeight = 11.sp)
        }
        Text(i18n("打开", "Open", "Buka"), color = Ep.Accent, fontSize = 10.sp)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)
        .epClickable(interactionSource = null, indication = null) { showThanks = true },
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(i18n("致谢名单", "Credits", "Daftar terima kasih"),
                color = Ep.Text, fontSize = 12.sp)
            Text(i18n("制作者与赞助致谢", "Creator & sponsor thanks", "Pembuat & terima kasih sponsor"),
                color = Ep.Sub, fontSize = 8.5.sp)
        }
        Text(i18n("查看", "View", "Lihat"), color = Ep.Accent, fontSize = 10.sp)
    }
    Text(i18n("权限"), color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold)
    Text(i18n("文件导入/导出使用系统文件选择器（SAF），只在您选择的文件上读写；不申请网络、存储、相机、麦克风等运行时权限。"),
        color = Ep.Sub, fontSize = 9.sp, lineHeight = 13.sp,
        modifier = Modifier.padding(top = 5.dp))
    Spacer(Modifier.height(10.dp))
    Text(i18n("免责声明"), color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold)
    Text(i18n("本应用由非专业开发者借助 AI 辅助工具制作，仅供个人学习使用，不用于任何商业用途。\n本应用按「原样」提供，不做任何保证。因使用本应用造成的任何损失、数据丢失、设备损坏或其他问题，开发者不承担任何责任。\n使用本应用即表示您已阅读并同意以上条款。"),
        color = Ep.Sub, fontSize = 9.sp, lineHeight = 14.sp,
        modifier = Modifier.padding(top = 5.dp))
    if (showThanks) {
        Dialog(onDismissRequest = { showThanks = false },
            // decorFitsSystemWindows=false: 让弹窗遮罩与核辐射特效铺满到状态栏顶部
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            )) {
            // 嵌套 Dialog 的窗口默认被挖孔/状态栏顶下去(顶部性能栏区域盖不到):
            // 显式让窗口布局进挖孔区并全屏铺满, 遮罩与核辐射特效才能盖住顶部性能栏.
            val dlgView = LocalView.current
            SideEffect {
                (dlgView.parent as? DialogWindowProvider)?.window?.let { w ->
                    w.setLayout(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT
                    )
                    w.attributes = w.attributes.apply {
                        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        else
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                    WindowCompat.setDecorFitsSystemWindows(w, false)
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
                .clickable(interactionSource = null, indication = null) { showThanks = false }) {
                Column(
                    Modifier.align(Alignment.Center).width(280.dp)
                        .epMenuBackground(RoundedCornerShape(6.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                        .clickable(interactionSource = null, indication = null) { }
                        .padding(14.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(i18n("致谢名单", "Credits", "Daftar terima kasih"),
                            color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(i18n("制作者：ANE^3(析夜雨)", "Creator: ANE^3(析夜雨)", "Pembuat: ANE^3(析夜雨)"),
                        color = Ep.Text, fontSize = 12.sp, lineHeight = 18.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(i18n("致谢赞助：cost", "Sponsor thanks: cost", "Terima kasih sponsor: cost"),
                        color = Ep.Text, fontSize = 12.sp, lineHeight = 18.sp)
                    Spacer(Modifier.height(14.dp))
                    Box(
                        Modifier.fillMaxWidth().height(30.dp)
                            .background(Ep.Danger.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                            .border(1.dp, Ep.Danger, RoundedCornerShape(4.dp))
                            .epClickable(interactionSource = null, indication = null) {
                                showThanks = false
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(i18n("关闭", "Close", "Tutup"), color = Ep.DangerSoft, fontSize = 10.sp, fontWeight = FontWeight.Medium) }
                }
                // 数码相机受核辐射屏幕特效: 最上层覆盖, 不拦截点击
                CreditsRadiationEffect(Modifier.fillMaxSize())
            }
        }
    }
}



/** 与画布设置 SetRow 同款: 左侧标题+说明, 右侧控件. */
@Composable
private fun DecRow(label: String, sub: String, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label, color = Ep.Text, fontSize = 12.sp)
            if (sub.isNotEmpty()) Text(sub, color = Ep.Sub, fontSize = 9.sp)
        }
        control()
    }
}

/** 与画布设置 SetToggle 同款. */
@Composable
private fun DecToggle(on: Boolean, onToggle: () -> Unit) {
    Box(
        Modifier.size(34.dp, 19.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(10.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(10.dp))
            .epClickable(interactionSource = null, indication = null) { onToggle() }
            .padding(2.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
    ) { Box(Modifier.size(14.dp).background(if (on) Color.Black else Color.White, RoundedCornerShape(7.dp))) }
}
