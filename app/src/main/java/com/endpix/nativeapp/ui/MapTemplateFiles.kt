package com.endpix.nativeapp.ui

import android.content.Context
import java.io.File

/** 一张“我的地图模板”(files/templates/m_<millis>_<名称>.tmx, 自包含 RW/Tiled 格式). */
data class MyMapTemplateEntry(
    val id: String,
    val name: String,
    val w: Int,
    val h: Int,
    val tileW: Int,
    val tileH: Int,
    val file: File,
)

/** 地图模板文件: 只有 RW/Tiled TMX 一种格式(单文件, 图集 embedded_png 内嵌). */
object MapTemplateFiles {
    fun dir(ctx: Context): File = File(ctx.filesDir, "templates").apply { if (!exists()) mkdirs() }

    fun list(ctx: Context): List<MyMapTemplateEntry> {
        val d = File(ctx.filesDir, "templates")
        return d.listFiles()
            ?.filter { it.isFile && it.name.startsWith("m_") && it.name.endsWith(".tmx") }
            ?.mapNotNull { f ->
                val head = try {
                    f.inputStream().use { ins ->
                        val buf = ByteArray(4096)
                        val n = ins.read(buf)
                        if (n <= 0) "" else String(buf, 0, n, Charsets.UTF_8)
                    }
                } catch (_: Throwable) { "" }
                val tag = Regex("<map\\b[^>]*>").find(head)?.value ?: return@mapNotNull null
                fun a(k: String): Int =
                    Regex("$k=\"(\\d+)\"").find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val w = a("width"); val h = a("height")
                if (w <= 0 || h <= 0) return@mapNotNull null
                MyMapTemplateEntry(
                    f.name,
                    displayName(f.name),
                    w, h,
                    a("tilewidth").takeIf { it > 0 } ?: 20,
                    a("tileheight").takeIf { it > 0 } ?: 20,
                    f
                )
            }
            ?.sortedByDescending { it.file.lastModified() }
            ?: emptyList()
    }

    fun displayName(fileName: String): String {
        var n = fileName.removeSuffix(".tmx").removePrefix("m_")
        val us = n.indexOf('_')
        if (us >= 0) n = n.substring(us + 1)
        return n.ifBlank { i18n("地图模板", "Map template", "Templat peta", "Шаблон карты") }
    }

    fun safeName(raw: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "map" }.take(32)
}
