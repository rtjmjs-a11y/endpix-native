package com.endpix.nativeapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 地图 Units 层「加载单位面板」数据源: 只读取用户提供的游戏 APK 样本里的单位资源。
 *
 * 单位来源合并:
 *  - units.tsx 中可放置的单位名(地图 Units 层实际使用的名称);
 *  - assets/units 目录下全部 .ini 的 INI 单位(含 copyFrom 继承与 overrideAndReplace 替换别名);
 *  - dex 内置单位(BuiltinUnitType, 无 INI 时使用 APK res/drawable 精灵)。
 *
 * 每个单位保存真实实体精灵(本体+背图+炮塔首帧)与队伍色着色规则(RW 着色器公式)、
 * 地图生成偏移(getMapOffsetX/Y)、footprint/constructionFootprint 供地图编辑器正确落位。
 */
/** 单位合成图层(背图/本体/炮塔/腿/手臂): x/y 为相对单位中心的世界像素偏移. */
data class RwUnitPart(
    val entry: String,
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val teamColored: Boolean = false,
    val frames: Int = 1,
    val frameW: Int = 0,
    val frameH: Int = 0,
    /** 0=以 (x,y) 为中心绘制; 1=腿部连接段(从脚 x,y 指向身体附着点 attachX/Y). */
    val mode: Int = 0,
    val attachX: Float = 0f,
    val attachY: Float = 0f,
)

data class RwUnitSpec(
    val name: String,               // 写入 TSX `unit` 属性的单位名(原版别名/内置名/INI 名)
    val displayName: String,
    val isBuilding: Boolean,
    val source: String,             // "ini" / "dex"
    val iniEntry: String = "",      // 来源 INI(或 DEX 类说明)
    val bodyEntry: String = "",     // APK zip 内精灵路径
    val backEntry: String = "",
    val turretEntry: String = "",
    val frameCount: Int = 1,
    val frameW: Int = 0,
    val frameH: Int = 0,
    val imageScale: Float = 1f,
    val turretScale: Float = 1f,
    val teamMode: String = "pureGreen", // pureGreen / hueAdd / hueShift / disabled
    val teamOnTurret: Boolean = false,
    val mapOffsetX: Float = 10f,    // 相对所在格左上角的生成点(像素; RW tile=20)
    val mapOffsetY: Float = 10f,
    val footprint: IntArray? = null,
    val constructionFootprint: IntArray? = null,
    val radius: Int = 0,
    val displayRadius: Int = 0,
    val parts: List<RwUnitPart> = emptyList(),
) {
    val key: String get() = name.lowercase(Locale.ROOT)
}

object RwUnitCatalog {
    /** RW 默认 10 队伍颜色(Team.initColors: #00ff00,#d02013,...). teamId 0..9 直接对应索引. */
    val TEAM_COLORS: IntArray = intArrayOf(
        0xFF00FF00.toInt(), 0xFFD02013.toInt(), 0xFF0463F3.toInt(), 0xFFFFFF40.toInt(),
        0xFF00FFFF.toInt(), 0xFFD0F8F7.toInt(), 0xFF000000.toInt(), 0xFFFF00EA.toInt(),
        0xFFFF7F18.toInt(), 0xFF9368C4.toInt(),
    )
    const val TEAM_COUNT = 10
    const val TEAM_NONE = -1
    /** 可选队伍属性值: -2(激进/中立敌对) -1(中立) 0..9(玩家1..10). */
    val TEAM_IDS: IntArray = intArrayOf(-2, -1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9)

    fun isValidTeam(teamId: Int): Boolean = teamId in -2..9

    /** 队伍颜色: -1/-2 按 RW Team.getDefaultColorIndex()=5. */
    fun teamColor(teamId: Int): Int = TEAM_COLORS[if (teamId in 0..9) teamId else 5]

    private data class BDef(
        val name: String,
        val body: String,
        val fw: Int = 0,
        val fh: Int = 0,
        val frames: Int = 1,
        val back: String = "",
        val turret: String = "",
        val building: Boolean = false,
        val footprint: IntArray? = null,
        val cfoot: IntArray? = null,
        val ox: Float = 10f,
        val oy: Float = 10f,
    )

    private fun B(
        name: String, body: String, fw: Int = 0, fh: Int = 0, frames: Int = 1,
        back: String = "", turret: String = "", building: Boolean = false,
        footprint: IntArray? = null, cfoot: IntArray? = null,
        ox: Float = 10f, oy: Float = 10f,
    ): Pair<String, BDef> = name.lowercase(Locale.ROOT) to BDef(
        name, body, fw, fh, frames, back, turret, building, footprint, cfoot, ox, oy
    )

    /** dex BuiltinUnitType 的精灵/地图落位表(RW 1.15 源码提取: R.drawable / setWidth / footprint / getMapOffset). */
    private val BUILTINS: Map<String, BDef> = mapOf(
        B("extractor", "extractor", 37, 56, 4, back = "extractor_back", building = true,
            footprint = intArrayOf(0, -1, 0, 0), cfoot = intArrayOf(0, -1, 0, 0)),
        B("landFactory", "land_factory_front", back = "land_factory_back", building = true,
            footprint = intArrayOf(-1, -1, 1, 1), cfoot = intArrayOf(-1, -1, 1, 3)),
        B("airFactory", "air_factory", 40, 61, 5, building = true,
            footprint = intArrayOf(-1, -1, 1, 1), cfoot = intArrayOf(-1, -1, 1, 2)),
        B("seaFactory", "sea_factory", building = true,
            footprint = intArrayOf(-1, -1, 1, 2), cfoot = intArrayOf(-2, -1, 2, 4)),
        B("commandCenter", "base", 53, 68, 4, back = "base_back", building = true,
            footprint = intArrayOf(-1, -1, 1, 1), cfoot = intArrayOf(-1, -1, 1, 2)),
        B("turret", "turret_base", 35, 44, 1, turret = "turret_top", building = true,
            footprint = intArrayOf(0, 0, 1, 1), cfoot = intArrayOf(0, 0, 1, 1), ox = 20f, oy = 20f),
        B("antiAirTurret", "turret_base", 35, 44, 1, turret = "anti_air_top", building = true,
            footprint = intArrayOf(0, 0, 1, 1), cfoot = intArrayOf(0, 0, 1, 1), ox = 20f, oy = 20f),
        B("antiAirTurretT2", "turret_base", 35, 44, 1, turret = "anti_air_top_l2", building = true,
            footprint = intArrayOf(0, 0, 1, 1), cfoot = intArrayOf(0, 0, 1, 1), ox = 20f, oy = 20f),
        B("turret_artillery", "turret_base", 35, 44, 1, turret = "turret_top_artillery", building = true,
            footprint = intArrayOf(0, 0, 1, 1), cfoot = intArrayOf(0, 0, 1, 1), ox = 20f, oy = 20f),
        B("turret_flamethrower", "turret_base", 35, 44, 1, turret = "turret_top_flame", building = true,
            footprint = intArrayOf(0, 0, 1, 1), cfoot = intArrayOf(0, 0, 1, 1), ox = 20f, oy = 20f),
        B("turretT2", "turret_base", 35, 44, 1, turret = "turret_top_l2", building = true,
            footprint = intArrayOf(0, 0, 1, 1), cfoot = intArrayOf(0, 0, 1, 1), ox = 20f, oy = 20f),
        B("turretT3", "turret_base", 35, 44, 1, turret = "turret_top_l3", building = true,
            footprint = intArrayOf(0, 0, 1, 1), cfoot = intArrayOf(0, 0, 1, 1), ox = 20f, oy = 20f),
        B("builder", "builder", 20, 20, 1),
        B("tank", "tank2", 16, 30, 3, turret = "tank2_turret"),
        B("hoverTank", "hover_tank"),
        B("artillery", "artillery2", 28, 50, 1),
        B("helicopter", "helicopter", 26, 46, 1, turret = "helicopter_blades"),
        B("airShip", "ship"),
        B("gunShip", "gunship", 25, 35, 1),
        B("missileShip", "scout_ship", 17, 31, 1),
        B("gunBoat", "gun_boat", 15, 27, 1),
        B("megaTank", "mega_tank", 20, 25, 1, turret = "mega_tank_turret"),
        B("laserTank", "laser_tank_base", turret = "laser_tank_turrent"),
        B("hovercraft", "hovercraft", 20, 32, 1),
        B("ladybug", "ladybug", 17, 26, 3),
        B("battleShip", "battle_ship_t2", turret = "battle_ship_t2_turret"),
        B("tankDestroyer", "tank2", 16, 30, 3, turret = "tank2_turret"),
        B("heavyTank", "heavy_tank", 22, 36, 3, turret = "heavy_tank_turret"),
        B("heavyHoverTank", "heavy_hover_tank", 24, 36, 1),
        B("laserDefence", "laser_defence", 36, 57, 2, building = true,
            footprint = intArrayOf(0, 0, 1, 1), cfoot = intArrayOf(0, 0, 1, 1), ox = 20f, oy = 20f),
        B("dropship", "dropship", 45, 47, 1),
        B("repairbay", "repair_bay", building = true,
            footprint = intArrayOf(-1, -1, 1, 1), cfoot = intArrayOf(-1, -1, 1, 1)),
        B("NukeLaucher", "nuke_launcher", building = true,
            footprint = intArrayOf(-2, -1, 2, 1), cfoot = intArrayOf(-2, -1, 2, 2)),
        B("AntiNukeLaucher", "antinuke_launcher", building = true,
            footprint = intArrayOf(-1, -1, 1, 1), cfoot = intArrayOf(-1, -1, 1, 1)),
        B("mammothTank", "mammoth_tank", 30, 41, 2, turret = "mammoth_tank_turret"),
        B("experimentalTank", "experimental_tank", 62, 86, 2, turret = "experimental_tank_turret"),
        B("experimentalLandFactory", "experimental_unit_factory_front", back = "experimental_unit_factory_base",
            building = true, footprint = intArrayOf(-2, -2, 2, 2), cfoot = intArrayOf(-2, -2, 2, 4)),
        B("crystalResource", "crystal", building = true,
            footprint = intArrayOf(0, -1, 0, 0), cfoot = intArrayOf(0, -1, 0, 0)),
        B("wall_v", "wall_v", building = true,
            footprint = intArrayOf(0, 0, 1, 0), cfoot = intArrayOf(0, 0, 1, 0)),
        B("fabricator", "power", 47, 60, 3, building = true,
            footprint = intArrayOf(-1, -1, 1, 1), cfoot = intArrayOf(-1, -1, 1, 1)),
        B("attackSubmarine", "attack_submarine"),
        B("builderShip", "builder_ship", turret = "builder_ship_turret"),
        B("amphibiousJet", "amphibious_jet"),
        B("supplyDepot", "supply_depot", building = true,
            footprint = intArrayOf(-1, -1, 0, 0), cfoot = intArrayOf(-1, -1, 0, 0)),
        B("experimentalHoverTank", "experimental_hovertank", turret = "experimental_hovertank_turret"),
        B("scoutShip", "scout_ship", 17, 31, 1),
    )

    private data class Layer(
        val bmp: Bitmap, val x: Float, val y: Float, val scale: Float,
        val mode: Int = 0, val attachX: Float = 0f, val attachY: Float = 0f,
    )

    private data class TurDef(
        val key: String, val entry: String, val x: Float, val y: Float,
        val tc: Boolean, val attachedTo: String, val size: Float,
    )

    private data class IniRecord(
        val entry: String,
        val sections: Map<String, Map<String, String>>,
    )

    private data class Loaded(
        val apkKey: String,
        val specs: List<RwUnitSpec>,
        val byName: Map<String, RwUnitSpec>,
    )

    private val lock = Any()
    @Volatile
    private var loaded: Loaded? = null
    private val rawCache = LinkedHashMap<String, Bitmap?>()
    private val composedCache = LinkedHashMap<String, Bitmap>()

    fun invalidate() {
        synchronized(lock) {
            loaded = null
            rawCache.clear()
            composedCache.clear()
        }
    }

    private fun apkFor(ctx: Context): File? {
        val f = GameApkCache.latest(ctx) ?: return null
        return if (f.isFile) f else null
    }

    private fun apkKey(f: File): String = "${f.absolutePath}:${f.length()}:${f.lastModified()}"

    /** 加载单位目录(线程安全; 首次读 APK 解 INI/TSX, 之后命中缓存). */
    fun ensureLoaded(ctx: Context): List<RwUnitSpec> {
        val apk = apkFor(ctx) ?: return emptyList()
        val key = apkKey(apk)
        synchronized(lock) { loaded?.let { if (it.apkKey == key) return it.specs } }
        val built = try {
            buildCatalog(apk, key)
        } catch (_: Throwable) {
            null
        } ?: return emptyList()
        synchronized(lock) { loaded = built }
        return built.specs
    }

    fun isLoaded(ctx: Context): Boolean {
        val apk = apkFor(ctx) ?: return false
        val key = apkKey(apk)
        return synchronized(lock) { loaded?.apkKey == key }
    }

    fun find(ctx: Context, name: String): RwUnitSpec? {
        val specs = ensureLoaded(ctx)
        if (specs.isEmpty()) return null
        val k = name.trim().lowercase(Locale.ROOT)
        return synchronized(lock) { loaded?.byName?.get(k) }
    }

    /** 取单位真实实体精灵(本体+背图+炮塔, 首帧, 已按队伍色着色). 线程安全, 结果缓存. */
    fun sprite(ctx: Context, spec: RwUnitSpec, teamId: Int): Bitmap? {
        val apk = apkFor(ctx) ?: return null
        val key = apkKey(apk)
        val cacheKey = "$key|${spec.name}|$teamId"
        synchronized(lock) { composedCache[cacheKey]?.let { return it } }
        val bmp = try {
            composeSprite(apk, spec, teamId)
        } catch (_: Throwable) {
            null
        } ?: return null
        synchronized(lock) {
            if (composedCache.size >= 96) {
                val it = composedCache.keys.iterator()
                while (composedCache.size >= 72 && it.hasNext()) {
                    it.next(); it.remove()
                }
            }
            composedCache[cacheKey] = bmp
        }
        return bmp
    }

    // ------------------------------------------------------------------ catalog build

    private fun buildCatalog(apk: File, key: String): Loaded {
        val iniFiles = LinkedHashMap<String, String>()      // entry -> text
        val zipEntries = HashMap<String, String>()          // lowercase entry -> actual entry
        var unitsTsx = ""
        ZipFile(apk).use { z ->
            val en = z.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (e.isDirectory) continue
                val n = e.name
                zipEntries[n.lowercase(Locale.ROOT)] = n
                if (n.equals("assets/tilesets/units.tsx", ignoreCase = true)) {
                    unitsTsx = try { z.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) } } catch (_: Throwable) { "" }
                } else if (n.startsWith("assets/units/", ignoreCase = true) && n.endsWith(".ini", ignoreCase = true)) {
                    try {
                        iniFiles[n] = z.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) }
                    } catch (_: Throwable) { }
                }
            }
        }
        val tsxOrder = ArrayList<String>()
        val tsxRe = Regex("name=\"unit\"\\s+value=\"([^\"]+)\"")
        for (m in tsxRe.findAll(unitsTsx)) {
            val v = m.groupValues[1].trim()
            if (v.isNotEmpty() && tsxOrder.none { it.equals(v, true) }) tsxOrder.add(v)
        }

        // 解析全部 INI(含 copyFrom 继承)
        val rawDocs = HashMap<String, Map<String, Map<String, String>>>()
        for ((entry, text) in iniFiles) rawDocs[entry] = parseIni(text)
        val resolvedDocs = HashMap<String, Map<String, Map<String, String>>>()
        fun resolveDoc(entry: String, depth: Int, visiting: MutableSet<String>): Map<String, Map<String, String>> {
            resolvedDocs[entry]?.let { return it }
            if (depth > 8 || !visiting.add(entry)) return rawDocs[entry] ?: emptyMap()
            val own = rawDocs[entry] ?: emptyMap()
            val core = own["core"] ?: emptyMap()
            val copyFrom = core["copyfrom"]?.trim().orEmpty()
            val base = HashMap<String, HashMap<String, String>>()
            if (copyFrom.isNotEmpty()) {
                val names = copyFrom.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                for (cf in names) {
                    val target = resolveIniPath(entry, cf, zipEntries)
                    if (target != null && rawDocs.containsKey(target)) {
                        val bd = resolveDoc(target, depth + 1, visiting)
                        for ((sec, kv) in bd) base.getOrPut(sec) { HashMap() }.putAll(kv)
                    }
                }
            }
            for ((sec, kv) in own) base.getOrPut(sec) { HashMap() }.putAll(kv)
            visiting.remove(entry)
            val out: Map<String, Map<String, String>> = base
            resolvedDocs[entry] = out
            return out
        }

        val iniRecords = LinkedHashMap<String, IniRecord>()     // lowercase name -> record
        val overrideRecords = LinkedHashMap<String, IniRecord>() // lowercase target -> record
        val overrideCanon = LinkedHashMap<String, String>()     // lowercase target -> display target spelling
        for (entry in iniFiles.keys) {
            val doc = resolveDoc(entry, 0, HashSet())
            val core = doc["core"] ?: continue
            if (boolOf(core["dont_load"], false)) continue
            val nm = core["name"]?.trim().orEmpty()
            if (nm.isEmpty() || nm.equals("NULL", true)) continue
            val rec = IniRecord(entry, doc)
            iniRecords.putIfAbsent(nm.lowercase(Locale.ROOT), rec)
            val ov = core["overrideandreplace"]?.trim().orEmpty()
            if (ov.isNotEmpty() && !ov.equals("NONE", true)) {
                for (t in ov.split(',')) {
                    val tt = t.trim()
                    if (tt.isEmpty()) continue
                    overrideRecords.putIfAbsent(tt.lowercase(Locale.ROOT), rec)
                    overrideCanon.putIfAbsent(tt.lowercase(Locale.ROOT), tt)
                }
            }
        }

        // 合并名称列表: units.tsx → INI 名 → dex 内置
        val order = ArrayList<String>()
        val seen = HashSet<String>()
        fun addName(nm: String) {
            val k = nm.trim().lowercase(Locale.ROOT)
            if (k.isEmpty() || !seen.add(k)) return
            order.add(nm.trim())
        }
        for (n in tsxOrder) addName(n)
        for (entry in iniFiles.keys) {
            val doc = resolveDoc(entry, 0, HashSet())
            val core = doc["core"] ?: continue
            if (boolOf(core["dont_load"], false)) continue
            val nm = core["name"]?.trim().orEmpty()
            if (nm.isNotEmpty() && !nm.equals("NULL", true)) addName(nm)
        }
        // 内置名: 用表内规范拼写
        for (def in BUILTINS.values) addName(def.name)

        val specs = ArrayList<RwUnitSpec>(order.size)
        val byName = HashMap<String, RwUnitSpec>()
        for (reqName in order) {
            val k = reqName.lowercase(Locale.ROOT)
            val spec: RwUnitSpec? = when {
                overrideRecords.containsKey(k) -> fromIni(reqName, overrideRecords[k]!!, zipEntries)
                iniRecords.containsKey(k) -> fromIni(reqName, iniRecords[k]!!, zipEntries)
                BUILTINS.containsKey(k) -> fromBuiltin(reqName, BUILTINS[k]!!)
                else -> null
            }
            if (spec != null) {
                specs.add(spec)
                byName.putIfAbsent(k, spec)
            }
        }
        return Loaded(key, specs, byName)
    }

    private fun resolveIniPath(fromEntry: String, rel: String, zipEntries: Map<String, String>): String? {
        val r = rel.trim().replace('\\', '/')
        if (r.isEmpty()) return null
        val dir = fromEntry.substringBeforeLast('/', "")
        val cands = ArrayList<String>()
        cands.add(normPath("$dir/$r"))
        cands.add(normPath("assets/units/$r"))
        cands.add(normPath(r))
        cands.add("assets/units/$r")
        for (c in cands) zipEntries[c.lowercase(Locale.ROOT)]?.let { return it }
        val base = r.substringAfterLast('/').lowercase(Locale.ROOT)
        return zipEntries.entries.firstOrNull { it.key.substringAfterLast('/') == base }?.value
    }

    private fun normPath(p: String): String {
        val parts = ArrayList<String>()
        for (seg in p.replace('\\', '/').split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(seg)
            }
        }
        return parts.joinToString("/")
    }

    private fun parseIni(text: String): Map<String, Map<String, String>> {
        val out = LinkedHashMap<String, LinkedHashMap<String, String>>()
        var sec = ""
        for (raw in text.split('\n')) {
            val line = raw.substringBefore('#').trimEnd('\r').trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.contains("]")) {
                sec = line.substringAfter('[').substringBefore(']').trim().lowercase(Locale.ROOT)
                out.getOrPut(sec) { LinkedHashMap() }
                continue
            }
            val ci = line.indexOf(':')
            val ei = line.indexOf('=')
            val idx = when {
                ci < 0 -> ei
                ei < 0 -> ci
                else -> minOf(ci, ei)
            }
            if (idx <= 0 || sec.isEmpty()) continue
            val key = line.substring(0, idx).trim().lowercase(Locale.ROOT)
            val v = line.substring(idx + 1).trim()
            if (key.isEmpty()) continue
            out.getOrPut(sec) { LinkedHashMap() }[key] = v
        }
        return out
    }

    private fun fromIni(
        propName: String, rec: IniRecord,
        zipEntries: Map<String, String>,
    ): RwUnitSpec? {
        val doc = rec.sections
        val core = doc["core"].orEmpty()
        val g = doc["graphics"].orEmpty()
        val iniName = core["name"]?.trim().orEmpty().ifEmpty { propName }
        val frames = intOf(g["total_frames"], 1).coerceIn(1, 64)
        val fw = intOf(g["frame_width"] ?: g["framewidth"], 0)
        val fh = intOf(g["frame_height"] ?: g["frameheight"], 0)
        val imageScale = floatOf(g["imagescale"], 1f).coerceIn(0.05f, 8f)
        val turretScale = floatOf(g["turretimagescale"], 1f).coerceIn(0.05f, 8f)
        val useHue = boolOf(g["teamcolorsusehue"], false)
        val modeRaw = g["teamcoloringmode"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val teamMode = when (modeRaw) {
            "puregreen" -> "pureGreen"
            "hueadd" -> "hueAdd"
            "hueshift", "huenew" -> "hueShift"
            "disabled" -> "disabled"
            else -> if (useHue) "hueAdd" else "pureGreen"
        }
        val teamOnTurret = boolOf(g["teamcolorsonturret"], false) || boolOf(g["image_applyteamcolors"], false)

        // 完整图层读取: 背图 → 腿/手臂 → 本体 → 全部炮塔(读取 INI [graphics]+[turret_*]/[leg_*]/[arm_*])
        val parts = ArrayList<RwUnitPart>()
        val rawBack = cleanRaw(g["image_back"])
        val backEntry = rawBack.takeIf { it.isNotEmpty() }?.let { resolveAsset(zipEntries, rec.entry, it) }.orEmpty()
        if (backEntry.isNotEmpty()) {
            parts.add(RwUnitPart(backEntry, 0f, 0f, imageScale, false, frames, fw, fh))
        }
        for (secKey in doc.keys.filter { it.startsWith("leg_") }.sorted()) {
            val sec = sectionMerged(doc, secKey, "leg_")
            if (sec.isEmpty() || boolOf(sec["hidden"], false)) continue
            val x = floatOf(sec["x"], 0f)
            val y = floatOf(sec["y"], 0f)
            val attachX = floatOf(sec["attach_x"], 0f)
            val attachY = floatOf(sec["attach_y"], 0f)
            var legRaw = cleanRaw(sec["image_leg"])
            if (legRaw.isEmpty()) legRaw = cleanRaw(sec["image_middle"])
            val leg = legRaw.takeIf { it.isNotEmpty() }?.let { resolveAsset(zipEntries, rec.entry, it) }.orEmpty()
            if (leg.isNotEmpty()) {
                val tc = boolOf(sec["image_leg_teamcolors"] ?: sec["image_middle_teamcolors"], false)
                parts.add(RwUnitPart(leg, x, y, imageScale, tc, 1, 0, 0, 1, attachX, attachY))
            }
            val footRaw = cleanRaw(sec["image_foot"])
            val foot = footRaw.takeIf { it.isNotEmpty() }?.let { resolveAsset(zipEntries, rec.entry, it) }.orEmpty()
            if (foot.isNotEmpty()) {
                val tc = boolOf(sec["image_foot_teamcolors"] ?: sec["image_middle_teamcolors"], false)
                parts.add(RwUnitPart(foot, x, y, imageScale, tc, 1, 0, 0))
            }
        }
        for (secKey in doc.keys.filter { it.startsWith("arm_") }.sorted()) {
            val sec = sectionMerged(doc, secKey, "arm_")
            if (sec.isEmpty() || boolOf(sec["hidden"], false)) continue
            val endRaw = cleanRaw(sec["image_end"])
            val end = endRaw.takeIf { it.isNotEmpty() }?.let { resolveAsset(zipEntries, rec.entry, it) }.orEmpty()
            if (end.isNotEmpty()) {
                val x = floatOf(sec["x"], 0f)
                val y = floatOf(sec["y"], 0f)
                val tc = boolOf(sec["image_end_teamcolors"] ?: sec["image_applyteamcolors"], false)
                parts.add(RwUnitPart(end, x, y, imageScale, tc, 1, 0, 0))
            }
        }
        val rawImg = cleanRaw(g["image"])
        val bodyEntry = rawImg.takeIf { it.isNotEmpty() }?.let { resolveAsset(zipEntries, rec.entry, it) }.orEmpty()
        if (bodyEntry.isNotEmpty()) {
            parts.add(RwUnitPart(bodyEntry, 0f, 0f, imageScale, true, frames, fw, fh))
        }
        val rawGlobalTurret = cleanRaw(g["image_turret"])
        val globalTurretEntry = rawGlobalTurret.takeIf { it.isNotEmpty() }?.let { resolveAsset(zipEntries, rec.entry, it) }.orEmpty()
        // 收集全部可见炮塔; attachedTo 的炮塔相对父炮塔叠加位置, 并按父→子顺序绘制
        val turs = ArrayList<TurDef>()
        for (secKey in doc.keys.filter { it.startsWith("turret_") }.sorted()) {
            val sec = sectionMerged(doc, secKey, "turret_")
            if (sec.isEmpty() || boolOf(sec["invisible"], false) || boolOf(sec["hidden"], false)) continue
            val secImgRaw = cleanRaw(sec["image"])
            val entry = if (secImgRaw.isNotEmpty()) {
                resolveAsset(zipEntries, rec.entry, secImgRaw)
            } else globalTurretEntry
            if (entry.isEmpty()) continue
            val x = floatOf(sec["x"], 0f)
            val y = floatOf(sec["y"], 0f) + floatOf(sec["image_drawoffsety"], 0f)
            val tc = boolOf(sec["image_applyteamcolors"], teamOnTurret)
            val att = cleanRaw(sec["attachedto"]).removePrefix("turret_")
            turs.add(TurDef(secKey, entry, x, y, tc, att, floatOf(sec["size"], 0f)))
        }
        if (turs.isEmpty() && globalTurretEntry.isNotEmpty()) {
            parts.add(RwUnitPart(globalTurretEntry, 0f, 0f, turretScale, teamOnTurret, 1, 0, 0))
        } else if (turs.isNotEmpty()) {
            val byName = HashMap<String, TurDef>()
            for (t in turs) {
                byName[t.key] = t
                byName[t.key.removePrefix("turret_")] = t
            }
            val depthMemo = HashMap<String, Int>()
            fun depthOf(t: TurDef, seen: MutableSet<String> = HashSet()): Int {
                depthMemo[t.key]?.let { return it }
                if (t.attachedTo.isEmpty() || !seen.add(t.key)) return 0
                val p = byName[t.attachedTo]
                val d = if (p != null && p !== t) depthOf(p, seen) + 1 else 0
                depthMemo[t.key] = d
                return d
            }
            fun posOf(t: TurDef, seen: MutableSet<String> = HashSet()): Pair<Float, Float> {
                if (t.attachedTo.isEmpty() || !seen.add(t.key)) return t.x to t.y
                val p = byName[t.attachedTo]
                if (p == null || p === t) return t.x to t.y
                val pp = posOf(p, seen)
                return (pp.first + t.x) to (pp.second + t.y)
            }
            val ordered = turs.sortedWith(compareBy<TurDef> { depthOf(it) }.thenByDescending { it.size }.thenBy { it.key })
            for (t in ordered) {
                val p = posOf(t)
                parts.add(RwUnitPart(t.entry, p.first, p.second, turretScale, t.tc, 1, 0, 0))
            }
        }
        if (parts.none { it.entry.isNotEmpty() }) return null

        val isBuilding = boolOf(core["isbuilding"], false)
        val ox = floatOf(core["buildingtofootprintoffsetx"], 10f)
        val oy = floatOf(core["buildingtofootprintoffsety"], 10f)
        val display = unitDisplayName(propName, core, iniName)
        val firstTurret = parts.lastOrNull { it.entry != bodyEntry && it.entry != backEntry }?.entry.orEmpty()
        return RwUnitSpec(
            name = propName,
            displayName = display,
            isBuilding = isBuilding,
            source = "ini",
            iniEntry = rec.entry,
            bodyEntry = bodyEntry.ifEmpty { firstTurret },
            backEntry = backEntry,
            turretEntry = if (bodyEntry.isNotEmpty()) firstTurret else "",
            frameCount = frames,
            frameW = fw,
            frameH = fh,
            imageScale = imageScale,
            turretScale = turretScale,
            teamMode = teamMode,
            teamOnTurret = teamOnTurret,
            mapOffsetX = ox,
            mapOffsetY = oy,
            footprint = parseRect(core["footprint"]),
            constructionFootprint = parseRect(core["constructionfootprint"]),
            radius = intOf(core["radius"], 0),
            displayRadius = intOf(core["displayradius"], 0),
            parts = parts,
        )
    }

    private fun fromBuiltin(propName: String, def: BDef): RwUnitSpec {
        val display = TilePropCatalog.unitNameCI(propName) ?: propName
        return RwUnitSpec(
            name = propName,
            displayName = display,
            isBuilding = def.building,
            source = "dex",
            iniEntry = "BuiltinUnitType.$propName",
            bodyEntry = "res/drawable/${def.body}.png",
            backEntry = if (def.back.isNotEmpty()) "res/drawable/${def.back}.png" else "",
            turretEntry = if (def.turret.isNotEmpty()) "res/drawable/${def.turret}.png" else "",
            frameCount = def.frames,
            frameW = def.fw,
            frameH = def.fh,
            imageScale = 1f,
            turretScale = 1f,
            teamMode = "pureGreen",
            teamOnTurret = false,
            mapOffsetX = def.ox,
            mapOffsetY = def.oy,
            footprint = def.footprint,
            constructionFootprint = def.cfoot,
        )
    }

    private fun unitDisplayName(propName: String, core: Map<String, String>, iniName: String): String {
        val locKey = core["displaylocalekey"]?.trim().orEmpty()
        val disp = core["displaytext"]?.trim()?.replace("\\n", " ").orEmpty()
        val zh = TilePropCatalog.unitNameCI(propName)
            ?: locKey.takeIf { it.isNotEmpty() }?.let { TilePropCatalog.unitNameCI(it) }
            ?: TilePropCatalog.unitNameCI(iniName)
        return zh ?: if (disp.isNotEmpty()) disp else propName
    }

    private fun resolveAsset(zipEntries: Map<String, String>, fromEntry: String, relRaw: String): String {
        val raw = relRaw.trim().trim('"').trim('\'')
        if (raw.isEmpty()) return ""
        val up = raw.uppercase(Locale.ROOT)
        if (up == "NONE" || up == "IGNORE") return ""
        val dir = fromEntry.substringBeforeLast('/', "")
        val cands = ArrayList<String>()
        when {
            up.startsWith("SHARED:") -> {
                val rel = raw.substring(7).trim().trim('/').replace('\\', '/')
                cands.add(normPath("assets/units/shared/$rel"))
                cands.add(normPath("units/shared/$rel"))
                cands.add(normPath(rel))
            }
            up.startsWith("CORE:") -> {
                val rel = raw.substring(5).trim().trim('/').replace('\\', '/')
                cands.add(normPath("assets/units/$rel"))
                cands.add(normPath("$dir/$rel"))
                cands.add(normPath(rel))
            }
            up.startsWith("ROOT:") -> {
                val rel = raw.substring(5).trim().trim('/').replace('\\', '/')
                cands.add(normPath("assets/units/$rel"))
                cands.add(normPath("$dir/$rel"))
                cands.add(normPath(rel))
            }
            else -> {
                val rel = raw.replace('\\', '/')
                cands.add(normPath("$dir/$rel"))
                cands.add(normPath("assets/units/$rel"))
                cands.add(normPath(rel))
            }
        }
        for (c in cands) zipEntries[c.lowercase(Locale.ROOT)]?.let { return it }
        val base = cands.lastOrNull()?.substringAfterLast('/')?.lowercase(Locale.ROOT).orEmpty()
        if (base.isEmpty()) return ""
        return zipEntries.entries.firstOrNull { it.key.substringAfterLast('/') == base }?.value ?: ""
    }

    /** 解析 turret_ / leg_ / arm_ 分节内的 copyFrom(目标为同前缀分节号或完整分节名). */
    private fun sectionMerged(
        doc: Map<String, Map<String, String>>, secName: String, prefix: String,
        depth: Int = 0, visiting: MutableSet<String> = HashSet(),
    ): Map<String, String> {
        val own = doc[secName] ?: return emptyMap()
        val cf = own["copyfrom"]?.trim().orEmpty()
        if (cf.isEmpty() || depth > 6 || !visiting.add(secName)) return own
        val cands = listOf(prefix + cf, cf, prefix + cf.trimStart('0'))
        var base: Map<String, String> = emptyMap()
        for (c in cands) {
            val hitKey = doc.keys.firstOrNull { it.equals(c, true) } ?: continue
            base = sectionMerged(doc, hitKey, prefix, depth + 1, visiting)
            break
        }
        visiting.remove(secName)
        if (base.isEmpty()) return own
        val out = LinkedHashMap<String, String>(base)
        out.putAll(own)
        return out
    }

    // ------------------------------------------------------------------ sprite compose / recolor

    private fun decodeEntry(apk: File, entry: String, frames: Int, fwCfg: Int, fhCfg: Int): Bitmap? {
        if (entry.isEmpty()) return null
        val key = "${apk.absolutePath}:${apk.lastModified()}:$entry:$frames:$fwCfg:$fhCfg"
        synchronized(lock) {
            if (rawCache.containsKey(key)) return rawCache[key]
        }
        val bmp = try {
            ZipFile(apk).use { z ->
                val e = z.getEntry(entry) ?: return@use null
                val bytes = z.getInputStream(e).use { it.readBytes() }
                val opts = BitmapFactory.Options().apply {
                    inScaled = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inDither = false
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }
        } catch (_: Throwable) { null }
        val cropped = bmp?.let { img ->
            val fw = when {
                fwCfg > 0 -> fwCfg
                frames > 1 -> max(1, img.width / frames)
                else -> img.width
            }.coerceAtMost(max(1, img.width))
            val fh = when {
                fhCfg > 0 -> fhCfg
                else -> img.height
            }.coerceAtMost(max(1, img.height))
            if (fw == img.width && fh == img.height) img
            else try { Bitmap.createBitmap(img, 0, 0, fw, fh) } catch (_: Throwable) { img }
        } ?: return null
        synchronized(lock) {
            if (rawCache.size >= 96) {
                val it = rawCache.keys.iterator()
                while (rawCache.size >= 72 && it.hasNext()) { it.next(); it.remove() }
            }
            rawCache[key] = cropped
        }
        return cropped
    }

    private fun composeSprite(apk: File, spec: RwUnitSpec, teamId: Int): Bitmap? {
        val layers = ArrayList<Layer>()
        if (spec.parts.isNotEmpty()) {
            for (pt in spec.parts) {
                val bmp = decodeEntry(apk, pt.entry, pt.frames, pt.frameW, pt.frameH) ?: continue
                val colored = if (pt.teamColored) recolor(bmp, spec.teamMode, teamId) else bmp
                layers.add(Layer(colored, pt.x, pt.y, pt.scale, pt.mode, pt.attachX, pt.attachY))
            }
        } else {
            // 兼容 DEX 内置/旧字段: 背图 → 本体 → 炮塔
            decodeEntry(apk, spec.backEntry, spec.frameCount, spec.frameW, spec.frameH)?.let {
                layers.add(Layer(it, 0f, 0f, spec.imageScale))
            }
            decodeEntry(apk, spec.bodyEntry, spec.frameCount, spec.frameW, spec.frameH)?.let {
                layers.add(Layer(recolor(it, spec.teamMode, teamId), 0f, 0f, spec.imageScale))
            }
            decodeEntry(apk, spec.turretEntry, 1, 0, 0)?.let {
                val c = if (spec.teamOnTurret) recolor(it, spec.teamMode, teamId) else it
                layers.add(Layer(c, 0f, 0f, spec.turretScale))
            }
        }
        if (layers.isEmpty()) return null
        // 统一围绕单位中心(0,0)合成: 以最大半边范围定画布, 避免部件偏移/腿部被裁剪
        var half = 1
        for (l in layers) {
            val w = max(1, (l.bmp.width * l.scale + 0.5f).toInt())
            val h = max(1, (l.bmp.height * l.scale + 0.5f).toInt())
            half = max(half, max((abs(l.x) + w * 0.5f + 1f).toInt(), (abs(l.y) + h * 0.5f + 1f).toInt()))
            if (l.mode == 1) {
                half = max(half, max((abs(l.attachX) + 1f).toInt(), (abs(l.attachY) + 1f).toInt()))
            }
        }
        val size = half * 2
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val paint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
        for (l in layers) {
            val sc = l.scale
            if (l.mode == 1) {
                // 腿部连接段: 对齐 RW LegModule: 从脚(x,y)朝附着点(attachX/Y)方向绘制, 长度 = min(距离, 图半高)
                val dx = l.attachX - l.x
                val dy = l.attachY - l.y
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                val halfH = l.bmp.height * 0.5f
                val len = min(dist, halfH)
                if (len > 0.5f && dist > 0.001f) {
                    val deg = Math.toDegrees(kotlin.math.atan2((-dx).toDouble(), dy.toDouble())).toFloat()
                    cv.save()
                    cv.translate(half + l.x, half + l.y)
                    cv.rotate(deg)
                    val topY = (halfH - len).coerceIn(0f, l.bmp.height.toFloat())
                    val botY = (halfH + len).coerceIn(0f, l.bmp.height.toFloat())
                    if (botY - topY > 0.5f) {
                        val dstHalfW = l.bmp.width * 0.5f * sc
                        val dstHalfLen = len * sc
                        cv.drawBitmap(l.bmp, Rect(0, topY.toInt(), l.bmp.width, botY.toInt()),
                            android.graphics.RectF(-dstHalfW, -dstHalfLen, dstHalfW, dstHalfLen), paint)
                    }
                    cv.restore()
                }
                continue
            }
            val rw = max(1, (l.bmp.width * sc + 0.5f).toInt())
            val rh = max(1, (l.bmp.height * sc + 0.5f).toInt())
            val left = half + l.x - rw * 0.5f
            val top = half + l.y - rh * 0.5f
            if (sc == 1f && left == left.toInt().toFloat() && top == top.toInt().toFloat()) {
                cv.drawBitmap(l.bmp, left, top, paint)
            } else {
                cv.drawBitmap(l.bmp, Rect(0, 0, l.bmp.width, l.bmp.height),
                    android.graphics.RectF(left, top, left + rw, top + rh), paint)
            }
        }
        // 按实际非透明像素范围做以单位中心为中心的对称裁剪, 去掉透明边距(位置中心不变)
        var minX = size
        var maxX = -1
        var minY = size
        var maxY = -1
        val row = IntArray(size)
        for (y in 0 until size) {
            out.getPixels(row, 0, size, 0, y, size, 1)
            for (x in 0 until size) {
                if ((row[x] ushr 24) != 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX >= minX && maxY >= minY) {
            val ext = maxOf(half - minX, maxX - half + 1, half - minY, maxY - half + 1, 1)
            val l = (half - ext).coerceAtLeast(0)
            val t = (half - ext).coerceAtLeast(0)
            val r = (half + ext).coerceAtMost(size)
            val b = (half + ext).coerceAtMost(size)
            if (r > l && b > t && (r - l < size || b - t < size)) {
                try {
                    val crop = Bitmap.createBitmap(out, l, t, r - l, b - t)
                    if (crop !== out) {
                        out.recycle()
                        return crop
                    }
                } catch (_: Throwable) { }
            }
        }
        return out
    }

    /** 按 RW 渲染器队伍色公式着色(与 APK assets/shaders 下 TeamColor.frag 一致). */
    fun recolor(src: Bitmap, mode: String, teamId: Int): Bitmap {
        if (mode == "disabled") return src
        val idx = if (teamId in 0..9) teamId else 5
        val rgb = TEAM_COLORS[idx]
        val w = src.width; val h = src.height
        if (w <= 0 || h <= 0) return src
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val tr = ((rgb shr 16) and 0xFF) / 255f
        val tg = ((rgb shr 8) and 0xFF) / 255f
        val tb = (rgb and 0xFF) / 255f
        fun byteOf(v: Float): Int = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
        when (mode) {
            "hueAdd" -> for (i in px.indices) {
                val p = px[i]; val a = (p ushr 24) and 0xFF
                if (a == 0) continue
                val r = ((p shr 16) and 0xFF) / 255f
                val g = ((p shr 8) and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                px[i] = (a shl 24) or (byteOf(r + tr * 0.15f) shl 16) or
                        (byteOf(g + tg * 0.15f) shl 8) or byteOf(b + tb * 0.15f)
            }
            "hueShift" -> {
                val thr = 15f / 256f
                for (i in px.indices) {
                    val p = px[i]; val a = (p ushr 24) and 0xFF
                    if (a == 0) { if (p != 0) px[i] = 0; continue }
                    val r = ((p shr 16) and 0xFF) / 255f
                    val g = ((p shr 8) and 0xFF) / 255f
                    val b = (p and 0xFF) / 255f
                    var hn = abs(r - g); hn = max(hn, abs(g - b)); hn = max(hn, abs(b - r))
                    if (hn > thr) {
                        val l = min(r, min(g, b))
                        px[i] = (a shl 24) or (byteOf(l + tr * hn) shl 16) or
                                (byteOf(l + tg * hn) shl 8) or byteOf(l + tb * hn)
                    }
                }
            }
            else -> {
                val thr = 0.04f
                for (i in px.indices) {
                    val p = px[i]; val a = (p ushr 24) and 0xFF
                    if (a == 0) { if (p != 0) px[i] = 0; continue }
                    val r = ((p shr 16) and 0xFF) / 255f
                    val g = ((p shr 8) and 0xFF) / 255f
                    val b = (p and 0xFF) / 255f
                    if (g > 0f && abs(r - b) <= thr) {
                        val gn = g - r
                        px[i] = (a shl 24) or (byteOf(r + tr * gn) shl 16) or
                                (byteOf(r + tg * gn) shl 8) or byteOf(r + tb * gn)
                    }
                }
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    // ------------------------------------------------------------------ helpers

    private fun cleanRaw(raw: String?): String =
        raw?.trim()?.trim('"')?.trim().orEmpty()

    private fun boolOf(raw: String?, def: Boolean): Boolean {
        val s = raw?.trim()?.lowercase(Locale.ROOT) ?: return def
        return when (s) {
            "", "none", "false", "0", "no" -> false
            else -> true
        }
    }

    private fun intOf(raw: String?, def: Int): Int =
        raw?.trim()?.toIntOrNull() ?: def

    private fun floatOf(raw: String?, def: Float): Float =
        raw?.trim()?.toFloatOrNull() ?: def

    private fun parseRect(raw: String?): IntArray? {
        val s = raw?.trim() ?: return null
        if (s.isEmpty()) return null
        val parts = s.split(',').mapNotNull { it.trim().toIntOrNull() }
        if (parts.size != 4) return null
        return intArrayOf(parts[0], parts[1], parts[2], parts[3])
    }
}
