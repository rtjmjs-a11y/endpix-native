package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import kotlin.math.roundToInt

// ===== 抽屉「渐变」页(无选区时可用): 给当前调色板生成可用颜色 =====
// 流程: 「+ 添加颜色」→ 项目 HSV 调色板选色 → 颜色成为渐变锚点(按加入顺序)
//       → 按锚点顺序等间距插值出 N 个色阶 → 「替换色板 / 追加到色板」写进当前调色板
// 约束: 颜色只能来自 HSV 板(没有 HEX 输入, 没有预置方案); 不碰画布/选区, 不调用 SelOps.gradient。

private const val PG_MIN_ANCHORS = 2      // 至少 2 个锚点才能生成渐变
private const val PG_MAX_ANCHORS = 12     // 锚点上限(横向可滚动)
private const val PG_MIN_STEPS = 2
private const val PG_MAX_STEPS = 16
private const val PG_PAL_MIN = 6          // 调色板最少格数(与 Palette.kt 一致)
private const val PG_PAL_MAX = 60         // 调色板最多格数

private fun pgHex(c: Int): String = String.format(
    "#%02X%02X%02X", (c shr 16) and 255, (c shr 8) and 255, c and 255
)

/** 两个锚点之间插值: RGB 线性(默认) / Lab 感知; alpha 一律线性保留. */
private fun pgMix(a: Int, b: Int, u: Float, lab: Boolean): Int {
    val uu = u.coerceIn(0f, 1f)
    val a0 = (a ushr 24) and 255
    val b0 = (b ushr 24) and 255
    val alpha = (a0 + (b0 - a0) * uu).roundToInt().coerceIn(0, 255)
    if (!lab) {
        fun ch(s: Int): Int {
            val x = (a shr s) and 255
            val y = (b shr s) and 255
            return (x + (y - x) * uu).roundToInt().coerceIn(0, 255)
        }
        return (alpha shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    val la = FloatArray(3)
    val lb = FloatArray(3)
    LabColor.rgbToLab(a, la)
    LabColor.rgbToLab(b, lb)
    val l = la[0] + (lb[0] - la[0]) * uu
    val aa = la[1] + (lb[1] - la[1]) * uu
    val bb = la[2] + (lb[2] - la[2]) * uu
    val rgb = FloatArray(3)
    LabColor.toRgbRaw(l, aa, bb, rgb)
    val opaque = LabColor.clamped(l, aa, bb, rgb)
    return (alpha shl 24) or (opaque and 0xFFFFFF)
}

/**
 * 锚点按加入顺序均匀分布在 0%..100%, 在 t(0..1) 处取色.
 * 预览条和最终写入调色板的色阶都走这个函数 → 所见即所得.
 */
private fun pgSample(anchors: List<Int>, t: Float, lab: Boolean): Int {
    if (anchors.isEmpty()) return 0
    if (anchors.size == 1) return anchors[0]
    val n = anchors.size
    val f = t.coerceIn(0f, 1f) * (n - 1)
    val i = f.toInt().coerceIn(0, n - 2)
    return pgMix(anchors[i], anchors[i + 1], f - i, lab)
}

/** 生成 steps 个等间距色阶(首=第一个锚点, 尾=最后一个锚点), 含 alpha. */
private fun pgGenerate(anchors: List<Int>, steps: Int, lab: Boolean): IntArray {
    if (anchors.isEmpty()) return IntArray(0)
    val n = steps.coerceIn(PG_MIN_STEPS, PG_MAX_STEPS)
    if (anchors.size == 1) return IntArray(n) { anchors[0] }
    return IntArray(n) { i -> pgSample(anchors, i.toFloat() / (n - 1), lab) }
}

/** 半透明色块底下画棋盘格(不透明色直接跳过). */
private fun pgAlphaChecker(color: Int, cell: Float = 6f): Modifier =
    if (((color ushr 24) and 0xFF) < 255) {
        Modifier.drawBehind {
            val ca = Color(0xFF3A3F48)
            val cb = Color(0xFF2A2E35)
            var y = 0f
            var row = 0
            while (y < size.height) {
                var x = 0f
                var col = 0
                while (x < size.width) {
                    drawRect(
                        if ((row + col) and 1 == 0) ca else cb,
                        Offset(x, y),
                        Size(minOf(cell, size.width - x), minOf(cell, size.height - y))
                    )
                    x += cell; col++
                }
                y += cell; row++
            }
        }
    } else Modifier

@Composable
internal fun PaletteGradientTab(anchors: SnapshotStateList<Int>) {
    // anchors: 锚点颜色(ARGB), 按加入顺序; 由 SelectionDrawer 持有(切 tab 不丢, 关抽屉即清空)
    // 初始为空 —— 颜色只能从 HSV 板添加
    var sel by remember { mutableIntStateOf(-1) }
    var steps by remember { mutableIntStateOf(8) }
    var lab by remember { mutableStateOf(false) }
    var hsvOpen by remember { mutableStateOf(false) }
    var hsvIdx by remember { mutableIntStateOf(-1) }          // -1=新增, >=0=改第几个锚点
    var hsvBefore by remember { mutableIntStateOf(0xFFFFFFFF.toInt()) }
    var hsvLast by remember { mutableIntStateOf(0xFFFFFFFF.toInt()) }
    var status by remember { mutableStateOf("") }
    var statusSeq by remember { mutableIntStateOf(0) }

    fun say(text: String) {
        status = text
        statusSeq++
    }

    LaunchedEffect(statusSeq) {
        if (statusSeq > 0) {
            delay(2800)
            status = ""
        }
    }

    val list = anchors.toList()
    val idx = if (sel in list.indices) sel else -1
    val out = pgGenerate(list, steps, lab)
    val palCount = SidePalettePrefs.count.intValue.coerceIn(PG_PAL_MIN, PG_PAL_MAX)
    val room = (PG_PAL_MAX - palCount).coerceAtLeast(0)
    val ready = list.size >= PG_MIN_ANCHORS && out.size >= PG_MIN_STEPS

    fun openAdd() {
        hsvIdx = -1
        hsvBefore = anchors.lastOrNull() ?: 0xFFFFFFFF.toInt()
        hsvLast = hsvBefore
        hsvOpen = true
    }

    fun openEdit(i: Int) {
        if (i !in anchors.indices) return
        hsvIdx = i
        sel = i
        hsvBefore = anchors[i]
        hsvLast = hsvBefore
        hsvOpen = true
    }

    fun moveAnchor(i: Int, d: Int) {
        val j = i + d
        if (i !in anchors.indices || j !in anchors.indices) return
        val c = anchors[i]
        anchors[i] = anchors[j]
        anchors[j] = c
        sel = j
    }

    fun removeAnchor(i: Int) {
        if (i !in anchors.indices) return
        anchors.removeAt(i)
        sel = if (anchors.isEmpty()) -1 else i.coerceAtMost(anchors.lastIndex)
    }

    fun applyToPalette(replace: Boolean) {
        if (!ready) return
        val cb = PaletteHub.onApplyGradient
        if (cb == null) {
            say(i18n(
                "调色板接口未就绪",
                "Palette hook is not ready",
                "Kait palet belum siap",
                "Хук палитры не готов"
            ))
            return
        }
        val before = SidePalettePrefs.count.intValue.coerceIn(PG_PAL_MIN, PG_PAL_MAX)
        cb(out.copyOf(), replace)
        if (replace) {
            val n = out.size.coerceIn(PG_PAL_MIN, PG_PAL_MAX)
            say(
                if (out.size < PG_PAL_MIN) i18n(
                    "已替换色板（${out.size} 色，不足 $PG_PAL_MIN 格用末色补齐）",
                    "Palette replaced (${out.size} colors, padded to $PG_PAL_MIN with the last color)",
                    "Palet diganti (${out.size} warna, diisi sampai $PG_PAL_MIN dengan warna terakhir)",
                    "Палитра заменена (${out.size} цветов, дополнено до $PG_PAL_MIN последним цветом)"
                ) else i18n(
                    "已替换色板（$n 色）",
                    "Palette replaced ($n colors)",
                    "Palet diganti ($n warna)",
                    "Палитра заменена ($n цветов)"
                )
            )
        } else {
            val add = minOf(out.size, (PG_PAL_MAX - before).coerceAtLeast(0))
            say(
                if (add < out.size) i18n(
                    "已追加 $add 色（超出 $PG_PAL_MAX 格的 ${out.size - add} 色已忽略）",
                    "Appended $add colors (${out.size - add} beyond $PG_PAL_MAX cells ignored)",
                    "$add warna ditambahkan (${out.size - add} melebihi $PG_PAL_MAX sel diabaikan)",
                    "Добавлено $add цветов (${out.size - add} сверх $PG_PAL_MAX ячеек пропущено)"
                ) else i18n(
                    "已追加 $add 色到调色板",
                    "Appended $add colors to the palette",
                    "$add warna ditambahkan ke palet",
                    "В палитру добавлено $add цветов"
                )
            )
        }
    }

    // HSV 调色板: 唯一颜色来源.
    //   onColor  : 拖动时实时回推(编辑模式直接改锚点做实时预览; 新增模式只记到 hsvLast, 不写锚点)
    //   onConfirm: 只有点「确认」才触发 → 新增模式一定添加(颜色没动也加), 编辑模式保留当前颜色
    //   onClose  : 只负责关闭; 「取消」/点外部由 onColor(before)+onClose / onDismissRequest 还原
    if (hsvOpen) {
        Dialog(
            onDismissRequest = {
                if (hsvIdx >= 0 && hsvIdx in anchors.indices) anchors[hsvIdx] = hsvBefore
                hsvOpen = false
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            HsvDialog(
                current = hsvBefore,
                onColor = { c ->
                    hsvLast = c
                    if (hsvIdx >= 0 && hsvIdx in anchors.indices) anchors[hsvIdx] = c
                },
                onConfirm = {
                    if (hsvIdx >= 0) {
                        if (hsvIdx in anchors.indices) anchors[hsvIdx] = hsvLast
                    } else if (anchors.size < PG_MAX_ANCHORS) {
                        anchors.add(hsvLast)
                        sel = anchors.lastIndex
                    }
                },
                onClose = { hsvOpen = false },
                startMode = 0
            )
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(6.dp))

            val hint = when {
                list.isEmpty() -> i18n(
                    "还没有颜色：点「+ 添加颜色」从 HSV 调色板选色",
                    "No colors yet: tap \"+ Add color\" and pick from the HSV palette",
                    "Belum ada warna: ketuk \"+ Tambah warna\" lalu pilih dari palet HSV",
                    "Цветов пока нет: нажмите «+ Добавить цвет» и выберите в палитре HSV"
                )
                list.size < PG_MIN_ANCHORS -> i18n(
                    "至少需要 $PG_MIN_ANCHORS 个颜色才能生成渐变",
                    "At least $PG_MIN_ANCHORS colors are needed to build a gradient",
                    "Butuh minimal $PG_MIN_ANCHORS warna untuk membuat gradien",
                    "Для градиента нужно минимум $PG_MIN_ANCHORS цвета"
                )
                else -> ""
            }
            if (hint.isNotEmpty()) {
                Box(
                    Modifier.fillMaxWidth()
                        .background(Ep.Panel2.copy(alpha = 0.30f), RoundedCornerShape(5.dp))
                        .padding(horizontal = 7.dp, vertical = 5.dp)
                ) {
                    Text(hint, color = Ep.Sub, fontSize = 9.sp, lineHeight = 12.sp)
                }
                Spacer(Modifier.height(5.dp))
            }

            // ---- 添加颜色(唯一入口: HSV 板) ----
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PgBigButton(
                    label = i18n("+ 添加颜色", "+ Add color", "+ Tambah warna", "+ Добавить цвет"),
                    enabled = list.size < PG_MAX_ANCHORS,
                    accent = true,
                    modifier = Modifier.weight(1f)
                ) { openAdd() }
                Spacer(Modifier.width(6.dp))
                Text(
                    "${list.size}/$PG_MAX_ANCHORS",
                    color = Ep.Sub, fontSize = 9.sp, maxLines = 1
                )
                Spacer(Modifier.width(6.dp))
                PgChip(
                    i18n("清空", "Clear", "Bersihkan", "Очистить"),
                    enabled = list.isNotEmpty()
                ) { anchors.clear(); sel = -1 }
            }

            // ---- 锚点色块: 点一下只选中; 再点一次(已选中)才打开 HSV 改色 ----
            Spacer(Modifier.height(5.dp))
            if (list.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().height(34.dp)
                        .background(Ep.Panel2.copy(alpha = 0.30f), RoundedCornerShape(5.dp))
                        .border(1.dp, Ep.Line, RoundedCornerShape(5.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        i18n("颜色列表为空", "Color list is empty", "Daftar warna kosong", "Список цветов пуст"),
                        color = Ep.Sub, fontSize = 9.sp, maxLines = 1
                    )
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    list.forEachIndexed { i, c ->
                        Box(
                            Modifier.size(34.dp)
                                .then(pgAlphaChecker(c))
                                .background(Color(c), RoundedCornerShape(5.dp))
                                .border(
                                    if (i == idx) 2.dp else 1.dp,
                                    if (i == idx) Ep.Accent else Color.White.copy(alpha = 0.35f),
                                    RoundedCornerShape(5.dp)
                                )
                                .epClickable(interactionSource = null, indication = null) {
                                    if (i == idx) openEdit(i) else sel = i
                                }
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    if (idx >= 0) {
                        val p = if (list.size > 1) (idx * 100f / (list.size - 1)).roundToInt() else 0
                        "${pgHex(list[idx])} · " +
                            i18n("位置", "Pos", "Posisi", "Позиция") + " $p%"
                    } else i18n(
                        "点色块选中，再点「改色」或再点一次改色",
                        "Tap a swatch to select it, then tap Recolor or tap it again",
                        "Ketuk swatch untuk memilih, lalu ketuk Ubah atau ketuk lagi",
                        "Нажмите на образец, чтобы выбрать, затем «Изменить» или ещё раз"
                    ),
                    color = Ep.Sub, fontSize = 9.sp, maxLines = 1
                )
            }

            // ---- 选中锚点: 改色 / 顺序 / 删除 ----
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PgChip(
                    i18n("改色", "Recolor", "Ubah", "Изменить"),
                    on = idx >= 0, enabled = idx >= 0, modifier = Modifier.weight(1f)
                ) { openEdit(idx) }
                PgChip(
                    i18n("← 前移", "← Earlier", "← Maju", "← Раньше"),
                    enabled = idx > 0, modifier = Modifier.weight(1f)
                ) { moveAnchor(idx, -1) }
                PgChip(
                    i18n("后移 →", "Later →", "Mundur →", "Позже →"),
                    enabled = idx >= 0 && idx < list.lastIndex, modifier = Modifier.weight(1f)
                ) { moveAnchor(idx, 1) }
                PgChip(
                    i18n("删除", "Delete", "Hapus", "Удалить"),
                    enabled = idx >= 0, modifier = Modifier.weight(1f)
                ) { removeAnchor(idx) }
            }

            Spacer(Modifier.height(6.dp))
            PgDivider()
            Spacer(Modifier.height(5.dp))

            // ---- 色阶数量 ----
            Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    i18n("色阶数量", "Steps", "Tingkat", "Ступеней"),
                    color = Ep.Sub, fontSize = 9.sp, maxLines = 1,
                    modifier = Modifier.width(52.dp)
                )
                PgStepBtn("−", steps > PG_MIN_STEPS) {
                    steps = (steps - 1).coerceAtLeast(PG_MIN_STEPS)
                }
                PgSlider(
                    steps.toFloat(), PG_MIN_STEPS.toFloat(), PG_MAX_STEPS.toFloat(),
                    Modifier.weight(1f), snapInt = true
                ) { v ->
                    val n = v.roundToInt().coerceIn(PG_MIN_STEPS, PG_MAX_STEPS)
                    if (n != steps) steps = n
                }
                PgStepBtn("+", steps < PG_MAX_STEPS) {
                    steps = (steps + 1).coerceAtMost(PG_MAX_STEPS)
                }
                Spacer(Modifier.width(4.dp))
                PgPill("$steps", width = 26.dp)
            }

            // ---- 插值方式 ----
            Spacer(Modifier.height(3.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PgChip(
                    i18n("RGB 线性", "RGB linear", "RGB linear", "RGB линейный"),
                    on = !lab, modifier = Modifier.weight(1f)
                ) { lab = false }
                PgChip(
                    i18n("Lab 感知", "Lab perceptual", "Lab perseptual", "Lab перцептивный"),
                    on = lab, modifier = Modifier.weight(1f)
                ) { lab = true }
            }

            // ---- 平滑渐变预览条(与色阶同一套取色函数) ----
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier.fillMaxWidth().height(22.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Ep.Panel2)
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            ) {
                if (list.isNotEmpty()) {
                    Canvas(Modifier.fillMaxSize()) {
                        val cols = 96
                        val cw = size.width / cols
                        for (x in 0 until cols) {
                            val t = if (cols > 1) x.toFloat() / (cols - 1) else 0f
                            drawRect(
                                Color(pgSample(list, t, lab)),
                                Offset(x * cw, 0f),
                                Size(cw + 0.8f, size.height)
                            )
                        }
                        if (list.size > 1) {
                            val tick = Color.White.copy(alpha = 0.55f)
                            for (i in list.indices) {
                                val x = (i.toFloat() / (list.size - 1)) * size.width
                                drawLine(
                                    tick, Offset(x, 0f), Offset(x, size.height * 0.28f),
                                    strokeWidth = 1.dp.toPx()
                                )
                            }
                        }
                    }
                }
            }

            // ---- 输出色阶: 色块 + HEX ----
            Spacer(Modifier.height(5.dp))
            if (out.isEmpty()) {
                Text(
                    i18n("添加颜色后在这里生成色阶", "Steps appear here once colors are added",
                        "Tingkat muncul di sini setelah warna ditambahkan",
                        "Ступени появятся здесь после добавления цветов"),
                    color = Ep.Sub, fontSize = 9.sp, maxLines = 1
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    out.toList().chunked(4).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            row.forEach { c ->
                                Row(
                                    Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        Modifier.size(20.dp)
                                            .then(pgAlphaChecker(c))
                                            .background(Color(c), RoundedCornerShape(3.dp))
                                            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        pgHex(c), color = Ep.Sub, fontSize = 9.sp,
                                        maxLines = 1, softWrap = false,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        // ---- 底部: 调色板占用 + 状态 + 两个主按钮(不随内容滚走) ----
        PgDivider()
        Spacer(Modifier.height(5.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                i18n("当前色板", "Palette", "Palet", "Палитра") + " $palCount/$PG_PAL_MAX",
                color = Ep.Sub, fontSize = 9.sp, maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            Text(
                i18n("生成 ${out.size} 色", "${out.size} colors", "${out.size} warna", "${out.size} цветов"),
                color = if (ready) Ep.Text else Ep.Disabled, fontSize = 9.sp, maxLines = 1
            )
        }
        val note = when {
            status.isNotEmpty() -> status
            !ready -> i18n(
                "至少需要 $PG_MIN_ANCHORS 个颜色才能写入调色板",
                "At least $PG_MIN_ANCHORS colors are needed to write to the palette",
                "Butuh minimal $PG_MIN_ANCHORS warna untuk menulis ke palet",
                "Чтобы записать в палитру, нужно минимум $PG_MIN_ANCHORS цвета"
            )
            room <= 0 -> i18n(
                "调色板已满（$PG_PAL_MAX 色）",
                "Palette is full ($PG_PAL_MAX colors)",
                "Palet penuh ($PG_PAL_MAX warna)",
                "Палитра заполнена ($PG_PAL_MAX цветов)"
            )
            out.size > room -> i18n(
                "可追加 $room 色，超出 $PG_PAL_MAX 格部分忽略",
                "Only $room colors fit; the rest beyond $PG_PAL_MAX cells is ignored",
                "Hanya $room warna muat; sisanya diabaikan",
                "Поместится только $room цветов; остальные пропускаются"
            )
            else -> ""
        }
        if (note.isNotEmpty()) {
            Spacer(Modifier.height(3.dp))
            Text(note, color = Ep.Sub, fontSize = 9.sp, maxLines = 2, lineHeight = 12.sp)
        }
        Spacer(Modifier.height(5.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PgBigButton(
                label = i18n("替换色板", "Replace palette", "Ganti palet", "Заменить палитру"),
                enabled = ready, accent = true, modifier = Modifier.weight(1f)
            ) { applyToPalette(true) }
            PgBigButton(
                label = i18n("追加到色板", "Append to palette", "Tambahkan ke palet", "Добавить в палитру"),
                enabled = ready && room > 0, accent = false, modifier = Modifier.weight(1f)
            ) { applyToPalette(false) }
        }
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun PgBigButton(
    label: String, enabled: Boolean, accent: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> Ep.Panel2
        accent -> Ep.Accent
        else -> Ep.Panel2
    }
    val line = when {
        !enabled -> Ep.Line
        else -> Ep.Accent
    }
    val fg = when {
        !enabled -> Ep.Disabled
        accent -> Color(0xFF0B1016)
        else -> Ep.Accent
    }
    Box(
        modifier.height(38.dp)
            .background(bg, RoundedCornerShape(5.dp))
            .border(1.dp, line, RoundedCornerShape(5.dp))
            .epClickable(interactionSource = null, indication = null, enabled = enabled) { onClick() }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun PgChip(
    label: String, on: Boolean = false, enabled: Boolean = true,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    Box(
        modifier.height(26.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null, enabled = enabled) { onClick() }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                on -> Color.Black
                enabled -> Ep.Text
                else -> Ep.Disabled
            },
            fontSize = 9.sp, maxLines = 1, softWrap = false
        )
    }
}

@Composable
private fun PgStepBtn(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(30.dp)
            .background(Ep.Panel2, RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = null, indication = null, enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (enabled) Ep.Text else Ep.Disabled, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun PgDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line.copy(alpha = 0.4f)))
}

@Composable
private fun PgPill(text: String, width: Dp = 38.dp) {
    Box(
        Modifier.width(width).height(20.dp)
            .background(Ep.Panel2, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center
    ) { Text(text, color = Ep.Text, fontSize = 9.5.sp, maxLines = 1) }
}

// 自绘滑条(与 Drawer.kt 的 EpSlider 同一套外观/手感): 拖动/点按都立即回调
@Composable
private fun PgSlider(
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
