package com.endpix.nativeapp.ui

import java.util.Random
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * RTS 2D 地形生成器 (当前双地块版本; 后续升级多地块混合).
 *
 * 算法管线:
 *  1. 域扭曲 (domain warp): 用两层噪声扰动采样坐标, 打散规则噪声的网格感;
 *  2. 分形梯度噪声 fBm (5 octaves, lacunarity=2, gain=0.5) 形成大陆/湖泊基础高程;
 *  3. 山脊噪声 (ridged multifractal) 叠加山脊与河谷走向, 让地形有自然起伏和水系骨架;
 *  4. 边缘衰减: 地图四周略微降低, 形成自然海岸/边界;
 *  5. 分位阈值: 按目标次地块比例自适应取阈值, 精确控制两种地块占比;
 *  6. 形态学与连通性清理: 去孤立噪点、移除过小连通块, 保证 RTS 可玩地形干净连贯.
 *
 * 结果确定性: 同 seed + 参数 -> 同结果. 输出为 width*height 的 tileId 数组(仅 tileA/tileB).
 */
object MapTerrainGen {

    fun generate(
        width: Int,
        height: Int,
        tileA: Int,
        tileB: Int,
        secondaryRatio: Float,
        seed: Long,
    ): IntArray {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val n = w * h
        if (tileA <= 0 || tileB <= 0 || tileA == tileB) return IntArray(0)
        val ratio = secondaryRatio.coerceIn(0.03f, 0.85f)
        val rnd = Random(seed)
        val noise = Perlin(seed)
        val ox = (rnd.nextFloat() - 0.5f) * 40f
        val oy = (rnd.nextFloat() - 0.5f) * 40f
        val baseScale = 2.35f / max(w, h).coerceAtLeast(1)
        val heights = FloatArray(n)
        val invW = if (w > 1) 1f / (w - 1) else 1f
        val invH = if (h > 1) 1f / (h - 1) else 1f

        for (y in 0 until h) {
            val v = y * baseScale + oy
            val yn = y * invH * 2f - 1f
            for (x in 0 until w) {
                val u = x * baseScale + ox
                // 1) 两层域扭曲: q 再扭曲采样坐标
                val qx = noise.fbm(u + 3.1f, v + 7.7f, 3, 2.0f, 0.5f)
                val qy = noise.fbm(u - 5.4f, v + 11.3f, 3, 2.0f, 0.5f)
                val rx = noise.fbm(u + 1.9f * qx + 17.2f, v + 1.9f * qy + 2.8f, 3, 2.0f, 0.5f)
                val ry = noise.fbm(u + 1.9f * qx - 9.6f, v + 1.9f * qy + 23.4f, 3, 2.0f, 0.5f)
                val wu = u + 1.15f * rx
                val wv = v + 1.15f * ry
                // 2) 大陆高程 fBm
                var hh = noise.fbm(wu, wv, 5, 2.0f, 0.5f)
                // 3) 山脊/谷地细节
                val ridge = noise.ridged(wu * 1.8f + 4.3f, wv * 1.8f - 2.1f, 3)
                hh = hh * 0.84f + (ridge - 0.48f) * 0.20f
                // 4) 地图边缘轻微衰减(自然水岸/边界)
                val xn = x * invW * 2f - 1f
                val edge = smoothstep(0.70f, 1.05f, max(abs(xn), abs(yn)))
                hh -= edge * 0.30f
                heights[y * w + x] = hh
            }
        }

        // 5) 按目标比例取分位阈值: 低洼部分为次地块(B)
        val sorted = heights.copyOf()
        sorted.sort()
        val k = ((ratio * n).toInt()).coerceIn(0, n - 1)
        val threshold = sorted[k]
        val mask = BooleanArray(n)
        for (i in 0 until n) mask[i] = heights[i] <= threshold

        // 6) 清理: 去单点噪点 -> 去小连通块 -> 保持地形连贯
        despeckle(mask, w, h)
        val minB = max(6, n / 1100)
        val minA = max(8, n / 700)
        removeSmallComponents(mask, w, h, target = true, minSize = minB, fill = false)
        removeSmallComponents(mask, w, h, target = false, minSize = minA, fill = true)

        // 成功保留次地块; 输出两种地块
        val out = IntArray(n)
        for (i in 0 until n) out[i] = if (mask[i]) tileB else tileA
        return out
    }

    /** 去掉 1 格宽孤立噪点并填补孤立单格空洞. */
    private fun despeckle(mask: BooleanArray, w: Int, h: Int) {
        val src = mask.copyOf()
        for (y in 0 until h) {
            for (x in 0 until w) {
                var cnt = 0
                var total = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        val ny = y + dy
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                        total++
                        if (src[ny * w + nx]) cnt++
                    }
                }
                val i = y * w + x
                if (src[i]) {
                    if (cnt <= 1) mask[i] = false
                } else {
                    if (total >= 4 && cnt >= total - 1 && cnt >= 3) mask[i] = true
                }
            }
        }
    }

    /** 标记 target 值的连通块, 小于 minSize 的块改为 fill 值. 4 邻域洪水填充. */
    private fun removeSmallComponents(
        mask: BooleanArray,
        w: Int,
        h: Int,
        target: Boolean,
        minSize: Int,
        fill: Boolean,
    ) {
        val n = w * h
        if (minSize <= 1) return
        val seen = BooleanArray(n)
        val queue = IntArray(n)
        val comp = IntArray(n)
        for (start in 0 until n) {
            if (seen[start] || mask[start] != target) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var compSize = 0
            while (head < tail) {
                val p = queue[head++]
                comp[compSize++] = p
                val px = p % w
                val py = p / w
                fun visit(q: Int) {
                    if (q < 0 || q >= n || seen[q] || mask[q] != target) return
                    seen[q] = true
                    queue[tail++] = q
                }
                if (px > 0) visit(p - 1)
                if (px + 1 < w) visit(p + 1)
                if (py > 0) visit(p - w)
                if (py + 1 < h) visit(p + w)
            }
            if (compSize < minSize) {
                for (i in 0 until compSize) mask[comp[i]] = fill
            }
        }
    }

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 经典 Perlin 2D 梯度噪声 (permutation 洗牌确定性, quintic 插值). */
    private class Perlin(seed: Long) {
        private val perm = IntArray(512)
        private val grads = Array(16) { i ->
            val a = i * Math.PI / 8.0
            floatArrayOf(cosFloat(a), sinFloat(a))
        }

        private fun cosFloat(a: Double) = Math.cos(a).toFloat()
        private fun sinFloat(a: Double) = Math.sin(a).toFloat()

        init {
            val p = IntArray(256) { it }
            val rnd = Random(seed)
            for (i in 255 downTo 1) {
                val j = rnd.nextInt(i + 1)
                val t = p[i]; p[i] = p[j]; p[j] = t
            }
            for (i in 0 until 512) perm[i] = p[i and 255]
        }

        private fun hash(ix: Int, iy: Int): Int {
            return perm[(perm[ix and 255] + iy) and 255] and 15
        }

        private fun dot(hash: Int, dx: Float, dy: Float): Float {
            val g = grads[hash]
            return g[0] * dx + g[1] * dy
        }

        fun noise(x: Float, y: Float): Float {
            val fx = floor(x)
            val fy = floor(y)
            val ix = fx.toInt()
            val iy = fy.toInt()
            val dx = x - fx
            val dy = y - fy
            val u = fade(dx)
            val v = fade(dy)
            val n00 = dot(hash(ix, iy), dx, dy)
            val n10 = dot(hash(ix + 1, iy), dx - 1f, dy)
            val n01 = dot(hash(ix, iy + 1), dx, dy - 1f)
            val n11 = dot(hash(ix + 1, iy + 1), dx - 1f, dy - 1f)
            val nx0 = lerp(n00, n10, u)
            val nx1 = lerp(n01, n11, u)
            return lerp(nx0, nx1, v) * 1.4142f
        }

        /** 归一化多Octave fBm, 返回约 [-1,1]. */
        fun fbm(x: Float, y: Float, octaves: Int, lacunarity: Float, gain: Float): Float {
            var amp = 1f
            var freq = 1f
            var sum = 0f
            var norm = 0f
            for (o in 0 until octaves) {
                sum += noise(x * freq, y * freq) * amp
                norm += amp
                amp *= gain
                freq *= lacunarity
            }
            return if (norm > 0f) (sum / norm).coerceIn(-1f, 1f) else 0f
        }

        /** 山脊噪声: (1-|n|)^2, 返回约 [0,1]. */
        fun ridged(x: Float, y: Float, octaves: Int): Float {
            var amp = 1f
            var freq = 1f
            var sum = 0f
            var norm = 0f
            for (o in 0 until octaves) {
                val n = noise(x * freq, y * freq)
                val r = 1f - abs(n).coerceIn(0f, 1f)
                sum += (r * r) * amp
                norm += amp
                amp *= 0.5f
                freq *= 2.0f
            }
            return if (norm > 0f) (sum / norm).coerceIn(0f, 1f) else 0f
        }

        private fun fade(t: Float): Float = t * t * t * (t * (t * 6f - 15f) + 10f)
        private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    }

    // ================= RTS 专用多地形生成 (读取 RW 原版地图特征后的版本) =================

    /** UI 展示用的一种待生成地形: 角色标签 + 地形名 + 中心瓦片预览. */
    data class TerrainGenSlot(
        val roleLabel: String,
        val name: String,
        val typeId: Int,
        val tileId: Int,
    )

    /** RTS 地形生成方案: 由地图尺寸决定地形数量/组合, 从当前图集已建立的中心地块类型自动挑选. */
    data class RtsTerrainPlan(
        val slots: List<TerrainGenSlot>,
        val ground: TerrainGenSlot,
        val water: TerrainGenSlot?,
        val mountain: TerrainGenSlot?,
        val secondary: TerrainGenSlot?,
        val hazard: TerrainGenSlot?,
        val tier: Int,
        val tierName: String,
    )

    private fun normName(s: String): String = s.trim().replace(" ", "").lowercase()

    /**
     * 依据原版 Rusted Warfare 地图的地形构成与地图大小自动决定本次 RTS 地形组合:
     *  - 小型图(最长边 <= 128): 主地形 + 水域 + 山地 (3 种);
     *  - 中型图(<= 192): 额外加 1 种地形 (熔岩/沙地/石地/雪地等);
     *  - 大型图(> 192): 额外加 2 种地形 (5 种混合, 接近原版大型对战图).
     * 地形类型从当前图集 centerTypes 中按原版名称自动挑选(需先在合并集自动生成平铺/中心类型).
     */
    fun buildRtsPlan(centerTypes: List<CenterType>, width: Int, height: Int, seed: Long): RtsTerrainPlan? {
        if (width <= 0 || height <= 0) return null
        val valid = centerTypes.filter { it.id > 0 && it.tileIds.isNotEmpty() }
        if (valid.isEmpty()) return null
        val byName = LinkedHashMap<String, CenterType>()
        for (ct in valid) {
            val k = normName(ct.name)
            if (!byName.containsKey(k)) byName[k] = ct
        }
        fun pick(vararg names: String): CenterType? {
            for (n in names) byName[normName(n)]?.let { return it }
            return null
        }
        val maxDim = maxOf(width, height)
        val tier = when {
            maxDim <= 120 -> 0
            maxDim <= 180 -> 1
            else -> 2
        }
        val tierName = when (tier) {
            0 -> "小型地图"
            1 -> "中型地图"
            else -> "大型地图"
        }
        fun slot(ct: CenterType, role: String) =
            TerrainGenSlot(role, ct.name, ct.id, ct.tileIds.first())

        val waterCt = pick("ShallowWater", "Water", "DeepWater")
        val mountainCt = pick("Mountain", "Stone")
        val groundCt = pick("LongGrass", "Grass", "Dirt", "Sand", "Snow", "Ice", "Stone", "ShortGrass")
            ?: valid.firstOrNull { ct ->
                val n = normName(ct.name)
                n != "water" && n != "shallowwater" && n != "deepwater"
            }
            ?: valid.first()
        val ground = slot(groundCt, "主地形")
        val used = HashSet<Int>()
        used.add(groundCt.id)
        val water = waterCt?.takeIf { used.add(it.id) }?.let { slot(it, "水域") }
        val mountain = mountainCt?.takeIf { used.add(it.id) }?.let { slot(it, "山地") }

        val gk = normName(groundCt.name)
        val extraPrefs: List<String> = when (gk) {
            "longgrass", "grass", "shortgrass" -> listOf("Lava", "Sand", "Stone", "Dirt", "Snow", "Ice")
            "sand" -> listOf("Dirt", "Stone", "Lava", "LongGrass", "Grass", "ShortGrass", "Snow")
            "snow", "ice" -> listOf("Snow", "Ice", "Stone", "Mountain", "Dirt", "LongGrass")
            "stone" -> listOf("Lava", "Sand", "Dirt", "Mountain", "Snow")
            "dirt" -> listOf("Sand", "Stone", "Lava", "LongGrass", "ShortGrass")
            else -> listOf("Sand", "Lava", "Stone", "Snow", "Ice", "Dirt", "LongGrass")
        }
        val wantExtras = when (tier) { 0 -> 0; 1 -> 1; else -> 2 }
        val extras = ArrayList<CenterType>()
        for (p in extraPrefs) {
            if (extras.size >= wantExtras) break
            val ct = byName[normName(p)] ?: continue
            if (used.add(ct.id)) extras.add(ct)
        }
        if (extras.size < wantExtras) {
            for (ct in valid) {
                if (extras.size >= wantExtras) break
                val n = normName(ct.name)
                if (n == "water" || n == "shallowwater" || n == "deepwater") continue
                if (used.add(ct.id)) extras.add(ct)
            }
        }
        var secondary: TerrainGenSlot? = null
        var hazard: TerrainGenSlot? = null
        for (ct in extras) {
            val n = normName(ct.name)
            if (n == "lava") {
                if (hazard == null) hazard = slot(ct, "熔岩")
            } else if (secondary == null) {
                secondary = slot(ct, "次要地形")
            } else if (hazard == null) {
                hazard = slot(ct, "次要地形②")
            }
        }
        val slots = ArrayList<TerrainGenSlot>()
        slots.add(ground)
        if (water != null) slots.add(water)
        if (mountain != null) slots.add(mountain)
        if (secondary != null) slots.add(secondary)
        if (hazard != null) slots.add(hazard)
        return RtsTerrainPlan(slots, ground, water, mountain, secondary, hazard, tier, tierName)
    }

    /**
     * RTS 地形生成: 参考原版 RW 地图的构成(大陆/群岛 + 湖泊、山脊/岩地、次要地形斑块、熔岩核心),
     * 地形特征尺度按地图大小自适应, 并强制左右/上下/中心对称以保证对战公平性.
     * 返回每个格子应放置的"中心瓦片 id"; 之后由引擎整层自动平铺(13块衔接)完成地貌融入.
     */
    fun generateRts(
        width: Int,
        height: Int,
        plan: RtsTerrainPlan,
        waterRatio: Float,
        seed: Long,
    ): IntArray {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val n = w * h
        val ratio = waterRatio.coerceIn(0.05f, 0.75f)
        val rnd = Random(seed)
        val noise = Perlin(seed)
        val maxDim = maxOf(w, h)
        // 特征尺度按地图大小调整: 小图更细碎, 大图保留原版大岛/山脉尺度(特征数量随尺寸自然增多)
        val lambda = 40f + maxDim * 0.075f
        val ox = (rnd.nextFloat() - 0.5f) * 60f
        val oy = (rnd.nextFloat() - 0.5f) * 60f
        val symMode = (rnd.nextInt(3)) // 0=180°旋转对称 1=左右镜像 2=上下镜像
        val islandMode = rnd.nextBoolean()
        fun sampleRaw(x: Float, y: Float): Float {
            val u = x / lambda + ox * 0.01f
            val v = y / lambda + oy * 0.01f
            val qx = noise.fbm(u + 3.1f, v + 7.7f, 3, 2.0f, 0.5f)
            val qy = noise.fbm(u - 5.4f, v + 11.3f, 3, 2.0f, 0.5f)
            val wu = u + 1.15f * qx
            val wv = v + 1.15f * qy
            val base = noise.fbm(wu + 17.3f, wv - 9.1f, 5, 2.0f, 0.5f)
            val ridge = noise.ridged(wu * 1.7f + 4.1f, wv * 1.7f - 2.3f, 4)
            return base * 0.76f + (ridge - 0.48f) * 0.24f
        }
        fun mirrorCoord(x: Int, y: Int): Pair<Int, Int> = when (symMode) {
            0 -> Pair(w - 1 - x, h - 1 - y)
            1 -> Pair(w - 1 - x, y)
            else -> Pair(x, h - 1 - y)
        }
        fun sampleSym(x: Int, y: Int): Float {
            val (mx, my) = mirrorCoord(x, y)
            return 0.5f * (sampleRaw(x + 0.5f, y + 0.5f) + sampleRaw(mx + 0.5f, my + 0.5f))
        }
        val invW = if (w > 1) 1f / w else 1f
        val invH = if (h > 1) 1f / h else 1f
        val heights = FloatArray(n)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var hh = sampleSym(x, y)
                if (islandMode) {
                    val nx = (x + 0.5f) * invW * 2f - 1f
                    val ny = (y + 0.5f) * invH * 2f - 1f
                    val d = maxOf(kotlin.math.abs(nx), kotlin.math.abs(ny))
                    val edge = smoothstep(0.68f, 1.04f, d)
                    hh -= edge * 0.34f
                }
                heights[y * w + x] = hh
            }
        }
        // 水域: 按目标水域比例分位阈值取低洼区域
        val waterMask = BooleanArray(n)
        if (plan.water != null) {
            val sorted = heights.copyOf()
            sorted.sort()
            val k = (ratio * n).toInt().coerceIn(0, n - 1)
            val th = sorted[k]
            for (i in 0 until n) waterMask[i] = heights[i] <= th
            despeckle(waterMask, w, h)
            val minWater = maxOf(3, n / 3000)
            val minLand = maxOf(3, n / 4000)
            removeSmallComponents(waterMask, w, h, target = true, minSize = minWater, fill = false)
            removeSmallComponents(waterMask, w, h, target = false, minSize = minLand, fill = true)
        }
        var landCount = 0
        for (i in 0 until n) if (!waterMask[i]) landCount++

        // 山脊/山地块: 高 ridged 噪声 + 较高高程, 在陆地上取分位 (原版地图约 6-17% 面积)
        val mountainMask = BooleanArray(n)
        if (plan.mountain != null && landCount > 0) {
            val fracBase = when (plan.tier) { 0 -> 0.075f; 1 -> 0.105f; else -> 0.14f }
            val frac = (fracBase * (0.85f + rnd.nextFloat() * 0.35f)).coerceIn(0.04f, 0.22f)
            val scores = FloatArray(n)
            val cand = ArrayList<Int>()
            var hMin = Float.MAX_VALUE
            var hMax = -Float.MAX_VALUE
            for (i in 0 until n) if (!waterMask[i]) {
                if (heights[i] < hMin) hMin = heights[i]
                if (heights[i] > hMax) hMax = heights[i]
                cand.add(i)
            }
            val denom = (hMax - hMin).coerceAtLeast(0.0001f)
            for (i in cand) {
                val x = i % w
                val y = i / w
                val u = (x + 0.5f) / (lambda * 1.35f) + 21.7f
                val v = (y + 0.5f) / (lambda * 1.35f) - 13.3f
                val r = noise.ridged(u, v, 4)
                val f = noise.fbm(u * 0.8f + 5.5f, v * 0.8f + 9.1f, 3, 2.0f, 0.5f)
                val hn = ((heights[i] - hMin) / denom).coerceIn(0f, 1f)
                scores[i] = r * 0.68f + f * 0.16f + hn * 0.16f
            }
            val sorted = FloatArray(cand.size) { scores[cand[it]] }
            sorted.sort()
            val take = (frac * cand.size).toInt().coerceIn(0, cand.size - 1)
            val th = sorted[sorted.size - 1 - take]
            for (i in cand) if (scores[i] >= th) mountainMask[i] = true
            val minM = maxOf(3, n / 7000)
            removeSmallComponents(mountainMask, w, h, target = true, minSize = minM, fill = false)
        }

        // 次要地形(沙地/石地/雪地/草地等): 低频生物群系噪声形成大片斑块, 约占陆地 18-30%
        val secondaryMask = BooleanArray(n)
        if (plan.secondary != null) {
            val cand = ArrayList<Int>()
            for (i in 0 until n) if (!waterMask[i] && !mountainMask[i]) cand.add(i)
            if (cand.isNotEmpty()) {
                val frac = 0.17f + rnd.nextFloat() * 0.11f + plan.tier * 0.02f
                val sc = FloatArray(n)
                for (i in cand) {
                    val x = i % w
                    val y = i / w
                    val u = (x + 0.5f) / (lambda * 1.75f) - 31.4f
                    val v = (y + 0.5f) / (lambda * 1.75f) + 27.9f
                    sc[i] = noise.fbm(u, v, 4, 2.0f, 0.55f)
                }
                val sorted = FloatArray(cand.size) { sc[cand[it]] }
                sorted.sort()
                val take = (frac.coerceIn(0.05f, 0.42f) * cand.size).toInt().coerceIn(0, cand.size - 1)
                val th = sorted[sorted.size - 1 - take]
                for (i in cand) if (sc[i] >= th) secondaryMask[i] = true
                removeSmallComponents(secondaryMask, w, h, target = true, minSize = maxOf(4, n / 5000), fill = false)
            }
        }

        // 熔岩/危险地形核心(或第二块次要地形): 熔岩优先落在山地/高地内部形成火山口/岩浆池
        val hazardMask = BooleanArray(n)
        if (plan.hazard != null) {
            val isLava = normName(plan.hazard.name) == "lava"
            if (isLava) {
                val hi = ArrayList<Int>()
                val lo = ArrayList<Int>()
                for (i in 0 until n) {
                    if (waterMask[i]) continue
                    if (mountainMask[i]) hi.add(i) else if (!secondaryMask[i]) lo.add(i)
                }
                val pool = if (hi.size >= 12) hi else if (lo.isNotEmpty()) lo else hi
                if (pool.isNotEmpty()) {
                    val mapFrac = 0.035f + 0.018f * plan.tier + rnd.nextFloat() * 0.012f
                    val take = (mapFrac * n).toInt().coerceIn(1, pool.size.coerceAtLeast(1))
                    val scoreArr = FloatArray(n)
                    for (i in pool) {
                        val x = i % w
                        val y = i / w
                        val u = (x + 0.5f) / (lambda * 1.55f) + 41.2f
                        val v = (y + 0.5f) / (lambda * 1.55f) - 37.6f
                        scoreArr[i] = noise.fbm(u, v, 3, 2.0f, 0.55f)
                    }
                    val sorted = FloatArray(pool.size) { scoreArr[pool[it]] }
                    sorted.sort()
                    val k = (pool.size - take).coerceIn(0, pool.size - 1)
                    val th = sorted[k]
                    for (i in pool) if (scoreArr[i] >= th) hazardMask[i] = true
                    removeSmallComponents(hazardMask, w, h, target = true, minSize = 3, fill = false)
                }
            } else {
                val cand = ArrayList<Int>()
                for (i in 0 until n) if (!waterMask[i] && !mountainMask[i] && !secondaryMask[i]) cand.add(i)
                if (cand.isNotEmpty()) {
                    val frac = 0.10f + rnd.nextFloat() * 0.08f
                    val sc = FloatArray(n)
                    for (i in cand) {
                        val x = i % w
                        val y = i / w
                        val u = (x + 0.5f) / (lambda * 1.6f) + 53.1f
                        val v = (y + 0.5f) / (lambda * 1.6f) - 47.8f
                        sc[i] = noise.fbm(u, v, 3, 2.0f, 0.55f)
                    }
                    val sorted = FloatArray(cand.size) { sc[cand[it]] }
                    sorted.sort()
                    val take = (frac.coerceIn(0.04f, 0.25f) * cand.size).toInt().coerceIn(0, cand.size - 1)
                    val th = sorted[sorted.size - 1 - take]
                    for (i in cand) if (sc[i] >= th) hazardMask[i] = true
                    removeSmallComponents(hazardMask, w, h, target = true, minSize = maxOf(4, n / 6000), fill = false)
                }
            }
        }

        val out = IntArray(n)
        for (i in 0 until n) {
            out[i] = when {
                waterMask[i] && plan.water != null -> plan.water.tileId
                hazardMask[i] && plan.hazard != null -> plan.hazard.tileId
                mountainMask[i] && plan.mountain != null -> plan.mountain.tileId
                secondaryMask[i] && plan.secondary != null -> plan.secondary.tileId
                else -> plan.ground.tileId
            }
        }
        return out
    }
}
