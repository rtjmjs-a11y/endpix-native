package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 「致谢名单」弹窗的屏幕特效 v2: 数码相机 CMOS 传感器受强核辐射打坏的画面.
 * (像素风 / 扁平 / 冷峻; 不用渐变、模糊或第三方库)
 *
 * 层次 (由下到上):
 *  1. 传感器底噪: 全屏高 ISO 细颗粒, 每步 450–750 个 1px 白/灰(少量青/品红/绿/黄)方点,
 *     alpha 0.05–0.20; 约一半槽位每 tick 换位, 另一半 2–3 tick 换位; 30% 聚成缓慢
 *     游走的噪点团, 避免全屏死板均匀.
 *  2. 热像素/坏点: 160–240 个 1–4px 亮点 (白为主 + 青/品红/黄/绿/橙), alpha 0.35–0.95;
 *     约 45% 位置保持 3–6 tick 再跳变, 其余每 tick 跳变并闪烁; 每隔几帧出现 2–5 簇
 *     相邻 2–4 个亮点的小簇 (粒子击中簇).
 *  3. 辐射粒子径迹: 每 0.8–2.2s 出现 1–3 条斜向细亮线 (1–2px 宽, 15%–55% 屏宽,
 *     随机象限/偏斜角, 白/青为主, 两侧带红/蓝 RGB 错位), 存活 1–3 tick.
 *  4. 读出干扰: 一条更明显的滚动亮度带 (alpha 0.06–0.12 + 上下 2px 亮边, 8s 一轮
 *     缓慢下移); 随机 1–2px 高横向噪点细线 (偶发成对); 偶发竖向坏列竖线.
 *  5. 短促强 glitch 闪断: 每 1.5–4.5s 一次, 持续 100–260ms, 前 1–2 tick 最强后衰减:
 *     全屏轻微过曝 (白 alpha 0.05–0.10 快速衰减) + 1–3 条横向撕裂带 (8–24px 厚,
 *     只在上/下边缘区域) 伴 RGB 错开 3–6px 细线 + 1–2 个块状雪花噪点块 (8–20px
 *     方块马赛克, 避开中央面板) + 偶发 1 帧黑色闪断 (alpha 0.12–0.18) 或几条
 *     全宽细亮横线快速扫过.
 *  6. 整体闪烁: 全局 alpha 0.82–1.0 每步波动, 叠加偶发短暂亮度脉冲.
 *
 * 约束与性能:
 *  - 纯覆盖层 Canvas, 背景透明, 无 pointerInput/clickable, 永远不拦截点击;
 *    由调用方放在弹窗内容最上层 (Box 最后一个子项) 即可.
 *  - 所有随机缓冲预分配在 remember 的 [RadiationState] 里, 绘制期只读缓冲/整数哈希,
 *    不分配数组或大对象; withFrameNanos 自己推帧并按 33ms 节流到约 30fps;
 *    只在 Canvas 绘制 lambda 里读 tick 状态 → 每步只失效重绘, 不触发重组;
 *    弹窗关闭/离开组合时 LaunchedEffect 自动取消, 无泄漏.
 *  - 可读性: 深色块/雪花块/撕裂带全部避开居中致谢面板 (约 y 0.47–0.63),
 *    热像素与底噪点小且分散, 细线与斜径迹允许穿过面板, 过曝/黑闪仅 1–2 tick.
 */
@Composable
fun CreditsRadiationEffect(modifier: Modifier = Modifier) {
    val state = remember { RadiationState() }
    // 帧计数器: 只在绘制 lambda 里读取, 变化只失效重绘, 不触发组合重组
    val tick = remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        var lastStepNs = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastStepNs == 0L) lastStepNs = now - STEP_NS
                val elapsed = now - lastStepNs
                if (elapsed >= STEP_NS) {
                    lastStepNs = now
                    state.step(elapsed / 1_000_000_000f)
                    tick.intValue += 1
                }
            }
        }
    }
    Canvas(modifier.fillMaxSize()) {
        val frame = tick.intValue
        drawRadiation(state, frame)
    }
}

// ------------------------------ 常量与配色 ------------------------------

// 约 30fps: 每 33ms 推进一步并触发一次重绘
private const val STEP_NS = 33_000_000L
// 1080×2388 参考屏幕面积下的基准数量, 其他分辨率按面积自适应并夹在给定区间
private const val REF_AREA = 1080f * 2388f
private const val REF_NOISE = 600f
private const val NOISE_MIN = 450
private const val NOISE_MAX = 750
private const val REF_HOT = 200f
private const val HOT_MIN = 160
private const val HOT_MAX = 240
// 预分配槽位数
private const val MAX_CLUSTER = 6
private const val MAX_STREAK = 14
private const val MAX_VLINE = 6
private const val MAX_TRACK = 4

private val ColWhite = Color(0xFFFFFFFF)
private val ColGray = Color(0xFFBFC7D1)
private val ColCyan = Color(0xFF6EF2FF)
private val ColMagenta = Color(0xFFFF6CE6)
private val ColYellow = Color(0xFFFFE86B)
private val ColGreen = Color(0xFF7CFF8A)
private val ColOrange = Color(0xFFFFA24A)
private val ColBandWhite = Color(0xFFD9F6FF)
private val ColBandCyan = Color(0xFF9BE9FF)
private val ColRgbR = Color(0xFFFF3C4A)
private val ColRgbG = Color(0xFF38FF74)
private val ColRgbB = Color(0xFF3C7DFF)
private val ColBlack = Color(0xFF000000)

// ------------------------------ 状态与随机缓冲 ------------------------------

/**
 * 特效全部可变状态与预分配缓冲: 在 remember 里只创建一次, 每步原地更新.
 * 底噪 / 热像素 / 雪花格靠 (frame, 槽位) 整数哈希生成, 不占缓冲;
 * 热像素簇 / 噪点细线 / 坏列 / 粒子径迹 / glitch 参数用定长数组.
 */
private class RadiationState {
    // 自带 LCG, 不依赖全局 Random, 每次调用零分配
    private var seed = 0x5DEECE66DL

    private fun nextFloat(): Float {
        seed = seed * 6364136223846793005L + 1442695040888963407L
        return ((seed ushr 40) and 0xFFFFFF).toFloat() / 16777216f
    }

    private fun nextInt(bound: Int): Int {
        val v = (nextFloat() * bound).toInt()
        return if (v < bound) v else bound - 1
    }

    var time = 0f
    var globalAlpha = 1f
    private var pulseRemain = 0

    // ---- 热像素小簇 ----
    val clX = FloatArray(MAX_CLUSTER)
    val clY = FloatArray(MAX_CLUSTER)
    val clDots = IntArray(MAX_CLUSTER)
    val clHue = IntArray(MAX_CLUSTER)
    val clTtl = IntArray(MAX_CLUSTER)
    private var nextClusterIn = 2

    // ---- 横向读出噪点细线 ----
    val streakX = FloatArray(MAX_STREAK)
    val streakY = FloatArray(MAX_STREAK)
    val streakW = FloatArray(MAX_STREAK)
    val streakA = FloatArray(MAX_STREAK)
    val streakH = IntArray(MAX_STREAK)
    val streakC = IntArray(MAX_STREAK)
    val streakT = IntArray(MAX_STREAK)

    // ---- 竖向坏列 ----
    val vX = FloatArray(MAX_VLINE)
    val vY = FloatArray(MAX_VLINE)
    val vLen = FloatArray(MAX_VLINE)
    val vA = FloatArray(MAX_VLINE)
    val vW = IntArray(MAX_VLINE)
    val vHue = IntArray(MAX_VLINE)
    val vTtl = IntArray(MAX_VLINE)

    // ---- 辐射粒子径迹 ----
    val trCx = FloatArray(MAX_TRACK)
    val trCy = FloatArray(MAX_TRACK)
    val trDx = FloatArray(MAX_TRACK)
    val trDy = FloatArray(MAX_TRACK)
    val trLen = FloatArray(MAX_TRACK)
    val trA = FloatArray(MAX_TRACK)
    val trW = IntArray(MAX_TRACK)
    val trHue = IntArray(MAX_TRACK)
    val trTtl = IntArray(MAX_TRACK)
    private var nextTrackIn = 0.55f

    // ---- glitch 闪断 ----
    private var nextGlitch = 1.1f
    private var glitchRemain = 0f
    var glitchActive = false
    var glitchTick = 0
    var glitchOverA = 0f
    var glitchBlack = false
    var glitchBlackA = 0f
    var glitchSweep = false
    var glitchSweepY = 0f
    var glitchSweepGap = 0f
    var glitchSweepStep = 0f

    // 撕裂/干扰带 (横向)
    var gTearN = 0
    val gTearX = FloatArray(3)
    val gTearY = FloatArray(3)
    val gTearW = FloatArray(3)
    val gTearH = IntArray(3)
    val gTearA = FloatArray(3)
    val gTearShift = FloatArray(3)
    val gTearHue = IntArray(3)
    val gTearEdge = IntArray(3)

    // 块状雪花噪点块
    var gSnowN = 0
    val gSnowX = FloatArray(2)
    val gSnowY = FloatArray(2)
    val gSnowCell = IntArray(2)
    val gSnowCols = IntArray(2)
    val gSnowRows = IntArray(2)

    /** 推进一步 (dt 秒): 更新全局闪烁、各事件槽位与 glitch 调度. */
    fun step(dt: Float) {
        val d = dt.coerceIn(0f, 0.1f)
        time += d

        // 整体闪烁: 0.82–1.0 随机波动 + 偶发短暂亮度脉冲
        if (pulseRemain > 0) {
            pulseRemain--
        } else if (nextFloat() < 0.045f) {
            pulseRemain = 2
        }
        val base = 0.82f + nextFloat() * 0.18f
        globalAlpha = (if (pulseRemain > 0) base * 1.07f else base).coerceAtMost(1f)

        // ---- 热像素簇: 每 3–6 tick 来一波 2–5 簇 ----
        var i = 0
        while (i < MAX_CLUSTER) {
            if (clTtl[i] > 0) clTtl[i]--
            i++
        }
        nextClusterIn--
        if (nextClusterIn <= 0) {
            spawnClusters()
            nextClusterIn = 3 + nextInt(4)
        }

        // ---- 横向读出噪点细线 ----
        i = 0
        while (i < MAX_STREAK) {
            if (streakT[i] > 0) streakT[i]--
            i++
        }
        if (nextFloat() < 0.18f) {
            spawnStreak()
            if (nextFloat() < 0.25f) spawnStreak()
        }

        // ---- 竖向坏列 ----
        i = 0
        while (i < MAX_VLINE) {
            if (vTtl[i] > 0) vTtl[i]--
            i++
        }
        if (nextFloat() < 0.035f) spawnVLine()

        // ---- 辐射粒子径迹: 每 0.8–2.2s 一批 1–3 条 ----
        i = 0
        while (i < MAX_TRACK) {
            if (trTtl[i] > 0) trTtl[i]--
            i++
        }
        nextTrackIn -= d
        if (nextTrackIn <= 0f) {
            var n = 1 + nextInt(3)
            while (n > 0) {
                spawnTrack()
                n--
            }
            nextTrackIn = 0.8f + nextFloat() * 1.4f
        }

        // ---- glitch 闪断: 每 1.5–4.5s 一次, 持续 100–260ms ----
        nextGlitch -= d
        if (glitchActive) {
            glitchRemain -= d
            if (glitchRemain <= 0f) {
                glitchActive = false
                glitchRemain = 0f
                glitchTick = 0
            } else {
                glitchTick++
            }
        } else if (nextGlitch <= 0f) {
            startGlitch()
            nextGlitch = 1.5f + nextFloat() * 3.0f
        }
    }

    private fun spawnClusters() {
        val want = 2 + nextInt(4) // 2–5 簇
        var spawned = 0
        var slot = 0
        while (slot < MAX_CLUSTER && spawned < want) {
            if (clTtl[slot] <= 0) {
                clX[slot] = 0.04f + nextFloat() * 0.92f
                clY[slot] = 0.04f + nextFloat() * 0.92f
                clDots[slot] = 2 + nextInt(3) // 2–4 个相邻亮点
                clHue[slot] = nextInt(4)
                clTtl[slot] = 2 + nextInt(3)  // 存活 2–4 tick
                spawned++
            }
            slot++
        }
    }

    private fun spawnStreak() {
        var slot = -1
        var k = 0
        while (k < MAX_STREAK) {
            if (streakT[k] <= 0) {
                slot = k
                break
            }
            k++
        }
        if (slot < 0) return
        // 长度: 多为 5%–28% 屏宽, 偶发长线 (35%–85%)
        val wf = if (nextFloat() < 0.15f) 0.35f + nextFloat() * 0.50f
        else 0.05f + nextFloat() * 0.23f
        streakW[slot] = wf
        streakX[slot] = nextFloat() * (1f - wf)
        streakY[slot] = nextFloat()
        streakH[slot] = 1 + nextInt(2)
        val c = nextFloat()
        streakC[slot] = if (c < 0.55f) 0 else if (c < 0.80f) 1 else 2
        streakA[slot] = 0.18f + nextFloat() * 0.24f
        streakT[slot] = 1 + nextInt(2)
    }

    private fun spawnVLine() {
        var slot = -1
        var k = 0
        while (k < MAX_VLINE) {
            if (vTtl[k] <= 0) {
                slot = k
                break
            }
            k++
        }
        if (slot < 0) return
        // 随机长度: 多短, 偶发长坏列
        val len = if (nextFloat() < 0.20f) 0.35f + nextFloat() * 0.35f
        else 0.08f + nextFloat() * 0.28f
        vLen[slot] = len
        vX[slot] = nextFloat()
        vY[slot] = nextFloat() * (1f - len)
        vW[slot] = 1 + nextInt(2)
        val c = nextFloat()
        vHue[slot] = if (c < 0.45f) 0 else if (c < 0.70f) 1 else if (c < 0.88f) 2 else 3
        vA[slot] = 0.10f + nextFloat() * 0.12f
        vTtl[slot] = 2 + nextInt(4) // 存活 2–5 tick
    }

    private fun spawnTrack() {
        var slot = -1
        var k = 0
        while (k < MAX_TRACK) {
            if (trTtl[k] <= 0) {
                slot = k
                break
            }
            k++
        }
        if (slot < 0) return
        // 斜向: 20°–77°, 四象限随机
        val ang = 0.35f + nextFloat() * 1.0f
        val sx = if (nextFloat() < 0.5f) -1f else 1f
        val sy = if (nextFloat() < 0.5f) -1f else 1f
        trDx[slot] = cos(ang) * sx
        trDy[slot] = sin(ang) * sy
        trCx[slot] = 0.12f + nextFloat() * 0.76f
        trCy[slot] = 0.10f + nextFloat() * 0.80f
        trLen[slot] = 0.15f + nextFloat() * 0.40f // 15%–55% 屏宽
        trW[slot] = 1 + nextInt(2)
        trHue[slot] = if (nextFloat() < 0.35f) 1 else 0 // 白为主, 少量青
        trA[slot] = 0.55f + nextFloat() * 0.34f
        trTtl[slot] = 1 + nextInt(3) // 存活 1–3 tick
    }

    private fun startGlitch() {
        glitchActive = true
        glitchTick = 0
        glitchRemain = 0.10f + nextFloat() * 0.16f          // 100–260ms
        glitchOverA = 0.06f + nextFloat() * 0.04f           // 过曝 0.06–0.10
        glitchBlack = nextFloat() < 0.30f                   // 偶发 1 帧黑闪
        glitchBlackA = 0.12f + nextFloat() * 0.06f          // 黑闪 0.12–0.18
        glitchSweep = nextFloat() < 0.45f                   // 偶发全宽亮线扫过
        glitchSweepY = nextFloat()
        glitchSweepGap = 0.025f + nextFloat() * 0.05f
        glitchSweepStep = 0.05f + nextFloat() * 0.06f

        // 撕裂/干扰带 1–3 条 (只放在上/下边缘, 避开居中面板)
        gTearN = 1 + nextInt(3)
        var i = 0
        while (i < gTearN) {
            gTearY[i] = safeY()
            val x = if (nextFloat() < 0.45f) 0f else nextFloat() * 0.35f
            gTearX[i] = x
            gTearW[i] = if (x == 0f) 1f else (0.55f + nextFloat() * 0.45f).coerceAtMost(1f - x)
            gTearH[i] = 8 + nextInt(17)                     // 8–24 px 厚
            gTearA[i] = 0.08f + nextFloat() * 0.08f         // 0.08–0.16
            gTearShift[i] = 3f + nextFloat() * 3f           // RGB 错开 3–6 px
            gTearHue[i] = if (nextFloat() < 0.5f) 0 else 1
            gTearEdge[i] = nextInt(2)
            i++
        }
        // 块状雪花噪点块 1–2 个 (8–20px 方块马赛克; 避开中央面板)
        gSnowN = 1 + nextInt(2)
        i = 0
        while (i < gSnowN) {
            gSnowX[i] = nextFloat()
            gSnowY[i] = safeY()
            gSnowCell[i] = 8 + nextInt(13)                  // 8–20 px 方块
            gSnowCols[i] = 10 + nextInt(6)                  // 10–15 列
            gSnowRows[i] = 3 + nextInt(3)                   // 3–5 行
            i++
        }
    }

    /** 深色块 / 雪花块 / 撕裂带的纵向位置: 只在上缘(0.03–0.33)或下缘(0.68–0.93), 避开居中面板. */
    private fun safeY(): Float =
        if (nextFloat() < 0.5f) 0.03f + nextFloat() * 0.30f
        else 0.68f + nextFloat() * 0.25f
}

// ------------------------------ 绘制入口 ------------------------------

/** 整数哈希 → [0, 1): 零分配, 按 (frame, 序号) 稳定可复现. */
private fun hash01(a: Int, b: Int): Float {
    var h = a * 374761393 + b * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    h = h xor (h ushr 16)
    return (h and 0x7FFFFFFF) / 2147483648f
}

private fun DrawScope.drawRadiation(s: RadiationState, frame: Int) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val g = s.globalAlpha

    // 1) 滚动亮度带 (读出干扰)
    drawScrollBand(s, w, h, g)
    // 2) 传感器底噪 (高 ISO 细颗粒)
    drawSensorGrain(w, h, frame, g)
    // 3) 热像素/坏点 + 粒子击中簇
    drawHotPixels(w, h, frame, g)
    drawClusters(s, w, h, frame, g)
    // 4) 读出干扰: 横向噪点细线 + 竖向坏列
    drawStreaks(s, w, h, g)
    drawVColumns(s, w, h, g)
    // 5) 辐射粒子径迹 (斜向细亮线)
    drawTracks(s, w, h, g)
    // 6) 短促强 glitch 闪断
    if (s.glitchActive) drawGlitch(s, w, h, frame, g)
}

// ------------------------------ 各层绘制 ------------------------------

/** 滚动亮度带: 8s 一轮缓慢下移; 主体 alpha 0.06–0.12, 上下 2px 亮边. */
private fun DrawScope.drawScrollBand(s: RadiationState, w: Float, h: Float, g: Float) {
    val bandH = h * 0.15f
    val top = ((s.time / 8.0f + 0.08f) % 1f) * (h + bandH) - bandH
    val bodyA = (0.085f * g).coerceIn(0f, 1f)
    drawRect(ColBandWhite.copy(alpha = bodyA), Offset(0f, top), Size(w, bandH))
    val edgeA = (0.28f * g).coerceIn(0f, 1f)
    drawRect(ColBandCyan.copy(alpha = edgeA), Offset(0f, top), Size(w, 2f))
    drawRect(ColBandCyan.copy(alpha = edgeA), Offset(0f, top + bandH - 2f), Size(w, 2f))
}

/** 传感器底噪: 450–750 个 1px 方点; 一半槽位每 tick 换位, 另一半 2–3 tick 换位. */
private fun DrawScope.drawSensorGrain(w: Float, h: Float, frame: Int, g: Float) {
    val count = ((w * h) / REF_AREA * REF_NOISE).roundToInt().coerceIn(NOISE_MIN, NOISE_MAX)
    val patchFrame = frame / 4
    var i = 0
    while (i < count) {
        val posFrame = when {
            (i and 1) == 0 -> frame
            (i and 3) == 1 -> (frame + (i shr 1)) / 2
            else -> (frame + (i shr 1)) / 3
        }
        var xf: Float
        var yf: Float
        if (hash01(i, 9001) < 0.30f) {
            // 30% 聚成 5 团缓慢游走的噪点团, 避免全屏死板均匀
            val patch = i % 5
            val af = (patchFrame + patch * 2) / 4
            val ax = hash01(af, 700 + patch * 2)
            val ay = hash01(af, 701 + patch * 2)
            xf = ax + (hash01(posFrame, i * 5 + 1) - 0.5f) * 0.26f
            yf = ay + (hash01(posFrame, i * 5 + 2) - 0.5f) * 0.11f
            if (xf < 0f) xf = 0f else if (xf > 1f) xf = 1f
            if (yf < 0f) yf = 0f else if (yf > 1f) yf = 1f
        } else {
            xf = hash01(posFrame, i * 5 + 1)
            yf = hash01(posFrame, i * 5 + 2)
        }
        val a = (0.05f + hash01(posFrame, i * 5 + 3) * 0.15f) * g
        val cr = hash01(posFrame, i * 5 + 4)
        val color = when {
            cr < 0.46f -> ColWhite
            cr < 0.64f -> ColGray
            cr < 0.77f -> ColCyan
            cr < 0.87f -> ColMagenta
            cr < 0.94f -> ColGreen
            else -> ColYellow
        }
        drawRect(
            color.copy(alpha = a.coerceIn(0f, 1f)),
            Offset(floor(xf * (w - 1f)), floor(yf * (h - 1f))),
            Size(1f, 1f)
        )
        i++
    }
}

/** 热像素/坏点: 160–240 个 1–4px 亮点, alpha 0.35–0.95, 部分持续数帧后跳变. */
private fun DrawScope.drawHotPixels(w: Float, h: Float, frame: Int, g: Float) {
    val count = ((w * h) / REF_AREA * REF_HOT).roundToInt().coerceIn(HOT_MIN, HOT_MAX)
    var i = 0
    while (i < count) {
        // 约 45% 槽位位置保持 3–6 tick 再跳变, 其余每 tick 换位
        val posFrame = if ((i % 9) < 4) {
            val life = 3 + (i % 4)
            (frame + i * 3) / life
        } else frame
        val blink = hash01(frame, i * 9 + 8)
        if (blink < 0.12f) {
            i++
            continue
        }
        val dim = if (blink < 0.30f) 0.55f else 1f
        val x = floor(hash01(posFrame, i * 9 + 1) * (w - 4f))
        val y = floor(hash01(posFrame, i * 9 + 2) * (h - 4f))
        val sz = 1f + (hash01(posFrame, i * 9 + 3) * 4f).toInt().coerceAtMost(3) // 1–4px
        val cr = hash01(posFrame, i * 9 + 4)
        val color = when {
            cr < 0.58f -> ColWhite
            cr < 0.72f -> ColCyan
            cr < 0.82f -> ColMagenta
            cr < 0.89f -> ColYellow
            cr < 0.95f -> ColGreen
            else -> ColOrange
        }
        val baseA = 0.35f + hash01(posFrame, i * 9 + 5) * 0.60f // 0.35–0.95
        val a = (baseA * dim * g).coerceIn(0f, 0.95f)
        drawRect(color.copy(alpha = a), Offset(x, y), Size(sz, sz))
        i++
    }
}

/** 粒子击中产生的小簇: 2–4 个相邻 2–4px 亮点, 存活 2–4 tick. */
private fun DrawScope.drawClusters(s: RadiationState, w: Float, h: Float, frame: Int, g: Float) {
    var c = 0
    while (c < MAX_CLUSTER) {
        if (s.clTtl[c] > 0) {
            val cx = s.clX[c] * w
            val cy = s.clY[c] * h
            val dots = s.clDots[c]
            val hue = s.clHue[c]
            val posSeed = ((frame + c) / 2) * 11 + c * 97
            val aSeed = frame * 7 + c * 53
            var d = 0
            while (d < dots) {
                val ox = (hash01(posSeed, d * 5) - 0.5f) * 22f
                val oy = (hash01(posSeed, d * 5 + 1) - 0.5f) * 22f
                val sz = 2f + (hash01(posSeed, d * 5 + 2) * 3f).toInt().coerceAtMost(2) // 2–4px
                val cr = hash01(posSeed, d * 5 + 3)
                val color = when {
                    hue == 0 && cr < 0.55f -> ColWhite
                    hue == 1 && cr < 0.55f -> ColCyan
                    hue == 2 && cr < 0.55f -> ColYellow
                    cr < 0.32f -> ColWhite
                    cr < 0.52f -> ColCyan
                    cr < 0.68f -> ColYellow
                    cr < 0.82f -> ColMagenta
                    cr < 0.93f -> ColGreen
                    else -> ColOrange
                }
                val a = ((0.62f + hash01(aSeed, d * 5 + 4) * 0.33f) * g).coerceIn(0f, 0.96f)
                val px = floor((cx + ox).coerceIn(0f, (w - 4f).coerceAtLeast(0f)))
                val py = floor((cy + oy).coerceIn(0f, (h - 4f).coerceAtLeast(0f)))
                drawRect(color.copy(alpha = a), Offset(px, py), Size(sz, sz))
                d++
            }
        }
        c++
    }
}

/** 横向读出噪点细线 (1–2px 高). */
private fun DrawScope.drawStreaks(s: RadiationState, w: Float, h: Float, g: Float) {
    var i = 0
    while (i < MAX_STREAK) {
        if (s.streakT[i] > 0) {
            val color = when (s.streakC[i]) {
                1 -> ColCyan
                2 -> ColMagenta
                else -> ColWhite
            }
            val x = floor(s.streakX[i] * w)
            val y = floor(s.streakY[i] * (h - 2f).coerceAtLeast(0f))
            val len = (s.streakW[i] * w).coerceAtLeast(6f)
            val a = (s.streakA[i] * g).coerceIn(0f, 1f)
            drawRect(color.copy(alpha = a), Offset(x, y), Size(len, s.streakH[i].toFloat()))
        }
        i++
    }
}

/** 偶发竖向坏列 (1–2px 宽, 随机长度). */
private fun DrawScope.drawVColumns(s: RadiationState, w: Float, h: Float, g: Float) {
    var i = 0
    while (i < MAX_VLINE) {
        if (s.vTtl[i] > 0) {
            val color = when (s.vHue[i]) {
                1 -> ColCyan
                2 -> ColMagenta
                3 -> ColGreen
                else -> ColWhite
            }
            val x = floor(s.vX[i] * (w - 2f).coerceAtLeast(0f))
            val y = floor(s.vY[i] * h)
            val len = (s.vLen[i] * h).coerceAtLeast(8f)
            val a = (s.vA[i] * g).coerceIn(0f, 1f)
            drawRect(color.copy(alpha = a), Offset(x, y), Size(s.vW[i].toFloat(), len))
        }
        i++
    }
}

/** 辐射粒子径迹: 斜向细亮线, 两侧带红/蓝 RGB 错位. */
private fun DrawScope.drawTracks(s: RadiationState, w: Float, h: Float, g: Float) {
    var i = 0
    while (i < MAX_TRACK) {
        if (s.trTtl[i] > 0) {
            val lenPx = s.trLen[i] * w
            val dx = s.trDx[i]
            val dy = s.trDy[i]
            val cx = s.trCx[i] * w
            val cy = s.trCy[i] * h
            val hx = dx * lenPx * 0.5f
            val hy = dy * lenPx * 0.5f
            val x0 = cx - hx
            val y0 = cy - hy
            val x1 = cx + hx
            val y1 = cy + hy
            val sw = s.trW[i].toFloat()
            val a = (s.trA[i] * g).coerceIn(0f, 1f)
            // 垂直方向错位 ~1.6px 的红/蓝边
            val px = -dy * 1.6f
            val py = dx * 1.6f
            drawLine(
                ColRgbR.copy(alpha = (a * 0.40f).coerceIn(0f, 1f)),
                Offset(x0 + px, y0 + py), Offset(x1 + px, y1 + py), strokeWidth = sw
            )
            drawLine(
                ColRgbB.copy(alpha = (a * 0.40f).coerceIn(0f, 1f)),
                Offset(x0 - px, y0 - py), Offset(x1 - px, y1 - py), strokeWidth = sw
            )
            val color = if (s.trHue[i] == 1) ColCyan else ColWhite
            // 略宽一层淡光 + 1–2px 亮芯
            drawLine(
                color.copy(alpha = (a * 0.22f).coerceIn(0f, 1f)),
                Offset(x0, y0), Offset(x1, y1), strokeWidth = sw + 2f
            )
            drawLine(color.copy(alpha = a), Offset(x0, y0), Offset(x1, y1), strokeWidth = sw)
        }
        i++
    }
}

/** 短促强 glitch 闪断: 过曝 / 撕裂带 + RGB / 块状雪花 / 黑闪 / 全宽亮线扫过. */
private fun DrawScope.drawGlitch(
    s: RadiationState, w: Float, h: Float, frame: Int, g: Float,
) {
    val k = s.glitchTick
    // 前 1–2 tick 最强, 之后衰减
    val f = when {
        k <= 0 -> 1f
        k == 1 -> 0.72f
        k == 2 -> 0.45f
        else -> 0.22f
    }

    // (a) 全屏瞬间轻微过曝 (首 tick 最强, 次 tick 余辉; 黑闪 tick 让位给黑闪)
    if (!(s.glitchBlack && k == 1)) {
        val over = when {
            k <= 0 -> 1f
            k == 1 -> 0.38f
            else -> 0f
        }
        if (over > 0f) {
            drawRect(
                ColWhite.copy(alpha = (s.glitchOverA * over * g).coerceIn(0f, 1f)),
                Offset(0f, 0f), Size(w, h)
            )
        }
    }

    // (b) 1–3 条横向撕裂/干扰带 + 红/绿/蓝错开 3–6px 细线
    var i = 0
    while (i < s.gTearN) {
        val x = floor(s.gTearX[i] * w)
        val len = s.gTearW[i] * w
        val y = floor(s.gTearY[i] * h)
        val bh = s.gTearH[i].toFloat()
        val a = (s.gTearA[i] * f * g).coerceIn(0f, 1f)
        val bandColor = if (s.gTearHue[i] == 1) ColBandCyan else ColBandWhite
        drawRect(bandColor.copy(alpha = a), Offset(x, y), Size(len, bh))
        val shift = s.gTearShift[i]
        val ra = (0.30f * f * g).coerceIn(0f, 1f)
        val ey = if ((s.gTearEdge[i] and 1) == 0) y else y + bh - 2f
        drawRect(ColRgbR.copy(alpha = ra), Offset((x - shift).coerceAtLeast(0f), ey), Size(len, 2f))
        drawRect(ColRgbG.copy(alpha = (ra * 0.5f).coerceIn(0f, 1f)), Offset(x, ey), Size(len, 2f))
        drawRect(ColRgbB.copy(alpha = ra), Offset(x + shift, ey), Size(len, 2f))
        i++
    }

    // (c) 1–2 个块状雪花噪点块 (8–20px 方块马赛克, 每 tick 重排)
    i = 0
    while (i < s.gSnowN) {
        val cols = s.gSnowCols[i]
        val rows = s.gSnowRows[i]
        val cell = s.gSnowCell[i].toFloat()
        val bw = cols * cell
        val bh = rows * cell
        val bx = (s.gSnowX[i] * (w - bw).coerceAtLeast(0f)).coerceIn(0f, (w - bw).coerceAtLeast(0f))
        val by = (s.gSnowY[i] * h).coerceIn(0f, (h - bh).coerceAtLeast(0f))
        val seed = frame * 17 + i * 101
        var r = 0
        while (r < rows) {
            var c = 0
            while (c < cols) {
                val idx = r * cols + c
                val h0 = hash01(seed, idx * 3)
                if (h0 < 0.72f) {
                    val h1 = hash01(seed + 7, idx * 3 + 1)
                    val h2 = hash01(seed + 13, idx * 3 + 2)
                    val color = when {
                        h2 < 0.50f -> ColWhite
                        h2 < 0.68f -> ColGray
                        h2 < 0.80f -> ColCyan
                        h2 < 0.88f -> ColMagenta
                        h2 < 0.94f -> ColYellow
                        else -> ColBlack
                    }
                    val ca = if (color == ColBlack) 0.32f + h1 * 0.16f else 0.22f + h1 * 0.52f
                    drawRect(
                        color.copy(alpha = (ca * f * g).coerceIn(0f, 1f)),
                        Offset(bx + c * cell, by + r * cell), Size(cell, cell)
                    )
                }
                c++
            }
            r++
        }
        i++
    }

    // (d) 偶发 1 帧黑色闪断 (alpha 0.12–0.18)
    if (s.glitchBlack && k == 1) {
        drawRect(
            ColBlack.copy(alpha = (s.glitchBlackA * g).coerceIn(0f, 1f)),
            Offset(0f, 0f), Size(w, h)
        )
    }

    // (e) 偶发几条全宽细亮横线快速扫过
    if (s.glitchSweep && k <= 2) {
        val sa = (0.40f * f * g).coerceIn(0f, 1f)
        var j = 0
        while (j < 3) {
            val yf = (s.glitchSweepY + j * s.glitchSweepGap + k * s.glitchSweepStep) % 1f
            val yy = floor(yf * (h - 2f).coerceAtLeast(0f))
            val color = if (j == 1) ColCyan else ColWhite
            drawRect(color.copy(alpha = sa), Offset(0f, yy), Size(w, if (j == 0) 2f else 1f))
            j++
        }
    }
}
