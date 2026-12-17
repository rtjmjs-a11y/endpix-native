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
}
