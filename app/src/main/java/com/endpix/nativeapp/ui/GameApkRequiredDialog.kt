package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 打开地图缺少原版安装包时的提示框: 手动添加安装包 / 重新自动搜索 / 取消. */
@Composable
fun GameApkPromptHost() {
    if (!GameApkPromptHub.visible) return
    val dismiss = {
        GameApkPromptHub.onDismiss?.invoke()
        GameApkPromptHub.hide()
    }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier.width(300.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp)
            ) {
                Text(
                    i18n("需要原版安装包", "Original game APK required", "APK game asli diperlukan", "Требуется оригинальный APK игры"),
                    color = Ep.Danger, fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    GameApkPromptHub.message.ifBlank {
                        i18n(
                            "打开该地图需要原版 Rusted Warfare 安装包来读取地块集。自动搜索未找到可用的安装包，请手动选择安装包，或重新自动搜索。",
                            "Opening this map needs the original Rusted Warfare APK for its tilesets. Automatic search found no usable package. Pick an APK manually, or search again.",
                            "Membuka peta ini memerlukan APK Rusted Warfare asli untuk tileset-nya. Pencarian otomatis tidak menemukan paket yang dapat digunakan. Pilih APK secara manual, atau cari lagi.",
                            "Для открытия этой карты нужен оригинальный APK Rusted Warfare для наборов плиток. Автопоиск не нашёл подходящий пакет. Выберите APK вручную или повторите поиск."
                        )
                    },
                    color = Ep.Text, fontSize = 9.sp, lineHeight = 13.sp
                )
                Spacer(Modifier.height(12.dp))
                GameApkPromptBtn(
                    i18n("手动添加安装包", "Add APK manually", "Tambahkan APK manual", "Добавить APK вручную"),
                    accent = true, modifier = Modifier.fillMaxWidth()
                ) { GameApkPromptHub.onManual?.invoke() }
                Spacer(Modifier.height(6.dp))
                GameApkPromptBtn(
                    i18n("重新自动搜索", "Search automatically again", "Cari otomatis lagi", "Искать автоматически снова"),
                    modifier = Modifier.fillMaxWidth()
                ) { GameApkPromptHub.onRetryAuto?.invoke() }
                Spacer(Modifier.height(6.dp))
                GameApkPromptBtn(
                    i18n("取消", "Cancel", "Batal", "Отмена"),
                    modifier = Modifier.fillMaxWidth()
                ) { dismiss() }
            }
        }
    }
}

@Composable
private fun GameApkPromptBtn(
    label: String,
    accent: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier.height(28.dp)
            .background(if (accent) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (accent) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (accent) Color.Black else Ep.Text,
            fontSize = 9.5.sp,
            fontWeight = if (accent) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1
        )
    }
}
