package com.endpix.nativeapp.ui

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * 读取过的游戏安装包「原件」持久副本。
 *
 * 放在应用外部私有目录 game_sources/（不随 cacheDir 被系统清理，也不进相册）：
 *  - 按 原名+内容 sha256 前 12 位 命名，同一包重复读取自动复用；
 *  - 记录最近一次使用的 APK（prefs gameApkLatestPath），冷启动/以后需要靠原件加载
 *    地图、地块集、其他游戏数据时可直接用这份副本，不再依赖原 SAF 文件是否还在；
 *  - 只保留最近最多 12 个 / 总计约 800MB，超出删除最旧副本。
 */
object GameApkCache {
    private const val DIR = "game_sources"
    private const val PREFS = "endpix"
    private const val KEY_LATEST = "gameApkLatestPath"
    private const val KEEP_MAX_FILES = 12
    private const val KEEP_MAX_BYTES = 800L * 1024 * 1024

    fun dir(ctx: Context): File {
        val base = ctx.getExternalFilesDir(DIR) ?: File(ctx.filesDir, DIR)
        if (!base.exists()) base.mkdirs()
        return base
    }

    private fun extOf(displayName: String): String =
        if (displayName.substringAfterLast('.', "").lowercase() == "zip") "zip" else "apk"

    private fun safeBase(displayName: String): String {
        var s = displayName.substringBeforeLast('.').trim()
        s = s.replace(Regex("[^A-Za-z0-9._-]+"), "_").take(40)
        return s.ifBlank { "game" }
    }

    private fun copyWithDigest(ins: InputStream, out: OutputStream, md: MessageDigest) {
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = ins.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
            out.write(buf, 0, n)
        }
    }

    private fun finalizeCopy(
        ctx: Context,
        displayName: String,
        markLatest: Boolean,
        ext: String,
        write: (OutputStream, MessageDigest) -> Unit,
    ): File {
        val dir = dir(ctx)
        val tmp = File(dir, ".tmp_${System.nanoTime()}.$ext")
        val md = MessageDigest.getInstance("SHA-256")
        try {
            FileOutputStream(tmp).use { out ->
                write(out, md)
                out.flush()
                out.fd.sync()
            }
            if (tmp.length() <= 0L) throw IllegalStateException(
                i18n("安装包为空", "Package is empty", "Paket kosong", "Пакет пуст")
            )
            val hash = md.digest().joinToString("") { "%02x".format(it) }.take(12)
            val dst = File(dir, "${safeBase(displayName)}_${hash}.$ext")
            if (dst.isFile && dst.length() == tmp.length()) {
                tmp.delete()
            } else {
                if (dst.exists()) dst.delete()
                if (!tmp.renameTo(dst)) {
                    tmp.copyTo(dst, true)
                    tmp.delete()
                }
            }
            if (markLatest && ext == "apk") setLatest(ctx, dst)
            prune(ctx)
            return dst
        } catch (e: Throwable) {
            try { tmp.delete() } catch (_: Throwable) { }
            throw e
        }
    }

    /** 从 SAF URI 读取游戏安装包并保存一份持久副本. */
    fun save(ctx: Context, uri: Uri, displayName: String = "", markLatest: Boolean = true): File {
        val ext = extOf(displayName)
        return finalizeCopy(ctx, displayName, markLatest, ext) { out, md ->
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                copyWithDigest(ins, out, md)
            } ?: throw IllegalStateException(
                i18n("无法读取 APK", "Cannot read APK", "Tidak bisa membaca APK", "Не могу прочитать APK")
            )
        }
    }

    /** 从已有本地文件（如 doLoadFile 的临时副本）保存游戏安装包持久副本. */
    fun saveFile(ctx: Context, src: File, displayName: String = "", markLatest: Boolean = true): File {
        if (!src.isFile || src.length() <= 0L) throw IllegalStateException(
            i18n("无法读取 APK", "Cannot read APK", "Tidak bisa membaca APK", "Не могу прочитать APK")
        )
        val ext = extOf(displayName)
        return finalizeCopy(ctx, displayName, markLatest, ext) { out, md ->
            src.inputStream().use { ins -> copyWithDigest(ins, out, md) }
        }
    }

    fun setLatest(ctx: Context, f: File) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_LATEST, f.absolutePath).apply()
        } catch (_: Throwable) { }
    }

    /** 最近读取过的游戏安装包副本；优先记下的路径，失效则回退最新的 .apk. */
    fun latest(ctx: Context): File? {
        val prefs = try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        } catch (_: Throwable) { null }
        val p = prefs?.getString(KEY_LATEST, null)
        if (!p.isNullOrBlank()) {
            val f = File(p)
            if (f.isFile && f.length() > 0L) return f
        }
        val newest = dir(ctx).listFiles { f ->
            f.isFile && f.length() > 0L && f.name.endsWith(".apk", true) && !f.name.startsWith(".tmp")
        }?.maxByOrNull { it.lastModified() }
        if (newest != null) setLatest(ctx, newest)
        return newest
    }

    private fun hasTilesets(f: File): Boolean =
        f.isFile && f.length() > 1_000_000L && RwImport.hasTilesets(f)

    private fun isOwnSample(ctx: Context, f: File): Boolean {
        val d = dir(ctx).canonicalFile
        val c = try { f.canonicalFile } catch (_: Throwable) { f }
        return c.parentFile == d
    }

    private fun adopt(ctx: Context, f: File): File {
        return try {
            if (isOwnSample(ctx, f)) {
                setLatest(ctx, f)
                f
            } else {
                val nm = if (f.name.endsWith(".apk", true)) f.name
                         else f.name.substringBeforeLast('.') + ".apk"
                saveFile(ctx, f, nm, markLatest = true)
            }
        } catch (_: Throwable) { f }
    }

    /**
     * 打开地图时解析原版游戏 APK 样品(提供地块集 TSX/PNG):
     *  1. endpix 自己的样品副本(game_sources / 旧预设路径);
     *  2. mce(endmce)的样品保存路径(另一项目默认保存位置, 设备可读时直接复用并拷入本应用);
     *  3. 共享存储 Download / mce 公共目录里的原版安装包(如 RustedWarfare_*.apk / rw_game.apk).
     * 找到外部文件会复制到 endpix 的 game_sources 并记为最新样品, 之后直接命中.
     * 必须在后台线程调用.
     */
    fun resolveForMap(ctx: Context): File? {
        // 1) 自己的缓存样品
        latest(ctx)?.takeIf { hasTilesets(it) }?.let { return it }
        val ownCands = ArrayList<File>()
        ctx.getExternalFilesDir(null)?.let { ownCands.add(File(it, "rw_game.apk")) }
        ownCands.add(File(ctx.cacheDir, "rw_game.apk"))
        for (f in ownCands) if (hasTilesets(f)) {
            val a = adopt(ctx, f)
            if (hasTilesets(a)) return a
        }
        // 2) mce 项目的样品路径(应用私有目录通常不可读; 兼容可读环境/新版外置布局)
        val mceDirs = ArrayList<File>()
        mceDirs.add(File("/data/user/0/com.endmce.app/files/game_sources"))
        mceDirs.add(File("/data/data/com.endmce.app/files/game_sources"))
        @Suppress("DEPRECATION")
        val extRoot = android.os.Environment.getExternalStorageDirectory()
        if (extRoot != null) {
            mceDirs.add(File(extRoot, "Android/data/com.endmce.app/files/game_sources"))
        }
        for (d in mceDirs) {
            val apks = try {
                d.listFiles { f -> f.isFile && f.length() > 0L &&
                    f.name.endsWith(".apk", true) && !f.name.startsWith(".tmp") }
            } catch (_: Throwable) { null } ?: continue
            for (f in apks.sortedByDescending { it.lastModified() }) if (hasTilesets(f)) {
                val a = adopt(ctx, f)
                if (hasTilesets(a)) return a
            }
        }
        // 3) 共享存储里的原版安装包
        val scanDirs = ArrayList<File>()
        @Suppress("DEPRECATION")
        val dl = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
        if (dl != null) scanDirs.add(dl)
        if (extRoot != null) {
            scanDirs.add(File(extRoot, "Download/endmce"))
            scanDirs.add(File(extRoot, "Download/Endpix"))
        }
        for (d in scanDirs) {
            val g = File(d, "rw_game.apk")
            if (hasTilesets(g)) {
                val a = adopt(ctx, g)
                if (hasTilesets(a)) return a
            }
        }
        val rwName = Regex("(rusted[ _.-]*warfare|rw[ _.-]*game)", RegexOption.IGNORE_CASE)
        val namedCands = ArrayList<File>()
        for (d in scanDirs) {
            val files = try {
                d.listFiles { f -> f.isFile && f.length() > 1_000_000L &&
                    f.name.lowercase().let { it.endsWith(".apk") || it.endsWith(".zip") } }
            } catch (_: Throwable) { null } ?: continue
            for (f in files) if (rwName.containsMatchIn(f.name)) namedCands.add(f)
        }
        for (f in namedCands.sortedWith(
            compareByDescending<File> { if (it.name.equals("rw_game.apk", true)) 2 else if (it.name.endsWith(".apk", true)) 1 else 0 }
                .thenByDescending { it.lastModified() }
        )) {
            if (hasTilesets(f)) {
                val a = adopt(ctx, f)
                if (hasTilesets(a)) return a
            }
        }
        return null
    }

    private fun prune(ctx: Context) {
        try {
            val files = dir(ctx).listFiles { f ->
                f.isFile && (f.name.endsWith(".apk", true) || f.name.endsWith(".zip", true)) &&
                    !f.name.startsWith(".tmp")
            }?.sortedByDescending { it.lastModified() } ?: return
            var count = 0
            var total = 0L
            for (f in files) {
                count++
                if (count <= KEEP_MAX_FILES && total + f.length() <= KEEP_MAX_BYTES) {
                    total += f.length()
                } else {
                    try { f.delete() } catch (_: Throwable) { }
                }
            }
        } catch (_: Throwable) { }
    }
}
