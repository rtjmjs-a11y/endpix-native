package com.endpix.nativeapp.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设置 → 应用图标:
 *  - 仅支持自定义图像: 保存为方形 PNG, 并通过桌面快捷方式 (ShortcutManager) 固定/更新图标;
 *  - Android 无法把任意运行时 Bitmap 设为应用在清单 (AndroidManifest) 中声明的图标,
 *    因此自定义图像只能以桌面快捷方式呈现 (内置图标切换功能已移除).
 */
@Composable
fun AppIconSettingsSection() {
    val ctx = LocalContext.current
    var custom by remember { mutableStateOf(AppIconManager.loadCustomIcon(ctx)) }
    var hint by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val bmp = AppIconManager.decodeSquareIcon(ctx, uri)
        if (bmp == null) {
            hint = i18n("图像读取失败", "Failed to read image", "Gagal membaca gambar", "Не удалось прочитать изображение")
            return@rememberLauncherForActivityResult
        }
        if (!AppIconManager.saveCustomIcon(ctx, bmp)) {
            hint = i18n("图像保存失败", "Failed to save image", "Gagal menyimpan gambar", "Не удалось сохранить изображение")
            return@rememberLauncherForActivityResult
        }
        custom = bmp
        val r = AppIconManager.pinCustomShortcut(ctx, bmp, "endpix")
        hint = when (r) {
            1 -> i18n("已请求添加自定义图标到桌面，请在系统弹窗中确认",
                "Requested to add the custom icon to the home screen; confirm in the system dialog",
                "Diminta menambahkan ikon kustom ke layar utama; konfirmasi di dialog sistem",
                "Запрошено добавление пользовательского значка на главный экран; подтвердите в системном окне")
            2 -> i18n("已更新桌面上的自定义图标", "Updated the custom home-screen icon",
                "Ikon kustom di layar utama diperbarui", "Пользовательский значок обновлён")
            else -> i18n("图像已保存，但当前桌面不支持固定快捷方式",
                "Image saved, but this launcher does not support pinning shortcuts",
                "Gambar disimpan, tetapi peluncur ini tidak mendukung pemasangan pintasan",
                "Изображение сохранено, но эта оболочка не поддерживает закрепление ярлыков")
        }
    }

    Text(
        i18n("应用图标", "App icon", "Ikon aplikasi", "Значок приложения"),
        color = Ep.Sub, fontSize = 9.5.sp, fontWeight = FontWeight.Bold,
    )
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(7.dp)).background(Ep.Panel2)
                .border(1.dp, Ep.Line, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val c = custom
            if (c != null) {
                Image(
                    c.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                )
            } else {
                Text(i18n("自定义", "Custom", "Kustom", "Свой"), color = Ep.Sub, fontSize = 8.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(i18n("自定义图像", "Custom image", "Gambar kustom", "Своё изображение"),
                color = Ep.Text, fontSize = 11.5.sp)
            Text(
                i18n("选择后保存为方形图标，并以桌面快捷方式添加",
                    "Saved as a square icon and pinned as a home-screen shortcut",
                    "Disimpan sebagai ikon persegi dan dipasang sebagai pintasan layar utama",
                    "Сохраняется как квадратный значок и закрепляется ярлыком на главном экране"),
                color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 11.sp,
            )
        }
        Spacer(Modifier.width(6.dp))
        MiniAction(i18n("选择图像", "Choose", "Pilih", "Выбрать")) { picker.launch("image/*") }
    }
    val c = custom
    if (c != null) {
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MiniAction(i18n("更新桌面图标", "Update home icon", "Perbarui ikon", "Обновить значок")) {
                val r = AppIconManager.pinCustomShortcut(ctx, c, "endpix")
                hint = when (r) {
                    1 -> i18n("已请求添加自定义图标到桌面，请在系统弹窗中确认",
                        "Requested to add the custom icon; confirm in the system dialog",
                        "Diminta menambahkan ikon kustom; konfirmasi di dialog sistem",
                        "Запрошено добавление значка; подтвердите в системном окне")
                    2 -> i18n("已更新桌面上的自定义图标", "Updated the custom home-screen icon",
                        "Ikon kustom di layar utama diperbarui", "Пользовательский значок обновлён")
                    else -> i18n("当前桌面不支持固定快捷方式",
                        "This launcher does not support pinning shortcuts",
                        "Peluncur ini tidak mendukung pemasangan pintasan",
                        "Эта оболочка не поддерживает закрепление ярлыков")
                }
            }
            MiniAction(i18n("清除自定义", "Clear custom", "Hapus kustom", "Очистить")) {
                AppIconManager.clearCustomIcon(ctx)
                custom = null
                hint = i18n("已清除自定义图像（已添加的桌面图标需手动删除）",
                    "Custom image cleared (remove any pinned shortcut manually)",
                    "Gambar kustom dihapus (hapus pintasan yang dipasang secara manual)",
                    "Своё изображение удалено (закреплённый ярлык удалите вручную)")
            }
        }
    }

    if (hint.isNotEmpty()) {
        Text(hint, color = Ep.Accent, fontSize = 8.5.sp, lineHeight = 12.sp,
            modifier = Modifier.padding(top = 5.dp))
    }
    Text(
        i18n("Android 只允许应用在安装包内预置图标之间切换，无法把任意自定义图片设为应用图标，因此自定义图像以桌面快捷方式呈现。",
            "Android only lets an app switch between icons bundled in the APK; an arbitrary custom image cannot be the app icon, so the custom image is shown as a home-screen shortcut.",
            "Android hanya mengizinkan aplikasi berganti di antara ikon bawaan dalam APK; gambar kustom tidak dapat menjadi ikon aplikasi, sehingga ditampilkan sebagai pintasan layar utama.",
            "Android позволяет приложению переключаться только между встроенными в APK значками; произвольное изображение не может стать значком приложения, поэтому оно показывается ярлыком на главном экране."),
        color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
        modifier = Modifier.padding(top = 5.dp),
    )
}

@Composable
private fun MiniAction(text: String, color: Color = Ep.Accent, onClick: () -> Unit) {
    Box(
        Modifier.height(28.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Ep.Panel2)
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .clickable { onClick() }
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = color, fontSize = 9.sp) }
}
