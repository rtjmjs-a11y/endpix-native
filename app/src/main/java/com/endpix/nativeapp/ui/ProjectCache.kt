package com.endpix.nativeapp.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File

/**
 * 缓存项目: 关闭标签/导出项目时把当前完整快照(画布+图层+帧+撤销步骤)保留到列表。
 * 结构尽量简单: 每个缓存 = 1 个主文件(.snap 画布 / .replay 回放) + 1 个 .webp 缩略图 + 1 个 .meta 文本。
 * 画布缓存前缀 c_, 回放缓存前缀 r_; 缓存列表按类型分区显示。
 */
data class CacheProject(
    val id: String,
    val name: String,
    val w: Int,
    val h: Int,
    val timeMs: Long,
    val snap: File,          // 主文件: 画布=.snap, 回放=.replay
    val thumb: File?,
    val sizeBytes: Long,
    val kind: Int = 0,       // 0=画布 1=回放 2=地图
    val extra: String = "",  // 回放: 帧数等信息; 地图: 层数
    val tileW: Int = 0, val tileH: Int = 0,   // 地图: 单格像素
) {
    val isReplay: Boolean get() = kind == 1
    val isMap: Boolean get() = kind == 2
}

object ToolHub {
    var current by mutableIntStateOf(0)   // 当前工具实时值(MainActivity 切换时立刻写)
}

object StudioHub {
    var mode by mutableIntStateOf(-1)   // -1 关闭; 0 新建 / 1 调整大小 / 2 模板库 / 3 缓存列表
}

object ProjectCacheHub {
    var open: (String) -> Unit = {}
    var openReplay: (String) -> Unit = {}
    var openMap: (String) -> Unit = {}
    var delete: (String) -> Unit = {}
    var saveActive: (onDone: (Boolean) -> Unit) -> Unit = { it(false) }
    var rev by mutableIntStateOf(0)
    fun bump() { rev++ }
}

/** 模板库/缓存列表的导出模式: 导出文件 or 分享到其他应用. */
object StudioShareHub {
    var shareTemplate: ((String) -> Unit)? = null
    var exportCache: ((String) -> Unit)? = null
    var shareCache: ((String) -> Unit)? = null
    // 画布 ⚙ → 导出 → 导出为模板: 把当前画布合成图存成模板库 u_*.webp
    var saveCanvasTemplate: (() -> Unit)? = null
}

fun projectCacheDir(ctx: Context): File =
    File(ctx.filesDir, "cache_projects").apply { if (!exists()) mkdirs() }

private fun primarySuffixOf(name: String): String? = when {
    name.startsWith("c_") && name.endsWith(".snap") -> ".snap"
    name.startsWith("r_") && name.endsWith(".replay") -> ".replay"
    else -> null
}

/** 地图标签的 .emap 也作为缓存列表的一类; 直接从 files/maps 读取. */
private fun readMapMeta(f: File): IntArray? {
    return try {
        val b = f.readBytes()
        if (b.size < 16) return null
        fun u32(o: Int): Long = (b[o].toLong() and 255) or
            ((b[o + 1].toLong() and 255) shl 8) or
            ((b[o + 2].toLong() and 255) shl 16) or
            ((b[o + 3].toLong() and 255) shl 24)
        if (u32(0) != 0x314D5045L || u32(4) != 1L) {
            return null
        }
        val rawLen = u32(8)
        val clen = u32(12)
        if (rawLen < 28 || rawLen > 64L * 1024 * 1024 || clen <= 0 || 16L + clen > b.size) {
            return null
        }
        val raw = ByteArray(rawLen.toInt())
        val inf = java.util.zip.Inflater()
        inf.setInput(b, 16, clen.toInt())
        val n = inf.inflate(raw, 0, raw.size)
        try { inf.end() } catch (_: Throwable) { }
        if (n < 28) return null
        fun le(o: Int): Int = (raw[o].toInt() and 255) or
            ((raw[o + 1].toInt() and 255) shl 8) or
            ((raw[o + 2].toInt() and 255) shl 16) or
            ((raw[o + 3].toInt() and 255) shl 24)
        intArrayOf(le(0), le(4), le(8), le(12), le(16))
    } catch (_: Throwable) { null }
}

private fun loadMapCaches(ctx: Context): List<CacheProject> {
    val dir = File(ctx.filesDir, "maps")
    val files = dir.listFiles()?.filter { it.isFile && it.name.startsWith("map_") &&
        it.name.endsWith(".emap") } ?: return emptyList()
    val out = ArrayList<CacheProject>()
    for (f in files) {
        val meta = readMapMeta(f)
        if (meta == null) continue
        val id = f.name.removeSuffix(".emap")
        val num = id.removePrefix("map_").toIntOrNull() ?: 0
        val tab = MapHub.tabs.firstOrNull { it.id == num }
        val sideName = try { File(dir, "$id.name").takeIf { it.isFile }?.readText()?.trim() } catch (_: Throwable) { null }
        val name = tab?.name ?: sideName?.ifBlank { null } ?: i18n("地图 $num", "Map $num", "Peta $num", "Карта $num")
        val w = meta[0]; val h = meta[1]; val layers = meta[4]
        val thumb = File(dir, "$id.webp").takeIf { it.exists() }
        out.add(CacheProject(id, name, w, h, f.lastModified(), f, thumb, f.length(), 2,
            if (layers > 0) i18n("$layers 层", if (layers == 1) "1 layer" else "$layers layers", if (layers == 1) "1 lapisan" else "$layers lapisan", if (layers == 1) "1 слой" else "$layers слоёв") else "", meta[2], meta[3]))
    }
    return out
}

fun loadCacheProjects(ctx: Context): List<CacheProject> {
    val dir = projectCacheDir(ctx)
    val base = dir.listFiles()
        ?.filter { it.isFile && primarySuffixOf(it.name) != null }
        ?.mapNotNull { f ->
            val suf = primarySuffixOf(f.name) ?: return@mapNotNull null
            val id = f.name.removeSuffix(suf)
            val meta = File(dir, "$id.meta")
            var name = ""
            var w = 0
            var h = 0
            var t = 0L
            var kind = if (suf == ".replay") 1 else 0
            var extra = ""
            try {
                if (meta.exists()) {
                    val lines = meta.readLines()
                    name = lines.getOrNull(0) ?: ""
                    w = lines.getOrNull(1)?.toIntOrNull() ?: 0
                    h = lines.getOrNull(2)?.toIntOrNull() ?: 0
                    t = lines.getOrNull(3)?.toLongOrNull() ?: 0L
                    kind = lines.getOrNull(4)?.toIntOrNull() ?: kind
                    extra = lines.getOrNull(5) ?: ""
                }
            } catch (_: Throwable) { }
            if (name.isBlank()) name =
                (if (kind == 1) i18n("回放 ") else i18n("缓存 ")) + id.removePrefix("c_").removePrefix("r_")
            val thumb = File(dir, "$id.webp").takeIf { it.exists() }
            CacheProject(id, name, w, h, if (t > 0) t else f.lastModified(), f, thumb,
                f.length(), kind, extra)
        }
        ?.sortedByDescending { it.timeMs }
        ?: emptyList()
    return (base + loadMapCaches(ctx)).sortedByDescending { it.timeMs }
}

fun formatCacheSize(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> String.format("%.2fGB", bytes / 1e9)
    bytes >= 1_000_000L -> String.format("%.1fMB", bytes / 1e6)
    bytes >= 1_000L -> String.format("%.0fKB", bytes / 1e3)
    else -> "${bytes}B"
}
