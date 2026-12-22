package com.endpix.nativeapp.ui

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

// ===== Pinterest 代理: 内置 Xray 内核 + 机场订阅(免费公共源/手动) + 只给浏览器走代理 =====
// Xray 为 MPL-2.0; 二进制以 libxray.so 放进 jniLibs, 运行期从 nativeLibraryDir 执行
object ProxyHub {
    data class Node(
        val uri: String,
        val name: String,
        val proto: String,
        val host: String,
        val port: Int,
        // 导入的 Xray/v2ray JSON outbound 原文; 非空时直接使用该 outbound 配置
        val rawConfig: String = ""
    )

    // 经该节点的实测吞吐(Kbps), 不是线路标称上限; 免费节点会浮动
    data class Speed(val downKbps: Int, val upKbps: Int, val ts: Long)

    val builtinSources = listOf(
        "https://gh-proxy.com/https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/main/top100.txt",
        "https://gh-proxy.com/https://raw.githubusercontent.com/Au1rxx/free-vpn-subscriptions/main/output/v2ray-base64.txt",
        "https://gh-proxy.com/https://raw.githubusercontent.com/peasoft/NoMoreWalls/master/list.txt",
        "https://gh-proxy.com/https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/all_sub.txt",
        "https://gh-proxy.com/https://raw.githubusercontent.com/rtwo2/FastNodes/main/sub/top.txt",
        "https://gh-proxy.com/https://raw.githubusercontent.com/rtwo2/FastNodes/main/sub/verified.txt"
    )

    private const val BASE_PORT = 10800
    private const val MAX_NODES = 520

    var nodes by mutableStateOf<List<Node>>(emptyList())
        private set
    var pings by mutableStateOf<Map<Int, Int>>(emptyMap())
        private set
    // 每个节点上次实测的上下行吞吐(按 node.uri 缓存, 重启可恢复)
    var speeds by mutableStateOf<Map<String, Speed>>(emptyMap())
        private set
    var speedTesting by mutableStateOf<Set<String>>(emptySet())
        private set
    // 测速后只保留可用节点: 记录可用下标并落盘, 下次启动直接加载这批
    var goodIdx by mutableStateOf<Set<Int>>(emptySet())
        private set
    // 自动寻找来的订阅源(机场): 联网搜索结果验证后落盘, 参与后续每次抓取
    var autoSourceCount by mutableIntStateOf(0)
        private set
    var discovering by mutableStateOf(false)
        private set
    var autoDiscoverOn by mutableStateOf(true)
        private set
    var selected by mutableIntStateOf(-1)
        private set
    var running by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(false)
        private set
    // 系统 VPN 已连通且有效: 关掉本机订阅代理走 VPN, 避免双重代理
    var vpnActive by mutableStateOf(false)
        private set
    private var vpnWatchStarted = false
    var busy by mutableStateOf(false)
        private set
    var status by mutableStateOf(i18n("请导入代理文件", "Import a proxy file", "Impor file proksi", "Импортировать прокси-файл"))
        private set
    var importedName by mutableStateOf("")
        private set
    var dialogOpen by mutableStateOf(false)
    // MainActivity 注入: 打开系统文件选择器(SAF 可能重建 Activity, 所以注册在 Activity 层)
    var onPickFile: (() -> Unit)? = null
    // 首次解锁条件: 长按代理按钮 10 秒; 解锁后写入 prefs, 之后不再拦
    var unlocked by mutableStateOf(false)
        private set
    var unlockHoldMs by mutableStateOf(0L)   // 当前长按进度(UI 用)
    // 自动连接完成后要打开的地址(为空则打开 Pinterest)
    private var pendingNav: String? = null

    private var host: Context? = null
    private var inited = false
    private var proc: Process? = null
    private var manualSubs: MutableList<String> = mutableListOf()
    private var autoSources: MutableList<String> = mutableListOf()
    private var lastDiscoveryMs = 0L
    private var lastConnectFailed = false
    private val DISCOVER_GAP_MS = 6L * 60 * 60 * 1000
    private val GOOD_TTL_MS = 7L * 24 * 60 * 60 * 1000
    // 可用节点最后可用时间(uri -> 毫秒); 超过 7 天没再可用就从保存列表移除
    private val goodSince = HashMap<String, Long>()
    private var coreLog = StringBuilder()
    private val mainExec = java.util.concurrent.Executor { r ->
        Handler(Looper.getMainLooper()).post(r)
    }

    fun init(ctx: Context) {
        host = ctx
        startVpnWatch(ctx.applicationContext)
        if (inited) return
        inited = true
        loadSpeeds(ctx)
        val p = ctx.getSharedPreferences("endpix", Context.MODE_PRIVATE)
        manualSubs = (p.getString("proxySubs", "") ?: "").split('\n')
            .filter { it.isNotBlank() }.toMutableList()
        autoSourceCount = 0
        lastDiscoveryMs = p.getLong("proxyLastDiscovery", 0L)
        lastConnectFailed = p.getBoolean("proxyLastConnectFailed", false)
        importedName = p.getString("proxyImportName", "") ?: ""
        loadImportedNodes(ctx)
        selected = p.getInt("proxySel", -1).coerceIn(-1, nodes.size - 1)
        unlocked = p.getBoolean("proxyUnlocked", false)
        // 上次进程可能留下 WebView 代理覆盖(指向已退出的内核), 新进程先清掉, 避免所有网页都卡死
        running = false
        enabled = false
        applyBrowserProxy(false, 0)
        status = when {
            nodes.isNotEmpty() -> i18n(
                "已导入 ${nodes.size} 个节点" + importedName.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty(),
                "Imported ${nodes.size} nodes" + importedName.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty(),
                "${nodes.size} node diimpor" + importedName.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty(),
                "Импортировано узлов: ${nodes.size}" + importedName.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
            )
            else -> i18n("请导入代理文件", "Import a proxy file", "Impor file proksi", "Импортировать прокси-файл")
        }
    }

    fun manualSubList(): List<String> = manualSubs

    fun addManualSub(url: String) {
        val u = url.trim()
        if (u.isEmpty()) return
        if (!manualSubs.contains(u)) {
            manualSubs.add(u)
            saveSubs()
        }
    }

    fun removeManualSub(url: String) {
        manualSubs.remove(url)
        saveSubs()
    }

    private fun saveSubs() {
        host?.getSharedPreferences("endpix", Context.MODE_PRIVATE)
            ?.edit()?.putString("proxySubs", manualSubs.joinToString("\n"))?.apply()
    }

    // ---------- 导入代理文件 ----------
    // 支持: Xray/v2ray JSON 配置(outbounds 或多个 outbound)、Clash/mihomo YAML 的 proxies 列表、
    // vmess/vless/trojan/ss 节点链接文本或订阅(Base64/纯文本)。
    private fun importedFile(ctx: Context) = File(ctx.filesDir, "proxy_imported_nodes.json")

    fun hasNodes(): Boolean = nodes.isNotEmpty()

    fun requestPickFile() {
        val f = onPickFile
        if (f != null) f()
        else status = i18n("无法打开文件选择器", "Unable to open the file picker",
            "Tidak dapat membuka pemilih file", "Невозможно открыть средство выбора файлов")
    }

    /** 调试/清理: 删除已导入的代理文件缓存并停止代理. */
    fun clearImported(ctx: Context) {
        stop(ctx)
        nodes = emptyList()
        pings = emptyMap()
        goodIdx = emptySet()
        speedTesting = emptySet()
        selected = -1
        importedName = ""
        pendingNav = null
        try { importedFile(ctx).delete() } catch (_: Throwable) { }
        ctx.getSharedPreferences("endpix", Context.MODE_PRIVATE).edit()
            .remove("proxyImportName").putInt("proxySel", -1).apply()
        lastConnectFailed = false
        status = i18n("请导入代理文件", "Import a proxy file", "Impor file proksi", "Импортировать прокси-файл")
    }

    private fun readUriText(ctx: Context, uri: Uri): Pair<String, String> {
        var name = ""
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: ""
            }
        } catch (_: Throwable) { }
        if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/') ?: "proxy.txt"
        val ins = ctx.contentResolver.openInputStream(uri) ?: throw IllegalStateException(i18n("无法读取文件", "Cannot read file", "Tidak dapat membaca file", "Не удалось прочитать файл"))
        val maxBytes = 8 * 1024 * 1024
        val out = java.io.ByteArrayOutputStream()
        ins.use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val r = input.read(buf)
                if (r < 0) break
                if (out.size() + r > maxBytes) throw IllegalStateException(i18n("文件过大（>8MB）", "File too large (>8MB)", "Berkas terlalu besar (>8MB)", "Файл слишком большой (>8 МБ)"))
                out.write(buf, 0, r)
            }
        }
        return name to String(out.toByteArray(), Charsets.UTF_8)
    }

    fun importFromUri(ctx: Context, uri: Uri) {
        if (busy) {
            status = i18n("正在处理，稍后再导入", "Busy; import again later",
                "Sedang sibuk; impor lagi nanti", "Занятый; импортируйте еще раз позже")
            return
        }
        busy = true
        status = i18n("正在读取代理文件…", "Reading proxy file…", "Membaca file proksi…", "Чтение прокси-файла…")
        Thread {
            try {
                val (name, text) = readUriText(ctx, uri)
                val list = parseImportedContent(text).take(MAX_NODES)
                if (list.isEmpty()) {
                    mainExec.execute {
                        busy = false
                        status = i18n(
                            "导入失败：未找到可用代理节点（支持 Xray/v2ray JSON、Clash YAML、vmess/vless/trojan/ss 节点或订阅文件）",
                            "Import failed: no usable proxy nodes (supports Xray/v2ray JSON, Clash YAML, vmess/vless/trojan/ss URI or subscription files)",
                            "Impor gagal: tidak ada node proksi yang bisa dipakai (mendukung Xray/v2ray JSON, Clash YAML, file node/langganan vmess/vless/trojan/ss)"
                        , "Ошибка импорта: нет пригодных для использования прокси-узлов (поддерживает Xray/v2ray JSON, Clash YAML, vmess/vless/trojan/ss URI или файлы подписки)").take(180)
                    }
                    return@Thread
                }
                persistImported(ctx, list, name)
                mainExec.execute {
                    nodes = list
                    pings = emptyMap()
                    goodIdx = emptySet()
                    selected = -1
                    speedTesting = emptySet()
                    importedName = name
                    busy = false
                    status = i18n("已导入 ${list.size} 个节点：$name",
                        "Imported ${list.size} nodes: $name",
                        "${list.size} node diimpor: $name", "Импортированные узлы ${list.size}: $name")
                    connectAuto(ctx)
                }
            } catch (t: Throwable) {
                mainExec.execute {
                    busy = false
                    status = i18n("导入失败：${t.message}", "Import failed: ${t.message}",
                        "Impor gagal: ${t.message}", "Не удалось импортировать: ${t.message}").take(160)
                }
            }
        }.start()
    }

    private fun persistImported(ctx: Context, list: List<Node>, name: String) {
        val arr = JSONArray()
        for (n in list) {
            val o = JSONObject()
                .put("uri", n.uri).put("name", n.name).put("proto", n.proto)
                .put("host", n.host).put("port", n.port)
            if (n.rawConfig.isNotBlank()) o.put("raw", n.rawConfig)
            arr.put(o)
        }
        try {
            val tmp = File(ctx.filesDir, "proxy_imported_nodes.json.tmp")
            tmp.writeText(arr.toString())
            val f = importedFile(ctx)
            if (f.exists()) f.delete()
            tmp.renameTo(f)
        } catch (_: Throwable) { }
        ctx.getSharedPreferences("endpix", Context.MODE_PRIVATE).edit()
            .putString("proxyImportName", name)
            .putInt("proxySel", -1)
            .apply()
    }

    private fun loadImportedNodes(ctx: Context) {
        nodes = emptyList()
        goodIdx = emptySet()
        val f = importedFile(ctx)
        if (!f.exists() || f.length() == 0L) return
        try {
            val arr = JSONArray(f.readText())
            val list = ArrayList<Node>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val raw = o.optString("raw", "")
                val uri = o.optString("uri", "")
                if (uri.isBlank()) continue
                if (raw.isNotBlank()) {
                    val name = o.optString("name").ifBlank { uri }
                    val proto = o.optString("proto")
                    val host = o.optString("host")
                    val port = o.optInt("port", 0)
                    if (host.isNotBlank() && port > 0 && proto.isNotBlank()) {
                        list.add(Node(uri, name, proto, host, port, raw))
                    }
                } else {
                    parseLine(uri)?.let { list.add(it) }
                }
                if (list.size >= MAX_NODES) break
            }
            nodes = list
        } catch (_: Throwable) {
            nodes = emptyList()
        }
    }

    private fun parseImportedContent(raw: String): List<Node> {
        var text = raw.removePrefix("\uFEFF").trim()
        if (text.isEmpty()) return emptyList()
        // 整体 Base64 包装的订阅/配置
        if (!text.contains("://") && !text.startsWith("{") && !text.startsWith("[") &&
            !Regex("(?m)^\\s*proxies\\s*:").containsMatchIn(text)
        ) {
            val cleaned = text.filterNot { it == '\n' || it == '\r' || it == ' ' || it == '\t' }
            val decBytes = b64(cleaned)
            if (decBytes != null && decBytes.isNotEmpty()) {
                val dec = String(decBytes, Charsets.UTF_8).removePrefix("\uFEFF").trim()
                if (dec.contains("://") || dec.startsWith("{") || dec.startsWith("[") ||
                    Regex("(?m)^\\s*proxies\\s*:").containsMatchIn(dec)
                ) text = dec
            }
        }
        val out = LinkedHashMap<String, Node>()
        fun add(n: Node?) {
            if (n == null || out.size >= MAX_NODES) return
            val key = if (n.rawConfig.isNotBlank()) n.rawConfig else n.uri
            if (!out.containsKey(key)) out[key] = n
        }
        if (text.startsWith("{") || text.startsWith("[")) {
            try {
                val root = org.json.JSONTokener(text).nextValue()
                for (n in parseJsonNodes(root)) add(n)
            } catch (_: Throwable) { }
        }
        if (out.isEmpty() && Regex("(?m)^\\s*proxies\\s*:").containsMatchIn(text)) {
            for (n in parseClashYaml(text)) add(n)
        }
        if (out.isEmpty()) {
            for (line in text.split('\n')) {
                val l = line.trim()
                if (l.contains("://")) parseLine(l)?.let { add(it) }
            }
        }
        return out.values.toList()
    }

    private fun parseJsonNodes(root: Any?): List<Node> {
        val out = ArrayList<Node>()
        fun addOutbound(ob: JSONObject?) {
            if (ob == null) return
            outboundNode(ob)?.let { out.add(it) }
        }
        when (root) {
            is JSONObject -> {
                val obs = root.optJSONArray("outbounds")
                if (obs != null) {
                    for (i in 0 until obs.length()) addOutbound(obs.optJSONObject(i))
                } else if (root.has("protocol")) {
                    addOutbound(root)
                } else {
                    val arr = root.optJSONArray("nodes")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i)
                            if (o != null) addOutbound(o) else {
                                val s = arr.optString(i).trim()
                                if (s.contains("://")) parseLine(s)?.let { out.add(it) }
                            }
                        }
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until root.length()) {
                    val o = root.optJSONObject(i)
                    if (o != null) addOutbound(o) else {
                        val s = root.optString(i).trim()
                        if (s.contains("://")) parseLine(s)?.let { out.add(it) }
                    }
                }
            }
        }
        return out
    }

    private fun outboundNode(ob: JSONObject): Node? {
        val proto = ob.optString("protocol").trim().lowercase()
        if (proto.isBlank() || proto in setOf("freedom", "blackhole", "dns", "loopback")) return null
        val settings = ob.optJSONObject("settings") ?: return null
        var host = ""
        var port = 0
        fun takeServer(o: JSONObject?) {
            if (o == null) return
            if (host.isBlank()) host = o.optString("address").ifBlank { o.optString("server") }.trim()
            if (port <= 0) port = o.optString("port").toIntOrNull() ?: o.optInt("port", 0)
        }
        settings.optJSONArray("vnext")?.optJSONObject(0)?.let { takeServer(it) }
        settings.optJSONArray("servers")?.optJSONObject(0)?.let { takeServer(it) }
        if (host.isBlank() || port <= 0) return null
        val tag = ob.optString("tag").trim().ifBlank { "$proto $host:$port" }
        val raw = ob.toString()
        val uri = "xray://$proto@$host:$port#${tag.replace('\n', ' ').replace('\r', ' ')}"
        return Node(uri, tag, proto, host, port, raw)
    }

    private fun stripYamlComment(line: String): String {
        var quote = '\u0000'
        val sb = StringBuilder()
        for (i in line.indices) {
            val c = line[i]
            if (quote != '\u0000') {
                sb.append(c)
                if (c == quote && (i == 0 || line[i - 1] != '\\')) quote = '\u0000'
            } else if (c == '\'' || c == '"') {
                quote = c
                sb.append(c)
            } else if (c == '#' && (i == 0 || line[i - 1].isWhitespace())) {
                break
            } else sb.append(c)
        }
        return sb.toString()
    }

    private fun yamlColon(s: String): Int {
        var quote = '\u0000'
        for (i in s.indices) {
            val c = s[i]
            if (quote != '\u0000') {
                if (c == quote && (i == 0 || s[i - 1] != '\\')) quote = '\u0000'
            } else if (c == '\'' || c == '"') {
                quote = c
            } else if (c == ':' && (i + 1 == s.length || s[i + 1].isWhitespace())) {
                return i
            }
        }
        return -1
    }

    private fun yamlScalar(v0: String): String {
        val v = v0.trim()
        if (v.length >= 2 && ((v.first() == '"' && v.last() == '"') ||
                (v.first() == '\'' && v.last() == '\''))
        ) {
            return v.substring(1, v.length - 1).replace("\\\"", "\"").replace("\\'", "'")
        }
        return v
    }

    private fun yamlBool(v: String?): Boolean =
        v?.trim()?.lowercase() in setOf("true", "1", "yes", "on")

    private fun b64NoWrap(s: String): String =
        Base64.encodeToString(s.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private fun encQ(s: String): String = try { URLEncoder.encode(s, "UTF-8") } catch (_: Throwable) { s }

    private fun parseClashYaml(text: String): List<Node> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var startIdx = -1
        var baseIndent = 0
        for (i in lines.indices) {
            val ln = stripYamlComment(lines[i])
            if (ln.isBlank()) continue
            val tr = ln.trim()
            if (tr == "proxies:" || tr.startsWith("proxies:")) {
                val rest = tr.removePrefix("proxies:").trim()
                if (rest.isEmpty()) {
                    startIdx = i
                    baseIndent = ln.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                    break
                }
            }
        }
        if (startIdx < 0) return emptyList()
        val items = ArrayList<HashMap<String, String>>()
        var cur: HashMap<String, String>? = null
        val stack = ArrayList<Pair<Int, String>>()
        var itemIndent = -1
        for (i in (startIdx + 1) until lines.size) {
            val rawLine = stripYamlComment(lines[i])
            if (rawLine.isBlank()) continue
            val indent = rawLine.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            val tr = rawLine.trim()
            if (indent <= baseIndent) break
            if (tr.startsWith("-")) {
                val rest = tr.substring(1).trim()
                if (itemIndent < 0) itemIndent = indent
                if (indent == itemIndent) {
                    val m = HashMap<String, String>()
                    items.add(m)
                    cur = m
                    stack.clear()
                    if (rest.isNotEmpty()) {
                        val col = yamlColon(rest)
                        if (col > 0) {
                            val k = yamlScalar(rest.substring(0, col).trim())
                            val v = rest.substring(col + 1).trim()
                            if (v.isEmpty()) stack.add((itemIndent + 2) to k) else m[k] = yamlScalar(v)
                        }
                    }
                    continue
                }
            }
            val m = cur ?: continue
            val col = yamlColon(tr)
            if (col <= 0) continue
            val k = yamlScalar(tr.substring(0, col).trim())
            val v = tr.substring(col + 1).trim()
            while (stack.isNotEmpty() && stack.last().first >= indent) stack.removeAt(stack.size - 1)
            val path = if (stack.isEmpty()) k else stack.joinToString(".") { it.second } + "." + k
            if (v.isEmpty()) {
                stack.add(indent to k)
            } else {
                m[path] = yamlScalar(v)
            }
        }
        return items.mapNotNull { clashNode(it) }.take(MAX_NODES)
    }

    private fun clashNode(m: Map<String, String>): Node? {
        val type = (m["type"] ?: "").trim().lowercase()
        val server = (m["server"] ?: "").trim()
        val port = m["port"]?.trim()?.toIntOrNull() ?: 0
        if (server.isBlank() || port <= 0) return null
        val name = (m["name"] ?: "").trim().ifBlank { "$server:$port" }
        fun first(vararg keys: String): String {
            for (k in keys) {
                val v = m[k]
                if (!v.isNullOrBlank()) return v.trim()
            }
            return ""
        }
        val net = first("network").lowercase().ifBlank { "tcp" }
        val tlsOn = yamlBool(m["tls"])
        return when (type) {
            "ss" -> {
                val cipher = first("cipher")
                val pass = first("password")
                if (cipher.isBlank()) return null
                val uri = "ss://${b64NoWrap("$cipher:$pass")}@$server:$port#${name.replace('#', ' ')}"
                parseSs(uri)
            }
            "vmess" -> {
                val uuid = first("uuid")
                if (uuid.isBlank()) return null
                val j = JSONObject()
                j.put("v", "2").put("ps", name).put("add", server).put("port", port)
                    .put("id", uuid)
                    .put("aid", first("alterId", "alter-id", "aid").ifBlank { "0" })
                    .put("scy", first("cipher").ifBlank { "auto" })
                var host = first("servername", "sni", "ws-opts.headers.Host", "ws-opts.headers.host")
                val path = first("ws-opts.path", "ws-path")
                if (net == "ws" || net == "websocket") {
                    j.put("net", "ws")
                    j.put("path", path.ifBlank { "/" })
                    host = first("ws-opts.headers.Host", "ws-opts.headers.host", "ws-headers.Host",
                        "ws-headers.host", "servername", "sni")
                    if (host.isNotBlank()) j.put("host", host)
                } else if (net == "grpc") {
                    j.put("net", "grpc")
                    j.put("path", first("grpc-opts.grpc-service-name", "grpc-service-name"))
                } else if (net == "http" || net == "h2") {
                    j.put("net", "tcp").put("type", "http")
                    j.put("path", first("http-opts.path", "h2-opts.path").ifBlank { "/" })
                    val hh = first("http-opts.headers.Host", "http-opts.headers.host",
                        "h2-opts.host", "servername", "sni")
                    if (hh.isNotBlank()) j.put("host", hh)
                } else {
                    j.put("net", "tcp")
                }
                if (tlsOn) {
                    j.put("tls", "tls")
                    val sni = first("servername", "sni", "ws-opts.headers.Host", "ws-opts.headers.host")
                        .ifBlank { host }
                    if (sni.isNotBlank()) j.put("sni", sni)
                }
                parseVmess("vmess://" + b64NoWrap(j.toString()))
            }
            "vless" -> {
                val uuid = first("uuid")
                if (uuid.isBlank()) return null
                val reality = first("reality-opts.public-key", "public-key").isNotBlank() ||
                    first("reality-opts.short-id", "short-id").isNotBlank()
                val security = if (reality) "reality" else if (tlsOn) "tls" else "none"
                val q = ArrayList<String>()
                q.add("encryption=none")
                q.add("security=" + encQ(security))
                val n0 = if (net.isBlank()) "tcp" else net
                q.add("type=" + encQ(if (n0 == "websocket") "ws" else n0))
                val sni = first("servername", "sni", "ws-opts.headers.Host", "ws-opts.headers.host", "host")
                if (sni.isNotBlank()) q.add("sni=" + encQ(sni))
                if (security == "reality") {
                    val pbk = first("reality-opts.public-key", "public-key")
                    val sid = first("reality-opts.short-id", "short-id")
                    val fp = first("client-fingerprint", "fingerprint")
                    if (pbk.isNotBlank()) q.add("pbk=" + encQ(pbk))
                    if (sid.isNotBlank()) q.add("sid=" + encQ(sid))
                    if (fp.isNotBlank()) q.add("fp=" + encQ(fp))
                } else if (security == "tls") {
                    val fp = first("client-fingerprint", "fingerprint")
                    if (fp.isNotBlank()) q.add("fp=" + encQ(fp))
                    val alpn = first("alpn")
                    if (alpn.isNotBlank()) {
                        q.add("alpn=" + encQ(alpn.removePrefix("[").removeSuffix("]").replace(",", "")))
                    }
                }
                val flow = first("flow")
                if (flow.isNotBlank()) q.add("flow=" + encQ(flow))
                if (n0 == "ws" || n0 == "websocket") {
                    q.add("path=" + encQ(first("ws-opts.path", "ws-path").ifBlank { "/" }))
                    val host = first("ws-opts.headers.Host", "ws-opts.headers.host", "ws-headers.Host",
                        "ws-headers.host", "host")
                    if (host.isNotBlank()) q.add("host=" + encQ(host))
                } else if (n0 == "grpc") {
                    val svc = first("grpc-opts.grpc-service-name", "grpc-service-name")
                    if (svc.isNotBlank()) q.add("serviceName=" + encQ(svc))
                }
                val uri = "vless://$uuid@$server:$port?" + q.joinToString("&") + "#" + encQ(name)
                parseUrlLike(uri, "vless")
            }
            "trojan" -> {
                val pass = first("password")
                if (pass.isBlank()) return null
                val q = ArrayList<String>()
                val sni = first("sni", "servername")
                if (sni.isNotBlank()) q.add("sni=" + encQ(sni))
                val n0 = if (net.isBlank()) "tcp" else net
                q.add("type=" + encQ(if (n0 == "websocket") "ws" else n0))
                if (n0 == "ws" || n0 == "websocket") {
                    q.add("path=" + encQ(first("ws-opts.path", "ws-path").ifBlank { "/" }))
                    val h = first("ws-opts.headers.Host", "ws-opts.headers.host", "ws-headers.Host",
                        "ws-headers.host")
                    if (h.isNotBlank()) q.add("host=" + encQ(h))
                } else if (n0 == "grpc") {
                    val svc = first("grpc-opts.grpc-service-name", "grpc-service-name")
                    if (svc.isNotBlank()) q.add("serviceName=" + encQ(svc))
                }
                val uri = "trojan://${encQ(pass)}@$server:$port?" + q.joinToString("&") + "#" + encQ(name)
                parseUrlLike(uri, "trojan")
            }
            else -> null
        }
    }

    private fun nodeFile(ctx: Context) = File(ctx.filesDir, "proxy_nodes.txt")

    fun isProxyActive(): Boolean = enabled && running && selected >= 0

    fun activePort(): Int = if (isProxyActive()) BASE_PORT + selected else 0

    // ---------- 订阅 ----------

    // 同步抓订阅(给一键连接用), 返回去重后的节点表。
    // fresh=true: 禁缓存 + 给源 URL 加时间戳, 保证"换下一批"拿到的是这次新拉的订阅内容。
    // exclude: 本批已经试过的 host:port, 下一批跳过它们, 从而真正轮换到后面的节点。
    private fun nodeKey(n: Node): String = n.host.lowercase() + ":" + n.port

    private fun cacheBust(u: String): String {
        val sep = if (u.contains('?')) '&' else '?'
        return u + sep + "t=" + System.currentTimeMillis()
    }

    private fun fetchSync(ctx: Context, fresh: Boolean = false, exclude: Set<String> = emptySet()): List<Node> {
        val urls = builtinSources.map { if (fresh) cacheBust(it) else it } +
            autoSources.map { if (fresh) cacheBust(it) else it } + manualSubs
        // 多源并发拉取: 逐源串行时, 一个超时源会拖 20 秒, 40 个自动源能把一批拖到十分钟
        val fetched = arrayOfNulls<List<Node>>(urls.size)
        val pool = Executors.newFixedThreadPool(minOf(8, urls.size.coerceAtLeast(1)))
        for ((i, u) in urls.withIndex()) {
            pool.execute {
                fetched[i] = try {
                    decodeSub(httpGet(u, noCache = fresh)).mapNotNull { parseLine(it) }
                } catch (_: Throwable) { emptyList() }
            }
        }
        pool.shutdown()
        pool.awaitTermination(30, TimeUnit.SECONDS)
        val perSource = fetched.filterNotNull()
        val uniq = LinkedHashMap<String, Node>()
        val perSrc = IntArray(perSource.size)
        var round = 0
        var progressed = true
        // 池子比单批上限大, 第二/第三批才有"后面的新节点"可换; 每源最多 200 个
        val poolCap = MAX_NODES * 4
        while (uniq.size < poolCap && progressed) {
            progressed = false
            for ((si, list) in perSource.withIndex()) {
                if (round >= list.size || perSrc[si] >= 200) continue
                val n = list[round]
                val k = nodeKey(n)
                if (!uniq.containsKey(k)) {
                    uniq[k] = n
                    perSrc[si]++
                    progressed = true
                    if (uniq.size >= poolCap) break
                }
            }
            round++
        }
        val filtered = uniq.entries.asSequence()
            .filter { it.key !in exclude }
            .map { it.value }
            .toList()
        return filtered.take(MAX_NODES)
    }

    private fun persistNodes(ctx: Context, list: List<Node>) {
        try {
            nodeFile(ctx).writeText(list.joinToString("" + 10.toChar()) { it.uri })
        } catch (_: Throwable) { }
    }

    // ---------- 自动寻找新机场(订阅源) ----------
    // 思路: GitHub 仓库搜索(按最近更新) → 抓各仓库 README → 提取订阅链接 → 逐个验证能否解析出 ≥3 个节点
    // → 验证通过的存进 proxy_auto_sources.txt, 以后每次抓订阅都带上; 全程 gh-proxy 镜像, 不需要先有代理。
    private val DISCOVER_QUERIES = listOf(
        "free v2ray subscription",
        "v2ray free nodes",
        "free vmess subscription",
        "v2ray configs subscription"
    )

    private fun normSource(u: String): String = u.trim().trimEnd('/')

    private fun persistAutoSources() {
        val ctx = host ?: return
        try {
            File(ctx.filesDir, "proxy_auto_sources.txt").writeText(autoSources.joinToString("\n"))
        } catch (_: Throwable) { }
        mainExec.execute { autoSourceCount = autoSources.size }
    }

    fun setAutoDiscover(on: Boolean) {
        autoDiscoverOn = on
        host?.getSharedPreferences("endpix", Context.MODE_PRIVATE)
            ?.edit()?.putBoolean("proxyAutoDiscover", on)?.apply()
    }

    fun clearAutoSources() {
        if (busy) return
        autoSources.clear()
        persistAutoSources()
        status = i18n("已清空自动源（内置源仍保留）",
            "Auto sources cleared (built-in sources kept)",
            "Sumber otomatis dihapus (sumber bawaan tetap ada)", "Автоматические источники удалены (встроенные источники сохранены)")
    }

    private fun httpGetShort(u: String, ct: Int, rt: Int): String {
        val conn = URL(u).openConnection() as HttpURLConnection
        conn.connectTimeout = ct
        conn.readTimeout = rt
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
        try {
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun normalizeCandidate(u0: String): String? {
        var u = u0.trim().trimEnd('.', ',', ';', ')', ']', '}', '"', '\'')
        if (!u.startsWith("http://") && !u.startsWith("https://")) return null
        // github.com/user/repo/blob/branch/path → raw.githubusercontent.com
        Regex("^https?://github\\.com/([^/]+)/([^/]+)/blob/([^/]+)/(.+)$").matchEntire(u)?.let { m ->
            val g = m.groupValues
            u = "https://raw.githubusercontent.com/${g[1]}/${g[2]}/${g[3]}/${g[4]}"
        }
        val l = u.lowercase()
        if (l.contains("shields.io") || l.contains("badgen") || l.contains("api.github.com") ||
            l.contains("/issues") || l.contains("/stargazers") || l.contains("/forks") ||
            l.contains("/releases") || l.contains("/actions") || l.contains("/sponsors") ||
            l.contains("/login") || l.contains("/blob/") ||
            l.endsWith(".svg") || l.endsWith(".png") || l.endsWith(".jpg") ||
            l.endsWith(".jpeg") || l.endsWith(".gif") || l.endsWith(".md")
        ) return null
        return u
    }

    private fun looksLikeSub(u: String): Boolean {
        val l = u.lowercase()
        if (l.contains("raw.githubusercontent.com")) return true
        val hasExt = l.endsWith(".txt") || l.endsWith(".yaml") || l.endsWith(".yml") ||
            l.endsWith(".json") || l.endsWith(".conf") || l.endsWith(".base64") ||
            l.endsWith(".sub") || l.endsWith(".ini")
        val kw = l.contains("sub") || l.contains("node") || l.contains("v2ray") ||
            l.contains("vmess") || l.contains("proxy") || l.contains("config")
        return hasExt || (kw && l.contains("gh-proxy.com"))
    }

    private fun variantUrls(u: String): List<String> {
        val out = ArrayList<String>()
        if (u.startsWith("https://gh-proxy.com/")) {
            out.add(u)
            out.add(u.removePrefix("https://gh-proxy.com/"))
        } else {
            if (u.contains("raw.githubusercontent.com")) out.add("https://gh-proxy.com/$u")
            out.add(u)
            if (!u.contains("raw.githubusercontent.com")) out.add("https://gh-proxy.com/$u")
        }
        return out.distinct()
    }

    // 返回新找到的源数量; deadline 到点就收手, 避免一键连接时卡太久
    private fun discoverSourcesBlocking(ctx: Context, deadlineMs: Long, statusCb: (String) -> Unit): Int {
        val seen = HashSet<String>()
        builtinSources.forEach { seen.add(normSource(it)) }
        manualSubs.forEach { seen.add(normSource(it)) }
        autoSources.forEach { seen.add(normSource(it)) }
        val repos = LinkedHashMap<String, String>()   // full_name -> default_branch
        val apiMirrors = listOf("https://gh-proxy.com/", "https://ghproxy.net/", "https://mirror.ghproxy.com/")
        for (q in DISCOVER_QUERIES) {
            if (System.currentTimeMillis() > deadlineMs) break
            val path = "https://api.github.com/search/repositories?q=" +
                URLEncoder.encode(q, "UTF-8") + "&sort=updated&order=desc&per_page=6"
            var body: String? = null
            for (m in apiMirrors) {
                body = try { httpGetShort(m + path, 6000, 12000) } catch (_: Throwable) { null }
                if (!body.isNullOrBlank() && body!!.trimStart().startsWith("{")) break
                body = null
            }
            if (body == null) continue
            try {
                val items = JSONObject(body).optJSONArray("items") ?: continue
                for (i in 0 until items.length()) {
                    val it = items.optJSONObject(i) ?: continue
                    val full = it.optString("full_name")
                    val br = it.optString("default_branch", "main").ifBlank { "main" }
                    if (full.isNotBlank()) repos[full] = br
                }
            } catch (_: Throwable) { }
        }
        if (repos.isEmpty()) {
            statusCb(i18n("搜索不到新机场仓库（网络被拦？）",
                "No new airport repositories found (network blocked?)",
                "Tidak menemukan repositori airport baru (jaringan diblokir?)", "Новых репозиториев аэропортов не найдено (сеть заблокирована?)"))
            return 0
        }
        statusCb(i18n("找到 ${repos.size} 个候选仓库，检查订阅链接…",
            "Found ${repos.size} candidate repositories; checking subscription links…",
            "Ditemukan ${repos.size} repositori kandidat; memeriksa tautan langganan…", "Найдено ${repos.size} репозиториев-кандидатов; проверка ссылок на подписку…"))
        val cands = LinkedHashSet<String>()
        var checked = 0
        for ((full, br) in repos) {
            if (System.currentTimeMillis() > deadlineMs || checked >= 18 || cands.size >= 60) break
            checked++
            var text: String? = null
            for (rn in listOf("README.md", "readme.md", "README_EN.md", "README-en.md")) {
                text = try {
                    httpGetShort("https://gh-proxy.com/https://raw.githubusercontent.com/$full/$br/$rn", 6000, 10000)
                } catch (_: Throwable) { null }
                if (!text.isNullOrBlank()) break
            }
            if (text.isNullOrBlank()) continue
            for (m in Regex("https?://[^\\s\"'<>\\)\\]]+").findAll(text)) {
                val u = normalizeCandidate(m.value) ?: continue
                if (seen.contains(normSource(u))) continue
                if (!looksLikeSub(u)) continue
                cands.add(u)
                if (cands.size >= 60) break
            }
        }
        if (cands.isEmpty()) {
            statusCb(i18n("仓库里没有发现订阅链接", "No subscription links found in the repositories",
                "Tidak ada tautan langganan di repositori", "В репозиториях не найдены ссылки на подписку"))
            return 0
        }
        statusCb(i18n("验证 ${cands.size} 个候选订阅…",
            "Verifying ${cands.size} candidate subscriptions…",
            "Memverifikasi ${cands.size} langganan kandidat…", "Проверка подписок кандидатов ${cands.size}…"))
        val valid = ArrayList<Pair<String, Int>>()
        for (u in cands) {
            if (System.currentTimeMillis() > deadlineMs) break
            var nodesN = 0
            for (v in variantUrls(u)) {
                val body = try { httpGetShort(v, 6000, 10000) } catch (_: Throwable) { continue }
                val n = try { decodeSub(body).count { parseLine(it) != null } } catch (_: Throwable) { 0 }
                if (n > nodesN) nodesN = n
                if (nodesN >= 6) break
            }
            // 备用源宁缺毋滥: 至少能解析出 6 个节点才算数; 最后按节点数取质量最好的几个
            if (nodesN >= 6) valid.add(u to nodesN)
        }
        valid.sortByDescending { it.second }
        var added = 0
        for ((u, n) in valid) {
            if (autoSources.size >= 40 || added >= 6) break
            val ns = normSource(u)
            // 同仓库同路径只留一份(不同镜像前缀算重复)
            val key = ns.substringAfter("raw.githubusercontent.com/", ns).trimEnd('/')
            if (autoSources.any { old ->
                    old.substringAfter("raw.githubusercontent.com/", old).trimEnd('/') == key
                }
            ) continue
            autoSources.add(ns)
            seen.add(ns)
            added++
        }
        if (added > 0) {
            statusCb(i18n("验证通过 ${valid.size} 个，取节点最多的 $added 个加入自动源",
                "Verified ${valid.size}; adding the $added with the most nodes to auto sources",
                "Terverifikasi ${valid.size}; menambahkan $added dengan node terbanyak ke sumber otomatis", "Проверено ${valid.size}; добавление $added с наибольшим количеством узлов в автоисточники"))
            persistAutoSources()
            lastDiscoveryMs = System.currentTimeMillis()
            host?.getSharedPreferences("endpix", Context.MODE_PRIVATE)
                ?.edit()?.putLong("proxyLastDiscovery", lastDiscoveryMs)?.apply()
        }
        return added
    }

    // 手动按钮: 找源 + 刷新节点
    fun discoverAndFetch(ctx: Context) {
        if (busy) return
        busy = true
        discovering = true
        status = i18n("正在自动寻找新机场…", "Searching for new airports…",
            "Mencari airport baru…", "Ищем новые аэропорты…")
        Thread {
            try {
                val added = discoverSourcesBlocking(ctx, System.currentTimeMillis() + 150_000) { m ->
                    mainExec.execute { status = m }
                }
                val list = try { fetchSync(ctx, fresh = true) } catch (_: Throwable) { emptyList() }
                persistNodes(ctx, list)
                mainExec.execute {
                    nodes = list
                    pings = emptyMap()
                    goodIdx = emptySet()
                    selected = -1
                    autoSourceCount = autoSources.size
                    status = when {
                        added > 0 -> i18n("自动找到 $added 个新机场，共 ${list.size} 个节点",
                            "Auto-found $added new airports, ${list.size} nodes total",
                            "Otomatis menemukan $added airport baru, total ${list.size} node", "Автоматически найдено $added новых аэропортов, всего ${list.size} узлов.")
                        list.isNotEmpty() -> i18n("没找到新机场，订阅刷新为 ${list.size} 个节点",
                            "No new airports found; subscription refreshed with ${list.size} nodes",
                            "Tidak ada airport baru; langganan diperbarui dengan ${list.size} node", "Новых аэропортов не найдено; подписка обновлена ​​с добавлением ${list.size} узлов")
                        else -> i18n("自动寻找失败：网络不可达", "Auto-discovery failed: network unreachable",
                            "Pencarian otomatis gagal: jaringan tidak terjangkau", "Не удалось выполнить автоматическое обнаружение: сеть недоступна")
                    }
                }
            } catch (t: Throwable) {
                mainExec.execute { status = i18n("自动寻找失败：${t.message}",
                    "Auto-discovery failed: ${t.message}",
                    "Pencarian otomatis gagal: ${t.message}", "Не удалось выполнить автоматическое обнаружение: ${t.message}").take(120) }
            } finally {
                mainExec.execute { discovering = false; busy = false }
            }
        }.start()
    }

    // 启动时自愈: 没有可用节点才跑, 只找源+刷新, 不自动起内核
    private fun autoDiscoverHeal(ctx: Context) {
        if (busy) return
        busy = true
        discovering = true
        mainExec.execute { status = i18n("没有可用节点，自动寻找新机场…",
            "No usable nodes; auto-searching for new airports…",
            "Tidak ada node yang bisa dipakai; mencari airport baru…", "Нет полезных узлов; автоматический поиск новых аэропортов…") }
        try {
            val added = discoverSourcesBlocking(ctx, System.currentTimeMillis() + 90_000) { m ->
                mainExec.execute { status = m }
            }
            val list = try { fetchSync(ctx, fresh = true) } catch (_: Throwable) { emptyList() }
            persistNodes(ctx, list)
            mainExec.execute {
                nodes = list
                pings = emptyMap()
                goodIdx = emptySet()
                selected = -1
                autoSourceCount = autoSources.size
                status = when {
                    added > 0 -> i18n("自动补充 $added 个新机场，共 ${list.size} 个节点",
                        "Auto-added $added new airports, ${list.size} nodes total",
                        "Otomatis menambahkan $added airport baru, total ${list.size} node", "Автоматически добавлено $added новых аэропортов, всего ${list.size} узлов")
                    list.isNotEmpty() -> i18n("订阅已刷新 ${list.size} 个节点",
                        "Subscription refreshed: ${list.size} nodes",
                        "Langganan diperbarui: ${list.size} node", "Подписка обновлена: ${list.size} узлов.")
                    else -> i18n("自动寻找失败：网络不可达", "Auto-discovery failed: network unreachable",
                        "Pencarian otomatis gagal: jaringan tidak terjangkau", "Не удалось выполнить автоматическое обнаружение: сеть недоступна")
                }
            }
        } catch (t: Throwable) {
                mainExec.execute { status = i18n("自动寻找失败：${t.message}",
                    "Auto-discovery failed: ${t.message}",
                    "Pencarian otomatis gagal: ${t.message}", "Не удалось выполнить автоматическое обнаружение: ${t.message}").take(120) }
        } finally {
            mainExec.execute { discovering = false; busy = false }
        }
    }

    // 调试: 连续拉两批, 验证第二批是否排除了第一批并拿到新节点
    fun debugBatchInfo(ctx: Context, log: File) {
        Thread {
            try {
                val b1 = fetchSync(ctx, fresh = true)
                val k1 = b1.map { nodeKey(it) }.toSet()
                val b2 = fetchSync(ctx, fresh = true, exclude = k1)
                val overlap = b2.count { nodeKey(it) in k1 }
                log.appendText("proxybatch b1=${b1.size} b2=${b2.size} overlap=$overlap\n")
            } catch (t: Throwable) {
                log.appendText("proxybatch err=${t.message}\n")
            }
        }.start()
    }

    fun fetchAll(ctx: Context) {
        if (busy) return
        busy = true
        status = i18n("更新订阅中…", "Updating subscription…", "Memperbarui langganan…", "Обновление подписки…")
        Thread {
            val list = try { fetchSync(ctx, fresh = true) } catch (_: Throwable) { emptyList() }
            persistNodes(ctx, list)
            mainExec.execute {
                nodes = list
                pings = emptyMap()
                goodIdx = emptySet()
                selected = -1
                status = if (list.isEmpty()) i18n("订阅为空或网络不可达",
                    "Subscription empty or network unreachable",
                    "Langganan kosong atau jaringan tidak terjangkau", "Подписка пуста или сеть недоступна")
                else i18n("已更新 ${list.size} 个节点", "Updated ${list.size} nodes",
                    "Diperbarui ${list.size} node", "Обновлены узлы ${list.size}")
                busy = false
            }
        }.start()
    }

    /** 首次解锁: 长按代理按钮满 10 秒后调用; 写入 prefs, 之后永久解锁. */
    fun unlock(ctx: Context) {
        if (unlocked) return
        unlocked = true
        unlockHoldMs = 0L
        status = i18n("代理已解锁", "Proxy unlocked", "Proksi terbuka", "Прокси разблокирован")
        try {
            ctx.getSharedPreferences("endpix", Context.MODE_PRIVATE).edit()
                .putBoolean("proxyUnlocked", true).apply()
        } catch (_: Throwable) { }
    }

    // 使用导入的节点: 启动内核 -> 真实 HTTPS 测速 -> 自动选最快 -> 开浏览器代理
    fun connectAuto(ctx: Context, target: String? = null) {
        if (target != null) pendingNav = target
        if (!unlocked) { status = i18n("请先长按「长按 10 秒解锁代理」",
            "Long-press “Hold 10s to unlock proxy” first",
            "Tekan lama “Tekan 10 detik untuk membuka proksi” dulu", "Сначала нажмите и удерживайте 10 секунд, чтобы разблокировать прокси."); return }
        if (busy) return
        val list = nodes
        if (list.isEmpty()) {
            status = i18n("请先导入代理文件", "Import a proxy file first",
                "Impor file proksi terlebih dahulu", "Сначала импортируйте прокси-файл")
            dialogOpen = true
            return
        }
        busy = true
        Thread {
            var connected = false
            try {
                mainExec.execute { status = i18n("启动内核…", "Starting core…", "Menjalankan core…", "Запускаем ядро…") }
                if (startCore(ctx, list)) {
                    val usable = runTest(list, fast = false)
                    connected = usable > 0
                }
                lastConnectFailed = !connected
                host?.getSharedPreferences("endpix", Context.MODE_PRIVATE)
                    ?.edit()?.putBoolean("proxyLastConnectFailed", lastConnectFailed)?.apply()
                if (!connected) {
                    val wasAuto = pendingNav != null
                    mainExec.execute {
                        status = i18n("导入的代理节点均不可用，请检查代理文件",
                            "No imported proxy node is usable; check the proxy file",
                            "Tidak ada node proksi impor yang bisa dipakai; periksa file proksi", "Ни один импортированный прокси-узел не может быть использован; проверьте файл прокси")
                        if (wasAuto) {
                            dialogOpen = false
                            try {
                                android.widget.Toast.makeText(
                                    host, i18n("自动连接失败：导入的代理节点不可用",
                                        "Auto-connect failed: imported proxy nodes are unavailable",
                                        "Sambung otomatis gagal: node proksi impor tidak tersedia", "Не удалось выполнить автоматическое подключение: импортированные прокси-узлы недоступны."), android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } catch (_: Throwable) { }
                        }
                    }
                }
            } catch (t: Throwable) {
                mainExec.execute { status = i18n("连接失败：${t.message}",
                    "Connection failed: ${t.message}",
                    "Koneksi gagal: ${t.message}", "Соединение не удалось: ${t.message}").take(120) }
            } finally {
                mainExec.execute { busy = false }
            }
        }.start()
    }

    private fun httpGet(u: String, noCache: Boolean = false): String {
        val conn = URL(u).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
        if (noCache) {
            conn.useCaches = false
            conn.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
            conn.setRequestProperty("Pragma", "no-cache")
        }
        try {
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun decodeSub(body: String): List<String> {
        val text = body.trim()
        if (!text.contains("://")) {
            return try {
                val cleaned = text.filterNot { it == '\n' || it == '\r' || it == ' ' }
                String(Base64.decode(cleaned, Base64.DEFAULT), Charsets.UTF_8)
                    .split('\n').map { it.trim() }
            } catch (_: Throwable) {
                emptyList()
            }
        }
        return text.split('\n').map { it.trim() }
    }

    private fun b64(s: String): ByteArray? = try {
        var b = s
        while (b.length % 4 != 0) b += "="
        Base64.decode(b, Base64.DEFAULT)
    } catch (_: Throwable) {
        try {
            var b = s
            while (b.length % 4 != 0) b += "="
            Base64.decode(b, Base64.URL_SAFE or Base64.NO_WRAP)
        } catch (_: Throwable) { null }
    }

    private fun b64json(s: String): JSONObject? {
        val bytes = b64(s) ?: return null
        return try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseLine(lineRaw: String): Node? {
        val line = lineRaw.trim()
        val n = try {
            when {
                line.startsWith("vmess://") -> parseVmess(line)
                line.startsWith("vless://") -> parseUrlLike(line, "vless")
                line.startsWith("trojan://") -> parseUrlLike(line, "trojan")
                line.startsWith("ss://") -> parseSs(line)
                else -> null
            }
        } catch (_: Throwable) { null } ?: return null
        // 过滤明显的诱饵/广告节点(免费公开源里常见), 避免它们占着列表又被测速批量超时
        val nm = n.name
        if (nm.contains("防范") || nm.contains("境外势力") || nm.contains("渗透") ||
            nm.contains("净网") || nm.contains("非法") || nm.contains("举报")
        ) return null
        if (n.host.isBlank() || n.host.any { it.isWhitespace() } || !n.host.contains('.') && !n.host.contains(':'))
            return null
        return n
    }

    private fun parseVmess(line: String): Node? {
        val j = b64json(line.removePrefix("vmess://")) ?: return null
        val add = j.optString("add")
        val port = j.optString("port").toIntOrNull() ?: 0
        if (add.isBlank() || port <= 0) return null
        val name = j.optString("ps").ifBlank { "$add:$port" }
        return Node(line, name, "vmess", add, port)
    }

    private val urlLike = Regex("^(vless|trojan)://([^@/]+)@\\[?([^\\]/?#]+)\\]?:(\\d+)(\\?[^#]*)?(#.*)?$")

    private fun parseUrlLike(line: String, proto: String): Node? {
        val m = urlLike.find(line) ?: return null
        val h = m.groupValues[3]
        val p = m.groupValues[4].toIntOrNull() ?: 443
        val frag = m.groupValues[6].removePrefix("#")
        val name = try { URLDecoder.decode(frag, "UTF-8") } catch (_: Throwable) { frag }
        return Node(line, name.ifBlank { "$h:$p" }, proto, h, p)
    }

    private fun parseSs(line: String): Node? {
        val body = line.removePrefix("ss://")
        val frag = body.substringAfter('#', "")
        val noFrag = body.substringBefore('#')
        val at = noFrag.lastIndexOf('@')
        if (at < 0) {
            val dec = b64(noFrag)?.toString(Charsets.UTF_8) ?: return null
            val m = Regex("([^:]+):([^@]+)@([^:]+):(\\d+)").find(dec) ?: return null
            return Node(line, frag.ifBlank { "${m.groupValues[3]}:${m.groupValues[4]}" }, "ss", m.groupValues[3], m.groupValues[4].toInt())
        }
        val hostport = noFrag.substring(at + 1)
        val hp = hostport.split(':')
        if (hp.size < 2) return null
        val p = hp.last().toIntOrNull() ?: return null
        return Node(line, frag.ifBlank { "${hp.first()}:$p" }, "ss", hp.first(), p)
    }

    private fun dec(s: String): String = try { URLDecoder.decode(s, "UTF-8") } catch (_: Throwable) { s }

    private fun queryMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.removePrefix("?").split('&').mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null else try {
                URLDecoder.decode(it.substring(0, i), "UTF-8") to URLDecoder.decode(it.substring(i + 1), "UTF-8")
            } catch (_: Throwable) { null }
        }.toMap()
    }

    private fun partsOf(node: Node): Triple<String, String, Map<String, String>> {
        // userInfo, fragment, query
        val m = urlLike.find(node.uri)
        if (m != null) {
            return Triple(m.groupValues[2], m.groupValues[6], queryMap(m.groupValues[5]))
        }
        return Triple("", "", emptyMap())
    }

    // ---------- Xray 配置 ----------

    private fun streamSettings(node: Node): JSONObject? {
        val ss = JSONObject()
        when (node.proto) {
            "vmess" -> {
                val j = b64json(node.uri.removePrefix("vmess://")) ?: return null
                val net0 = j.optString("net", "tcp").ifBlank { "tcp" }
                val net = if (net0 == "raw") "tcp" else net0
                val tls = j.optString("tls").equals("tls", true)
                ss.put("network", net)
                if (tls) {
                    val sni = j.optString("sni").ifBlank { j.optString("host") }.ifBlank { node.host }
                    ss.put("security", "tls")
                    ss.put("tlsSettings", JSONObject().put("serverName", sni.replace("%3d", "=")))
                } else ss.put("security", "none")
                when (net) {
                    "ws" -> {
                        val ws = JSONObject().put("path", j.optString("path", "/").ifBlank { "/" })
                        val hh = j.optString("host")
                        if (hh.isNotBlank()) ws.put("headers", JSONObject().put("Host", hh))
                        ss.put("wsSettings", ws)
                    }
                    "grpc" -> ss.put("grpcSettings", JSONObject().put("serviceName", j.optString("path").trimStart('/')))
                    "tcp" -> if (j.optString("type") == "http") {
                        ss.put("tcpSettings", JSONObject().put("header", JSONObject()
                            .put("type", "http")
                            .put("request", JSONObject()
                                .put("path", JSONArray().put(j.optString("path", "/").ifBlank { "/" }))
                                .put("headers", JSONObject().put("Host", JSONArray().put(j.optString("host", node.host)))))))
                    }
                }
            }
            "vless" -> {
                val (_, _, q) = partsOf(node)
                val net0 = q["type"] ?: "tcp"
                val net = if (net0 == "raw") "tcp" else net0
                val sec = q["security"] ?: "none"
                ss.put("network", net)
                if (sec == "reality") {
                    val rnet = if (net == "tcp") "raw" else net
                    if (rnet != "raw" && rnet != "xhttp" && rnet != "grpc") return null
                    ss.put("network", rnet)
                    val sni = q["sni"] ?: q["host"] ?: node.host
                    ss.put("security", "reality")
                    val rs = JSONObject().put("serverName", sni)
                    q["fp"]?.let { rs.put("fingerprint", it) }
                    q["pbk"]?.let { rs.put("publicKey", it) }
                    q["sid"]?.let { rs.put("shortId", it) }
                    q["spx"]?.let { rs.put("spiderX", it) }
                    ss.put("realitySettings", rs)
                } else if (sec == "tls") {
                    val sni = q["sni"] ?: q["host"] ?: node.host
                    ss.put("security", "tls")
                    val tls = JSONObject().put("serverName", sni)
                    q["fp"]?.let { tls.put("fingerprint", it) }
                    q["alpn"]?.let { tls.put("alpn", JSONArray().put(it)) }
                    ss.put("tlsSettings", tls)
                } else return null   // Xray 26: vless 无 TLS/REALITY 会被拒绝启动
                when (net) {
                    "ws" -> {
                        val ws = JSONObject().put("path", q["path"] ?: "/")
                        q["host"]?.let { ws.put("headers", JSONObject().put("Host", it)) }
                        ss.put("wsSettings", ws)
                    }
                    "grpc" -> ss.put("grpcSettings", JSONObject().put("serviceName", q["serviceName"] ?: ""))
                }
            }
            "trojan" -> {
                val (_, _, q) = partsOf(node)
                val net0 = q["type"] ?: "tcp"
                val net = if (net0 == "raw") "tcp" else net0
                ss.put("network", net)
                ss.put("security", "tls")
                ss.put("tlsSettings", JSONObject().put("serverName", q["sni"] ?: q["host"] ?: node.host))
                if (net == "ws") {
                    val ws = JSONObject().put("path", q["path"] ?: "/")
                    q["host"]?.let { ws.put("headers", JSONObject().put("Host", it)) }
                    ss.put("wsSettings", ws)
                } else if (net == "grpc") {
                    ss.put("grpcSettings", JSONObject().put("serviceName", q["serviceName"] ?: ""))
                }
            }
            "ss" -> ss.put("network", "tcp").put("security", "none")
            else -> return null
        }
        return ss
    }

    private fun outbound(node: Node, tag: String): JSONObject? {
        val ob = JSONObject().put("tag", tag)
        when (node.proto) {
            "vmess" -> {
                val j = b64json(node.uri.removePrefix("vmess://")) ?: return null
                val user = JSONObject()
                    .put("id", j.optString("id"))
                    .put("alterId", j.optString("aid", "0").toIntOrNull() ?: 0)
                    .put("security", j.optString("scy", "auto").ifBlank { "auto" })
                ob.put("protocol", "vmess")
                ob.put("settings", JSONObject().put("vnext", JSONArray().put(JSONObject()
                    .put("address", node.host).put("port", node.port)
                    .put("users", JSONArray().put(user)))))
            }
            "vless" -> {
                val (userInfo, _, q) = partsOf(node)
                val id = dec(userInfo.substringBefore(':'))
                if (id.isBlank()) return null
                val user = JSONObject().put("id", id).put("encryption", "none")
                val netNow = q["type"] ?: "tcp"
                if (netNow == "tcp" || netNow == "raw") {
                    q["flow"]?.takeIf { it.isNotBlank() }?.let { user.put("flow", it) }
                }
                ob.put("protocol", "vless")
                ob.put("settings", JSONObject().put("vnext", JSONArray().put(JSONObject()
                    .put("address", node.host).put("port", node.port)
                    .put("users", JSONArray().put(user)))))
            }
            "trojan" -> {
                val (userInfo, _, _) = partsOf(node)
                val pass = dec(userInfo.substringBefore(':'))
                if (pass.isBlank()) return null
                ob.put("protocol", "trojan")
                ob.put("settings", JSONObject().put("servers", JSONArray().put(JSONObject()
                    .put("address", node.host).put("port", node.port).put("password", pass))))
            }
            "ss" -> {
                val body = node.uri.removePrefix("ss://").substringBefore('#')
                val at = body.lastIndexOf('@')
                if (at < 0) return null
                val raw = body.substring(0, at)
                val methodPass = b64(raw)?.toString(Charsets.UTF_8) ?: raw
                if (!methodPass.contains(':')) return null
                val method = methodPass.substringBefore(':')
                if (!ssCiphers.contains(method)) return null   // Xray 26 已移除 rc4-md5 等旧加密
                ob.put("protocol", "shadowsocks")
                ob.put("settings", JSONObject().put("servers", JSONArray().put(JSONObject()
                    .put("address", node.host).put("port", node.port)
                    .put("method", methodPass.substringBefore(':'))
                    .put("password", methodPass.substringAfter(':')))))
            }
            else -> return null
        }
        // streamSettings 为空说明参数不被 Xray 接受(如 vless 无 TLS/REALITY), 整条丢弃
        ob.put("streamSettings", streamSettings(node) ?: return null)
        return ob
    }

    private val ssCiphers = setOf(
        "aes-128-gcm", "aes-256-gcm", "chacha20-poly1305", "chacha20-ietf-poly1305",
        "xchacha20-poly1305", "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm",
        "2022-blake3-chacha20-poly1305", "none", "plain"
    )

    private fun buildConfig(list: List<Node>): String {
        val inbounds = JSONArray()
        val outbounds = JSONArray()
        val rules = JSONArray()
        list.forEachIndexed { i, n ->
            inbounds.put(JSONObject()
                .put("tag", "in$i").put("listen", "127.0.0.1")
                .put("port", BASE_PORT + i).put("protocol", "http").put("settings", JSONObject()))
            val ob = if (n.rawConfig.isNotBlank()) {
                try { JSONObject(n.rawConfig).put("tag", "out$i") } catch (_: Throwable) { null }
            } else outbound(n, "out$i")
            if (ob != null) {
                outbounds.put(ob)
                rules.put(JSONObject().put("type", "field")
                    .put("inboundTag", JSONArray().put("in$i")).put("outboundTag", "out$i"))
            }
        }
        val cfg = JSONObject()
        cfg.put("log", JSONObject().put("loglevel", "warning"))
        cfg.put("dns", JSONObject().put("servers", JSONArray().put("https://cloudflare-dns.com/dns-query")))
        cfg.put("inbounds", inbounds)
        outbounds.put(JSONObject().put("protocol", "freedom").put("tag", "direct"))
        cfg.put("outbounds", outbounds)
        cfg.put("routing", JSONObject().put("domainStrategy", "UseIPv4").put("rules", rules))
        return cfg.toString()
    }

    // ---------- 内核 ----------

    private fun startCore(ctx: Context, list: List<Node>): Boolean {
        stopCore()
        if (list.isEmpty()) return false
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libxray.so")
        if (!bin.exists()) { mainExec.execute { status = i18n("缺少 Xray 内核", "Missing Xray core",
            "Xray core tidak ada", "Отсутствует рентгеновское ядро") }; return false }
        val cfg = File(ctx.filesDir, "xray_cfg.json")
        val working = list.toMutableList()
        var attempt = 0
        while (attempt < 40) {
            attempt++
            try {
                cfg.writeText(buildConfig(working))
            } catch (t: Throwable) {
                mainExec.execute { status = i18n("配置生成失败：${t.message}",
                    "Failed to generate config: ${t.message}",
                    "Gagal membuat konfigurasi: ${t.message}", "Не удалось создать конфигурацию: ${t.message}").take(120) }
                return false
            }
            try {
                val pb = ProcessBuilder(bin.absolutePath, "run", "-c", cfg.absolutePath)
                pb.redirectErrorStream(true)
                val p = pb.start()
                proc = p
                try {
                    Runtime.getRuntime().addShutdownHook(Thread { try { p.destroy() } catch (_: Throwable) { } })
                } catch (_: Throwable) { }
                coreLog = StringBuilder()
                Thread {
                    try {
                        p.inputStream.bufferedReader().forEachLine { line ->
                            synchronized(coreLog) {
                                coreLog.append(line).append('\n')
                                if (coreLog.length > 8000) coreLog.delete(0, coreLog.length - 8000)
                            }
                        }
                    } catch (_: Throwable) { }
                }.start()
                var ok = false
                for (k in 0 until 40) {
                    if (!p.isAlive) break
                    try {
                        Socket().use { it.connect(InetSocketAddress("127.0.0.1", BASE_PORT), 200) }
                        ok = true; break
                    } catch (_: Throwable) { Thread.sleep(150) }
                }
                if (ok) {
                    mainExec.execute { running = true }
                    return true
                }
                val log = synchronized(coreLog) { coreLog.toString() }
                // 错误里带 outN 就剔除该节点再试: 一个坏配置不该拖垮全部节点
                val bad = Regex("tag out(\\d+)").find(log)?.groupValues?.getOrNull(1)?.toIntOrNull()
                stopCore()
                if (bad != null && bad in working.indices) {
                    working.removeAt(bad)
                    mainExec.execute { status = i18n("跳过不兼容节点 #$bad，重试…",
                        "Skipping incompatible node #$bad; retrying…",
                        "Melewati node tidak kompatibel #$bad; mencoba lagi…", "Пропуск несовместимого узла №$bad; повторная попытка…") }
                    continue
                }
                val err = log.lines().firstOrNull { it.contains("Failed") || it.contains("failed") }
                    ?: i18n("未知错误", "Unknown error", "Kesalahan tidak diketahui", "Неизвестная ошибка")
                mainExec.execute { status = i18n("内核启动失败：" + err,
                    "Core start failed: " + err, "Core gagal dijalankan: " + err, "Ошибка запуска ядра: " + err).take(160); running = false }
                return false
            } catch (t: Throwable) {
                stopCore()
                mainExec.execute { status = i18n("内核启动异常：${t.message}",
                    "Core start error: ${t.message}",
                    "Error saat menjalankan core: ${t.message}", "Ошибка запуска ядра: ${t.message}") }
                return false
            }
        }
        return false
    }

    private fun stopCore() {
        try { proc?.destroy() } catch (_: Throwable) { }
        proc = null
        running = false
    }

    // 真·数据面探测: 经节点做 HTTPS GET(CONNECT+TLS+读一个字节), 只看 CONNECT 200 会被"只握手不通数据"的假节点骗
    private fun probe(port: Int, timeoutMs: Int = 4000): Int {
        val urls = listOf(
            "https://www.gstatic.com/generate_204",
            "https://www.cloudflare.com/cdn-cgi/trace"
        )
        for (u in urls) {
            val t0 = System.currentTimeMillis()
            try {
                val c = URL(u).openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
                val hc = c as java.net.HttpURLConnection
                hc.connectTimeout = 3500
                hc.readTimeout = timeoutMs
                hc.instanceFollowRedirects = false
                hc.useCaches = false
                val code = hc.responseCode
                var ok = code in 200..399
                if (ok && code != 204) {
                    // 非 204 的端点要求真读到数据, 防"只握手不通数据"的假节点
                    var got = -1
                    try { got = hc.inputStream.read() } catch (_: Throwable) { }
                    ok = got >= 0
                }
                hc.disconnect()
                if (ok) return (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
            } catch (_: Throwable) { }
        }
        return -1
    }

    // ---------- 节点实测吞吐(下行/上行) ----------
    private fun speedFile(ctx: Context) = File(ctx.filesDir, "proxy_speed.txt")

    private fun loadSpeeds(ctx: Context) {
        try {
            val map = HashMap<String, Speed>()
            for (line in speedFile(ctx).readLines()) {
                val parts = line.split('	', limit = 4)
                if (parts.size < 4) continue
                val d = parts[0].toIntOrNull() ?: continue
                val u = parts[1].toIntOrNull() ?: continue
                val ts = parts[2].toLongOrNull() ?: 0L
                if (parts[3].isNotBlank()) map[parts[3]] = Speed(d, u, ts)
            }
            speeds = map
        } catch (_: Throwable) { }
    }

    private fun persistSpeeds() {
        val ctx = host ?: return
        try {
            val lines = speeds.entries.take(800).map {
                "${it.value.downKbps}\t${it.value.upKbps}\t${it.value.ts}\t${it.key}"
            }
            speedFile(ctx).writeText(lines.joinToString("\n"))
        } catch (_: Throwable) { }
    }

    fun fmtKbps(k: Int): String = when {
        k <= 0 -> "—"
        k >= 1000 -> String.format(java.util.Locale.US, "%.1fM", k / 1000f)
        else -> "${k}K"
    }

    fun speedLabel(uri: String): String {
        val s = speeds[uri] ?: return "↓— ↑—"
        return "↓${fmtKbps(s.downKbps)} ↑${fmtKbps(s.upKbps)}"
    }

    fun isSpeedTesting(uri: String): Boolean = speedTesting.contains(uri)

    fun testSpeed(ctx: Context, idx: Int) {
        if (busy) { status = i18n("正在连接，稍后再测速", "Connecting; test speed later",
            "Sedang menyambung; uji kecepatan nanti", "Подключение; скорость проверю позже"); return }
        val n = nodes.getOrNull(idx) ?: return
        if (speedTesting.contains(n.uri) || speedTesting.size >= 2) return
        Thread { testSpeedInternal(ctx, idx) }.start()
    }

    // 经节点本地 HTTP 入站测真实吞吐; 同一时间最多 2 条, 避免互相抢带宽
    private fun testSpeedInternal(ctx: Context, idx: Int) {
        val n = nodes.getOrNull(idx) ?: return
        if (speedTesting.contains(n.uri) || speedTesting.size >= 2) return
        mainExec.execute { speedTesting = speedTesting + n.uri }
        try {
            if (!running) {
                mainExec.execute { status = i18n("启动内核测速…", "Starting core for speed test…",
                    "Menjalankan core untuk uji kecepatan…", "Запускаем ядро ​​для проверки скорости…") }
                if (!startCore(ctx, nodes)) return
            }
            val port = BASE_PORT + idx
            val down = measureDown(port, 4_000_000)
            val up = measureUp(port, 512 * 1024)
            val sp = Speed(down, up, System.currentTimeMillis())
            mainExec.execute {
                speeds = speeds + (n.uri to sp)
                persistSpeeds()
            }
        } catch (_: Throwable) { }
        finally {
            mainExec.execute { speedTesting = speedTesting - n.uri }
        }
    }

    private fun measureDown(port: Int, wantBytes: Int): Int {
        val urls = listOf(
            "https://speed.cloudflare.com/__down?bytes=$wantBytes",
            "https://cachefly.cachefly.net/1mb.test"
        )
        for (u in urls) {
            try {
                val c = URL(u).openConnection(
                    Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
                ) as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 20000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
                val code = c.responseCode
                if (code !in 200..299) { c.disconnect(); continue }
                val input = c.inputStream
                val buf = ByteArray(64 * 1024)
                val t0 = System.nanoTime()
                var total = 0L
                var end = t0
                while (total < wantBytes) {
                    val r = input.read(buf)
                    if (r < 0) break
                    total += r
                    end = System.nanoTime()
                    if (end - t0 > 20_000_000_000L) break
                }
                try { input.close() } catch (_: Throwable) { }
                c.disconnect()
                val sec = (end - t0) / 1_000_000_000.0
                if (total > 100_000 && sec > 0.05) {
                    return ((total * 8.0 / 1000.0) / sec).toInt().coerceAtLeast(1)
                }
            } catch (_: Throwable) { }
        }
        return 0
    }

    private fun measureUp(port: Int, bytes: Int): Int {
        return try {
            val c = URL("https://speed.cloudflare.com/__up").openConnection(
                Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
            ) as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 20000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setFixedLengthStreamingMode(bytes)
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
            val payload = ByteArray(64 * 1024) { (it * 31).toByte() }
            val out = c.outputStream
            val t0 = System.nanoTime()
            var sent = 0
            while (sent < bytes) {
                val n = minOf(payload.size, bytes - sent)
                out.write(payload, 0, n)
                sent += n
            }
            out.flush()
            try { c.responseCode } catch (_: Throwable) { }
            val sec = (System.nanoTime() - t0) / 1_000_000_000.0
            try { out.close() } catch (_: Throwable) { }
            c.disconnect()
            if (sent > 100_000 && sec > 0.05) ((sent * 8.0 / 1000.0) / sec).toInt().coerceAtLeast(1) else 0
        } catch (_: Throwable) {
            0
        }
    }

    fun startAndTest(ctx: Context) {
        if (busy) return
        val list = nodes
        if (list.isEmpty()) { status = i18n("请先导入代理文件", "Import a proxy file first",
            "Impor file proksi terlebih dahulu", "Сначала импортируйте прокси-файл"); return }
        busy = true
        status = i18n("启动内核…", "Starting core…", "Menjalankan core…", "Запускаем ядро…")
        Thread {
            try {
                if (!startCore(ctx, list)) { mainExec.execute { busy = false }; return@Thread }
                runTest(list)
            } catch (t: Throwable) {
                mainExec.execute { status = i18n("测速异常：${t.message}",
                    "Speed test error: ${t.message}",
                    "Error uji kecepatan: ${t.message}", "Ошибка теста скорости: ${t.message}").take(120) }
            } finally {
                mainExec.execute { busy = false }
            }
        }.start()
    }

    private fun writeGoodFile(ctx: Context) {
        val now = System.currentTimeMillis()
        goodSince.entries.removeIf { now - it.value > GOOD_TTL_MS }
        try {
            File(ctx.filesDir, "proxy_good.txt").writeText(
                goodSince.entries.sortedBy { it.key }
                    .joinToString("" + 10.toChar()) { "${it.key}\t${it.value}" }
            )
        } catch (_: Throwable) { }
    }

    // fast=true: 24 路并发, 找到 3 个可用节点就停, 给自动连接快速出结果;
    // 找到的节点会带"最后可用时间"保存, 超过 7 天没再可用的会在读写时被移除。
    private fun runTest(list: List<Node>, fast: Boolean = false): Int {
        mainExec.execute { status = if (fast) i18n("快速检测中 0/${list.size}",
            "Quick check 0/${list.size}",
            "Pemeriksaan cepat 0/${list.size}", "Быстрая проверка 0/${list.size}") else i18n("测速中 0/${list.size}",
            "Speed testing 0/${list.size}",
            "Uji kecepatan 0/${list.size}", "Тестирование скорости 0/${list.size}") }
        val results = java.util.concurrent.ConcurrentHashMap<Int, Int>()
        val queue = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        for (i in list.indices) queue.add(i)
        val done = AtomicInteger(0)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val workers = minOf(24, list.size.coerceAtLeast(1))
        val pool = Executors.newFixedThreadPool(workers)
        repeat(workers) {
            pool.execute {
                while (!stop.get()) {
                    val i = queue.poll() ?: break
                    val ms = probe(BASE_PORT + i, if (fast) 4000 else 5000)
                    results[i] = ms
                    val usableNow = results.values.count { it > 0 }
                    if (fast && usableNow >= 3) stop.set(true)
                    val d = done.incrementAndGet()
                    if (d % 5 == 0 || d == list.size || (fast && usableNow >= 3)) {
                        val snapshot = HashMap(results)
                        val usable = snapshot.values.count { it > 0 }
                        mainExec.execute {
                            pings = snapshot
                            status = if (fast) i18n("快速检测 $d/${list.size}（可用 $usable）",
                                "Quick check $d/${list.size} ($usable usable)",
                                "Pemeriksaan cepat $d/${list.size} ($usable tersedia)", "Быстрая проверка $d/${list.size} ($usable можно использовать)")
                            else i18n("测速中 $d/${list.size}（可用 $usable）",
                                "Speed testing $d/${list.size} ($usable usable)",
                                "Uji kecepatan $d/${list.size} ($usable tersedia)", "Тестирование скорости $d/${list.size} (можно использовать $usable)")
                        }
                    }
                }
            }
        }
        pool.shutdown()
        pool.awaitTermination(if (fast) 2 else 8, TimeUnit.MINUTES)
        val snapshot = HashMap(results)
        val goodMap = snapshot.filterValues { it > 0 }
        val best = goodMap.entries.minByOrNull { it.value }?.key ?: -1
        mainExec.execute { pings = snapshot }
        if (best >= 0) {
            val now = System.currentTimeMillis()
            for (i in goodMap.keys) list.getOrNull(i)?.let { goodSince[it.uri] = now }
            selected = best
            host?.getSharedPreferences("endpix", Context.MODE_PRIVATE)
                ?.edit()?.putInt("proxySel", best)?.apply()
            val goodSet = goodMap.keys
            val usable = goodSet.size
            host?.let { writeGoodFile(it) }
            mainExec.execute {
                goodIdx = goodSet
                pings = snapshot.filterKeys { it in goodSet }
                status = i18n("可用 $usable 个（已保存），已选最快：${list[best].name}",
                    "Usable: $usable (saved); fastest selected: ${list[best].name}",
                    "Tersedia $usable (tersimpan); tercepat dipilih: ${list[best].name}", "Можно использовать: $usable (сохранено); самый быстрый выбранный: ${list[best].name}")
            }
            applyBrowserProxy(true, BASE_PORT + best)
            // 自动测一次选中节点的实测上下行(结果缓存并显示在节点行)
            val h = host
            if (h != null) Thread {
                try { Thread.sleep(1200) } catch (_: Throwable) { }
                testSpeedInternal(h, best)
            }.start()
            return usable
        } else {
            mainExec.execute { status = i18n("导入的代理节点均不可用，请检查代理文件",
                "No imported proxy node is usable; check the proxy file",
                "Tidak ada node proksi impor yang bisa dipakai; periksa file proksi", "Ни один импортированный прокси-узел не может быть использован; проверьте файл прокси") }
            applyBrowserProxy(false, 0)
            return 0
        }
    }

    fun selectAndUse(ctx: Context, idx: Int) {
        if (!unlocked) { status = i18n("请先长按解锁代理", "Long-press to unlock the proxy first",
            "Tekan lama untuk membuka proksi dulu", "Нажмите и удерживайте, чтобы сначала разблокировать прокси"); return }
        if (idx !in nodes.indices) return
        if (busy) { status = i18n("正在处理，请稍候…", "Busy; please wait…",
            "Sedang sibuk; mohon tunggu…", "Занятый; пожалуйста, подождите…"); return }
        selected = idx
        host?.getSharedPreferences("endpix", Context.MODE_PRIVATE)?.edit()?.putInt("proxySel", idx)?.apply()
        if (!running) {
            val nodeName = nodes[idx].name
            busy = true
            status = i18n("正在启动内核并连接 ${nodes[idx].name}…",
                "Starting core and connecting ${nodes[idx].name}…",
                "Menjalankan core dan menyambung ${nodes[idx].name}…", "Запускаем ядро ​​и подключаем ${nodes[idx].name}…")
            Thread {
                try {
                    if (!startCore(ctx, nodes)) {
                        mainExec.execute { busy = false }
                        return@Thread
                    }
                    val ms = probe(BASE_PORT + idx)
                    mainExec.execute {
                        busy = false
                        pings = pings + (idx to ms)
                        if (ms > 0) {
                            applyBrowserProxy(true, BASE_PORT + idx)
                            status = i18n("已连接到 $nodeName（${ms}ms）",
                                "Connected to $nodeName (${ms}ms)",
                                "Tersambung ke $nodeName (${ms}ms)", "Подключено к $nodeName (${ms}мс)")
                        } else {
                            applyBrowserProxy(false, 0)
                            status = i18n("该节点不可用", "This node is unavailable",
                                "Node ini tidak tersedia", "Этот узел недоступен")
                        }
                    }
                } catch (t: Throwable) {
                    mainExec.execute {
                        busy = false
                        status = i18n("连接失败：${t.message}", "Connection failed: ${t.message}",
                            "Koneksi gagal: ${t.message}", "Соединение не удалось: ${t.message}").take(160)
                    }
                }
            }.start()
            return
        }
        val ms = pings[idx] ?: probe(BASE_PORT + idx)
        pings = pings + (idx to ms)
        if (ms > 0) {
            applyBrowserProxy(true, BASE_PORT + idx)
            status = i18n("已切换到 ${nodes[idx].name}（${ms}ms）",
                "Switched to ${nodes[idx].name} (${ms}ms)",
                "Beralih ke ${nodes[idx].name} (${ms}ms)", "Переключено на ${nodes[idx].name} (${ms}мс)")
        } else {
            applyBrowserProxy(false, 0)
            status = i18n("该节点不可用", "This node is unavailable", "Node ini tidak tersedia", "Этот узел недоступен")
        }
    }

    /** 系统 VPN 是否已连通且有效(有 INTERNET 能力). */
    private fun vpnConnectedNow(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE)
                as android.net.ConnectivityManager
            for (n in cm.allNetworks) {
                val c = cm.getNetworkCapabilities(n) ?: continue
                if (!c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue
                if (c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) return true
            }
            false
        } catch (_: Throwable) { false }
    }

    /**
     * VPN 联动: 系统 VPN 连通时自动停掉本机订阅代理(避免双重代理);
     * VPN 断开且当前网页需要代理时, 自动重新开启订阅.
     */
    private fun startVpnWatch(app: Context) {
        if (vpnWatchStarted) return
        vpnWatchStarted = true
        Thread {
            var last = false
            while (true) {
                try {
                    val now = vpnConnectedNow(app)
                    val changed = now != last
                    last = now
                    mainExec.execute {
                        if (now != vpnActive) vpnActive = now
                        if (now) {
                            if (isProxyActive() || running) {
                                stop(app)
                                status = i18n("系统 VPN 已连通，代理订阅已自动关闭",
                                    "System VPN connected; subscription proxy turned off automatically",
                                    "VPN sistem tersambung; proksi langganan otomatis dimatikan", "Системный VPN подключен; прокси-сервер по подписке отключается автоматически")
                            }
                        } else if (changed && BrowserHub.visible && !isProxyActive() &&
                            BrowserHub.url.isNotBlank() && BrowserHub.currentUrlNeedsProxy()
                        ) {
                            status = i18n("系统 VPN 已断开，自动开启代理订阅…",
                                "System VPN disconnected; turning subscription proxy on…",
                                "VPN sistem terputus; menyalakan proksi langganan…", "Системный VPN отключен; включение прокси-сервера по подписке…")
                            connectAuto(app, BrowserHub.url)
                        }
                    }
                } catch (_: Throwable) { }
                try { Thread.sleep(1500L) } catch (_: InterruptedException) { return@Thread }
            }
        }.apply { isDaemon = true }.start()
    }

    fun stop(ctx: Context) {
        applyBrowserProxy(false, 0)
        stopCore()
        status = i18n("已停止", "Stopped", "Dihentikan", "Остановлено")
    }

    fun testAgain(ctx: Context) {
        if (busy) return
        if (!running) { startAndTest(ctx); return }
        busy = true
        Thread {
            try {
                runTest(nodes)
            } catch (t: Throwable) {
                mainExec.execute { status = i18n("测速异常：${t.message}",
                    "Speed test error: ${t.message}",
                    "Error uji kecepatan: ${t.message}", "Ошибка теста скорости: ${t.message}").take(120) }
            } finally {
                mainExec.execute { busy = false }
            }
        }.start()
    }

    // ---------- WebView 代理 ----------

    fun applyBrowserProxy(on: Boolean, port: Int) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            status = i18n("当前 WebView 不支持代理覆盖",
                "The current WebView does not support proxy override",
                "WebView saat ini tidak mendukung override proksi", "Текущий WebView не поддерживает переопределение прокси-сервера.")
            return
        }
        try {
            if (on && port > 0) {
                val cfg = ProxyConfig.Builder()
                    .addProxyRule("http://127.0.0.1:$port")
                    .build()
                ProxyController.getInstance().setProxyOverride(cfg, mainExec) {
                    enabled = true
                    status = i18n("浏览器已走代理 127.0.0.1:$port",
                        "Browser now uses proxy 127.0.0.1:$port",
                        "Browser kini memakai proksi 127.0.0.1:$port", "Браузер теперь использует прокси 127.0.0.1:$port")
                    val t = pendingNav
                    pendingNav = null
                    if (t != null) dialogOpen = false   // 自动连接不占着窗口
                    BrowserHub.navigateInternal(t ?: "https://www.pinterest.com/")
                }
            } else {
                ProxyController.getInstance().clearProxyOverride(mainExec) {
                    enabled = false
                }
            }
        } catch (t: Throwable) {
            status = i18n("设置代理失败：${t.message}", "Failed to set proxy: ${t.message}",
                "Gagal mengatur proksi: ${t.message}", "Не удалось установить прокси: ${t.message}")
        }
    }

    // 只展示可用节点(测速后 goodIdx 非空), 下标保持与内核端口一致的原始下标
    fun visibleNodes(): List<Pair<Int, Node>> =
        nodes.indices.filter { goodIdx.isEmpty() || it in goodIdx }.map { it to nodes[it] }

    fun coreLogText(): String = synchronized(coreLog) { coreLog.toString() }
}

@Composable
fun ProxyDialog(ctx: Context) {
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val vis = ProxyHub.visibleNodes()
    Dialog(onDismissRequest = { }) {
        Column(
            Modifier.fillMaxWidth(0.94f)
                .heightIn(max = (cfg.screenHeightDp * 0.9f).dp)
                .epMenuBackground(RoundedCornerShape(8.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(8.dp))
                .padding(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("Pinterest 代理", "Pinterest Proxy", "Proksi Pinterest", "Прокси-сервер Pinterest"), color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (ProxyHub.running) i18n("内核运行中", "Core running", "Core berjalan", "Основной бег") else i18n("未启动", "Not started", "Belum dimulai", "Не запущено"),
                    color = if (ProxyHub.running) Ep.Accent else Ep.Sub, fontSize = 10.sp
                )
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.size(24.dp).epClickable(interactionSource = null, indication = null) {
                        ProxyHub.dialogOpen = false
                    },
                    contentAlignment = Alignment.Center
                ) { EpIcon(36, Ep.DangerSoft, size = 17.dp) }
            }
            Spacer(Modifier.height(4.dp))
            Text(ProxyHub.status, color = Ep.Sub, fontSize = 10.sp, maxLines = 3)
            Spacer(Modifier.height(12.dp))
            if (!ProxyHub.unlocked) {
                // 首次解锁: 长按主按钮满 10 秒才允许使用代理; 进度条从左侧填充
                var holdStart by remember { mutableStateOf(0L) }
                LaunchedEffect(holdStart) {
                    if (holdStart == 0L) { ProxyHub.unlockHoldMs = 0L; return@LaunchedEffect }
                    while (true) {
                        val el = android.os.SystemClock.elapsedRealtime() - holdStart
                        ProxyHub.unlockHoldMs = el
                        if (el >= 10_000L) { ProxyHub.unlock(ctx); break }
                        kotlinx.coroutines.delay(50)
                    }
                }
                val frac = (ProxyHub.unlockHoldMs / 10000f).coerceIn(0f, 1f)
                Box(
                    Modifier.fillMaxWidth().height(46.dp)
                        .background(Ep.Accent.copy(alpha = 0.10f), RoundedCornerShape(5.dp))
                        .border(1.dp, Ep.Accent, RoundedCornerShape(5.dp))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                holdStart = android.os.SystemClock.elapsedRealtime()
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    if (ev.changes.none { it.pressed }) break
                                }
                                holdStart = 0L
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.fillMaxWidth(frac).fillMaxHeight()
                            .align(Alignment.CenterStart)
                            .background(Ep.Accent.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                    )
                    Text(
                        if (ProxyHub.unlockHoldMs > 0L)
                            i18n("继续长按解锁 ${(frac * 100).toInt()}%",
                                "Keep holding to unlock ${(frac * 100).toInt()}%",
                                "Terus tekan untuk membuka ${(frac * 100).toInt()}%", "Продолжайте удерживать, чтобы разблокировать ${(frac * 100).toInt()}%")
                        else i18n("长按 10 秒解锁代理", "Hold 10s to unlock proxy",
                            "Tekan 10 detik untuk membuka proksi", "Удерживайте 10 секунд, чтобы разблокировать прокси"),
                        color = Ep.Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(i18n("首次使用需解锁；解锁后可导入代理文件并使用节点",
                    "Unlock on first use; after unlocking you can import a proxy file and use nodes",
                    "Buka kunci saat pertama dipakai; setelah itu impor file proksi dan gunakan node", "Разблокировка при первом использовании; после разблокировки вы можете импортировать прокси-файл и использовать узлы"),
                    color = Ep.Sub, fontSize = 8.5.sp)
            } else Column(Modifier.fillMaxWidth()) {
                Box(
                    Modifier.fillMaxWidth().height(46.dp)
                        .background(Ep.Accent.copy(alpha = 0.18f), RoundedCornerShape(5.dp))
                        .border(1.dp, Ep.Accent, RoundedCornerShape(5.dp))
                        .epClickable(enabled = !ProxyHub.busy, interactionSource = null, indication = null) {
                            if (!ProxyHub.busy) ProxyHub.requestPickFile()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (ProxyHub.busy) i18n("正在处理…", "Processing…", "Memproses…", "Обработка…")
                        else i18n("导入代理文件", "Import proxy file", "Impor file proksi", "Импортировать прокси-файл"),
                        color = Ep.Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (ProxyHub.importedName.isNotBlank())
                        i18n("当前文件：${ProxyHub.importedName}（${ProxyHub.nodes.size} 个节点）",
                            "Current file: ${ProxyHub.importedName} (${ProxyHub.nodes.size} nodes)",
                            "File saat ini: ${ProxyHub.importedName} (${ProxyHub.nodes.size} node)", "Текущий файл: ${ProxyHub.importedName} (${ProxyHub.nodes.size} узлов)")
                    else i18n("尚未导入代理文件", "No proxy file imported", "Belum ada file proksi diimpor", "Не импортирован прокси-файл"),
                    color = Ep.Sub, fontSize = 8.5.sp, maxLines = 2
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    i18n("支持 Xray/v2ray JSON、Clash YAML、vmess/vless/trojan/ss 节点或订阅文件（文本/Base64）；导入后自动测速并连接最快节点，点下方节点可切换",
                        "Supports Xray/v2ray JSON, Clash YAML, vmess/vless/trojan/ss nodes or subscription files (text/Base64); after import it speed-tests and connects to the fastest node automatically; tap a node below to switch",
                        "Mendukung Xray/v2ray JSON, Clash YAML, node vmess/vless/trojan/ss atau file langganan (teks/Base64); setelah diimpor, kecepatan diuji otomatis dan terhubung ke node tercepat; ketuk node di bawah untuk beralih", "Поддерживает узлы Xray/v2ray JSON, Clash YAML, узлы vmess/vless/trojan/ss или файлы подписки (текст/Base64); после импорта он тестирует скорость и автоматически подключается к самому быстрому узлу; коснитесь узла ниже, чтобы переключиться"),
                    color = Ep.Sub, fontSize = 8.5.sp, maxLines = 3
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("节点（${vis.size}）", "Nodes (${vis.size})", "Node (${vis.size})", "Узлы (${vis.size})"), color = Ep.Text, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                Text(i18n("延迟 / 实测 ↓↑", "Latency / speed ↓↑", "Latensi / kecepatan ↓↑", "Задержка/скорость ↓↑"), color = Ep.Sub, fontSize = 9.sp)
            }
            Spacer(Modifier.height(5.dp))
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 460.dp)
                    .background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .padding(3.dp)
            ) {
                if (vis.isEmpty()) {
                    item {
                        Text(
                            i18n("尚未导入代理文件，点上方「导入代理文件」",
                                "No proxy file imported. Tap “Import proxy file” above.",
                                "Belum ada file proksi diimpor. Ketuk “Impor file proksi” di atas.", "Не импортирован прокси-файл. Нажмите «Импортировать прокси-файл» выше."),
                            color = Ep.Sub, fontSize = 9.sp,
                            modifier = Modifier.fillMaxWidth().padding(10.dp)
                        )
                    }
                }
                itemsIndexed(vis) { _, item ->
                    val (idx, n) = item
                    val ms = ProxyHub.pings[idx]
                    val sel = idx == ProxyHub.selected
                    val testing = ProxyHub.isSpeedTesting(n.uri)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp)
                            .background(
                                if (sel) Ep.HighlightSel else Ep.Panel,
                                RoundedCornerShape(4.dp)
                            )
                            .border(
                                1.dp,
                                if (sel) Ep.HighlightSel else Ep.Line,
                                RoundedCornerShape(4.dp)
                            )
                            .clickable { ProxyHub.selectAndUse(ctx, idx) }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                n.name,
                                color = if (sel) Color.Black else Ep.Text, fontSize = 10.sp, maxLines = 1
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    when {
                                        ms == null -> i18n("延迟 —", "Latency —", "Latensi —", "Задержка —")
                                        ms > 0 -> i18n("延迟 ${ms}ms", "Latency ${ms}ms", "Latensi ${ms}ms", "Задержка ${ms}мс")
                                        else -> i18n("延迟 超时", "Latency timeout", "Latensi timeout", "Тайм-аут задержки")
                                    },
                                    color = when {
                                        ms != null && ms > 0 -> Ep.Accent
                                        ms != null -> Color(0xFFE07070)
                                        else -> Ep.Sub
                                    },
                                    fontSize = 8.5.sp
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    ProxyHub.speedLabel(n.uri),
                                    color = if ((ProxyHub.speeds[n.uri]?.downKbps ?: 0) > 0) Ep.Accent else Ep.Sub,
                                    fontSize = 8.5.sp, maxLines = 1
                                )
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (testing) i18n("测速中…", "Testing…", "Menguji…", "Тестирование…") else i18n("测速", "Test", "Uji", "Тест"),
                            color = if (testing) Ep.Sub else Ep.Accent,
                            fontSize = 9.sp,
                            modifier = Modifier.epClickable(
                                enabled = !testing,
                                interactionSource = null,
                                indication = null
                            ) { ProxyHub.testSpeed(ctx, idx) }
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            when {
                                !ProxyHub.unlocked -> i18n("未解锁", "Locked", "Terkunci", "Заблокировано")
                                sel -> i18n("使用中", "In use", "Dipakai", "В использовании")
                                else -> i18n("连接", "Connect", "Sambung", "Соединять")
                            },
                            color = if (sel) Color.Black else Ep.Sub,
                            fontSize = 9.sp
                        )
                    }
                }
            }
        }
    }
}
