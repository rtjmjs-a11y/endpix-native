package com.endpix.nativeapp.ui

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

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

    // ================= RTS 专用多地形生成 (照着原版 Rusted Warfare 对战图的结构做的地形布局) =================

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

    private data class Blob(val cx: Float, val cy: Float, val rx: Float, val ry: Float)

    private fun normName(s: String): String = s.trim().replace(" ", "").lowercase()

    private fun isLavaName(n: String): Boolean = normName(n) == "lava"
    private fun isSandName(n: String): Boolean = normName(n) == "sand"
    private fun isColdName(n: String): Boolean = normName(n) in setOf("snow", "ice")

    /**
     * 依据原版 Rusted Warfare 对战图的地形构成与地图大小自动决定本次 RTS 地形组合:
     *  - 小型图(最长边 <= 130): 主地形 + 水域 + 山地 (3 种);
     *  - 中型图(<= 195): 额外随机加 1 种地形 (沙地/熔岩/石地/雪地/冰地等);
     *  - 大型图(> 195): 额外随机加 2 种地形 (5 种混合, 接近原版大型对战图).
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
            maxDim <= 130 -> 0
            maxDim <= 195 -> 1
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

        // 原版对战图常见搭配: 草地图常见 水域+山地，再随机搭配 沙滩/熔岩/石地/雪地等(不再永远固定熔岩)
        val gk = normName(groundCt.name)
        val extraWeights: List<Pair<String, Int>> = when (gk) {
            "longgrass", "grass", "shortgrass" -> listOf(
                "Sand" to 32, "Lava" to 26, "Stone" to 22,
                "Snow" to 9, "Ice" to 9, "Dirt" to 2
            )
            "sand" -> listOf(
                "Dirt" to 24, "Stone" to 24, "Lava" to 20,
                "ShortGrass" to 12, "Grass" to 10, "LongGrass" to 8, "Snow" to 8
            )
            "snow" -> listOf(
                "Ice" to 34, "Grass" to 18, "Stone" to 18,
                "Lava" to 12, "Dirt" to 8, "Mountain" to 10
            )
            "ice" -> listOf(
                "Snow" to 34, "Grass" to 18, "Stone" to 18,
                "Lava" to 12, "Dirt" to 8, "Mountain" to 10
            )
            "stone" -> listOf(
                "Lava" to 44, "Sand" to 20, "Dirt" to 16,
                "Mountain" to 12, "Snow" to 5, "Ice" to 3
            )
            "mountain" -> listOf(
                "Lava" to 30, "Stone" to 26, "Sand" to 18,
                "Dirt" to 10, "Grass" to 10, "Snow" to 6
            )
            "dirt" -> listOf(
                "Sand" to 26, "Stone" to 24, "Lava" to 20,
                "LongGrass" to 12, "ShortGrass" to 10, "Snow" to 8
            )
            else -> listOf(
                "Sand" to 24, "Lava" to 20, "Stone" to 20,
                "Snow" to 12, "Ice" to 12, "Dirt" to 12
            )
        }
        val wantExtras = when (tier) { 0 -> 0; 1 -> 1; else -> 2 }
        val rnd = Random(seed * 7919L + 97L)
        val extras = ArrayList<CenterType>()
        if (wantExtras > 0) {
            class Cand(val ct: CenterType, val w: Int)
            val avail = ArrayList<Cand>()
            for ((nm, wt) in extraWeights) {
                val ct = byName[normName(nm)] ?: continue
                if (ct.id in used || avail.any { it.ct.id == ct.id }) continue
                avail.add(Cand(ct, wt))
            }
            while (extras.size < wantExtras && avail.isNotEmpty()) {
                var total = 0
                for (c in avail) total += c.w
                var r = rnd.nextInt(maxOf(1, total))
                var idx = 0
                for (i in avail.indices) {
                    r -= avail[i].w
                    if (r < 0) { idx = i; break }
                }
                val c = avail.removeAt(idx)
                extras.add(c.ct)
                used.add(c.ct.id)
            }
            if (extras.size < wantExtras) {
                for (ct in valid) {
                    if (extras.size >= wantExtras) break
                    val n = normName(ct.name)
                    if (n == "water" || n == "shallowwater" || n == "deepwater") continue
                    if (used.add(ct.id)) extras.add(ct)
                }
            }
        }
        var secondary: TerrainGenSlot? = null
        var hazard: TerrainGenSlot? = null
        for (ct in extras) {
            val n = normName(ct.name)
            if (n == "lava") {
                if (hazard == null) hazard = slot(ct, "熔岩")
                else if (secondary == null) secondary = slot(ct, "次要地形")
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

    // ---- 地形布局工具: 原版对战图是手工/半自动的岛屿/湖/河道/环岛/火山/熔岩分割布局 + 对称公平 ----

    private fun smoothstepF(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 对称平均: mode 0=180°旋转 1=左右镜像 2=上下镜像 3=四向镜像. */
    private fun symAvg(f: FloatArray, w: Int, h: Int, mode: Int): FloatArray {
        val n = w * h
        val out = FloatArray(n)
        for (y in 0 until h) {
            val my = h - 1 - y
            for (x in 0 until w) {
                val i = y * w + x
                val mx = w - 1 - x
                var s = f[i]
                var c = 1
                when (mode) {
                    1 -> { s += f[y * w + mx]; c++ }
                    2 -> { s += f[my * w + x]; c++ }
                    3 -> {
                        s += f[y * w + mx] + f[my * w + x] + f[my * w + mx]; c += 3
                    }
                    else -> { s += f[my * w + mx]; c++ }
                }
                out[i] = s / c
            }
        }
        return out
    }

    private fun quantileThreshold(vals: FloatArray, take: Int): Float {
        if (vals.isEmpty()) return Float.MAX_VALUE
        val t = take.coerceIn(0, vals.size)
        if (t <= 0) return Float.MAX_VALUE
        if (t >= vals.size) return -Float.MAX_VALUE
        val sorted = vals.copyOf()
        sorted.sort()
        return sorted[sorted.size - t]
    }

    private fun topMaskAll(score: FloatArray, take: Int): BooleanArray {
        val out = BooleanArray(score.size)
        if (take <= 0) return out
        val th = quantileThreshold(score, take)
        for (i in score.indices) if (score[i] >= th) out[i] = true
        return out
    }

    private fun selectTop(score: FloatArray, eligible: BooleanArray, take: Int): BooleanArray {
        val out = BooleanArray(score.size)
        var total = 0
        for (b in eligible) if (b) total++
        val t = take.coerceIn(0, total)
        if (t <= 0) return out
        val vals = FloatArray(total)
        var p = 0
        for (i in score.indices) if (eligible[i]) vals[p++] = score[i]
        val th = quantileThreshold(vals, t)
        for (i in score.indices) if (eligible[i] && score[i] >= th) out[i] = true
        return out
    }

    private fun warpCoords(
        w: Int, h: Int, noise: Perlin, scale: Float, amp: Float, off: Float,
    ): Pair<FloatArray, FloatArray> {
        val n = w * h
        val wx = FloatArray(n)
        val wy = FloatArray(n)
        val inv = 1f / scale
        val invF = 1f / (scale * 0.35f)
        for (y in 0 until h) {
            val fy = y * inv
            val yf = y * invF
            for (x in 0 until w) {
                val i = y * w + x
                val fx = x * inv
                val xf = x * invF
                wx[i] = x +
                    amp * noise.fbm(fx + off, fy + off * 1.7f, 3, 2.0f, 0.5f) +
                    amp * 0.28f * noise.fbm(xf + off * 2.1f, yf - off, 2, 2.0f, 0.5f)
                wy[i] = y +
                    amp * noise.fbm(fx - off * 1.3f + 9.1f, fy + off * 2.2f + 5.3f, 3, 2.0f, 0.5f) +
                    amp * 0.28f * noise.fbm(xf - off * 1.1f, yf + off * 3.1f, 2, 2.0f, 0.5f)
            }
        }
        return Pair(wx, wy)
    }

    private fun blobField(
        w: Int, h: Int, noise: Perlin, scale: Float, seedOff: Float,
        sym: Int, octaves: Int = 3, gain: Float = 0.5f,
    ): FloatArray {
        val n = w * h
        val minDim = minOf(w, h)
        val (wx, wy) = warpCoords(
            w, h, noise, maxOf(7f, minDim * 0.14f),
            0.35f * maxOf(7f, minDim * 0.10f), seedOff
        )
        val inv = 1f / scale
        val f = FloatArray(n)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                f[i] = noise.fbm(
                    wx[i] * inv + seedOff * 1.7f,
                    wy[i] * inv - seedOff * 1.3f,
                    octaves, 2.0f, gain
                )
            }
        }
        return symAvg(f, w, h, sym)
    }

    private fun beachMask(
        land: BooleanArray, water: BooleanArray, w: Int, h: Int, thickness: Int,
    ): BooleanArray {
        val n = w * h
        val dist = IntArray(n) { if (water[it]) 0 else -1 }
        val q = IntArray(n)
        var head = 0
        var tail = 0
        for (i in 0 until n) if (water[i]) q[tail++] = i
        while (head < tail) {
            val p = q[head++]
            val d = dist[p]
            if (d >= thickness + 1) continue
            val x = p % w
            val y = p / w
            for (dy in -1..1) {
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val ni = ny * w + nx
                    if (land[ni] && dist[ni] < 0) {
                        dist[ni] = d + 1
                        q[tail++] = ni
                    }
                }
            }
        }
        val out = BooleanArray(n)
        for (i in 0 until n) if (land[i] && dist[i] in 1..thickness) out[i] = true
        return out
    }

    /** 岛屿/大陆/群岛布局: 返回陆地 mask(true=陆地). */
    private fun islandMask(
        w: Int, h: Int, ratio: Float, seed: Long, noise: Perlin, sym: Int,
        styleIn: String? = null, blobsIn: List<Blob>? = null,
    ): BooleanArray {
        val n = w * h
        val minDim = minOf(w, h)
        val maxDim = maxOf(w, h)
        val rnd = Random(seed * 7919L + 13L)
        val landFrac = (1f - ratio).coerceIn(0.05f, 0.95f)
        val blobs = ArrayList<Blob>()
        if (blobsIn != null) {
            blobs.addAll(blobsIn)
        } else {
            var style = styleIn
            if (style == null) {
                val s = rnd.nextFloat()
                style = when {
                    maxDim > 230 && s < 0.55f -> "archipelago"
                    maxDim > 150 && s < 0.30f -> "archipelago"
                    s < 0.30f -> "continent"
                    s < 0.78f -> "islands"
                    else -> "archipelago"
                }
            }
            when (style) {
                "continent" -> {
                    if (sym == 0) {
                        if (rnd.nextBoolean()) {
                            blobs.add(Blob(0.5f * w, 0.5f * h, 0.36f * minDim, 0.36f * minDim))
                            repeat(2 + rnd.nextInt(3)) {
                                val ang = rnd.nextFloat() * 2f * PI.toFloat()
                                val rr = (0.12f + rnd.nextFloat() * 0.14f) * minDim
                                blobs.add(Blob(
                                    0.5f * w + cos(ang) * rr, 0.5f * h + sin(ang) * rr,
                                    (0.18f + rnd.nextFloat() * 0.10f) * minDim,
                                    (0.16f + rnd.nextFloat() * 0.09f) * minDim
                                ))
                            }
                        } else {
                            val cy = (0.38f + rnd.nextFloat() * 0.24f) * h
                            blobs.add(Blob(0.27f * w, cy, 0.26f * minDim, 0.30f * minDim))
                            repeat(1 + rnd.nextInt(3)) {
                                blobs.add(Blob(
                                    (0.12f + rnd.nextFloat() * 0.30f) * w,
                                    (0.20f + rnd.nextFloat() * 0.60f) * h,
                                    (0.14f + rnd.nextFloat() * 0.10f) * minDim,
                                    (0.14f + rnd.nextFloat() * 0.10f) * minDim
                                ))
                            }
                        }
                    } else if (sym == 1) {
                        val cy = (0.45f + rnd.nextFloat() * 0.10f) * h
                        blobs.add(Blob(0.27f * w, cy, 0.27f * minDim, 0.32f * minDim))
                        repeat(1 + rnd.nextInt(3)) {
                            blobs.add(Blob(
                                (0.10f + rnd.nextFloat() * 0.32f) * w,
                                (0.18f + rnd.nextFloat() * 0.64f) * h,
                                (0.14f + rnd.nextFloat() * 0.09f) * minDim,
                                (0.14f + rnd.nextFloat() * 0.09f) * minDim
                            ))
                        }
                    } else if (sym == 2) {
                        val cx = (0.45f + rnd.nextFloat() * 0.10f) * w
                        blobs.add(Blob(cx, 0.27f * h, 0.32f * minDim, 0.27f * minDim))
                        repeat(1 + rnd.nextInt(3)) {
                            blobs.add(Blob(
                                (0.18f + rnd.nextFloat() * 0.64f) * w,
                                (0.10f + rnd.nextFloat() * 0.32f) * h,
                                (0.14f + rnd.nextFloat() * 0.09f) * minDim,
                                (0.14f + rnd.nextFloat() * 0.09f) * minDim
                            ))
                        }
                    } else {
                        blobs.add(Blob(0.27f * w, 0.27f * h, 0.34f * minDim, 0.34f * minDim))
                        repeat(1 + rnd.nextInt(2)) {
                            blobs.add(Blob(
                                (0.10f + rnd.nextFloat() * 0.34f) * w,
                                (0.10f + rnd.nextFloat() * 0.34f) * h,
                                (0.16f + rnd.nextFloat() * 0.08f) * minDim,
                                (0.16f + rnd.nextFloat() * 0.08f) * minDim
                            ))
                        }
                    }
                }
                "islands" -> {
                    val k = if (maxDim <= 180) 2 + rnd.nextInt(3) else 3 + rnd.nextInt(3)
                    repeat(k) {
                        val cx: Float
                        val cy: Float
                        when (sym) {
                            0, 1 -> { cx = (0.10f + rnd.nextFloat() * 0.26f) * w; cy = (0.10f + rnd.nextFloat() * 0.80f) * h }
                            2 -> { cx = (0.10f + rnd.nextFloat() * 0.80f) * w; cy = (0.10f + rnd.nextFloat() * 0.26f) * h }
                            else -> { cx = (0.09f + rnd.nextFloat() * 0.26f) * w; cy = (0.09f + rnd.nextFloat() * 0.26f) * h }
                        }
                        val rx = (0.12f + rnd.nextFloat() * 0.09f) * minDim
                        val ry = rx * (0.75f + rnd.nextFloat() * 0.55f)
                        blobs.add(Blob(cx, cy, rx, ry))
                    }
                }
                else -> {
                    val k = if (maxDim <= 180) 4 + rnd.nextInt(4) else 6 + rnd.nextInt(5)
                    repeat(k) {
                        val cx: Float
                        val cy: Float
                        when (sym) {
                            0, 1 -> { cx = (0.07f + rnd.nextFloat() * 0.31f) * w; cy = (0.07f + rnd.nextFloat() * 0.86f) * h }
                            2 -> { cx = (0.07f + rnd.nextFloat() * 0.86f) * w; cy = (0.07f + rnd.nextFloat() * 0.31f) * h }
                            else -> { cx = (0.06f + rnd.nextFloat() * 0.30f) * w; cy = (0.06f + rnd.nextFloat() * 0.30f) * h }
                        }
                        val rx = (0.065f + rnd.nextFloat() * 0.06f) * minDim
                        val ry = rx * (0.75f + rnd.nextFloat() * 0.60f)
                        blobs.add(Blob(cx, cy, rx, ry))
                    }
                }
            }
        }
        val warpScale = maxOf(8f, minDim * 0.16f)
        val warpAmp = 0.75f * maxOf(8f, minDim * 0.11f)
        val (wx, wy) = warpCoords(w, h, noise, warpScale, warpAmp, 3.7f)
        var scale = 1f
        var score = FloatArray(n)
        for (attempt in 0 until 10) {
            val raw = FloatArray(n)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val i = y * w + x
                    var s = 0f
                    val px = wx[i]
                    val py = wy[i]
                    for (b in blobs) {
                        val dx = (px - b.cx) / (b.rx * scale)
                        val dy = (py - b.cy) / (b.ry * scale)
                        val d2 = dx * dx + dy * dy
                        if (d2 < 1f) s += (1f - d2)
                    }
                    raw[i] = s
                }
            }
            score = symAvg(raw, w, h, sym)
            var cov = 0
            for (v in score) if (v > 1e-4f) cov++
            if (cov >= landFrac * n * 1.22f) break
            scale *= 1.12f
        }
        val take = (landFrac * n).roundToInt().coerceIn(1, n)
        val th = quantileThreshold(score, take)
        val land = BooleanArray(n)
        for (i in 0 until n) if (score[i] >= th && score[i] > 1e-4f) land[i] = true
        despeckle(land, w, h)
        removeSmallComponents(land, w, h, target = true, minSize = maxOf(6, n / 3500), fill = false)
        removeSmallComponents(land, w, h, target = false, minSize = maxOf(4, n / 5000), fill = true)
        return land
    }

    /** 环岛布局: 环形地块被均匀水道切开成 4/8 块弧形岛 + 中心岛(对称公平). */
    private fun ringMask(w: Int, h: Int, ratio: Float, seed: Long, noise: Perlin): BooleanArray {
        val n = w * h
        val minDim = minOf(w, h)
        val maxDim = maxOf(w, h)
        val rnd = Random(seed * 7919L + 29L)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val rw = FloatArray(n)
        val invS = 1f / (minDim * 0.16f)
        val invF = 1f / (minDim * 0.06f)
        for (y in 0 until h) {
            val v = (y + 0.5f - cy) / minDim
            for (x in 0 until w) {
                val i = y * w + x
                val u = (x + 0.5f - cx) / minDim
                val r = sqrt(u * u + v * v)
                val warp = (
                    noise.fbm(x * invS + 3.3f, y * invS + 8.1f, 3, 2.0f, 0.5f) +
                        0.45f * noise.fbm(x * invF + 9.2f, y * invF + 1.4f, 2, 2.0f, 0.5f)
                    ) * 0.018f
                rw[i] = r + warp
            }
        }
        val rs = symAvg(rw, w, h, 3)
        val landFrac = (1f - ratio).coerceIn(0.05f, 0.95f)
        val rMid = if (maxDim > 190) 0.35f else 0.32f
        val rc = 0.062f
        val unitArea = (w.toFloat() * h) / (minDim.toFloat() * minDim.toFloat())
        val totalLand = landFrac * unitArea
        val hw = ((totalLand - PI.toFloat() * rc * rc) / (4f * PI.toFloat() * rMid))
            .coerceIn(0.025f, rMid * 0.72f)
        val ngaps = if (maxDim > 160) 8 else 4
        val gapAng = (PI.toFloat() / ngaps) * 0.42f
        val off = rnd.nextInt(2) * (PI.toFloat() / (2f * ngaps))
        val land = BooleanArray(n)
        for (y in 0 until h) {
            val v = (y + 0.5f - cy) / minDim
            for (x in 0 until w) {
                val i = y * w + x
                val r = rs[i]
                var inLand = kotlin.math.abs(r - rMid) < hw || r < rc
                if (inLand && r > rc * 1.05f) {
                    val u = (x + 0.5f - cx) / minDim
                    val theta = kotlin.math.atan2(v, u)
                    for (k in 0 until ngaps) {
                        val ga = off + k * (2f * PI.toFloat() / ngaps)
                        val da = kotlin.math.abs(kotlin.math.atan2(sin(theta - ga), cos(theta - ga)))
                        if (da < gapAng) { inLand = false; break }
                    }
                }
                land[i] = inLand
            }
        }
        despeckle(land, w, h)
        removeSmallComponents(land, w, h, target = true, minSize = maxOf(5, n / 5000), fill = false)
        removeSmallComponents(land, w, h, target = false, minSize = maxOf(4, n / 6000), fill = true)
        return land
    }

    private fun inDomainPt(x: Int, y: Int, w: Int, h: Int, sym: Int): Boolean = when (sym) {
        0, 1 -> x < w / 2
        2 -> y < h / 2
        3 -> x < w / 2 && y < h / 2
        else -> true
    }

    private fun orbitPts(x: Int, y: Int, w: Int, h: Int, sym: Int): List<Pair<Int, Int>> {
        val pts = ArrayList<Pair<Int, Int>>(4)
        fun add(a: Int, b: Int) { if (pts.none { it.first == a && it.second == b }) pts.add(Pair(a, b)) }
        add(x, y)
        val mx = w - 1 - x
        val my = h - 1 - y
        when (sym) {
            1 -> add(mx, y)
            2 -> add(x, my)
            0 -> add(mx, my)
            3 -> { add(mx, y); add(x, my); add(mx, my) }
        }
        return pts
    }

    /** 河道/十字水域布局: 陆地为主, 水域形成十字/河道并留陆桥. */
    private fun channelMask(
        w: Int, h: Int, ratio: Float, seed: Long, noise: Perlin, sym: Int, variant: String,
    ): BooleanArray {
        val n = w * h
        val minDim = minOf(w, h)
        val rnd = Random(seed * 7919L + 53L)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val (wx, wy) = warpCoords(
            w, h, noise, maxOf(10f, minDim * 0.18f),
            0.6f * maxOf(10f, minDim * 0.12f), 11.3f
        )
        val raw = FloatArray(n)
        var diagonal = false
        if (variant == "cross") {
            val sig = minDim * 0.17f
            for (i in 0 until n) {
                val sx = kotlin.math.exp(-((wy[i] - cy) / sig).let { it * it })
                val sy = kotlin.math.exp(-((wx[i] - cx) / sig).let { it * it })
                raw[i] = maxOf(sx, sy) + 0.35f * minOf(sx, sy)
            }
        } else {
            if (sym <= 1 && rnd.nextFloat() < 0.5f) {
                diagonal = true
                val sig = minDim * 0.14f
                for (i in 0 until n) {
                    val d = ((wx[i] - cx) + (wy[i] - cy)) * 0.7071f
                    raw[i] = kotlin.math.exp(-((d / sig) * (d / sig)))
                }
            } else if (rnd.nextBoolean()) {
                val sig = minDim * 0.12f
                for (i in 0 until n) {
                    val off = minDim * 0.10f * noise.fbm(
                        wx[i] / (minDim * 0.3f) + 3.3f, wy[i] / (minDim * 0.3f) + 1.7f,
                        2, 2.0f, 0.5f
                    )
                    val v = (wy[i] - cy + off) / sig
                    raw[i] = kotlin.math.exp(-(v * v))
                }
            } else {
                val sig = minDim * 0.12f
                for (i in 0 until n) {
                    val off = minDim * 0.10f * noise.fbm(
                        wx[i] / (minDim * 0.3f) + 8.3f, wy[i] / (minDim * 0.3f) + 4.7f,
                        2, 2.0f, 0.5f
                    )
                    val v = (wx[i] - cx + off) / sig
                    raw[i] = kotlin.math.exp(-(v * v))
                }
            }
        }
        val ws = symAvg(raw, w, h, sym)
        val water = topMaskAll(ws, (ratio.coerceIn(0.05f, 0.75f) * n).roundToInt())
        // 陆桥: 十字中心陆桥 / 河道对称陆桥
        if (variant == "cross") {
            val hubR = minDim * (0.10f + rnd.nextFloat() * 0.05f)
            val hubRaw = FloatArray(n)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val i = y * w + x
                    val dx = x + 0.5f - cx
                    val dy = y + 0.5f - cy
                    val extra = 0.18f * hubR * hubR * noise.fbm(
                        x / (minDim * 0.1f) + 2.2f, y / (minDim * 0.1f) + 6.6f,
                        2, 2.0f, 0.5f
                    )
                    hubRaw[i] = if (dx * dx + dy * dy < hubR * hubR + extra) 1f else 0f
                }
            }
            val hub = symAvg(hubRaw, w, h, sym)
            for (i in 0 until n) if (hub[i] > 0.5f) water[i] = false
        } else {
            val pool = ArrayList<Int>()
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                if (water[i] && inDomainPt(x, y, w, h, sym)) pool.add(i)
            }
            val bridgeCount = if (minDim > 150) 3 else 2
            val bridgeR = minDim * (0.055f + rnd.nextFloat() * 0.025f)
            val br2 = bridgeR * bridgeR
            val usedB = HashSet<Int>()
            repeat(bridgeCount) {
                if (pool.isEmpty()) return@repeat
                val pick = pool[rnd.nextInt(pool.size)]
                if (!usedB.add(pick)) return@repeat
                val px = pick % w
                val py = pick / w
                for ((qx, qy) in orbitPts(px, py, w, h, sym)) {
                    val x0 = maxOf(0, (qx - bridgeR).toInt())
                    val x1 = minOf(w - 1, (qx + bridgeR).toInt())
                    val y0 = maxOf(0, (qy - bridgeR).toInt())
                    val y1 = minOf(h - 1, (qy + bridgeR).toInt())
                    for (yy in y0..y1) for (xx in x0..x1) {
                        val dx = xx - qx
                        val dy = yy - qy
                        if (dx * dx + dy * dy < br2) water[yy * w + xx] = false
                    }
                }
            }
        }
        despeckle(water, w, h)
        removeSmallComponents(water, w, h, target = true, minSize = maxOf(4, n / 6000), fill = false)
        removeSmallComponents(water, w, h, target = false, minSize = maxOf(4, n / 6000), fill = true)
        return BooleanArray(n) { !water[it] }
    }

    /** 湖泊布局: 陆地为主, 平滑湖面(沙地主地形时做成中央大湖+湖心岛). */
    private fun lakeMask(
        w: Int, h: Int, ratio: Float, seed: Long, noise: Perlin, sym: Int, groundSand: Boolean,
    ): BooleanArray {
        val n = w * h
        val minDim = minOf(w, h)
        val rnd = Random(seed * 7919L + 71L)
        val cx = w * 0.5f
        val cy = h * 0.5f
        if (groundSand) {
            val (wx, wy) = warpCoords(
                w, h, noise, maxOf(10f, minDim * 0.16f),
                0.5f * maxOf(10f, minDim * 0.11f), 3.3f
            )
            val k = sqrt(ratio / PI.toFloat() * 1.15f)
            val rx = k * w * (0.95f + rnd.nextFloat() * 0.15f)
            val ry = k * h * (0.95f + rnd.nextFloat() * 0.15f)
            val raw = FloatArray(n)
            for (i in 0 until n) {
                val dx = (wx[i] - cx) / rx
                val dy = (wy[i] - cy) / ry
                raw[i] = 1f - dx * dx - dy * dy
            }
            val ws = symAvg(raw, w, h, sym)
            val water = topMaskAll(ws, (ratio.coerceIn(0.05f, 0.75f) * n).roundToInt())
            val islR = minDim * (0.07f + rnd.nextFloat() * 0.04f)
            val islR2 = islR * islR
            for (y in 0 until h) for (x in 0 until w) {
                val dx = x + 0.5f - cx
                val dy = y + 0.5f - cy
                if (dx * dx + dy * dy < islR2) water[y * w + x] = false
            }
            despeckle(water, w, h)
            removeSmallComponents(water, w, h, target = true, minSize = maxOf(4, n / 6000), fill = false)
            removeSmallComponents(water, w, h, target = false, minSize = maxOf(4, n / 6000), fill = true)
            return BooleanArray(n) { !water[it] }
        }
        // 普通湖泊(1-3 个湖面按对称镜像分布)
        val kBlobs = 1 + rnd.nextInt(3)
        val blobs = ArrayList<Blob>()
        for (i in 0 until kBlobs) {
            val px: Float
            val py: Float
            when (sym) {
                0, 1 -> { px = (0.10f + rnd.nextFloat() * 0.80f) * w; py = (0.10f + rnd.nextFloat() * 0.80f) * h }
                2 -> { px = (0.10f + rnd.nextFloat() * 0.80f) * w; py = (0.10f + rnd.nextFloat() * 0.80f) * h }
                else -> { px = (0.10f + rnd.nextFloat() * 0.80f) * w; py = (0.10f + rnd.nextFloat() * 0.80f) * h }
            }
            val rx = (0.18f + rnd.nextFloat() * 0.14f) * minDim
            val ry = rx * (0.70f + rnd.nextFloat() * 0.60f)
            blobs.add(Blob(px, py, rx, ry))
        }
        val (wx, wy) = warpCoords(
            w, h, noise, maxOf(9f, minDim * 0.15f),
            0.65f * maxOf(9f, minDim * 0.10f), 9.4f
        )
        var scale = 1f
        var score = FloatArray(n)
        for (attempt in 0 until 8) {
            val raw = FloatArray(n)
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                var s = 0f
                for (b in blobs) {
                    val dx = (wx[i] - b.cx) / (b.rx * scale)
                    val dy = (wy[i] - b.cy) / (b.ry * scale)
                    val d2 = dx * dx + dy * dy
                    if (d2 < 1f) s += (1f - d2)
                }
                raw[i] = s
            }
            score = symAvg(raw, w, h, sym)
            var cov = 0
            for (v in score) if (v > 1e-4f) cov++
            if (cov >= ratio * n * 1.22f) break
            scale *= 1.12f
        }
        val water = BooleanArray(n)
        val th = quantileThreshold(score, (ratio.coerceIn(0.05f, 0.75f) * n).roundToInt().coerceIn(1, n))
        for (i in 0 until n) if (score[i] >= th && score[i] > 1e-4f) water[i] = true
        despeckle(water, w, h)
        removeSmallComponents(water, w, h, target = true, minSize = maxOf(4, n / 6000), fill = false)
        removeSmallComponents(water, w, h, target = false, minSize = maxOf(4, n / 6000), fill = true)
        return BooleanArray(n) { !water[it] }
    }

    /** 火山/环形山布局的陆地 mask: 外圈海洋+中央大岛(或全陆地). */
    private fun volcanoMask(
        w: Int, h: Int, ratio: Float, seed: Long, noise: Perlin, waterExists: Boolean,
    ): BooleanArray {
        val n = w * h
        if (!waterExists || ratio < 0.12f) return BooleanArray(n) { true }
        val landFrac = (1f - ratio).coerceIn(0.05f, 0.95f)
        val k = sqrt(landFrac / PI.toFloat())
        val blobs = listOf(Blob(w * 0.5f, h * 0.5f, k * w, k * h))
        return islandMask(w, h, ratio, seed, noise, 3, blobsIn = blobs)
    }

    /** 火山/环形山地形: 同心圈 地面→(次要地形/沙圈)→山圈→熔岩火口→火口内小岛. */
    private fun applyVolcano(
        out: IntArray, w: Int, h: Int, noise: Perlin, seed: Long, ratio: Float,
        waterMask: BooleanArray, hasMountain: Boolean, secondaryName: String?,
    ) {
        val n = w * h
        val minDim = minOf(w, h)
        val rnd = Random(seed * 131L + 7L)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val land = BooleanArray(n) { !waterMask[it] }
        val rf = FloatArray(n)
        val inv = 1f / (minDim * 0.18f)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val dx = x + 0.5f - cx
            val dy = y + 0.5f - cy
            val warp = noise.fbm(x * inv + 3.1f, y * inv + 7.2f, 3, 2.0f, 0.5f) * minDim * 0.055f
            rf[i] = sqrt(dx * dx + dy * dy) + warp
        }
        val rfs = symAvg(rf, w, h, 3)
        // 沿 36 个方向探测中心到陆地边缘的距离, 火口不能超出岛外
        var landR = minDim * 0.45f
        val cxI = cx.toInt()
        val cyI = cy.toInt()
        for (d in 0 until 36) {
            val ang = d * (2f * PI.toFloat() / 36f)
            val ux = cos(ang)
            val uy = sin(ang)
            var r = 0f
            while (r < minDim * 0.49f) {
                val x = (cx + ux * r).toInt()
                val y = (cy + uy * r).toInt()
                if (x < 0 || y < 0 || x >= w || y >= h || !land[y * w + x]) break
                r += 1f
            }
            if (r < landR) landR = r
        }
        if (landR < minDim * 0.10f) landR = minDim * 0.10f
        val rL = minOf(landR * 0.34f, minDim * (0.085f + rnd.nextFloat() * 0.03f))
        val rM = rL * (1.65f + rnd.nextFloat() * 0.40f)
        val rS = rM * (1.18f + rnd.nextFloat() * 0.12f)
        val secNonSand = secondaryName != null && !isSandName(secondaryName)
        if (secNonSand) {
            for (i in 0 until n) {
                if (rfs[i] in rM..rS) out[i] = 4
                else if (rfs[i] in rL..rM) out[i] = if (hasMountain) 2 else 4
            }
        } else {
            if (secondaryName != null && isSandName(secondaryName)) {
                val sandW = maxOf(2f, minDim * 0.035f)
                for (i in 0 until n) if (rfs[i] >= rM && rfs[i] < rM + sandW) out[i] = 3
            }
            if (hasMountain) {
                for (i in 0 until n) if (rfs[i] >= rL && rfs[i] < rM) out[i] = 2
            }
        }
        for (i in 0 until n) if (rfs[i] < rL && land[i]) out[i] = 5
        // 火口内的小石岛/中心岛(原版 Volcano Crater 也有)
        val islCode = if (hasMountain) 2 else 0
        val angList = if (minDim > 120) intArrayOf(0, 90, 180, 270) else intArrayOf(0, 180)
        for (a in angList) {
            val ar = Math.toRadians((a + 45).toDouble())
            val rr = rL * 0.48f
            val px = cx + cos(ar).toFloat() * rr
            val py = cy + sin(ar).toFloat() * rr
            val rad = maxOf(2f, rL * 0.17f)
            val rad2 = rad * rad
            val x0 = maxOf(0, (px - rad).toInt())
            val x1 = minOf(w - 1, (px + rad).toInt())
            val y0 = maxOf(0, (py - rad).toInt())
            val y1 = minOf(h - 1, (py + rad).toInt())
            for (yy in y0..y1) for (xx in x0..x1) {
                val dx = xx + 0.5f - px
                val dy = yy + 0.5f - py
                if (dx * dx + dy * dy < rad2) out[yy * w + xx] = islCode
            }
        }
        val rc = maxOf(2f, rL * 0.16f)
        val rc2 = rc * rc
        for (y in 0 until h) {
            val dy = y + 0.5f - cy
            for (x in 0 until w) {
                val dx = x + 0.5f - cx
                if (dx * dx + dy * dy < rc2) out[y * w + x] = islCode
            }
        }
        for (i in 0 until n) if (!land[i]) out[i] = 1
    }

    /** 无水域时熔岩分割图: 石地/草地被熔岩十字/河道切开, 留陆桥. */
    private fun applyLavaDivide(
        out: IntArray, w: Int, h: Int, noise: Perlin, seed: Long, waterMask: BooleanArray,
        sym: Int, hasMountain: Boolean, secondaryName: String?,
    ) {
        val n = w * h
        val minDim = minOf(w, h)
        val rnd = Random(seed * 313L + 11L)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val land = BooleanArray(n) { !waterMask[it] }
        val (wx, wy) = warpCoords(
            w, h, noise, maxOf(10f, minDim * 0.18f),
            0.55f * maxOf(10f, minDim * 0.12f), 23.1f
        )
        val variant = if (sym != 3) {
            if (rnd.nextInt(3) < 2) "cross" else "river"
        } else {
            if (rnd.nextInt(3) < 2) "cross" else "diag"
        }
        val raw = FloatArray(n)
        if (variant == "cross") {
            val sig = minDim * (0.10f + rnd.nextFloat() * 0.05f)
            for (i in 0 until n) {
                val s1 = kotlin.math.exp(-((wy[i] - cy) / sig).let { it * it })
                val s2 = kotlin.math.exp(-((wx[i] - cx) / sig).let { it * it })
                raw[i] = maxOf(s1, s2) + 0.35f * minOf(s1, s2)
            }
        } else if (variant == "diag") {
            val sig = minDim * 0.14f
            for (i in 0 until n) {
                val d = ((wx[i] - cx) + (wy[i] - cy)) * 0.7071f
                raw[i] = kotlin.math.exp(-((d / sig) * (d / sig)))
            }
        } else {
            val sig = minDim * 0.10f
            val horizontal = rnd.nextBoolean()
            for (i in 0 until n) {
                val off = minDim * 0.12f * noise.fbm(
                    wx[i] / (minDim * 0.3f) + 3.3f, wy[i] / (minDim * 0.3f) + 5.7f,
                    2, 2.0f, 0.5f
                )
                val v = if (horizontal) (wy[i] - cy + off) / sig else (wx[i] - cx + off) / sig
                raw[i] = kotlin.math.exp(-(v * v))
            }
        }
        val sc = symAvg(raw, w, h, sym)
        val lavaFrac = 0.06f + rnd.nextFloat() * 0.08f
        val lava = selectTop(sc, land, (lavaFrac * n).roundToInt())
        // 陆桥: 中心陆桥 + 对称侧桥, 避免熔岩把地图完全切断
        val hubR = minDim * (0.08f + rnd.nextFloat() * 0.04f)
        val hubR2 = hubR * hubR
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x + 0.5f - cx
            val dy = y + 0.5f - cy
            if (dx * dx + dy * dy < hubR2) lava[y * w + x] = false
        }
        if (variant == "cross" || variant == "diag") {
            val br = minDim * 0.055f
            val br2 = br * br
            val bridges = arrayOf(
                Pair(cx + 0.25f * w, cy), Pair(cx - 0.25f * w, cy),
                Pair(cx, cy + 0.25f * h), Pair(cx, cy - 0.25f * h)
            )
            for ((bx, by) in bridges) {
                val x0 = maxOf(0, (bx - br).toInt())
                val x1 = minOf(w - 1, (bx + br).toInt())
                val y0 = maxOf(0, (by - br).toInt())
                val y1 = minOf(h - 1, (by + br).toInt())
                for (yy in y0..y1) for (xx in x0..x1) {
                    val dx = xx + 0.5f - bx
                    val dy = yy + 0.5f - by
                    if (dx * dx + dy * dy < br2) lava[yy * w + xx] = false
                }
            }
        }
        despeckle(lava, w, h)
        removeSmallComponents(lava, w, h, target = true, minSize = maxOf(4, n / 6000), fill = false)
        for (i in 0 until n) if (lava[i]) out[i] = 5
        if (hasMountain) {
            val elig = BooleanArray(n) { out[it] == 0 }
            val f = blobField(w, h, noise, maxOf(12f, minDim * 0.16f), 6.7f, sym, 2)
            val m = selectTop(f, elig, ((0.05f + rnd.nextFloat() * 0.06f) * n).roundToInt())
            removeSmallComponents(m, w, h, target = true, minSize = maxOf(4, n / 5000), fill = false)
            for (i in 0 until n) if (m[i]) out[i] = 2
        }
        if (secondaryName != null && !isLavaName(secondaryName)) {
            val elig = BooleanArray(n) { out[it] == 0 }
            val f = blobField(w, h, noise, maxOf(14f, minDim * 0.20f), 12.3f, sym, 2)
            val m = selectTop(f, elig, ((0.08f + rnd.nextFloat() * 0.08f) * n).roundToInt())
            removeSmallComponents(m, w, h, target = true, minSize = maxOf(4, n / 5000), fill = false)
            val code = if (isSandName(secondaryName)) 3 else 4
            for (i in 0 until n) if (m[i]) out[i] = code
        }
    }

    /**
     * RTS 地形生成: 按原版 Rusted Warfare 对战图的结构布局生成(不再是随机 fBm 噪声涂色):
     *  - 岛屿/大陆/群岛(海洋包围的平滑岛屿, 对称分布);
     *  - 十字水域/河道(陆桥连接四个/两个战区, 原版 Crossing/Two Sides 风格);
     *  - 湖泊(中央大湖/多处湖面, 沙地主地形=湖心岛);
     *  - 环岛(环形群岛 + 中心岛, 原版 Isle Ring 风格);
     *  - 火山/环形山(同心圈: 地面→山圈→熔岩火口→火口小岛, 原版 Volcano Crater 风格);
     *  - 熔岩分割(无水域时熔岩十字/河道 + 陆桥, 原版 Lava Divide 风格);
     * 再叠加: 沙滩(有沙地时水岸自动成沙滩带)、山地(平滑斑块)、次要地形(成片斑块)、对称公平布局.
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
        val rnd = Random(seed * 7919L + 1L)
        val noise = Perlin(seed)
        val maxDim = maxOf(w, h)
        val minDim = minOf(w, h)
        val water = plan.water
        val mountain = plan.mountain
        val secondary = plan.secondary
        val hazard = plan.hazard
        val gName = normName(plan.ground.name)
        val sName = secondary?.let { normName(it.name) }
        val hName = hazard?.let { normName(it.name) }
        val hasWater = water != null
        val hazardLava = hName == "lava"
        val secondarySand = sName == "sand"

        // 1) 选布局原型: 熔岩(有水域→火山岛, 无水域→熔岩分割); 沙地主地形→湖中岛; 其余按地图大小选原版常见布局
        val arch: String
        if (hazardLava) {
            arch = if (hasWater) "volcano" else "lava_divide"
        } else if (!hasWater) {
            arch = "land"
        } else if (gName == "sand") {
            arch = if (rnd.nextFloat() < 0.72f) "lake_oasis" else "island"
        } else {
            val r = rnd.nextFloat()
            arch = when {
                maxDim <= 130 -> when {
                    r < 0.44f -> "island"; r < 0.68f -> "cross"; r < 0.88f -> "lake"; else -> "ring"
                }
                maxDim <= 195 -> when {
                    r < 0.44f -> "island"; r < 0.61f -> "cross"; r < 0.75f -> "lake"
                    r < 0.89f -> "ring"; else -> "island"
                }
                else -> when {
                    r < 0.48f -> "island"; r < 0.64f -> "cross"; r < 0.82f -> "ring"
                    r < 0.92f -> "lake"; else -> "island"
                }
            }
        }
        // 2) 对称模式: 环岛/火山固定四向对称, 其他按地图大小随机 180°旋转/镜像/四向镜像
        val sym: Int = when {
            arch == "ring" || arch == "volcano" -> 3
            maxDim <= 130 -> if (rnd.nextBoolean()) 1 else 0
            maxDim <= 195 -> when (rnd.nextInt(4)) { 0 -> 0; 1 -> 0; 2 -> 1; else -> 3 }
            else -> if (rnd.nextInt(3) == 0) 0 else 3
        }

        // 3) 先做水域/陆地布局
        val out = IntArray(n) // 0=地面 1=水 2=山 3=沙(沙滩/火口沙圈) 4=次要地形 5=熔岩 6=第二非熔岩地形
        val waterMask: BooleanArray
        when (arch) {
            "volcano" -> {
                val land = volcanoMask(w, h, ratio, seed, noise, hasWater)
                waterMask = if (hasWater) BooleanArray(n) { !land[it] } else BooleanArray(n)
            }
            "island" -> {
                val land = islandMask(w, h, if (hasWater) ratio else 0f, seed, noise, sym)
                waterMask = if (hasWater) BooleanArray(n) { !land[it] } else BooleanArray(n)
            }
            "ring" -> {
                val land = ringMask(w, h, ratio, seed, noise)
                waterMask = BooleanArray(n) { !land[it] }
            }
            "cross" -> {
                val variant = if (sym == 3 || rnd.nextFloat() < 0.55f || maxDim > 150) "cross" else "river"
                val land = channelMask(w, h, ratio, seed, noise, sym, variant)
                waterMask = BooleanArray(n) { !land[it] }
            }
            "lake", "lake_oasis" -> {
                val land = lakeMask(w, h, ratio, seed, noise, sym, groundSand = arch == "lake_oasis")
                waterMask = BooleanArray(n) { !land[it] }
            }
            else -> { // land / lava_divide: 无水域(整块陆地)
                waterMask = BooleanArray(n)
            }
        }
        if (!hasWater) java.util.Arrays.fill(waterMask, false)
        for (i in 0 until n) if (waterMask[i]) out[i] = 1
        val landMask = BooleanArray(n) { !waterMask[it] }

        // 4) 地形细节
        if (arch == "volcano" && hazardLava) {
            applyVolcano(out, w, h, noise, seed, ratio, waterMask, mountain != null, sName)
        } else if (arch == "lava_divide" && hazardLava) {
            applyLavaDivide(out, w, h, noise, seed, waterMask, sym, mountain != null, sName)
        } else {
            // 沙滩: 沙地作为次要地形且有水域时, 沿水岸生成 2-3 格宽沙滩带(原版 Beach/Wetlands 风格)
            if (secondarySand && gName != "sand" && hasWater) {
                val thickness = if (rnd.nextBoolean()) 2 else 3
                val beach = beachMask(landMask, waterMask, w, h, thickness)
                for (i in 0 until n) if (beach[i]) out[i] = 3
            }
            // 山地: 平滑低频率斑块(占全图约 3.5%-10%; 熔岩图略高)
            if (mountain != null) {
                val elig = BooleanArray(n) { out[it] == 0 }
                val base = if (hazardLava) 0.05f + rnd.nextFloat() * 0.04f else 0.035f + rnd.nextFloat() * 0.065f
                val f = blobField(w, h, noise, maxOf(12f, minDim * 0.16f), 2.7f, sym, 2)
                val m = selectTop(f, elig, (base * n).roundToInt())
                removeSmallComponents(m, w, h, target = true, minSize = maxOf(4, n / 6000), fill = false)
                for (i in 0 until n) if (m[i]) out[i] = 2
            }
            // 次要地形(非沙地): 成片斑块; 寒冷主题占更大比例
            if (secondary != null && (!secondarySand || !hasWater)) {
                val elig = BooleanArray(n) { out[it] == 0 }
                val cold = isColdName(gName) || (sName != null && isColdName(sName))
                val frac = if (cold) 0.18f + rnd.nextFloat() * 0.16f else 0.10f + rnd.nextFloat() * 0.10f
                val f = blobField(
                    w, h, noise, maxOf(14f, minDim * 0.22f),
                    5.1f + rnd.nextFloat() * 3f, sym, 3
                )
                val m = selectTop(f, elig, (frac * n).roundToInt())
                removeSmallComponents(m, w, h, target = true, minSize = maxOf(4, n / 5000), fill = false)
                val code = if (secondarySand) 3 else 4
                for (i in 0 until n) if (m[i]) out[i] = code
            }
            // 第二非熔岩地形(大型图额外地形): 另一片斑块
            if (hazard != null && !hazardLava) {
                val elig = BooleanArray(n) { out[it] == 0 }
                val frac = 0.08f + rnd.nextFloat() * 0.08f
                val f = blobField(
                    w, h, noise, maxOf(14f, minDim * 0.23f),
                    15.7f + rnd.nextFloat() * 4f, sym, 3
                )
                val m = selectTop(f, elig, (frac * n).roundToInt())
                removeSmallComponents(m, w, h, target = true, minSize = maxOf(4, n / 5000), fill = false)
                for (i in 0 until n) if (m[i]) out[i] = 6
            }
        }

        // 5) 代码 → 中心瓦片 id
        val groundId = plan.ground.tileId
        val waterId = water?.tileId ?: groundId
        val mountainId = mountain?.tileId ?: groundId
        val secondaryId = secondary?.tileId ?: groundId
        val sandId = if (secondarySand) secondary?.tileId ?: groundId else groundId
        val hazardId = hazard?.tileId ?: groundId
        val outIds = IntArray(n)
        for (i in 0 until n) {
            outIds[i] = when (out[i]) {
                1 -> waterId
                2 -> mountainId
                3 -> sandId
                4 -> if (secondarySand) sandId else secondaryId
                5 -> hazardId
                6 -> hazardId
                else -> groundId
            }
        }
        return outIds
    }

}
