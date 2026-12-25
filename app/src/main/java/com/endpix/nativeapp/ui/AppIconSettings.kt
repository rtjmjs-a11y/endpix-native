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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endpix.nativeapp.R

/**
 * 设置 → 应用图标:
 *  - 预设别名图标 (默认 / 世纪工艺) 真实切换桌面应用图标;
 *  - 自定义图像保存为方形 PNG, 通过桌面快捷方式 (ShortcutManager) 固定/更新图标.
 */
@Composable
fun AppIconSettingsSection() {
    val ctx = LocalContext.current
    var preset by remember { mutableStateOf(AppIconManager.currentPreset(ctx)) }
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

    val applyPreset: (String) -> Unit = { p ->
        if (AppIconManager.setPreset(ctx, p)) {
            preset = AppIconManager.currentPreset(ctx)
            hint = if (p == AppIconManager.PRESET_CENTURY)
                i18n("已切换为世纪工艺图标，桌面图标可能稍后刷新",
                    "Switched to the Century Craftsmanship icon; the launcher may refresh shortly",
                    "Beralih ke ikon Century Craftsmanship; peluncur mungkin diperbarui sebentar lagi",
                    "Значок переключён на Century Craftsmanship; оболочка может обновиться чуть позже")
            else
                i18n("已切换为默认图标，桌面图标可能稍后刷新",
                    "Switched to the default icon; the launcher may refresh shortly",
                    "Beralih ke ikon bawaan; peluncur mungkin diperbarui sebentar lagi",
                    "Значок переключён на стандартный; оболочка может обновиться чуть позже")
        } else {
            hint = i18n("图标切换失败，请稍后重试", "Failed to switch icon, please retry",
                "Gagal mengganti ikon, coba lagi", "Не удалось сменить значок, повторите попытку")
        }
    }

    Text(
        i18n("应用图标", "App icon", "Ikon aplikasi", "Значок приложения"),
        color = Ep.Sub, fontSize = 9.5.sp, fontWeight = FontWeight.Bold,
    )
    Row(
        Modifier.fillMaxWidth().padding(top = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PresetIconCard(
            res = R.mipmap.ic_launcher,
            label = i18n("默认图标", "Default", "Bawaan", "Стандартный"),
            selected = preset == AppIconManager.PRESET_DEFAULT,
            modifier = Modifier.weight(1f),
        ) { applyPreset(AppIconManager.PRESET_DEFAULT) }
        PresetIconCard(
            res = R.mipmap.ic_launcher_century,
            label = i18n("世纪工艺", "Century Craftsmanship", "Century Craftsmanship", "Century Craftsmanship"),
            selected = preset == AppIconManager.PRESET_CENTURY,
            modifier = Modifier.weight(1f),
        ) { applyPreset(AppIconManager.PRESET_CENTURY) }
    }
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
    if (hint.isNotEmpty()) {
        Text(hint, color = Ep.Accent, fontSize = 8.5.sp, lineHeight = 12.sp,
            modifier = Modifier.padding(top = 5.dp))
    }
    Text(
        i18n("预设图标会真实替换桌面应用图标（切换后应用返回桌面刷新图标）；Android 不允许运行时替换应用列表图标，自定义图像以桌面快捷方式呈现。",
            "Presets replace the real launcher icon (the app returns to the home screen after switching to refresh it). Android does not allow replacing the app-list icon at runtime, so a custom image is shown as a home-screen shortcut.",
            "Preset mengganti ikon peluncur sebenarnya (aplikasi kembali ke layar utama setelah beralih agar ikon diperbarui). Android tidak mengizinkan penggantian ikon daftar aplikasi saat runtime, jadi gambar kustom ditampilkan sebagai pintasan layar utama.",
            "Пресеты заменяют настоящий значок оболочки (после переключения приложение возвращается на главный экран для обновления значка). Android не позволяет менять значок в списке приложений во время работы, поэтому своё изображение показывается ярлыком на главном экране."),
        color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
        modifier = Modifier.padding(top = 5.dp),
    )
}

@Composable
private fun rememberIconBitmap(res: Int): ImageBitmap? {
    val ctx = LocalContext.current
    return remember(res) {
        try {
            val d = ctx.getDrawable(res) ?: return@remember null
            val bmp = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
            val cv = android.graphics.Canvas(bmp)
            d.setBounds(0, 0, 96, 96)
            d.draw(cv)
            bmp.asImageBitmap()
        } catch (_: Throwable) {
            null
        }
    }
}

@Composable
private fun PresetIconCard(
    res: Int,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) Ep.Accent.copy(alpha = 0.12f) else Ep.Panel)
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val bmp = rememberIconBitmap(res)
        if (bmp != null) {
            Image(
                bitmap = bmp, contentDescription = null,
                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Spacer(Modifier.size(42.dp))
        }
        Spacer(Modifier.height(5.dp))
        Text(
            label, color = if (selected) Ep.Accent else Ep.Text,
            fontSize = 9.5.sp, maxLines = 1,
        )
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
