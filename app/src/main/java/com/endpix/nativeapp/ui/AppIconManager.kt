package com.endpix.nativeapp.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.net.Uri
import java.io.File
import kotlin.math.min

/**
 * App launcher icon customization.
 *
 * Android does not allow an arbitrary runtime image to replace an application's
 * manifest launcher icon, so a custom image is saved locally and pinned/updated
 * as a home-screen shortcut with that image as its icon. The app's own launcher
 * icon is the fixed default bitmap (LauncherDefault alias); ensureApplied()
 * repairs the alias state after upgrades, including devices that previously
 * switched to the removed Century Craftsmanship alias.
 */
object AppIconManager {
    private const val CUSTOM_SHORTCUT_ID = "endpix_custom_icon"

    private fun alias(ctx: Context, simple: String) =
        ComponentName(ctx.packageName, "${ctx.packageName}.$simple")

    /** Keep the fixed default launcher alias enabled; disable the removed Century alias if still present. */
    fun ensureApplied(ctx: Context) {
        val pm = ctx.packageManager
        try {
            pm.setComponentEnabledSetting(
                alias(ctx, "LauncherDefault"),
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                android.content.pm.PackageManager.DONT_KILL_APP,
            )
        } catch (_: Throwable) {
        }
        try {
            pm.setComponentEnabledSetting(
                alias(ctx, "LauncherCentury"),
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                android.content.pm.PackageManager.DONT_KILL_APP,
            )
        } catch (_: Throwable) {
        }
    }

    fun customIconFile(ctx: Context): File = File(ctx.filesDir, "custom_app_icon.png")

    fun hasCustomIcon(ctx: Context): Boolean = customIconFile(ctx).isFile

    fun loadCustomIcon(ctx: Context): Bitmap? = try {
        val f = customIconFile(ctx)
        if (f.isFile) BitmapFactory.decodeFile(f.absolutePath) else null
    } catch (_: Throwable) {
        null
    }

    /** Decode a picked image, center-crop to square and scale down to 512px max. */
    fun decodeSquareIcon(ctx: Context, uri: Uri): Bitmap? = try {
        val raw = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
        val side = min(raw.width, raw.height).coerceAtLeast(1)
        val x = (raw.width - side) / 2
        val y = (raw.height - side) / 2
        val square = Bitmap.createBitmap(raw, x, y, side, side)
        if (square !== raw) { /* keep square; raw GC */ }
        val maxSide = 512
        val out = if (side > maxSide) Bitmap.createScaledBitmap(square, maxSide, maxSide, true) else square
        out
    } catch (_: Throwable) {
        null
    }

    fun saveCustomIcon(ctx: Context, bitmap: Bitmap): Boolean = try {
        customIconFile(ctx).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        true
    } catch (_: Throwable) {
        false
    }

    fun clearCustomIcon(ctx: Context) {
        try { customIconFile(ctx).delete() } catch (_: Throwable) { }
    }

    /**
     * Pin or update a home-screen shortcut using [bitmap] as the launcher icon.
     * Returns: 1 = pin requested, 2 = existing shortcut updated, 0 = failed/unsupported.
     */
    fun pinCustomShortcut(ctx: Context, bitmap: Bitmap, label: String): Int =
        pinShortcut(ctx, CUSTOM_SHORTCUT_ID, bitmap, label)

    /** 读取应用内置第二图标资源（anime = 动漫少女版、动漫场景）。 */
    fun loadPresetIcon(ctx: Context, preset: String): Bitmap? = try {
        if (preset != "anime") null else ctx.assets.open("second_icon_anime.webp").use { BitmapFactory.decodeStream(it) }
    } catch (_: Throwable) {
        null
    }

    /** 安装/更新内置第二图标的桌面快捷方式（独立 ID，可与自定义图标共存）。 */
    fun pinPresetShortcut(ctx: Context, preset: String, bitmap: Bitmap, label: String): Int {
        val id = if (preset == "anime") "endpix_second_icon_anime" else "endpix_second_icon"
        return pinShortcut(ctx, id, bitmap, label)
    }

    private fun pinShortcut(ctx: Context, shortcutId: String, bitmap: Bitmap, label: String): Int {
        return try {
            val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return 0
            if (!sm.isRequestPinShortcutSupported) return 0
            val comp = ComponentName(ctx.packageName, ctx.packageName + ".MainActivity")
            val target = Class.forName(ctx.packageName + ".MainActivity")
            val intent = Intent(ctx, target).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val info = ShortcutInfo.Builder(ctx, shortcutId)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(Icon.createWithBitmap(bitmap))
                .setIntent(intent)
                .setActivity(comp)
                .build()
            val pinned = try { sm.pinnedShortcuts?.any { it.id == shortcutId } == true } catch (_: Throwable) { false }
            if (pinned) {
                if (sm.updateShortcuts(listOf(info))) 2 else 0
            } else {
                if (sm.requestPinShortcut(info, null)) 1 else 0
            }
        } catch (_: Throwable) {
            0
        }
    }
}
