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
 * Built-in icon variants (default / anime) are real launcher icons switched via
 * `<activity-alias>` components (`LauncherDefault` / `LauncherAnime`): the app's
 * own icon in the launcher/app list really changes. Switching always enables the
 * target alias before disabling the old one, and [ensureApplied] repairs the
 * component state on every app start, so the app never ends up without a launcher
 * entry. Arbitrary runtime images cannot be manifest icons, so the custom image
 * picker still pins/updates a home-screen shortcut.
 */
object AppIconManager {
    private const val CUSTOM_SHORTCUT_ID = "endpix_custom_icon"
    private const val ICON_PREFS = "app_icon_prefs"
    private const val KEY_VARIANT = "variant"
    const val VARIANT_DEFAULT = "default"
    const val VARIANT_ANIME = "anime"

    private fun alias(ctx: Context, simple: String) =
        ComponentName(ctx.packageName, "${ctx.packageName}.$simple")

    fun selectedVariant(ctx: Context): String =
        ctx.getSharedPreferences(ICON_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VARIANT, VARIANT_DEFAULT)
            ?.takeIf { it == VARIANT_ANIME || it == VARIANT_DEFAULT } ?: VARIANT_DEFAULT

    private fun isAliasEnabled(
        pm: android.content.pm.PackageManager,
        comp: ComponentName,
        manifestDefault: Boolean,
    ): Boolean = when (pm.getComponentEnabledSetting(comp)) {
        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
        else -> manifestDefault
    }

    /** Switch the real launcher icon to [variant] ("default" or "anime"). */
    fun applyIconVariant(ctx: Context, variant: String): Boolean {
        val want = if (variant == VARIANT_ANIME) VARIANT_ANIME else VARIANT_DEFAULT
        val pm = ctx.packageManager
        val def = alias(ctx, "LauncherDefault")
        val anime = alias(ctx, "LauncherAnime")
        return try {
            val pmFlags = android.content.pm.PackageManager.DONT_KILL_APP
            if (want == VARIANT_ANIME) {
                pm.setComponentEnabledSetting(
                    anime,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    pmFlags,
                )
                pm.setComponentEnabledSetting(
                    def,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    pmFlags,
                )
            } else {
                pm.setComponentEnabledSetting(
                    def,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    pmFlags,
                )
                pm.setComponentEnabledSetting(
                    anime,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    pmFlags,
                )
            }
            ctx.getSharedPreferences(ICON_PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_VARIANT, want).apply()
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Reconcile launcher-alias state with the saved icon variant on app start. */
    fun ensureApplied(ctx: Context) {
        val pm = ctx.packageManager
        val pmFlags = android.content.pm.PackageManager.DONT_KILL_APP
        for (name in listOf("LauncherCentury")) {
            try {
                pm.setComponentEnabledSetting(
                    alias(ctx, name),
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    pmFlags,
                )
            } catch (_: Throwable) {
            }
        }
        val want = selectedVariant(ctx)
        val def = alias(ctx, "LauncherDefault")
        val anime = alias(ctx, "LauncherAnime")
        try {
            val defOn = isAliasEnabled(pm, def, manifestDefault = true)
            val animeOn = isAliasEnabled(pm, anime, manifestDefault = false)
            if (want == VARIANT_ANIME) {
                if (!animeOn) {
                    pm.setComponentEnabledSetting(
                        anime,
                        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        pmFlags,
                    )
                }
                if (defOn) {
                    pm.setComponentEnabledSetting(
                        def,
                        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        pmFlags,
                    )
                }
            } else {
                if (!defOn) {
                    pm.setComponentEnabledSetting(
                        def,
                        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        pmFlags,
                    )
                }
                if (animeOn) {
                    pm.setComponentEnabledSetting(
                        anime,
                        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        pmFlags,
                    )
                }
            }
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

    /** 读取应用内置动漫图标资源（anime = 动漫魔女版预览图）。 */
    fun loadPresetIcon(ctx: Context, preset: String): Bitmap? = try {
        if (preset != "anime") null else ctx.assets.open("second_icon_anime.webp").use { BitmapFactory.decodeStream(it) }
    } catch (_: Throwable) {
        null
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
