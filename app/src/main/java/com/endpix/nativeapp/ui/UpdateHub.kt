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
    private const val REPO = "rtjmjs-a11y/endpix-native-releases"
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

    private fun conn(u: String, follow: Boolean, useProxy: Boolean): HttpURLConnection {
        val port = try { ProxyHub.activePort() } catch (_: Throwable) { 0 }
        val c = if (useProxy && port > 0) {
            URL(u).openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
        } else URL(u).openConnection()
        val h = c as HttpURLConnection
        h.connectTimeout = 10000
        h.readTimeout = 15000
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
            val nameAt = txt.indexOf("\"$ASSET\"")
            if (nameAt < 0) return Pair(0L, "")
            val win = txt.substring(nameAt, minOf(txt.length, nameAt + 3000))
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
                    "Pembaruan $latestTag sudah diunduh. Ketuk “Pasang sekarang”")
                persist(app, "ready")
            } else if (latestTag.isNotBlank()) {
                hasUpdate = true
                pausedPartial = true
                val total = if (expectedSize > 0) expectedSize else f.length()
                progress = if (total > 0) ((f.length() * 100) / total).toInt().coerceIn(0, 99) else 0
                status = i18n("更新下载中断（$progress%），点「继续下载」",
                    "Update download paused ($progress%). Tap “Resume”",
                    "Unduhan pembaruan terhenti ($progress%). Ketuk “Lanjutkan”")
            } else {
                try { f.delete() } catch (_: Throwable) { }
            }
        } else if (newer) {
            hasUpdate = true
            status = i18n("发现新版本 $latestTag（当前 $cur）",
                "New version $latestTag found (current $cur)",
                "Versi baru $latestTag ditemukan (saat ini $cur)")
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
                    val oldSha = prefsOf(app).getString("sha", "") ?: ""
                    val oldUrl = prefsOf(app).getString("url", "") ?: ""
                    val replaced = (sha.isNotEmpty() && oldSha.isNotEmpty() && sha != oldSha) ||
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
                            "Pembaruan $tag sudah diunduh. Ketuk “Pasang sekarang”")
                    } else if (f.exists() && f.length() > 0) {
                        pausedPartial = true
                        val total = if (expectedSize > 0) expectedSize else f.length()
                        progress = if (total > 0) ((f.length() * 100) / total).toInt().coerceIn(0, 99) else 0
                        status = i18n("更新下载中断（$progress%），点「继续下载」",
                            "Update download paused ($progress%). Tap “Resume”",
                            "Unduhan pembaruan terhenti ($progress%). Ketuk “Lanjutkan”")
                    } else {
                        readyToInstall = false
                        pausedPartial = false
                        progress = -1
                        status = i18n("发现新版本 $tag（当前 $cur）",
                            "New version $tag found (current $cur)",
                            "Versi baru $tag ditemukan (saat ini $cur)")
                    }
                    persist(app, "idle")
                } else {
                    readyToInstall = false
                    pausedPartial = false
                    progress = -1
                    hasUpdate = false
                    val f = apkFile(app)
                    if (f.exists()) { try { f.delete() } catch (_: Throwable) { } }
                    persist(app, "idle")
                    status = i18n("已是最新版本 $cur", "Already up to date ($cur)", "Sudah versi terbaru ($cur)")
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

    private fun runDownload(ctx: Context) {
        val f = apkFile(ctx)
        var ok = false
        var start = if (f.exists()) f.length() else 0L
        // 文件比预期还大/等于预期: 先校验, 坏了就重下
        if (start > 0 && expectedSize > 0 && start >= expectedSize) {
            if (packageOk(ctx, f)) {
                ui {
                    progress = 100
                    readyToInstall = true
                    pausedPartial = false
                    downloading = false
                    status = i18n("更新已下载完成，点「立即安装」")
                }
                persist(ctx, "ready")
                install(ctx, f)
                return
            }
            try { f.delete() } catch (_: Throwable) { }
            start = 0
        }
        val port = try { ProxyHub.activePort() } catch (_: Throwable) { 0 }
        // 实测(2026-11-29 本机): github 直连 200 / ghfast.top 200 / gh-proxy.com 200;
        // ghproxy.net 长期超时, 不再放在线路列表里白白等 10s。
        val urls = listOf(
            apkUrl,
            "https://ghfast.top/$apkUrl",
            "https://gh-proxy.com/$apkUrl"
        ).distinct()
        var lastErr = i18n("网络错误")
        // VPN/线路切换时连接会中途断: 每次尝试都从**文件真实长度**续传(Range),
        // 连续多次 0 进度就停下报错, 不再无限换线路。
        var zeroProgressStreak = 0
        // 空闲超时(不是总时限): VPN 慢但一直在走就继续下, 连续 2 分钟没有任何新字节才放弃
        var lastProgressMs = System.currentTimeMillis()
        outer@ for ((idx, u) in urls.withIndex()) {
            if (ok) break
            ui {
                status = when {
                    idx > 0 -> i18n("正在下载更新（备用线路 ${idx + 1}/${urls.size}）…",
                        "Downloading update (mirror ${idx + 1}/${urls.size})…",
                        "Mengunduh pembaruan (mirror ${idx + 1}/${urls.size})…")
                    else -> if (start > 0) i18n("正在继续下载更新…") else i18n("正在下载更新…")
                }
            }
            val order = if (u == apkUrl && port > 0) listOf(true, false) else listOf(false)
            for (p in order) {
                if (ok) break
                if (System.currentTimeMillis() - lastProgressMs > 120_000L) {
                    lastErr = i18n("连续 2 分钟没有下载进度")
                    break@outer
                }
                // 续传点 = 当前文件长度; 已到预期大小则先校验, 通过就直接完成, 坏了清掉重来
                start = if (f.exists()) f.length() else 0L
                if (start > 0 && expectedSize > 0 && start >= expectedSize) {
                    if (packageOk(ctx, f)) { ok = true; break }
                    try { f.delete() } catch (_: Throwable) { }
                    start = 0
                }
                var wrote = 0L
                var h: HttpURLConnection? = null
                try {
                    h = conn(u, true, p)
                    if (start > 0) h.setRequestProperty("Range", "bytes=$start-")
                    val code = h.responseCode
                    if (code !in 200..299) {
                        lastErr = i18n("线路返回 HTTP $code", "Mirror returned HTTP $code",
                            "Mirror mengembalikan HTTP $code")
                    } else {
                        var append = start > 0 && code == 206
                        if (append && expectedSize > 0) {
                            // 206 但 Content-Range 起点不对: 按不支持续传处理, 从头写
                            val cr = h.getHeaderField("Content-Range") ?: ""
                            val from = Regex("bytes\\s+(\\d+)-").find(cr)
                                ?.groupValues?.get(1)?.toLongOrNull()
                            if (from != null && from != start) append = false
                        }
                        if (!append) start = 0   // 服务器不支持 Range/起点不对: 从头写
                        val remain = h.contentLengthLong
                        val total = when {
                            expectedSize > 0 -> expectedSize
                            remain > 0 -> start + remain
                            else -> 0L
                        }
                        if (expectedSize <= 0 && total > 0) expectedSize = total
                        // 边写边落盘: 中途被杀/线路切换也能从当前字节继续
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
                                    lastProgressMs = System.currentTimeMillis()
                                    read += n
                                    if (total > 0) {
                                        val pct = ((read * 100) / total).toInt().coerceIn(0, 100)
                                        if (pct != lastPct) {
                                            lastPct = pct
                                            val shown = pct
                                            ui { progress = shown }
                                        }
                                    }
                                    saveBytesThrottled(ctx)
                                }
                            }
                            o.flush()
                        }
                        if (packageOk(ctx, f)) {
                            ok = true
                            break
                        }
                        lastErr = if (expectedSize > 0 && f.length() < expectedSize)
                            i18n("线路中断（已下 ${f.length() * 100 / expectedSize}%）",
                                "Mirror dropped (${f.length() * 100 / expectedSize}% downloaded)",
                                "Mirror terputus (${f.length() * 100 / expectedSize}% terunduh)")
                        else i18n("下载文件不完整")
                    }
                } catch (e: Throwable) {
                    lastErr = e.message ?: i18n("网络错误")
                } finally {
                    try { h?.disconnect() } catch (_: Throwable) { }
                }
                if (ok) break
                // 本次尝试后真实文件长度; 超出预期大小或已到预期但校验不过(坏包)立即作废
                if (f.exists() && expectedSize > 0 && f.length() >= expectedSize) {
                    if (f.length() > expectedSize || !packageOk(ctx, f)) {
                        try { f.delete() } catch (_: Throwable) { }
                    }
                }
                if (wrote > 0) zeroProgressStreak = 0 else zeroProgressStreak++
                if (zeroProgressStreak >= 3) {
                    lastErr = i18n("连续 ${zeroProgressStreak} 次线路无响应或中断",
                        "No response or dropped $zeroProgressStreak times in a row",
                        "Tidak ada respons atau terputus $zeroProgressStreak kali berturut-turut")
                    break@outer
                }
            }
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
                        "Unduhan terhenti ($progress%): $lastErr. Ketuk “Lanjutkan”")
                else i18n("下载失败：$lastErr", "Download failed: $lastErr",
                    "Unduhan gagal: $lastErr")
            }
        }
    }

    private fun install(ctx: Context, f: File) {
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
            ui { status = i18n("无法打开安装器：${e.message ?: "请允许安装未知应用"}",
                "Cannot open installer: ${e.message ?: "Allow installing unknown apps"}",
                "Tidak bisa membuka installer: ${e.message ?: "Izinkan pemasangan aplikasi tak dikenal"}") }
        }
    }
}
