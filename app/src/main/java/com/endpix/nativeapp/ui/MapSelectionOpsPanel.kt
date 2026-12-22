/**
 * 地图框选工具(工具 id 10)的悬浮操控面板: 与画布 [MainScreen.kt] 的 SelectionOpsPanel 完全同款.
 *
 * - 仅在 [MapHub.tool] == 10 且 (有选区 或 粘贴放置态) 时显示; 纯浮层, 只有按钮吃点击,
 *   面板外不设遮罩, 不拦截画布手势(拖动粘贴幽灵/继续框选都正常).
 * - 位置贴在选区/粘贴落点右下角外侧 6dp; 右侧放不下时自动换到选区左侧, 并夹在安全区内
 *   (左工具栏右侧 ~ 右色板左侧, 上留性能栏, 下留底部按钮区), 与画布 SelectionOpsPanel 一致.
 * - 每帧用 withFrameNanos 轻量轮询(同 MapMarqueeOverlay): 读 [MapInput.marqueeState] /
 *   [MapInput.pasteState] / [MapInput.view], 算好屏幕坐标后只在内容变化时替换快照, 静止时不重组.
 * - 优先级: 粘贴放置态 active==1 且剪贴板有效且 gx/gy>=0 → 粘贴面板(确认/取消);
 *   否则 选区 has==1 → 选区面板(复制/裁剪/删除/取消).
 */
package com.endpix.nativeapp.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/** 一帧面板快照: 模式(paste) + 选区/粘贴落点的屏幕外接框(px, 已含视口变换). */
private data class OpsFrame(
    val paste: Boolean,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** 地图框选悬浮操控面板: 选区=复制/裁剪/删除/取消; 粘贴放置=确认/取消. 不吃面板外触摸. */
@Composable
fun MapSelectionOpsPanel(modifier: Modifier = Modifier) {
    // 与画布选区操控面板一致: 只要存在选区/粘贴放置态就显示, 不随当前工具(如移动)消失
    val tab = MapHub.activeTab() ?: return
    if (tab.tileW <= 0 || tab.tileH <= 0) return

    // 本图剪贴板(按地图标签+草稿工作区隔离); clipRev/activeId/draftKind 变化时重组并重新读取
    val clip = remember(MapHub.clipRev, MapHub.activeId, MapHub.draftKind) { MapHub.currentClip() }
    // 轮询协程里读取最新剪贴板(避免重启协程)
    val clipState = rememberUpdatedState(clip)

    // 复用的轮询缓冲, 避免每帧向 JNI 分配数组
    val buf6 = remember { IntArray(6) }
    val pbuf3 = remember { IntArray(3) }
    // 当前快照: 只在内容变化时整体替换(默认 null = 不显示面板)
    var frame by remember { mutableStateOf<OpsFrame?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        var last: OpsFrame? = null
        while (true) {
            withFrameNanos { }
            // ---- 选区状态: [has, x0, y0, x1, y1, mode] ----
            val mProv = MapInput.marqueeState
            val mOk = if (mProv != null) {
                try {
                    mProv(buf6)
                    true
                } catch (_: Throwable) {
                    false
                }
            } else false
            val has = mOk && buf6[0] == 1

            // ---- 粘贴放置态: [active, gx, gy] ----
            val pProv = MapInput.pasteState
            val pOk = if (pProv != null) {
                try {
                    pProv(pbuf3)
                    true
                } catch (_: Throwable) {
                    false
                }
            } else false
            val pasteActive = pOk && pbuf3[0] == 1
            val gx = if (pasteActive) pbuf3[1] else -1
            val gy = if (pasteActive) pbuf3[2] else -1
            val c = clipState.value
            // 粘贴面板优先级高于选区面板
            val pasteMode = pasteActive && c != null && c.w > 0 && c.h > 0 && gx >= 0 && gy >= 0

            // 有选区或粘贴放置态才需要视口; 都没有时不再调原生, 避免空转
            val v: FloatArray? = if (has || pasteActive) {
                try {
                    MapInput.view?.invoke()
                } catch (_: Throwable) {
                    null
                }
            } else null
            val viewOk = v != null && v.size >= 7

            // 与 MapMarqueeOverlay 相同的瓦片屏幕变换:
            // sx(tx) = (tx * tileW - panX) * zoom + inL; sy(ty) = (ty * tileH - panY) * zoom + inT
            val tk = MapHub.activeTab()
            var next: OpsFrame? = null
            if (viewOk && tk != null && tk.tileW > 0 && tk.tileH > 0) {
                val zoom = v!![0]
                if (zoom > 0.0001f) {
                    val panX = v[1]
                    val panY = v[2]
                    val inL = v[5]
                    val inT = v[6]
                    fun sx(tx: Int): Float = (tx * tk.tileW - panX) * zoom + inL
                    fun sy(ty: Int): Float = (ty * tk.tileH - panY) * zoom + inT
                    if (pasteMode && c != null) {
                        next = OpsFrame(
                            paste = true,
                            left = sx(gx),
                            top = sy(gy),
                            right = sx(gx + c.w),
                            bottom = sy(gy + c.h),
                        )
                    } else if (has) {
                        // 地块坐标可能未排序, 取 min/max 外接框; 右下角取 x1+1 / y1+1(格边界)
                        val ax0 = minOf(buf6[1], buf6[3])
                        val ay0 = minOf(buf6[2], buf6[4])
                        val ax1 = maxOf(buf6[1], buf6[3])
                        val ay1 = maxOf(buf6[2], buf6[4])
                        next = OpsFrame(
                            paste = false,
                            left = sx(ax0),
                            top = sy(ay0),
                            right = sx(ax1 + 1),
                            bottom = sy(ay1 + 1),
                        )
                    }
                }
            }
            // 只有快照真的变化时才发布新状态, 静止时不触发重组
            if (next != last) {
                last = next
                frame = next
            }
        }
    }

    val f = frame ?: return
    val pasteMode = f.paste
    val ctx = LocalContext.current
    val d = LocalDensity.current.density
    val cfg = LocalConfiguration.current
    val swPx = cfg.screenWidthDp * d
    val shPx = cfg.screenHeightDp * d
    val bs = 44.dp
    val gap = 4.dp
    // 选区面板 4 钮, 粘贴面板 2 钮
    val n = if (pasteMode) 2 else 4
    val panelWpx = 44 * d
    val panelHpx = (44 * n + 4 * (n - 1)) * d
    // 可放置范围: 左工具栏右侧 ~ 右色板左侧, 上方留性能栏, 下方留底部按钮区, 防止压住按钮
    val leftLimit = (3 + 41 + 6) * d
    val rightLimit = swPx - (3 + 44 + 6) * d
    val bottomLimit = shPx - (100 + 41 + 10) * d

    val failedMsg = i18n(
        "先框选区域（选区内没有地块或图层不可编辑）",
        "Select an area first (no tiles in the selection or the layer is not editable)",
        "Pilih area dulu (tidak ada ubin di seleksi atau lapisan tidak dapat diedit)"
    , "Сначала выберите область (в выделенном фрагменте нет плиток или слой недоступен для редактирования)")
    fun toast(msg: String) {
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }
    // 按钮图标与顺序同画布 SelectionOpsPanel:
    // 选区=复制(34)/裁剪(32)/删除(35)/取消(36); 粘贴放置=确认(40)/取消(36)
    val items: List<Pair<Int, () -> Unit>> = if (pasteMode)
        listOf(
            40 to { MapHub.confirmPaste() },
            36 to { MapHub.cancelPaste() },
        )
    else
        listOf(
            34 to {
                if (MapHub.captureSelection(false)) {
                    MapHub.pasteLastClip()
                    toast(i18n("已复制选区", "Selection copied", "Seleksi disalin", "Выделенное скопировано."))
                } else toast(failedMsg)
            },
            32 to {
                if (MapHub.captureSelection(true)) {
                    MapHub.pasteLastClip()
                    toast(i18n("已裁剪选区", "Selection cropped", "Seleksi dipangkas", "Выделение обрезано"))
                } else toast(failedMsg)
            },
            35 to { confirmDelete = true },
            36 to { MapHub.cancelSelection() },
        )

    Column(
        modifier.offset {
                val sx0 = f.left
                val sy1 = f.bottom
                val sx1 = f.right
                var x = sx1 + 6 * d
                if (x + panelWpx > rightLimit) x = sx0 - 6 * d - panelWpx
                x = x.coerceIn(leftLimit, maxOf(leftLimit, rightLimit - panelWpx))
                val y = (sy1 - panelHpx).coerceIn(40 * d, maxOf(40 * d, bottomLimit - panelHpx))
                IntOffset(x.toInt(), y.toInt())
            },
        verticalArrangement = Arrangement.spacedBy(gap)
    ) {
        items.forEach { (icon, cb) ->
            Box(
                Modifier.size(bs)
                    .background(Ep.Panel2, RoundedCornerShape(3.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(3.dp))
                    .epClickable(interactionSource = null, indication = null) { cb() },
                contentAlignment = Alignment.Center
            ) {
                EpIcon(icon, Ep.Text, size = 24.dp)
            }
        }
    }
    if (confirmDelete) {
        EpConfirmDialog(
            title = i18n("确认删除选区", "Delete selection?", "Hapus seleksi?", "Удалить выбор?"),
            message = i18n(
                "将删除选区内的全部地块。",
                "All tiles inside the selection will be deleted.",
                "Semua ubin di dalam seleksi akan dihapus."
            , "Все плитки внутри выделения будут удалены."),
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                if (MapHub.deleteSelection()) {
                    toast(i18n("已删除选区", "Selection deleted", "Seleksi dihapus", "Выбранное удалено."))
                } else toast(failedMsg)
            }
        )
    }
}
