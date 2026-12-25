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
 * App launcher icon presets (activity-alias switch) + custom image shortcut.
 *
 * Android does not allow an arbitrary runtime image to replace an application's
 * manifest launcher icon. Presets (`默认` / `世纪工艺`) switch real launcher
 * aliases; a custom image is saved locally and pinned/updated as a home-screen
 * shortcut with that image as its icon.
 */
object AppIconManager {
    private const val PREFS = "app_icon_prefs"
    const val PRESET_DEFAULT = "default"
    const val PRESET_CENTURY = "century"
    private const val CUSTOM_SHORTCUT_ID = "endpix_custom_icon"

    fun currentPreset(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("preset", PRESET_DEFAULT) ?: PRESET_DEFAULT

    private fun alias(ctx: Context, simple: String) =
        ComponentName(ctx.packageName, "${ctx.packageName}.$simple")

    fun setPreset(ctx: Context, preset: String): Boolean {
        val wantCentury = preset == PRESET_CENTURY
        return try {
            // Persist first: the final disable call intentionally omits DONT_KILL_APP so
            // PackageManager restarts this process and OEM launchers (vivo/MIUI) reload
            // the new alias icon; ensureApplied() repairs state on the next launch.
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("preset", preset).commit()
            applyAlias(ctx, wantCentury, killOnSwitch = true)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun applyAlias(ctx: Context, wantCentury: Boolean, killOnSwitch: Boolean) {
        val pm = ctx.packageManager
        val def = alias(ctx, "LauncherDefault")
        val cen = alias(ctx, "LauncherCentury")
        val next = if (wantCentury) cen else def
        val prev = if (wantCentury) def else cen
        val flags = android.content.pm.PackageManager.DONT_KILL_APP
        pm.setComponentEnabledSetting(next, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags)
        pm.setComponentEnabledSetting(prev, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, if (killOnSwitch) 0 else flags)
    }

    /** Re-apply the saved preset if an app update reset the alias component states. */
    fun ensureApplied(ctx: Context) {
        val wantCentury = currentPreset(ctx) == PRESET_CENTURY
        val pm = ctx.packageManager
        val def = alias(ctx, "LauncherDefault")
        val cen = alias(ctx, "LauncherCentury")
        val defState = pm.getComponentEnabledSetting(def)
        val cenState = pm.getComponentEnabledSetting(cen)
        val defOn = defState == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            defState == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val cenOn = cenState == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        if (wantCentury && (!cenOn || defState == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED)) {
            try { applyAlias(ctx, true, killOnSwitch = false) } catch (_: Throwable) {}
        } else if (!wantCentury && (cenOn || defState == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED)) {
            try { applyAlias(ctx, false, killOnSwitch = false) } catch (_: Throwable) {}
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
    fun pinCustomShortcut(ctx: Context, bitmap: Bitmap, label: String): Int {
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
            val info = ShortcutInfo.Builder(ctx, CUSTOM_SHORTCUT_ID)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(Icon.createWithBitmap(bitmap))
                .setIntent(intent)
                .setActivity(comp)
                .build()
            val pinned = try { sm.pinnedShortcuts?.any { it.id == CUSTOM_SHORTCUT_ID } == true } catch (_: Throwable) { false }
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
