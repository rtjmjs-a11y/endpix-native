package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

// ===== 抽屉「渐变」页: 多色标 + 类型/角度 + 色阶/抖动 + 预设, 改一项立刻预览 =====
// 原生接口: SelOps.gradient(type, angleDeg, steps, dither, colors, positions, commit)
//   type 0=线性 1=径向 2=角度 3=菱形; steps 0/1=平滑 >=2=色阶; dither 0 无 /1 棋盘 /2 2×2 /3 4×4 /4 8×8

private const val GRAD_MIN_STOPS = 2
private const val GRAD_MAX_STOPS = 5

/** 单个色标: pos=0..1 位置, color=ARGB(始终强制不透明). */
private data class GradStop(val pos: Float, val color: Int)

private class GradPreset(val label: String, val colors: IntArray, val positions: FloatArray)

/** 强制不透明: 渐变只按色标颜色铺满选区, 半透明色标没有意义. */
private fun gradOpaque(c: Int): Int = (c and 0x00FFFFFF) or 0xFF000000.toInt()

private fun gradHex(c: Int): String = String.format(
    "#%02X%02X%02X", (c shr 16) and 255, (c shr 8) and 255, c and 255
)

/** 与原生同款递归 Bayer 阈值(0..1). */
private fun gradBayerThreshold(x: Int, y: Int, n: Int): Float {
    var v = 0
    var size = 2
    while (size <= n) {
        val half = size shr 1
        val xb = (x and half) != 0
        val yb = (y and half) != 0
        val q = if (xb) (if (yb) 1 else 2) else (if (yb) 3 else 0)
        v = v * 4 + q
        size = size shl 1
    }
    return (v + 0.5f) / (n * n).toFloat()
}

private fun gradDitherThreshold(mode: Int, x: Int, y: Int): Float = when (mode) {
    1 -> if (((x + y) and 1) != 0) 0.75f else 0.25f
    2 -> gradBayerThreshold(x, y, 2)
    3 -> gradBayerThreshold(x, y, 4)
    4 -> gradBayerThreshold(x, y, 8)
    else -> 0f
}

/** 与原生一致的色阶 + 有序抖动量化, 返回量化后的 t. */
private fun gradQuantize(t: Float, steps: Int, dither: Int, x: Int, y: Int): Float {
    if (steps < 2) return t
    val f = t.coerceIn(0f, 0.999999f) * steps
    var band = f.toInt()
    val frac = f - band
    if (dither > 0 && frac > 0f && frac > gradDitherThreshold(dither, x, y)) band++
    band = band.coerceIn(0, steps - 1)
    return (band + 0.5f) / steps
}

private fun gradLerp(a: Int, b: Int, u: Float): Int {
    val uu = u.coerceIn(0f, 1f)
    fun ch(s: Int): Int {
        val x = (a shr s) and 255
        val y = (b shr s) and 255
        return (x + (y - x) * uu).roundToInt().coerceIn(0, 255)
    }
    return 0xFF000000.toInt() or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** 按位置升序的色标上取色(首尾之外钳制到首/尾色), 与原生 sample 一致. */
private fun gradSampleSorted(sorted: List<GradStop>, t: Float): Int {
    if (sorted.isEmpty()) return 0xFF000000.toInt()
    if (t <= sorted.first().pos) return gradOpaque(sorted.first().color)
    if (t >= sorted.last().pos) return gradOpaque(sorted.last().color)
    var k = 0
    for (i in 0 until sorted.size - 1) {
        if (t >= sorted[i].pos && t <= sorted[i + 1].pos) { k = i; break }
    }
    val a = sorted[k]
    val b = sorted[k + 1]
    val u = if (b.pos > a.pos) (t - a.pos) / (b.pos - a.pos) else 1f
    return gradLerp(a.color, b.color, u)
}

/** 默认色标: 画笔色 → 深色(画笔偏亮时) / 白色(画笔偏暗时). */
private fun gradDefaultStops(brush: Int): List<GradStop> {
    val c = gradOpaque(brush)
    val lum = (0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) +
            0.114f * (c and 255)) / 255f
    val end = if (lum < 0.45f) 0xFFFFFFFF.toInt() else 0xFF14181F.toInt()
    return listOf(GradStop(0f, c), GradStop(1f, end))
}

private fun gradTypeLabel(type: Int): String = when (type) {
    0 -> i18n("线性", "Linear", "Linier", "Линейный")
    1 -> i18n("径向", "Radial", "Radial", "Радиальный")
    2 -> i18n("角度", "Angular", "Sudut", "Конусный")
    else -> i18n("菱形", "Diamond", "Belah", "Ромб")
}

private fun gradPresets(): List<GradPreset> = listOf(
    GradPreset(
        i18n("日落", "Sunset", "Senja", "Закат"),
        intArrayOf(0xFFFF6A3D.toInt(), 0xFFFFC46B.toInt(), 0xFF8E3A7E.toInt()),
        floatArrayOf(0f, 0.5f, 1f)
    ),
    GradPreset(
        i18n("海洋", "Ocean", "Samudra", "Океан"),
        intArrayOf(0xFF0B2A6F.toInt(), 0xFF1E88E5.toInt(), 0xFF7FE7FF.toInt()),
        floatArrayOf(0f, 0.55f, 1f)
    ),
    GradPreset(
        i18n("火焰", "Fire", "Api", "Огонь"),
        intArrayOf(0xFF2A0808.toInt(), 0xFFD8321E.toInt(), 0xFFFF9A1F.toInt(), 0xFFFFF2A8.toInt()),
        floatArrayOf(0f, 0.4f, 0.75f, 1f)
    ),
    GradPreset(
        i18n("森林", "Forest", "Hutan", "Лес"),
        intArrayOf(0xFF0B2E13.toInt(), 0xFF2E7D32.toInt(), 0xFFA8E063.toInt()),
        floatArrayOf(0f, 0.5f, 1f)
    ),
    GradPreset(
        i18n("冰霜", "Frost", "Es", "Мороз"),
        intArrayOf(0xFFEAF6FF.toInt(), 0xFF7CC8F8.toInt(), 0xFF2A6FB0.toInt()),
        floatArrayOf(0f, 0.5f, 1f)
    ),
    GradPreset(
        i18n("灰阶", "Gray", "Abu", "Серый"),
        intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt()),
        floatArrayOf(0f, 1f)
    ),
)

@Composable
internal fun GradientTab(brushColor: Int) {
    val stops = remember { gradDefaultStops(brushColor).toMutableStateList() }
    var sel by remember { mutableIntStateOf(0) }
    var type by remember { mutableIntStateOf(0) }
    var angle by remember { mutableFloatStateOf(0f) }
    var steps by remember { mutableIntStateOf(0) }
    var dither by remember { mutableIntStateOf(0) }
    var presetOn by remember { mutableIntStateOf(-1) }
    var hsvOpen by remember { mutableStateOf(false) }
    var hsvIdx by remember { mutableIntStateOf(0) }
    var hsvBefore by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf("") }

    val presets = gradPresets()
    val idx = sel.coerceIn(0, (stops.size - 1).coerceAtLeast(0))
    val cur = stops[idx]

    fun push(commit: Boolean = false) {
        val sorted = stops.sortedBy { it.pos }
        val cols = IntArray(sorted.size) { gradOpaque(sorted[it].color) }
        val pos = FloatArray(sorted.size) { sorted[it].pos.coerceIn(0f, 1f) }
        SelOps.gradient?.invoke(type, angle, steps, dither, cols, pos, commit)
        if (!commit) SelDrawer.dirty = true
    }

    fun moveStop(i: Int, p: Float) {
        if (i !in stops.indices) return
        val np = p.coerceIn(0f, 1f)
        if (abs(stops[i].pos - np) < 0.001f) return
        stops[i] = stops[i].copy(pos = np)
        presetOn = -1
        push()
    }

    fun addStopAt(p: Float): Int {
        if (stops.size >= GRAD_MAX_STOPS) return -1
        val np = p.coerceIn(0f, 1f)
        stops.add(GradStop(np, gradSampleSorted(stops.sortedBy { it.pos }, np)))
        val i = stops.size - 1
        sel = i
        presetOn = -1
        push()
        return i
    }

    /** 「+ 色标」: 插在当前色标和最近邻之间, 颜色取插值. */
    fun addStopMid(): Int {
        val p0 = stops[idx].pos
        val other = stops.filterIndexed { k, s -> k != idx }.minByOrNull { abs(it.pos - p0) }
        var p = if (other != null) (p0 + other.pos) / 2f else p0
        if (abs(p - p0) < 0.02f) p = if (p0 < 0.5f) p0 + 0.1f else p0 - 0.1f
        return addStopAt(p)
    }

    fun removeSel() {
        if (stops.size <= GRAD_MIN_STOPS) return
        stops.removeAt(idx)
        sel = (idx - 1).coerceAtLeast(0)
        presetOn = -1
        push()
    }

    fun applyPreset(pi: Int) {
        val p = presets.getOrNull(pi) ?: return
        stops.clear()
        val n = p.colors.size
        for (k in 0 until n) {
            val pp = if (k < p.positions.size) p.positions[k]
                     else k.toFloat() / (n - 1).coerceAtLeast(1)
            stops.add(GradStop(pp.coerceIn(0f, 1f), gradOpaque(p.colors[k])))
        }
        sel = 0
        presetOn = pi
        push()
    }

    fun pickDither(nd: Int) {
        if (nd > 0 && steps < 2) {
            steps = 8
            hint = i18n(
                "抖动需色阶 ≥ 2，已自动设为 8 阶",
                "Dither needs 2+ steps, set to 8",
                "Dither butuh 2+ tingkat, diatur ke 8",
                "Дизеринг требует 2+ ступеней, установлено 8"
            )
        }
        dither = nd
        push()
    }

    // 进页立刻按默认参数预览一次, 让用户先看到效果再调
    LaunchedEffect(Unit) { push() }
    LaunchedEffect(hint) {
        if (hint.isNotEmpty()) { delay(2800); hint = "" }
    }

    if (hsvOpen) {
        val hi = hsvIdx.coerceIn(0, (stops.size - 1).coerceAtLeast(0))
        Dialog(
            onDismissRequest = {
                if (hi in stops.indices) stops[hi] = stops[hi].copy(color = hsvBefore)
                push()
                hsvOpen = false
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            HsvDialog(
                current = stops[hi].color,
                onColor = { c ->
                    if (hi in stops.indices) stops[hi] = stops[hi].copy(color = gradOpaque(c))
                    presetOn = -1
                    push()
                },
                onClose = { hsvOpen = false },
                startMode = 0
            )
        }
    }

    Spacer(Modifier.height(7.dp))
    GradBar(
        stops = stops, sel = idx, steps = steps, dither = dither,
        onGrab = { hit, p ->
            if (hit >= 0) { sel = hit; hit } else addStopAt(p)
        },
        onDrag = { i, p -> moveStop(i, p) }
    )

    // ---- 色标编辑: 颜色块(HSV) + HEX + 添加/删除 ----
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(24.dp)
                .background(Color(cur.color), RoundedCornerShape(5.dp))
                .border(1.dp, Color.White.copy(alpha = 0.42f), RoundedCornerShape(5.dp))
                .epClickable(interactionSource = null, indication = null) {
                    hsvIdx = idx; hsvBefore = cur.color; hsvOpen = true
                }
        )
        Spacer(Modifier.width(6.dp))
        Text(gradHex(cur.color), color = Ep.Text, fontSize = 9.sp, maxLines = 1)
        Spacer(Modifier.weight(1f))
        GradChip(
            i18n("+ 色标", "+ Stop", "+ Titik", "+ Метка"),
            on = false, enabled = stops.size < GRAD_MAX_STOPS
        ) { addStopMid() }
        Spacer(Modifier.width(4.dp))
        GradChip(
            i18n("删除", "Delete", "Hapus", "Удалить"),
            on = false, enabled = stops.size > GRAD_MIN_STOPS
        ) { removeSel() }
    }

    // ---- 选中色标位置 ----
    Spacer(Modifier.height(3.dp))
    Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            i18n("位置", "Position", "Posisi", "Позиция"),
            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
            modifier = Modifier.width(44.dp)
        )
        GradSlider(cur.pos, 0f, 1f, Modifier.weight(1f)) { v ->
            moveStop(idx, (v * 100f).roundToInt() / 100f)
        }
        Spacer(Modifier.width(6.dp))
        GradPill("${(cur.pos * 100f).roundToInt()}%")
    }

    Spacer(Modifier.height(5.dp))
    GradDivider()
    Spacer(Modifier.height(6.dp))

    // ---- 类型 ----
    GradLabel(i18n("类型", "Type", "Tipe", "Тип"))
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (t in 0..3) {
            GradTypeChip(t, type == t, Modifier.weight(1f)) { type = t; push() }
        }
    }

    // ---- 角度(径向忽略角度, 直接收起) ----
    if (type != 1) {
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n("角度", "Angle", "Sudut", "Угол"),
                color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
                modifier = Modifier.width(44.dp)
            )
            GradSlider(angle, 0f, 359f, Modifier.weight(1f), snapInt = true) { v ->
                val na = v.roundToInt().coerceIn(0, 359)
                if (na != angle.roundToInt()) { angle = na.toFloat(); push() }
            }
            Spacer(Modifier.width(6.dp))
            GradPill("${angle.roundToInt()}°")
        }
    }

    Spacer(Modifier.height(5.dp))
    GradDivider()
    Spacer(Modifier.height(6.dp))

    // ---- 色阶 ----
    Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            i18n("色阶", "Steps", "Tingkat", "Ступени"),
            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
            modifier = Modifier.width(44.dp)
        )
        GradSlider(steps.toFloat(), 0f, 24f, Modifier.weight(1f), snapInt = true) { v ->
            val n = v.roundToInt().coerceIn(0, 24)
            val ns = if (n < 2) 0 else n
            if (ns != steps) { steps = ns; push() }
        }
        Spacer(Modifier.width(6.dp))
        GradPill(
            if (steps < 2) i18n("平滑", "Smooth", "Halus", "Плавно")
            else "$steps" + i18n(" 阶", " steps", " tingkat", " ступ."),
            width = 56.dp
        )
    }

    // ---- 抖动(仅色阶 >= 2 生效) ----
    Spacer(Modifier.height(3.dp))
    GradLabel(i18n("抖动", "Dither", "Dither", "Дизеринг"))
    Row(
        Modifier.fillMaxWidth().alpha(if (steps >= 2) 1f else 0.6f),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        val labels = listOf(
            i18n("无", "None", "Tidak", "Нет"),
            i18n("棋盘", "Checker", "Catur", "Шахм."),
            "2×2", "4×4", "8×8"
        )
        for (d in labels.indices) {
            GradChip(labels[d], on = dither == d, modifier = Modifier.weight(1f)) { pickDither(d) }
        }
    }
    val note = when {
        hint.isNotEmpty() -> hint
        dither > 0 && steps < 2 -> i18n(
            "色阶 ≥ 2 时抖动才生效",
            "Dither works only with 2+ steps",
            "Dither hanya berlaku pada 2+ tingkat",
            "Дизеринг работает только при 2+ ступенях"
        )
        else -> ""
    }
    if (note.isNotEmpty()) {
        Spacer(Modifier.height(3.dp))
        Text(note, color = Ep.Sub, fontSize = 8.sp, maxLines = 2)
    }

    // ---- 预设 ----
    Spacer(Modifier.height(5.dp))
    GradDivider()
    Spacer(Modifier.height(6.dp))
    GradLabel(i18n("预设", "Presets", "Preset", "Пресеты"))
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        for (i in presets.indices) {
            GradPresetChip(presets[i], presetOn == i, Modifier.weight(1f)) { applyPreset(i) }
        }
    }

    // ---- 取消还原 / 确认应用 ----
    Spacer(Modifier.height(7.dp))
    GradDivider()
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${stops.size}/$GRAD_MAX_STOPS " + i18n("色标", "stops", "titik", "меток"),
            color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        GradOutlineBtn(i18n("取消还原")) { cancelRestore() }
        Spacer(Modifier.width(6.dp))
        GradAccentBtn(i18n("确认应用")) {
            push(commit = true)
            SelDrawer.dirty = false
            SelDrawer.open = false
        }
    }
    Spacer(Modifier.height(2.dp))
}

/**
 * 渐变预览条 + 色标手柄:
 * - 条内按色标实时绘制(色阶/抖动按像素格还原, 与原生同一套阈值)
 * - 手柄可拖动改位置; 点空白处添加色标(最多 5 个)
 */
@Composable
private fun GradBar(
    stops: SnapshotStateList<GradStop>, sel: Int, steps: Int, dither: Int,
    onGrab: (Int, Float) -> Int, onDrag: (Int, Float) -> Unit,
) {
    val grabS by rememberUpdatedState(onGrab)
    val dragS by rememberUpdatedState(onDrag)
    val density = LocalDensity.current
    val padPx = with(density) { 8.dp.toPx() }
    val hitPx = with(density) { 13.dp.toPx() }

    Column(
        Modifier.fillMaxWidth()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val track = (size.width - padPx * 2f).coerceAtLeast(1f)
                    fun posOf(x: Float) = ((x - padPx) / track).coerceIn(0f, 1f)
                    var hit = -1
                    var best = hitPx
                    stops.forEachIndexed { i, s ->
                        val d = abs(padPx + s.pos * track - down.position.x)
                        if (d <= best) { best = d; hit = i }
                    }
                    val drag = grabS(hit, posOf(down.position.x))
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        if (drag >= 0) dragS(drag, posOf(ch.position.x))
                        ch.consume()
                    }
                }
            }
    ) {
        Box(
            Modifier.fillMaxWidth().height(30.dp)
                .clip(RoundedCornerShape(5.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(5.dp))
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val sorted = stops.sortedBy { it.pos }
                val cols = 120
                val rows = 10
                val cw = size.width / cols
                val chh = size.height / rows
                val track = (size.width - padPx * 2f).coerceAtLeast(1f)
                for (y in 0 until rows) {
                    for (x in 0 until cols) {
                        val t = (((x + 0.5f) * cw - padPx) / track).coerceIn(0f, 1f)
                        val tq = gradQuantize(t, steps, dither, x, y)
                        drawRect(
                            Color(gradSampleSorted(sorted, tq)),
                            Offset(x * cw, y * chh),
                            Size(cw + 0.7f, chh + 0.7f)
                        )
                    }
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(22.dp)) {
            val track = (size.width - padPx * 2f).coerceAtLeast(1f)
            val cy = size.height * 0.45f
            stops.forEachIndexed { i, s ->
                val hx = padPx + s.pos * track
                val on = i == sel
                drawLine(
                    Ep.Sub.copy(alpha = 0.6f), Offset(hx, 0f), Offset(hx, cy - 5.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
                if (on) drawCircle(Ep.Accent, 8.4.dp.toPx(), Offset(hx, cy))
                drawCircle(Color(0xFF0B1016), 6.5.dp.toPx(), Offset(hx, cy))
                drawCircle(Color(gradOpaque(s.color)), 5.1.dp.toPx(), Offset(hx, cy))
            }
        }
    }
}

/** 类型小图标: 线性=斜向箭头, 径向=同心圆, 角度=扇形, 菱形=菱形. */
@Composable
private fun GradTypeGlyph(type: Int, color: Color) {
    Canvas(Modifier.size(12.dp)) {
        val w = size.width
        val h = size.height
        val sw = 1.2.dp.toPx()
        when (type) {
            0 -> {
                drawLine(color, Offset(1.5f, h - 2f), Offset(w - 2.5f, 2.5f), strokeWidth = sw)
                drawLine(color, Offset(w - 2.5f, 2.5f), Offset(w - 5.5f, 2.5f), strokeWidth = sw)
                drawLine(color, Offset(w - 2.5f, 2.5f), Offset(w - 2.5f, 5.5f), strokeWidth = sw)
            }
            1 -> {
                drawCircle(color, radius = w * 0.42f, style = Stroke(sw))
                drawCircle(color, radius = w * 0.14f)
            }
            2 -> {
                drawArc(
                    color, startAngle = -90f, sweepAngle = 250f, useCenter = false,
                    topLeft = Offset(1f, 1f), size = Size(w - 2f, h - 2f), style = Stroke(sw)
                )
                drawLine(color, Offset(w / 2f, h / 2f), Offset(w / 2f, 1f), strokeWidth = sw)
            }
            else -> {
                val p = Path()
                p.moveTo(w / 2f, 1f)
                p.lineTo(w - 1f, h / 2f)
                p.lineTo(w / 2f, h - 1f)
                p.lineTo(1f, h / 2f)
                p.close()
                drawPath(p, color, style = Stroke(sw))
            }
        }
    }
}

@Composable
private fun GradTypeChip(type: Int, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(33.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        GradTypeGlyph(type, if (on) Color(0xFF0B1016) else Ep.Accent)
        Spacer(Modifier.height(2.dp))
        Text(
            gradTypeLabel(type),
            color = if (on) Color.Black else Ep.Text,
            fontSize = 8.5.sp, maxLines = 1
        )
    }
}

@Composable
private fun GradPresetChip(preset: GradPreset, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(34.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 3.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val stops = preset.colors.indices.map { i ->
            val p = if (i < preset.positions.size) preset.positions[i]
                    else i.toFloat() / (preset.colors.size - 1).coerceAtLeast(1)
            p to Color(gradOpaque(preset.colors[i]))
        }
        Canvas(Modifier.fillMaxWidth().height(9.dp)) {
            drawRect(Brush.horizontalGradient(colorStops = stops.toTypedArray()))
        }
        Spacer(Modifier.height(2.dp))
        Text(
            preset.label,
            color = if (on) Color.Black else Ep.Text,
            fontSize = 8.5.sp, maxLines = 1
        )
    }
}

@Composable
private fun GradChip(
    label: String, on: Boolean, enabled: Boolean = true,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    Box(
        modifier.height(24.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null, enabled = enabled) { onClick() }
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                on -> Color.Black
                enabled -> Ep.Text
                else -> Ep.Disabled
            },
            fontSize = 9.sp, maxLines = 1
        )
    }
}

@Composable
private fun GradLabel(text: String) {
    Text(text, color = Ep.Sub, fontSize = 8.5.sp, maxLines = 1,
        modifier = Modifier.padding(bottom = 3.dp))
}

@Composable
private fun GradDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line.copy(alpha = 0.4f)))
}

@Composable
private fun GradPill(text: String, width: Dp = 38.dp) {
    Box(
        Modifier.width(width).height(18.dp)
            .background(Ep.Panel2, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center
    ) { Text(text, color = Ep.Text, fontSize = 9.sp, maxLines = 1) }
}

// 自绘滑条(与 Drawer.kt 的 EpSlider 同一套外观/手感): 拖动/点按都立即回调
@Composable
private fun GradSlider(
    value: Float, min: Float, max: Float, modifier: Modifier = Modifier,
    snapInt: Boolean = false, onChange: (Float) -> Unit,
) {
    val span = (max - min).let { if (it > 0f) it else 1f }
    val frac = ((value - min) / span).coerceIn(0f, 1f)
    val widthState = remember { mutableIntStateOf(1) }
    val onChangeState by rememberUpdatedState(onChange)
    val minState by rememberUpdatedState(min)
    val maxState by rememberUpdatedState(max)
    val snapState by rememberUpdatedState(snapInt)
    val padPx = with(LocalDensity.current) { 7.dp.toPx() }

    fun emit(x: Float) {
        val track = (widthState.intValue - padPx * 2).coerceAtLeast(1f)
        val f = ((x - padPx) / track).coerceIn(0f, 1f)
        UiFeedback.slider(f)
        var v = minState + f * (maxState - minState)
        if (snapState) v = v.roundToInt().toFloat()
        onChangeState(v.coerceIn(minState, maxState))
    }

    Box(
        modifier.height(28.dp)
            .onSizeChanged { widthState.intValue = it.width }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    emit(down.position.x)
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        emit(ch.position.x)
                        ch.consume()
                    }
                    UiFeedback.sliderReset()
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cy = size.height / 2f
            val trackH = 4.5.dp.toPx()
            val rad = trackH / 2f
            val x0 = padPx
            val x1 = size.width - padPx
            drawRoundRect(
                Color(0xFF2A323D), Offset(x0, cy - rad), Size(x1 - x0, trackH),
                CornerRadius(rad, rad)
            )
            val tx = x0 + (x1 - x0) * frac
            val fillW = (tx - x0).coerceAtLeast(trackH)
            drawRoundRect(
                Ep.Accent, Offset(x0, cy - rad), Size(fillW, trackH),
                CornerRadius(rad, rad)
            )
            drawCircle(Color(0xFF0B1016), 6.8.dp.toPx(), Offset(tx, cy))
            drawCircle(Ep.Accent, 5.dp.toPx(), Offset(tx, cy))
            drawCircle(Color(0xFF0B1016), 1.6.dp.toPx(), Offset(tx, cy))
        }
    }
}

@Composable
private fun GradOutlineBtn(label: String, onClick: () -> Unit) {
    Box(
        Modifier.height(27.dp)
            .background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = Ep.Text, fontSize = 9.5.sp) }
}

@Composable
private fun GradAccentBtn(label: String, onClick: () -> Unit) {
    Box(
        Modifier.height(27.dp)
            .background(Ep.Accent, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color(0xFF0B1016), fontSize = 9.5.sp, fontWeight = FontWeight.Medium)
    }
}
