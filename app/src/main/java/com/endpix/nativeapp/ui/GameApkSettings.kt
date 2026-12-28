package com.endpix.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/**
 * 设置 →「游戏安装包」分类: 原版 Rusted Warfare 安装包样品的当前状态,
 * 自动搜索安装包 / 手动添加安装包, 以及最近一次操作结果.
 * 画布调整设置与地图调整设置共用.
 */
@Composable
internal fun GameApkSettingsCategory() {
    val ctx = LocalContext.current
    val hub = GameApkSampleHub
    val sample = remember(hub.rev) {
        try { GameApkCache.latest(ctx) } catch (_: Throwable) { null }
    }
    Text(
        i18n("原版游戏安装包", "Original game APK", "APK game asli", "Оригинальный APK игры"),
        color = Color(0xFF8CA6D9), fontSize = 9.5.sp, fontWeight = FontWeight.Bold
    )
    Text(
        i18n(
            "打开地图时用于读取原版地块集（TSX/PNG）。打开地图会自动搜索安装包；未找到时请在这里自动搜索或手动添加。",
            "Used to read the original game tilesets (TSX/PNG) when opening maps. Opening a map searches automatically; if nothing is found, search or add the APK here.",
            "Digunakan untuk membaca tileset game asli (TSX/PNG) saat membuka peta. Membuka peta akan mencari otomatis; jika tidak ditemukan, cari atau tambahkan APK di sini.",
            "Используется для чтения оригинальных наборов плиток (TSX/PNG) при открытии карт. При открытии карты выполняется автопоиск; если ничего не найдено, найдите или добавьте APK здесь."
        ),
        color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp,
        modifier = Modifier.padding(top = 4.dp)
    )
    Spacer(Modifier.height(8.dp))

    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                i18n("当前样品", "Current sample", "Sampel saat ini", "Текущий образец"),
                color = Ep.Text, fontSize = 12.sp
            )
            val sizeTxt = sample?.let { f ->
                String.format(Locale.US, "%.1f MB", f.length() / 1048576.0)
            }
            Text(
                if (sample != null)
                    i18n("已添加：${sample.name}（$sizeTxt）", "Added: ${sample.name} ($sizeTxt)",
                        "Ditambahkan: ${sample.name} ($sizeTxt)", "Добавлен: ${sample.name} ($sizeTxt)")
                else
                    i18n("未添加", "Not added", "Belum ditambahkan", "Не добавлен"),
                color = if (sample != null) Color(0xFF3FB950) else Ep.DangerSoft,
                fontSize = 9.sp, lineHeight = 12.sp
            )
        }
    }
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GameApkSetBtn(
            if (hub.busy) i18n("搜索中…", "Searching…", "Mencari…", "Поиск…")
            else i18n("自动搜索安装包", "Search automatically", "Cari otomatis", "Найти автоматически"),
            accent = true,
            modifier = Modifier.weight(1f),
            enabled = !hub.busy
        ) { hub.onAutoSearch?.invoke() }
        GameApkSetBtn(
            i18n("手动添加安装包", "Add APK manually", "Tambahkan APK manual", "Добавить APK вручную"),
            modifier = Modifier.weight(1f),
            enabled = !hub.busy
        ) { hub.onPickManual?.invoke() }
    }
    if (hub.status.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(
            hub.status,
            color = if (hub.statusError) Ep.DangerSoft else Ep.Accent,
            fontSize = 9.sp, lineHeight = 12.sp
        )
    }
    Spacer(Modifier.height(10.dp))
    BoxLine()
    Spacer(Modifier.height(8.dp))
    Text(
        i18n(
            "自动搜索范围：已安装的 Rusted Warfare 应用，以及 Download、Documents、QQ/TIM 接收目录等位置的 APK；手动添加需要选择包含 assets/tilesets 的原版安装包。",
            "Automatic search checks the installed Rusted Warfare app and APK files in Download, Documents, QQ/TIM receive folders, etc. Manual add needs a game APK containing assets/tilesets.",
            "Pencarian otomatis memeriksa aplikasi Rusted Warfare yang terpasang serta file APK di Download, Documents, folder terima QQ/TIM, dll. Penambahan manual memerlukan APK game yang berisi assets/tilesets.",
            "Автопоиск проверяет установленное приложение Rusted Warfare и APK-файлы в Download, Documents, папках получения QQ/TIM и т. д. Для ручного добавления нужен APK игры с assets/tilesets."
        ),
        color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp
    )
    Text(
        i18n("样品保存在应用私有 game_sources 目录",
            "Samples are stored in the app-private game_sources folder",
            "Sampel disimpan di folder privat aplikasi game_sources",
            "Образцы хранятся в приватной папке приложения game_sources"),
        color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 12.sp,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun BoxLine() {
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxWidth().height(1.dp).background(Ep.Line)
    )
}

@Composable
private fun GameApkSetBtn(
    label: String,
    accent: Boolean = false,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    androidx.compose.foundation.layout.Box(
        modifier.height(28.dp)
            .background(if (accent) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, if (accent) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .then(
                if (enabled) Modifier.epClickable(interactionSource = null, indication = null) { onClick() }
                else Modifier
            )
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                !enabled -> Ep.Sub
                accent -> Color.Black
                else -> Ep.Text
            },
            fontSize = 9.5.sp,
            fontWeight = if (accent) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1
        )
    }
}
