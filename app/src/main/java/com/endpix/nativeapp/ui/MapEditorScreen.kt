package com.endpix.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 地图视口手势 → 原生。MainActivity 注入。 */
object MapInput {
    var down: ((Float, Float) -> Unit)? = null
    var move: ((Float, Float) -> Unit)? = null
    var up: ((Float, Float) -> Unit)? = null
    var cancel: ((Float, Float) -> Unit)? = null
    var pan: ((Float, Float) -> Unit)? = null
    var zoomBegin: ((Float, Float) -> Unit)? = null
    var zoomTo: ((Float, Float, Float) -> Unit)? = null
    var zoomEnd: (() -> Unit)? = null
}

private suspend fun PointerInputScope.mapGestures() {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val t = SystemClock.uptimeMillis()
        var painting = MapHub.tool != 4
        if (painting) MapInput.down?.invoke(down.position.x, down.position.y)
        var lastX = down.position.x
        var lastY = down.position.y
        var pinching = false
        var zoomAcc = 1f
        var panX = 0f
        var panY = 0f
        while (true) {
            val ev = awaitPointerEvent()
            val pressed = ev.changes.count { it.pressed }
            if (!pinching && pressed >= 2) {
                if (painting) {
                    MapInput.cancel?.invoke(lastX, lastY)
                    painting = false
                }
                val c = ev.calculateCentroid(useCurrent = true)
                MapInput.zoomBegin?.invoke(c.x, c.y)
                pinching = true
                zoomAcc = 1f
                panX = 0f; panY = 0f
                ev.changes.forEach { it.consume() }
                continue
            }
            if (pinching) {
                val zoom = ev.calculateZoom()
                val c = ev.calculateCentroid(useCurrent = true)
                if (zoom.isFinite() && zoom > 0f) zoomAcc *= zoom
                MapInput.zoomTo?.invoke(zoomAcc, c.x, c.y)
                ev.changes.forEach { it.consume() }
                if (pressed == 0) {
                    MapInput.zoomEnd?.invoke()
                    break
                }
                continue
            }
            if (painting) {
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull()
                if (ch == null) break
                if (ch.pressed) {
                    if (ch.position.x != lastX || ch.position.y != lastY) {
                        MapInput.move?.invoke(ch.position.x, ch.position.y)
                        lastX = ch.position.x; lastY = ch.position.y
                    }
                } else {
                    MapInput.up?.invoke(ch.position.x, ch.position.y)
                    painting = false
                    break
                }
            } else {
                // 手型工具: 单指平移
                val pan = ev.calculatePan()
                if (pan.x != 0f || pan.y != 0f) MapInput.pan?.invoke(pan.x, pan.y)
                ev.changes.forEach { it.consume() }
                if (pressed == 0) break
            }
        }
    }
}

@Composable
fun MapEditorScreen() {
    if (!MapHub.visible) return
    BackHandler { MapHub.onExit?.invoke() }
    LaunchedEffect(Unit) {
        while (true) {
            MapHub.onRefresh?.invoke()
            delay(300)
        }
    }
    Box(Modifier.fillMaxSize()) {
        // 视口手势层(最底): 面板在它上面, 点面板不会落笔
        Box(Modifier.fillMaxSize().pointerInput(Unit) { mapGestures() })

        // 顶部状态条(标签栏下方)
        Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth()
                .padding(start = 6.dp, end = 6.dp, top = 78.dp)
                .height(30.dp)
                .background(Color(0xE6161B22), RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                .clickable(interactionSource = null, indication = null) { }
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val tab = MapHub.activeTab()
            Text(tab?.name ?: "地图", color = Ep.Text, fontSize = 10.sp, maxLines = 1)
            Spacer(Modifier.width(6.dp))
            Text(
                tab?.let { "${it.wTiles}×${it.hTiles} · ${it.tileW}px" } ?: "",
                color = Ep.Sub, fontSize = 8.sp, maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            MapTextBtn("撤销", MapHub.undoCount > 0) { MapHub.onUndo?.invoke() }
            MapTextBtn("重做", MapHub.redoCount > 0) { MapHub.onRedo?.invoke() }
            MapTextBtn("图层", true) { MapHub.showLayers = !MapHub.showLayers }
            MapTextBtn("保存", true) { MapHub.onSave?.invoke() }
            MapTextBtn("✕", true) { MapHub.onExit?.invoke() }
        }

        // 左侧工具列
        Column(
            Modifier.align(Alignment.CenterStart).padding(start = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SquareBtn(0, "画笔", { MapHub.chooseTool(0) }, selected = MapHub.tool == 0)
            SquareBtn(0, "橡皮", { MapHub.chooseTool(1) }, selected = MapHub.tool == 1)
            SquareBtn(0, "油漆桶", { MapHub.chooseTool(2) }, selected = MapHub.tool == 2)
            SquareBtn(0, "取色", { MapHub.chooseTool(3) }, selected = MapHub.tool == 3)
            SquareBtn(0, "移动", { MapHub.chooseTool(4) }, selected = MapHub.tool == 4)
        }

        // 底部瓦片选择条
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 18.dp)
                .background(Color(0xE6161B22), RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                .padding(6.dp)
        ) {
            val bmp = MapHub.tileset
            if (bmp == null || MapHub.tsCols <= 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("还没有瓦片集", color = Ep.Sub, fontSize = 9.sp)
                    Spacer(Modifier.weight(1f))
                    MapTextBtn("Base64", true) { MapHub.showBase64 = true }
                    Spacer(Modifier.width(4.dp))
                    MapTextBtn("导入瓦片集", true) { MapHub.onPickTileset?.invoke() }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("瓦片", color = Ep.Sub, fontSize = 8.sp)
                    Spacer(Modifier.width(6.dp))
                    val img = remember(bmp) { bmp.asImageBitmap() }
                    LazyRow(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        items(count = MapHub.tsCols * MapHub.tsRows) { i ->
                            val col = i % MapHub.tsCols
                            val row = i / MapHub.tsCols
                            val sx = MapHub.tsMargin + col * (MapHub.tsTileW + MapHub.tsSpacing)
                            val sy = MapHub.tsMargin + row * (MapHub.tsTileH + MapHub.tsSpacing)
                            if (sx + MapHub.tsTileW > img.width || sy + MapHub.tsTileH > img.height) return@items
                            val sel = MapHub.selectedTile == i + 1
                            Canvas(
                                Modifier.size(40.dp)
                                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                                    .border(if (sel) 2.dp else 1.dp,
                                        if (sel) Ep.Accent else Ep.Line, RoundedCornerShape(3.dp))
                                    .clickable(interactionSource = null, indication = null) {
                                        MapHub.chooseTile(i + 1)
                                    }
                            ) {
                                drawImage(
                                    img,
                                    srcOffset = IntOffset(sx, sy),
                                    srcSize = IntSize(MapHub.tsTileW, MapHub.tsTileH),
                                    dstOffset = IntOffset(3, 3),
                                    dstSize = IntSize((size.width - 6).toInt(), (size.height - 6).toInt()),
                                    filterQuality = FilterQuality.None
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    MapTextBtn("Base64", true) { MapHub.showBase64 = true }
                    Spacer(Modifier.width(4.dp))
                    MapTextBtn("换图", true) { MapHub.onPickTileset?.invoke() }
                }
            }
        }

        // 图层面板
        if (MapHub.showLayers) {
            Column(
                Modifier.align(Alignment.TopEnd).padding(top = 112.dp, end = 6.dp).width(150.dp)
                    .background(Ep.Panel, RoundedCornerShape(4.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .padding(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("图层", color = Ep.Text, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text("✕", color = Ep.Sub, fontSize = 10.sp,
                        modifier = Modifier.clickable(interactionSource = null, indication = null) {
                            MapHub.showLayers = false
                        }.padding(horizontal = 4.dp))
                }
                Spacer(Modifier.height(4.dp))
                for (i in MapHub.layerCount - 1 downTo 0) {
                    val active = i == MapHub.activeLayer
                    Row(
                        Modifier.fillMaxWidth().height(26.dp)
                            .background(if (active) Ep.HighlightSel else Color.Transparent,
                                RoundedCornerShape(3.dp))
                            .clickable(interactionSource = null, indication = null) {
                                MapHub.chooseLayer(i)
                            }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("图层${i + 1}", color = if (active) Color.Black else Ep.Text,
                            fontSize = 9.sp, modifier = Modifier.weight(1f))
                        Text(if (MapHub.layerVisible(i)) "显" else "隐",
                            color = if (active) Color.Black else Ep.Sub, fontSize = 10.sp,
                            modifier = Modifier.clickable(interactionSource = null, indication = null) {
                                MapHub.toggleLayerVisible(i)
                            }.padding(horizontal = 3.dp))
                        Text(if (MapHub.layerLocked(i)) "锁" else "开",
                            color = if (active) Color.Black else Ep.Sub, fontSize = 9.sp,
                            modifier = Modifier.clickable(interactionSource = null, indication = null) {
                                MapHub.toggleLayerLocked(i)
                            }.padding(horizontal = 2.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun MapTextBtn(label: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (enabled) Ep.Text else Ep.Sub.copy(alpha = 0.5f),
        fontSize = 9.sp,
        modifier = Modifier
            .padding(horizontal = 3.dp)
            .background(Ep.Panel2, RoundedCornerShape(3.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
            .clickable(enabled = enabled, interactionSource = null, indication = null) { onClick() }
            .padding(horizontal = 5.dp, vertical = 3.dp)
    )
}

// ---------------- 对话框 ----------------

@Composable
fun MapDialogs() {
    if (MapHub.showNew) MapNewDialog()
    if (MapHub.showTileset && MapHub.pendingTileset != null) MapTilesetDialog()
    if (MapHub.showBase64) MapBase64Dialog()
}

@Composable
private fun MapDialogFrame(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))) {
            Column(
                Modifier.align(Alignment.Center).width(300.dp)
                    .background(Ep.Panel, RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text("✕", color = Ep.Sub, fontSize = 14.sp,
                        modifier = Modifier.clickable(interactionSource = null, indication = null) { onClose() }
                            .padding(horizontal = 6.dp))
                }
                Spacer(Modifier.height(8.dp))
                content()
            }
        }
    }
}

@Composable
private fun MapNumField(label: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ep.Sub, fontSize = 9.sp, modifier = Modifier.width(62.dp))
        Box(
            Modifier.weight(1f).height(24.dp)
                .background(Ep.Panel2, RoundedCornerShape(3.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(6)) },
                textStyle = TextStyle(color = Ep.Text, fontSize = 10.sp),
                cursorBrush = SolidColor(Ep.Accent),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun MapNewDialog() {
    var w by remember { mutableStateOf("64") }
    var h by remember { mutableStateOf("64") }
    var tw by remember { mutableStateOf("16") }
    var layers by remember { mutableStateOf("2") }
    MapDialogFrame("新建地图", { MapHub.showNew = false }) {
        MapNumField("宽（格）", w) { w = it }
        Spacer(Modifier.height(3.dp))
        MapNumField("高（格）", h) { h = it }
        Spacer(Modifier.height(3.dp))
        MapNumField("瓦片（px）", tw) { tw = it }
        Spacer(Modifier.height(3.dp))
        MapNumField("图层数", layers) { layers = it }
        Spacer(Modifier.height(4.dp))
        Text("上限 8192×8192 格；空格不占内存，地图可以开很大。", color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Accent, RoundedCornerShape(4.dp))
                    .clickable(interactionSource = null, indication = null) {
                        val ww = w.toIntOrNull()?.coerceIn(1, 8192) ?: 64
                        val hh = h.toIntOrNull()?.coerceIn(1, 8192) ?: 64
                        val tt = tw.toIntOrNull()?.coerceIn(4, 256) ?: 16
                        val ll = layers.toIntOrNull()?.coerceIn(1, 8) ?: 2
                        MapHub.showNew = false
                        MapHub.onCreate?.invoke(ww, hh, tt, tt, ll)
                    },
                contentAlignment = Alignment.Center
            ) { Text("创建", color = Ep.Bg, fontSize = 11.sp) }
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .clickable(interactionSource = null, indication = null) { MapHub.showNew = false },
                contentAlignment = Alignment.Center
            ) { Text("取消", color = Ep.Text, fontSize = 11.sp) }
        }
    }
}

// base64 图像导入: 粘贴 data URI 或裸 base64, 解码后进入瓦片集参数对话框
@Composable
private fun MapBase64Dialog() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val text = MapHub.base64Text
    var busy by remember { mutableStateOf(false) }
    MapDialogFrame("Base64 导入瓦片集", { if (!busy) MapHub.showBase64 = false }) {
        Text("粘贴 base64 图片文本（可带 data:image/png;base64, 前缀）",
            color = Ep.Sub, fontSize = 8.5.sp)
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier.fillMaxWidth().height(120.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp)).padding(8.dp)
        ) {
            BasicTextField(
                value = text,
                onValueChange = { if (!busy) MapHub.base64Text = it },
                textStyle = TextStyle(color = Ep.Text, fontSize = 9.sp),
                cursorBrush = SolidColor(Ep.Accent),
                modifier = Modifier.fillMaxSize()
            )
            if (text.isEmpty()) Text("base64…", color = Ep.Sub, fontSize = 9.sp)
        }
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            MapTextBtn("从 .txt 读取", true) { MapHub.onPickBase64File?.invoke() }
            Spacer(Modifier.width(6.dp))
            MapTextBtn("清空", text.isNotEmpty()) { MapHub.base64Text = "" }
            Spacer(Modifier.weight(1f))
            Text("共 ${text.length} 字符", color = Ep.Sub, fontSize = 8.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(30.dp)
                    .background(if (busy || text.isBlank()) Ep.Panel2 else Ep.Accent,
                        RoundedCornerShape(4.dp))
                    .clickable(interactionSource = null, indication = null) {
                        if (busy || text.isBlank()) return@clickable
                        busy = true
                        val raw = text
                        scope.launch {
                            val bmp = withContext(Dispatchers.Default) {
                                try {
                                    var s = raw.trim()
                                    val di = s.indexOf("base64,")
                                    if (di >= 0) s = s.substring(di + 7)
                                    s = s.filterNot { it.isWhitespace() }
                                    val bytes = Base64.decode(s, Base64.DEFAULT)
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                } catch (_: Throwable) { null }
                            }
                            busy = false
                            if (bmp != null) {
                                MapHub.showBase64 = false
                                MapHub.pendingTileset = bmp
                                MapHub.showTileset = true
                            } else {
                                Toast.makeText(ctx, "Base64 解码失败或不是图片", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(if (busy) "解码中…" else "解码并载入",
                    color = if (busy || text.isBlank()) Ep.Sub else Ep.Bg, fontSize = 11.sp)
            }
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .clickable(interactionSource = null, indication = null) {
                        if (!busy) MapHub.showBase64 = false
                    },
                contentAlignment = Alignment.Center
            ) { Text("取消", color = Ep.Text, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun MapTilesetDialog() {
    val bmp = MapHub.pendingTileset ?: return
    val fixedTw = MapHub.activeTab()?.tileW ?: 16
    val fixedTh = MapHub.activeTab()?.tileH ?: fixedTw
    var margin by remember(bmp) { mutableStateOf("0") }
    var spacing by remember(bmp) { mutableStateOf("0") }
    MapDialogFrame("导入瓦片集", { MapHub.showTileset = false; MapHub.pendingTileset = null }) {
        val img = remember(bmp) { bmp.asImageBitmap() }
        Canvas(
            Modifier.fillMaxWidth().height(120.dp)
                .background(Ep.Panel2, RoundedCornerShape(4.dp))
                .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
        ) {
            val scale = minOf(size.width / img.width, size.height / img.height)
            val dw = (img.width * scale).toInt().coerceAtLeast(1)
            val dh = (img.height * scale).toInt().coerceAtLeast(1)
            drawImage(
                img,
                dstOffset = IntOffset(((size.width - dw) / 2).toInt(), ((size.height - dh) / 2).toInt()),
                dstSize = IntSize(dw, dh),
                filterQuality = FilterQuality.None
            )
        }
        Spacer(Modifier.height(4.dp))
        Text("${bmp.width}×${bmp.height}px", color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(4.dp))
        Text("瓦片尺寸 ${fixedTw}×${fixedTh}px（与地图一致）", color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(3.dp))
        MapNumField("外边距", margin) { margin = it }
        Spacer(Modifier.height(3.dp))
        MapNumField("间隔", spacing) { spacing = it }
        Spacer(Modifier.height(3.dp))
        Text("按正方形瓦片切分；确定后自动计算列数。", color = Ep.Sub, fontSize = 8.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Accent, RoundedCornerShape(4.dp))
                    .clickable(interactionSource = null, indication = null) {
                        val m = margin.toIntOrNull()?.coerceIn(0, 256) ?: 0
                        val sp = spacing.toIntOrNull()?.coerceIn(0, 256) ?: 0
                        val cols = ((bmp.width - 2 * m + sp) / (fixedTw + sp)).coerceAtLeast(1)
                        MapHub.showTileset = false
                        MapHub.onImportTileset?.invoke(bmp, fixedTw, fixedTh, m, sp, cols)
                        MapHub.pendingTileset = null
                    },
                contentAlignment = Alignment.Center
            ) { Text("使用", color = Ep.Bg, fontSize = 11.sp) }
            Box(
                Modifier.weight(1f).height(30.dp).background(Ep.Panel2, RoundedCornerShape(4.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(4.dp))
                    .clickable(interactionSource = null, indication = null) {
                        MapHub.showTileset = false; MapHub.pendingTileset = null
                    },
                contentAlignment = Alignment.Center
            ) { Text("取消", color = Ep.Text, fontSize = 11.sp) }
        }
    }
}
