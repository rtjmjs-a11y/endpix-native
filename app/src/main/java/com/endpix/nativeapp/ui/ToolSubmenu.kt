package com.endpix.nativeapp.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// 左侧工具栏子菜单（旧项目 ShowToolSubmenu 的画笔/橡皮部分）：大小 / 透明 / 移除像素
@Composable
private fun BrushChip(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.width(38.dp).height(20.dp)
            .epButtonSurface(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp), 0.dp)
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (on) Color.Black else Ep.Text, fontSize = 8.sp,
            maxLines = 1, softWrap = false)
    }
}

@Composable
fun PenSubmenu(
    isPen: Boolean, color: Int,
    px: Float, maxPx: Int = 60, alpha: Int,
    onPx: (Float) -> Unit, onMaxPx: (Int) -> Unit = {},
    onAlpha: (Int) -> Unit,
    perfectLine: Boolean = false, onPerfectLine: (Boolean) -> Unit = {},
    alphaLock: Boolean = false, onAlphaLock: (Boolean) -> Unit = {},
    buildup: Boolean = false, onBuildup: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(210.dp).heightIn(max = 620.dp)
            .epMenuBackground(RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)).padding(10.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (isPen) i18n("画笔") else i18n("橡皮"),
                color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            // 启用笔刷: 图标开关, 放在尺寸切换左侧(关=默认硬圆笔)
            if (isPen) {
                Box(
                    Modifier.size(22.dp)
                        .epButtonSurface(if (BrushHub.enabled) Ep.HighlightSel else Ep.Panel2,
                            RoundedCornerShape(3.dp), 0.dp)
                        .border(1.dp, if (BrushHub.enabled) Ep.HighlightSel else Ep.Line,
                            RoundedCornerShape(3.dp))
                        .epClickable(interactionSource = null, indication = null) {
                            BrushHub.setAdvancedEnabled(!BrushHub.enabled)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    EpIcon(0, if (BrushHub.enabled) Color.Black else Ep.Text, size = 14.dp)
                }
                Spacer(Modifier.width(4.dp))
            }
            // 单按钮大小切换(10px ↔ 60px), 在“画笔”右侧、颜色预览之前
            Box(
                Modifier.height(22.dp).epButtonSurface(Ep.Panel2, RoundedCornerShape(3.dp), 0.dp)
                    .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                    .epClickable(interactionSource = null, indication = null) {
                        val next = if (maxPx >= 60) 10 else 60
                        onMaxPx(next)
                        onPx(next.toFloat())
                    }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("${maxPx}px", color = Ep.Accent, fontSize = 9.sp)   // 切换按钮只显示 10/60 档位
            }
            // 橡皮没有颜色概念, 不显示色块预览
            if (isPen) {
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.size(20.dp).background(Color(color), CircleShape)
                        .border(1.dp, Ep.Line, CircleShape)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        val denom = (maxPx - 1).coerceAtLeast(1).toFloat()
        SubSlider(i18n("像素"), ((px - 1f) / denom).coerceIn(0f, 1f), "${px.roundToInt()}px",
            { f ->
                var v = (1f + f * denom).roundToInt().toFloat()
                if (v < 1f) v = 1f
                if (v > maxPx.toFloat()) v = maxPx.toFloat()
                onPx(v)
            },
            gestureKey = maxPx
        ) {
            drawRect(Color(0xFF30363D))
            drawRect(Brush.horizontalGradient(listOf(Ep.Panel2, Ep.Accent)))
        }
        if (isPen) {
            SubSlider(i18n("透明"), alpha / 255f, "${(alpha * 100f / 255f).roundToInt()}%",
                { f -> onAlpha((f * 255f).roundToInt().coerceIn(0, 255)) }
            ) {
                val cell = 6.dp.toPx()
                drawRect(Color.White)
                val cols = (size.width / cell).toInt() + 1
                val rows = (size.height / cell).toInt() + 1
                for (r in 0 until rows) for (c in 0 until cols) {
                    if (((r + c) and 1) == 0) drawRect(
                        Color(0xFFCCCCCC), Offset(c * cell, r * cell), Size(cell, cell)
                    )
                }
                // 透明渐变到当前色(和 HSV 对话框的透明条一致)
                drawRect(Brush.horizontalGradient(
                    listOf(Color.Transparent, Color((color and 0xFFFFFF) or (255 shl 24)))
                ))
            }
        }
        if (isPen && BrushHub.enabled) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(i18n("笔刷预设"), color = Ep.Sub, fontSize = 9.sp)
                Spacer(Modifier.weight(1f))
                BrushChip(i18n("圆"), BrushHub.shape == 0) { BrushHub.updateParam(0, 0) }
                Spacer(Modifier.width(3.dp))
                BrushChip(i18n("方"), BrushHub.shape == 1) { BrushHub.updateParam(0, 1) }
            }
            Spacer(Modifier.height(3.dp))
            BrushHub.presets.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { p ->
                        val bi = BrushHub.presets.indexOf(p)
                        BrushChip(p.name, bi == BrushHub.index) { BrushHub.select(bi) }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            Spacer(Modifier.height(2.dp))
            Text(i18n("笔刷参数"), color = Ep.Sub, fontSize = 9.sp)
            SubSlider(i18n("硬度"), BrushHub.hardness / 100f, "${BrushHub.hardness}%",
                { f -> BrushHub.updateParam(1, (f * 100f).roundToInt()) },
                gestureKey = "brushHardness") {
                drawRect(Color(0xFF30363D))
                drawRect(Brush.horizontalGradient(listOf(Color(0xFF8A93A0), Color.White)))
            }
            SubSlider(i18n("间距"), (BrushHub.spacing - 1) / 99f, "${BrushHub.spacing}%",
                { f -> BrushHub.updateParam(2, 1 + (f * 99f).roundToInt()) },
                gestureKey = "brushSpacing") {
                drawRect(Color(0xFF30363D))
                drawRect(Brush.horizontalGradient(listOf(Ep.Accent, Ep.Accent.copy(alpha = 0.25f))))
            }
            SubSlider(i18n("散射"), BrushHub.scatter / 100f, "${BrushHub.scatter}%",
                { f -> BrushHub.updateParam(3, (f * 100f).roundToInt()) },
                gestureKey = "brushScatter") {
                drawRect(Color(0xFF30363D))
                drawRect(Brush.horizontalGradient(listOf(Ep.Accent.copy(alpha = 0.25f), Ep.Accent)))
            }
            SubSlider(i18n("长宽比"), (BrushHub.aspect - 5) / 95f, "${BrushHub.aspect}%",
                { f -> BrushHub.updateParam(4, 5 + (f * 95f).roundToInt()) },
                gestureKey = "brushAspect") {
                drawRect(Color(0xFF30363D))
                drawRect(Brush.horizontalGradient(listOf(Ep.Accent, Color(0xFF9B7BFF))))
            }
            SubSlider(i18n("角度"), BrushHub.angle / 359f, "${BrushHub.angle}°",
                { f -> BrushHub.updateParam(5, (f * 359f).roundToInt()) },
                gestureKey = "brushAngle") {
                drawRect(Color(0xFF30363D))
                drawRect(Brush.horizontalGradient(listOf(Color(0xFF9B7BFF), Ep.Accent)))
            }
            SubSlider(i18n("流量"), BrushHub.flow / 100f, "${BrushHub.flow}%",
                { f -> BrushHub.updateParam(6, (f * 100f).roundToInt()) },
                gestureKey = "brushFlow") {
                drawRect(Color(0xFF30363D))
                drawRect(Brush.horizontalGradient(listOf(Ep.Accent.copy(alpha = 0.2f), Ep.Accent)))
            }
        }
        if (isPen) {
            // 完美线条/本层蒙版/叠色/连色与笔刷高级系统无关, 不启用笔刷也始终显示
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SquareBtn(67, i18n("完美线条"), { onPerfectLine(!perfectLine) }, selected = perfectLine)
                SquareBtn(57, i18n("本层蒙版"), { onAlphaLock(!alphaLock) }, selected = alphaLock)
                SquareBtn(70, i18n("叠色"), { onBuildup(!buildup) }, selected = buildup)
                SquareBtn(
                    49,
                    i18n("连色", "Chain colors", "Warna berantai", "Цепь цветов"),
                    { BrushHub.updateChain(on = !BrushHub.chainOn) },
                    selected = BrushHub.chainOn
                )
            }
            // 连色参数: 只有开启时才出现, 关闭时界面与原来一致
            if (BrushHub.chainOn) {
                Spacer(Modifier.height(5.dp))
                Text(
                    i18n(
                        "连色调色板：沿笔画按调色板顺序一段一色",
                        "Chain palette: one palette color per segment along the stroke",
                        "Palet berantai: satu warna palet per segmen di sepanjang goresan",
                        "Цепь палитры: один цвет палитры на сегмент вдоль штриха"
                    ),
                    color = Ep.Sub, fontSize = 8.5.sp, lineHeight = 11.sp
                )
                Spacer(Modifier.height(3.dp))
                SubSlider(
                    i18n("颜色间隔", "Interval", "Interval", "Интервал"),
                    ((BrushHub.chainInterval - 2) / 126f).coerceIn(0f, 1f),
                    "${BrushHub.chainInterval}px",
                    { f -> BrushHub.updateChain(interval = (2 + f * 126f).roundToInt()) },
                    gestureKey = "chainInterval",
                    labelWidth = 40.dp
                ) {
                    drawRect(Color(0xFF30363D))
                    drawRect(Brush.horizontalGradient(listOf(Ep.Accent, Color(0xFF9B7BFF))))
                }
                SubSlider(
                    i18n("渐变深度", "Blend depth", "Kedalaman", "Глубина"),
                    (BrushHub.chainDepth / 100f).coerceIn(0f, 1f),
                    "${BrushHub.chainDepth}%",
                    { f -> BrushHub.updateChain(depth = (f * 100f).roundToInt()) },
                    gestureKey = "chainDepth",
                    labelWidth = 40.dp
                ) {
                    drawRect(Color(0xFF30363D))
                    drawRect(Brush.horizontalGradient(listOf(Ep.Accent.copy(alpha = 0.2f), Ep.Accent)))
                }
            }
        }
    }
}

@Composable
fun BucketSubmenu(
    erase: Boolean, onErase: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 旧项目油漆桶子菜单只有一项: 移除像素
    Column(
        modifier.width(210.dp).epMenuBackground(RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)).padding(10.dp)
    ) {
        Text(i18n("油漆桶"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SquareBtn(1, i18n("移除像素"), { onErase(!erase) }, selected = erase)
        }
    }
}

// 图形工具子菜单(旧 SelectShapeMenus): 直线/矩形/椭圆 + 填充
@Composable
fun ShapeSubmenu(
    shapeType: Int, filled: Boolean,
    onType: (Int) -> Unit, onFilled: (Boolean) -> Unit,
    ratio: Boolean = false, onRatio: (Boolean) -> Unit = {},
    leafW: Float = 0.33f, onLeafW: (Float) -> Unit = {},
    linePx: Float = 6f, onLinePx: (Float) -> Unit = {},
    onText: () -> Unit = {},
    canvasW: Int = 0, canvasH: Int = 0,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(180.dp).epMenuBackground(RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)).padding(8.dp)
    ) {
        Text(i18n("图形"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        SquareGrid(listOf(
            MenuBtn(50, i18n("直线"), 0, selected = shapeType == 0),
            MenuBtn(51, i18n("矩形"), 1, selected = shapeType == 1),
            MenuBtn(52, i18n("椭圆"), 2, selected = shapeType == 2),
            MenuBtn(53, i18n("套索填充"), 3, selected = shapeType == 3),
            MenuBtn(54, i18n("柳叶"), 4, selected = shapeType == 4),
            MenuBtn(55, i18n("测距"), 6, selected = shapeType == 6),
            MenuBtn(56, i18n("多边形套索"), 7, selected = shapeType == 7),
            MenuBtn(76, i18n("文字"), 8),
            MenuBtn(77, i18n("方形渐变"), 9, selected = shapeType == 9),
            MenuBtn(78, i18n("圆形渐变"), 10, selected = shapeType == 10),
        )) { id -> if (id == 8) onText() else onType(id) }
        if (shapeType >= 9) {
            Spacer(Modifier.height(6.dp))
            Text(i18n("拖出形状后换预设，预览满意再应用"), color = Ep.Sub, fontSize = 9.sp)
        } else {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SquareBtn(68, i18n("填充"), { onFilled(!filled) }, selected = filled)
                SquareBtn(69, i18n("比例锁"), { onRatio(!ratio) }, selected = ratio)
            }
            Spacer(Modifier.height(4.dp))
            SubSlider(i18n("线宽"), ((linePx - 1f) / 59f).coerceIn(0f, 1f), "${linePx.roundToInt()}px",
                { f ->
                    var v = (1f + f * 59f).roundToInt().toFloat()
                    if (v < 1f) v = 1f
                    if (v > 60f) v = 60f
                    onLinePx(v)
                }
            ) {
                drawRect(Color(0xFF30363D))
                drawRect(Brush.horizontalGradient(listOf(Ep.Panel2, Ep.Accent)))
            }
            if (shapeType == 4) {
                Spacer(Modifier.height(4.dp))
                SubSlider(i18n("叶宽"), ((leafW - 0.05f) / 0.95f).coerceIn(0f, 1f),
                    "${(leafW * 100f).toInt()}%",
                    { f -> onLeafW(0.05f + f * 0.95f) }
                ) {
                    drawRect(Color(0xFF30363D))
                    drawRect(Brush.horizontalGradient(listOf(Ep.Panel2, Ep.Accent)))
                }
            }
        }
    }
}

@Composable
private fun EraseToggle(erase: Boolean, onErase: (Boolean) -> Unit, label: String = i18n("移除像素")) {
    Row(
        Modifier.fillMaxWidth().height(26.dp)
            .clip(RoundedCornerShape(3.dp))
            .epClickable(interactionSource = null, indication = null) { onErase(!erase) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Ep.Text, fontSize = 10.sp, modifier = Modifier.weight(1f))
        Box(
            Modifier.size(16.dp).background(
                if (erase) Ep.HighlightSel else Ep.Panel2,
                RoundedCornerShape(3.dp)
            ),
            contentAlignment = Alignment.Center
        ) {
            if (erase) EpIcon(40, Color.Black, size = 12.dp)
        }
    }
}

@Composable
fun SubSlider(
    label: String, value: Float, valueText: String,
    onChange: (Float) -> Unit, gestureKey: Any? = Unit,
    labelWidth: Dp = 28.dp,
    track: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit,
) {
    // 手势 pointerInput(Unit) 会捕获首次组合的 lambda；用 rememberUpdatedState 保证滑杆上限切换后立即生效
    val onChangeLatest = rememberUpdatedState(onChange)
    val valueLatest = rememberUpdatedState(value)
    var fineUi by remember { mutableStateOf(false) }
    // 长按计时: 独立于手势循环(restricted suspend 里不能 withTimeout)，400ms 后置 longReady，
    // 手势在下一次指针事件(移动/抬起)时进入微调。
    var pressing by remember { mutableStateOf(false) }
    var pressToken by remember { mutableStateOf(0) }
    var longReady by remember { mutableStateOf(false) }
    LaunchedEffect(pressing, pressToken) {
        if (!pressing) { longReady = false; return@LaunchedEffect }
        longReady = false
        kotlinx.coroutines.delay(400)
        longReady = true
    }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val slopPx = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.toPx() }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(26.dp)) {
        Text(label, color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(labelWidth))
        // 触摸区撑满 26dp(视觉轨道仍 14dp): 细轨道更好按; 消费事件防止父级 verticalScroll
        // 抢走手势。按住 400ms 不动进入"微调": 从当前值开始按 1/5 速度跟手, 不跳值;
        // 轻点(松手)才按点击位置设值; 快速拖动仍是绝对定位。
        Box(
            Modifier.weight(1f).height(26.dp)
                .pointerInput(gestureKey) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        pressing = true
                        longReady = false
                        pressToken = pressToken + 1
                        fun apply(p: Offset) {
                            val t = (p.x / size.width).coerceIn(0f, 1f)
                            UiFeedback.slider(t)
                            onChangeLatest.value(t)
                        }
                        var fine = false
                        var moved = false
                        var lastX = down.position.x
                        var fineValue = valueLatest.value
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (!fine && !moved && longReady) {
                                // 长按未移动: 进入微调, 起点=当前值
                                fine = true
                                fineUi = true
                                fineValue = valueLatest.value
                                lastX = down.position.x
                                haptics.performHapticFeedback(
                                    androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            }
                            val ch = ev.changes.firstOrNull { it.pressed } ?: break
                            ch.consume()
                            if (fine) {
                                val dx = ch.position.x - lastX
                                lastX = ch.position.x
                                // 5 个轨道宽 = 整个范围, 比直接拖精细 5 倍
                                fineValue = (fineValue + dx / (size.width * 5f)).coerceIn(0f, 1f)
                                UiFeedback.slider(fineValue)
                                onChangeLatest.value(fineValue)
                            } else {
                                if (kotlin.math.abs(ch.position.x - down.position.x) > slopPx) moved = true
                                if (moved) apply(ch.position)
                            }
                        }
                        pressing = false
                        UiFeedback.sliderReset()
                        if (!fine && !moved) apply(down.position)   // 轻点: 松手时设值
                        fineUi = false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(2.dp))) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    track()
                    val px = value * size.width
                    if (fineUi) {
                        drawRect(Ep.Accent, Offset(px - 2f, 0f), Size(4f, size.height),
                            style = Stroke(1.4.dp.toPx()))
                    } else {
                        drawRect(Color.White, Offset(px - 1.5f, 0f), Size(3f, size.height),
                            style = Stroke(1.2.dp.toPx()))
                    }
                }
            }
        }
        Text(valueText, color = if (fineUi) Color.White else Ep.Accent,
            fontSize = 9.sp, textAlign = TextAlign.End,
            modifier = Modifier.width(40.dp))
    }
}

// 框选子菜单：按旧 SelectShapeMenus 结构(176×392u → 137×306dp)
// 3 模式(方框/套索/魔棒, 带图标) + 框选画布/汇入图像/上次裁剪 + 本层蒙版/拉伸旋转/全部层/全部帧/复原变换
@Composable
fun SelectSubmenu(
    mode: Int,
    onMode: (Int) -> Unit,
    selActive: Boolean,
    onSelectAll: () -> Unit, onImport: () -> Unit, onPasteLastCut: () -> Unit,
    alphaLock: Boolean, onAlphaLock: (Boolean) -> Unit,
    stretchMode: Boolean, onStretchMode: (Boolean) -> Unit,
    perspectiveMode: Boolean, onPerspectiveMode: (Boolean) -> Unit,
    allLayers: Boolean, onAllLayers: (Boolean) -> Unit,
    allFrames: Boolean, onAllFrames: (Boolean) -> Unit,
    onReset: () -> Unit, onStretch: () -> Unit,
    onMore: () -> Unit = {},
    // 裁剪目标操作: 只有正在框选且已成功裁剪(浮起)时 cropReady=true 才可用
    cropReady: Boolean = false,
    onCropExport: () -> Unit = {}, onCropNewTab: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(180.dp).epMenuBackground(RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)).padding(6.dp)
    ) {
        SquareGrid(listOf(
            MenuBtn(5, i18n("方框选择"), 0, selected = mode == 0),
            MenuBtn(4, i18n("套索选择"), 1, selected = mode == 1),
            MenuBtn(3, i18n("魔棒选择"), 2, selected = mode == 2),
        )) { newMode ->
            // 选区抓取仅对方框选择有效; 切到套索/魔棒时自动关闭
            if (newMode != 0 && SelectionPrefs.autoGrab) {
                SelectionPrefs.setAutoGrab(false)
                ReplayHub.log(i18n("选区抓取 关"))
            }
            onMode(newMode)
        }
        Spacer(Modifier.height(6.dp))
        SquareGrid(listOf(
            MenuBtn(30, i18n("框选画布"), 0),
            MenuBtn(31, i18n("汇入图像"), 1),
            MenuBtn(32, i18n("上次裁剪"), 2),
            MenuBtn(33, i18n("复原变换"), 3, dim = !selActive),
            MenuBtn(80, i18n("裁剪导出"), 4, dim = !cropReady),
            MenuBtn(81, i18n("新标签打开"), 5, dim = !cropReady),
        )) { id ->
            when (id) {
                0 -> onSelectAll()
                1 -> onImport()
                2 -> onPasteLastCut()
                3 -> onReset()
                4 -> onCropExport()
                else -> onCropNewTab()
            }
        }
        Spacer(Modifier.height(6.dp))
        SelectSquareGrid(listOf(
            MenuBtn(57, i18n("本层蒙版"), 0, selected = alphaLock),
            MenuBtn(60, i18n("拉伸旋转"), 1, selected = stretchMode),
            MenuBtn(83, i18n("透视变形"), 2, selected = perspectiveMode),
            MenuBtn(58, i18n("全部层"), 3, selected = allLayers),
            MenuBtn(59, i18n("全部帧"), 4, selected = allFrames),
            // 透明叠加(默认关): 关=半透明像素落定直接覆盖; 开=over 混合
            MenuBtn(82, i18n("透明叠加"), 5, selected = SelectionBlendHub.alphaOverlay),
            // 放大镜(默认开): 选区时在选区旁显示放大镜窗口(原生绘制, 置位 selFlag bit64)
            MenuBtn(84, i18n("放大镜", "Magnifier", "Kaca pembesar", "Лупа"), 6, selected = SelectionPrefs.magnifier),
            // 选区抓取(开关, 仅方框选择): 开启后拉出方框选区松手自动收紧到选区内像素最大范围
            MenuBtn(85, i18n("选区抓取", "Selection grab", "Ambil seleksi", "Захват выбора"), 7,
                selected = SelectionPrefs.autoGrab && mode == 0, dim = mode != 0),
        )) { id ->
            when (id) {
                0 -> onAlphaLock(!alphaLock)
                1 -> {
                    val next = !stretchMode
                    if (next) onPerspectiveMode(false)
                    onStretchMode(next)
                }
                2 -> onPerspectiveMode(!perspectiveMode)
                3 -> onAllLayers(!allLayers)
                4 -> onAllFrames(!allFrames)
                5 -> {
                    SelectionBlendHub.toggle()
                    ReplayHub.log(
                        if (SelectionBlendHub.alphaOverlay) i18n("透明叠加 开") else i18n("透明叠加 关")
                    )
                }
                6 -> {
                    val next = !SelectionPrefs.magnifier
                    SelectionPrefs.setMagnifier(next)
                    ReplayHub.log(if (next) i18n("放大镜 开") else i18n("放大镜 关"))
                }
                else -> {
                    if (mode == 0) {
                        val next = !SelectionPrefs.autoGrab
                        SelectionPrefs.setAutoGrab(next)
                        ReplayHub.log(if (next) i18n("选区抓取 开") else i18n("选区抓取 关"))
                    }
                }
            }
        }
    }
}

// 图标 84(放大镜)只定义在 EpIcon; 其余 >=50 的图标仍走 SubIcon,
// 避免 SquareBtn 把 84 交给 SubIcon 兜底(圆环+圆点)而画不出放大镜。
@Composable
private fun SelectGridBtn(btn: MenuBtn, onClick: (Int) -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val bg by animateColorAsState(
        if (btn.selected) Ep.HighlightSel else Ep.Panel2, tween(150), label = "sq-bg"
    )
    val line by animateColorAsState(
        if (btn.selected) Ep.HighlightSel else Ep.Line, tween(150), label = "sq-line"
    )
    Column(
        Modifier.size(38.dp)
            .epButtonSurface(bg, RoundedCornerShape(4.dp), 0.dp)
            .border(1.dp, line, RoundedCornerShape(4.dp))
            .epClickable(interactionSource = src, indication = null) { onClick(btn.id) }
            .pressScale(src, pressedScale = 0.92f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val tint = if (btn.selected) Color.Black else if (btn.dim) Ep.Sub else Ep.Text
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (btn.icon == 84 || btn.icon == 85) EpIcon(btn.icon, tint, size = 17.dp, enabled = !btn.dim)
            else if (btn.icon >= 50) SubIcon(btn.icon, tint, size = 17.dp)
            else EpIcon(btn.icon, tint, size = 17.dp, enabled = !btn.dim)
        }
        Spacer(Modifier.height(1.dp))
        val compact = !I18n.isChinese()
        Text(
            btn.label,
            color = if (btn.selected) Color.Black else if (btn.dim) Ep.Sub else Ep.Text,
            fontSize = if (compact) 6.2.sp else 8.sp,
            lineHeight = if (compact) 6.6.sp else 8.sp,
            maxLines = if (compact) 2 else 1,
            softWrap = compact,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

@Composable
private fun SelectSquareGrid(items: List<MenuBtn>, onClick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { SelectGridBtn(it, onClick) }
            }
        }
    }
}

@Composable
private fun ModeRow(icon: Int, label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(25.dp)
            .epButtonSurface(if (selected) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(3.dp), 0.dp)
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EpIcon(icon, if (selected) Color.Black else Ep.Text, size = 14.dp)
        Spacer(Modifier.width(5.dp))
        Text(label, color = if (selected) Color.Black else Ep.Text, fontSize = 10.sp)
    }
}

@Composable
private fun IconMenuRow(icon: Int, label: String, dim: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(25.dp)
            .epButtonSurface(Ep.Panel2, RoundedCornerShape(3.dp), 0.dp)
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EpIcon(icon, if (dim) Ep.Sub else Ep.Text, size = 14.dp, enabled = !dim)
        Spacer(Modifier.width(5.dp))
        Text(label, color = if (dim) Ep.Sub else Ep.Text, fontSize = 10.sp)
    }
}

@Composable
private fun ToggleTextRow(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(25.dp)
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text((if (on) "● " else "○ ") + label, color = Ep.Text, fontSize = 10.sp)
    }
}

// 拉伸旋转对话框: 百分比拉伸(最近邻) + 90°/翻转; 旧自由手柄后续接入
@Composable
fun StretchDialog(
    onApply: (Int, Int) -> Unit, onClose: () -> Unit,
    onRotate: (Int) -> Unit = {}, onFlip: (Boolean) -> Unit = {},
) {
    var wPct by remember { mutableFloatStateOf(100f) }
    var hPct by remember { mutableFloatStateOf(100f) }
    Column(
        Modifier.width(300.dp).epMenuBackground(RoundedCornerShape(4.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(4.dp)).padding(14.dp)
    ) {
        Text(i18n("拉伸旋转"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        SubSlider(i18n("宽"), (wPct - 10f) / 390f, "${wPct.roundToInt()}%",
            { f -> wPct = (10f + f * 390f).roundToInt().toFloat() }) {
            drawRect(Color(0xFF30363D)); drawRect(Brush.horizontalGradient(listOf(Ep.Panel2, Ep.Accent)))
        }
        Spacer(Modifier.height(6.dp))
        SubSlider(i18n("高"), (hPct - 10f) / 390f, "${hPct.roundToInt()}%",
            { f -> hPct = (10f + f * 390f).roundToInt().toFloat() }) {
            drawRect(Color(0xFF30363D)); drawRect(Brush.horizontalGradient(listOf(Ep.Panel2, Ep.Accent)))
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DialogBtn(i18n("左转90°"), Modifier.weight(1f)) { onRotate(3) }
            DialogBtn(i18n("右转90°"), Modifier.weight(1f)) { onRotate(1) }
            DialogBtn(i18n("左右翻"), Modifier.weight(1f)) { onFlip(true) }
            DialogBtn(i18n("上下翻"), Modifier.weight(1f)) { onFlip(false) }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(34.dp).epButtonSurface(Ep.Panel2, RoundedCornerShape(3.dp), 0.dp)
                    .epClickable(interactionSource = null, indication = null) { onClose() },
                contentAlignment = Alignment.Center
            ) { Text(i18n("取消"), color = Ep.Text, fontSize = 11.sp) }
            Box(
                Modifier.weight(1f).height(34.dp).epButtonSurface(Ep.Accent, RoundedCornerShape(3.dp), 0.dp)
                    .epClickable(interactionSource = null, indication = null) { onApply(wPct.roundToInt(), hPct.roundToInt()); onClose() },
                contentAlignment = Alignment.Center
            ) { Text(i18n("确认"), color = Ep.Bg, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun DialogBtn(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(30.dp).epButtonSurface(Ep.Panel2, RoundedCornerShape(3.dp), 0.dp)
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(label, color = Ep.Text, fontSize = 9.sp) }
}

// 更多工具菜单(旧 ShowMoreToolsMenu 已接项): 重回中心/翻转横向/翻转纵向/灰度/藏色
@Composable
fun MoreToolsMenu(
    onFit: () -> Unit, onFlipH: () -> Unit, onFlipV: () -> Unit,
    onGray: () -> Unit, onHideColor: () -> Unit,
    recordOn: Boolean = false, recordCount: Int = 0, onRecord: (Boolean) -> Unit = {},
    onLevels: () -> Unit = {},
    minimapOn: Boolean = false, onMinimapOn: (Boolean) -> Unit = {},
    refOn: Boolean = false, onRefOn: (Boolean) -> Unit = {},
    chkOn: Boolean = true, onChk: (Boolean) -> Unit = {},
    gridOn: Boolean = true, onGrid: (Boolean) -> Unit = {},
    onText: () -> Unit = {},
    canvasW: Int = 0, canvasH: Int = 0,
    onClose: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(180.dp).epMenuBackground(RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp)).padding(8.dp)
    ) {
        Text(i18n("更多工具"), color = Ep.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        SquareGrid(listOf(
            MenuBtn(61, i18n("重回中心"), 0),
            MenuBtn(63, i18n("翻转横向"), 1),
            MenuBtn(64, i18n("翻转纵向"), 2),
            MenuBtn(62, i18n("灰度"), 3, selected = GrayViewPrefs.on),
            MenuBtn(65, i18n("藏色"), 4),
            MenuBtn(52, if (recordOn) i18n("记录中") else i18n("记录过程"), 5, selected = recordOn),
            MenuBtn(45, i18n("色阶"), 6),
            MenuBtn(71, i18n("小地图"), 7, selected = minimapOn),
            MenuBtn(72, i18n("参考图"), 8, selected = refOn),
            MenuBtn(74, i18n("棋盘格"), 9, selected = chkOn),
            MenuBtn(73, i18n("网格"), 10, selected = gridOn),
            MenuBtn(93, i18n("标尺"), 13, selected = RulerPrefs.canvasOn),
            MenuBtn(94, i18n("背景板"), 14, selected = BackgroundPlateHub.state(false).on),
        )) { id ->
            when (id) {
                0 -> onFit()
                1 -> onFlipH()
                2 -> onFlipV()
                3 -> GrayViewPrefs.toggle()
                4 -> onHideColor()
                6 -> onLevels()
                7 -> onMinimapOn(!minimapOn)
                8 -> onRefOn(!refOn)
                9 -> onChk(!chkOn)
                10 -> onGrid(!gridOn)
                13 -> RulerPrefs.changeOn(false, !RulerPrefs.canvasOn)
                14 -> {
                    BackgroundPlateHub.show(false, canvasW, canvasH)
                    onClose()
                }
                else -> onRecord(!recordOn)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            // 横屏模式: 点按显式切换到横屏模式(不再用竖屏锁/自动旋转)
            SquareBtn(66, i18n("横屏模式", "Landscape mode", "Mode lanskap", "Ландшафтный режим"),
                { onClose(); ScreenOrientationHub.onEnterLandscape?.invoke() })
            // 标签栏显示开关(默认打开), 直接改全局 TabBarPrefs, 由 MainActivity 持久化
            SquareBtn(79, i18n("标签栏"), { TabBarPrefs.toggle() }, selected = TabBarPrefs.visible)
        }
    }
}

@Composable
private fun MenuRow(label: String, dim: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(30.dp)
            .epButtonSurface(Ep.Panel2, RoundedCornerShape(3.dp), 0.dp)
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(label, color = if (dim) Ep.Sub else Ep.Text, fontSize = 11.sp)
    }
}
