package com.endpix.nativeapp.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest

/**
 * 应用内更新：从 GitHub Releases 取最新 tag + 固定附件 endpix_native_latest.apk。
 * 不走 endpix.com。
 *
 * 下载状态全部落盘(filesDir/update + SharedPreferences)：
 *  - 退后台/进程被杀再回来：读到已下载字节数，按 HTTP Range 继续下，不从头开始；
 *  - 已经下完的 APK：校验大小/包名/可选 sha256 后显示「立即安装」，不再重新下载。
 */
object UpdateHub {
    private const val REPO = "rtjmjs-a11y/endpix-native"
    private const val ASSET = "endpix_native_latest.apk"
    private const val PREFS = "endpix_update"
    private val main = Handler(Looper.getMainLooper())

    var checking by mutableStateOf(false)
        private set
    var downloading by mutableStateOf(false)
        private set
    var progress by mutableIntStateOf(-1)
        private set
    var status by mutableStateOf(i18n("点「检查更新」获取最新版本"))
        private set
    var latestTag by mutableStateOf("")
        private set
    var hasUpdate by mutableStateOf(false)
        private set
    /** 安装包已下载并校验通过: UI 显示「立即安装」 */
    var readyToInstall by mutableStateOf(false)
        private set
    /** 有未下完的文件(中断/进程重启), 可继续下载 */
    var pausedPartial by mutableStateOf(false)
        private set

    private var apkUrl = ""
    private var expectedSize = 0L
    private var expectedSha = ""
    private var restoredFor: Context? = null
    private var lastBytesSaveMs = 0L

    private fun ui(block: () -> Unit) { main.post(block) }

    private fun prefsOf(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun apkFile(ctx: Context): File {
        val dir = File(ctx.filesDir, "update")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "endpix_update.apk")
    }

    private fun tagNumber(tag: String): Int =
        tag.trim().removePrefix("v").substringAfterLast('.').removePrefix("pn").toIntOrNull() ?: 0

    private fun currentVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    } catch (_: Throwable) { "" }

    private fun conn(u: String, follow: Boolean, useProxy: Boolean, connectMs: Int = 10000, readMs: Int = 15000): HttpURLConnection {
        val port = try { ProxyHub.activePort() } catch (_: Throwable) { 0 }
        val c = if (useProxy && port > 0) {
            URL(u).openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
        } else URL(u).openConnection()
        val h = c as HttpURLConnection
        h.connectTimeout = connectMs
        h.readTimeout = readMs
        h.instanceFollowRedirects = follow
        h.setRequestProperty("User-Agent", "endpix-updater")
        h.setRequestProperty("Accept", "application/vnd.github+json")
        return h
    }

    /** GitHub 的 latest 会 302 到 /releases/tag/<tag>; 不跟随重定向直接读 Location。 */
    private fun latestTagOnce(useProxy: Boolean): String {
        val h = conn("https://github.com/$REPO/releases/latest", false, useProxy)
        return try {
            val code = h.responseCode
            if (code in 300..399) {
                val loc = h.getHeaderField("Location") ?: ""
                loc.substringAfterLast("/tag/").substringBefore('?').substringBefore('/')
            } else ""
        } finally {
            h.disconnect()
        }
    }

    private fun latestTagFromApi(useProxy: Boolean): String {
        val h = conn("https://api.github.com/repos/$REPO/releases/latest", true, useProxy)
        return try {
            if (h.responseCode !in 200..299) return ""
            val txt = h.inputStream.bufferedReader().use { it.readText() }
            val m = Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").find(txt) ?: return ""
            m.groupValues[1]
        } finally {
            h.disconnect()
        }
    }

    /** 附件大小 + sha256(有的话): 用于"下载完整"的精确判断与校验。失败返回空。 */
    private fun assetInfoOnce(tag: String, useProxy: Boolean): Pair<Long, String> {
        val h = conn("https://api.github.com/repos/$REPO/releases/tags/$tag", true, useProxy)
        return try {
            if (h.responseCode !in 200..299) return Pair(0L, "")
            val txt = h.inputStream.bufferedReader().use { it.readText() }
            val assetsAt = txt.indexOf("\"assets\"")
            val nameAt = txt.indexOf("\"$ASSET\"", maxOf(0, assetsAt))
            if (nameAt < 0) return Pair(0L, "")
            val win = txt.substring(nameAt, minOf(txt.length, nameAt + 8000))
            val size = Regex("\"size\"\\s*:\\s*(\\d+)").find(win)
                ?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val sha = Regex("\"digest\"\\s*:\\s*\"sha256:([0-9a-fA-F]+)\"").find(win)
                ?.groupValues?.get(1)?.lowercase() ?: ""
            Pair(size, sha)
        } catch (_: Throwable) {
            Pair(0L, "")
        } finally {
            h.disconnect()
        }
    }

    private fun findLatestTag(): String {
        val port = try { ProxyHub.activePort() } catch (_: Throwable) { 0 }
        val order = if (port > 0) listOf(true, false) else listOf(false)
        for (p in order) {
            try { latestTagOnce(p).takeIf { it.isNotBlank() }?.let { return it } } catch (_: Throwable) { }
        }
        for (p in order) {
            try { latestTagFromApi(p).takeIf { it.isNotBlank() }?.let { return it } } catch (_: Throwable) { }
        }
        return ""
    }

    private fun persist(ctx: Context, state: String) {
        val f = apkFile(ctx)
        prefsOf(ctx).edit()
            .putString("state", state)
            .putString("tag", latestTag)
            .putString("url", apkUrl)
            .putLong("size", expectedSize)
            .putString("sha", expectedSha)
            .putLong("bytes", if (f.exists()) f.length() else 0L)
            .apply()
    }

    private fun saveBytesThrottled(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - lastBytesSaveMs < 1000L) return
        lastBytesSaveMs = now
        persist(ctx, "downloading")
    }

    private fun packageOk(ctx: Context, f: File): Boolean {
        if (!f.exists() || f.length() < 1_000_000L) return false
        if (expectedSize > 0 && f.length() != expectedSize) return false
        val info = ctx.packageManager.getPackageArchiveInfo(f.absolutePath, 0) ?: return false
        if (info.packageName != ctx.packageName) return false
        if (expectedSha.isNotEmpty()) {
            val sha = try {
                val md = MessageDigest.getInstance("SHA-256")
                f.inputStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        md.update(buf, 0, n)
                    }
                }
                md.digest().joinToString("") { "%02x".format(it) }
            } catch (_: Throwable) { "" }
            if (sha != expectedSha) return false
        }
        return true
    }

    /**
     * 进入应用/回前台时恢复上次的下载状态。
     * 已下完且校验通过 -> 「立即安装」; 有残缺文件 -> 「继续下载」。
     */
    fun restore(ctx: Context) {
        val app = ctx.applicationContext
        if (downloading) return   // 本进程里线程还活着, 不要覆盖状态
        if (restoredFor === app) return
        restoredFor = app
        val p = prefsOf(app)
        latestTag = p.getString("tag", "") ?: ""
        apkUrl = p.getString("url", "") ?: ""
        expectedSize = p.getLong("size", 0L)
        expectedSha = p.getString("sha", "") ?: ""
        val f = apkFile(app)
        val cur = currentVersion(app)
        val newer = latestTag.isNotBlank() && tagNumber(latestTag) > tagNumber(cur)
        hasUpdate = false
        readyToInstall = false
        pausedPartial = false
        progress = -1
        if (!newer) {
            // 已装到该版本(或更新): 旧的下载文件没有意义, 清掉, 不再弹"立即安装"
            if (f.exists()) { try { f.delete() } catch (_: Throwable) { } }
            // 同时清掉旧版本的 size/sha/url, 避免下次检查新版本时 API 失败沿用旧校验值导致反复重下
            latestTag = ""
            apkUrl = ""
            expectedSize = 0L
            expectedSha = ""
            persist(app, "idle")
            return
        }
        if (f.exists() && f.length() > 0) {
            if (packageOk(app, f)) {
                hasUpdate = true
                readyToInstall = true
                progress = 100
                status = i18n("更新 $latestTag 已下载完成，点「立即安装」",
                    "Update $latestTag downloaded. Tap “Install now”",
                    "Pembaruan $latestTag sudah diunduh. Ketuk “Pasang sekarang”", "Обновление $latestTag загружено. Нажмите «Установить сейчас»")
                persist(app, "ready")
            } else if (latestTag.isNotBlank()) {
                hasUpdate = true
                pausedPartial = true
                val total = if (expectedSize > 0) expectedSize else f.length()
                progress = if (total > 0) ((f.length() * 100) / total).toInt().coerceIn(0, 99) else 0
                status = i18n("更新下载中断（$progress%），点「继续下载」",
                    "Update download paused ($progress%). Tap “Resume”",
                    "Unduhan pembaruan terhenti ($progress%). Ketuk “Lanjutkan”", "Загрузка обновлений приостановлена ​​($progress%). Нажмите «Возобновить»")
            } else {
                try { f.delete() } catch (_: Throwable) { }
            }
        } else if (newer) {
            hasUpdate = true
            status = i18n("发现新版本 $latestTag（当前 $cur）",
                "New version $latestTag found (current $cur)",
                "Versi baru $latestTag ditemukan (saat ini $cur)", "Найдена новая версия $latestTag (текущая $cur)")
        }
    }

    fun check(ctx: Context, onResult: ((Boolean) -> Unit)? = null) {
        if (checking || downloading) return
        val app = ctx.applicationContext
        checking = true
        status = i18n("正在检查更新…")
        Thread {
            val tag = try { findLatestTag() } catch (_: Throwable) { "" }
            val cur = currentVersion(app)
            var size = 0L
            var sha = ""
            if (tag.isNotBlank() && tagNumber(tag) > tagNumber(cur)) {
                val port = try { ProxyHub.activePort() } catch (_: Throwable) { 0 }
                val order = if (port > 0) listOf(true, false) else listOf(false)
                for (p in order) {
                    val r = try { assetInfoOnce(tag, p) } catch (_: Throwable) { Pair(0L, "") }
                    if (r.first > 0L) { size = r.first; sha = r.second; break }
                }
            }
            ui {
                checking = false
                latestTag = tag
                var found = false
                if (tag.isBlank()) {
                    status = i18n("检查失败：请检查网络或代理")
                } else if (tagNumber(tag) > tagNumber(cur)) {
                    found = true
                    hasUpdate = true
                    apkUrl = "https://github.com/$REPO/releases/download/$tag/$ASSET"
                    val f = apkFile(app)
                    // 同一 tag 下资产被替换(sha/url 变了): 旧文件作废, 从 0 下
                    val oldTag = prefsOf(app).getString("tag", "") ?: ""
                    val oldSha = prefsOf(app).getString("sha", "") ?: ""
                    val oldUrl = prefsOf(app).getString("url", "") ?: ""
                    val sameTag = tag == oldTag && oldTag.isNotBlank()
                    // 切到新 tag 或本次 API 没拿到附件信息时, 不能沿用旧版本的 size/sha
                    // (否则 packageOk 永远按旧尺寸/旧 sha 判失败 -> 下载完成又删掉 -> 一直重新下载)
                    if (!sameTag) {
                        expectedSize = 0L
                        expectedSha = ""
                    }
                    val replaced = !sameTag ||
                                   (sha.isNotEmpty() && oldSha.isNotEmpty() && sha != oldSha) ||
                                   (oldUrl.isNotEmpty() && oldUrl != apkUrl)
                    if (replaced && f.exists()) {
                        try { f.delete() } catch (_: Throwable) { }
                        progress = -1
                    }
                    if (size > 0) expectedSize = size
                    if (sha.isNotEmpty()) expectedSha = sha
                    // 已有下完的文件(例如上次下完但没装) -> 继续显示立即安装
                    if (packageOk(app, f)) {
                        readyToInstall = true
                        pausedPartial = false
                        progress = 100
                        status = i18n("更新 $tag 已下载完成，点「立即安装」",
                            "Update $tag downloaded. Tap “Install now”",
                            "Pembaruan $tag sudah diunduh. Ketuk “Pasang sekarang”", "Обновление $tag загружено. Нажмите «Установить сейчас»")
                    } else if (f.exists() && f.length() > 0) {
                        pausedPartial = true
                        val total = if (expectedSize > 0) expectedSize else f.length()
                        progress = if (total > 0) ((f.length() * 100) / total).toInt().coerceIn(0, 99) else 0
                        status = i18n("更新下载中断（$progress%），点「继续下载」",
                            "Update download paused ($progress%). Tap “Resume”",
                            "Unduhan pembaruan terhenti ($progress%). Ketuk “Lanjutkan”", "Загрузка обновлений приостановлена ​​($progress%). Нажмите «Возобновить»")
                    } else {
                        readyToInstall = false
                        pausedPartial = false
                        progress = -1
                        status = i18n("发现新版本 $tag（当前 $cur）",
                            "New version $tag found (current $cur)",
                            "Versi baru $tag ditemukan (saat ini $cur)", "Найдена новая версия $tag (текущая $cur)")
                    }
                    persist(app, "idle")
                } else {
                    readyToInstall = false
                    pausedPartial = false
                    progress = -1
                    hasUpdate = false
                    apkUrl = ""
                    expectedSize = 0L
                    expectedSha = ""
                    val f = apkFile(app)
                    if (f.exists()) { try { f.delete() } catch (_: Throwable) { } }
                    persist(app, "idle")
                    status = i18n("已是最新版本 $cur", "Already up to date ($cur)", "Sudah versi terbaru ($cur)", "Уже актуально ($cur)")
                }
                onResult?.invoke(found)
            }
        }.start()
    }

    /** 已下载完成的包: 直接拉起安装器, 不再重新下载 */
    fun installNow(ctx: Context) {
        val app = ctx.applicationContext
        val f = apkFile(app)
        if (!packageOk(app, f)) {
            readyToInstall = false
            pausedPartial = f.exists() && f.length() > 0
            status = i18n("安装包不存在或校验失败，请重新下载")
            return
        }
        install(app, f)
    }

    fun downloadAndInstall(ctx: Context) {
        if (downloading || checking) return
        val app = ctx.applicationContext
        if (readyToInstall && packageOk(app, apkFile(app))) {
            install(app, apkFile(app))
            return
        }
        if (apkUrl.isBlank()) {
            status = i18n("请先检查更新")
            return
        }
        downloading = true
        pausedPartial = false
        val f0 = apkFile(app)
        if (progress < 0) progress = if (f0.exists() && expectedSize > 0)
            ((f0.length() * 100) / expectedSize).toInt().coerceIn(0, 99) else 0
        status = if (f0.exists() && f0.length() > 0) i18n("正在继续下载更新…") else i18n("正在下载更新…")
        Thread { runDownload(app) }.start()
    }

    private fun logLine(ctx: Context, msg: String) {
        try {
            val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
            val lf = File(dir, "update_log.txt")
            if (lf.length() > 512 * 1024) { try { lf.delete() } catch (_: Throwable) { } }
            val ts = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            lf.appendText("$ts $msg\n")
        } catch (_: Throwable) { }
    }

    /** 线路测速: 试取前 192KB, 返回 KB/s; 不可用返回 -1. */
    private fun probeRoute(url: String, useProxy: Boolean): Long {
        var h: HttpURLConnection? = null
        return try {
            h = conn(url, true, useProxy, connectMs = 5000, readMs = 5000)
            h.setRequestProperty("Range", "bytes=0-196607")
            val code = h.responseCode
            if (code !in 200..299) return -1
            var got = 0L
            val t0 = System.currentTimeMillis()
            h.inputStream.use { input ->
                val buf = ByteArray(32 * 1024)
                while (got < 196608L) {
                    val n = input.read(buf)
                    if (n < 0) break
                    got += n
                    if (System.currentTimeMillis() - t0 > 5000L) break
                }
            }
            val ms = (System.currentTimeMillis() - t0).coerceAtLeast(100L)
            if (got < 8192L) -1 else (got * 1000L / ms) / 1024L
        } catch (_: Throwable) { -1 } finally {
            try { h?.disconnect() } catch (_: Throwable) { }
        }
    }

    private fun runDownload(ctx: Context) {
        val f = apkFile(ctx)
        val startedAt = System.currentTimeMillis()
        logLine(ctx, "start v=${currentVersion(ctx)} tag=$latestTag size=$expectedSize sha=${expectedSha.take(16)} url=$apkUrl")
        var wake: android.os.PowerManager.WakeLock? = null
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            wake = pm?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "endpix:update")
            wake?.setReferenceCounted(false)
            wake?.acquire(20 * 60 * 1000L)
        } catch (_: Throwable) { wake = null }
        var ok = false
        var lastErr = i18n("网络错误")
        try {
            val r = downloadWithRetry(ctx, f)
            ok = r.first
            lastErr = r.second
        } catch (e: Throwable) {
            lastErr = e.message ?: "error"
        } finally {
            try { wake?.release() } catch (_: Throwable) { }
            logLine(ctx, "done ok=$ok elapsed=${(System.currentTimeMillis() - startedAt) / 1000}s file=${if (f.exists()) f.length() else 0} err=$lastErr")
        }
        if (ok) {
            persist(ctx, "ready")
            ui {
                progress = 100
                readyToInstall = true
                pausedPartial = false
                downloading = false
                status = i18n("下载完成，正在打开安装器…")
            }
            install(ctx, f)
        } else {
            persist(ctx, "paused")
            ui {
                downloading = false
                readyToInstall = false
                pausedPartial = f.exists() && f.length() > 0
                if (expectedSize > 0 && f.exists()) {
                    progress = ((f.length() * 100) / expectedSize).toInt().coerceIn(0, 99)
                }
                status = if (pausedPartial)
                    i18n("下载中断（$progress%）：$lastErr，可点「继续下载」",
                        "Download paused ($progress%): $lastErr. Tap “Resume”",
                        "Unduhan terhenti ($progress%): $lastErr. Ketuk “Lanjutkan”", "Загрузка приостановлена ​​($progress%): $lastErr. Нажмите «Возобновить»")
                else i18n("下载失败：$lastErr", "Download failed: $lastErr",
                    "Unduhan gagal: $lastErr", "Загрузка не удалась: $lastErr")
            }
        }
    }

    /**
     * 多线路 + 自动续传下载:
     *  - 先用 Range 头测速, 按速度排序线路(直连/镜像);
     *  - 线路断了就从文件真实长度 Range 续传, 只要还在出字节就一直换线路重试;
     *  - 速度看门狗: 单条线路 20s 平均 <3KB/s 就放弃换下一条(保留已写字节);
     *  - 连续 3 分钟没有任何新字节或总时长超 15 分钟才失败;
     *  - 每步写到 externalFilesDir/update_log.txt 供排查.
     */
    private fun downloadWithRetry(ctx: Context, f: File): Pair<Boolean, String> {
        var lastErr = i18n("网络错误")
        val t0All = System.currentTimeMillis()
        var start0 = if (f.exists()) f.length() else 0L
        if (start0 > 0 && expectedSize > 0 && start0 >= expectedSize) {
            if (packageOk(ctx, f)) return Pair(true, "")
            try { f.delete() } catch (_: Throwable) { }
            start0 = 0
        }
        val port = try { ProxyHub.activePort() } catch (_: Throwable) { 0 }
        val rawRoutes = ArrayList<Pair<String, Boolean>>()
        if (apkUrl.isNotBlank()) {
            if (port > 0) rawRoutes.add(apkUrl to true)
            rawRoutes.add(apkUrl to false)
            rawRoutes.add("https://ghfast.top/$apkUrl" to false)
            rawRoutes.add("https://gh-proxy.com/$apkUrl" to false)
        }
        val routes = rawRoutes.distinct()
        ui { status = i18n("正在检测更新线路…", "Checking update mirrors…", "Memeriksa mirror pembaruan…", "Проверка зеркал обновления…") }
        // 测速排序(并行开销小: 每条最多 5s)
        val probed = routes.map { r ->
            val sp = probeRoute(r.first, r.second)
            logLine(ctx, "probe ${if (r.second) "proxy" else "direct"} ${r.first.take(76)} -> ${if (sp < 0) "fail" else "${sp}KB/s"}")
            Triple(r.first, r.second, sp)
        }
        val ranked = probed.filter { it.third >= 0 }.sortedByDescending { it.third }
            .map { it.first to it.second }
            .ifEmpty { routes }
        val idxOf = HashMap<String, Int>()
        ranked.forEachIndexed { i, r -> idxOf[r.first + "|" + r.second] = i + 1 }
        var lastProgressMs = System.currentTimeMillis()
        var attempt = 0
        var round = 0
        var badFullCount = 0
        val idleCapMs = 180_000L
        val hardCapMs = 15 * 60 * 1000L
        while (true) {
            if (System.currentTimeMillis() - lastProgressMs > idleCapMs) {
                lastErr = i18n("连续 3 分钟没有下载进度", "No download progress for 3 minutes", "Tidak ada kemajuan unduhan selama 3 menit", "Нет прогресса загрузки в течение 3 минут.")
                break
            }
            if (System.currentTimeMillis() - t0All > hardCapMs) {
                lastErr = i18n("下载总时长超过 15 分钟", "Download exceeded 15 minutes", "Unduhan melebihi 15 menit", "Загрузка превысила 15 минут")
                break
            }
            round++
            var roundWrote = 0L
            for ((u, useProxy) in ranked) {
                if (System.currentTimeMillis() - lastProgressMs > idleCapMs) break
                if (System.currentTimeMillis() - t0All > hardCapMs) break
                attempt++
                var start = if (f.exists()) f.length() else 0L
                if (start > 0 && expectedSize > 0 && start >= expectedSize) {
                    if (packageOk(ctx, f)) return Pair(true, "")
                    try { f.delete() } catch (_: Throwable) { }
                    start = 0
                }
                val routeNo = idxOf[u + "|" + useProxy] ?: 1
                ui {
                    status = when {
                        routeNo > 1 -> i18n("正在下载更新（备用线路 $routeNo/${ranked.size}）…",
                            "Downloading update (mirror $routeNo/${ranked.size})…",
                            "Mengunduh pembaruan (mirror $routeNo/${ranked.size})…", "Загрузка обновления (зеркало $routeNo/${ranked.size})…")
                        else -> if (start > 0) i18n("正在继续下载更新…") else i18n("正在下载更新…")
                    }
                }
                var wrote = 0L
                var h: HttpURLConnection? = null
                var abortSlow = false
                try {
                    h = conn(u, true, useProxy)
                    if (start > 0) h.setRequestProperty("Range", "bytes=$start-")
                    val code = h.responseCode
                    if (code !in 200..299) {
                        lastErr = i18n("线路返回 HTTP $code", "Mirror returned HTTP $code",
                            "Mirror mengembalikan HTTP $code", "Зеркало вернуло HTTP $code")
                        logLine(ctx, "try#$attempt r$round http=$code start=$start url=${u.take(72)}")
                    } else {
                        var append = start > 0 && code == 206
                        var routeMismatch = false
                        val cr = h.getHeaderField("Content-Range") ?: ""
                        if (append && expectedSize > 0) {
                            val from = Regex("bytes\\s+(\\d+)-").find(cr)
                                ?.groupValues?.get(1)?.toLongOrNull()
                            if (from != null && from != start) append = false
                            val totCr = Regex("/(\\d+)\\s*$").find(cr)?.groupValues?.get(1)?.toLongOrNull()
                            if (totCr != null && totCr != expectedSize) routeMismatch = true
                        } else if (expectedSize > 0 && code == 206) {
                            val totCr = Regex("/(\\d+)\\s*$").find(cr)?.groupValues?.get(1)?.toLongOrNull()
                            if (totCr != null && totCr != expectedSize) routeMismatch = true
                        }
                        if (routeMismatch) {
                            lastErr = i18n("线路缓存版本不一致", "Mirror cache version mismatch", "Versi cache mirror tidak cocok", "Несоответствие версии зеркального кэша")
                            logLine(ctx, "try#$attempt r$round mismatch cr=$cr expected=$expectedSize")
                        } else {
                            if (!append) start = 0
                            val remain = h.contentLengthLong
                            val total = when {
                                expectedSize > 0 -> expectedSize
                                remain > 0 -> start + remain
                                else -> 0L
                            }
                            if (expectedSize <= 0 && total > 0) expectedSize = total
                            val t0 = System.currentTimeMillis()
                            var lastUiMs = 0L
                            FileOutputStream(f, append).use { o ->
                                h.inputStream.use { input ->
                                    val buf = ByteArray(64 * 1024)
                                    var read = start
                                    var lastPct = -1
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        o.write(buf, 0, n)
                                        wrote += n
                                        val nowMs = System.currentTimeMillis()
                                        lastProgressMs = nowMs
                                        read += n
                                        if (total > 0) {
                                            val pct = ((read * 100) / total).toInt().coerceIn(0, 100)
                                            if (nowMs - lastUiMs >= 1000L || pct != lastPct) {
                                                lastUiMs = nowMs
                                                lastPct = pct
                                                val secs = ((nowMs - t0) / 1000L).coerceAtLeast(1L)
                                                val kbps = wrote / 1024L / secs
                                                ui {
                                                    progress = pct
                                                    if (downloading) status = i18n(
                                                        "正在下载更新… $pct%（${kbps}KB/s）",
                                                        "Downloading update… $pct% (${kbps}KB/s)",
                                                        "Mengunduh pembaruan… $pct% (${kbps}KB/s)", "Загрузка обновления… $pct% (${kbps}КБ/с)")
                                                }
                                            }
                                        }
                                        saveBytesThrottled(ctx)
                                        // 速度看门狗: 20 秒平均不足 3KB/s 且还没下完 -> 放弃这条线路, 保留已写字节
                                        val el = nowMs - t0
                                        if (el > 20_000L && (total <= 0 || read < total) && wrote < el * 3L) {
                                            abortSlow = true
                                            break
                                        }
                                    }
                                }
                                o.flush()
                            }
                            if (packageOk(ctx, f)) return Pair(true, "")
                            if (abortSlow) {
                                lastErr = i18n("线路速度过慢，已切换线路", "Route too slow, switching",
                                    "Rute terlalu lambat, beralih", "Маршрут слишком медленный, переключение")
                            } else if (expectedSize > 0 && f.length() < expectedSize) {
                                lastErr = i18n("线路中断（已下 ${f.length() * 100 / expectedSize}%）",
                                    "Mirror dropped (${f.length() * 100 / expectedSize}% downloaded)",
                                    "Mirror terputus (${f.length() * 100 / expectedSize}% terunduh)", "Зеркало упало (${f.length() * 100 / expectedSize}% d загружено)")
                            } else {
                                lastErr = i18n("下载文件不完整")
                            }
                            logLine(ctx, "try#$attempt r$round code=$code start=$start wrote=$wrote file=${if (f.exists()) f.length() else 0} slow=$abortSlow")
                        }
                    }
                } catch (e: Throwable) {
                    lastErr = e.message ?: i18n("网络错误")
                    logLine(ctx, "try#$attempt r$round start=$start wrote=$wrote ex=${e.javaClass.simpleName}:${e.message}")
                } finally {
                    try { h?.disconnect() } catch (_: Throwable) { }
                }
                roundWrote += wrote
                // 超出预期大小或到预期但校验不过(坏包/镜像缓存旧版本) 立即作废;
                // 连续 3 次下满仍校验失败就停止, 不再无限换线路重下直到 15 分钟超时
                if (f.exists() && expectedSize > 0 && f.length() >= expectedSize) {
                    if (f.length() > expectedSize || !packageOk(ctx, f)) {
                        badFullCount++
                        logLine(ctx, "verify fail full=$badFullCount file=${f.length()} expected=$expectedSize sha=${expectedSha.take(16)}")
                        try { f.delete() } catch (_: Throwable) { }
                        if (badFullCount >= 3) {
                            lastErr = i18n("下载的安装包校验失败，请检查网络或稍后重试",
                                "Downloaded package failed verification; check network and retry later",
                                "Paket unduhan gagal diverifikasi; periksa jaringan atau coba lagi nanti",
                                "Загруженный пакет не прошёл проверку; проверьте сеть или повторите позже")
                            return Pair(false, lastErr)
                        }
                    }
                }
            }
            if (System.currentTimeMillis() - t0All > hardCapMs) {
                lastErr = i18n("下载总时长超过 15 分钟", "Download exceeded 15 minutes", "Unduhan melebihi 15 menit", "Загрузка превысила 15 минут")
                break
            }
            if (roundWrote == 0L) {
                if (System.currentTimeMillis() - lastProgressMs > idleCapMs) break
                if (round > 40) {
                    lastErr = i18n("多轮重试仍无响应", "No response after many retries", "Tidak ada respons setelah banyak percobaan", "Нет ответа после многих попыток")
                    break
                }
                try { Thread.sleep(1500) } catch (_: InterruptedException) { }
            }
        }
        return Pair(false, lastErr)
    }

    private fun install(ctx: Context, f: File) {
        logLine(ctx, "install launch file=${f.length()} pkg=${f.absolutePath}")
        try {
            val uri: Uri = FileProvider.getUriForFile(
                ctx, ctx.packageName + ".fileprovider", f
            )
            val i = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            ui { status = i18n("已打开系统安装器，请确认安装") }
        } catch (e: Throwable) {
            logLine(ctx, "install fail ex=${e.javaClass.simpleName}:${e.message}")
            ui { status = i18n("无法打开安装器：${e.message ?: "请允许安装未知应用"}",
                "Cannot open installer: ${e.message ?: "Allow installing unknown apps"}",
                "Tidak bisa membuka installer: ${e.message ?: "Izinkan pemasangan aplikasi tak dikenal"}", "Невозможно открыть установщик: ${e.message ?: "Allow installing unknown apps"}") }
        }
    }
}
