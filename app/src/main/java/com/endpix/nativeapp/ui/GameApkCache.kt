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

    /** 校验文件是否像可用的原版安装包（含 assets/tilesets 下的 .tsx，大小 1MB..600MB）。 */
    private fun hasTilesets(f: File): Boolean =
        f.isFile && f.length() in 1_000_000L..600_000_000L && RwImport.hasTilesets(f)

    private fun isOwnSample(ctx: Context, f: File): Boolean {
        val d = dir(ctx).canonicalFile
        val c = try { f.canonicalFile } catch (_: Throwable) { f }
        return c.parentFile == d
    }

    private fun adopt(ctx: Context, f: File, displayName: String? = null): File {
        return try {
            if (isOwnSample(ctx, f)) {
                setLatest(ctx, f)
                f
            } else {
                val rawName = displayName?.takeIf { it.isNotBlank() } ?: f.name
                val nm = if (rawName.endsWith(".apk", true)) rawName
                         else rawName.substringBeforeLast('.') + ".apk"
                saveFile(ctx, f, nm, markLatest = true)
            }
        } catch (_: Throwable) { f }
    }

    /** 从已安装应用里找 Rusted Warfare（固定包名 / 标签匹配）并取其 APK 文件。 */
    private fun findInstalledGameApk(ctx: Context): File? {
        val pm = try { ctx.packageManager } catch (_: Throwable) { null } ?: return null
        val cands = ArrayList<File>()
        fun addApp(pkg: String) {
            try {
                val ai = pm.getApplicationInfo(pkg, 0)
                ai.sourceDir?.let { cands.add(File(it)) }
                ai.splitSourceDirs?.forEach { cands.add(File(it)) }
                ai.splitPublicSourceDirs?.forEach { cands.add(File(it)) }
            } catch (_: Throwable) { }
        }
        addApp("com.corrodinggames.rts")
        addApp("com.corrodinggames.rtsdemo")
        addApp("com.corrodinggames.rts.premium")
        try {
            for (ai in pm.getInstalledApplications(0)) {
                val pn = ai.packageName.lowercase()
                val label = try { ai.loadLabel(pm).toString().lowercase() } catch (_: Throwable) { "" }
                if (pn.contains("corrodinggames") || label.contains("rusted warfare") ||
                    label.contains("rustedwarfare")) {
                    ai.sourceDir?.let { cands.add(File(it)) }
                    ai.splitSourceDirs?.forEach { cands.add(File(it)) }
                }
            }
        } catch (_: Throwable) { }
        val seen = HashSet<String>()
        for (f in cands) {
            val key = try { f.canonicalPath } catch (_: Throwable) { f.absolutePath }
            if (!seen.add(key)) continue
            if (hasTilesets(f)) return f
        }
        return null
    }

    /**
     * 自动搜索设备里可用的原版安装包：
     *  1. Download/Documents/Desktop/QQ、TIM 接收目录等常见位置；
     *  2. 名字像 Rusted Warfare / rw_game 的 apk/zip 优先；
     *  3. Download 下其余 apk（最多 40 个）逐个校验 zip 内是否存在 assets/tilesets 下的 .tsx。
     * 必须在后台线程调用。
     */
    private fun findGameApkOnStorage(): File? {
        @Suppress("DEPRECATION")
        val root = android.os.Environment.getExternalStorageDirectory() ?: return null
        val scanDirs = ArrayList<File>()
        scanDirs.add(File(root, "Download"))
        scanDirs.add(File(root, "Downloads"))
        scanDirs.add(File(root, "Documents"))
        scanDirs.add(File(root, "Desktop"))
        scanDirs.add(File(root, "tencent/QQfile_recv"))
        scanDirs.add(File(root, "tencent/TIMfile_recv"))
        scanDirs.add(File(root, "Android/data/com.tencent.mobileqq/Tencent/QQfile_recv"))
        scanDirs.add(File(root, "Android/data/com.tencent.tim/Tencent/TIMfile_recv"))
        // 先看固定文件名
        for (d in scanDirs) {
            val g = File(d, "rw_game.apk")
            if (hasTilesets(g)) return g
        }
        val nameRe = Regex("(rusted[ _.-]*warfare|rw[ _.-]*game|corroding)", RegexOption.IGNORE_CASE)
        val named = ArrayList<File>()
        val otherApks = ArrayList<File>()
        val visited = HashSet<String>()
        val downloadDir = File(root, "Download")
        var visitedDirs = 0
        fun walk(dir: File, depth: Int) {
            if (depth < 0 || visitedDirs > 3000) return
            val key = try { dir.canonicalPath } catch (_: Throwable) { dir.absolutePath }
            if (!visited.add(key)) return
            val children = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
            visitedDirs++
            for (f in children) {
                val nm = f.name
                if (nm.startsWith(".")) continue
                if (f.isDirectory) {
                    val low = nm.lowercase()
                    if (low == "android" || low == "dcim" || low == "movies" || low == "music" ||
                        low == "pictures" || low == "cache" || low == "obb" || low == "miui" ||
                        low == "backups" || low == "alarms" || low == "notifications" ||
                        low == "ringtones" || low == "podcasts" || low == "audiobooks") continue
                    if (depth > 0) walk(f, depth - 1)
                } else if (f.isFile && f.length() in 1_000_000L..600_000_000L) {
                    val low = nm.lowercase()
                    if (low.endsWith(".apk") || low.endsWith(".zip")) {
                        if (nameRe.containsMatchIn(nm)) named.add(f)
                        else if (low.endsWith(".apk") && dir == downloadDir) otherApks.add(f)
                    }
                }
            }
        }
        for (d in scanDirs) walk(d, 3)
        // 根目录一层（有的用户把安装包放 /sdcard 根下）
        walk(root, 1)
        for (f in named.sortedWith(
            compareByDescending<File> { if (it.name.equals("rw_game.apk", true)) 2 else if (it.name.endsWith(".apk", true)) 1 else 0 }
                .thenByDescending { it.lastModified() }
        )) {
            if (hasTilesets(f)) return f
        }
        for (f in otherApks.sortedByDescending { it.lastModified() }.take(40)) {
            if (hasTilesets(f)) return f
        }
        return null
    }

    /**
     * 打开地图时自动搜索并加载原版游戏 APK 样品（提供地块集 TSX/PNG）：
     *  1. endpix 自己的样品副本 / 旧预设路径；
     *  2. 已安装的 Rusted Warfare 应用 APK；
     *  3. 设备存储自动搜索（Download、QQ/TIM 目录、常见目录与 /sdcard 根）。
     * 找到外部文件会自动复制到 endpix 的 game_sources 并记为最新样品；都找不到返回 null（由 UI 提示手动添加/重新搜索）。
     * 必须在后台线程调用。
     */
    fun resolveForMap(ctx: Context): File? {
        // 1) 自己的缓存样品 / 旧预设
        latest(ctx)?.takeIf { hasTilesets(it) }?.let { return it }
        val ownCands = ArrayList<File>()
        ctx.getExternalFilesDir(null)?.let { ownCands.add(File(it, "rw_game.apk")) }
        ownCands.add(File(ctx.cacheDir, "rw_game.apk"))
        for (f in ownCands) if (hasTilesets(f)) {
            val a = adopt(ctx, f)
            if (hasTilesets(a)) return a
        }
        // 2) 已安装的 Rusted Warfare
        findInstalledGameApk(ctx)?.let { f ->
            val a = adopt(ctx, f, "rw_game.apk")
            if (hasTilesets(a)) return a
        }
        // 3) 存储自动搜索
        findGameApkOnStorage()?.let { f ->
            val a = adopt(ctx, f)
            if (hasTilesets(a)) return a
        }
        return null
    }

    /** 手动添加安装包：保存并校验含 assets/tilesets 下的 .tsx 后设为最新样品；无效返回 null（不保留坏文件）。 */
    fun saveManual(ctx: Context, uri: Uri, displayName: String): File? {
        val saved = try {
            save(ctx, uri, displayName.ifBlank { "game.apk" }, markLatest = false)
        } catch (_: Throwable) { null } ?: return null
        if (!hasTilesets(saved)) {
            try { saved.delete() } catch (_: Throwable) { }
            return null
        }
        setLatest(ctx, saved)
        prune(ctx)
        return saved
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
