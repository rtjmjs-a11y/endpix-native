package com.endpix.nativeapp.ui

import android.graphics.Bitmap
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设置 → 应用图标:
 *  - 应用列表图标固定为默认图标；
 *  - 自定义图像保存为方形 PNG, 通过桌面快捷方式 (ShortcutManager) 固定/更新图标.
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
                i18n("选择后保存为方形图标，并添加到桌面快捷方式",
                    "Saved as a square icon and added as a home-screen shortcut",
                    "Disimpan sebagai ikon persegi dan ditambahkan sebagai pintasan layar utama",
                    "Сохраняется как квадратный значок и добавляется ярлыком на главный экран"),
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
    // ---- 第二图标 (内置预设, 与自定义图标共存) ----
    Text(
        i18n("第二图标", "Second icon", "Ikon kedua", "Второй значок"),
        color = Ep.Sub, fontSize = 9.5.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 12.dp),
    )
    PresetIconRow(
        icon = remember { AppIconManager.loadPresetIcon(ctx, "anime") },
        title = i18n("动漫魔女版", "Anime witch", "Penyihir anime", "Аниме-ведьма"),
        sub = i18n("动漫场景侧脸魔女 · 手持画笔与地图 · 灰调风格",
            "Anime-scene side-profile witch · paintbrush & map · gray-tone style",
            "Penyihir anime profil samping dalam pemandangan · kuas & peta · gaya abu-abu",
            "Аниме-ведьма в профиль на фоне сцены · кисть и карта · серый стиль"),
    ) {
        val bmp = AppIconManager.loadPresetIcon(ctx, "anime")
        if (bmp == null) {
            hint = i18n("图标资源读取失败", "Failed to read the icon resource",
                "Gagal membaca sumber ikon", "Не удалось прочитать ресурс значка")
        } else {
            hint = when (AppIconManager.pinPresetShortcut(ctx, "anime", bmp, "endpix")) {
                1 -> i18n("已请求添加动漫魔女版图标到桌面，请在系统弹窗中确认",
                    "Requested to add the anime witch icon to the home screen; confirm in the system dialog",
                    "Diminta menambahkan ikon penyihir anime ke layar utama; konfirmasi di dialog sistem",
                    "Запрошено добавление значка аниме-ведьмы на главный экран; подтвердите в системном окне")
                2 -> i18n("已更新桌面上的动漫魔女版图标", "Updated the anime witch home-screen icon",
                    "Ikon penyihir anime di layar utama diperbarui",
                    "Значок аниме-ведьмы на главном экране обновлён")
                else -> i18n("当前桌面不支持固定快捷方式",
                    "This launcher does not support pinning shortcuts",
                    "Peluncur ini tidak mendukung pemasangan pintasan",
                    "Эта оболочка не поддерживает закрепление ярлыков")
            }
        }
    }
    if (hint.isNotEmpty()) {
        Text(hint, color = Ep.Accent, fontSize = 8.5.sp, lineHeight = 12.sp,
            modifier = Modifier.padding(top = 5.dp))
    }
    Text(
        i18n("Android 不允许运行时替换应用列表图标，自定义图像以桌面快捷方式呈现。",
            "Android does not allow replacing the app-list icon at runtime, so a custom image is shown as a home-screen shortcut.",
            "Android tidak mengizinkan penggantian ikon daftar aplikasi saat runtime, jadi gambar kustom ditampilkan sebagai pintasan layar utama.",
            "Android не позволяет менять значок в списке приложений во время работы, поэтому своё изображение показывается ярлыком на главном экране."),
        color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
        modifier = Modifier.padding(top = 5.dp),
    )
}

/** 第二图标的一行: 左侧 46dp 圆角预览 + 中间标题/说明 + 右侧安装按钮. */
@Composable
private fun PresetIconRow(
    icon: Bitmap?,
    title: String,
    sub: String,
    onInstall: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(7.dp)).background(Ep.Panel2)
                .border(1.dp, Ep.Line, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val b = icon
            if (b != null) {
                Image(
                    b.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                )
            } else {
                Text(i18n("无预览", "No preview", "Tanpa pratinjau", "Без превью"),
                    color = Ep.Sub, fontSize = 8.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ep.Text, fontSize = 11.5.sp)
            Text(sub, color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 11.sp)
        }
        Spacer(Modifier.width(6.dp))
        MiniAction(i18n("安装到桌面", "Pin to home", "Pasang ke layar utama", "Закрепить")) { onInstall() }
    }
}

@Composable
private fun MiniAction(text: String, onClick: () -> Unit) {
    Box(
        Modifier.height(28.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Ep.Panel2)
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .clickable { onClick() }
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Ep.Accent, fontSize = 9.sp) }
}
