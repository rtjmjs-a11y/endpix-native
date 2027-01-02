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
 * Android only allows an app to switch between icons that are pre-bundled in the
 * APK (via `<activity-alias>` components); an arbitrary runtime image cannot be
 * a manifest icon. The app keeps a single launcher entry on MainActivity, so the
 * custom image picker pins/updates a home-screen shortcut using the chosen
 * bitmap. [ensureApplied] clears stale component state and saved variant prefs
 * left by earlier activity-alias icon-switch builds.
 */
object AppIconManager {
    private const val CUSTOM_SHORTCUT_ID = "endpix_custom_icon"
    private const val ICON_PREFS = "app_icon_prefs"
    private const val KEY_VARIANT = "variant"

    private fun legacyComponent(ctx: Context, simple: String) =
        ComponentName(ctx.packageName, "${ctx.packageName}.$simple")

    /** Clear stale launcher-alias state from removed built-in icon variants. */
    fun ensureApplied(ctx: Context) {
        val pm = ctx.packageManager
        val pmFlags = android.content.pm.PackageManager.DONT_KILL_APP
        for (name in listOf("LauncherDefault", "LauncherAnime", "LauncherCentury")) {
            try {
                pm.setComponentEnabledSetting(
                    legacyComponent(ctx, name),
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    pmFlags,
                )
            } catch (_: Throwable) {
            }
        }
        try {
            ctx.getSharedPreferences(ICON_PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_VARIANT).apply()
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
