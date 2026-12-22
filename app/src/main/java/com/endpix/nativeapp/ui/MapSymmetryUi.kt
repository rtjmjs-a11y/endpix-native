/**
 * 地图编辑器「对称绘制」UI:
 *  - [MapSymmetryDialog]: 更多工具 → 对称绘制 的全屏扁平弹窗(开关 / 2·4 对称 / 角度 / 示意图).
 *  - [MapSymmetryOverlay]: 画布上的对称轴浮层(纯 Canvas, 不吃触摸).
 *
 * 状态统一读写 [MapSymmetryHub](on/mode/angle/showPanel).
 * 坐标系: 屏幕 y 向下; 第一条对称轴方向 u1 = (-sin(angle), cos(angle)),
 * 等价于 [MapSymmetryHub.axisRadians] = 90° + angle 的 (cos, sin), 与原生引擎一致:
 * angle=0° → u1=(0,1) 竖直轴(左右镜像); angle=90° → u1=(-1,0) 水平轴(上下镜像).
 * 反射公式(相对中心 v, 对单位方向 u 的轴): v' = 2*(v·u)u - v.
 */
package com.endpix.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 对称绘制设置弹窗:
 *  - 开关: 启用/关闭对称绘制
 *  - 模式: 2对称(1 条对称轴) / 4对称(2 条互相垂直的对称轴)
 *  - 角度: 0..180° 滑块 + 0/45/90/135/180 快捷角度
 *  - 实时示意图: 操作点 + 镜像点 + 对称轴
 * 扁平 Ep 风格: 全屏遮罩(0.55 黑) + 340dp 居中面板, 点遮罩/返回不关闭,
 * 只能点红色 ✕ 或底部「关闭/完成」按钮关闭.
 */
@Composable
fun MapSymmetryDialog() {
    if (!MapSymmetryHub.showPanel) return

    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        val cfg = LocalConfiguration.current
        // 面板高度不超过屏幕安全高度(留出上下边距), 内容区在内部滚动
        val maxPanelH = (cfg.screenHeightDp * 0.92f).dp
        val scroll = rememberScrollState()

        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                // 吃点击: 点遮罩不关闭
                .clickable(interactionSource = null, indication = null) { },
        ) {
            Column(
                Modifier.align(Alignment.Center)
                    .width(340.dp)
                    .heightIn(max = maxPanelH)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    // 面板吃点击: 点空白处不关闭
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(12.dp),
            ) {
                // ---- 标题行: 标题 + 红色 ✕ 关闭 ----
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        i18n("对称绘制", "Symmetry drawing", "Gambar simetri", "Симметричный рисунок"),
                        color = Ep.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.weight(1f))
                    EpIcon(
                        36, Ep.DangerSoft,
                        modifier = Modifier
                            .epClickable(interactionSource = null, indication = null) {
                                MapSymmetryHub.showPanel = false
                            }
                            .padding(horizontal = 6.dp),
                        size = 16.dp,
                    )
                }
                Text(
                    i18n(
                        "一次落笔同时镜像到对称位置",
                        "Each stroke is mirrored to its symmetric position",
                        "Setiap sapuan dicerminkan ke posisi simetris",
                        "Каждый штрих отражается в своем симметричном положении.",
                    ),
                    color = Ep.Sub,
                    fontSize = 8.5.sp,
                    lineHeight = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
                Spacer(Modifier.height(8.dp))

                // ---- 内容区: 超出高度时在面板内滚动 ----
                Column(
                    Modifier.fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scroll),
                ) {
                    // 启用开关卡片(整行可点)
                    SymEnableCard()
                    Spacer(Modifier.height(10.dp))

                    // 未启用时仍可调整(方便先调再开), 仅略微压暗
                    Column(
                        Modifier.fillMaxWidth()
                            .alpha(if (MapSymmetryHub.on) 1f else 0.9f),
                    ) {
                        // ---- 模式选择 ----
                        Text(
                            i18n("对称模式", "Symmetry mode", "Mode simetri", "Режим симметрии"),
                            color = Ep.Text,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(5.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SymModeCard(
                                title = i18n("2对称", "2-way", "Simetri 2", "2-сторонний"),
                                subtitle = i18n(
                                    "1 条对称轴 · 左右镜像",
                                    "1 axis · left-right mirror",
                                    "1 sumbu · cermin kiri-kanan",
                                    "1 ось · зеркало левое-правое",
                                ),
                                selected = MapSymmetryHub.mode != 4,
                                modifier = Modifier.weight(1f),
                            ) { MapSymmetryHub.setMode(2) }
                            SymModeCard(
                                title = i18n("4对称", "4-way", "Simetri 4", "4-сторонний"),
                                subtitle = i18n(
                                    "2 条垂直对称轴 · 四象限镜像",
                                    "2 perpendicular axes · 4 quadrants",
                                    "2 sumbu tegak lurus · 4 kuadran",
                                    "2 перпендикулярные оси · 4 квадранта",
                                ),
                                selected = MapSymmetryHub.mode == 4,
                                modifier = Modifier.weight(1f),
                            ) { MapSymmetryHub.setMode(4) }
                        }
                        Spacer(Modifier.height(10.dp))

                        // ---- 角度调节 ----
                        val angle = MapSymmetryHub.angle
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                i18n("对称角度", "Symmetry angle", "Sudut simetri", "Угол симметрии"),
                                color = Ep.Text,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                "${angle.roundToInt()}°",
                                color = Ep.Accent,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        EpSlider(
                            value = angle,
                            onChange = { MapSymmetryHub.setAngle(it) },
                            onChangeFinished = {
                                // 再 setAngle 一次并强制 push, 确保松手后值落盘
                                MapSymmetryHub.setAngle(MapSymmetryHub.angle)
                                MapSymmetryHub.push()
                            },
                            valueRange = 0f..180f,
                            height = 22.dp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            i18n(
                                "0°=竖直对称轴(左右镜像) · 45°=斜线对称 · 90°=水平对称轴(上下镜像)",
                                "0°=vertical axis (left/right) · 45°=diagonal · 90°=horizontal axis (up/down)",
                                "0°=sumbu vertikal (kiri/kanan) · 45°=diagonal · 90°=sumbu horizontal (atas/bawah)",
                                "0°=вертикальная ось (влево/вправо) · 45°=диагональ · 90°=горизонтальная ось (вверх/вниз)",
                            ),
                            color = Ep.Sub,
                            fontSize = 7.5.sp,
                            lineHeight = 10.5.sp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (deg in intArrayOf(0, 45, 90, 135, 180)) {
                                SymAngleChip(
                                    label = "$deg°",
                                    selected = abs(angle - deg) < 0.5f,
                                    modifier = Modifier.weight(1f),
                                ) { MapSymmetryHub.setAngle(deg.toFloat()) }
                            }
                        }
                        Spacer(Modifier.height(10.dp))

                        // ---- 可视化示意图 ----
                        SymPreviewCard()
                    }
                }

                Spacer(Modifier.height(10.dp))

                // ---- 底部按钮行: 关闭(次按钮) / 完成(主按钮) ----
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SymDialogBtn(
                        label = i18n("关闭", "Close", "Tutup", "Закрывать"),
                        primary = false,
                        modifier = Modifier.weight(1f),
                    ) { MapSymmetryHub.showPanel = false }
                    SymDialogBtn(
                        label = i18n("完成", "Done", "Selesai", "Сделанный"),
                        primary = true,
                        modifier = Modifier.weight(1f),
                    ) { MapSymmetryHub.showPanel = false }
                }
            }
        }
    }
}

/** 启用对称绘制卡片: 左侧标题+说明, 右侧扁平开关; 整行/开关都可点. */
@Composable
private fun SymEnableCard() {
    val shape = RoundedCornerShape(4.dp)
    Row(
        Modifier.fillMaxWidth()
            .background(Ep.Panel2, shape)
            .border(1.dp, Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) {
                MapSymmetryHub.setOn(!MapSymmetryHub.on)
            }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                i18n("启用对称绘制", "Enable symmetry drawing", "Aktifkan gambar simetri", "Включить симметричное рисование"),
                color = Ep.Text,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(1.dp))
            Text(
                i18n(
                    "画笔/橡皮/油漆桶/图形/中心块落笔都会对称",
                    "Brush/eraser/bucket/shape/center-block strokes all mirror",
                    "Kuas/penghapus/ember/bentuk/blok tengah semuanya dicerminkan",
                    "Мазки кистью/ластиком/ведром/формой/центральным блоком – все зеркально",
                ),
                color = Ep.Sub,
                fontSize = 8.sp,
                lineHeight = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.width(8.dp))
        SymFlatSwitch(checked = MapSymmetryHub.on) {
            MapSymmetryHub.setOn(!MapSymmetryHub.on)
        }
    }
}

/** 扁平开关(与导出弹窗同款样式): 36×20dp 轨道 + 14dp 圆点, 选中填充 Ep.Accent. */
@Composable
private fun SymFlatSwitch(checked: Boolean, onClick: () -> Unit) {
    val trackShape = RoundedCornerShape(10.dp)
    Box(
        Modifier.width(36.dp).height(20.dp)
            .background(if (checked) Ep.Accent.copy(alpha = 0.28f) else Ep.Panel, trackShape)
            .border(1.dp, if (checked) Ep.Accent else Ep.Line, trackShape)
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(2.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier.size(14.dp)
                .background(if (checked) Ep.Accent else Ep.Sub, RoundedCornerShape(7.dp)),
        )
    }
}

/** 模式卡片: 2对称 / 4对称; 选中 = Ep.Accent 底黑字. */
@Composable
private fun SymModeCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Column(
        modifier.heightIn(min = 48.dp)
            .background(if (selected) Ep.Accent else Ep.Panel2, shape)
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            title,
            color = if (selected) Color.Black else Ep.Text,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.height(1.dp))
        Text(
            subtitle,
            color = if (selected) Color.Black.copy(alpha = 0.72f) else Ep.Sub,
            fontSize = 7.5.sp,
            lineHeight = 10.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 快捷角度胶囊: 0° / 45° / 90° / 135° / 180°, 当前值高亮. */
@Composable
private fun SymAngleChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier.height(24.dp)
            .background(if (selected) Ep.Accent else Ep.Panel2, shape)
            .border(1.dp, if (selected) Ep.Accent else Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Color.Black else Ep.Text,
            fontSize = 8.5.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 可视化示意图: 深色卡片 + Canvas.
 * 画中心十字参考、对称轴(4对称多一条垂直轴)、操作点(白色方块)以及按反射公式
 * 算出的镜像点(2对称 1 个, 4对称 3 个: 轴1/轴2/双反射)与连线.
 * 操作点固定在中心左上侧(按卡片短边缩放), 保证任意角度镜像点都落在卡片内.
 */
@Composable
private fun SymPreviewCard() {
    val shape = RoundedCornerShape(4.dp)
    val mode = MapSymmetryHub.mode
    val angle = MapSymmetryHub.angle
    Box(
        Modifier.fillMaxWidth().height(150.dp)
            .background(Ep.Panel2, shape)
            .border(1.dp, Ep.Line, shape)
            .padding(6.dp),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val center = Offset(w / 2f, h / 2f)

            // 第一条对称轴: axisRadians = 90° + angle → (cos, sin) = (-sin(angle), cos(angle))
            val rad = Math.toRadians(90.0 + angle.toDouble())
            val u1x = cos(rad).toFloat()
            val u1y = sin(rad).toFloat()
            // 第二条对称轴: (-u1.y, u1.x), 与第一条垂直
            val u2x = -u1y
            val u2y = u1x
            val axis2Color = Color(0xFFFFD24A)

            clipRect(0f, 0f, w, h) {
                // 中心十字参考
                val guide = Ep.Sub.copy(alpha = 0.20f)
                drawLine(guide, Offset(0f, center.y), Offset(w, center.y), strokeWidth = 1f)
                drawLine(guide, Offset(center.x, 0f), Offset(center.x, h), strokeWidth = 1f)

                // 对称轴贯穿卡片
                val reach = hypot(w.toDouble(), h.toDouble()).toFloat()
                drawLine(
                    Ep.Accent.copy(alpha = 0.85f),
                    Offset(center.x - u1x * reach, center.y - u1y * reach),
                    Offset(center.x + u1x * reach, center.y + u1y * reach),
                    strokeWidth = 2f,
                    cap = StrokeCap.Round,
                )
                if (mode == 4) {
                    drawLine(
                        axis2Color.copy(alpha = 0.85f),
                        Offset(center.x - u2x * reach, center.y - u2y * reach),
                        Offset(center.x + u2x * reach, center.y + u2y * reach),
                        strokeWidth = 1.5f,
                        cap = StrokeCap.Round,
                    )
                }

                // 原始操作点: 中心左上侧固定位置(按短边缩放, 四向反射不出卡片)
                val r0 = minOf(w, h) * 0.34f
                val p0 = Offset(center.x - r0 * 0.93f, center.y - r0 * 0.38f)
                val v0 = Offset(p0.x - center.x, p0.y - center.y)

                // 相对中心 v 对单位方向 u 的轴反射: v' = 2*(v·u)u - v
                fun reflect(v: Offset, ux: Float, uy: Float): Offset {
                    val d = v.x * ux + v.y * uy
                    return Offset(2f * d * ux - v.x, 2f * d * uy - v.y)
                }

                fun at(v: Offset): Offset = Offset(center.x + v.x, center.y + v.y)

                val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 3f), 0f)
                val dotR = 4.dp.toPx()
                val mirror1Color = Ep.Accent
                val mirror2Color = axis2Color
                val mirror12Color = Color(0xFF7EE787)

                fun drawMirror(src: Offset, dst: Offset, color: Color) {
                    // 连线: 原操作点 → 镜像点(虚线)
                    drawLine(
                        color.copy(alpha = 0.55f), src, dst,
                        strokeWidth = 1.1f, pathEffect = dash,
                    )
                    drawCircle(color, dotR, dst)
                }

                val m1v = reflect(v0, u1x, u1y)
                val m1 = at(m1v)
                drawMirror(p0, m1, mirror1Color)

                if (mode == 4) {
                    val m2v = reflect(v0, u2x, u2y)
                    val m2 = at(m2v)
                    drawMirror(p0, m2, mirror2Color)
                    // 双反射 = 先轴1再轴2(等价旋转 180°)
                    val m12v = reflect(m1v, u2x, u2y)
                    val m12 = at(m12v)
                    drawMirror(p0, m12, mirror12Color)
                }

                // 原始操作点: 白色小方块 + 深色描边
                val s = 7.dp.toPx()
                val tl = Offset(p0.x - s / 2f, p0.y - s / 2f)
                drawRect(Color.White, topLeft = tl, size = Size(s, s))
                drawRect(Ep.Bg.copy(alpha = 0.85f), topLeft = tl, size = Size(s, s), style = Stroke(1f))

                // 中心定位点 + 小圆环
                drawCircle(Ep.Accent, 3.2f, center)
                drawCircle(Ep.Accent.copy(alpha = 0.55f), 6.5f, center, style = Stroke(1.2f))
            }
        }
    }
}

/** 底部按钮: 关闭(次按钮 Ep.Panel2) / 完成(主按钮 Ep.Accent 黑字). */
@Composable
private fun SymDialogBtn(
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier.height(34.dp)
            .background(if (primary) Ep.Accent else Ep.Panel2, shape)
            .border(1.dp, if (primary) Ep.Accent else Ep.Line, shape)
            .epClickable(interactionSource = null, indication = null) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (primary) Color.Black else Ep.Text,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

// =====================================================================================
// 画布浮层: 对称轴
// =====================================================================================

/**
 * 地图画布上的对称轴浮层: 仅 [MapSymmetryHub.on] 时组合/轮询, 纯 Canvas 不吃触摸.
 *
 * 仿照 [MapShapeOverlay] 的 withFrameNanos 轮询: 每帧在协程里取 [MapInput.view]
 * ([zoom, panX, panY, vw, vh, inL, inT]) 与 MapSymmetryHub.mode/angle, 只有视口/
 * 模式/角度真的变化才发布新快照; 不在组合里读 view, 平移缩放不触发重组.
 * 地图内容屏幕矩形 = sx(0), sy(0) .. sx(W), sy(H), 其中 W=cols*tileW, H=rows*tileH,
 * sx(cx) = (cx - panX) * zoom + inL; 只在 clipRect(地图内容矩形) 内画轴.
 */
@Composable
fun MapSymmetryOverlay(modifier: Modifier = Modifier) {
    // 未开启 → 整层不组合, 不轮询也不绘制
    if (!MapSymmetryHub.on) return
    val tab = MapHub.activeTab() ?: return
    // 当前工作区(地图 / 平铺化草稿 / 组装块草稿)的列行数
    val cols: Int
    val rows: Int
    when (MapHub.draftKind) {
        1 -> {
            cols = tab.draftTilingW
            rows = tab.draftTilingH
        }
        2 -> {
            cols = tab.draftAssembleW
            rows = tab.draftAssembleH
        }
        else -> {
            cols = tab.wTiles
            rows = tab.hTiles
        }
    }
    val tileW = tab.tileW
    val tileH = tab.tileH
    if (cols <= 0 || rows <= 0 || tileW <= 0 || tileH <= 0) return

    // 当前视口/模式/角度快照; 只在变化时整体替换
    var frame by remember { mutableStateOf(SymOverlayFrame(null, 0, 0f)) }

    LaunchedEffect(Unit) {
        var last: SymOverlayFrame? = null
        while (true) {
            withFrameNanos { }
            // 关闭瞬间(重组尚未取消本 effect)不调原生
            if (!MapSymmetryHub.on) continue
            val v = try {
                MapInput.view?.invoke()
            } catch (_: Throwable) {
                null
            }
            val view = if (v != null && v.size >= 7) v else null
            // 在循环里读 mode/angle, 因此不需要在组合里读它们
            val mode = MapSymmetryHub.mode
            val angle = MapSymmetryHub.angle
            val prev = last
            if (prev != null && prev.mode == mode && prev.angle == angle &&
                sameSymView(prev.view, view)
            ) {
                continue
            }
            val next = SymOverlayFrame(view?.copyOf(7), mode, angle)
            last = next
            frame = next
        }
    }

    Canvas(modifier.fillMaxSize()) {
        if (!MapSymmetryHub.on) return@Canvas
        val f = frame
        val v = f.view ?: return@Canvas
        if (v.size < 7) return@Canvas
        val zoom = v[0]
        if (zoom <= 0.0001f) return@Canvas
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        if (cols <= 0 || rows <= 0 || tileW <= 0 || tileH <= 0) return@Canvas

        val panX = v[1]
        val panY = v[2]
        val inL = v[5]
        val inT = v[6]
        // 地图内容像素尺寸 W=cols*tileW, H=rows*tileH; 中心 = (W/2, H/2)
        val mapW = cols.toFloat() * tileW
        val mapH = rows.toFloat() * tileH
        if (mapW <= 0f || mapH <= 0f) return@Canvas

        // canvas 像素 → 屏幕像素(与 MapShapeOverlay 同一套视口变换)
        fun sx(cx: Float): Float = (cx - panX) * zoom + inL
        fun sy(cy: Float): Float = (cy - panY) * zoom + inT

        val left = sx(0f)
        val top = sy(0f)
        val right = sx(mapW)
        val bottom = sy(mapH)
        if (right <= left || bottom <= top) return@Canvas

        val cx = sx(mapW * 0.5f)
        val cy = sy(mapH * 0.5f)

        // 第一条对称轴方向(与原生引擎一致): (cos(90°+angle), sin(90°+angle))
        // angle=0° → (0,1) 竖直轴; angle=90° → (-1,0) 水平轴
        val rad = Math.toRadians(90.0 + f.angle.toDouble())
        val ux = cos(rad).toFloat()
        val uy = sin(rad).toFloat()
        // 第二条垂直对称轴方向: (-u1.y, u1.x)
        val vx = -uy
        val vy = ux

        // 轴线延伸长度: 中心到画布四角的最远距离(被 clipRect 裁到地图内容矩形内)
        val reach = maxOf(
            hypot(cx.toDouble(), cy.toDouble()).toFloat(),
            hypot((size.width - cx).toDouble(), cy.toDouble()).toFloat(),
            hypot(cx.toDouble(), (size.height - cy).toDouble()).toFloat(),
            hypot((size.width - cx).toDouble(), (size.height - cy).toDouble()).toFloat(),
        ) + 4f

        // 只在地图内容屏幕矩形内画(不画到地图外)
        clipRect(left, top, right, bottom) {
            // 第一条对称轴: Ep.Accent 半透明实线
            drawLine(
                Ep.Accent.copy(alpha = 0.85f),
                Offset(cx - ux * reach, cy - uy * reach),
                Offset(cx + ux * reach, cy + uy * reach),
                strokeWidth = 2f,
                cap = StrokeCap.Round,
            )
            // 4对称: 第二条垂直对称轴(暖黄, 略淡)
            if (f.mode == 4) {
                drawLine(
                    Color(0xFFFFD24A).copy(alpha = 0.85f),
                    Offset(cx - vx * reach, cy - vy * reach),
                    Offset(cx + vx * reach, cy + vy * reach),
                    strokeWidth = 1.6f,
                    cap = StrokeCap.Round,
                )
            }
            // 中心定位点 + 两个小圆环
            val c = Offset(cx, cy)
            drawCircle(Color.White.copy(alpha = 0.95f), 3.5f, c)
            drawCircle(Ep.Accent.copy(alpha = 0.9f), 7.5f, c, style = Stroke(1.5f))
            drawCircle(Ep.Accent.copy(alpha = 0.4f), 12f, c, style = Stroke(1.2f))
        }
    }
}

/** 一帧对称轴浮层快照(整体替换, 便于和上一帧做内容比较). */
private class SymOverlayFrame(
    val view: FloatArray?,   // [zoom, panX, panY, vw, vh, inL, inT]
    val mode: Int,
    val angle: Float,
)

/** 只比较前 7 个分量; 视口数据每次都是原生新分配的数组, 不能用引用相等. */
private fun sameSymView(a: FloatArray?, b: FloatArray?): Boolean {
    if (a == null || b == null) return a == null && b == null
    if (a.size < 7 || b.size < 7) return false
    for (i in 0 until 7) {
        if (a[i] != b[i]) return false
    }
    return true
}
