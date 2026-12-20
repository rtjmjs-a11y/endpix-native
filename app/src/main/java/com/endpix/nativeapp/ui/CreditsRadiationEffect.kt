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
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 「致谢名单」弹窗的屏幕特效: 数码相机 CMOS 传感器受核辐射 (像素风 / 扁平 / 冷峻).
 *
 * 视觉元素:
 *  - 热像素亮点: 1–3px 实心小方点, 以白色为主, 夹杂青/品红/黄/绿; 数量按屏幕面积
 *    自适应 (1080×2388 下约 120 个, 夹在 90–160); 位置固定格随机跳变 + 部分闪烁,
 *    明暗各不相同.
 *  - 读出噪点细线: 1–2px 高、长短随机的横向亮线/彩线, 偶发 (偶有成对).
 *  - 信号干扰滚动带: 很淡的半透明白/青宽横带, 缓慢向下循环移动 (alpha 约 0.03–0.06).
 *  - glitch 闪断: 每 1.5–4s 一次、持续 80–200ms; 含厚淡干扰带 + 细亮横带 +
 *    局部深色块/雪花噪点块 (避开屏幕中央面板区) + 轻微 RGB 色分离细线.
 *  - 整体每步全局 alpha 0.85–1.0 随机轻微闪烁.
 *
 * 实现要点:
 *  - 纯覆盖层 Canvas, 背景透明, 无 pointerInput/clickable, 不拦截任何点击;
 *    由调用方放在弹窗内容最上层 (Box 最后一个子项) 即可.
 *  - 预分配缓冲 + 整数哈希取随机, 绘制期不分配数组/对象; withFrameNanos 自己推帧,
 *    按 33ms 节流到约 30fps; 只在 Canvas 绘制 lambda 里读 tick 状态 → 每步只重绘,
 *    不重组; 弹窗关闭 / 离开组合时 LaunchedEffect 自动取消, 无泄漏.
 *  - 可读性优先: 不用渐变, 亮点小而稀疏且全屏均匀, 亮带/遮块透明度低, glitch 短暂.
 */
@Composable
fun CreditsRadiationEffect(modifier: Modifier = Modifier) {
    val state = remember { RadiationState() }
    // 帧计数器: 只在绘制 lambda 里读取, 状态变化只失效重绘, 不触发组合重组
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
// 1080×2388 参考屏幕面积 → 120 个热像素; 其他分辨率按面积自适应
private const val REF_AREA = 1080f * 2388f
private const val REF_HOT = 120f
private const val HOT_MIN = 90
private const val HOT_MAX = 160
// 读出噪点细线槽位数
private const val MAX_STREAK = 12
// 每个雪花噪点块内的散点尝试数
private const val SNOW_DOTS = 56

private val ColWhite = Color(0xFFFFFFFF)
private val ColCyan = Color(0xFF6EF2FF)
private val ColMagenta = Color(0xFFFF6CE6)
private val ColYellow = Color(0xFFFFE86B)
private val ColGreen = Color(0xFF7CFF8A)
private val ColGray = Color(0xFFBFC7D1)
private val ColBandWhite = Color(0xFFD9F6FF)
private val ColBandCyan = Color(0xFF9BE9FF)
private val ColRgbR = Color(0xFFFF3C4A)
private val ColRgbG = Color(0xFF38FF74)
private val ColRgbB = Color(0xFF3C7DFF)
private val ColBlack = Color(0xFF000000)

// ------------------------------ 状态与随机缓冲 ------------------------------

/**
 * 特效的全部可变状态与预分配缓冲: 在 remember 里只创建一次, 每步原地更新.
 * 热像素靠 (frame, 槽位) 整数哈希生成, 不占缓冲; 细线与 glitch 用定长数组.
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
        private set
    var globalAlpha = 1f
        private set

    // ---- 读出噪点细线 ----
    val streakX = FloatArray(MAX_STREAK)   // 0..1 屏宽位置
    val streakY = FloatArray(MAX_STREAK)   // 0..1 屏高位置
    val streakW = FloatArray(MAX_STREAK)   // 0..1 屏宽长度
    val streakA = FloatArray(MAX_STREAK)   // 基础透明度
    val streakT = IntArray(MAX_STREAK)     // 剩余存活 tick, <=0 空闲
    val streakH = IntArray(MAX_STREAK)     // 1–2 px 高
    val streakC = IntArray(MAX_STREAK)     // 0 白 / 1 青 / 2 品红

    // ---- glitch 闪断 ----
    private var nextGlitch = 1.1f          // 首次约 1.1s 后出现
    private var glitchRemain = 0f
    var glitchActive = false
        private set

    // 厚而淡的干扰带
    var gThickN = 0
    val gThickX = FloatArray(3)
    val gThickY = FloatArray(3)
    val gThickW = FloatArray(3)
    val gThickH = IntArray(3)
    val gThickA = FloatArray(3)

    // 细亮横带
    var gThinN = 0
    val gThinX = FloatArray(6)
    val gThinY = FloatArray(6)
    val gThinW = FloatArray(6)
    val gThinH = IntArray(6)
    val gThinC = IntArray(6)
    val gThinA = FloatArray(6)

    // 局部深色块
    var gDarkN = 0
    val gDarkX = FloatArray(3)
    val gDarkY = FloatArray(3)
    val gDarkW = FloatArray(3)
    val gDarkH = FloatArray(3)
    val gDarkA = FloatArray(3)

    // 雪花噪点块
    var gSnowN = 0
    val gSnowX = FloatArray(3)
    val gSnowY = FloatArray(3)
    val gSnowW = FloatArray(3)
    val gSnowH = FloatArray(3)

    // RGB 色分离细线
    var gRgbN = 0
    val gRgbX = FloatArray(4)
    val gRgbY = FloatArray(4)
    val gRgbW = FloatArray(4)
    val gRgbA = FloatArray(4)

    /** 推进一步 (dt 秒): 更新滚动带时间、全局闪烁、噪点细线与 glitch 调度. */
    fun step(dt: Float) {
        val d = dt.coerceIn(0f, 0.1f)
        time += d
        // 整体极轻微闪烁
        globalAlpha = 0.85f + nextFloat() * 0.15f

        // 读出噪点细线: 存活倒计时
        var i = 0
        while (i < MAX_STREAK) {
            if (streakT[i] > 0) streakT[i]--
            i++
        }
        // 约每 6–7 步出现一条, 少数情况成对出现 (同一行读出故障)
        if (nextFloat() < 0.15f) {
            spawnStreak()
            if (nextFloat() < 0.22f) spawnStreak()
        }

        // glitch 闪断调度: 每 1.5–4s 触发一次, 持续 80–200ms
        nextGlitch -= d
        if (glitchActive) {
            glitchRemain -= d
            if (glitchRemain <= 0f) {
                glitchActive = false
                glitchRemain = 0f
            }
        } else if (nextGlitch <= 0f) {
            startGlitch()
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
        // 长度: 多为 6%–26% 屏宽, 偶发长线 (40%–85%)
        val wf = if (nextFloat() < 0.15f) 0.40f + nextFloat() * 0.45f
        else 0.06f + nextFloat() * 0.20f
        streakW[slot] = wf
        streakX[slot] = nextFloat() * (1f - wf)
        streakY[slot] = nextFloat()
        streakH[slot] = 1 + nextInt(2)
        val c = nextFloat()
        streakC[slot] = if (c < 0.55f) 0 else if (c < 0.80f) 1 else 2
        streakA[slot] = 0.16f + nextFloat() * 0.26f
        streakT[slot] = 1 + nextInt(2)
    }

    private fun startGlitch() {
        glitchActive = true
        glitchRemain = 0.08f + nextFloat() * 0.12f
        nextGlitch = 1.5f + nextFloat() * 2.5f

        // 厚而淡的横向干扰带 1–2 条
        gThickN = 1 + nextInt(2)
        var i = 0
        while (i < gThickN) {
            gThickY[i] = nextFloat()
            gThickX[i] = if (nextFloat() < 0.5f) 0f else nextFloat() * 0.35f
            gThickW[i] = 0.55f + nextFloat() * 0.45f
            gThickH[i] = 6 + nextInt(11)          // 6–16 px
            gThickA[i] = 0.06f + nextFloat() * 0.05f
            i++
        }
        // 细亮横带 3–5 条
        gThinN = 3 + nextInt(3)
        i = 0
        while (i < gThinN) {
            gThinY[i] = nextFloat()
            val full = nextFloat() < 0.35f
            gThinW[i] = if (full) 1f else 0.22f + nextFloat() * 0.6f
            gThinX[i] = if (full) 0f else nextFloat() * (1f - gThinW[i])
            gThinH[i] = 1 + nextInt(3)            // 1–3 px
            val c = nextFloat()
            gThinC[i] = if (c < 0.55f) 0 else if (c < 0.82f) 1 else 2
            gThinA[i] = 0.20f + nextFloat() * 0.20f
            i++
        }
        // 局部深色块 1–2 个 (避开屏幕中央的致谢面板)
        gDarkN = 1 + nextInt(2)
        i = 0
        while (i < gDarkN) {
            gDarkW[i] = 0.10f + nextFloat() * 0.14f
            gDarkH[i] = 0.014f + nextFloat() * 0.030f
            gDarkX[i] = nextFloat() * (1f - gDarkW[i])
            gDarkY[i] = edgeY(gDarkH[i])
            gDarkA[i] = 0.24f + nextFloat() * 0.16f
            i++
        }
        // 雪花噪点块 1–2 个 (同样避开中央)
        gSnowN = 1 + nextInt(2)
        i = 0
        while (i < gSnowN) {
            gSnowW[i] = 0.09f + nextFloat() * 0.10f
            gSnowH[i] = 0.010f + nextFloat() * 0.018f
            gSnowX[i] = nextFloat() * (1f - gSnowW[i])
            gSnowY[i] = edgeY(gSnowH[i])
            i++
        }
        // 轻微 RGB 色分离细线 2–3 组
        gRgbN = 2 + nextInt(2)
        i = 0
        while (i < gRgbN) {
            gRgbY[i] = nextFloat()
            gRgbW[i] = 0.14f + nextFloat() * 0.22f
            gRgbX[i] = 0.02f + nextFloat() * (0.96f - gRgbW[i])
            gRgbA[i] = 0.18f + nextFloat() * 0.12f
            i++
        }
    }

    /** 深色块 / 雪花块的纵向位置: 只落在上/下边缘区域, 避开居中的致谢面板. */
    private fun edgeY(hFrac: Float): Float =
        if (nextFloat() < 0.5f) 0.05f + nextFloat() * (0.19f - hFrac * 1.4f).coerceAtLeast(0f)
        else 0.72f + nextFloat() * (0.18f - hFrac * 1.4f).coerceAtLeast(0f)
}

// ------------------------------ 绘制 ------------------------------

/** 整数哈希 → [0, 1): 零分配、按 (frame, 序号) 稳定可复现. */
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

    // 1) 缓慢下移的宽水平亮度带 (信号干扰滚动带): 很淡, 向下循环
    val bandAH = h * 0.16f
    val yA = ((s.time / 8.5f + 0.10f) % 1f) * (h + bandAH) - bandAH
    drawScrollBand(w, yA, bandAH, ColBandWhite, 0.045f * g)
    val bandBH = h * 0.065f
    val yB = ((s.time / 5.3f + 0.62f) % 1f) * (h + bandBH) - bandBH
    drawScrollBand(w, yB, bandBH, ColBandCyan, 0.055f * g)

    // 2) 热像素亮点 (均匀全屏)
    drawHotPixels(w, h, frame, g)

    // 3) 读出噪点细线
    drawStreaks(s, w, h, g)

    // 4) 偶发 glitch 闪断
    if (s.glitchActive) drawGlitch(s, w, h, frame, g)
}

/** 宽横带: 主带 + 上下台阶式淡边 (纯色矩形叠层次, 不用渐变). */
private fun DrawScope.drawScrollBand(
    w: Float, top: Float, bandH: Float, color: Color, alpha: Float,
) {
    if (alpha <= 0f || bandH <= 0f) return
    val edge = (bandH * 0.22f).coerceAtLeast(1f)
    val core = bandH - edge * 2f
    val edgeA = (alpha * 0.45f).coerceIn(0f, 1f)
    val coreA = alpha.coerceIn(0f, 1f)
    drawRect(color.copy(alpha = edgeA), Offset(0f, top), Size(w, edge))
    if (core > 0f) {
        drawRect(color.copy(alpha = coreA), Offset(0f, top + edge), Size(w, core))
    }
    drawRect(color.copy(alpha = edgeA), Offset(0f, top + edge + core), Size(w, edge))
}

private fun DrawScope.drawHotPixels(w: Float, h: Float, frame: Int, g: Float) {
    val count = ((w * h) / REF_AREA * REF_HOT).roundToInt().coerceIn(HOT_MIN, HOT_MAX)
    var i = 0
    while (i < count) {
        // 约 40% 槽位位置保持 ~5 tick(≈165ms) 再换位, 其余每 tick 换位 → 有"闪烁热像素"感
        val sticky = (i % 5) < 2
        val posFrame = if (sticky) (frame + i) / 5 else frame

        // 闪烁: 约 20% 熄灭, 约 22% 变暗, 其余正常
        val blink = hash01(frame, i * 7 + 6)
        if (blink < 0.20f) {
            i++
            continue
        }
        val dim = if (blink < 0.42f) 0.42f else 1f

        val x = floor(hash01(posFrame, i * 7 + 1) * (w - 3f))
        val y = floor(hash01(posFrame, i * 7 + 2) * (h - 3f))
        val sz = 1f + (hash01(posFrame, i * 7 + 3) * 3f).toInt().coerceAtMost(2) // 1–3px
        // 颜色: 白色为主, 夹杂青 / 品红 / 黄 / 绿
        val cr = hash01(posFrame, i * 7 + 4)
        val color = when {
            cr < 0.68f -> ColWhite
            cr < 0.79f -> ColCyan
            cr < 0.89f -> ColMagenta
            cr < 0.95f -> ColYellow
            else -> ColGreen
        }
        val baseA = 0.26f + hash01(posFrame, i * 7 + 5) * 0.58f // 0.26–0.84
        val a = (baseA * dim * g).coerceIn(0f, 0.92f)
        drawRect(color.copy(alpha = a), Offset(x, y), Size(sz, sz))
        i++
    }
}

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
            val y = floor(s.streakY[i] * (h - 2f))
            val len = (s.streakW[i] * w).coerceAtLeast(6f)
            val a = (s.streakA[i] * g).coerceIn(0f, 1f)
            drawRect(color.copy(alpha = a), Offset(x, y), Size(len, s.streakH[i].toFloat()))
        }
        i++
    }
}

private fun DrawScope.drawGlitch(
    s: RadiationState, w: Float, h: Float, frame: Int, g: Float,
) {
    // (a) 厚而淡的横向干扰带
    var i = 0
    while (i < s.gThickN) {
        val x = floor(s.gThickX[i] * w)
        val y = floor(s.gThickY[i] * (h - 16f).coerceAtLeast(0f))
        drawRect(
            ColBandWhite.copy(alpha = (s.gThickA[i] * g).coerceIn(0f, 1f)),
            Offset(x, y), Size(s.gThickW[i] * w, s.gThickH[i].toFloat())
        )
        i++
    }
    // (b) 局部深色块
    i = 0
    while (i < s.gDarkN) {
        val x = floor(s.gDarkX[i] * w)
        val y = floor(s.gDarkY[i] * h)
        drawRect(
            ColBlack.copy(alpha = (s.gDarkA[i] * g).coerceIn(0f, 1f)),
            Offset(x, y), Size(s.gDarkW[i] * w, s.gDarkH[i] * h)
        )
        i++
    }
    // (c) 雪花噪点块: 块内稀疏 1–2px 亮点, 每 tick 由哈希重排
    i = 0
    while (i < s.gSnowN) {
        val bx = floor(s.gSnowX[i] * (w - 8f).coerceAtLeast(0f))
        val by = floor(s.gSnowY[i] * (h - 8f).coerceAtLeast(0f))
        val bw = (s.gSnowW[i] * w).coerceAtLeast(1f)
        val bh = (s.gSnowH[i] * h).coerceAtLeast(1f)
        drawRect(
            ColBlack.copy(alpha = (0.10f * g).coerceIn(0f, 1f)),
            Offset(bx, by), Size(bw, bh)
        )
        val spanX = (bw - 2f).coerceAtLeast(0f)
        val spanY = (bh - 2f).coerceAtLeast(0f)
        var k = 0
        while (k < SNOW_DOTS) {
            val rx = hash01(frame * 3 + i * 97, k * 4)
            val ry = hash01(frame * 5 + i * 131, k * 4 + 1)
            val ra = hash01(frame + i * 53, k * 4 + 2)
            val rc = hash01(frame * 7 + i, k * 4 + 3)
            val color = when {
                rc < 0.55f -> ColWhite
                rc < 0.72f -> ColCyan
                rc < 0.82f -> ColMagenta
                rc < 0.92f -> ColGray
                else -> ColYellow
            }
            val ds = if (rc < 0.6f) 1f else 2f
            val a = ((0.18f + ra * 0.46f) * g).coerceIn(0f, 1f)
            drawRect(
                color.copy(alpha = a),
                Offset(bx + floor(rx * spanX), by + floor(ry * spanY)),
                Size(ds, ds)
            )
            k++
        }
        i++
    }
    // (d) 细亮横带
    i = 0
    while (i < s.gThinN) {
        val color = when (s.gThinC[i]) {
            1 -> ColCyan
            2 -> ColMagenta
            else -> ColWhite
        }
        val x = floor(s.gThinX[i] * w)
        val y = floor(s.gThinY[i] * (h - 3f).coerceAtLeast(0f))
        val a = (s.gThinA[i] * g).coerceIn(0f, 1f)
        drawRect(
            color.copy(alpha = a),
            Offset(x, y), Size(s.gThinW[i] * w, s.gThinH[i].toFloat())
        )
        i++
    }
    // (e) 轻微 RGB 色分离细线: 红/绿/蓝 1px 细线水平错开 2px
    i = 0
    while (i < s.gRgbN) {
        val x = (s.gRgbX[i] * w).coerceAtLeast(2f)
        val len = s.gRgbW[i] * w
        val y = floor(s.gRgbY[i] * (h - 2f).coerceAtLeast(0f))
        val a = (s.gRgbA[i] * g).coerceIn(0f, 1f)
        drawRect(ColRgbR.copy(alpha = a), Offset(x - 2f, y), Size(len, 1f))
        drawRect(ColRgbG.copy(alpha = a * 0.5f), Offset(x, y), Size(len, 1f))
        drawRect(ColRgbB.copy(alpha = a), Offset(x + 2f, y), Size(len, 1f))
        i++
    }
}
