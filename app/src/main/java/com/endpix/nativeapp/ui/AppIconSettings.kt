package com.endpix.nativeapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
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
import androidx.core.content.ContextCompat
import com.endpix.nativeapp.R

/**
 * 设置 → 应用图标:
 *  - 内置图标变体 (默认 / 动漫魔女版) 通过 AndroidManifest 的 `<activity-alias>`
 *    真正替换应用图标, 桌面与应用列表同步变化;
 *  - 自定义图像保存为方形 PNG, 因 Android 限制仍通过桌面快捷方式 (ShortcutManager) 固定/更新图标.
 */
@Composable
fun AppIconSettingsSection() {
    val ctx = LocalContext.current
    var custom by remember { mutableStateOf(AppIconManager.loadCustomIcon(ctx)) }
    var hint by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(AppIconManager.selectedVariant(ctx)) }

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

    // ---- 应用图标切换 (内置变体, 通过 activity-alias 真正替换应用图标) ----
    val switchIcon: (String) -> Unit = { variant ->
        if (AppIconManager.applyIconVariant(ctx, variant)) {
            selected = AppIconManager.selectedVariant(ctx)
            hint = if (selected == AppIconManager.VARIANT_ANIME) {
                i18n("已切换为动漫魔女版应用图标（桌面图标可能需几秒刷新）",
                    "Switched to the anime witch app icon (the home-screen icon may take a few seconds to refresh)",
                    "Beralih ke ikon aplikasi penyihir anime (ikon layar utama mungkin perlu beberapa detik untuk menyegarkan)",
                    "Значок приложения переключён на «аниме-ведьму» (значок на главном экране может обновиться через несколько секунд)")
            } else {
                i18n("已恢复默认应用图标", "Restored the default app icon",
                    "Ikon aplikasi default dipulihkan", "Восстановлен значок приложения по умолчанию")
            }
        } else {
            hint = i18n("切换应用图标失败", "Failed to switch the app icon",
                "Gagal mengganti ikon aplikasi", "Не удалось переключить значок приложения")
        }
    }
    Text(
        i18n("应用图标切换", "App icon switch", "Ganti ikon aplikasi", "Переключение значка приложения"),
        color = Ep.Sub, fontSize = 9.5.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 12.dp),
    )
    Text(
        i18n("内置默认图标与动漫图标会真正切换应用图标（桌面/应用列表同步变化）；任意自定义图像仍以桌面快捷方式呈现。",
            "The built-in default and anime icons really switch the app icon (home screen and app list change together); any custom image is still shown as a home-screen shortcut.",
            "Ikon bawaan default dan anime benar-benar mengganti ikon aplikasi (layar utama dan daftar aplikasi berubah bersamaan); gambar kustom tetap ditampilkan sebagai pintasan layar utama.",
            "Встроенные значки «по умолчанию» и «аниме» действительно меняют значок приложения (главный экран и список приложений обновляются вместе); своё изображение по-прежнему показывается ярлыком на главном экране."),
        color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
        modifier = Modifier.padding(top = 4.dp),
    )
    IconVariantRow(
        icon = remember { defaultIconBitmap(ctx) },
        placeholder = i18n("默认", "Default", "Default", "По умолчанию"),
        title = i18n("默认图标", "Default icon", "Ikon default", "Значок по умолчанию"),
        sub = i18n("简洁网格标志 · 原版图标", "Original grid logo",
            "Logo grid asli", "Оригинальный логотип-сетка"),
        selected = selected == AppIconManager.VARIANT_DEFAULT,
        actionText = i18n("切换为默认", "Use default", "Gunakan default", "По умолчанию"),
        onSwitch = { switchIcon(AppIconManager.VARIANT_DEFAULT) },
        onAlreadySelected = {
            hint = i18n("已是当前应用图标", "Already the current app icon",
                "Sudah menjadi ikon aplikasi saat ini", "Это уже текущий значок приложения")
        },
    )
    IconVariantRow(
        icon = remember { AppIconManager.loadPresetIcon(ctx, "anime") },
        placeholder = i18n("无预览", "No preview", "Tanpa pratinjau", "Без превью"),
        title = i18n("动漫魔女版", "Anime witch", "Penyihir anime", "Аниме-ведьма"),
        sub = i18n("轻量动漫场景侧脸魔女 · 手持画笔与地图 · 灰调风格",
            "Light anime-scene side-profile witch · paintbrush & map · gray-tone style",
            "Penyihir anime profil samping dalam adegan ringan · kuas & peta · gaya abu-abu",
            "Лёгкая аниме-сцена: ведьма в профиль · кисть и карта · серый стиль"),
        selected = selected == AppIconManager.VARIANT_ANIME,
        actionText = i18n("切换图标", "Use icon", "Gunakan ikon", "Использовать значок"),
        onSwitch = { switchIcon(AppIconManager.VARIANT_ANIME) },
        onAlreadySelected = {
            hint = i18n("已是当前应用图标", "Already the current app icon",
                "Sudah menjadi ikon aplikasi saat ini", "Это уже текущий значок приложения")
        },
    )

    if (hint.isNotEmpty()) {
        Text(hint, color = Ep.Accent, fontSize = 8.5.sp, lineHeight = 12.sp,
            modifier = Modifier.padding(top = 5.dp))
    }
    Text(
        i18n("内置默认/动漫图标通过系统图标别名真正替换应用图标；自定义图像因 Android 限制只能以桌面快捷方式呈现。",
            "The built-in default/anime icons really replace the app icon through system icon aliases; a custom image can only be shown as a home-screen shortcut because of Android limits.",
            "Ikon bawaan default/anime benar-benar menggantikan ikon aplikasi melalui alias ikon sistem; gambar kustom hanya bisa ditampilkan sebagai pintasan layar utama karena batasan Android.",
            "Встроенные значки «по умолчанию» и «аниме» действительно заменяют значок приложения через системные псевдонимы значков; своё изображение из-за ограничений Android показывается только ярлыком на главном экране."),
        color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
        modifier = Modifier.padding(top = 5.dp),
    )
}

/** 默认应用图标 (mipmap) → Bitmap, 失败返回 null (由调用方回退为文字占位). */
private fun defaultIconBitmap(ctx: Context): Bitmap? {
    return try {
        val d: Drawable = ContextCompat.getDrawable(ctx, R.mipmap.ic_launcher) ?: return null
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        d.setBounds(0, 0, size, size)
        d.draw(canvas)
        bmp
    } catch (_: Throwable) {
        null
    }
}

/** 图标变体的一行: 左侧 46dp 圆角预览 + 中间标题/说明 + 右侧「使用中」状态或切换按钮. */
@Composable
private fun IconVariantRow(
    icon: Bitmap?,
    placeholder: String,
    title: String,
    sub: String,
    selected: Boolean,
    actionText: String,
    onSwitch: () -> Unit,
    onAlreadySelected: () -> Unit,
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
                Text(placeholder, color = Ep.Sub, fontSize = 8.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ep.Text, fontSize = 11.5.sp)
            Text(sub, color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 11.sp)
        }
        Spacer(Modifier.width(6.dp))
        if (selected) {
            MiniAction(i18n("使用中", "In use", "Digunakan", "Используется"), Ep.Accent) { onAlreadySelected() }
        } else {
            MiniAction(actionText) { onSwitch() }
        }
    }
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
