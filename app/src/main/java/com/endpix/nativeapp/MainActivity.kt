package com.endpix.nativeapp

import com.endpix.nativeapp.ui.i18n
import com.endpix.nativeapp.ui.isBase64Block

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.content.pm.ActivityInfo
import android.graphics.BitmapFactory
import androidx.activity.result.contract.ActivityResultContracts

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endpix.nativeapp.ui.EndpixTheme
import com.endpix.nativeapp.ui.MainScreen
import com.endpix.nativeapp.ui.Ep
import com.endpix.nativeapp.ui.EpLayout
import com.endpix.nativeapp.ui.EP_SIDE_EXT18
import com.endpix.nativeapp.ui.EP_SIDE_EXT32
import com.endpix.nativeapp.ui.EP_SIDE_EXT60
import com.endpix.nativeapp.ui.MixPickHub
import com.endpix.nativeapp.ui.StatsHub
import com.endpix.nativeapp.ui.mixMidpointColor
import com.endpix.nativeapp.ui.PaletteHub
import com.endpix.nativeapp.ui.PalettePreset
import com.endpix.nativeapp.ui.SelectionPerspectiveHub
import com.endpix.nativeapp.ui.SidePalettePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// stats 轮询里高频变化的字段: 只更新顶栏 StatsHub, 从 MainScreen 的 stats 参数里剔掉。
// 注意 native stats 的格式是 `ft=%.1f/%.1f`(没有 maxft=), 正则必须按实际格式匹配,
// 否则替换失败, MainScreen 仍然每 500ms 重组一次。
private val RE_STATS_FPS = Regex("""fps=(\d+)""")
private val RE_STATS_COMP = Regex("""comp=([\d.]+)""")
private val RE_STATS_VOLATILE = Regex(
    """fps=\d+ ft=[\d.]+/[\d.]+ comp=[\d.]+ pend=\d+ drn=\d+ms jk=\d+""")
// rss 每轮从 /proc/self/status 读, 会随内存分配波动; cv 是画布屏幕矩形(float 舍入可能 ±1)。
// 两者都不参与 UI 状态, 从 MainScreen 的 stats 参数里抹平, 避免 2Hz 无谓整屏重组。
private val RE_STATS_RSS = Regex("""rss=\d+MB""")
private val RE_STATS_CV = Regex("""cv=-?\d+,-?\d+,-?\d+,-?\d+""")
// parseStats 每 500ms 跑一次, 预编译避免反复编译正则
private val RE_TOOL = Regex("""tool=(\d+)""")
private val RE_POLYV = Regex("""polyv=(\d+)""")
private val RE_MEASF = Regex("""measf=(\d+)""")
private val RE_MEASSP = Regex("""meassp=(\d+)""")
private val RE_LAYERS = Regex("""L(\d+) A""")
private val RE_ACTIVE = Regex("""L\d+ A(\d+)""")
private val RE_PSEQ = Regex("""pseq=(\d+)""")
private val RE_PICK = Regex("""pick=([0-9A-Fa-f]{8})""")
private val RE_PICKPREV = Regex("""pickprev=([0-9A-Fa-f]{8})""")

class MainActivity : ComponentActivity(), SurfaceHolder.Callback {
    private lateinit var surfaceView: SurfaceView
    private var composeViewRef: androidx.compose.ui.platform.ComposeView? = null
    private var uiTouchRouting = false          // 小地图/参考图内的触摸只走 Compose, 不落画布
    private var forceRotateHandle = false       // 选区旋转手柄优先: 无视按钮/面板拦截整段手势
    private var minimapBoundsPx: android.graphics.RectF? = null
    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var canvasW = 512   // 冷启动默认画布; 上限见 MAX_CANVAS
    private var canvasH = 512
    private var canvasLayers = 2
    private var benchMode = false
    private var transforming = false
    // 进入回放前保存项目画布视口, 退出恢复; 回放中自动适配整张画布
    private var replaySavedView: FloatArray? = null
    private var panMode = false
    private var prevPanX = 0f
    private var prevPanY = 0f
    private var prevSpan = 0f
    private var gestureStartSpan = 0f
    private var smoothSpan = 0f
    private var smoothFx = 0f
    private var smoothFy = 0f
    private var surfaceGestureActive = false
    private var forcedMultiGesture = false
    private var gestureDownMs = 0L
    private var suppressSingleUntilUp = false   // 双指结束后剩下的手指哑到抬起
    private var suppressPanUntilUp = false      // 双指手势后剩下的手指不再平移(否则用旧prevPan算出差值, 松手跳视角)
    private var prevFx = 0f
    private var prevFy = 0f
    // 时间轴打开时的双指旋转(2.5D 转 yaw; 普通转查看角度)
    private var twistPrevDeg = 0f
    private var pinch25D = false
    // 绘制防误触: 笔画开始后落下的第二根手指(手掌/误触)不再触发捏合缩放
    private var primaryPointerId = -1
    private var strokeMovedPx = 0f
    private var strokeLastX = 0f
    private var strokeLastY = 0f
    private var ignoreExtraPointers = false
    // 本段手势已经进入过双指模式: 中途抬起一指后再落第二指, 直接恢复双指(缩放/旋转),
    // 不再按"误触"忽略, 也不退化成单指画画。
    private var gestureHadPinch = false
    // SAM 复古语音
    private var samWavLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var samOggLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    // SAM 合成串行队列: 滑动条动态预览和手动播放/保存共用, 避免并发进 nativeSamRender
    private val samExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val samReq = java.util.concurrent.atomic.AtomicInteger(0)
    private var samPreviewPending = false
    private var mapBase64Launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    // 从地图文件导入 Base64 地块集
    private var mapSourceFileLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var selectedMapSourceAtlas: android.graphics.Bitmap? = null
    private var selectedMapSourceBlocks: List<com.endpix.nativeapp.ui.MapTilesetBlock> = emptyList()
    private var selectedMapSourceTileW = 0
    private var selectedMapSourceTileH = 0
    @Volatile private var selectedMapSourceTileProps: Map<Int, List<com.endpix.nativeapp.ui.TsTileProp>> = emptyMap()
    @Volatile private var selectedMapSourceCustomProps: Map<Int, List<com.endpix.nativeapp.ui.TsTileProp>> = emptyMap()
    private var ldtkLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var ldtkTilesetLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var mapAppendTilesLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var ldtkTreeLauncher: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>? = null
    private var rwApkLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var rwTreeLauncher: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>? = null
    private var loadFileFolderLauncher: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>? = null
    private var samPendingWav: ByteArray? = null
    private var samLastPcm: ByteArray? = null
    private var samTrack: android.media.AudioTrack? = null
    private var importLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var exportPngLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var exportGifLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var exportZipLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var exportWebpLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var exportBase64Launcher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var exportProjectLauncher: androidx.activity.result.ActivityResultLauncher<android.content.Intent>? = null
    private var exportPsdLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var loadProjectLauncher: androidx.activity.result.ActivityResultLauncher<android.content.Intent>? = null
    private var loadFileLauncher: androidx.activity.result.ActivityResultLauncher<android.content.Intent>? = null
    private var zipLayerAddLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private val zipExtLayers = HashMap<String, android.net.Uri>()
    private var mapTilesetLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var projectFolderLauncher: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>? = null
    private val snapshotPath by lazy { java.io.File(filesDir, "canvas.snap").absolutePath }
    // ---- 标签栏(多画布) ----
    data class CanvasTab(val id: Int, val name: String)
    private val tabsState = mutableStateOf<List<CanvasTab>>(emptyList())
    private val activeTabState = mutableIntStateOf(1)
    // 标签栏显示的画布尺寸缓存(id -> 宽×高); 切换/新建/载入后刷新
    private val tabSizesState = androidx.compose.runtime.mutableStateMapOf<Int, Pair<Int, Int>>()
    private fun noteTabSize(id: Int, w: Int, h: Int) {
        if (id > 0 && w > 0 && h > 0) tabSizesState[id] = w to h
    }
    private fun noteActiveTabSizeLater(delayMs: Long = 500) {
        val id = activeTabState.intValue
        handler.postDelayed({
            if (activeTabState.intValue == id) {
                val (w, h) = currentCanvasDims()
                noteTabSize(id, w, h)
            }
        }, delayMs)
    }
    private fun refreshTabSizesAsync() {
        val list = tabsState.value
        Thread {
            for (t in list) {
                try {
                    val v = nativeSnapshotDims(tabFile(t.id).absolutePath)
                    if (v != null && v.size >= 2 && v[0] > 0 && v[1] > 0) {
                        val w = v[0]; val h = v[1]
                        runOnUiThread { noteTabSize(t.id, w, h) }
                    }
                } catch (_: Throwable) { }
            }
        }.start()
    }

    // ---- 标签创建时间/使用时长(长按标签的画布信息) ----
    private var usageTrackedTab = 0
    private var usageSinceMs = 0L
    private fun beginTabUsage(id: Int) {
        if (id <= 0) return
        if (usageTrackedTab == id && usageSinceMs > 0L) return
        pauseTabUsage()
        usageTrackedTab = id
        usageSinceMs = android.os.SystemClock.elapsedRealtime()
    }
    private fun pauseTabUsage() {
        if (usageTrackedTab <= 0 || usageSinceMs <= 0L) return
        val d = (android.os.SystemClock.elapsedRealtime() - usageSinceMs).coerceAtLeast(0L)
        val p = prefs
        if (p != null && d > 0L) {
            val k = "tabUsage_$usageTrackedTab"
            p.edit().putLong(k, p.getLong(k, 0L) + d).apply()
        }
        usageSinceMs = 0L
    }
    private fun tabUsageMs(id: Int): Long {
        val stored = prefs?.getLong("tabUsage_$id", 0L) ?: 0L
        val live = if (id == usageTrackedTab && usageSinceMs > 0L)
            (android.os.SystemClock.elapsedRealtime() - usageSinceMs).coerceAtLeast(0L) else 0L
        return stored + live
    }
    // 老版本没有创建时间: 用快照修改时间兜底, 一次性补齐并落盘
    private fun ensureTabMeta() {
        val p = prefs ?: return
        val e = p.edit()
        val now = System.currentTimeMillis()
        for (t in tabsState.value) {
            if (!p.contains("tabCreated_${t.id}")) {
                val f = tabFile(t.id)
                val ts = if (f.exists() && f.lastModified() > 0L) f.lastModified() else now
                e.putLong("tabCreated_${t.id}", ts)
            }
            if (!p.contains("tabUsage_${t.id}")) e.putLong("tabUsage_${t.id}", 0L)
        }
        e.apply()
    }
    private fun noteTabCreated(id: Int) {
        prefs?.edit()?.putLong("tabCreated_$id", System.currentTimeMillis())
            ?.putLong("tabUsage_$id", 0L)?.apply()
    }
    private fun fmtTabTime(ms: Long): String =
        if (ms <= 0L) i18n("未知")
        else java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(ms))
    private fun fmtUsage(ms: Long): String {
        if (ms < 60_000L) return i18n("${ms / 1000} 秒", "${ms / 1000}s", "${ms / 1000} dtk", "${ms / 1000}с")
        val totalMin = ms / 60_000L
        val d = totalMin / 1440L
        val h = (totalMin % 1440L) / 60L
        val m = totalMin % 60L
        return when {
            d > 0L -> i18n("${d} 天 ${h} 小时", "${d}d ${h}h", "${d} hari ${h} jam", "${d}д ${h}ч")
            h > 0L -> i18n("${h} 小时 ${m} 分", "${h}h ${m}m", "${h} jam ${m} mnt", "${h}ч ${m}м")
            else -> i18n("${m} 分", "${m}m", "${m} mnt", "${m}м")
        }
    }
    private fun fmtBytes(b: Long): String = when {
        b >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
        b >= 1024L -> String.format(java.util.Locale.US, "%.1f KB", b / 1024.0)
        else -> "$b B"
    }
    /** 长按标签弹窗的信息行: 大小/创建/位置/最后保存/使用时间/图层帧/快照. */
    private fun buildTabInfo(id: Int): com.endpix.nativeapp.ui.TabInfo {
        val list = tabsState.value
        val idx = list.indexOfFirst { it.id == id }
        val tab = if (idx >= 0) list[idx] else CanvasTab(id, i18n("画布$id", "Canvas $id", "Kanvas $id", "Холст $id"))
        var w = tabSizesState[id]?.first ?: 0
        var h = tabSizesState[id]?.second ?: 0
        val snap = tabFile(id)
        if ((w <= 0 || h <= 0) && snap.exists()) {
            try {
                val v = nativeSnapshotDims(snap.absolutePath)
                if (v != null && v.size >= 2) { w = v[0]; h = v[1] }
            } catch (_: Throwable) { }
        }
        val active = id == activeTabState.intValue
        val layers = if (active && started) try { nativeLayerCount() } catch (_: Throwable) { 0 } else 0
        val frames = if (active && started) try { nativeFrameCount() } catch (_: Throwable) { 0 } else 0
        val created = prefs?.getLong("tabCreated_$id", 0L) ?: 0L
        val saved = if (snap.exists()) snap.lastModified() else 0L
        val f = ArrayList<com.endpix.nativeapp.ui.TabField>(8)
        f += com.endpix.nativeapp.ui.TabField(i18n("大小"),
            if (w > 0 && h > 0) i18n("$w × $h（${"%,d".format(w.toLong() * h)} 像素）",
                "$w × $h (${"%,d".format(w.toLong() * h)} px)", "$w × $h (${"%,d".format(w.toLong() * h)} piksel)", "$w × $h (${"%,d".format(w.toLong() * h)} пикселей)") else i18n("未知"))
        f += com.endpix.nativeapp.ui.TabField(i18n("创建"), fmtTabTime(if (created > 0L) created else saved))
        f += com.endpix.nativeapp.ui.TabField(i18n("位置"),
            if (idx >= 0) i18n("标签 ${idx + 1} / ${list.size}", "Tab ${idx + 1} / ${list.size}", "Tab ${idx + 1} / ${list.size}", "Вкладка ${idx + 1} / ${list.size}")
            else i18n("标签 ${list.size + 1}", "Tab ${list.size + 1}", "Tab ${list.size + 1}", "Вкладка ${list.size + 1}"))
        f += com.endpix.nativeapp.ui.TabField(i18n("最后保存"), if (saved > 0L) fmtTabTime(saved) else i18n("未保存"))
        f += com.endpix.nativeapp.ui.TabField(i18n("使用时间"), fmtUsage(tabUsageMs(id)))
        if (layers > 0) f += com.endpix.nativeapp.ui.TabField(i18n("图层 / 帧"), i18n("$layers 层 · $frames 帧", "$layers layers · $frames frames", "$layers lapisan · $frames bingkai", "$layers слоев · $frames кадров"))
        f += com.endpix.nativeapp.ui.TabField(i18n("快照"),
            if (snap.exists()) "${fmtBytes(snap.length())} · ${snap.name}" else i18n("无快照文件"))
        return com.endpix.nativeapp.ui.TabInfo(
            com.endpix.nativeapp.ui.UiTab(tab.id, tab.name), f)
    }
    private var autoSaveMin = 0
    private var lastAutoSaveMs = 0L
    private val autoSaveRemainState = mutableIntStateOf(-1)   // 距下次定时保存的秒数
    private val autoSaveSavingState = mutableStateOf(false)
    // ---- 持久化自动保存(不依赖用户的“定时保存”设置) ----
    // 目标: 立即被杀/掉电/后台被回收/快速切换时, 最多丢最近约 1 秒的操作; 快照本身 fsync+原子 rename.
    private var lastDurableSaveMs = 0L
    private val durableSaveRunnable = object : Runnable {
        override fun run() {
            try {
                if (started && com.endpix.nativeapp.ui.MapHub.visible) {
                    if (com.endpix.nativeapp.ui.MapHub.dirty && !mapSaveBusy) mapSaveAsync()
                } else if (started && !autoSaveSavingState.value) {
                    val (cw, ch) = currentCanvasDims()
                    val area = cw.toLong() * ch
                    val interval = when {
                        area <= 1_000_000L -> 500L
                        area <= 4_000_000L -> 1200L
                        area <= 16_000_000L -> 3000L
                        else -> 7000L
                    }
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastDurableSaveMs >= interval &&
                        !nativeIsStrokeDown() && !nativePreviewActive() && nativeInputIdle(700) &&
                        nativeSnapshotDirty()
                    ) {
                        lastDurableSaveMs = now
                        nativeSaveSnapshotAsync(activeTabFile().absolutePath)
                    }
                }
            } catch (_: Throwable) { }
            handler.postDelayed(this, 400L)
        }
    }
    // 抬手 350ms 后立刻补存一次(笔画刚落完, 不等周期轮询)
    private val durableAfterInput = object : Runnable {
        override fun run() {
            try {
                if (started && com.endpix.nativeapp.ui.MapHub.visible) {
                    if (com.endpix.nativeapp.ui.MapHub.dirty) mapSaveAsync()
                    return
                }
                if (started && !nativeIsStrokeDown() && !nativePreviewActive() &&
                    nativeSnapshotDirty()
                ) {
                    lastDurableSaveMs = android.os.SystemClock.elapsedRealtime()
                    nativeSaveSnapshotAsync(activeTabFile().absolutePath)
                }
            } catch (_: Throwable) { }
        }
    }
    private val versionName by lazy {
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" } catch (_: Throwable) { "1.0" }
    }
    private fun tabFile(id: Int) =
        if (id == 1) java.io.File(filesDir, "canvas.snap")
        else java.io.File(java.io.File(filesDir, "tabs").apply { mkdirs() }, "tab_$id.snap")
    private fun activeTabFile() = tabFile(activeTabState.intValue)
    private fun loadTabPrefs() {
        val raw = prefs?.getString("tabs", "") ?: ""
        val list = raw.split(',').mapNotNull { ent ->
            val p = ent.split('|')
            if (p.size == 2) CanvasTab(p[0].toIntOrNull() ?: return@mapNotNull null, p[1]) else null
        }
        if (list.isEmpty()) {
            tabsState.value = listOf(CanvasTab(1, i18n("画布1")))
            activeTabState.intValue = 1
        } else {
            tabsState.value = list
            val act = prefs?.getInt("activeTab", list.first().id) ?: list.first().id
            activeTabState.intValue = if (list.any { it.id == act }) act else list.first().id
        }
        autoSaveMin = prefs?.getInt("autoSaveMin", 0) ?: 0
        lastAutoSaveMs = System.currentTimeMillis()
        ensureTabMeta()
    }
    private fun saveTabPrefs() {
        prefs?.edit()
            ?.putString("tabs", tabsState.value.joinToString(",") { "${it.id}|${it.name}" })
            ?.putInt("activeTab", activeTabState.intValue)
            ?.commit()   // 同步落盘: 立即被杀也要保住标签列表
    }
    private fun saveActiveTab() {
        if (!started) return
        nativeSaveSnapshot(activeTabFile().absolutePath)
    }
    // 每标签独立视角: 切换标签前存当前标签的 zoom/pan, 切回时在 snapshot 载入后恢复
    private fun tabViewKey(id: Int) = "tabView_$id"
    private fun readTabView(id: Int): FloatArray? {
        val s = prefs?.getString(tabViewKey(id), "") ?: return null
        val p = s.split(',')
        if (p.size != 3) return null
        val z = p[0].toFloatOrNull() ?: return null
        val px = p[1].toFloatOrNull() ?: return null
        val py = p[2].toFloatOrNull() ?: return null
        if (z <= 0f) return null
        return floatArrayOf(z, px, py)
    }
    private fun tabViewTimelineKey(id: Int) = "tabViewTl_$id"
    private fun writeTabView(id: Int, v: FloatArray) {
        if (v.size < 3 || v[0] <= 0f) return
        // 附带记录该视角是否保存于时间轴开启时: 后台回来恢复同一视角时不再强制重新 fit 重置
        prefs?.edit()?.putString(tabViewKey(id), "${v[0]},${v[1]},${v[2]}")
            ?.putBoolean(tabViewTimelineKey(id), timelineOpenState.value)?.apply()
    }
    private fun currentView(): FloatArray? {
        if (!started) return null
        return try {
            val v = nativeGetView()
            if (v != null && v.size >= 3 && v[0] > 0f) v else null
        } catch (_: Throwable) { null }
    }
    private fun rememberActiveView() {
        if (started) {
            try { if (nativeMapScene() != 0) return } catch (_: Throwable) { }
        }
        val v = currentView() ?: return
        writeTabView(activeTabState.intValue, v)
    }
    private fun applyTabView(id: Int) {
        if (!started) return
        val v = readTabView(id)
        if (v != null) nativeSetView(v[0], v[1], v[2])
        else nativeResetView()   // 从未打开过的标签: 适应窗口
    }
    // ---- 右侧色板: 60 格后备存储, 可见数量 6–60 ----
    private fun persistSidePalette() {
        val pal = sidePaletteState.value
        prefs?.edit()?.apply {
            for (i in 0 until minOf(60, pal.size)) putInt("sidePal$i", pal[i])
            putInt("sidePalCount", SidePalettePrefs.count.intValue.coerceIn(6, 60))
        }?.apply()
        pushChainPalette()
    }
    // 连色画笔: 把当前可见调色板颜色按顺序下发引擎(原生 ABGR)
    private fun pushChainPalette() {
        try {
            val pal = sidePaletteState.value
            val n = SidePalettePrefs.count.intValue.coerceIn(6, 60).coerceAtMost(pal.size)
            val arr = IntArray(n) { toNativeColor(pal[it]) }
            nativeSetChainPalette(arr)
        } catch (_: Throwable) { }
    }
    private fun palHex(c: Int): String =
        Integer.toHexString(c).uppercase().padStart(8, '0')
    // 调色板数组补齐到至少 6 格, 最多 60 格
    private fun padPalette(cols: List<Int>): IntArray {
        val n = cols.size.coerceIn(6, 60)
        return IntArray(n) { i -> if (i < cols.size) cols[i] else EP_SIDE_EXT60[i] }
    }
    // 色板去重: 保留用户前 6 格, 扩展槽撞色时换备用色, 避免两格同色
    private fun dedupePalette18(p: IntArray): IntArray {
        val fallback = EP_SIDE_EXT60.copyOf()
        val seen = HashSet<Int>(24)
        for (i in 0 until minOf(6, p.size)) seen.add(p[i] and 0xFFFFFF)
        var fi = 0
        for (i in 6 until p.size) {
            var c = p[i]
            if ((c and 0xFFFFFF) in seen) {
                while (fi < fallback.size && (fallback[fi] and 0xFFFFFF) in seen) fi++
                if (fi < fallback.size) c = fallback[fi]
            }
            seen.add(c and 0xFFFFFF)
            p[i] = c
        }
        return p
    }

    private fun loadPalettePresets() {
        val raw = prefs?.getString("palettePresets", "") ?: ""
        palettePresetsState.value = raw.split(';').mapNotNull { ent ->
            val p = ent.split('|', limit = 2)
            if (p.size != 2 || p[0].isBlank()) return@mapNotNull null
            val cols = p[1].split(',').mapNotNull { it.trim().toLongOrNull(16)?.toInt() }
            if (cols.isEmpty()) null else PalettePreset(p[0].trim().take(24), padPalette(cols))
        }
    }
    private fun persistPalettePresets() {
        val raw = palettePresetsState.value.joinToString(";") { pr ->
            pr.name.replace('|', ' ').replace('\n', ' ') + "|" +
                pr.colors.joinToString(",") { palHex(it) }
        }
        prefs?.edit()?.putString("palettePresets", raw)?.apply()
    }
    private fun savePalettePreset(name: String? = null) {
        val cur = palettePresetsState.value
        var nm = name?.trim()?.replace('|', ' ')?.take(24).orEmpty()
        if (nm.isBlank()) {
            var n = cur.size + 1
            while (cur.any { it.name == i18n("预设$n", "Preset $n", "Preset $n", "Предустановка $n") }) n++
            nm = i18n("预设$n", "Preset $n", "Preset $n", "Предустановка $n")
        }
        val n = SidePalettePrefs.count.intValue.coerceIn(6, 60)
        val cols = sidePaletteState.value.copyOf(n)
        val idx = cur.indexOfFirst { it.name == nm }
        palettePresetsState.value = if (idx >= 0) {
            cur.toMutableList().also { it[idx] = PalettePreset(nm, cols) }
        } else cur + PalettePreset(nm, cols)
        persistPalettePresets()
        android.widget.Toast.makeText(
            this,
            if (idx >= 0) i18n("已更新 $nm（${cols.size} 色）", "Updated $nm (${cols.size} colors)", "$nm diperbarui (${cols.size} warna)", "Обновлено $nm (${cols.size} цвета)")
            else i18n("已保存 $nm（${cols.size} 色）", "Saved $nm (${cols.size} colors)", "$nm disimpan (${cols.size} warna)", "Сохранено $nm (${cols.size} цветов)"),
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }
    private fun renamePalettePreset(i: Int, name: String) {
        val cur = palettePresetsState.value.toMutableList()
        if (i !in cur.indices) return
        var nm = name.trim().replace('|', ' ').replace('\n', ' ').take(24)
        if (nm.isBlank()) return
        var k = 2
        while (cur.indices.any { idx -> idx != i && cur[idx].name == nm }) {
            nm = name.trim().replace('|', ' ').take(20) + " $k"
            k++
        }
        cur[i] = cur[i].copy(name = nm)
        palettePresetsState.value = cur
        persistPalettePresets()
        android.widget.Toast.makeText(this, i18n("已改名为 $nm", "Renamed to $nm", "Nama diubah menjadi $nm", "Переименовано в $nm"),
            android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun applyPalettePreset(i: Int) {
        val pr = palettePresetsState.value.getOrNull(i) ?: return
        val n = pr.colors.size.coerceIn(6, 60)
        val full = sidePaletteState.value.copyOf()
        for (k in 0 until minOf(n, pr.colors.size)) full[k] = pr.colors[k]
        sidePaletteState.value = full
        SidePalettePrefs.count.intValue = n
        persistSidePalette()
        android.widget.Toast.makeText(this, i18n("已应用 ${pr.name}（${n} 色）", "Applied ${pr.name} ($n colors)", "Diterapkan ${pr.name} ($n warna)", "Применено ${pr.name} ($n цветов)"),
            android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun deletePalettePreset(i: Int) {
        val cur = palettePresetsState.value.toMutableList()
        if (i !in cur.indices) return
        cur.removeAt(i)
        palettePresetsState.value = cur
        persistPalettePresets()
    }
    private fun exportPresetsTo(uri: android.net.Uri) {
        try {
            // 永远带上当前色板: 即使一个预设都没保存, 导出文件也不会是空的
            val n = SidePalettePrefs.count.intValue.coerceIn(6, 60)
            val hasCurrent = palettePresetsState.value.any { it.name == "当前色板" }
            val curName = if (hasCurrent) i18n("当前色板(导出)", "Current palette (export)", "Palet saat ini (ekspor)", "Текущая палитра (экспорт)")
                else i18n("当前色板", "Current palette", "Palet saat ini", "Текущая палитра")
            val list = ArrayList<PalettePreset>(palettePresetsState.value.size + 1)
            list.add(PalettePreset(curName, sidePaletteState.value.copyOf(n)))
            palettePresetsState.value.forEach {
                if (it.name != curName && !(hasCurrent && it.name == "当前色板")) list.add(it)
            }
            val txt = buildString {
                append('\uFEFF')   // UTF-8 BOM: Windows 记事本直接打开中文不乱码
                append(i18n("# Endpix 调色板 v2\n"))
                append(i18n("# 每行: 名称|RRGGBBAA,...（最多 60 色）\n"))
                list.forEach { pr ->
                    val nm = pr.name.replace('|', ' ').replace('\n', ' ').trim()
                        .ifBlank { i18n("未命名") }
                    append(nm).append('|')
                    append(pr.colors.take(60).joinToString(",") { palHex(it) })
                    append('\n')
                }
            }
            val bytes = txt.toByteArray(Charsets.UTF_8)
            val out = contentResolver.openOutputStream(uri, "wt")
                ?: throw IllegalStateException(i18n("无法打开导出文件"))
            out.use { it.write(bytes); it.flush() }
            // 有些 SAF provider 只创建空文件; 写完再确认一次大小, 不再静默报成功
            val size = runCatching {
                contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
            }.getOrNull() ?: -1L
            if (size == 0L) throw IllegalStateException(i18n("导出文件为空"))
            android.widget.Toast.makeText(this,
                i18n("已导出 ${list.size} 个调色板（${bytes.size} 字节）",
                    "Exported ${list.size} palettes (${bytes.size} bytes)", "Diekspor ${list.size} palet (${bytes.size} byte)", "Экспортировано ${list.size} палитр (${bytes.size} байт)"),
                android.widget.Toast.LENGTH_SHORT).show()
        } catch (e: Throwable) {
            android.widget.Toast.makeText(this, i18n("导出失败：${e.message ?: "写入错误"}", "Export failed: ${e.message ?: "Write error"}", "Ekspor gagal: ${e.message ?: "Write error"}", "Экспорт не удался: ${e.message ?: "Write error"}"),
                android.widget.Toast.LENGTH_LONG).show()
        }
    }
    private fun importPresetsFrom(uri: android.net.Uri) {
        try {
            val txt = contentResolver.openInputStream(uri)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: return
            val list = palettePresetsState.value.toMutableList()
            var add = 0
            var upd = 0
            txt.removePrefix("\uFEFF").lineSequence().forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val p = line.split('|', limit = 2)
                if (p.size != 2) return@forEach
                val cols = p[1].split(',', ';')
                    .mapNotNull { it.trim().removePrefix("#").toLongOrNull(16)?.toInt() }
                if (cols.isEmpty()) return@forEach
                val nm = p[0].trim().replace('|', ' ').take(24).ifBlank { i18n("导入预设") }
                val pr = PalettePreset(nm, padPalette(cols))
                val idx = list.indexOfFirst { it.name == nm }
                if (idx >= 0) { list[idx] = pr; upd++ } else { list.add(pr); add++ }
            }
            if (add + upd == 0) {
                android.widget.Toast.makeText(this, i18n("没有找到可导入的调色板"),
                    android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            palettePresetsState.value = list
            persistPalettePresets()
            android.widget.Toast.makeText(this,
                if (upd > 0) i18n("已导入 $add 个预设，更新 $upd 个", "Imported $add presets, updated $upd", "Diimpor $add preset, diperbarui $upd", "Импортированы пресеты $add, обновлены $upd.")
                else i18n("已导入 $add 个预设", "Imported $add presets", "Diimpor $add preset", "Импортированные пресеты $add"),
                android.widget.Toast.LENGTH_SHORT).show()
        } catch (e: Throwable) {
            android.widget.Toast.makeText(this, i18n("导入失败：${e.message ?: "读取错误"}", "Import failed: ${e.message ?: "Read error"}", "Impor gagal: ${e.message ?: "Read error"}", "Не удалось импортировать: ${e.message ?: "Read error"}"),
                android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun recordDir(id: Int = activeTabState.intValue): java.io.File =
        java.io.File(filesDir, "timelapse/tab_$id").apply { mkdirs() }

    private fun countRecordedFrames(dir: java.io.File = recordDir()): Int {
        return dir.listFiles { f -> f.isFile && f.name.startsWith("r_") && f.name.endsWith(".png") }?.size ?: 0
    }

    /** 旧版录制帧直接放在 files/timelapse; 有旧帧且当前标签目录为空时搬进标签目录. */
    private fun migrateLegacyRecordDir() {
        try {
            val legacy = java.io.File(filesDir, "timelapse")
            val old = legacy.listFiles { f -> f.isFile } ?: return
            if (old.none { it.name.startsWith("r_") }) return
            val dest = recordDir()
            if (dest.listFiles { f -> f.name.startsWith("r_") }?.isNotEmpty() == true) return
            old.forEach { it.renameTo(java.io.File(dest, it.name)) }
        } catch (_: Throwable) { }
    }

    private fun resumeNativeRecording(dir: java.io.File = recordDir()) {
        val n = countRecordedFrames(dir)
        var elapsed = 0
        try {
            val mf = java.io.File(dir, "meta.csv")
            if (mf.exists()) mf.forEachLine { line ->
                val p = line.trim().split(',')
                if (p.size >= 8) p[1].toIntOrNull()?.let { elapsed = it }
            }
        } catch (_: Throwable) { }
        nativeResumeRecord(dir.absolutePath, n, elapsed)
    }

    private fun stopRecordingOnTabSwitch() {
        if (!recordOnState.value) return
        recordOnState.value = false
        // 记住这个标签正在录, 切回来时自动续录(不重新开始, 不清帧)
        recordTabs[activeTabState.intValue] = true
        nativeSetRecord(0, recordDir().absolutePath)
    }

    // ---- 地图编辑器: 标签/持久化/场景 ----
    private var mapModeActive = false
    private var mapSaveBusy = false
    // 引擎里当前加载的地图 id: 同一张地图切回/回前台时不再重载, 保住内存里的撤销/重做
    private var mapEngineId = -1
    private var canvasLoadedInEngine = false

    private fun mapDir() = java.io.File(filesDir, "maps").apply { mkdirs() }
    private fun mapFile(id: Int) = java.io.File(mapDir(), "map_$id.emap")
    private fun mapThumbFile(id: Int) = java.io.File(mapDir(), "map_$id.webp")
    private fun mapNameFile(id: Int) = java.io.File(mapDir(), "map_$id.name")
    private fun mapScratchFile(id: Int) = java.io.File(mapDir(), "scratch_$id.eps")
    private fun mapAssembleFile(id: Int) = java.io.File(mapDir(), "assemble_$id.eps")
    /** 组装块创建集底层文件(层 0 沿用旧文件名): assemble_<地图id>_<集id>.eps */
    private fun assembleTsFile(id: Int, tsId: Int) = java.io.File(mapDir(), "assemble_${id}_${tsId}.eps")
    /** 组装块创建集内某层数据文件: 层 0 = 旧文件, 其它层 = assemble_<地图id>_<集id>_<层id>.eps */
    private fun assembleLayerFile(id: Int, setId: Int, layerId: Int): java.io.File =
        if (layerId == 0) assembleTsFile(id, setId)
        else java.io.File(mapDir(), "assemble_${id}_${setId}_${layerId}.eps")
    /** -2=原生草稿未对应组装块层; 0=未选中的普通组装草稿; >0=当前装载的组装创建集 id */
    private var nativeAssembleTsId = -2
    /** 当前装载的创建集内图层 id (<= -1 表示无创建集) */
    private var nativeAssembleLayerId = -1
    /** 草稿工作区独立文件: 1=平铺化 scratch_<id>.eps, 2=组装块(当前集当前层独立文件/普通 assemble_<id>.eps) */
    private fun draftFile(kind: Int, id: Int): java.io.File =
        if (kind == 2) {
            val hub = com.endpix.nativeapp.ui.MapHub
            val set = hub.activeAssembleSet()
            if (set != null) {
                assembleLayerFile(id, set.id, hub.assembleActiveLayer.coerceAtLeast(0))
            } else mapAssembleFile(id)
        } else mapScratchFile(id)

    private fun deleteAssembleTsFiles(id: Int) {
        try {
            mapDir().listFiles()?.forEach { f ->
                if (f.name.startsWith("assemble_${id}_") &&
                    (f.name.endsWith(".eps") || f.name.endsWith(".eps.hist"))) {
                    try { f.delete() } catch (_: Throwable) { }
                }
            }
        } catch (_: Throwable) { }
    }

    /** 读取指定组装块创建集当前图层数据: tsId>0=该集当前层文件(独立尺寸), tsId<=0=普通组装草稿. */
    private fun loadAssembleScratch(id: Int, tsId: Int) {
        if (!started) return
        val hub = com.endpix.nativeapp.ui.MapHub
        hub.ensureAssembleLayerValid(false)
        val set = if (tsId > 0) hub.extraTilesets.firstOrNull { it.id == tsId } else null
        val target = if (set != null) set.id else 0
        val layerId = if (set != null) hub.assembleActiveLayer.coerceAtLeast(0) else -1
        val f = if (id > 0) {
            if (set != null) assembleLayerFile(id, set.id, layerId.coerceAtLeast(0))
            else mapAssembleFile(id)
        } else null
        val loaded = if (f != null && f.exists() && f.length() >= 12) {
            try { nativeMapScratchLoad(f.absolutePath) } catch (_: Throwable) { false }
        } else false
        if (!loaded) nativeMapScratchReset()
        val t = hub.activeTab()
        val maxDim = com.endpix.nativeapp.ui.MapHub.EXTRA_MAX_DIM
        val tw = (set?.cols ?: t?.draftAssembleW ?: 32).coerceIn(1, maxDim)
        val th = (set?.rows ?: t?.draftAssembleH ?: 32).coerceIn(1, maxDim)
        // 读取/重置后按元数据尺寸对齐(尺寸相同为 no-op; 离线改过尺寸时裁/扩保留左上)
        try { nativeMapScratchResize(tw, th, 1, 1) } catch (_: Throwable) { }
        nativeAssembleTsId = target
        nativeAssembleLayerId = layerId
        hub.scratchW = tw
        hub.scratchH = th
    }

    /** 图层显示模式下发原生(地图图层渲染过滤: 全部/堆积/单层). */
    private fun applyMapLayerViewMode() {
        if (!started) return
        try {
            nativeMapSetLayerViewMode(com.endpix.nativeapp.ui.MapHub.mapLayerViewMode)
        } catch (_: Throwable) { }
    }

    /** 组装块分层叠加: 按当前创建集模式/层序把当前层下方、上方的其它层 EPS 文件下发给原生渲染. */
    private fun refreshAssembleOverlays() {
        if (!started) return
        try {
            val hub = com.endpix.nativeapp.ui.MapHub
            val id = hub.activeId
            val set = hub.activeAssembleSet()
            if (hub.draftKind != 2 || id <= 0 || !hub.visible || set == null) {
                nativeMapSetAssembleOverlays(emptyArray<String>(), emptyArray<String>())
                return
            }
            fun paths(ids: List<Int>): Array<String> =
                ids.mapNotNull { lid ->
                    val f = assembleLayerFile(id, set.id, lid)
                    if (f.exists() && f.length() >= 12) f.absolutePath else null
                }.toTypedArray()
            val pair = hub.assembleOverlayLayers()
            nativeMapSetAssembleOverlays(paths(pair.first), paths(pair.second))
        } catch (_: Throwable) { }
    }

    /** 解析 EPS 草稿文件(兼容 EPS1 未压缩 / EPS2 zlib), 返回稀疏网格快照 [w,h,count,idx,id,...]. */
    private fun parseEpsGridSnapshot(f: java.io.File): IntArray? {
        val bytes = try { f.readBytes() } catch (_: Throwable) { return null }
        if (bytes.size < 12) return null
        fun le32(off: Int): Int =
            (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8) or
                ((bytes[off + 2].toInt() and 0xFF) shl 16) or ((bytes[off + 3].toInt() and 0xFF) shl 24)
        val magic = le32(0)
        val w = le32(4); val h = le32(8)
        if (w <= 0 || h <= 0 || w > 2048 || h > 2048) return null
        val total = w.toLong() * h.toLong()
        if (total > 2048L * 2048L) return null
        val rawLen = (total * 4L).toInt()
        val raw: ByteArray
        if (magic == 0x31535045) {   // EPS1
            if (bytes.size < 12 + rawLen) return null
            raw = bytes.copyOfRange(12, 12 + rawLen)
        } else if (magic == 0x32535045) {   // EPS2 zlib
            try {
                val inf = java.util.zip.Inflater()
                inf.setInput(bytes, 12, bytes.size - 12)
                val out = ByteArray(rawLen)
                var got = 0
                while (got < rawLen && !inf.finished()) {
                    val n = inf.inflate(out, got, rawLen - got)
                    if (n <= 0) break
                    got += n
                }
                inf.end()
                if (got != rawLen) return null
                raw = out
            } catch (_: Throwable) { return null }
        } else return null
        var count = 0
        for (i in 0 until total.toInt()) {
            val v = (raw[i * 4].toInt() and 0xFF) or ((raw[i * 4 + 1].toInt() and 0xFF) shl 8) or
                ((raw[i * 4 + 2].toInt() and 0xFF) shl 16) or ((raw[i * 4 + 3].toInt() and 0xFF) shl 24)
            if (v != 0) count++
        }
        val out = IntArray(3 + count * 2)
        out[0] = w; out[1] = h; out[2] = count
        var p = 3
        for (i in 0 until total.toInt()) {
            val v = (raw[i * 4].toInt() and 0xFF) or ((raw[i * 4 + 1].toInt() and 0xFF) shl 8) or
                ((raw[i * 4 + 2].toInt() and 0xFF) shl 16) or ((raw[i * 4 + 3].toInt() and 0xFF) shl 24)
            if (v != 0) { out[p++] = i; out[p++] = v }
        }
        return out
    }

    /** 当前组装块工作区/激活组装地块集的网格快照(给地块集总览的「组装块」页显示). */
    private fun mapAssembledGridSnapshot(): IntArray? {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (started && hub.draftKind == 2) {
            try {
                val g = nativeMapScratchGrid()
                if (g != null && g.size >= 3) return g
            } catch (_: Throwable) { }
        }
        val id = hub.activeId
        val set = hub.activeAssembleSet()
        val t = hub.activeTab()
        val tw = (set?.cols ?: t?.draftAssembleW ?: 32).coerceIn(1, com.endpix.nativeapp.ui.MapHub.EXTRA_MAX_DIM)
        val th = (set?.rows ?: t?.draftAssembleH ?: 32).coerceIn(1, com.endpix.nativeapp.ui.MapHub.EXTRA_MAX_DIM)
        if (id > 0) {
            val f = try {
                if (set != null) assembleLayerFile(id, set.id, hub.assembleActiveLayer.coerceAtLeast(0)) else mapAssembleFile(id)
            } catch (_: Throwable) { null }
            if (f != null && f.exists() && f.length() >= 12) {
                parseEpsGridSnapshot(f)?.let { return it }
            }
        }
        return intArrayOf(tw, th, 0)
    }

    /** 把若干稀疏网格按底→顶顺序合成为一张稀疏网格(上层非空覆盖下层). */
    private fun compositeAssembledGrids(grids: List<IntArray>, w0: Int, h0: Int): IntArray {
        val w = w0.coerceAtLeast(1)
        val h = h0.coerceAtLeast(1)
        if (w > 4096 || h > 4096 || w.toLong() * h.toLong() > 4_000_000L) return intArrayOf(w, h, 0)
        val dense = IntArray(w * h)
        for (g in grids) {
            val gw = g.getOrNull(0) ?: continue
            val gh = g.getOrNull(1) ?: continue
            if (gw <= 0 || gh <= 0) continue
            val cnt = g.getOrNull(2)?.coerceIn(0, ((g.size - 3) / 2).coerceAtLeast(0)) ?: 0
            for (k in 0 until cnt) {
                val idx = g[3 + k * 2]
                val id = g[4 + k * 2]
                if (id <= 0 || idx < 0 || idx >= gw * gh) continue
                val cx = idx % gw
                val cy = idx / gw
                if (cx >= w || cy >= h) continue
                dense[cy * w + cx] = id
            }
        }
        var count = 0
        for (v in dense) if (v != 0) count++
        val out = IntArray(3 + count * 2)
        out[0] = w; out[1] = h; out[2] = count
        var q = 3
        for (i in dense.indices) {
            if (dense[i] != 0) { out[q++] = i; out[q++] = dense[i] }
        }
        return out
    }

    /** 某组装块集全部分层网格快照: Map<地图层下标, [w,h,count,idx,id,...]>. 当前激活集当前层用原生实时网格, 其余读 EPS. */
    private fun mapAssembledLayerGridsSnapshot(setId: Int, mapId: Int, draftKind: Int): Map<Int, IntArray>? {
        val hub = com.endpix.nativeapp.ui.MapHub
        val set = hub.extraTilesets.firstOrNull { it.id == setId } ?: return null
        val layers = hub.setLayerIndices(set)
        if (layers.isEmpty()) return null
        val live: IntArray? = if (started && draftKind == 2 && setId == hub.enabledExtraTilesetId) {
            try { nativeMapScratchGrid() } catch (_: Throwable) { null }
        } else null
        val liveLayer = hub.assembleActiveLayer
        val out = LinkedHashMap<Int, IntArray>()
        for (lid in layers) {
            val g: IntArray = if (live != null && live.size >= 3 && lid == liveLayer) {
                live
            } else {
                val f = if (mapId > 0) try { assembleLayerFile(mapId, setId, lid) } catch (_: Throwable) { null } else null
                if (f != null && f.exists() && f.length() >= 12) parseEpsGridSnapshot(f) ?: intArrayOf(set.cols, set.rows, 0)
                else intArrayOf(set.cols, set.rows, 0)
            }
            out[lid] = g
        }
        return out
    }

    /** 全部组装地块集网格快照(显示用): 每集把所有地图层底→顶合成为一张网格; 当前层用原生实时草稿网格. */
    private fun mapAssembledGridsSnapshot(
        list: List<com.endpix.nativeapp.ui.ExtraTileset>,
        mapId: Int,
        activeTsId: Int,
        draftKind: Int,
    ): Map<Int, IntArray>? {
        val out = LinkedHashMap<Int, IntArray>()
        val hub = com.endpix.nativeapp.ui.MapHub
        val live: IntArray? = if (started && draftKind == 2) {
            try { nativeMapScratchGrid() } catch (_: Throwable) { null }
        } else null
        // key 0 = 组装块默认草稿(未创建组装地块集时放的内容也要在地块集总览「组装块」页可见)
        val draftG: IntArray = run {
            if (draftKind == 2 && activeTsId <= 0 && live != null && live.size >= 3) return@run live
            val f = if (mapId > 0) try { mapAssembleFile(mapId) } catch (_: Throwable) { null } else null
            val parsed = if (f != null && f.exists() && f.length() >= 12) parseEpsGridSnapshot(f) else null
            if (parsed != null) return@run parsed
            val t = hub.activeTab()
            val dw = (t?.draftAssembleW ?: 32).coerceIn(1, com.endpix.nativeapp.ui.MapHub.EXTRA_MAX_DIM)
            val dh = (t?.draftAssembleH ?: 32).coerceIn(1, com.endpix.nativeapp.ui.MapHub.EXTRA_MAX_DIM)
            intArrayOf(dw, dh, 0)
        }
        out[0] = draftG
        val liveLayer = hub.assembleActiveLayer
        for (ts in list) {
            val layers = hub.setLayerIndices(ts)
            val grids = ArrayList<IntArray>(layers.size)
            for (lid in layers) {
                if (draftKind == 2 && activeTsId > 0 && ts.id == activeTsId &&
                    lid == liveLayer && live != null && live.size >= 3) {
                    grids.add(live)
                    continue
                }
                val f = if (mapId > 0) try { assembleLayerFile(mapId, ts.id, lid) } catch (_: Throwable) { null } else null
                val g = if (f != null && f.exists() && f.length() >= 12) parseEpsGridSnapshot(f) else null
                grids.add(g ?: intArrayOf(ts.cols, ts.rows, 0))
            }
            out[ts.id] = compositeAssembledGrids(grids, ts.cols, ts.rows)
        }
        return out
    }

    /** 平铺化角色颜色+方向标记: 只显示当前选中平铺对象自己已设置的外八(0x1FF)/内四(0x1E00)标记. */
    private fun syncTilingMarks() {
        if (!started) return
        val hub = com.endpix.nativeapp.ui.MapHub
        try {
            val enabledObj = hub.tilingObjects.firstOrNull { it.id == hub.enabledTilingId }
            val on = hub.draftKind == 1 && enabledObj != null &&
                (enabledObj.outerSet || enabledObj.innerSet)
            var mask = 0
            if (on && enabledObj != null) {
                if (enabledObj.outerSet) mask = mask or 0x1FF
                if (enabledObj.innerSet) mask = mask or 0x1E00
            }
            nativeMapSetTilingMarks(if (on) 1 else 0)
            nativeMapSetTilingRoleMask(mask)
        } catch (_: Throwable) { }
    }

    /** 上传子AI生成的平铺化角色标记图标图集(4×4格)给原生GL渲染. */
    private fun uploadTilingMarkerAtlas() {
        if (!started) return
        try {
            val bmp = com.endpix.nativeapp.ui.TilingMarkerIcons.buildAtlas()
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            nativeMapSetTilingMarkerAtlas(w, h, px)
        } catch (_: Throwable) { }
    }

    /** 地图加载完/面包重建后恢复当前草稿工作区(平铺化/组装块各自草稿/各组装地块集层). */
    private fun restoreDraftAfterMapLoad() {
        val hub = com.endpix.nativeapp.ui.MapHub
        val id = hub.activeId
        if (id <= 0 || !started) return
        try {
            if (hub.draftKind == 2) {
                nativeMapSetScratchMode(1)
                loadAssembleScratch(id, hub.enabledExtraTilesetId)
                refreshAssembleOverlays()
            } else if (hub.draftKind == 1) {
                nativeMapSetScratchMode(1)
                try { nativeMapScratchLoad(mapScratchFile(id).absolutePath) } catch (_: Throwable) { }
                try { nativeMapScratchResize(hub.scratchW, hub.scratchH, 1, 1) } catch (_: Throwable) { }
            } else {
                try { nativeMapScratchLoad(mapScratchFile(id).absolutePath) } catch (_: Throwable) { }
            }
        } catch (_: Throwable) { }
        syncTilingMarks()
        applyMapLayerViewMode()
    }

    /** 地图标签缩略图 sidecar: 缓存列表/标签栏共用; 只在活动地图保存后生成. */
    private fun writeMapThumb(id: Int) {
        try {
            val t = nativeMapThumbnail(96) ?: return
            if (t.size < 3) return
            val w = t[0]; val h = t[1]
            if (w <= 0 || h <= 0 || t.size < 2 + w * h) return
            val px = t.copyOfRange(2, 2 + w * h)
            val bmp = android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
            mapThumbFile(id).outputStream().use {
                bmp.compress(android.graphics.Bitmap.CompressFormat.WEBP_LOSSY, 80, it)
            }
            bmp.recycle()
        } catch (_: Throwable) { }
    }
    private fun mapActiveFile(): java.io.File? {
        val id = com.endpix.nativeapp.ui.MapHub.activeId
        return if (id > 0) mapFile(id) else null
    }
    private fun toastMap(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun loadMapPrefs() {
        com.endpix.nativeapp.ui.MapHub.showMinimap =
            (prefs ?: getSharedPreferences("endpix", android.content.Context.MODE_PRIVATE))
                .getBoolean("mapMmOn", true)
        com.endpix.nativeapp.ui.MapHub.restore(prefs?.getString("mapTabs", null))
        val act = prefs?.getInt("mapActive", 0) ?: 0
        if (com.endpix.nativeapp.ui.MapHub.tabs.any { it.id == act })
            com.endpix.nativeapp.ui.MapHub.activeId = act
        mapModeActive = (prefs?.getBoolean("mapModeActive", false) ?: false) &&
            com.endpix.nativeapp.ui.MapHub.tabs.isNotEmpty()
        com.endpix.nativeapp.ui.MapHub.visible = mapModeActive
        com.endpix.nativeapp.ui.MapHub.persist = { json ->
            prefs?.edit()?.putString("mapTabs", json)?.apply()
        }
    }

    private fun saveMapPrefs() {
        prefs?.edit()
            ?.putString("mapTabs", com.endpix.nativeapp.ui.MapHub.toJson())
            ?.putInt("mapActive", com.endpix.nativeapp.ui.MapHub.activeId)
            ?.putBoolean("mapModeActive", mapModeActive)
            ?.commit()
    }

    private fun saveBase64Links() {
        prefs?.edit()
            ?.putString("base64CanvasLinks", com.endpix.nativeapp.ui.Base64EditHub.toJson())
            ?.commit()
    }

    // 把当前地图视口记到活动标签; 切前后台/切标签/重建 Surface 后恢复
    private fun captureMapView() {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (!started || !hub.visible) return
        try {
            val v = nativeMapView() ?: return
            if (v.size >= 3 && v[0] > 0.0001f) {
                hub.activeTab()?.let {
                    it.viewZ = v[0]; it.viewX = v[1]; it.viewY = v[2]
                }
            }
        } catch (_: Throwable) { }
    }

    private fun restoreMapView(id: Int) {
        if (!started) return
        val t = com.endpix.nativeapp.ui.MapHub.tab(id) ?: return
        if (t.viewZ <= 0.0001f) return
        try { nativeMapSetView(t.viewZ, t.viewX, t.viewY) } catch (_: Throwable) { }
    }

    private fun applyMapStyleNative() {
        if (!started) return
        val p = com.endpix.nativeapp.ui.MapViewPrefs
        try {
            nativeMapStyle(p.bgColor, p.borderOn, p.borderColor,
                p.chkOn, p.chkCell, p.chkA, p.chkB,
                p.gridOn, p.gridCustomOn, p.gridCell,
                p.gridColor, p.gridAlpha, p.gridLineW)
        } catch (_: Throwable) { }
    }

    private fun mapSaveActive() {
        if (!started) return
        captureMapView()
        val sid = com.endpix.nativeapp.ui.MapHub.activeId
        if (sid > 0) try {
            if (nativeMapScratchDirty()) {
                val k = com.endpix.nativeapp.ui.MapHub.draftKind
                nativeMapScratchSave(draftFile(if (k == 0) 1 else k, sid).absolutePath)
            }
        } catch (_: Throwable) { }
        val f = mapActiveFile() ?: return
        try {
            // 地图本体 + 撤销/重做历史在同一引擎动作里按同一 rev 落盘(v3 压缩历史)
            nativeMapSaveWithHistory(f.absolutePath)
            com.endpix.nativeapp.ui.MapHub.dirty = false
            writeMapThumb(com.endpix.nativeapp.ui.MapHub.activeId)
        } catch (_: Throwable) { }
    }

    private fun mapSaveAsync() {
        if (!started || mapSaveBusy) return
        val f = mapActiveFile() ?: return
        mapSaveBusy = true
        Thread {
            var ok = false
            try { ok = nativeMapSaveWithHistory(f.absolutePath) } catch (_: Throwable) { }
            if (ok) try { writeMapThumb(com.endpix.nativeapp.ui.MapHub.activeId) } catch (_: Throwable) { }
            runOnUiThread {
                mapSaveBusy = false
                if (ok) com.endpix.nativeapp.ui.MapHub.dirty = false
            }
        }.start()
    }

    /** 触发器对象轻量同步: 版本号变化才重新解析(标签/属性层逐帧调用, 拖动时跟手不甩尾). */
    private fun refreshMapObjsOnly() {
        val hub = com.endpix.nativeapp.ui.MapHub
        try {
            val orev = nativeMapObjRev()
            if (orev != hub.objRev) {
                hub.objRev = orev
                val ob = nativeMapObjects() ?: ""
                hub.triggerObjs = ob.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
                    val p = line.split('	')
                    if (p.size >= 9) com.endpix.nativeapp.ui.MapObjMeta(
                        p[0].toIntOrNull() ?: -1, p[1].toIntOrNull() ?: 0,
                        p[2].toIntOrNull() ?: 0, p[3].toIntOrNull() ?: 0,
                        p[4].toIntOrNull() ?: 1000, p[5].toIntOrNull() ?: 1000,
                        p[6], p[7], p[8]
                    ) else null
                }.toList()
            }
        } catch (_: Throwable) { }
    }

    private fun refreshMapInfo() {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (!started || !hub.visible) return
        try {
            val li = nativeMapLayerInfo() ?: IntArray(0)
            if (li.size >= 4 && li[0] > 0) {
                hub.layerCount = li[0]
                hub.activeLayer = li[1]
                hub.visMask = li[2]
                hub.lockMask = li[3]
            }
            try {
                val gf = nativeMapGroundFill()
                if (gf != null && gf.size >= 5) {
                    val gl = gf[0]
                    val gm = gf[1]
                    val gt = gf[2]
                    if (hub.groundLayer != gl) hub.groundLayer = gl
                    if (hub.groundMissing != gm) hub.groundMissing = gm
                    if (hub.groundTotal != gt) hub.groundTotal = gt
                }
            } catch (_: Throwable) { }
            // 持续未满闪烁开启中: 地块增删/补填/撤销/切图后实时重算闪烁段(不移动视角)
            if (hub.groundFlashEnabled && hub.draftKind == 0) {
                val tr = try { nativeMapThumbRev() } catch (_: Throwable) { 0 }
                val key = "${hub.activeId}:${hub.groundLayer}:${hub.groundMissing}:${hub.groundTotal}:$tr"
                if (key != groundFlashRefreshKey) {
                    groundFlashRefreshKey = key
                    refreshGroundFlashRuns()
                }
            } else if (!hub.groundFlashEnabled) {
                groundFlashRefreshKey = ""
            }
            hub.undoCount = nativeMapUndoCount()
            hub.redoCount = nativeMapRedoCount()
            hub.dirty = nativeMapDirty()
            // 图层名/类型/透明度/对象数 + 当前触发器对象
            try {
                val lp = nativeMapLayerProps() ?: ""
                if (lp.isNotEmpty()) {
                    val metas = lp.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
                        val p = line.split('	')
                        if (p.size >= 4) com.endpix.nativeapp.ui.MapLayerMeta(
                            p[0], p[1].toIntOrNull() ?: 0,
                            p[2].toIntOrNull() ?: 1000, p[3].toIntOrNull() ?: 0
                        ) else null
                    }.toList()
                    if (metas != hub.layerMeta) hub.layerMeta = metas
                }
                val so = nativeMapSelectedObject() ?: ""
                val obj = if (so.isNotBlank()) {
                    val p = so.split('	')
                    if (p.size >= 9) com.endpix.nativeapp.ui.MapObjMeta(
                        p[0].toIntOrNull() ?: -1, p[1].toIntOrNull() ?: 0,
                        p[2].toIntOrNull() ?: 0, p[3].toIntOrNull() ?: 0,
                        p[4].toIntOrNull() ?: 1000, p[5].toIntOrNull() ?: 1000,
                        p[6], p[7], p[8]
                    ) else null
                } else null
                if (obj != hub.selectedObject) hub.selectedObject = obj
                // 全部触发器对象: 版本号变化才重新解析, 避免每 300ms 分配
                refreshMapObjsOnly()
            } catch (_: Throwable) { }
            val pk = nativeMapPicked()
            hub.pickedTile = pk
            if (hub.tool == 3 && pk > 0 && pk != hub.selectedTile) hub.chooseTile(pk)
            val sz = nativeMapSize() ?: IntArray(0)
            if (sz.size >= 4 && sz[0] > 0) {
                hub.activeTab()?.let {
                    it.wTiles = sz[0]; it.hTiles = sz[1]
                    it.tileW = sz[2]; it.tileH = sz[3]
                }
            }
        } catch (_: Throwable) { }
    }

    private fun reloadMapAtlas() {
        val hub = com.endpix.nativeapp.ui.MapHub
        try {
            val png = nativeMapAtlasPng() ?: ByteArray(0)
            if (png.isEmpty()) {
                hub.tileset = null
                hub.tsCols = 0; hub.tsRows = 0
                hub.tilesetBlocks = emptyList()
                return
            }
            val info = nativeMapTilesetInfo() ?: IntArray(0)
            val bmp = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size)
            if (bmp == null) {
                hub.tileset = null
                return
            }
            if (info.size >= 6 && info[2] > 0 && info[3] > 0 && bmp.width > 0 && bmp.height > 0) {
                val w = bmp.width; val h = bmp.height
                val argb = IntArray(w * h)
                bmp.getPixels(argb, 0, w, 0, 0, w, h)
                nativeMapSetTileset(w, h, info[2], info[3], info[4], info[5], argb, png, false)
                hub.tileset = bmp
                hub.tsTileW = hub.activeTab()?.tileW ?: 16
                hub.tsTileH = hub.activeTab()?.tileH ?: 16
                hub.tsCols = info[2]; hub.tsRows = info[3]
                hub.tsMargin = info[4]; hub.tsSpacing = info[5]
                // 切地图/冷启动: 恢复该地图标签保存的源地块集分块; 空则整图默认块
                hub.restoreTilesetBlocks(bmp.width, bmp.height, info[2], info[3])
                if (hub.selectedTile <= 0) hub.chooseTile(1)
            } else {
                hub.tileset = bmp
                val c = if (hub.tsCols > 0) hub.tsCols
                        else (bmp.width / hub.tsTileW.coerceAtLeast(1)).coerceAtLeast(1)
                val r = if (hub.tsRows > 0) hub.tsRows
                        else (bmp.height / hub.tsTileH.coerceAtLeast(1)).coerceAtLeast(1)
                hub.restoreTilesetBlocks(bmp.width, bmp.height, c, r)
            }
        } catch (_: Throwable) { }
    }

    private fun importMapTileset(bmp: android.graphics.Bitmap, tw: Int, th: Int,
                                 margin: Int, spacing: Int, cols: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val replace = hub.tilesetImportReplace
        val srcName = hub.pendingTilesetName
        val oldBmp = hub.tileset
        val oldBlocks = hub.tilesetBlocks.toList()
        val oldCols = hub.tsCols
        val oldRows = hub.tsRows
        val oldMargin = hub.tsMargin
        val oldSpacing = hub.tsSpacing
        Thread {
            try {
                val w = bmp.width; val h = bmp.height
                val srcRows = ((h - 2 * margin + spacing) / (th + spacing)).coerceAtLeast(1)
                // 添加独立地块集: 保留原图集/分块与原 tileId; 更宽的块扩大图集列数, 不再换行切成窄条
                if (!replace && oldBmp != null && oldCols > 0 && oldRows > 0 &&
                    oldBmp.width > 0 && oldBmp.height > 0) {
                    val srcCols = cols.coerceAtLeast(1)
                    val blockCols = srcCols
                    val addRows = srcRows
                    val newCols = maxOf(oldCols, srcCols)
                    val widen = newCols > oldCols
                    val newRowsTotal = oldRows + addRows
                    val stepX = tw + oldSpacing
                    val stepY = th + oldSpacing
                    val newW = maxOf(oldBmp.width, oldMargin * 2 + newCols * stepX - oldSpacing)
                    val newH = maxOf(oldBmp.height, oldMargin * 2 + newRowsTotal * stepY - oldSpacing)
                    if (newCols > 4096 || newRowsTotal > 4096 || newW > 16383 || newH > 16383 ||
                        newW.toLong() * newH > 64_000_000L) {
                        runOnUiThread {
                            android.widget.Toast.makeText(this,
                                i18n("追加后图集过大（${newW}×${newH}），已取消；可改用「换图」",
                                    "Appended atlas too large (${newW}×${newH}); cancelled, use Replace image instead",
                                    "Atlas gabungan terlalu besar (${newW}×${newH}); dibatalkan, gunakan Ganti gambar", "Прикрепленный атлас слишком велик (${newW}×${newH}); отменено, вместо этого используйте «Заменить изображение»"),
                                android.widget.Toast.LENGTH_LONG).show()
                        }
                        return@Thread
                    }
                    val out = android.graphics.Bitmap.createBitmap(newW, newH,
                        android.graphics.Bitmap.Config.ARGB_8888)
                    val c = android.graphics.Canvas(out)
                    c.drawBitmap(oldBmp, 0f, 0f, null)
                    val paint = android.graphics.Paint().apply { isFilterBitmap = false }
                    val src = android.graphics.Rect()
                    val dst = android.graphics.Rect()
                    for (r in 0 until srcRows) {
                        for (col in 0 until srcCols) {
                            val destRow = oldRows + r
                            val destCol = col
                            val sx = margin + col * (tw + spacing)
                            val sy = margin + r * (th + spacing)
                            if (sx < 0 || sy < 0 || sx + tw > w || sy + th > h) continue
                            src.set(sx, sy, sx + tw, sy + th)
                            val dx = oldMargin + destCol * stepX
                            val dy = oldMargin + destRow * stepY
                            dst.set(dx, dy, dx + tw, dy + th)
                            c.drawBitmap(bmp, src, dst, paint)
                        }
                    }
                    val outW = out.width; val outH = out.height
                    val argb = IntArray(outW * outH)
                    out.getPixels(argb, 0, outW, 0, 0, outW, outH)
                    val bos = java.io.ByteArrayOutputStream()
                    out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                    val png = bos.toByteArray()
                    val newBlock = com.endpix.nativeapp.ui.MapTilesetBlock(
                        name = srcName.ifBlank { i18n("新地块集", "New tileset", "Set ubin baru", "Новый набор плиток") },
                        x = 0,
                        y = oldRows * stepY,
                        w = (oldMargin + blockCols * stepX - oldSpacing).coerceAtLeast(1),
                        h = (oldMargin + addRows * stepY - oldSpacing).coerceAtLeast(1),
                        cols = blockCols, rows = addRows,
                        atlasCols = newCols, atlasRow = oldRows,
                        external = true,
                    )
                    if (widen) {
                        try { remapMapDraftEpsFiles(hub.activeId, oldCols, oldRows, newCols) } catch (_: Throwable) { }
                    }
                    runOnUiThread {
                        try {
                            if (widen) {
                                nativeMapRemapColumns(oldCols, oldRows, newCols)
                                hub.remapAtlasColumns(oldCols, oldRows, newCols)
                            }
                            nativeMapSetTileset(outW, outH, newCols, newRowsTotal,
                                oldMargin, oldSpacing, argb, png, true)
                            val kept = oldBlocks.ifEmpty {
                                listOf(hub.defaultTilesetBlock(oldBmp.width, oldBmp.height, oldCols, oldRows))
                            }.let { if (widen) it.map { b -> b.copy(atlasCols = newCols) } else it }
                            hub.tileset = out
                            hub.tsTileW = tw; hub.tsTileH = th
                            hub.tsCols = newCols; hub.tsRows = newRowsTotal
                            hub.tsMargin = oldMargin; hub.tsSpacing = oldSpacing
                            hub.updateTilesetBlocks(kept + newBlock)
                            hub.chooseTile(oldRows * newCols + 1)
                            hub.pendingTilesetName = ""
                            saveMapPrefs()
                            mapSaveActive()
                            android.widget.Toast.makeText(this@MainActivity,
                                i18n("已添加独立地块集（${blockCols}×${addRows} 格）",
                                    "Added separate tileset (${blockCols}×${addRows} tiles)",
                                    "Menambahkan set ubin terpisah (${blockCols}×${addRows} ubin)", "Добавлен отдельный набор плиток (плитки ${blockCols}×${addRows})."),
                                android.widget.Toast.LENGTH_SHORT).show()
                        } catch (_: Throwable) { }
                    }
                    return@Thread
                }
                // 换图或当前没有图集: 替换整张图集(原行为)
                val argb = IntArray(w * h)
                bmp.getPixels(argb, 0, w, 0, 0, w, h)
                val bos = java.io.ByteArrayOutputStream()
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                val png = bos.toByteArray()
                runOnUiThread {
                    try {
                        nativeMapSetTileset(w, h, cols, srcRows, margin, spacing, argb, png, true)
                        hub.tileset = bmp
                        hub.tsTileW = tw; hub.tsTileH = th
                        hub.tsCols = cols; hub.tsRows = srcRows
                        hub.tsMargin = margin; hub.tsSpacing = spacing
                        hub.updateTilesetBlocks(listOf(
                            hub.defaultTilesetBlock(bmp.width, bmp.height, cols, srcRows, external = true)
                        ))
                        hub.chooseTile(1)
                        hub.pendingTilesetName = ""
                        saveMapPrefs()
                        mapSaveActive()
                    } catch (_: Throwable) { }
                }
            } catch (_: Throwable) { }
        }.start()
    }

    // ---- 统一走「追加独立地块集块」流程: 新导入(Base64/地图/地块库)共用 ----
    private data class ImportSourceBlock(
        val name: String,
        val bmp: android.graphics.Bitmap,
        val srcOffsetX: Int,
        val srcOffsetY: Int,
        val srcSpacing: Int,
        val cols: Int,
        val rows: Int,
        val propsByLocal: Map<Int, List<com.endpix.nativeapp.ui.TsTileProp>>,
        val customByLocal: Map<Int, List<com.endpix.nativeapp.ui.TsTileProp>>,
        val base64: Boolean = false,
    )

    private fun tilePixelsSignature(bmp: android.graphics.Bitmap, x: Int, y: Int, tw: Int, th: Int): Long {
        if (tw <= 0 || th <= 0) return 0L
        if (x < 0 || y < 0 || x + tw > bmp.width || y + th > bmp.height) return 0L
        val arr = IntArray(tw * th)
        try { bmp.getPixels(arr, 0, tw, x, y, tw, th) } catch (_: Throwable) { return 0L }
        var h = -3750763034362895579L
        for (px in arr) h = (h xor (px.toLong() and 0xFFFFFFFFL)) * 1099511628211L
        return h xor (tw.toLong() shl 32) xor th.toLong()
    }

    private fun currentAtlasSignatures(
        bmp: android.graphics.Bitmap,
        blocks: List<com.endpix.nativeapp.ui.MapTilesetBlock>,
        tw: Int, th: Int, margin: Int, spacing: Int,
    ): HashSet<Long> {
        val out = HashSet<Long>()
        val stepX = tw + spacing
        val stepY = th + spacing
        for (b in blocks) {
            if (b.cols <= 0 || b.rows <= 0) continue
            for (r in 0 until b.rows) for (c in 0 until b.cols) {
                out.add(tilePixelsSignature(bmp, b.x + margin + c * stepX, b.y + margin + r * stepY, tw, th))
            }
        }
        return out
    }

    private fun scaleBitmapMax(src: android.graphics.Bitmap, maxSide: Int): android.graphics.Bitmap {
        val m = maxOf(src.width, src.height)
        if (m <= maxSide || m <= 0) return src
        val s = maxSide.toFloat() / m
        val w = (src.width * s).toInt().coerceAtLeast(1)
        val h = (src.height * s).toInt().coerceAtLeast(1)
        return try { android.graphics.Bitmap.createScaledBitmap(src, w, h, false) } catch (_: Throwable) { src }
    }

    private fun importExternalTilesetDirect(name: String, bmp: android.graphics.Bitmap,
                                           offsetX: Int, offsetY: Int, spacing: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val tab = hub.activeTab()
        val tw = tab?.tileW ?: hub.tsTileW
        val th = tab?.tileH ?: hub.tsTileH
        if (tw <= 0 || th <= 0 || bmp.width <= 0 || bmp.height <= 0) return
        val ox = offsetX.coerceIn(0, (bmp.width - tw).coerceAtLeast(0))
        val oy = offsetY.coerceIn(0, (bmp.height - th).coerceAtLeast(0))
        val sp = spacing.coerceIn(0, 256)
        val cols = ((bmp.width - ox + sp) / (tw + sp)).coerceAtLeast(1)
        val rows = ((bmp.height - oy + sp) / (th + sp)).coerceAtLeast(1)
        val payload = ImportSourceBlock(
            name = name.ifBlank { i18n("Base64", "Base64", "Base64", "База64") },
            bmp = bmp, srcOffsetX = ox, srcOffsetY = oy, srcSpacing = sp, cols = cols, rows = rows,
            propsByLocal = emptyMap(), customByLocal = emptyMap(), base64 = true
        )
        appendImportedBlocksAsync(listOf(payload), "Base64")
    }

    // ---- Base64 地块集「画布编辑」: 新画布标签打开 Base64 块图像, 编辑后重新导入回地图 ----
    private fun openBase64BlockInCanvas(blockIndex: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val mapId = hub.activeId
        val tab = hub.tab(mapId)
        val atlas = hub.tileset
        val b = hub.tilesetBlocks.getOrNull(blockIndex)
        if (mapId <= 0 || tab == null || atlas == null || b == null ||
            !b.isBase64Block) {
            android.widget.Toast.makeText(this,
                i18n("仅 Base64 地块集支持画布编辑",
                    "Only Base64 tilesets support canvas editing",
                    "Hanya set ubin Base64 yang mendukung pengeditan kanvas",
                    "Редактирование на холсте поддерживается только для наборов плиток Base64"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (b.w <= 0 || b.h <= 0 || b.x < 0 || b.y < 0 ||
            b.x + b.w > atlas.width || b.y + b.h > atlas.height) {
            android.widget.Toast.makeText(this,
                i18n("Base64 地块集区域无效，无法编辑",
                    "Base64 tileset area is invalid; cannot edit",
                    "Area set ubin Base64 tidak valid; tidak dapat diedit",
                    "Область набора плиток Base64 недействительна; редактирование невозможно"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        // 同一地图同一块已有关联画布标签: 直接切回继续编辑, 不重复新建
        val existing = com.endpix.nativeapp.ui.Base64EditHub.linkForMapBlock(mapId, blockIndex)
        if (existing != null && tabsState.value.any { it.id == existing.canvasTabId }) {
            mapExit()
            selectTab(existing.canvasTabId)
            android.widget.Toast.makeText(this,
                i18n("已切回该 Base64 地块的编辑画布",
                    "Switched back to this Base64 block's editing canvas",
                    "Kembali ke kanvas pengeditan blok Base64 ini",
                    "Возврат к холсту редактирования этого блока Base64"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val w = b.w
        val h = b.h
        val crop = try {
            android.graphics.Bitmap.createBitmap(atlas, b.x, b.y, w, h)
        } catch (_: Throwable) { null }
        if (crop == null) {
            android.widget.Toast.makeText(this,
                i18n("读取 Base64 地块图像失败", "Failed to read Base64 tileset image",
                    "Gagal membaca gambar set ubin Base64", "Не удалось прочитать изображение набора плиток Base64"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        // 旧数据由名称推断的 Base64 块: 补写 b64 标记后保存
        if (!b.base64) {
            val mb = hub.tilesetBlocks.toMutableList()
            if (blockIndex in mb.indices) {
                mb[blockIndex] = mb[blockIndex].copy(external = true, base64 = true)
                hub.updateTilesetBlocks(mb)
            }
            saveMapPrefs()
        }
        val argb = IntArray(w * h)
        try { crop.getPixels(argb, 0, w, 0, 0, w, h) } catch (_: Throwable) { }
        crop.recycle()
        for (i in argb.indices) {
            val c = argb[i]
            argb[i] = (c and 0xFF00FF00.toInt()) or
                ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
        }
        mapExit()
        if (!addTab(w, h)) return
        val tabId = activeTabState.intValue
        val tn = (b.name.trim().ifBlank { "Base64" }).take(12)
        renameTab(tabId, tn)
        noteTabSize(tabId, w, h)
        nativeImportImage(w, h, argb)
        nativeConfirmSel()
        handler.postDelayed({ saveActiveTab() }, 450)
        com.endpix.nativeapp.ui.Base64EditHub.addOrUpdate(
            com.endpix.nativeapp.ui.Base64CanvasLink(
                canvasTabId = tabId, mapTabId = mapId, blockIndex = blockIndex,
                blockName = b.name, bx = b.x, by = b.y, bw = w, bh = h,
                cols = b.cols, rows = b.rows
            )
        )
        android.widget.Toast.makeText(this,
            i18n("已在画布新标签打开 Base64 地块（${w}×${h}），编辑后可在设置菜单点「完成回到地图」",
                "Opened Base64 tileset in a new canvas tab (${w}×${h}); edit then tap “Finish & return to map” in Settings",
                "Set ubin Base64 dibuka di tab kanvas baru (${w}×${h}); setelah diedit, ketuk “Selesai & kembali ke peta” di Pengaturan",
                "Набор плиток Base64 открыт на новом холсте (${w}×${h}); после правки нажмите «Готово: вернуться на карту» в Настройках"),
            android.widget.Toast.LENGTH_LONG).show()
    }

    private fun resolveBase64LinkBlock(
        blocks: List<com.endpix.nativeapp.ui.MapTilesetBlock>,
        link: com.endpix.nativeapp.ui.Base64CanvasLink
    ): Pair<Int, com.endpix.nativeapp.ui.MapTilesetBlock>? {
        blocks.getOrNull(link.blockIndex)?.let { b ->
            if (b.x == link.bx && b.y == link.by && b.w == link.bw && b.h == link.bh &&
                b.cols == link.cols && b.rows == link.rows) return link.blockIndex to b
        }
        val exact = blocks.indexOfFirst {
            it.x == link.bx && it.y == link.by && it.w == link.bw && it.h == link.bh &&
                it.cols == link.cols && it.rows == link.rows
        }
        if (exact >= 0) return exact to blocks[exact]
        val byName = blocks.indexOfFirst {
            it.isBase64Block && it.name == link.blockName
        }
        if (byName >= 0) return byName to blocks[byName]
        val b64 = blocks.indexOfFirst { it.isBase64Block }
        if (b64 >= 0) return b64 to blocks[b64]
        return null
    }

    private fun reimportBase64CanvasToMap(link: com.endpix.nativeapp.ui.Base64CanvasLink) {
        if (link.canvasTabId != activeTabState.intValue) {
            android.widget.Toast.makeText(this,
                i18n("请先切换到对应的编辑画布标签",
                    "Switch to the linked editing canvas tab first",
                    "Beralih ke tab kanvas pengeditan terkait dulu",
                    "Сначала переключитесь на связанную вкладку холста редактирования"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val hub = com.endpix.nativeapp.ui.MapHub
        val mapTab = hub.tab(link.mapTabId)
        val mapF = mapFile(link.mapTabId)
        if (mapTab == null || !mapF.exists()) {
            android.widget.Toast.makeText(this,
                i18n("找不到来源地图标签或地图文件，无法重新导入",
                    "Source map tab or map file not found; cannot re-import",
                    "Tab peta sumber atau file peta tidak ditemukan; tidak dapat mengimpor ulang",
                    "Вкладка исходной карты или файл карты не найдены; повторный импорт невозможен"),
                android.widget.Toast.LENGTH_LONG).show()
            com.endpix.nativeapp.ui.Base64EditHub.removeCanvas(link.canvasTabId)
            return
        }
        val blocksRaw = mapTab.blocksJson
        android.widget.Toast.makeText(this,
            i18n("正在更新 Base64 地块集并回到地图…", "Updating Base64 tileset and returning to map...", "Memperbarui set ubin Base64 dan kembali ke peta...", "Обновление набора плиток Base64 и возврат к карте..."),
            android.widget.Toast.LENGTH_SHORT).show()
        Thread {
            val tmp = java.io.File(cacheDir, "endpix_b64_reimport.png")
            var err = ""
            var ok = false
            var newBlocksJson: String? = null
            var newPropsJson: String? = null
            var newCustomJson: String? = null
            var newLink: com.endpix.nativeapp.ui.Base64CanvasLink? = null
            var removedLink = false
            try {
                if (tmp.exists()) tmp.delete()
                val r = try { nativeExportPng(tmp.absolutePath, 1) } catch (e: Throwable) { "err ${e.message}" }
                val edited = if (tmp.exists() && tmp.length() > 0)
                    android.graphics.BitmapFactory.decodeFile(tmp.absolutePath) else null
                if (edited == null) {
                    err = r.ifBlank { i18n("导出画布失败", "Failed to export canvas", "Gagal mengekspor kanvas", "Не удалось экспортировать холст") }
                } else {
                    val blocks = hub.parseBlocksJson(blocksRaw)
                    val found = resolveBase64LinkBlock(blocks, link)
                    if (found == null) {
                        err = i18n("来源 Base64 地块集已不存在",
                            "The source Base64 tileset no longer exists",
                            "Set ubin Base64 sumber sudah tidak ada",
                            "Исходный набор плиток Base64 больше не существует")
                        removedLink = true
                    } else {
                        val (idx, b) = found
                        val png = nativeMapFileAtlasPng(mapF.absolutePath)
                        val info = nativeMapFileTilesetInfo(mapF.absolutePath) ?: IntArray(0)
                        val atlasBmp = if (png.isNotEmpty())
                            android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size) else null
                        if (atlasBmp == null || info.size < 10) {
                            err = i18n("读取地图图集失败", "Failed to read map atlas",
                                "Gagal membaca atlas peta", "Не удалось прочитать атлас карты")
                        } else if (b.x < 0 || b.y < 0 || b.x + b.w > atlasBmp.width ||
                            b.y + b.h > atlasBmp.height) {
                            err = i18n("来源 Base64 地块集区域已变化",
                                "The source Base64 tileset area has changed",
                                "Area set ubin Base64 sumber telah berubah",
                                "Область исходного набора плиток Base64 изменилась")
                        } else if (b.x != 0) {
                            err = i18n("该 Base64 地块集位置不支持重新导入",
                                "This Base64 tileset position does not support re-import",
                                "Posisi set ubin Base64 ini tidak mendukung impor ulang",
                                "Это положение набора плиток Base64 не поддерживает повторный импорт")
                        } else {
                            val oldW = atlasBmp.width
                            val oldH = atlasBmp.height
                            val oldCols = info[2]
                            val oldRows = info[3]
                            val margin = info[4]
                            val spacing = info[5]
                            val tw = info[6]
                            val th = info[7]
                            val stepX = tw + spacing
                            val stepY = th + spacing
                            if (oldCols <= 0 || oldRows <= 0 || tw <= 0 || th <= 0 || stepX <= 0 || stepY <= 0) {
                                err = i18n("地图地块集参数无效", "Invalid map tileset parameters",
                                    "Parameter set ubin peta tidak valid", "Недопустимые параметры набора плиток карты")
                            } else if (edited.width == b.w && edited.height == b.h) {
                                // 尺寸不变: 原位替换 Base64 块像素, 所有引用该块的地块自动更新
                                val ew = edited.width
                                val eh = edited.height
                                val atlasPx = IntArray(oldW * oldH)
                                val editPx = IntArray(ew * eh)
                                atlasBmp.getPixels(atlasPx, 0, oldW, 0, 0, oldW, oldH)
                                edited.getPixels(editPx, 0, ew, 0, 0, ew, eh)
                                for (y in 0 until eh) {
                                    val dy = b.y + y
                                    if (dy < 0 || dy >= oldH) continue
                                    val src = y * ew
                                    val dst = dy * oldW + b.x
                                    val n = minOf(ew, oldW - b.x)
                                    if (n > 0) System.arraycopy(editPx, src, atlasPx, dst, n)
                                }
                                val outBmp = android.graphics.Bitmap.createBitmap(oldW, oldH,
                                    android.graphics.Bitmap.Config.ARGB_8888)
                                outBmp.setPixels(atlasPx, 0, oldW, 0, 0, oldW, oldH)
                                val bos = java.io.ByteArrayOutputStream()
                                outBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                                val outPng = bos.toByteArray()
                                outBmp.recycle()
                                val newBlocks = blocks.toMutableList()
                                val nb = blocks[idx].copy(external = true, base64 = true)
                                newBlocks[idx] = nb
                                val okNative = nativeMapFileReplaceAtlas(mapF.absolutePath,
                                    oldW, oldH, oldCols, oldRows, margin, spacing,
                                    atlasPx, outPng, IntArray(0), IntArray(0))
                                if (okNative) {
                                    ok = true
                                    newBlocksJson = hub.encodeBlocksJson(newBlocks)
                                    newLink = link.copy(blockIndex = idx)
                                } else {
                                    err = i18n("写入地图文件失败", "Failed to write map file",
                                        "Gagal menulis file peta", "Не удалось записать файл карты")
                                }
                            } else {
                                // 尺寸变化: 追加新 Base64 块区域到图集底部, 并把地图上旧块的全部地块重映射到新块
                                val ew = edited.width
                                val eh = edited.height
                                val newCols = ((ew - margin + spacing) / stepX).coerceAtLeast(1)
                                val newRows = ((eh - margin + spacing) / stepY).coerceAtLeast(1)
                                val newAtlasRow = oldRows
                                val newTotalRows = oldRows + newRows
                                val newW = maxOf(oldW, margin * 2 + oldCols * stepX - spacing)
                                val newH = maxOf(oldH, margin * 2 + newTotalRows * stepY - spacing)
                                if (newCols > oldCols) {
                                    err = i18n("画布宽度超过地图图集列数（最多 ${oldCols} 格），无法重新导入",
                                        "Canvas width exceeds map atlas columns (max ${oldCols} tiles); cannot re-import",
                                        "Lebar kanvas melebihi kolom atlas peta (maks ${oldCols} ubin); tidak dapat mengimpor ulang",
                                        "Ширина холста превышает число столбцов атласа карты (макс. ${oldCols} плиток); повторный импорт невозможен")
                                } else if (newTotalRows > 4096 || newW > 16383 || newH > 16383 ||
                                    newW.toLong() * newH > 64_000_000L) {
                                    err = i18n("重新导入后图集过大（${newW}×${newH}），已取消",
                                        "Atlas too large after re-import (${newW}×${newH}); cancelled",
                                        "Atlas terlalu besar setelah impor ulang (${newW}×${newH}); dibatalkan",
                                        "Атлас слишком велик после повторного импорта (${newW}×${newH}); отменено")
                                } else if (oldCols != b.atlasCols) {
                                    err = i18n("图集列数不一致，无法重新导入", "Atlas column mismatch; cannot re-import",
                                        "Kolom atlas tidak cocok; tidak dapat mengimpor ulang",
                                        "Несовпадение столбцов атласа; повторный импорт невозможен")
                                } else {
                                    val oldPx = IntArray(oldW * oldH)
                                    val editPx = IntArray(ew * eh)
                                    atlasBmp.getPixels(oldPx, 0, oldW, 0, 0, oldW, oldH)
                                    edited.getPixels(editPx, 0, ew, 0, 0, ew, eh)
                                    val newPx = IntArray(newW * newH)
                                    for (y in 0 until oldH) System.arraycopy(oldPx, y * oldW, newPx, y * newW, oldW)
                                    var copied = 0
                                    for (r0 in 0 until newRows) {
                                        for (c0 in 0 until newCols) {
                                            val sx = margin + c0 * stepX
                                            val sy = margin + r0 * stepY
                                            val dx = margin + c0 * stepX
                                            val dy = margin + (newAtlasRow + r0) * stepY
                                            if (sx < 0 || sy < 0 || sx + tw > ew || sy + th > eh ||
                                                dx + tw > newW || dy + th > newH) continue
                                            for (yy in 0 until th) {
                                                System.arraycopy(editPx, (sy + yy) * ew + sx,
                                                    newPx, (dy + yy) * newW + dx, tw)
                                            }
                                            copied++
                                        }
                                    }
                                    if (copied <= 0) {
                                        err = i18n("画布中没有可导入的地块", "No tiles to import from the canvas",
                                            "Tidak ada ubin untuk diimpor dari kanvas",
                                            "На холсте нет плиток для импорта")
                                    } else {
                                        val outBmp = android.graphics.Bitmap.createBitmap(newW, newH,
                                            android.graphics.Bitmap.Config.ARGB_8888)
                                        outBmp.setPixels(newPx, 0, newW, 0, 0, newW, newH)
                                        val bos = java.io.ByteArrayOutputStream()
                                        outBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                                        val outPng = bos.toByteArray()
                                        outBmp.recycle()
                                        val n = b.cols * b.rows
                                        val oldIds = IntArray(n)
                                        val newIds = IntArray(n)
                                        var k = 0
                                        for (r0 in 0 until b.rows) {
                                            val nr = ((r0.toLong() * newRows) / b.rows).toInt().coerceIn(0, newRows - 1)
                                            for (c0 in 0 until b.cols) {
                                                val nc = ((c0.toLong() * newCols) / b.cols).toInt().coerceIn(0, newCols - 1)
                                                oldIds[k] = (b.atlasRow + r0) * b.atlasCols + c0 + 1
                                                newIds[k] = (newAtlasRow + nr) * oldCols + nc + 1
                                                k++
                                            }
                                        }
                                        val nb = com.endpix.nativeapp.ui.MapTilesetBlock(
                                            name = b.name, x = 0, y = newAtlasRow * stepY,
                                            w = margin + newCols * stepX - spacing,
                                            h = margin + newRows * stepY - spacing,
                                            cols = newCols, rows = newRows,
                                            atlasCols = oldCols, atlasRow = newAtlasRow,
                                            external = true, base64 = true
                                        )
                                        val okNative = nativeMapFileReplaceAtlas(mapF.absolutePath,
                                            newW, newH, oldCols, newTotalRows, margin, spacing,
                                            newPx, outPng, oldIds, newIds)
                                        if (okNative) {
                                            ok = true
                                            val newBlocks = blocks.toMutableList()
                                            newBlocks[idx] = nb
                                            newBlocksJson = hub.encodeBlocksJson(newBlocks)
                                            newLink = link.copy(
                                                blockIndex = idx,
                                                bx = nb.x, by = nb.y, bw = nb.w, bh = nb.h,
                                                cols = nb.cols, rows = nb.rows
                                            )
                                            val mp = HashMap<Int, Int>(n)
                                            for (i in 0 until n) mp[oldIds[i]] = newIds[i]
                                            fun remapProps(raw: String): String {
                                                if (raw.isBlank()) return raw
                                                val oldMap = com.endpix.nativeapp.ui.TileTsProps.fromJson(raw)
                                                if (oldMap.isEmpty()) return raw
                                                val outMap = LinkedHashMap<Int, List<com.endpix.nativeapp.ui.TsTileProp>>()
                                                for ((id, props) in oldMap) outMap[mp[id] ?: id] = props
                                                return com.endpix.nativeapp.ui.TileTsProps.toJson(outMap)
                                            }
                                            newPropsJson = remapProps(mapTab.tilePropsJson)
                                            newCustomJson = remapProps(mapTab.customTilePropsJson)
                                        } else {
                                            err = i18n("写入地图文件失败", "Failed to write map file",
                                                "Gagal menulis file peta", "Не удалось записать файл карты")
                                        }
                                    }
                                }
                            }
                        }
                        if (atlasBmp != null) try { atlasBmp.recycle() } catch (_: Throwable) { }
                    }
                    edited.recycle()
                }
            } catch (e: Throwable) {
                err = e.message ?: i18n("重新导入失败", "Re-import failed", "Impor ulang gagal", "Повторный импорт не выполнен")
            }
            try { if (tmp.exists()) tmp.delete() } catch (_: Throwable) { }
            val resOk = ok
            val resErr = err
            val resBlocks = newBlocksJson
            val resProps = newPropsJson
            val resCustom = newCustomJson
            val resLink = newLink
            val resRemoved = removedLink
            runOnUiThread {
                if (resRemoved) com.endpix.nativeapp.ui.Base64EditHub.removeCanvas(link.canvasTabId)
                if (!resOk) {
                    android.widget.Toast.makeText(this,
                        i18n("重新导入失败：$resErr", "Re-import failed: $resErr",
                            "Impor ulang gagal: $resErr", "Повторный импорт не выполнен: $resErr"),
                        android.widget.Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val tabNow = hub.tab(link.mapTabId)
                if (tabNow != null) {
                    if (resBlocks != null) tabNow.blocksJson = resBlocks
                    if (resProps != null) tabNow.tilePropsJson = resProps
                    if (resCustom != null) tabNow.customTilePropsJson = resCustom
                }
                saveMapPrefs()
                mapEngineId = -1   // 从已更新的 .emap 重新加载(新 Base64 图像/编码与重映射后的地块)
                if (resLink != null) com.endpix.nativeapp.ui.Base64EditHub.addOrUpdate(resLink)
                // 完成回到地图: 切回来源地图标签并刷新图集/地块显示
                try { mapEnter(link.mapTabId) } catch (_: Throwable) { }
                android.widget.Toast.makeText(this,
                    i18n("已完成并回到地图：已更新 Base64 地块集图像/编码及地图全部地块",
                        "Finished and returned to map: Base64 tileset image/code and all map tiles updated",
                        "Selesai dan kembali ke peta: gambar/kode set ubin Base64 dan semua ubin peta diperbarui",
                        "Готово, возвращено на карту: изображение/код набора Base64 и все плитки карты обновлены"),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** 选择单位到地图: 找/分配 Base64 空图像单位地块(TSX unit/team 属性), 切到 Units 层并选中该地块. */
    private fun handleRwModPick(uri: android.net.Uri) {
        val hub = com.endpix.nativeapp.ui.RwUnitHub
        hub.modBusy = true
        hub.modMessage = ""
        var displayName = "mod.rwmod"
        try {
            contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                }
            }
        } catch (_: Throwable) { }
        if (displayName == "mod.rwmod") {
            uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let { displayName = it }
        }
        Thread {
            val res = try {
                contentResolver.openInputStream(uri)?.use { ins ->
                    com.endpix.nativeapp.ui.RwUnitCatalog.installMod(this, ins, displayName)
                } ?: com.endpix.nativeapp.ui.RwModInstallResult(false, error = "cannot open file")
            } catch (e: Throwable) {
                com.endpix.nativeapp.ui.RwModInstallResult(false, error = e.message ?: e.javaClass.simpleName)
            }
            if (res.ok) {
                try { com.endpix.nativeapp.ui.RwUnitCatalog.ensureLoaded(this) } catch (_: Throwable) { }
            }
            runOnUiThread {
                hub.modBusy = false
                if (res.ok) {
                    hub.modMessage = i18n(
                        "已加载模组：${res.title}（${res.unitCount} 个单位）",
                        "Mod loaded: ${res.title} (${res.unitCount} units)",
                        "Mod dimuat: ${res.title} (${res.unitCount} unit)",
                        "Мод загружен: ${res.title} (${res.unitCount} юнитов)"
                    )
                } else {
                    hub.modMessage = i18n(
                        "加载模组失败：${res.error}",
                        "Failed to load mod: ${res.error}",
                        "Gagal memuat mod: ${res.error}",
                        "Не удалось загрузить мод: ${res.error}"
                    )
                }
                toastMsg(hub.modMessage)
                hub.rev++
            }
        }.start()
    }

    private fun pickUnitToMap(unitName: String, teamId: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val name = unitName.trim()
        if (name.isEmpty()) return
        val unitsIdx = hub.unitsLayerIndex()
        if (unitsIdx < 0) {
            toastMsg(i18n("当前地图没有 Units 单位层，无法放置单位",
                "This map has no Units layer; cannot place units",
                "Peta ini tidak memiliki lapisan Units; tidak dapat menempatkan unit",
                "На этой карте нет слоя Units; невозможно разместить юнитов"))
            return
        }
        // 已有同 unit+team 的池地块: 直接复用
        val poolIds = hub.unitPoolIds()
        for (id in poolIds) {
            val ent = hub.unitTileEntity(id) ?: continue
            if (ent.first.equals(name, true) && ent.second == teamId) {
                finishUnitPick(id, unitsIdx, name, teamId)
                return
            }
        }
        // 找空闲池地块(没有 TSX/自定义属性)
        var freeId = 0
        for (id in poolIds) {
            if (hub.tsTileProps[id].isNullOrEmpty() && hub.tsCustomTileProps[id].isNullOrEmpty()) {
                freeId = id
                break
            }
        }
        if (freeId <= 0) {
            if (com.endpix.nativeapp.ui.RwUnitHub.busy) return
            appendUnitPoolAsync { pickUnitToMap(name, teamId) }
            return
        }
        hub.assignUnitTileProps(freeId, name, teamId)
        finishUnitPick(freeId, unitsIdx, name, teamId)
    }

    private fun finishUnitPick(tileId: Int, layerIdx: Int, unitName: String, teamId: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        hub.chooseLayer(layerIdx)
        hub.chooseTool(0)
        hub.chooseTile(tileId)
        hub.showTilesetOverview = false
        hub.showBase64 = false
        hub.showToolSub = false
        hub.saveNow()
        try { mapSaveActive() } catch (_: Throwable) { }
        com.endpix.nativeapp.ui.RwUnitHub.busy = false
        val disp = com.endpix.nativeapp.ui.RwUnitCatalog.find(this, unitName)?.displayName ?: unitName
        toastMsg(i18n("已选择单位：$disp（队伍 $teamId）· 在 Units 层点击地图放置",
            "Unit selected: $disp (team $teamId) · tap map on Units layer to place",
            "Unit dipilih: $disp (tim $teamId) · ketuk peta pada lapisan Units untuk menempatkan",
            "Выбран юнит: $disp (команда $teamId) · нажмите на карту в слое Units для размещения"))
    }

    /** 在 Units 层追加一段全透明 Base64 单位地块池(9 列×N 行, 不进入地块集块列表). */
    private fun appendUnitPoolAsync(onDone: () -> Unit) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val oldBmp = hub.tileset
        val oldCols = hub.tsCols
        val oldRows = hub.tsRows
        val margin = hub.tsMargin
        val spacing = hub.tsSpacing
        val tw = hub.tsTileW
        val th = hub.tsTileH
        if (oldBmp == null || oldCols <= 0 || oldRows <= 0 || tw <= 0 || th <= 0) {
            toastMsg(i18n("当前地图没有可用图集", "No usable atlas in this map",
                "Tidak ada atlas yang dapat digunakan", "Нет доступного атласа"))
            return
        }
        val cols = minOf(9, oldCols).coerceAtLeast(1)
        val rows = (360 + cols - 1) / cols
        val stepX = tw + spacing
        val stepY = th + spacing
        val newRows = oldRows + rows
        val newW = oldBmp.width
        val newH = maxOf(oldBmp.height, margin * 2 + newRows * stepY - spacing)
        if (newRows > 4096 || newW > 16383 || newH > 16383 ||
            newW.toLong() * newH > 64_000_000L) {
            toastMsg(i18n("单位地块池过大（${newW}×${newH}），已取消",
                "Unit tile pool too large (${newW}×${newH}); cancelled",
                "Kolam ubin unit terlalu besar (${newW}×${newH}); dibatalkan",
                "Пул плиток юнитов слишком велик (${newW}×${newH}); отменено"))
            return
        }
        com.endpix.nativeapp.ui.RwUnitHub.busy = true
        Thread {
            try {
                val out = android.graphics.Bitmap.createBitmap(
                    newW, newH, android.graphics.Bitmap.Config.ARGB_8888)
                val cvs = android.graphics.Canvas(out)
                cvs.drawBitmap(oldBmp, 0f, 0f, null)
                val argb = IntArray(newW * newH)
                out.getPixels(argb, 0, newW, 0, 0, newW, newH)
                val bos = java.io.ByteArrayOutputStream()
                out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                val png = bos.toByteArray()
                runOnUiThread {
                    try {
                        nativeMapSetTileset(newW, newH, oldCols, newRows, margin, spacing, argb, png, true)
                        hub.tileset = out
                        hub.tsRows = newRows
                        hub.addUnitPool(com.endpix.nativeapp.ui.UnitPool(oldRows, cols, rows))
                        saveMapPrefs()
                        mapSaveActive()
                        com.endpix.nativeapp.ui.RwUnitHub.busy = false
                        onDone()
                    } catch (e: Throwable) {
                        com.endpix.nativeapp.ui.RwUnitHub.busy = false
                        toastMsg(i18n("分配单位地块失败: ${e.message}",
                            "Failed to allocate unit tile: ${e.message}",
                            "Gagal mengalokasikan ubin unit: ${e.message}",
                            "Не удалось выделить плитку юнита: ${e.message}"))
                    }
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    com.endpix.nativeapp.ui.RwUnitHub.busy = false
                    toastMsg(i18n("分配单位地块失败: ${e.message}",
                        "Failed to allocate unit tile: ${e.message}",
                        "Gagal mengalokasikan ubin unit: ${e.message}",
                        "Не удалось выделить плитку юнита: ${e.message}"))
                }
            }
        }.start()
    }

    private fun toastMsg(msg: String) {
        runOnUiThread {
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun appendImportedBlocksAsync(payloads: List<ImportSourceBlock>, sourceLabel: String) {
        if (payloads.isEmpty()) return
        Thread {
            try { appendImportedBlocksSync(payloads, sourceLabel) } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("导入地块失败: ${e.message}", "Failed to import tiles: ${e.message}",
                            "Gagal mengimpor ubin: ${e.message}", "Не удалось импортировать плитки: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** 图集列数扩大后: 把当前地图的平铺化/组装块草稿 .eps 文件里的旧 tile id 重映射到新列宽(删除旧 .hist). */
    private fun remapMapDraftEpsFiles(mapId: Int, oldCols: Int, oldRows: Int, newCols: Int) {
        if (mapId <= 0 || oldCols <= 0 || oldRows <= 0 || newCols <= oldCols) return
        val dir = mapDir()
        val files = dir.listFiles() ?: return
        for (f in files) {
            val n = f.name
            if (!f.isFile || !n.endsWith(".eps")) continue
            val match = n == "scratch_$mapId.eps" || n == "assemble_$mapId.eps" ||
                (n.startsWith("assemble_${mapId}_") && n.endsWith(".eps"))
            if (!match) continue
            try { remapEpsGridFile(f, oldCols, oldRows, newCols) } catch (_: Throwable) { }
            try { java.io.File(f.absolutePath + ".hist").delete() } catch (_: Throwable) { }
        }
    }

    private fun remapEpsGridFile(file: java.io.File, oldCols: Int, oldRows: Int, newCols: Int) {
        val bytes = file.readBytes()
        if (bytes.size < 12) return
        val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val magic = bb.int
        val w = bb.int
        val h = bb.int
        if (w <= 0 || h <= 0 || w > 2048 || h > 2048) return
        val n = w * h
        val raw: ByteArray = when (magic) {
            0x32535045 -> {   // EPS2: zlib
                val ins = java.util.zip.InflaterInputStream(java.io.ByteArrayInputStream(bytes, 12, bytes.size - 12))
                ins.use { it.readBytes() }
            }
            0x31535045 -> {   // EPS1: 未压缩
                if (bytes.size < 12 + n * 4) return
                bytes.copyOfRange(12, 12 + n * 4)
            }
            else -> return
        }
        if (raw.size != n * 4) return
        val grid = IntArray(n)
        java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(grid)
        var changed = false
        for (i in grid.indices) {
            val id = grid[i]
            val hi = id and 0xE0000000.toInt()      // 翻转位保留
            val base = id and 0x1FFFFFFF
            if (base <= 0) continue
            val z = base - 1
            val r = z / oldCols
            val c = z % oldCols
            if (r < oldRows) {
                val nid = hi or (r * newCols + c + 1)
                if (nid != id) { grid[i] = nid; changed = true }
            }
        }
        if (!changed) return
        val outRaw = ByteArray(n * 4)
        java.nio.ByteBuffer.wrap(outRaw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(grid)
        val compBos = java.io.ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(compBos, java.util.zip.Deflater(1)).use { it.write(outRaw) }
        val comp = compBos.toByteArray()
        val out = ByteArray(12 + comp.size)
        val ob = java.nio.ByteBuffer.wrap(out).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        ob.putInt(0x32535045); ob.putInt(w); ob.putInt(h)
        System.arraycopy(comp, 0, out, 12, comp.size)
        val tmp = java.io.File(file.absolutePath + ".tmp")
        tmp.writeBytes(out)
        if (!tmp.renameTo(file)) {
            try { file.delete() } catch (_: Throwable) { }
            if (!tmp.renameTo(file)) try { tmp.delete() } catch (_: Throwable) { }
        }
    }

    private fun appendImportedBlocksSync(payloads: List<ImportSourceBlock>, sourceLabel: String) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val oldBmp = hub.tileset
        val oldBlocks = hub.tilesetBlocks.toList()
        val oldCols = hub.tsCols; val oldRows = hub.tsRows
        val oldMargin = hub.tsMargin; val oldSpacing = hub.tsSpacing
        val tw = hub.tsTileW; val th = hub.tsTileH
        if (oldBmp == null || oldCols <= 0 || oldRows <= 0 || tw <= 0 || th <= 0) {
            runOnUiThread {
                android.widget.Toast.makeText(this, i18n("当前地图没有可用图集"),
                    android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        val existing = currentAtlasSignatures(oldBmp, oldBlocks, tw, th, oldMargin, oldSpacing)
        val accepted = ArrayList<ImportSourceBlock>()
        var ignored = 0
        for (p in payloads) {
            if (p.bmp.width <= 0 || p.bmp.height <= 0 || p.cols <= 0 || p.rows <= 0) continue
            var allDup = true
            var checked = 0
            for (r in 0 until p.rows) {
                for (c in 0 until p.cols) {
                    val sx = p.srcOffsetX + c * (tw + p.srcSpacing)
                    val sy = p.srcOffsetY + r * (th + p.srcSpacing)
                    val sig = tilePixelsSignature(p.bmp, sx, sy, tw, th)
                    if (sig !in existing) { allDup = false; break }
                    checked++
                }
                if (!allDup) break
            }
            if (allDup && checked > 0) ignored++ else accepted.add(p)
        }
        if (accepted.isEmpty()) {
            runOnUiThread {
                android.widget.Toast.makeText(this,
                    i18n("所选地块都已存在于当前地图，已忽略",
                        "All selected tiles already exist in this map; ignored",
                        "Semua ubin yang dipilih sudah ada di peta ini; diabaikan",
                        "Все выбранные плитки уже существуют на этой карте; пропущено"),
                    android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        val stepX = tw + oldSpacing
        val stepY = th + oldSpacing
        // 宽于当前图集列数的块(如 23 列 Base64): 扩大图集列数并按原布局放置, 不再换行切成窄条
        val maxSrcCols = accepted.maxOfOrNull { it.cols.coerceAtLeast(1) } ?: oldCols
        val newCols = maxOf(oldCols, maxSrcCols)
        val widen = newCols > oldCols
        var curRows = oldRows
        class Layout(val p: ImportSourceBlock, val blockCols: Int, val blockRows: Int, val atlasRow: Int)
        val layouts = ArrayList<Layout>()
        for (p in accepted) {
            val srcCols = p.cols.coerceAtLeast(1)
            val srcRows = p.rows.coerceAtLeast(1)
            layouts.add(Layout(p, srcCols, srcRows, curRows))
            curRows += srcRows
        }
        val newRowsTotal = curRows
        val newW = maxOf(oldBmp.width, oldMargin * 2 + newCols * stepX - oldSpacing)
        val newH = maxOf(oldBmp.height, oldMargin * 2 + newRowsTotal * stepY - oldSpacing)
        if (newCols > 4096 || newRowsTotal > 4096 || newW > 16383 || newH > 16383 ||
            newW.toLong() * newH > 64_000_000L) {
            runOnUiThread {
                android.widget.Toast.makeText(this,
                    i18n("导入后图集过大（${newW}×${newH}），已取消",
                        "Atlas too large after import (${newW}×${newH}); cancelled",
                        "Atlas terlalu besar setelah impor (${newW}×${newH}); dibatalkan",
                        "Атлас слишком велик после импорта (${newW}×${newH}); отменено"),
                    android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        val out = android.graphics.Bitmap.createBitmap(newW, newH, android.graphics.Bitmap.Config.ARGB_8888)
        val cvs = android.graphics.Canvas(out)
        cvs.drawBitmap(oldBmp, 0f, 0f, null)
        val paint = android.graphics.Paint().apply { isFilterBitmap = false }
        val srcR = android.graphics.Rect()
        val dstR = android.graphics.Rect()
        val newBlocks = ArrayList<com.endpix.nativeapp.ui.MapTilesetBlock>()
        val impOrig = HashMap<Int, List<com.endpix.nativeapp.ui.TsTileProp>>()
        val impCustom = HashMap<Int, List<com.endpix.nativeapp.ui.TsTileProp>>()
        for (lay in layouts) {
            val p = lay.p
            val srcCols = p.cols.coerceAtLeast(1)
            val srcRows = p.rows.coerceAtLeast(1)
            val blockCols = lay.blockCols
            val blockRows = lay.blockRows
            val atlasRow = lay.atlasRow
            newBlocks.add(com.endpix.nativeapp.ui.MapTilesetBlock(
                name = p.name,
                x = 0, y = atlasRow * stepY,
                w = (oldMargin + blockCols * stepX - oldSpacing).coerceAtLeast(1),
                h = (oldMargin + blockRows * stepY - oldSpacing).coerceAtLeast(1),
                cols = blockCols, rows = blockRows,
                atlasCols = newCols, atlasRow = atlasRow, external = true,
                base64 = p.base64,
            ))
            for (r in 0 until srcRows) {
                for (c in 0 until srcCols) {
                    val sx = p.srcOffsetX + c * (tw + p.srcSpacing)
                    val sy = p.srcOffsetY + r * (th + p.srcSpacing)
                    if (sx < 0 || sy < 0 || sx + tw > p.bmp.width || sy + th > p.bmp.height) continue
                    val k = r * srcCols + c
                    val dr = r
                    val dc = c
                    if (dr >= blockRows || dc >= blockCols) continue
                    val dx = oldMargin + dc * stepX
                    val dy = oldMargin + (atlasRow + dr) * stepY
                    srcR.set(sx, sy, sx + tw, sy + th)
                    dstR.set(dx, dy, dx + tw, dy + th)
                    cvs.drawBitmap(p.bmp, srcR, dstR, paint)
                    val localKey = k + 1
                    val destId = (atlasRow + dr) * newCols + dc + 1
                    p.propsByLocal[localKey]?.let { impOrig[destId] = it }
                    p.customByLocal[localKey]?.let { impCustom[destId] = it }
                }
            }
        }
        val outW = out.width
        val outH = out.height
        val argb = IntArray(outW * outH)
        out.getPixels(argb, 0, outW, 0, 0, outW, outH)
        val bos = java.io.ByteArrayOutputStream()
        out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
        val png = bos.toByteArray()
        if (widen) {
            try { remapMapDraftEpsFiles(hub.activeId, oldCols, oldRows, newCols) } catch (_: Throwable) { }
        }
        runOnUiThread {
            try {
                if (widen) {
                    nativeMapRemapColumns(oldCols, oldRows, newCols)
                    hub.remapAtlasColumns(oldCols, oldRows, newCols)
                }
                nativeMapSetTileset(outW, outH, newCols, newRowsTotal, oldMargin, oldSpacing, argb, png, true)
                hub.tileset = out
                hub.tsTileW = tw; hub.tsTileH = th
                hub.tsCols = newCols; hub.tsRows = newRowsTotal
                hub.tsMargin = oldMargin; hub.tsSpacing = oldSpacing
                val kept = if (widen) oldBlocks.map { it.copy(atlasCols = newCols) } else oldBlocks
                hub.updateTilesetBlocks(kept + newBlocks)
                if (impOrig.isNotEmpty()) {
                    val m = LinkedHashMap(hub.tsTileProps)
                    m.putAll(impOrig)
                    hub.setTilePropsJson(com.endpix.nativeapp.ui.TileTsProps.toJson(m))
                }
                if (impCustom.isNotEmpty()) {
                    val m = LinkedHashMap(hub.tsCustomTileProps)
                    m.putAll(impCustom)
                    hub.setCustomTilePropsJson(com.endpix.nativeapp.ui.TileTsProps.toJson(m))
                }
                hub.chooseTile(oldRows * newCols + 1)
                saveMapPrefs()
                mapSaveActive()
                val msg = if (ignored > 0)
                    i18n("已导入 ${accepted.size} 个地块集，忽略 $ignored 个已存在的地块集",
                        "Imported ${accepted.size} tilesets; ignored $ignored existing ones",
                        "Mengimpor ${accepted.size} set ubin; $ignored yang sudah ada diabaikan",
                        "Импортировано наборов плиток: ${accepted.size}; пропущено уже существующих: $ignored")
                else i18n("已导入 ${accepted.size} 个地块集",
                    "Imported ${accepted.size} tilesets", "Mengimpor ${accepted.size} set ubin",
                    "Импортировано наборов плиток: ${accepted.size}")
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
            } catch (e: Throwable) {
                android.widget.Toast.makeText(this,
                    i18n("导入地块失败: ${e.message}", "Failed to import tiles: ${e.message}",
                        "Gagal mengimpor ubin: ${e.message}", "Не удалось импортировать плитки: ${e.message}"),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun loadMapTilesetSources(): List<com.endpix.nativeapp.ui.MapTilesetSource> {
        val hub = com.endpix.nativeapp.ui.MapHub
        val tabs = hub.tabs.toList()
        val active = hub.activeId
        val out = ArrayList<com.endpix.nativeapp.ui.MapTilesetSource>()
        val curBmp = hub.tileset
        val curBlocks = hub.tilesetBlocks.toList()
        val curTw = hub.tsTileW; val curTh = hub.tsTileH
        val curSigs = if (curBmp != null && curTw > 0 && curTh > 0)
            currentAtlasSignatures(curBmp, curBlocks, curTw, curTh, hub.tsMargin, hub.tsSpacing)
        else HashSet<Long>()
        for (t in tabs) {
            if (t.id == active) continue
            val f = mapFile(t.id)
            if (!f.exists()) continue
            val png = try { nativeMapFileAtlasPng(f.absolutePath) } catch (_: Throwable) { ByteArray(0) }
            if (png.isEmpty()) continue
            val info = try { nativeMapFileTilesetInfo(f.absolutePath) } catch (_: Throwable) { null } ?: continue
            if (info.size < 10 || info[0] <= 0 || info[1] <= 0) continue
            val atlas = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size) ?: continue
            val srcTw = info[6]; val srcTh = info[7]; val margin = info[4]; val spacing = info[5]
            val tsCols = info[2]; val tsRows = info[3]
            val blocks = hub.parseBlocksJson(t.blocksJson).ifEmpty {
                listOf(hub.defaultTilesetBlock(info[0], info[1],
                    if (tsCols > 0) tsCols else 1, if (tsRows > 0) tsRows else 1))
            }
            val list = ArrayList<com.endpix.nativeapp.ui.MapTilesetSourceBlock>()
            for ((i, b) in blocks.withIndex()) {
                if (b.w <= 0 || b.h <= 0 || b.cols <= 0 || b.rows <= 0) continue
                val x = b.x.coerceIn(0, maxOf(0, atlas.width - 1))
                val y = b.y.coerceIn(0, maxOf(0, atlas.height - 1))
                val w = b.w.coerceAtMost(atlas.width - x)
                val h = b.h.coerceAtMost(atlas.height - y)
                var prev: android.graphics.Bitmap? = null
                if (w > 0 && h > 0) {
                    try {
                        val crop = android.graphics.Bitmap.createBitmap(atlas, x, y, w, h)
                        prev = scaleBitmapMax(crop, 200)
                        if (prev !== crop) crop.recycle()
                    } catch (_: Throwable) { }
                }
                // 与当前地图图集逐瓦片比对: 全部已存在则标记 duplicate
                var dup = false
                if (srcTw == curTw && srcTh == curTh && curSigs.isNotEmpty() && w > 0 && h > 0) {
                    var all = true
                    var n = 0
                    for (r in 0 until b.rows) {
                        for (c in 0 until b.cols) {
                            val sx = b.x + margin + c * (srcTw + spacing)
                            val sy = b.y + margin + r * (srcTh + spacing)
                            val sig = tilePixelsSignature(atlas, sx, sy, srcTw, srcTh)
                            if (sig !in curSigs) { all = false; break }
                            n++
                        }
                        if (!all) break
                    }
                    dup = all && n > 0
                }
                list.add(com.endpix.nativeapp.ui.MapTilesetSourceBlock(
                    index = i,
                    name = b.name.ifBlank { i18n("地块集 ${i + 1}", "Tileset ${i + 1}", "Set ubin ${i + 1}", "Набор плиток ${i + 1}") },
                    cols = b.cols, rows = b.rows, preview = prev, duplicate = dup,
                    base64 = b.isBase64Block,
                    margin = margin, spacing = spacing
                ))
            }
            out.add(com.endpix.nativeapp.ui.MapTilesetSource(t.id, t.name, srcTw, srcTh, list))
        }
        return out
    }

    private fun importMapTilesetBlocks(tabId: Int, indices: List<Int>) {
        if (indices.isEmpty()) return
        val hub = com.endpix.nativeapp.ui.MapHub
        val tab = hub.tab(tabId) ?: return
        val f = mapFile(tabId)
        if (!f.exists()) return
        Thread {
            try {
                val png = nativeMapFileAtlasPng(f.absolutePath)
                val info = nativeMapFileTilesetInfo(f.absolutePath) ?: IntArray(0)
                val atlas = if (png.isNotEmpty()) android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size) else null
                if (atlas == null || info.size < 10) {
                    runOnUiThread { android.widget.Toast.makeText(this, i18n("读取地图地块集失败"),
                        android.widget.Toast.LENGTH_SHORT).show() }
                    return@Thread
                }
                val dstTw = hub.activeTab()?.tileW ?: hub.tsTileW
                val dstTh = hub.activeTab()?.tileH ?: hub.tsTileH
                val srcTw = info[6]; val srcTh = info[7]
                if (srcTw != dstTw || srcTh != dstTh) {
                    runOnUiThread { android.widget.Toast.makeText(this,
                        i18n("地块尺寸不一致，无法导入", "Tile size mismatch; cannot import",
                            "Ukuran ubin tidak cocok; tidak dapat mengimpor", "Размер плитки не совпадает; невозможно импортировать"),
                        android.widget.Toast.LENGTH_LONG).show() }
                    return@Thread
                }
                val margin = info[4]; val spacing = info[5]
                val blocks = hub.parseBlocksJson(tab.blocksJson).ifEmpty {
                    listOf(hub.defaultTilesetBlock(info[0], info[1],
                        if (info[2] > 0) info[2] else 1, if (info[3] > 0) info[3] else 1))
                }
                val srcProps = com.endpix.nativeapp.ui.TileTsProps.fromJson(tab.tilePropsJson)
                val srcCustom = com.endpix.nativeapp.ui.TileTsProps.fromJson(tab.customTilePropsJson)
                val payloads = ArrayList<ImportSourceBlock>()
                for (idx in indices.distinct()) {
                    val b = blocks.getOrNull(idx) ?: continue
                    if (b.w <= 0 || b.h <= 0 || b.cols <= 0 || b.rows <= 0 ||
                        b.x < 0 || b.y < 0 || b.x + b.w > atlas.width || b.y + b.h > atlas.height) continue
                    val crop = try { android.graphics.Bitmap.createBitmap(atlas, b.x, b.y, b.w, b.h) } catch (_: Throwable) { continue }
                    val pMap = HashMap<Int, List<com.endpix.nativeapp.ui.TsTileProp>>()
                    val cMap = HashMap<Int, List<com.endpix.nativeapp.ui.TsTileProp>>()
                    val colOff = b.x / maxOf(1, srcTw)
                    for (r in 0 until b.rows) {
                        for (c in 0 until b.cols) {
                            val gid = (b.atlasRow + r) * b.atlasCols + (colOff + c) + 1
                            val local = r * b.cols + c + 1
                            srcProps[gid]?.let { pMap[local] = it }
                            srcCustom[gid]?.let { cMap[local] = it }
                        }
                    }
                    payloads.add(ImportSourceBlock(b.name, crop, margin, margin, spacing, b.cols, b.rows, pMap, cMap,
                        base64 = b.isBase64Block))
                }
                if (payloads.isEmpty()) {
                    runOnUiThread { android.widget.Toast.makeText(this, i18n("所选地图没有可导入的地块集"),
                        android.widget.Toast.LENGTH_SHORT).show() }
                    return@Thread
                }
                appendImportedBlocksSync(payloads, tab.name)
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("读取地图地块集失败: ${e.message}", "Failed to read map tilesets: ${e.message}",
                            "Gagal membaca set ubin peta: ${e.message}", "Не удалось прочитать наборы плиток карты: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** 从选择的 TMX 地图文件读取 Base64 地块集(只支持 Base64 地块; 不再读取已打开的地图标签). */
    private fun loadMapFileTilesetSource(uri: android.net.Uri) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val nm = displayName(uri).ifBlank { "map.tmx" }
        hub.mapFileSourceName = nm
        hub.mapFileSource = null
        hub.mapFileSourceError = ""
        hub.mapFileSourceLoading = true
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException(i18n("无法读取地图文件", "Cannot read map file", "Tidak dapat membaca file peta", "Не удалось прочитать файл карты"))
                val head = try { String(bytes, 0, minOf(bytes.size, 1024), Charsets.UTF_8).trimStart() } catch (_: Throwable) { "" }
                val isTmx = nm.lowercase().endsWith(".tmx") || head.contains("<map")
                if (!isTmx) throw IllegalStateException(
                    i18n("仅支持含 Base64 地块的 TMX 地图文件", "Only TMX map files with Base64 tilesets are supported",
                        "Hanya file peta TMX dengan tileset Base64 yang didukung", "Поддерживаются только файлы карт TMX с наборами плиток Base64"))
                val zip = java.io.File(cacheDir, "map_source_file.zip")
                java.util.zip.ZipOutputStream(zip.outputStream()).use { zos ->
                    zos.putNextEntry(java.util.zip.ZipEntry("map.tmx"))
                    zos.write(bytes)
                    zos.closeEntry()
                }
                val lv = try {
                    com.endpix.nativeapp.ui.RwImport.loadLevel(
                        zip, com.endpix.nativeapp.ui.RwMapEntry("map.tmx", nm, "", 0, 0, 20))
                } finally {
                    try { zip.delete() } catch (_: Throwable) { }
                }
                val b64Blocks = lv.blocks.filter { it.base64 }
                if (b64Blocks.isEmpty()) {
                    lv.atlas.recycle()
                    runOnUiThread {
                        hub.mapFileSource = null
                        hub.mapFileSourceLoading = false
                        hub.mapFileSourceError = i18n("该地图文件中没有 Base64 地块",
                            "No Base64 tilesets in this map file", "Tidak ada tileset Base64 di file peta ini",
                            "В этом файле карты нет наборов плиток Base64")
                    }
                    return@Thread
                }
                val curBmp = hub.tileset
                val curTw = hub.tsTileW; val curTh = hub.tsTileH
                val curSigs = if (curBmp != null && curTw > 0 && curTh > 0 &&
                    curTw == lv.tileW && curTh == lv.tileH)
                    currentAtlasSignatures(curBmp, hub.tilesetBlocks.toList(), curTw, curTh,
                        hub.tsMargin, hub.tsSpacing)
                else HashSet()
                val outBlocks = ArrayList<com.endpix.nativeapp.ui.MapTilesetSourceBlock>()
                val stored = ArrayList<com.endpix.nativeapp.ui.MapTilesetBlock>()
                for (b in b64Blocks) {
                    if (b.w <= 0 || b.h <= 0 || b.cols <= 0 || b.rows <= 0 ||
                        b.x < 0 || b.y < 0 ||
                        b.x + b.w > lv.atlas.width || b.y + b.h > lv.atlas.height) continue
                    var prev: android.graphics.Bitmap? = null
                    try {
                        val crop = android.graphics.Bitmap.createBitmap(lv.atlas, b.x, b.y, b.w, b.h)
                        prev = scaleBitmapMax(crop, 200)
                        if (prev !== crop) crop.recycle()
                    } catch (_: Throwable) { }
                    var dup = false
                    if (curSigs.isNotEmpty()) {
                        var all = true
                        var n = 0
                        for (r in 0 until b.rows) {
                            for (c in 0 until b.cols) {
                                val sx = b.x + c * lv.tileW
                                val sy = b.y + r * lv.tileH
                                if (tilePixelsSignature(lv.atlas, sx, sy, lv.tileW, lv.tileH) !in curSigs) {
                                    all = false; break
                                }
                                n++
                            }
                            if (!all) break
                        }
                        dup = all && n > 0
                    }
                    val idx = outBlocks.size
                    outBlocks.add(com.endpix.nativeapp.ui.MapTilesetSourceBlock(
                        index = idx,
                        name = b.name.ifBlank { i18n("Base64 地块 ${idx + 1}", "Base64 tileset ${idx + 1}",
                            "Tileset Base64 ${idx + 1}", "Набор Base64 ${idx + 1}") },
                        cols = b.cols, rows = b.rows, preview = prev, duplicate = dup,
                        base64 = true, margin = 0, spacing = 0))
                    stored.add(com.endpix.nativeapp.ui.MapTilesetBlock(
                        name = b.name.ifBlank { "Base64" },
                        x = b.x, y = b.y, w = b.w, h = b.h,
                        cols = b.cols, rows = b.rows,
                        atlasCols = b.atlasCols, atlasRow = b.atlasRow,
                        external = true, base64 = true))
                }
                if (outBlocks.isEmpty()) {
                    lv.atlas.recycle()
                    runOnUiThread {
                        hub.mapFileSource = null
                        hub.mapFileSourceLoading = false
                        hub.mapFileSourceError = i18n("地图文件中的 Base64 地块无效",
                            "Base64 tilesets in this map file are invalid",
                            "Tileset Base64 di file peta ini tidak valid",
                            "Наборы плиток Base64 в этом файле карты некорректны")
                    }
                    return@Thread
                }
                val oldAtlas = selectedMapSourceAtlas
                selectedMapSourceAtlas = lv.atlas
                selectedMapSourceBlocks = stored
                selectedMapSourceTileW = lv.tileW
                selectedMapSourceTileH = lv.tileH
                selectedMapSourceTileProps = com.endpix.nativeapp.ui.TileTsProps.fromJson(lv.tilePropsJson)
                selectedMapSourceCustomProps = com.endpix.nativeapp.ui.TileTsProps.fromJson(lv.customTilePropsJson)
                if (oldAtlas != null && oldAtlas !== lv.atlas) try { oldAtlas.recycle() } catch (_: Throwable) { }
                val src = com.endpix.nativeapp.ui.MapTilesetSource(-1, nm, lv.tileW, lv.tileH, outBlocks)
                runOnUiThread {
                    hub.mapFileSource = src
                    hub.mapFileSourceLoading = false
                }
            } catch (e: Throwable) {
                val msg = e.message?.ifBlank { null } ?: i18n("读取地图文件失败", "Failed to read map file",
                    "Gagal membaca file peta", "Не удалось прочитать файл карты")
                runOnUiThread {
                    hub.mapFileSource = null
                    hub.mapFileSourceLoading = false
                    hub.mapFileSourceError = msg
                }
            }
        }.start()
    }

    /** 导入所选地图文件中的 Base64 地块集块到当前地图图集. */
    private fun importMapFileSourceBlocks(indices: List<Int>) {
        if (indices.isEmpty()) return
        val atlas = selectedMapSourceAtlas ?: return
        val blocks = selectedMapSourceBlocks.toList()
        val srcProps = selectedMapSourceTileProps
        val srcCustom = selectedMapSourceCustomProps
        val srcTw = selectedMapSourceTileW.coerceAtLeast(1)
        Thread {
            try {
                val payloads = ArrayList<ImportSourceBlock>()
                for (idx in indices.distinct()) {
                    val b = blocks.getOrNull(idx) ?: continue
                    if (b.w <= 0 || b.h <= 0 || b.cols <= 0 || b.rows <= 0 ||
                        b.x < 0 || b.y < 0 || b.x + b.w > atlas.width || b.y + b.h > atlas.height) continue
                    val crop = try { android.graphics.Bitmap.createBitmap(atlas, b.x, b.y, b.w, b.h) } catch (_: Throwable) { continue }
                    // 源地图的地块属性(按源图集 tileId 存储)映射到该块局部序号(1-based)
                    val pMap = HashMap<Int, List<com.endpix.nativeapp.ui.TsTileProp>>()
                    val cMap = HashMap<Int, List<com.endpix.nativeapp.ui.TsTileProp>>()
                    val colOff = b.x / srcTw
                    for (r in 0 until b.rows) {
                        for (c in 0 until b.cols) {
                            val srcId = (b.atlasRow + r) * b.atlasCols + (colOff + c) + 1
                            val local = r * b.cols + c + 1
                            srcProps[srcId]?.let { pMap[local] = it }
                            srcCustom[srcId]?.let { cMap[local] = it }
                        }
                    }
                    payloads.add(ImportSourceBlock(
                        name = b.name, bmp = crop,
                        srcOffsetX = 0, srcOffsetY = 0, srcSpacing = 0,
                        cols = b.cols, rows = b.rows,
                        propsByLocal = pMap, customByLocal = cMap,
                        base64 = true))
                }
                if (payloads.isEmpty()) {
                    runOnUiThread { android.widget.Toast.makeText(this, i18n("所选地图没有可导入的 Base64 地块"),
                        android.widget.Toast.LENGTH_SHORT).show() }
                    return@Thread
                }
                appendImportedBlocksSync(payloads, "地图文件")
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("读取地图地块集失败: ${e.message}", "Failed to read map tilesets: ${e.message}",
                            "Gagal membaca set ubin peta: ${e.message}", "Не удалось прочитать наборы плиток карты: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun importLibraryTilesets(entries: List<com.endpix.nativeapp.ui.LibraryTileset>) {
        if (entries.isEmpty()) return
        val hub = com.endpix.nativeapp.ui.MapHub
        val dstTw = hub.activeTab()?.tileW ?: hub.tsTileW
        val dstTh = hub.activeTab()?.tileH ?: hub.tsTileH
        Thread {
            try {
                val payloads = ArrayList<ImportSourceBlock>()
                var sizeSkip = 0
                for (e in entries) {
                    if (e.tileW != dstTw || e.tileH != dstTh) { sizeSkip++; continue }
                    val bmp = com.endpix.nativeapp.ui.TilesetLibrary.decode(this, e) ?: continue
                    val pMap = com.endpix.nativeapp.ui.TileTsProps.fromJson(e.tilePropsJson)
                    val cMap = com.endpix.nativeapp.ui.TileTsProps.fromJson(e.customTilePropsJson)
                    payloads.add(ImportSourceBlock(
                        name = e.name.ifBlank { i18n("地块库地块", "Library tiles", "Ubin pustaka", "Плитки библиотеки") },
                        bmp = bmp, srcOffsetX = e.margin, srcOffsetY = e.margin, srcSpacing = e.spacing,
                        cols = e.cols, rows = e.rows, propsByLocal = pMap, customByLocal = cMap,
                        base64 = e.base64
                    ))
                }
                if (payloads.isEmpty()) {
                    runOnUiThread {
                        val msg = if (sizeSkip > 0) i18n("地块尺寸不一致，无法导入", "Tile size mismatch; cannot import",
                            "Ukuran ubin tidak cocok; tidak dapat mengimpor", "Размер плитки не совпадает; невозможно импортировать")
                        else i18n("地块库文件读取失败")
                        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                    return@Thread
                }
                appendImportedBlocksSync(payloads, "地块库")
                if (sizeSkip > 0) runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("已跳过 $sizeSkip 个尺寸不一致的地块库地块", "Skipped $sizeSkip library tilesets with mismatched tile size",
                            "Melewati $sizeSkip set ubin pustaka dengan ukuran ubin tidak cocok", "Пропущено наборов плиток библиотеки из-за несовпадения размера: $sizeSkip"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("导入地块库失败: ${e.message}", "Failed to import from library: ${e.message}",
                            "Gagal mengimpor dari pustaka: ${e.message}", "Не удалось импортировать из библиотеки: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun confirmLdtkImport(bmp: android.graphics.Bitmap) {
        val lv = com.endpix.nativeapp.ui.LdtkImport.selected ?: return
        val hub = com.endpix.nativeapp.ui.MapHub
        hub.importInfo = com.endpix.nativeapp.ui.MapImportInfo(
            lv.identifier, lv.wTiles, lv.hTiles, lv.tileW, lv.tileH,
            lv.layers.size, bmp.width, bmp.height, i18n("LDtk 项目"),
            lv.tileset?.imageName ?: ""
        )
        hub.onConfirmImport = { importLdtkLevel(bmp) }
        hub.showImportInfo = true
    }

    private fun loadFolderAuto(uri: android.net.Uri) {
        noteRecent(uri, true)
        val folderName = folderDisplayName(uri)
        val loadId = com.endpix.nativeapp.ui.ZipImportHub.beginLoading(
            uri.toString(), folderName,
            i18n("正在读取文件夹…", "Reading folder...", "Membaca folder...", "Чтение папки...")
        )
        Thread {
            try {
                val rootId = android.provider.DocumentsContract.getTreeDocumentId(uri)
                val all = folderScanFiles(uri, rootId)
                val maps = ArrayList<com.endpix.nativeapp.ui.ZipMapItem>()
                val images = ArrayList<com.endpix.nativeapp.ui.ZipImageItem>()
                val folderResolver by lazy { folderTmxPreviewResolver(uri, all) }
                val resolverLock = Any()
                fun resolveTmx(base: String, rel: String) =
                    synchronized(resolverLock) { folderResolver(base, rel) }
                val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
                val tasks = ArrayList<java.util.concurrent.Future<Any?>>()
                var imgScheduled = 0
                for (f in all) {
                    val low = f.rel.lowercase(java.util.Locale.ROOT)
                    if (low.endsWith(".tmx")) {
                        tasks.add(pool.submit(java.util.concurrent.Callable<Any?> {
                            val headBytes = folderReadPrefix(uri, f.docId, 8192)
                            if (headBytes == null) null else {
                                val head = String(headBytes, Charsets.UTF_8)
                                val w = tmxAttr(head, "width")?.toIntOrNull() ?: 0
                                val h = tmxAttr(head, "height")?.toIntOrNull() ?: 0
                                val tw = tmxAttr(head, "tilewidth")?.toIntOrNull() ?: 20
                                val th = tmxAttr(head, "tileheight")?.toIntOrNull() ?: tw
                                if (w <= 0 || h <= 0) null else {
                                    val noExt = f.rel.substringBeforeLast('.')
                                    val category = noExt.substringBeforeLast('/', "")
                                    val base = noExt.substringAfterLast('/')
                                    val previewFile = all.firstOrNull {
                                        it.rel.equals(noExt + "_map.png", true)
                                    }
                                    val preview = previewFile?.let { folderDecodeThumb(uri, it.docId, 112) }
                                        ?: folderReadBytes(uri, f.docId, 40 * 1024 * 1024)?.let { mb ->
                                            com.endpix.nativeapp.ui.TmxPreview.render(
                                                f.rel, mb, { r, s -> resolveTmx(r, s) }, 112
                                            )
                                        }
                                    com.endpix.nativeapp.ui.ZipMapItem(
                                        base, category, f.rel, w, h, tw, th, preview
                                    )
                                }
                            }
                        }))
                    } else if (isFolderImage(low) && imgScheduled < 512) {
                        imgScheduled++
                        tasks.add(pool.submit(java.util.concurrent.Callable<Any?> {
                            val bounds = folderDecodeBounds(uri, f.docId)
                            if (bounds == null || bounds.first > 16834 || bounds.second > 16834) null else {
                                val thumb = folderDecodeThumb(uri, f.docId, 96)
                                com.endpix.nativeapp.ui.ZipImageItem(
                                    f.rel.substringAfterLast('/'), f.rel,
                                    bounds.first, bounds.second, thumb
                                )
                            }
                        }))
                    }
                }
                try {
                    for (fu in tasks) {
                        val r = try {
                            fu.get()
                        } catch (e: java.util.concurrent.ExecutionException) {
                            throw (e.cause ?: e)
                        }
                        when (r) {
                            is com.endpix.nativeapp.ui.ZipMapItem -> maps.add(r)
                            is com.endpix.nativeapp.ui.ZipImageItem -> images.add(r)
                        }
                    }
                } finally {
                    pool.shutdownNow()
                }
                maps.sortWith(compareBy({ it.category }, { it.name }))
                images.sortWith(compareBy({ it.name }, { it.path }))
                val hasLdtk = all.any { it.rel.endsWith(".ldtk", true) }
                runOnUiThread {
                    if (!com.endpix.nativeapp.ui.ZipImportHub.isCurrentLoading(loadId)) return@runOnUiThread
                    if (maps.isNotEmpty() || images.isNotEmpty()) {
                        folderCacheUri = uri.toString()
                        folderCache = all
                        com.endpix.nativeapp.ui.ZipImportHub.show(
                            uri.toString(), folderName, maps, images,
                            onMap = { item -> importFolderMap(uri, item) },
                            onImage = { item -> importFolderImage(uri, item) },
                            onLayers = { list -> importFolderLayers(uri, list) },
                            onAdd = { zipLayerAddLauncher?.launch(arrayOf("image/*")) },
                            onPreview = { path ->
                                try {
                                    if (path.startsWith("ext:")) {
                                        zipExtLayers[path]?.let { u ->
                                            contentResolver.openInputStream(u)?.use { ins ->
                                                decodePreviewBytes(ins.readBytes(), 1024)
                                            }
                                        }
                                    } else {
                                        folderFind(uri, path)?.let { ff ->
                                            folderDecodeThumb(uri, ff.docId, 1024)
                                        }
                                    }
                                } catch (_: Throwable) { null }
                            }
                        )
                    } else if (hasLdtk) {
                        com.endpix.nativeapp.ui.ZipImportHub.finishLoading(loadId)
                        loadLdtkFolder(uri)
                    } else {
                        com.endpix.nativeapp.ui.ZipImportHub.finishLoading(loadId)
                        android.widget.Toast.makeText(this,
                            i18n("文件夹里没有可识别的地图或图像（TMX/TSX/PNG/JPG/WEBP/BMP）",
                                "No recognizable maps or images in the folder (TMX/TSX/PNG/JPG/WEBP/BMP)",
                                "Tidak ada peta atau gambar yang dikenali di folder (TMX/TSX/PNG/JPG/WEBP/BMP)", "В папке нет узнаваемых карт или изображений (TMX/TSX/PNG/JPG/WEBP/BMP)."),
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    if (com.endpix.nativeapp.ui.ZipImportHub.isCurrentLoading(loadId)) {
                        com.endpix.nativeapp.ui.ZipImportHub.finishLoading(loadId)
                        android.widget.Toast.makeText(this,
                            i18n("读取文件夹失败: ${e.message}", "Failed to read folder: ${e.message}",
                                "Gagal membaca folder: ${e.message}", "Не удалось прочитать папку: ${e.message}"),
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.start()
    }

    // ---- Rusted Warfare 地图导入(读用户提供的游戏 APK, 不内置素材) ----
    private fun loadRwFolder(uri: android.net.Uri) {
        noteRecent(uri, true)
        Thread {
            try {
                val rootId = android.provider.DocumentsContract.getTreeDocumentId(uri)
                val apks = ldtkChildDocs(uri, rootId).filter {
                    !it.isDir && it.name.endsWith(".apk", true)
                }
                if (apks.isEmpty()) throw IllegalStateException(i18n("所选文件夹里没有 .apk"))
                val choices = apks.map {
                    com.endpix.nativeapp.ui.RwApkChoice(it.name, it.size, ldtkDocUri(uri, it.docId))
                }
                runOnUiThread {
                    if (choices.size == 1) copyAndListRwApk(choices[0].uri)
                    else {
                        com.endpix.nativeapp.ui.RwImport.apkChoices = choices
                        com.endpix.nativeapp.ui.MapHub.showRwApks = true
                    }
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("读取文件夹失败: ${e.message}", "Failed to read folder: ${e.message}", "Gagal membaca folder: ${e.message}", "Не удалось прочитать папку: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun copyAndListRwApk(uri: android.net.Uri) {
        noteRecent(uri, false)
        android.widget.Toast.makeText(this, i18n("正在读取游戏 APK…"), android.widget.Toast.LENGTH_SHORT).show()
        val name = displayName(uri)
        Thread {
            try {
                val f = com.endpix.nativeapp.ui.RwImport.copyApk(this, uri, name)
                com.endpix.nativeapp.ui.RwImport.apk = f
                val list = com.endpix.nativeapp.ui.RwImport.listMaps(f)
                Thread { cacheArchiveAssets(f, name) }.start()
                runOnUiThread {
                    com.endpix.nativeapp.ui.RwImport.choices = list
                    com.endpix.nativeapp.ui.MapHub.showRwMaps = true
                    android.widget.Toast.makeText(this, i18n("找到 ${list.size} 张地图 · 已拷贝游戏包副本",
                            "Found ${list.size} maps · package copy saved",
                            "Ditemukan ${list.size} peta · salinan paket disimpan", "Найдено ${list.size} карт · копия пакета сохранена"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("读取 APK 失败: ${e.message}", "Failed to read APK: ${e.message}", "Gagal membaca APK: ${e.message}", "Не удалось прочитать APK: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun loadRwApk(uri: android.net.Uri) {
        val name = displayName(uri)
        Thread {
            try {
                val f = com.endpix.nativeapp.ui.RwImport.copyApk(this, uri, name)
                com.endpix.nativeapp.ui.RwImport.apk = f
                val list = com.endpix.nativeapp.ui.RwImport.listMaps(f)
                Thread { cacheArchiveAssets(f, name) }.start()
                runOnUiThread {
                    com.endpix.nativeapp.ui.RwImport.choices = list
                    com.endpix.nativeapp.ui.MapHub.showRwMaps = true
                    android.widget.Toast.makeText(this, i18n("找到 ${list.size} 张地图 · 已拷贝游戏包副本",
                            "Found ${list.size} maps · package copy saved",
                            "Ditemukan ${list.size} peta · salinan paket disimpan", "Найдено ${list.size} карт · копия пакета сохранена"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("读取 APK 失败: ${e.message}", "Failed to read APK: ${e.message}", "Gagal membaca APK: ${e.message}", "Не удалось прочитать APK: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun loadRwMap(entry: com.endpix.nativeapp.ui.RwMapEntry) {
        val apk = com.endpix.nativeapp.ui.RwImport.apk ?: return
        android.widget.Toast.makeText(this, i18n("正在解析 ${entry.name}…", "Parsing ${entry.name}…", "Mengurai ${entry.name}…", "Разбор ${entry.name}…"),
            android.widget.Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val lv = com.endpix.nativeapp.ui.RwImport.loadLevel(apk, entry) {
                    com.endpix.nativeapp.ui.GameApkCache.resolveForMap(this@MainActivity)
                }
                runOnUiThread {
                    if (lv.warnings.isNotEmpty()) {
                        android.widget.Toast.makeText(this, lv.warnings.first(),
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                    val hub = com.endpix.nativeapp.ui.MapHub
                    hub.importInfo = com.endpix.nativeapp.ui.MapImportInfo(
                        lv.name, lv.wTiles, lv.hTiles, lv.tileW, lv.tileH,
                        lv.layers.size, lv.atlas.width, lv.atlas.height,
                        "Rusted Warfare APK", entry.category
                    )
                    hub.onConfirmImport = { importRwLevel(lv) }
                    hub.showImportInfo = true
                }
            } catch (g: com.endpix.nativeapp.ui.GameApkRequiredException) {
                runOnUiThread { toastMissingGameApk() }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("地图解析失败: ${e.message}", "Failed to parse map: ${e.message}", "Gagal mengurai peta: ${e.message}", "Не удалось проанализировать карту: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun importRwLevel(lv: com.endpix.nativeapp.ui.RwLevelData, templateName: String? = null) {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (!started) return
        val layersN = lv.layers.size.coerceIn(1, 8)
        val before = hub.tabs.size
        mapNewTab(lv.wTiles, lv.hTiles, lv.tileW, lv.tileH, layersN)
        if (hub.tabs.size <= before) {
            android.widget.Toast.makeText(this, i18n("地图标签已达上限或新建失败，未导入"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val id = hub.activeId
        val idx = hub.tabs.indexOfFirst { it.id == id }
        if (idx >= 0) hub.tabs[idx] = hub.tabs[idx].copy(name = lv.name.take(12))
        hub.tileset = lv.atlas
        hub.tsTileW = lv.tileW
        hub.tsTileH = lv.tileH
        hub.tsCols = lv.cols
        hub.tsRows = lv.rows
        hub.tsMargin = 0
        hub.tsSpacing = 0
        // RW 多源地块集: 每张源图保留独立块(terrain/ridges/units...)
        hub.updateTilesetBlocks(
            lv.blocks.map {
                com.endpix.nativeapp.ui.MapTilesetBlock(
                    name = it.name,
                    x = it.x, y = it.y, w = it.w, h = it.h,
                    cols = it.cols, rows = it.rows,
                    atlasCols = it.atlasCols, atlasRow = it.atlasRow,
                    external = it.external || it.base64, base64 = it.base64,
                    tsx = it.tsx, tsxCols = it.tsxCols, tsxRows = it.tsxRows,
                    image = it.image, trans = it.trans,
                    srcMargin = it.srcMargin, srcSpacing = it.srcSpacing,
                )
            }.ifEmpty {
                listOf(hub.defaultTilesetBlock(lv.atlas.width, lv.atlas.height, lv.cols, lv.rows))
            }
        )
        // 自动拼接/宏瓷砖元数据(wangsets/terraintypes, 已按 gid 重映射), 随标签持久化
        hub.activeTab()?.autoJson = lv.autoJson
        // 原版 TSX 地块属性(按图集 tileId 重映射), 随标签持久化
        hub.setTilePropsJson(lv.tilePropsJson)
        // 用户自定义地块属性(模板元数据), 随标签持久化
        hub.setCustomTilePropsJson(lv.customTilePropsJson)
        // 导出的 Units 单位地块池(模板 TMX 元数据), 恢复单位地块槽位
        hub.setUnitPoolJson(lv.unitPoolJson)
        val autoMeta = com.endpix.nativeapp.ui.TilesetAutoMeta.fromJson(lv.autoJson)
        if (!autoMeta.isEmpty) {
            android.widget.Toast.makeText(this, i18n(
                "已读取自动拼接: ${autoMeta.wangSets.size} 组 Wang / ${autoMeta.terrains.size} 个地形",
                "Auto-tile: ${autoMeta.wangSets.size} Wang sets / ${autoMeta.terrains.size} terrains",
                "Auto-tile: ${autoMeta.wangSets.size} Wang / ${autoMeta.terrains.size} terrain", "Авто-плитка: ${autoMeta.wangSets.size} наборы Ванга / ${autoMeta.terrains.size} ландшафты."),
                android.widget.Toast.LENGTH_LONG).show()
        }
        hub.chooseTile(1)
        saveMapPrefs()
        val layerData = lv.layers
        val blocksJson = hub.currentBlocksJson()
        Thread {
            try {
                val w = lv.atlas.width
                val h = lv.atlas.height
                val argb = IntArray(w * h)
                lv.atlas.getPixels(argb, 0, w, 0, 0, w, h)
                val bos = java.io.ByteArrayOutputStream()
                lv.atlas.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                nativeMapSetTileset(w, h, lv.cols, lv.rows, 0, 0, argb, bos.toByteArray(), true)
                for (i in layerData.indices) {
                    val lay = layerData[i]
                    nativeMapLayerOp(0, i, if (lay.visible) 1 else 0)
                    if (lay.name.isNotBlank()) nativeMapLayerName(i, lay.name)
                    if (lay.opacity < 0.999f) nativeMapLayerOpacity(i, lay.opacity)
                    nativeMapSetGrid(i, lay.ids)
                }
                // 地图对象层(Triggers 等): 追加为触发器层(类型 1)并导入对象/属性
                val trigLayers = lv.triggerLayers
                if (trigLayers.isNotEmpty()) {
                    nativeMapLayerOp(2, layerData.size - 1, 0)
                    var li = layerData.size
                    for (tl in trigLayers) {
                        nativeMapLayerAdd(1)
                        if (tl.name.isNotBlank()) nativeMapLayerName(li, tl.name)
                        nativeMapLayerOp(0, li, if (tl.visible) 1 else 0)
                        if (tl.opacity < 0.999f) nativeMapLayerOpacity(li, tl.opacity)
                        for (o in tl.objects) {
                            nativeMapObjectAdd(li, o.x, o.y, o.w, o.h, o.name, o.type, o.props)
                        }
                        li++
                    }
                    nativeMapLayerOp(2, 0, 0)
                    nativeMapClearHistory()
                }
                val ok = try {
                    nativeMapSave(mapFile(id).absolutePath)
                } catch (_: Throwable) { false }
                // 空地图模板: 导入完成后立即导出成自包含 TMX, 出现在模板库「我的地图模板」
                var tplOk = false
                if (ok && templateName != null) {
                    val tdir = com.endpix.nativeapp.ui.MapTemplateFiles.dir(this)
                    val tf = java.io.File(tdir,
                        "m_${System.currentTimeMillis()}_" +
                            "${com.endpix.nativeapp.ui.MapTemplateFiles.safeName(templateName)}.tmx")
                    tplOk = try { nativeMapExportTmx(tf.absolutePath) } catch (_: Throwable) { false }
                    if (tplOk) patchTmxBlocksMeta(tf, blocksJson, lv.tilePropsJson, lv.customTilePropsJson,
                        lv.unitPoolJson, 0, 0)
                    if (!tplOk) try { tf.delete() } catch (_: Throwable) { }
                }
                runOnUiThread {
                    hub.dirty = false
                    refreshMapInfo()
                    pushAutoForActiveMap()
                    saveMapPrefs()
                    if (tplOk) com.endpix.nativeapp.ui.RwImport.bump()
                    android.widget.Toast.makeText(
                        this,
                        when {
                            templateName != null && tplOk -> i18n(
                                "已生成空地图模板：${lv.wTiles}×${lv.hTiles}，${layerData.size} 层，${lv.blocks.size} 个地块集",
                                "Blank map template created: ${lv.wTiles}×${lv.hTiles}, ${layerData.size} layers, ${lv.blocks.size} tilesets",
                                "Templat peta kosong dibuat: ${lv.wTiles}×${lv.hTiles}, ${layerData.size} lapisan, ${lv.blocks.size} tileset", "Создан пустой шаблон карты: ${lv.wTiles}×${lv.hTiles}, ${layerData.size} слоев, ${lv.blocks.size} наборов плиток.")
                            templateName != null -> i18n("空地图已载入，但模板保存失败",
                                "Blank map loaded, but saving the template failed",
                                "Peta kosong dimuat, tetapi menyimpan templat gagal", "Пустая карта загружена, но сохранить шаблон не удалось.")
                            ok -> i18n("已导入 ${lv.name}（${lv.wTiles}×${lv.hTiles}，${layerData.size} 层）",
                                "Imported ${lv.name} (${lv.wTiles}×${lv.hTiles}, ${layerData.size} layers)", "Diimpor ${lv.name} (${lv.wTiles}×${lv.hTiles}, ${layerData.size} lapisan)", "Импортированы ${lv.name} (${lv.wTiles}×${lv.hTiles}, ${layerData.size} слои)")
                            else -> i18n("地图已载入，但保存失败")
                        },
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("地图导入失败: ${e.message}", "Map import failed: ${e.message}", "Impor peta gagal: ${e.message}", "Не удалось импортировать карту: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    // ---- LDtk 导入(按公开 JSON 规范自行解析) ----
    private data class LdtkDocEntry(val name: String, val docId: String, val isDir: Boolean,
                                    val size: Long = -1L)

    private fun ldtkChildDocs(tree: android.net.Uri, parentId: String): List<LdtkDocEntry> {
        val out = ArrayList<LdtkDocEntry>()
        try {
            val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            contentResolver.query(childrenUri, arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_SIZE
            ), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0) ?: continue
                    val mime = c.getString(1) ?: ""
                    val id = c.getString(2) ?: continue
                    val size = if (c.isNull(3)) -1L else c.getLong(3)
                    out.add(LdtkDocEntry(name, id,
                        mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR, size))
                }
            }
        } catch (_: Throwable) { }
        return out
    }

    private fun ldtkDocUri(tree: android.net.Uri, docId: String): android.net.Uri =
        android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, docId)

    // ---- 文件夹模式: 按 ZIP 同样的地图/图像类型扫描, 不再只找 .ldtk/.apk ----
    private data class FolderFile(val rel: String, val docId: String, val size: Long)
    private var folderCacheUri: String? = null
    private var folderCache: List<FolderFile> = emptyList()

    private fun isFolderImage(name: String): Boolean {
        val low = name.lowercase(java.util.Locale.ROOT)
        return low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") ||
               low.endsWith(".webp") || low.endsWith(".bmp")
    }

    private fun isFolderMapAsset(name: String): Boolean {
        val low = name.lowercase(java.util.Locale.ROOT)
        return low.endsWith(".tmx") || low.endsWith(".tsx") || isFolderImage(low)
    }

    private fun folderDisplayName(uri: android.net.Uri): String {
        val id = try {
            android.provider.DocumentsContract.getTreeDocumentId(uri)
        } catch (_: Throwable) { "" }
        return id.substringAfterLast(':').substringAfterLast('/')
            .ifBlank { i18n("文件夹", "Folder", "Folder", "Папка") }
    }

    private fun folderScanFiles(tree: android.net.Uri, rootId: String): List<FolderFile> {
        val out = ArrayList<FolderFile>()
        val max = 4000
        fun walk(id: String, prefix: String, depth: Int) {
            if (depth > 12 || out.size >= max) return
            for (e in ldtkChildDocs(tree, id)) {
                if (out.size >= max) return
                val rel = if (prefix.isEmpty()) e.name else "$prefix/${e.name}"
                if (e.isDir) walk(e.docId, rel, depth + 1)
                else if (isFolderMapAsset(rel) || rel.endsWith(".ldtk", true))
                    out.add(FolderFile(rel, e.docId, e.size))
            }
        }
        walk(rootId, "", 0)
        return out
    }

    /** 只读文件开头最多 maxBytes 字节(用于 TMX 头部解析; 文件超过上限也返回前缀, 不返回 null). */
    private fun folderReadPrefix(tree: android.net.Uri, docId: String,
                                 maxBytes: Int = 8192): ByteArray? {
        return try {
            contentResolver.openInputStream(ldtkDocUri(tree, docId))?.use { ins ->
                val buf = ByteArray(maxBytes)
                var off = 0
                while (off < maxBytes) {
                    val n = ins.read(buf, off, maxBytes - off)
                    if (n <= 0) break
                    off += n
                }
                buf.copyOf(off)
            }
        } catch (_: Throwable) { null }
    }

    private fun folderReadBytes(tree: android.net.Uri, docId: String,
                                maxBytes: Int = 64 * 1024 * 1024): ByteArray? {
        return try {
            contentResolver.openInputStream(ldtkDocUri(tree, docId))?.use { ins ->
                val bos = java.io.ByteArrayOutputStream()
                val buf = ByteArray(1 shl 16)
                var total = 0
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) return null
                    bos.write(buf, 0, n)
                }
                bos.toByteArray()
            }
        } catch (_: Throwable) { null }
    }

    private fun folderDecodeBounds(tree: android.net.Uri, docId: String): Pair<Int, Int>? {
        return try {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(ldtkDocUri(tree, docId))?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, o)
            }
            if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
        } catch (_: Throwable) { null }
    }

    private fun folderDecodeThumb(tree: android.net.Uri, docId: String, maxSide: Int): android.graphics.Bitmap? {
        return try {
            val bytes = folderReadBytes(tree, docId, 32 * 1024 * 1024) ?: return null
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            var sample = 1
            while (o.outWidth / sample > maxSide || o.outHeight / sample > maxSide) sample *= 2
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Throwable) { null }
    }

    private fun folderDecodeFull(tree: android.net.Uri, docId: String): android.graphics.Bitmap? {
        return try {
            val bytes = folderReadBytes(tree, docId, 128 * 1024 * 1024) ?: return null
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) { null }
    }

    /** 叠层预览图: 按 2 的幂降采样到 maxSide 内(不放大), 比列表 96px 缩略图清晰. */
    private fun decodePreviewBytes(bytes: ByteArray, maxSide: Int): android.graphics.Bitmap? {
        return try {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            var sample = 1
            while (o.outWidth / sample > maxSide || o.outHeight / sample > maxSide) sample *= 2
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Throwable) { null }
    }

    private fun folderCachedFiles(tree: android.net.Uri): List<FolderFile> {
        val key = tree.toString()
        if (folderCacheUri == key) return folderCache
        val rootId = android.provider.DocumentsContract.getTreeDocumentId(tree)
        val list = folderScanFiles(tree, rootId)
        folderCacheUri = key
        folderCache = list
        return list
    }

    private fun folderFind(tree: android.net.Uri, rel: String): FolderFile? =
        folderCachedFiles(tree).firstOrNull { it.rel.equals(rel, true) }

    /** 把文件夹里 ZIP 模式认可的 tmx/tsx/图片 打成临时 zip, 复用 RwImport 的 TMX 解析. */
    private fun folderBuildZip(tree: android.net.Uri, files: List<FolderFile>): java.io.File? {
        val out = java.io.File(cacheDir, "folder_import.zip")
        val tmp = java.io.File(cacheDir, "folder_import.zip.tmp")
        var total = 0L
        try {
            java.util.zip.ZipOutputStream(
                java.io.BufferedOutputStream(java.io.FileOutputStream(tmp))
            ).use { zos ->
                for (f in files) {
                    if (!isFolderMapAsset(f.rel)) continue
                    if (f.size > 64L * 1024 * 1024) continue
                    val bytes = folderReadBytes(tree, f.docId, 64 * 1024 * 1024) ?: continue
                    if (total + bytes.size > 256L * 1024 * 1024) break
                    zos.putNextEntry(java.util.zip.ZipEntry(f.rel))
                    zos.write(bytes)
                    zos.closeEntry()
                    total += bytes.size
                }
            }
        } catch (_: Throwable) {
            tmp.delete()
            return null
        }
        if (!tmp.exists() || tmp.length() <= 0L) { tmp.delete(); return null }
        if (out.exists()) out.delete()
        return if (tmp.renameTo(out)) out else {
            tmp.copyTo(out, true)
            tmp.delete()
            out
        }
    }

    private fun importFolderMap(tree: android.net.Uri, item: com.endpix.nativeapp.ui.ZipMapItem) {
        android.widget.Toast.makeText(this,
            i18n("正在解析 ${item.name}…", "Parsing ${item.name}…", "Mengurai ${item.name}…", "Разбор ${item.name}…"),
            android.widget.Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val zip = folderBuildZip(tree, folderCachedFiles(tree))
                    ?: throw IllegalStateException(i18n("文件夹里没有可导入的地图素材"))
                val e = com.endpix.nativeapp.ui.RwMapEntry(
                    item.path, item.name, item.category, item.wTiles, item.hTiles, item.tileW,
                    item.preview
                )
                val lv = com.endpix.nativeapp.ui.RwImport.loadLevel(zip, e) {
                    com.endpix.nativeapp.ui.GameApkCache.resolveForMap(this@MainActivity)
                }
                runOnUiThread {
                    if (lv.warnings.isNotEmpty()) {
                        android.widget.Toast.makeText(this, lv.warnings.first(),
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                    val hub = com.endpix.nativeapp.ui.MapHub
                    hub.importInfo = com.endpix.nativeapp.ui.MapImportInfo(
                        lv.name, lv.wTiles, lv.hTiles, lv.tileW, lv.tileH,
                        lv.layers.size, lv.atlas.width, lv.atlas.height,
                        i18n("文件夹地图", "Folder map", "Peta folder", "Карта папок"), item.category
                    )
                    hub.onConfirmImport = { importRwLevel(lv) }
                    hub.showImportInfo = true
                }
            } catch (g: com.endpix.nativeapp.ui.GameApkRequiredException) {
                runOnUiThread { toastMissingGameApk() }
            } catch (t: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("地图解析失败: ${t.message}", "Failed to parse map: ${t.message}",
                            "Gagal mengurai peta: ${t.message}", "Не удалось проанализировать карту: ${t.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun importFolderImage(tree: android.net.Uri, item: com.endpix.nativeapp.ui.ZipImageItem) {
        Thread {
            val f = folderFind(tree, item.path)
            val bmp = f?.let { folderDecodeFull(tree, it.docId) }
            runOnUiThread {
                if (bmp == null) {
                    android.widget.Toast.makeText(this, i18n("图像读取失败"),
                        android.widget.Toast.LENGTH_LONG).show()
                } else {
                    com.endpix.nativeapp.ui.ZipImportHub.close()
                    showImageImport(bmp, item.name)
                }
            }
        }.start()
    }

    private fun importFolderLayers(tree: android.net.Uri,
                                  items: List<com.endpix.nativeapp.ui.ZipImageItem>) {
        Thread {
            val zip = folderBuildZip(tree, folderCachedFiles(tree))
            runOnUiThread {
                if (zip == null) {
                    android.widget.Toast.makeText(this, i18n("叠层图像读取失败"),
                        android.widget.Toast.LENGTH_LONG).show()
                } else {
                    prepareZipLayers(zip, items)
                }
            }
        }.start()
    }

    private fun ldtkFindPath(tree: android.net.Uri, rootId: String, rel: String): String? {
        val parts = rel.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." }
        if (parts.isEmpty()) return null
        var cur = rootId
        for ((i, p) in parts.withIndex()) {
            val child = ldtkChildDocs(tree, cur).firstOrNull { it.name.equals(p, true) } ?: return null
            if (i == parts.size - 1) return if (child.isDir) null else child.docId
            if (!child.isDir) return null
            cur = child.docId
        }
        return null
    }

    private fun ldtkFindByName(tree: android.net.Uri, parentId: String, name: String, depth: Int): String? {
        for (e in ldtkChildDocs(tree, parentId)) {
            if (!e.isDir && e.name.equals(name, true)) return e.docId
            if (e.isDir && depth > 0) {
                val r = ldtkFindByName(tree, e.docId, name, depth - 1)
                if (r != null) return r
            }
        }
        return null
    }

    private fun loadLdtkFolder(uri: android.net.Uri) {
        noteRecent(uri, true)
        Thread {
            try {
                val rootId = android.provider.DocumentsContract.getTreeDocumentId(uri)
                val ldtks = ldtkChildDocs(uri, rootId).filter {
                    !it.isDir && it.name.endsWith(".ldtk", true)
                }
                if (ldtks.isEmpty()) throw IllegalStateException(i18n("所选文件夹里没有 .ldtk"))
                val projects = ArrayList<com.endpix.nativeapp.ui.LdtkProjectData>()
                for (f in ldtks) {
                    val text = contentResolver.openInputStream(ldtkDocUri(uri, f.docId))
                        ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: continue
                    if (text.length > 64 * 1024 * 1024) throw IllegalStateException(i18n("ldtk 文件过大"))
                    var p = com.endpix.nativeapp.ui.LdtkImport.parseText(text, f.name)
                    val levels = p.levels.map { lv ->
                        val ts = lv.tileset
                        if (lv.unsupported != null || ts == null) lv
                        else {
                            val docId = ldtkFindPath(uri, rootId, ts.relPath)
                                ?: ldtkFindByName(uri, rootId, ts.imageName, 2)
                            val bmp = try {
                                if (docId == null) null
                                else contentResolver.openInputStream(ldtkDocUri(uri, docId))?.use {
                                    android.graphics.BitmapFactory.decodeStream(it)
                                }
                            } catch (_: Throwable) { null }
                            if (bmp != null) lv.copy(image = bmp)
                            else lv.copy(unsupported = i18n("找不到地块集图片 ${ts.imageName}",
                                "Tileset image not found: ${ts.imageName}", "Gambar set ubin tidak ditemukan: ${ts.imageName}", "Изображение набора тайлов не найдено: ${ts.imageName}"))
                        }
                    }
                    p = p.copy(levels = levels)
                    projects.add(p)
                }
                val choices = projects.flatMap { pr ->
                    pr.levels.map { com.endpix.nativeapp.ui.LdtkChoice(pr.fileName, it) }
                }
                runOnUiThread {
                    com.endpix.nativeapp.ui.LdtkImport.choices = choices
                    val ok = choices.filter { it.level.unsupported == null && it.level.image != null }
                    if (ok.size == 1) {
                        com.endpix.nativeapp.ui.LdtkImport.selected = ok[0].level
                        com.endpix.nativeapp.ui.LdtkImport.onStartImport?.invoke()
                    } else {
                        com.endpix.nativeapp.ui.MapHub.showLdtkLevels = true
                    }
                    val warn = projects.flatMap { it.warnings }.firstOrNull()
                    if (warn != null) android.widget.Toast.makeText(this, warn,
                        android.widget.Toast.LENGTH_LONG).show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("LDtk 导入失败: ${e.message}", "LDtk import failed: ${e.message}", "Impor LDtk gagal: ${e.message}", "Не удалось импортировать LDtk: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun loadLdtkProject(uri: android.net.Uri) {
        val name = displayName(uri)
        Thread {
            try {
                val p = com.endpix.nativeapp.ui.LdtkImport.parse(this, uri, name)
                runOnUiThread {
                    val hub = com.endpix.nativeapp.ui.MapHub
                    com.endpix.nativeapp.ui.LdtkImport.pending = p
                    com.endpix.nativeapp.ui.LdtkImport.selected = null
                    val supported = p.levels.filter { it.unsupported == null }
                    if (supported.size == 1) {
                        com.endpix.nativeapp.ui.LdtkImport.selected = supported[0]
                        com.endpix.nativeapp.ui.LdtkImport.onPickTileset?.invoke()
                    } else {
                        hub.showLdtkLevels = true
                    }
                    if (p.warnings.isNotEmpty()) {
                        android.widget.Toast.makeText(this, p.warnings.first(),
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("LDtk 解析失败: ${e.message}", "LDtk parse failed: ${e.message}", "Gagal mengurai LDtk: ${e.message}", "Ошибка анализа LDtk: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun importLdtkLevel(bmp: android.graphics.Bitmap) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val lv = com.endpix.nativeapp.ui.LdtkImport.selected ?: return
        val ts = lv.tileset ?: return
        android.util.Log.i("EndpixLdtk", "enter ${lv.identifier} ${lv.wTiles}x${lv.hTiles} " +
            "layers=${lv.layers.size} tabs=${hub.tabs.size} started=$started visible=${hub.visible}")
        if (!started) return
        val layerN = lv.layers.size.coerceIn(1, 8)
        val before = hub.tabs.size
        try {
            mapNewTab(lv.wTiles, lv.hTiles, lv.tileW, lv.tileH, layerN)
        } catch (e: Throwable) {
            android.util.Log.i("EndpixLdtk", "mapNewTab err $e")
        }
        android.util.Log.i("EndpixLdtk", "after new tabs=${hub.tabs.size} active=${hub.activeId} before=$before")
        if (hub.tabs.size <= before) {
            android.widget.Toast.makeText(this, i18n("地图标签已达上限或新建失败，未导入"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val id = hub.activeId
        val idx = hub.tabs.indexOfFirst { it.id == id }
        if (idx >= 0) hub.tabs[idx] = hub.tabs[idx].copy(name = lv.identifier.take(12))
        hub.tileset = bmp
        hub.tsTileW = lv.tileW
        hub.tsTileH = lv.tileH
        hub.tsCols = ts.cols
        hub.tsRows = ts.rows
        hub.tsMargin = ts.padding
        hub.tsSpacing = ts.spacing
        // LDtk 没有多源块信息: 默认整图一块
        hub.updateTilesetBlocks(listOf(
            hub.defaultTilesetBlock(bmp.width, bmp.height, ts.cols, ts.rows)
        ))
        hub.chooseTile(1)
        saveMapPrefs()
        val layerData = lv.layers
        Thread {
            try {
                val w = bmp.width
                val h = bmp.height
                val argb = IntArray(w * h)
                bmp.getPixels(argb, 0, w, 0, 0, w, h)
                val bos = java.io.ByteArrayOutputStream()
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                nativeMapSetTileset(w, h, ts.cols, ts.rows, ts.padding, ts.spacing,
                    argb, bos.toByteArray(), true)
                for (i in layerData.indices) {
                    val lay = layerData[i]
                    nativeMapLayerOp(0, i, if (lay.visible) 1 else 0)
                    if (lay.name.isNotBlank()) nativeMapLayerName(i, lay.name)
                    nativeMapSetGrid(i, lay.ids)
                }
                val saved = try {
                    nativeMapSave(mapFile(id).absolutePath)
                } catch (_: Throwable) { false }
                runOnUiThread {
                    hub.dirty = false
                    refreshMapInfo()
                    pushAutoForActiveMap()
                    saveMapPrefs()
                    android.widget.Toast.makeText(
                        this,
                        if (saved) i18n("已导入 LDtk 关卡 ${lv.identifier}（${lv.wTiles}×${lv.hTiles}，${layerData.size} 层）",
                            "Imported LDtk level ${lv.identifier} (${lv.wTiles}×${lv.hTiles}, ${layerData.size} layers)", "Diimpor level LDtk ${lv.identifier} (${lv.wTiles}×${lv.hTiles}, ${layerData.size} lapisan)", "Импортированный уровень LDtk ${lv.identifier} (слои ${lv.wTiles}×${lv.hTiles}, ${layerData.size})")
                        else i18n("LDtk 关卡已载入，但保存失败"),
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("LDtk 导入失败: ${e.message}", "LDtk import failed: ${e.message}", "Impor LDtk gagal: ${e.message}", "Не удалось импортировать LDtk: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    // 追加地块: 把选中的 PNG 按当前地块尺寸切块, 追加到现有图集下方
    private fun appendMapTiles(uri: android.net.Uri) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val old = hub.tileset
        if (old == null || hub.tsCols <= 0) {
            android.widget.Toast.makeText(this, i18n("先导入地块集"), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val tw = hub.tsTileW
        val th = hub.tsTileH
        val cols = hub.tsCols
        val oldRows = hub.tsRows
        val margin = hub.tsMargin
        val spacing = hub.tsSpacing
        val oldBlocks = hub.tilesetBlocks.toList().ifEmpty {
            listOf(hub.defaultTilesetBlock(old.width, old.height, cols, oldRows))
        }
        Thread {
            try {
                val add = contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it)
                } ?: throw IllegalStateException(i18n("图片解码失败"))
                val addCols = (add.width / tw).coerceAtMost(cols)
                val addRows = add.height / th
                if (addCols <= 0 || addRows <= 0) throw IllegalStateException(i18n("图片小于一个地块"))
                val newCols = cols
                val newRows = oldRows + addRows
                val newW = maxOf(old.width,
                    margin * 2 + newCols * (tw + spacing) - spacing).coerceAtLeast(1)
                val newH = (margin * 2 + newRows * (th + spacing) - spacing).coerceAtLeast(1)
                val out = android.graphics.Bitmap.createBitmap(newW, newH,
                    android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(out)
                c.drawBitmap(old, 0f, 0f, null)
                val paint = android.graphics.Paint().apply { isFilterBitmap = false }
                val src = android.graphics.Rect()
                val dst = android.graphics.Rect()
                for (r in 0 until addRows) {
                    for (col in 0 until addCols) {
                        src.set(col * tw, r * th, col * tw + tw, r * th + th)
                        val dx = margin + col * (tw + spacing)
                        val dy = margin + (oldRows + r) * (th + spacing)
                        dst.set(dx, dy, dx + tw, dy + th)
                        c.drawBitmap(add, src, dst, paint)
                    }
                }
                add.recycle()
                val w = out.width; val h = out.height
                val argb = IntArray(w * h)
                out.getPixels(argb, 0, w, 0, 0, w, h)
                val bos = java.io.ByteArrayOutputStream()
                out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                val png = bos.toByteArray()
                runOnUiThread {
                    nativeMapSetTileset(w, h, cols, newRows, margin, spacing, argb, png, true)
                    hub.tileset = out
                    hub.tsRows = newRows
                    // 追加地块作为独立新块保留原有 RW 地块集分块
                    val stepX = tw + spacing
                    val stepY = th + spacing
                    val addBlock = com.endpix.nativeapp.ui.MapTilesetBlock(
                        name = i18n("追加地块", "Appended tiles", "Ubin ditambahkan", "Добавленные плитки"),
                        x = 0,
                        y = oldRows * stepY,
                        w = (margin + addCols * stepX - spacing).coerceAtLeast(1),
                        h = (margin + addRows * stepY - spacing).coerceAtLeast(1),
                        cols = addCols, rows = addRows,
                        atlasCols = cols, atlasRow = oldRows,
                    )
                    hub.updateTilesetBlocks(oldBlocks + addBlock)
                    hub.chooseTile(oldRows * cols + 1)
                    saveMapPrefs()
                    mapSaveActive()
                    android.widget.Toast.makeText(this, i18n("已追加 ${addRows} 行地块", "Appended ${addRows} tile rows", "Ditambahkan ${addRows} baris ubin", "Добавлено ${addRows} строк плитки."),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("追加地块失败: ${e.message}", "Failed to append tiles: ${e.message}", "Gagal menambahkan ubin: ${e.message}", "Не удалось добавить плитки: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun loadCanvasIntoEngine() {
        val f = tabFile(activeTabState.intValue)
        if (f.exists()) nativeLoadSnapshot(f.absolutePath) else nativeNewDocument(0, 0)
        nativeSetTabHistory(activeTabState.intValue)
        applyTabView(activeTabState.intValue)
        canvasLoadedInEngine = true
    }

    /** 自动平铺元数据扁平化: [setCount, (tileCount, (id, w0..w7)*) ...]. */
    /**
     * 给 nativeMapExportTmx 导出的 TMX 做「精简 + 注入模板元数据」:
     *  - 精简: 只保留地图各图层实际用到的地块, 把图集重新紧凑排版(去掉没有在场单位/没有用到的地块与空单位池),
     *    重新压缩 embedded_png, 同时重映射所有图层 gid / TSX 地块属性 / endpix 元数据;
     *    导出体积大幅减小(RW 与 Endpix 仍可直接加载);
     *  - endpix_blocks: 精简后的图集分块(单块覆盖精简图集);
     *  - endpix_tileprops: 原版 TSX 地块属性(tileId -> [[name,value],...], 仅保留用到的地块);
     *  - endpix_custom_tileprops: 用户自定义地块属性(仅保留用到的地块).
     */
    /** 导出前在主线程抓取地图图层类型/触发器对象快照, 供 TMX 写入 objectgroup. */
    private fun captureMapTriggerSnapshot(): String {
        val lp = try { nativeMapLayerProps() ?: "" } catch (_: Throwable) { "" }
        val objs = try { nativeMapObjects() ?: "" } catch (_: Throwable) { "" }
        return lp + "\u0000" + objs
    }

    private fun mapExportGameApk(): java.io.File? {
        val cands = ArrayList<java.io.File>()
        try { com.endpix.nativeapp.ui.GameApkCache.latest(this)?.let { cands.add(it) } } catch (_: Throwable) { }
        com.endpix.nativeapp.ui.RwImport.apk?.let { cands.add(it) }
        try { cands.add(java.io.File(cacheDir, "rw_game.apk")) } catch (_: Throwable) { }
        return cands.firstOrNull {
            it.isFile && it.length() > 0L && com.endpix.nativeapp.ui.RwImport.hasTilesets(it)
        }
    }

    /**
     * pn695 地图 TMX 导出后处理:
     *  - 原版地块集挂 <tileset source="xxx.tsx"/> / 原版内联 <image>, 不塞进 Base64;
     *  - Base64/外置地块集(含 Unit 池)单独内嵌 embedded_png;
     *  - 注入 endpix_blocks(恢复分块)/tileprops/custom_tileprops/upools 元数据, 保证导出后可重开还原.
     * 分流失败时回退旧版单图集精简逻辑.
     */
    private fun patchTmxBlocksMeta(f: java.io.File, blocksJson: String,
                                   tilePropsJson: String = "",
                                   customTilePropsJson: String = "",
                                   unitPoolJson: String = "",
                                   margin: Int = 0, spacing: Int = 0,
                                   triggerSnapshot: String = ""): Boolean {
        try {
            val blocks = com.endpix.nativeapp.ui.MapHub.parseBlocksJson(blocksJson)
            if (com.endpix.nativeapp.ui.TmxExportSplitter.rewrite(
                    f, blocks, tilePropsJson, customTilePropsJson, unitPoolJson,
                    mapExportGameApk(), margin, spacing, triggerSnapshot
                )
            ) return true
        } catch (_: Throwable) { }
        return patchTmxBlocksMetaLegacy(f, blocksJson, tilePropsJson, customTilePropsJson)
    }

    private fun patchTmxBlocksMetaLegacy(f: java.io.File, blocksJson: String,
                                         tilePropsJson: String = "",
                                         customTilePropsJson: String = ""): Boolean {
        return try {
            if (!f.isFile) return true
            var s = f.readText(Charsets.UTF_8)
            val fileBefore = s
            fun escXml(raw: String): String = raw
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            fun escAttr(raw: String): String = escXml(raw)
                .replace("\"", "&quot;").replace("\n", "&#10;").replace("\r", "")
            fun addProp(s0: String, name: String, raw: String): String {
                if (raw.isBlank() || s0.contains("name=\"$name\"")) return s0
                val idx = s0.indexOf("</properties>")
                if (idx < 0) return s0
                val prop = "<property name=\"$name\">" + escXml(raw) + "</property>"
                return s0.substring(0, idx) + prop + s0.substring(idx)
            }
            fun attrs(tag: String): Map<String, String> =
                Regex("([A-Za-z_:][-A-Za-z0-9_:.]*)=\"([^\"]*)\"").findAll(tag)
                    .associate { it.groupValues[1] to it.groupValues[2] }

            var workingBlocks = blocksJson
            var workingProps = tilePropsJson
            var workingCustom = customTilePropsJson

            // ---------- 1) 只保留用到的地块, 紧凑重排图集并重映射 gid/属性 ----------
            try {
                val mapTag = Regex("<map\\b[^>]*>").find(s)?.value
                val ma = if (mapTag != null) attrs(mapTag) else emptyMap()
                val mapTw = ma["tilewidth"]?.toIntOrNull() ?: 0
                val mapTh = ma["tileheight"]?.toIntOrNull() ?: 0
                val tsMatch = Regex("(?s)<tileset\\b([^>]*)>(.*?)</tileset>").find(s)
                val ta = if (tsMatch != null) attrs(tsMatch.groupValues[1]) else emptyMap()
                val oldCols = ta["columns"]?.toIntOrNull() ?: 0
                val oldCount = ta["tilecount"]?.toIntOrNull() ?: 0
                val tw = ta["tilewidth"]?.toIntOrNull()?.takeIf { it > 0 } ?: mapTw
                val th = ta["tileheight"]?.toIntOrNull()?.takeIf { it > 0 } ?: mapTh
                val embMatch = Regex("(?s)<property\\b[^>]*name=\"embedded_png\"[^>]*>(.*?)</property>").find(s)
                val oldB64 = embMatch?.groupValues?.get(1)?.filterNot { it.isWhitespace() }.orEmpty()
                if (tsMatch != null && embMatch != null && oldCols > 0 && oldCount > 0 &&
                    tw > 0 && th > 0 && oldB64.isNotEmpty()
                ) {
                    val oldPng = android.util.Base64.decode(oldB64, android.util.Base64.DEFAULT)
                    val opts = android.graphics.BitmapFactory.Options().apply {
                        inScaled = false
                        inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                        inDither = false
                    }
                    val oldBmp = android.graphics.BitmapFactory.decodeByteArray(oldPng, 0, oldPng.size, opts)
                    if (oldBmp != null) {
                        try {
                            val oldRows = (oldCount + oldCols - 1) / oldCols
                            val layerRe = Regex("(?s)<data\\b([^>]*)>(.*?)</data>")
                            val layerMatches = layerRe.findAll(s).toList()
                            val decLayers = ArrayList<Pair<MatchResult, IntArray>>()
                            val used = java.util.TreeSet<Int>()
                            var okLayers = layerMatches.isNotEmpty()
                            var expectedCells = -1
                            for (m in layerMatches) {
                                val da = attrs(m.groupValues[1])
                                if (da["encoding"] != "base64" || da["compression"] != "zlib") {
                                    okLayers = false; break
                                }
                                val raw = try {
                                    val b64 = m.groupValues[2].filterNot { it.isWhitespace() }
                                    java.util.zip.InflaterInputStream(
                                        java.io.ByteArrayInputStream(android.util.Base64.decode(b64, android.util.Base64.DEFAULT))
                                    ).use { it.readBytes() }
                                } catch (_: Throwable) { okLayers = false; break }
                                if (raw.isEmpty() || raw.size % 4 != 0) { okLayers = false; break }
                                val cells = raw.size / 4
                                if (expectedCells < 0) expectedCells = cells
                                else if (cells != expectedCells) { okLayers = false; break }
                                val gids = IntArray(cells)
                                java.nio.ByteBuffer.wrap(raw)
                                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(gids)
                                for (g in gids) {
                                    val base = g and 0x1FFFFFFF
                                    if (base > 0) {
                                        if (base > oldCount) { okLayers = false; break }
                                        used.add(base)
                                    }
                                }
                                if (!okLayers) break
                                decLayers.add(m to gids)
                            }
                            if (okLayers && used.isNotEmpty() && used.size < oldCount) {
                                val oldList = used.toList()
                                val n = oldList.size
                                val maxColsByTex = (16383 / tw).coerceAtLeast(1)
                                val nc = kotlin.math.ceil(kotlin.math.sqrt(n.toDouble())).toInt()
                                    .coerceIn(1, maxColsByTex)
                                val nr = (n + nc - 1) / nc
                                val newW = nc * tw
                                val newH = nr * th
                                if (newW <= 16383 && newH <= 16383) {
                                    val newBmp = android.graphics.Bitmap.createBitmap(
                                        newW, newH, android.graphics.Bitmap.Config.ARGB_8888)
                                    val cvs = android.graphics.Canvas(newBmp)
                                    val paint = android.graphics.Paint().apply {
                                        isFilterBitmap = false
                                        isAntiAlias = false
                                    }
                                    val oldToNew = HashMap<Int, Int>()
                                    for ((idx, oldBase) in oldList.withIndex()) {
                                        oldToNew[oldBase] = idx + 1
                                        val z = oldBase - 1
                                        val oc = z % oldCols
                                        val orow = z / oldCols
                                        if (orow >= oldRows) continue
                                        val sx = oc * tw
                                        val sy = orow * th
                                        if (sx + tw > oldBmp.width || sy + th > oldBmp.height) continue
                                        val dc = idx % nc
                                        val dr = idx / nc
                                        cvs.drawBitmap(
                                            oldBmp,
                                            android.graphics.Rect(sx, sy, sx + tw, sy + th),
                                            android.graphics.Rect(dc * tw, dr * th, dc * tw + tw, dr * th + th),
                                            paint
                                        )
                                    }
                                    val bos = java.io.ByteArrayOutputStream()
                                    newBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                                    newBmp.recycle()
                                    val newB64 = android.util.Base64.encodeToString(
                                        bos.toByteArray(), android.util.Base64.NO_WRAP)
                                    val repls = ArrayList<Pair<IntRange, String>>()
                                    repls.add(embMatch!!.groups[1]!!.range to newB64)
                                    for ((m, gids) in decLayers) {
                                        for (i in gids.indices) {
                                            val g = gids[i]
                                            if (g == 0) continue
                                            val hi = g and 0xE0000000.toInt()
                                            val base = g and 0x1FFFFFFF
                                            val nb = oldToNew[base] ?: base
                                            gids[i] = hi or nb
                                        }
                                        val raw = ByteArray(gids.size * 4)
                                        java.nio.ByteBuffer.wrap(raw)
                                            .order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(gids)
                                        val def = java.util.zip.Deflater(java.util.zip.Deflater.BEST_SPEED)
                                        val bo = java.io.ByteArrayOutputStream()
                                        java.util.zip.DeflaterOutputStream(bo, def).use { it.write(raw) }
                                        def.end()
                                        val nb64 = android.util.Base64.encodeToString(
                                            bo.toByteArray(), android.util.Base64.NO_WRAP)
                                        repls.add(m.groups[2]!!.range to nb64)
                                    }
                                    repls.sortByDescending { it.first.first }
                                    val sb = StringBuilder(s)
                                    for ((rng, rep) in repls) sb.replace(rng.first, rng.last + 1, rep)
                                    var ns = sb.toString()
                                    val tsTagM = Regex("<tileset\\b[^>]*>").find(ns)
                                    if (tsTagM != null) {
                                        var tsTag = tsTagM.value
                                        tsTag = tsTag.replace(Regex("\\bcolumns=\"\\d+\""), "columns=\"$nc\"")
                                        tsTag = tsTag.replace(Regex("\\btilecount=\"\\d+\""), "tilecount=\"$n\"")
                                        ns = ns.replaceRange(tsTagM.range, tsTag)
                                    }
                                    // 属性 JSON 只保留用到的 tileId, 并映射到新 gid
                                    fun remapProps(ps: Map<Int, List<com.endpix.nativeapp.ui.TsTileProp>>):
                                        Map<Int, List<com.endpix.nativeapp.ui.TsTileProp>> {
                                        val out = LinkedHashMap<Int, List<com.endpix.nativeapp.ui.TsTileProp>>()
                                        for (k in ps.keys.sorted()) {
                                            val nk = oldToNew[k] ?: continue
                                            out[nk] = ps[k] ?: continue
                                        }
                                        return out
                                    }
                                    val oldOrig = com.endpix.nativeapp.ui.TileTsProps.fromJson(tilePropsJson)
                                    val oldCustom = com.endpix.nativeapp.ui.TileTsProps.fromJson(customTilePropsJson)
                                    workingProps = com.endpix.nativeapp.ui.TileTsProps.toJson(remapProps(oldOrig))
                                    workingCustom = com.endpix.nativeapp.ui.TileTsProps.toJson(remapProps(oldCustom))
                                    // 精简后原分块几何失效: 用单块覆盖新紧凑图集
                                    // 原图集含外置/Base64 块时保留 b64 标记(重开模板后透明地块仍算已填充)
                                    val anyExternalBlock = try {
                                        com.endpix.nativeapp.ui.MapHub.parseBlocksJson(blocksJson)
                                            .any { it.external || it.isBase64Block }
                                    } catch (_: Throwable) { false }
                                    val nb = org.json.JSONObject().apply {
                                        put("name", "atlas")
                                        put("x", 0); put("y", 0)
                                        put("w", newW); put("h", newH)
                                        put("cols", nc); put("rows", nr)
                                        put("atlasCols", nc); put("atlasRow", 0)
                                        if (anyExternalBlock) put("b64", true)
                                    }
                                    workingBlocks = org.json.JSONArray().put(nb).toString()
                                    s = ns
                                }
                            }
                        } finally {
                            try { oldBmp.recycle() } catch (_: Throwable) { }
                        }
                    }
                }
            } catch (_: Throwable) {
                // 精简失败不影响原导出流程(后面仍会注入元数据)
            }

            // ---------- 2) 注入模板元数据 ----------
            s = addProp(s, "endpix_blocks", workingBlocks)
            s = addProp(s, "endpix_tileprops", workingProps)
            s = addProp(s, "endpix_custom_tileprops", workingCustom)
            // 标准 TSX <tile><properties>: 只写精简后保留/用到的地块属性, 供 RW 读取地形规则与 unit/team
            run {
                val map = LinkedHashMap<Int, List<com.endpix.nativeapp.ui.TsTileProp>>()
                map.putAll(com.endpix.nativeapp.ui.TileTsProps.fromJson(workingProps))
                val custom = com.endpix.nativeapp.ui.TileTsProps.fromJson(workingCustom)
                for ((id, list) in custom) {
                    map[id] = com.endpix.nativeapp.ui.TileTsProps.combined(map[id], list)
                }
                val sb = StringBuilder()
                for (id in map.keys.sorted()) {
                    val list = map[id] ?: continue
                    val props = list.filter { it.name.isNotBlank() }
                    if (props.isEmpty()) continue
                    sb.append("  <tile id=\"").append(id - 1).append("\"><properties>")
                    for (p in props) {
                        sb.append("<property name=\"")
                            .append(escAttr(p.name)).append("\" value=\"")
                            .append(escAttr(p.value)).append("\"/>")
                    }
                    sb.append("</properties></tile>\n")
                }
                if (sb.isNotEmpty()) {
                    val close = s.lastIndexOf("</tileset>")
                    if (close >= 0) {
                        s = s.substring(0, close) + sb.toString() + s.substring(close)
                    }
                }
            }
            if (s == fileBefore) return true
            val tmp = java.io.File(f.absolutePath + ".meta.tmp")
            tmp.writeText(s, Charsets.UTF_8)
            try { f.delete() } catch (_: Throwable) { }
            if (!tmp.renameTo(f)) { tmp.copyTo(f, true); tmp.delete() }
            true
        } catch (_: Throwable) { false }
    }

    /** 地图编辑器 ⚙→存为模板: 导出成自包含 TMX(m_<millis>_<名称>.tmx), 出现在模板库地图分类. */
    private fun saveMapAsTemplate() {
        val hub = com.endpix.nativeapp.ui.MapHub
        val name = com.endpix.nativeapp.ui.MapTemplateFiles.safeName(hub.activeTab()?.name ?: "map")
        val dir = com.endpix.nativeapp.ui.MapTemplateFiles.dir(this)
        val f = java.io.File(dir, "m_${System.currentTimeMillis()}_$name.tmx")
        val blocksJson = hub.currentBlocksJson()
        val tilePropsJson = hub.currentTilePropsJson()
        val customTilePropsJson = hub.currentCustomTilePropsJson()
        val unitPoolJson = hub.activeTab()?.unitPoolJson.orEmpty()
        val exportMargin = hub.tsMargin
        val exportSpacing = hub.tsSpacing
        val triggerSnap = captureMapTriggerSnapshot()
        Thread {
            val ok = try { nativeMapExportTmx(f.absolutePath) } catch (_: Throwable) { false }
            if (ok) patchTmxBlocksMeta(f, blocksJson, tilePropsJson, customTilePropsJson,
                unitPoolJson, exportMargin, exportSpacing, triggerSnap)
            if (!ok) try { f.delete() } catch (_: Throwable) { }
            runOnUiThread {
                if (ok) com.endpix.nativeapp.ui.RwImport.bump()
                android.widget.Toast.makeText(this,
                    if (ok) i18n("已存为地图模板：$name", "Saved as map template: $name", "Disimpan sebagai templat peta: $name", "Сохранено как шаблон карты: $name")
                    else i18n("存为模板失败", "Failed to save template", "Gagal menyimpan templat", "Не удалось сохранить шаблон."),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** 模板库「地图」→空地图模板: 读安装包全部地块集, 生成 RW 空地图并自动存为模板. */
    private fun createBlankAllTilesetsMap() {
        android.widget.Toast.makeText(this, i18n("正在读取全部地块集…", "Loading all tilesets…", "Memuat semua tileset…", "Загрузка всех наборов плиток…"),
            android.widget.Toast.LENGTH_SHORT).show()
        Thread {
            try {
                // RwImport.apk 可能被“打开模板”临时 zip 占用, 只接受含 assets/tilesets 的包
                val cached = java.io.File(cacheDir, "rw_game.apk")
                val candidates = ArrayList<java.io.File>()
                com.endpix.nativeapp.ui.RwImport.apk?.let { candidates.add(it) }
                com.endpix.nativeapp.ui.GameApkCache.latest(this)?.let { candidates.add(it) }
                candidates.add(cached)
                val apk = candidates.firstOrNull {
                    it.isFile && it.length() > 0L && com.endpix.nativeapp.ui.RwImport.hasTilesets(it)
                } ?: throw IllegalStateException(i18n("没有找到含地块集的 RW 安装包",
                    "No RW APK with tilesets found", "APK RW dengan tileset tidak ditemukan", "RW APK с наборами плиток не найден."))
                val lv = com.endpix.nativeapp.ui.RwImport.buildAllTilesetsBlankLevel(apk)
                runOnUiThread { importRwLevel(lv, templateName = "RW空地图") }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("空地图生成失败: ${e.message}", "Failed to build the blank map: ${e.message}", "Gagal membuat peta kosong: ${e.message}", "Не удалось построить пустую карту: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** 打开“我的地图模板”(.tmx): 打包成临时 zip 后走 RW 导入流程. */
    private fun openMapTmxTemplate(id: String) {
        val dir = com.endpix.nativeapp.ui.MapTemplateFiles.dir(this)
        val src = java.io.File(dir, id)
        if (!src.isFile) return
        val entries = com.endpix.nativeapp.ui.MapTemplateFiles.list(this)
        val meta = entries.firstOrNull { it.id == id }
        val zip = java.io.File(cacheDir, "map_tpl_open.zip")
        try {
            java.util.zip.ZipOutputStream(zip.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("map.tmx"))
                src.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        } catch (t: Throwable) {
            android.widget.Toast.makeText(this,
                i18n("模板读取失败: ${t.message}", "Template read failed: ${t.message}", "Gagal membaca templat: ${t.message}", "Ошибка чтения шаблона: ${t.message}"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        com.endpix.nativeapp.ui.StudioHub.mode = -1
        com.endpix.nativeapp.ui.RwImport.apk = zip
        com.endpix.nativeapp.ui.RwImport.onPickMap?.invoke(
            com.endpix.nativeapp.ui.RwMapEntry(
                "map.tmx",
                meta?.name ?: com.endpix.nativeapp.ui.MapTemplateFiles.displayName(id),
                i18n("模板"), meta?.w ?: 0, meta?.h ?: 0, meta?.tileW ?: 20
            )
        )
    }

    private fun exportTplTmxTo(uri: android.net.Uri) {
        val id = pendingTplTmxExport ?: return
        pendingTplTmxExport = null
        Thread {
            try {
                val src = java.io.File(com.endpix.nativeapp.ui.MapTemplateFiles.dir(this), id)
                contentResolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { it.copyTo(out) }
                }
                runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("地图模板已导出", "Map template exported", "Templat peta diekspor", "Шаблон карты экспортирован."),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("导出失败: ${t.message}", "Export failed: ${t.message}", "Ekspor gagal: ${t.message}", "Экспорт не удался: ${t.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** 模板库「地图」分类: 选 RW 安装包, 只列出其中的 TMX 地图。 */
    private fun loadRwApkForTemplate(uri: android.net.Uri) {
        android.widget.Toast.makeText(this, i18n("正在读取游戏 APK…"), android.widget.Toast.LENGTH_SHORT).show()
        val name = displayName(uri)
        Thread {
            try {
                val f = com.endpix.nativeapp.ui.RwImport.copyApk(this, uri, name)
                com.endpix.nativeapp.ui.RwImport.apk = f
                val list = com.endpix.nativeapp.ui.RwImport.listMaps(f)
                Thread { cacheArchiveAssets(f, name) }.start()
                runOnUiThread {
                    com.endpix.nativeapp.ui.RwImport.choices = list
                    com.endpix.nativeapp.ui.RwImport.bump()
                    android.widget.Toast.makeText(this,
                        i18n("找到 ${list.size} 张地图 · 已拷贝游戏包副本",
                            "Found ${list.size} maps · package copy saved",
                            "Ditemukan ${list.size} peta · salinan paket disimpan", "Найдено ${list.size} карт · копия пакета сохранена"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("读取 APK 失败: ${e.message}", "Failed to read APK: ${e.message}", "Gagal membaca APK: ${e.message}", "Не удалось прочитать APK: ${e.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun flattenAutoMeta(json: String): IntArray {
        val m = com.endpix.nativeapp.ui.TilesetAutoMeta.fromJson(json)
        var total = 1
        for (ws in m.wangSets) total += 1 + ws.tiles.size * 9
        val out = IntArray(total)
        var p = 0
        out[p++] = m.wangSets.size
        for (ws in m.wangSets) {
            out[p++] = ws.tiles.size
            for (t in ws.tiles) {
                out[p++] = t.tileId
                for (i in 0 until 8) out[p++] = t.wangId.getOrElse(i) { 0 }
            }
        }
        return out
    }

    /** 把当前地图标签的 Wang 元数据下发给引擎(切标签/导入后调用). */
    private fun pushAutoForActiveMap() {
        val hub = com.endpix.nativeapp.ui.MapHub
        try {
            com.endpix.nativeapp.ui.MapHub.pushAutoMeta?.invoke(hub.activeTab()?.autoJson ?: "")
        } catch (_: Throwable) { }
    }

    private fun mapLoadIntoScene(id: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val t = hub.tab(id) ?: return
        // 切地图标签时退出草稿工作区(草稿只属于当前会话/当前地图)
        if (hub.draftKind != 0) {
            hub.draftKind = 0
            nativeAssembleTsId = -2
            nativeAssembleLayerId = -1
            hub.showTilingObjects = false
            hub.showExtraTilesets = false
            if (hub.tool == 7 || hub.tool == 8 || hub.tool == 9) hub.chooseTool(0)
            if (hub.lastDrawTool == 7 || hub.lastDrawTool == 8 || hub.lastDrawTool == 9) {
                hub.lastDrawTool = 0
            }
            if (started) try { nativeMapSetScratchMode(0) } catch (_: Throwable) { }
            syncTilingMarks()
            refreshAssembleOverlays()
        }
        val f = mapFile(id)
        // 同一张地图已在引擎里: 不重载文件, 保留内存里的撤销/重做历史
        val already = mapEngineId == id &&
            ((try { nativeMapSize()?.getOrNull(0) ?: 0 } catch (_: Throwable) { 0 }) > 0)
        var ok = already
        if (!already) {
            if (f.exists()) {
                ok = try { nativeMapLoad(f.absolutePath) } catch (_: Throwable) { false }
            }
            if (!ok) {
                try { nativeMapNew(t.wTiles, t.hTiles, t.tileW, t.tileH, 2) } catch (_: Throwable) { }
            }
            mapEngineId = id
        }
        try { nativeMapSetScene(1) } catch (_: Throwable) { }
        applyMapLayerViewMode()
        restoreMapView(id)
        refreshMapInfo()
        reloadMapAtlas()
        try { nativeMapScratchLoad(mapScratchFile(id).absolutePath) } catch (_: Throwable) { }
        refreshMapInfo()
        // 冷启动/切图恢复当前标签的 TSX/自定义地块属性镜像(Units 叠层/属性面板/单位地块池依赖)
        hub.refreshTileProps()
        hub.unitPoolsRev++
        hub.chooseTool(hub.tool)
        hub.chooseTile(hub.selectedTile)
        try { nativeMapSetBrushSize(hub.brushSize); nativeMapSetEraseSize(hub.eraseSize) } catch (_: Throwable) { }
        pushAutoForActiveMap()
        try { com.endpix.nativeapp.ui.MapHub.pushTilingMeta() } catch (_: Throwable) { }
        hub.loadTilingObjects(t)
        ensureTileProps(t.id)
        if (!already && !ok) { try { nativeMapSave(f.absolutePath) } catch (_: Throwable) { } }
    }

    private fun mapEnter(id: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (hub.tab(id) == null) return
        if (hub.visible && hub.activeId == id) return
        if (!hub.visible) {
            if (started) {
                try { nativeConfirmSel() } catch (_: Throwable) { }
                try { nativeCancelShapePreview() } catch (_: Throwable) { }
                rememberActiveView()
                saveActiveTab()
            }
        } else {
            mapSaveActive()
        }
        hub.visible = true
        hub.activeId = id
        mapModeActive = true
        saveMapPrefs()
        if (!started) return
        mapLoadIntoScene(id)
    }

    private fun mapExit() {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (!hub.visible) return
        mapSaveActive()
        hub.visible = false
        mapModeActive = false
        saveMapPrefs()
        if (!started) return
        try { nativeMapSetScene(0) } catch (_: Throwable) { }
        refreshAssembleOverlays()
        if (!canvasLoadedInEngine) loadCanvasIntoEngine()
        refitTimelineViewSoon()
    }

    private fun mapSelectTab(id: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (!hub.visible) { mapEnter(id); return }
        if (hub.activeId == id) return
        mapSaveActive()
        hub.activeId = id
        saveMapPrefs()
        if (!started) return
        mapLoadIntoScene(id)
    }

    private fun mapNewTab(w0: Int, h0: Int, tw0: Int, th0: Int, layers0: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (hub.tabs.size >= 8) { toastMap(i18n("地图标签最多 8 个")); return }
        val w = w0.coerceIn(1, 8192)
        val h = h0.coerceIn(1, 8192)
        val tw = tw0.coerceIn(4, 256)
        val th = th0.coerceIn(4, 256)
        val layers = layers0.coerceIn(1, 8)
        if (hub.visible) mapSaveActive() else {
            if (started) rememberActiveView()
            saveActiveTab()
        }
        // 关掉的地图会保留 .emap 作为缓存, 新标签 id 要避开这些文件, 不能覆盖缓存
        val fileMax = mapDir().listFiles()?.mapNotNull {
            if (it.name.startsWith("map_") && it.name.endsWith(".emap"))
                it.name.removePrefix("map_").removeSuffix(".emap").toIntOrNull() else null
        }?.maxOrNull() ?: 0
        val id = maxOf(hub.tabs.maxOfOrNull { it.id } ?: 0, fileMax) + 1
        val t = com.endpix.nativeapp.ui.MapTabInfo(
            id, i18n("地图$id", "Map $id", "Peta $id", "Карта $id"), w, h, tw, th, System.currentTimeMillis()
        )
        hub.tabs.add(t)
        hub.loadTilingObjects(t)
        hub.activeId = id
        hub.visible = true
        mapModeActive = true
        hub.tileset = null
        hub.tsCols = 0; hub.tsRows = 0
        hub.tilesetBlocks = emptyList()
        hub.layerCount = layers; hub.activeLayer = 0
        hub.visMask = (1 shl layers) - 1; hub.lockMask = 0
        hub.undoCount = 0; hub.redoCount = 0; hub.dirty = false
        hub.draftKind = 0
        hub.chooseTool(0)
        hub.chooseTile(0)
        saveMapPrefs()
        if (!started) return
        try {
            nativeMapNew(w, h, tw, th, layers)
            mapEngineId = id
            nativeMapSetScene(1)
            nativeMapSetBrushSize(hub.brushSize)
            nativeMapSetEraseSize(hub.eraseSize)
            refreshMapInfo()
            try { hub.pushFillRects() } catch (_: Throwable) { }
            nativeMapSave(mapFile(id).absolutePath)
            hub.dirty = false
        } catch (_: Throwable) { }
    }

    private fun mapCloseTab(id: Int, deleteFiles: Boolean = false) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val wasActive = hub.activeId == id && hub.visible
        if (wasActive && !deleteFiles) mapSaveActive()
        if (mapEngineId == id) mapEngineId = -1
        com.endpix.nativeapp.ui.Base64EditHub.removeMap(id)
        val idx = hub.tabs.indexOfFirst { it.id == id }.coerceAtLeast(0)
        hub.tabs.removeAll { it.id == id }
        if (hub.tabs.isEmpty()) {
            hub.activeId = 0
            if (wasActive) mapExit() else saveMapPrefs()
        } else if (wasActive) {
            val next = hub.tabs[idx.coerceIn(0, hub.tabs.size - 1)]
            hub.activeId = next.id
            saveMapPrefs()
            if (started) mapLoadIntoScene(next.id)
        } else {
            saveMapPrefs()
        }
        if (deleteFiles) {
            // 「关闭」= 删除文件; 「保留缓存」走 deleteFiles=false, 文件留在缓存列表
            try { mapFile(id).delete() } catch (_: Throwable) { }
            try { java.io.File(mapFile(id).absolutePath + ".hist").delete() } catch (_: Throwable) { }
            try { java.io.File(mapFile(id).absolutePath + ".bak").delete() } catch (_: Throwable) { }
            try { mapThumbFile(id).delete() } catch (_: Throwable) { }
            try { mapNameFile(id).delete() } catch (_: Throwable) { }
            try { mapScratchFile(id).delete() } catch (_: Throwable) { }
            try { java.io.File(mapScratchFile(id).absolutePath + ".hist").delete() } catch (_: Throwable) { }
            try { mapAssembleFile(id).delete() } catch (_: Throwable) { }
            try { java.io.File(mapAssembleFile(id).absolutePath + ".hist").delete() } catch (_: Throwable) { }
            deleteAssembleTsFiles(id)
        }
        com.endpix.nativeapp.ui.ProjectCacheHub.bump()
    }

    /**
     * 聚焦 Ground 层未填充区域: 读取连通区域, 选中最近区域(连续点击且状态未变时按面积从大到小切换),
     * 平滑动画平移/缩放定位到该区域, 并把区域格子转为横向段交给红白闪烁叠层.
     * @param advanceCycle 连续点击未满状态时切换到下一个区域; 导出提示时传 false 保持当前/最近区域
     * @param onlyMove 仅移动视角, 不改闪烁范围/开关(持续未满闪烁开启时的标签栏点击/导出提示)
     * @return 是否存在未填充区域
     */
    private fun focusGroundMissing(
        advanceCycle: Boolean = true,
        onlyMove: Boolean = false
    ): Boolean {
        if (!started) return false
        val data = try { nativeMapGroundRegions() } catch (_: Throwable) { null } ?: return false
        if (data.size < 5) return false
        val layer = data[0]
        val missing = data[1]
        val total = data[2]
        val rc = data[3]
        val totalCells = data[4]
        val hub = com.endpix.nativeapp.ui.MapHub
        if (layer >= 0) {
            hub.groundLayer = layer
            hub.groundMissing = missing
            hub.groundTotal = total
        }
        if (layer < 0 || missing <= 0 || rc <= 0 || rc > 20000 || totalCells < 0) return false
        val metaBase = 5
        val cellsBase = metaBase + rc * 6
        if (data.size < cellsBase + totalCells * 2) return false
        val tab = hub.activeTab() ?: return false
        val tw = tab.tileW
        val th = tab.tileH
        if (tw <= 0 || th <= 0) return false
        // 当前视口 → 视口中心(地块坐标)
        val v = try { nativeMapView() } catch (_: Throwable) { null }
        val z0 = if (v != null && v.size >= 7 && v[0] > 0.0001f) v[0] else 1f
        val panX0 = if (v != null && v.size >= 7) v[1] else 0f
        val panY0 = if (v != null && v.size >= 7) v[2] else 0f
        val vw = if (v != null && v.size >= 7) v[3] else 1f
        val vh = if (v != null && v.size >= 7) v[4] else 1f
        val inL = if (v != null && v.size >= 7) v[5] else 0f
        val inT = if (v != null && v.size >= 7) v[6] else 0f
        val viewCx = (vw * 0.5f - inL) / z0 + panX0
        val viewCy = (vh * 0.5f - inT) / z0 + panY0
        val ccx = viewCx / tw
        val ccy = viewCy / th
        // 最近的未填充区域(距离相同取面积大的)
        var nearest = 0
        var bestDist = Float.MAX_VALUE
        var bestCount = -1
        for (i in 0 until rc) {
            val o = metaBase + i * 6
            val rx0 = data[o].toFloat()
            val ry0 = data[o + 1].toFloat()
            val rx1 = (data[o + 2] + 1).toFloat()
            val ry1 = (data[o + 3] + 1).toFloat()
            val dx = when {
                ccx < rx0 -> rx0 - ccx
                ccx > rx1 -> ccx - rx1
                else -> 0f
            }
            val dy = when {
                ccy < ry0 -> ry0 - ccy
                ccy > ry1 -> ccy - ry1
                else -> 0f
            }
            val d = dx * dx + dy * dy
            val cnt = data[o + 4]
            if (d < bestDist - 0.001f || (kotlin.math.abs(d - bestDist) <= 0.001f && cnt > bestCount)) {
                bestDist = d
                bestCount = cnt
                nearest = i
            }
        }
        // 区域顺序: 面积从大到小(同面积先 x 后 y), 连续点击时逐个切换
        val order = (0 until rc).sortedWith(Comparator { a, b ->
            val oa = metaBase + a * 6
            val ob = metaBase + b * 6
            val ca = data[oa + 4]
            val cb = data[ob + 4]
            if (ca != cb) cb.compareTo(ca)
            else {
                val ax = data[oa]
                val bx = data[ob]
                if (ax != bx) ax.compareTo(bx) else data[oa + 1].compareTo(data[ob + 1])
            }
        }).toIntArray()
        val key = "${hub.activeId}:$layer:$missing:$total:$rc"
        val now = android.os.SystemClock.uptimeMillis()
        var pos: Int
        if (advanceCycle && key == groundFocusCycleKey && now - groundFocusCycleAt < 8000L &&
            groundFocusCycleOrder.size == rc && groundFocusCyclePos in 0 until rc
        ) {
            val prevRegion = groundFocusCycleOrder[groundFocusCyclePos]
            val pidx = order.indexOf(prevRegion)
            pos = if (pidx >= 0) (pidx + 1) % rc else 0
        } else {
            pos = order.indexOf(nearest).coerceAtLeast(0)
        }
        groundFocusCycleKey = key
        groundFocusCycleOrder = order
        groundFocusCyclePos = pos
        groundFocusCycleAt = now
        val sel = order[pos]
        val o = metaBase + sel * 6
        val rx0 = data[o]
        val ry0 = data[o + 1]
        val rx1 = data[o + 2]
        val ry1 = data[o + 3]
        if (!onlyMove) {
            fun cellsToRuns(src: LongArray): IntArray {
                src.sort()
                val runs = ArrayList<Int>(src.size * 2)
                var i = 0
                while (i < src.size) {
                    val packed = src[i]
                    val yy = (packed shr 32).toInt()
                    val x0 = packed.toInt()
                    var x1 = x0
                    i++
                    while (i < src.size && (src[i] shr 32).toInt() == yy && src[i].toInt() == x1 + 1) {
                        x1 = src[i].toInt()
                        i++
                    }
                    runs.add(yy)
                    runs.add(x0)
                    runs.add(x1)
                }
                return runs.toIntArray()
            }
            // 未开启持续闪烁时: 单次闪烁当前聚焦区域
            val cnt = data[o + 4]
            val cellStart = data[o + 5]
            val cells = LongArray(cnt)
            for (i in 0 until cnt) {
                val co = cellsBase + (cellStart + i) * 2
                if (co + 1 < data.size) {
                    cells[i] = (data[co + 1].toLong() shl 32) or (data[co].toLong() and 0xFFFFFFFFL)
                }
            }
            hub.groundFlashEnabled = false
            hub.groundFlashRuns = cellsToRuns(cells)
            hub.groundFlashSeq = hub.groundFlashSeq + 1
        }
        // 相机: 按区域外接框(四周扩 2 格)适配视口, 平滑缓冲移动+缩放
        val padTiles = 2f
        val regionW = (rx1 - rx0 + 1 + 2f * padTiles) * tw
        val regionH = (ry1 - ry0 + 1 + 2f * padTiles) * th
        val visW = (vw - inL).coerceAtLeast(1f)
        val visH = (vh - inT).coerceAtLeast(1f)
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val padPx = 10f * density
        val fitZ = minOf(
            (visW - padPx * 2f) / regionW,
            (visH - padPx * 2f) / regionH
        ).coerceAtLeast(0.0005f)
        val minZ = 2f / tw.toFloat()
        val targetZ = fitZ.coerceIn(minZ, 12f)
        val cxPx = (rx0 + rx1 + 1) * 0.5f * tw
        val cyPx = (ry0 + ry1 + 1) * 0.5f * th
        val targetPanX = cxPx - ((vw - inL) * 0.5f) / targetZ
        val targetPanY = cyPx - ((vh - inT) * 0.5f) / targetZ
        try {
            nativeMapAnimateView(targetZ, targetPanX, targetPanY)
        } catch (_: Throwable) { }
        return true
    }

    /**
     * 持续未满闪烁: 读取 Ground 当前全部未填充格横向段并更新叠层.
     * 不移动视角, 不改开关状态; Ground 已满时 runs 为空(开关保持开启, 后续出现缺口自动闪烁).
     */
    private fun refreshGroundFlashRuns() {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (!hub.groundFlashEnabled) return
        val data = try { nativeMapGroundRuns() } catch (_: Throwable) { null }
        if (data == null || data.size < 4) return
        val layer = data[0]
        val missing = data[1]
        val total = data[2]
        val rc = data[3]
        if (layer >= 0) {
            if (hub.groundLayer != layer) hub.groundLayer = layer
            if (hub.groundMissing != missing) hub.groundMissing = missing
            if (hub.groundTotal != total) hub.groundTotal = total
        }
        if (layer < 0 || missing <= 0 || rc <= 0 || rc > 200000 || data.size < 4 + rc * 3) {
            if (hub.groundFlashRuns?.isNotEmpty() == true) hub.groundFlashRuns = IntArray(0)
            return
        }
        val runs = IntArray(rc * 3)
        System.arraycopy(data, 4, runs, 0, rc * 3)
        val old = hub.groundFlashRuns
        if (old == null || !old.contentEquals(runs)) hub.groundFlashRuns = runs
    }

    /** 图层面板「Ground 未满闪烁」开关: 启用不依赖是否已满、不移动视角; 未满时闪烁, 已满则保持启用待缺口出现. */
    private fun toggleGroundFlash() {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (hub.groundFlashEnabled) {
            hub.stopGroundFlash()
            groundFlashRefreshKey = ""
            return
        }
        hub.groundFlashEnabled = true
        hub.groundFlashSeq = hub.groundFlashSeq + 1
        groundFlashRefreshKey = ""
        refreshGroundFlashRuns()
    }

    /** 导出地图前检查 Ground 层是否填满; 首次未满时提示并聚焦闪烁, 再次导出则正常继续. */
    private fun checkGroundFilledForExport(): Boolean {
        if (!started) return true
        val info = try { nativeMapGroundFillSync() } catch (_: Throwable) { null } ?: return true
        if (info.size < 5) return true
        val layer = info[0]
        val missing = info[1]
        val total = info[2]
        val hub = com.endpix.nativeapp.ui.MapHub
        hub.groundLayer = layer
        hub.groundMissing = missing
        hub.groundTotal = total
        if (layer < 0 || missing <= 0) {
            groundExportWarnKey = ""
            return true
        }
        val key = "${hub.activeId}:$layer:$missing:$total"
        if (key == groundExportWarnKey) return true   // 已提示过一次: 继续按导出则正常导出
        groundExportWarnKey = key
        focusGroundMissing(advanceCycle = false, onlyMove = hub.groundFlashEnabled)
        android.widget.Toast.makeText(
            this,
            i18n(
                "Ground 层未填满：还有 $missing 格未填充（共 $total 格），再次点击导出将继续导出",
                "Ground layer is incomplete: $missing tiles missing (of $total). Press export again to continue.",
                "Lapisan Ground belum penuh: $missing ubin kosong (dari $total). Tekan ekspor lagi untuk melanjutkan.",
                "Слой Ground неполный: отсутствует $missing плиток (из $total). Нажмите экспорт ещё раз, чтобы продолжить."
            ),
            android.widget.Toast.LENGTH_LONG
        ).show()
        return false
    }

    /** 导出地图 .emap 到用户选择的位置(当前活动地图先保存). */
    private fun exportMapFile(id: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (hub.activeId == id && hub.visible) {
            if (!checkGroundFilledForExport()) return
            mapSaveActive()
        }
        mapExportId = id
        try { mapExportLauncher?.launch("map_$id.emap") } catch (_: Throwable) { }
    }

    /** 地图导出面板: 后台生成 RW 风格小地图 _map.png 预览. */
    private fun refreshMapExportPreview() {
        val eh = com.endpix.nativeapp.ui.MapExportHub
        val seq = ++mapExportPreviewSeq
        eh.previewLoading = true
        val showBases = eh.showTeamBases
        val showMines = eh.showMines
        Thread {
            val bmp = try {
                com.endpix.nativeapp.ui.MapMinimapExport.render(160, showBases, showMines)
            } catch (_: Throwable) { null }
            runOnUiThread {
                if (seq == mapExportPreviewSeq) {
                    eh.preview = bmp
                    eh.previewLoading = false
                }
            }
        }.start()
    }

    /** 地图导出面板「导出」: 按勾选项目生成 .emap / .tmx / _map.png, 多项打包 ZIP 后走系统保存. */
    private fun startMapExportPackage() {
        val hub = com.endpix.nativeapp.ui.MapHub
        val eh = com.endpix.nativeapp.ui.MapExportHub
        val id = hub.activeId
        val tab = hub.activeTab()
        if (!started || id <= 0 || tab == null) {
            android.widget.Toast.makeText(this, i18n("没有活动地图", "No active map", "Tidak ada peta aktif", "Нет активной карты"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (!eh.anySelected || eh.busy) return
        if (!checkGroundFilledForExport()) {
            eh.close()
            return
        }
        val incEmap = eh.includeEmap
        val incTmx = eh.includeTmx
        val incMini = eh.includeMinimap
        val bases = eh.showTeamBases
        val showMines = eh.showMines
        val packZip = eh.packZip
        val packRwmod = eh.packRwmod
        val toGameMaps = !packZip && eh.toGameMaps
        if (toGameMaps && android.os.Build.VERSION.SDK_INT >= 30 &&
            !android.os.Environment.isExternalStorageManager()
        ) {
            android.widget.Toast.makeText(
                this,
                i18n(
                    "导出到游戏 maps 文件夹需要「所有文件访问」权限，请在设置中允许后重试",
                    "Exporting to the game maps folder requires “All files access”; allow it in Settings and try again",
                    "Mengekspor ke folder maps game memerlukan akses “Semua file”; izinkan di Setelan lalu coba lagi"
                , "Для экспорта в папку игровых карт требуется «Доступ ко всем файлам»; разрешите это в настройках и повторите попытку"),
                android.widget.Toast.LENGTH_LONG
            ).show()
            try {
                startActivity(android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:$packageName")
                ))
            } catch (_: Throwable) {
                try {
                    startActivity(android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (_: Throwable) { }
            }
            return
        }
        val name = com.endpix.nativeapp.ui.MapTemplateFiles.safeName(
            eh.mapName.trim().ifBlank { tab.name.ifBlank { "map" } }
        )
        val blocksJson = hub.currentBlocksJson()
        val tilePropsJson = hub.currentTilePropsJson()
        val customTilePropsJson = hub.currentCustomTilePropsJson()
        val unitPoolJson = hub.activeTab()?.unitPoolJson.orEmpty()
        val exportMargin = hub.tsMargin
        val exportSpacing = hub.tsSpacing
        val triggerSnap = captureMapTriggerSnapshot()
        eh.busy = true
        mapSaveActive()
        Thread {
            try {
                val dir = java.io.File(cacheDir, "map_export_pkg")
                if (dir.exists()) dir.deleteRecursively()
                if (!dir.mkdirs()) throw IllegalStateException(i18n("无法创建临时目录", "Cannot create temp folder", "Tidak dapat membuat folder sementara", "Не удалось создать временную папку"))
                val outFiles = ArrayList<java.io.File>()
                if (incEmap) {
                    val f = java.io.File(dir, "$name.emap")
                    mapFile(id).inputStream().use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                    outFiles.add(f)
                }
                if (incTmx) {
                    val f = java.io.File(dir, "$name.tmx")
                    val ok = try { nativeMapExportTmx(f.absolutePath) } catch (_: Throwable) { false }
                    if (!ok) throw IllegalStateException(i18n("TMX 导出失败"))
                    patchTmxBlocksMeta(f, blocksJson, tilePropsJson, customTilePropsJson,
                        unitPoolJson, exportMargin, exportSpacing, triggerSnap)
                    outFiles.add(f)
                }
                if (incMini) {
                    val bmp = com.endpix.nativeapp.ui.MapMinimapExport.render(160, bases, showMines)
                        ?: throw IllegalStateException(i18n("小地图生成失败"))
                    val f = java.io.File(dir, "${name}_map.png")
                    val ok = com.endpix.nativeapp.ui.MapMinimapExport.savePng(bmp, f)
                    bmp.recycle()
                    if (!ok) throw IllegalStateException(i18n("小地图保存失败"))
                    outFiles.add(f)
                }
                if (outFiles.isEmpty()) throw IllegalStateException(i18n("未选择导出项目"))
                if (toGameMaps) {
                    val mapsDir = java.io.File(
                        android.os.Environment.getExternalStorageDirectory(),
                        "rustedWarfare/maps"
                    )
                    if (!mapsDir.exists() && !mapsDir.mkdirs()) {
                        throw IllegalStateException(i18n("无法创建游戏 maps 文件夹"))
                    }
                    var written = 0
                    for (f in outFiles) {
                        val dst = java.io.File(mapsDir, f.name)
                        f.inputStream().use { ins -> dst.outputStream().use { out -> ins.copyTo(out) } }
                        written++
                    }
                    runOnUiThread {
                        eh.busy = false
                        eh.close()
                        android.widget.Toast.makeText(
                            this,
                            i18n("已导出 $written 个文件到游戏 maps 文件夹",
                                "Exported $written files to the game maps folder",
                                "Mengekspor $written file ke folder maps game", "Экспортированы файлы $written в папку игровых карт."),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                    return@Thread
                }
                val saveFiles: List<java.io.File>
                if (packZip) {
                    if (packRwmod) {
                        val zf = java.io.File(dir, "$name.rwmod")
                        val title = eh.mapName.trim().ifBlank { tab.name.ifBlank { name } }.replace('\n', ' ').replace('\r', ' ')
                        val modInfo = "[mod]\n" +
                            "title: $title\n" +
                            "description: Exported from EndPix\n" +
                            "minVersion: v1.15\n"
                        java.util.zip.ZipOutputStream(
                            java.io.BufferedOutputStream(zf.outputStream())
                        ).use { zos ->
                            // RWMod: mod-info.txt 必须在压缩包根目录, 地图/预览放 maps/ 下
                            zos.putNextEntry(java.util.zip.ZipEntry("mod-info.txt"))
                            zos.write(modInfo.toByteArray(Charsets.UTF_8))
                            zos.closeEntry()
                            for (f in outFiles) {
                                zos.putNextEntry(java.util.zip.ZipEntry("maps/${f.name}"))
                                f.inputStream().use { it.copyTo(zos) }
                                zos.closeEntry()
                            }
                        }
                        saveFiles = listOf(zf)
                    } else {
                        val zf = java.io.File(dir, "$name.zip")
                        java.util.zip.ZipOutputStream(
                            java.io.BufferedOutputStream(zf.outputStream())
                        ).use { zos ->
                            for (f in outFiles) {
                                zos.putNextEntry(java.util.zip.ZipEntry(f.name))
                                f.inputStream().use { it.copyTo(zos) }
                                zos.closeEntry()
                            }
                        }
                        saveFiles = listOf(zf)
                    }
                } else {
                    saveFiles = outFiles
                }
                val first = saveFiles[0]
                runOnUiThread {
                    eh.pendingExportQueue.clear()
                    for (i in 1 until saveFiles.size) eh.pendingExportQueue.add(saveFiles[i].absolutePath)
                    eh.pendingExportCount = saveFiles.size
                    eh.pendingExportPath = first.absolutePath
                    try {
                        mapExportPkgLauncher?.launch(first.name)
                    } catch (_: Throwable) {
                        eh.pendingExportPath = ""
                        eh.pendingExportQueue.clear()
                        eh.pendingExportCount = 0
                        eh.busy = false
                        android.widget.Toast.makeText(this, i18n("导出失败"),
                            android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    eh.busy = false
                    android.widget.Toast.makeText(this,
                        i18n("导出失败: ${t.message}", "Export failed: ${t.message}", "Ekspor gagal: ${t.message}", "Экспорт не удался: ${t.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** 地图导出子菜单「存缓存」: 把当前地图复制成独立缓存文件, 出现在缓存列表 (可随时重开). */
    private fun saveActiveMapToCache() {
        val hub = com.endpix.nativeapp.ui.MapHub
        val id = hub.activeId
        if (!started || id <= 0) {
            android.widget.Toast.makeText(this, i18n("没有活动地图", "No active map", "Tidak ada peta aktif", "Нет активной карты"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        mapSaveActive()
        val src = mapFile(id)
        if (!src.exists() || src.length() < 16) {
            android.widget.Toast.makeText(this, i18n("存缓存失败", "Failed to cache", "Gagal menyimpan cache", "Не удалось кэшировать"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val name = hub.activeTab()?.name ?: i18n("地图$id", "Map $id", "Peta $id", "Карта $id")
        val fileMax = mapDir().listFiles()?.mapNotNull {
            if (it.name.startsWith("map_") && it.name.endsWith(".emap"))
                it.name.removePrefix("map_").removeSuffix(".emap").toIntOrNull() else null
        }?.maxOrNull() ?: 0
        val newId = maxOf(hub.tabs.maxOfOrNull { it.id } ?: 0, fileMax) + 1
        Thread {
            var ok = false
            try {
                val dst = mapFile(newId)
                src.inputStream().use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
                val th = mapThumbFile(id)
                if (th.exists() && th.length() > 0) {
                    val dth = mapThumbFile(newId)
                    th.inputStream().use { i -> dth.outputStream().use { o -> i.copyTo(o) } }
                }
                mapNameFile(newId).writeText(name)
                ok = true
            } catch (_: Throwable) { ok = false }
            runOnUiThread {
                if (ok) {
                    com.endpix.nativeapp.ui.ProjectCacheHub.bump()
                    android.widget.Toast.makeText(this,
                        i18n("已存缓存：$name", "Saved to cache: $name", "Disimpan ke cache: $name", "Сохранено в кэш: $name"),
                        android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(this, i18n("存缓存失败", "Failed to cache", "Gagal menyimpan cache", "Не удалось кэшировать"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun resizeActiveMap(w: Int, h: Int, ax: Int, ay: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val id = hub.activeId
        val t = hub.activeTab() ?: return
        if (!started || id <= 0) return
        val k = hub.draftKind
        if (k != 0) {
            // 平铺化 / 组装块各自草稿独立尺寸: 只改当前草稿, 不动当前地图也不动另一个草稿
            val maxDim = if (k == 2) com.endpix.nativeapp.ui.MapHub.EXTRA_MAX_DIM else 2048
            val nw = w.coerceIn(1, maxDim)
            val nh = h.coerceIn(1, maxDim)
            try {
                nativeMapScratchResize(nw, nh, ax.coerceIn(0, 2), ay.coerceIn(0, 2))
                hub.scratchW = nw
                hub.scratchH = nh
                val tsId = if (k == 2) hub.enabledExtraTilesetId else -1
                val msg: String
                if (k == 2 && tsId > 0) {
                    // 组装块当前创建集: 调整集尺寸(所有层元数据同步)并写入当前层数据文件
                    hub.resizeExtraTilesetByWorkspace(tsId, nw, nh)
                    val layerId = hub.assembleActiveLayer.coerceAtLeast(0)
                    nativeAssembleTsId = tsId
                    nativeAssembleLayerId = layerId
                    nativeMapScratchSave(assembleLayerFile(id, tsId, layerId).absolutePath)
                    msg = i18n("组装块尺寸已调整为 ${nw}×${nh}", "Assembly resized to ${nw}×${nh}", "Ukuran blok rakitan diubah ke ${nw}×${nh}", "Размер сборки изменен до ${nw}×${nh}.")
                } else {
                    if (k == 2) { t.draftAssembleW = nw; t.draftAssembleH = nh }
                    else { t.draftTilingW = nw; t.draftTilingH = nh }
                    // 队列 FIFO: resize 完成后再同步保存当前草稿自己的 EPS 文件
                    nativeMapScratchSave(draftFile(k, id).absolutePath)
                    msg = if (k == 2)
                        i18n("组装块尺寸已调整为 ${nw}×${nh}", "Assembly size resized to ${nw}×${nh}", "Ukuran blok rakitan diubah ke ${nw}×${nh}", "Размер сборки изменен до ${nw}×${nh}.")
                    else
                        i18n("平铺化尺寸已调整为 ${nw}×${nh}", "Tiling size resized to ${nw}×${nh}", "Ukuran penataan diubah ke ${nw}×${nh}", "Размер плитки изменен на ${nw}×${nh}.")
                }
                saveMapPrefs()
                hub.onRefresh?.invoke()
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) { }
            return
        }
        val nw = w.coerceIn(1, 8192)
        val nh = h.coerceIn(1, 8192)
        try {
            nativeMapResize(nw, nh, ax.coerceIn(0, 2), ay.coerceIn(0, 2))
            t.wTiles = nw
            t.hTiles = nh
            t.viewZ = 0f; t.viewX = 0f; t.viewY = 0f
            // nativeMapSave 是同步请求: 队列在 resize 之后, 保证按新尺寸落盘
            nativeMapSave(mapFile(id).absolutePath)
            hub.dirty = false
            writeMapThumb(id)
            saveMapPrefs()
            refreshMapInfo()
            hub.onRefresh?.invoke()
            android.widget.Toast.makeText(this,
                i18n("地图尺寸已调整为 ${nw}×${nh}", "Map resized to ${nw}×${nh}", "Ukuran peta diubah ke ${nw}×${nh}", "Размер карты изменен до ${nw}×${nh}."),
                android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) { }
    }

    private val tilePropsBusy = HashSet<Int>()
    private val tilePropsTried = HashSet<String>()

    /**
     * 旧地图标签没有存 TSX 地块属性时补读一次:
     *  1. 先用游戏 APK 按分块名补读(原版地图);
     *  2. 仍为空时, 从最近加载过的原始地图压缩包/自包含 base64 TMX 补读 TSX 属性
     *     (base64 内嵌图集的地图/旧模板地图也能显示地块属性).
     */
    private fun ensureTileProps(tabId: Int) {
        val hub = com.endpix.nativeapp.ui.MapHub
        val t = hub.tab(tabId) ?: return
        if (t.tilePropsJson.isNotBlank()) return
        if (!tilePropsBusy.add(tabId)) return
        val blocksJson = t.blocksJson
        val triedKey = tabId.toString() + "|" + blocksJson.hashCode() + "|" + t.wTiles + "x" + t.hTiles
        if (!tilePropsTried.add(triedKey)) { tilePropsBusy.remove(tabId); return }
        val mapW = t.wTiles; val mapH = t.hTiles; val mapName = t.name
        val curW = hub.tileset?.width ?: 0; val curH = hub.tileset?.height ?: 0
        val curCols = hub.tsCols; val curRows = hub.tsRows
        val recent = hub.recentLoads.toList()
        Thread {
            var json = ""
            var recBlocks: List<com.endpix.nativeapp.ui.MapTilesetBlock> = emptyList()
            try {
                if (blocksJson.isNotBlank()) {
                    val candidates = ArrayList<java.io.File>()
                    com.endpix.nativeapp.ui.RwImport.apk?.let { candidates.add(it) }
                    com.endpix.nativeapp.ui.GameApkCache.latest(this)?.let { candidates.add(it) }
                    val cached = java.io.File(cacheDir, "rw_game.apk")
                    if (cached.isFile) candidates.add(cached)
                    val apk = candidates.firstOrNull {
                        it.isFile && it.length() > 0L && com.endpix.nativeapp.ui.RwImport.hasTilesets(it)
                    }
                    if (apk != null) {
                        json = com.endpix.nativeapp.ui.RwImport.supplementTilePropsFromApk(apk, blocksJson)
                    }
                }
            } catch (_: Throwable) { }
            if (json.isBlank() && recent.isNotEmpty() && curW > 0 && curH > 0) {
                try {
                    val normTab = mapName.filter { it.isLetterOrDigit() }.take(4)
                    val ordered = recent.filter { !it.folder && it.uri.isNotBlank() }
                        .filter {
                            val low = it.name.lowercase()
                            low.endsWith(".zip") || low.endsWith(".tmx")
                        }
                        .sortedByDescending { r ->
                            val stem = r.name.substringBeforeLast('.')
                            if (normTab.isNotEmpty() &&
                                (stem.contains(normTab) || r.name.contains(normTab))) 1 else 0
                        }
                    val tmpZip = java.io.File(cacheDir, "recover_props_src.zip")
                    for (r in ordered) {
                        if (json.isNotBlank()) break
                        try {
                            val uri = android.net.Uri.parse(r.uri)
                            val bytes = contentResolver.openInputStream(uri)?.use { ins ->
                                val bos = java.io.ByteArrayOutputStream()
                                val buf = ByteArray(1 shl 16)
                                var total = 0L
                                while (true) {
                                    val n = ins.read(buf)
                                    if (n <= 0) break
                                    total += n
                                    if (total > 128L * 1024 * 1024) throw IllegalStateException("too big")
                                    bos.write(buf, 0, n)
                                }
                                bos.toByteArray()
                            } ?: continue
                            if (bytes.isEmpty()) continue
                            val srcFile = if (r.name.lowercase().endsWith(".tmx")) {
                                java.util.zip.ZipOutputStream(tmpZip.outputStream()).use { zos ->
                                    zos.putNextEntry(java.util.zip.ZipEntry("map.tmx"))
                                    zos.write(bytes)
                                    zos.closeEntry()
                                }
                                tmpZip
                            } else {
                                java.io.File(cacheDir, "recover_props_src_zip.tmp").also { it.writeBytes(bytes) }
                            }
                            val res = com.endpix.nativeapp.ui.RwImport.recoverTilePropsFromArchive(
                                srcFile, mapW, mapH, mapName, curW, curH, curCols, curRows
                            )
                            if (res != null && res.first.isNotBlank()) {
                                json = res.first
                                recBlocks = res.second
                            }
                        } catch (_: Throwable) { }
                    }
                    try { tmpZip.delete() } catch (_: Throwable) { }
                    try { java.io.File(cacheDir, "recover_props_src_zip.tmp").delete() } catch (_: Throwable) { }
                } catch (_: Throwable) { }
            }
            runOnUiThread {
                tilePropsBusy.remove(tabId)
                if (json.isNotBlank()) {
                    val tt = hub.tab(tabId)
                    if (tt != null && tt.tilePropsJson.isBlank()) {
                        tt.tilePropsJson = json
                        if (recBlocks.isNotEmpty() && hub.activeId == tabId &&
                            hub.parseBlocksJson(tt.blocksJson).size <= 1) {
                            hub.updateTilesetBlocks(recBlocks)
                        }
                        if (hub.activeId == tabId) hub.refreshTileProps()
                        saveMapPrefs()
                    }
                }
            }
        }.start()
    }

    private fun installMapHooks() {
        val hub = com.endpix.nativeapp.ui.MapHub
        hub.onResizeMap = { w, h, ax, ay -> resizeActiveMap(w, h, ax, ay) }
        hub.onCreate = { w, h, tw, th, layers -> mapNewTab(w, h, tw, th, layers) }
        hub.onSelect = { id -> mapSelectTab(id) }
        hub.onClose = { id -> mapCloseTab(id) }
        hub.onExit = { mapExit() }
        hub.onSave = { mapSaveActive(); toastMap(i18n("地图已保存")) }
        hub.onUndo = { if (started) nativeMapUndo() }
        hub.onRedo = { if (started) nativeMapRedo() }
        hub.onLayerOp = { op, l, v -> if (started) nativeMapLayerOp(op, l, v) }
        hub.onAssembleOverlaysDirty = { refreshAssembleOverlays() }
        hub.onPickTileset = {
            hub.tilesetImportReplace = false
            mapTilesetLauncher?.launch(arrayOf("image/*"))
        }
        hub.onReplaceTileset = {
            hub.tilesetImportReplace = true
            mapTilesetLauncher?.launch(arrayOf("image/*"))
        }
        hub.onImportTileset = { bmp, tw, th, margin, spacing, cols ->
            importMapTileset(bmp, tw, th, margin, spacing, cols)
        }
        hub.onImportTilesetDirect = { name, bmp, offsetX, offsetY, spacing ->
            importExternalTilesetDirect(name, bmp, offsetX, offsetY, spacing)
        }
        hub.onLoadMapTilesetSources = { loadMapTilesetSources() }
        hub.onImportMapTilesetBlocks = { tabId, indices ->
            importMapTilesetBlocks(tabId, indices)
        }
        hub.onPickMapFileSource = {
            mapSourceFileLauncher?.launch(arrayOf("*/*"))
        }
        hub.onImportMapFileSourceBlocks = { indices ->
            importMapFileSourceBlocks(indices)
        }
        hub.onImportLibraryTilesets = { entries ->
            importLibraryTilesets(entries)
        }
        hub.onBase64CanvasEdit = { idx -> openBase64BlockInCanvas(idx) }
        hub.onPickBase64File = {
            mapBase64Launcher?.launch(arrayOf("text/plain", "application/octet-stream"))
        }
        hub.onPickTilesetFromCanvas = { importMapTilesetFromCanvas() }
        hub.onPickTilesetFromLastCut = { importMapTilesetFromLastCut() }
        hub.onImportLdtk = {
            // .ldtk 是自定义扩展名, 单文件选择器在部分文件管理器里会隐藏它;
            // 改为选项目文件夹: 自动找 .ldtk 和同目录/子目录的地块集 PNG。
            ldtkTreeLauncher?.launch(null)
        }
        com.endpix.nativeapp.ui.LdtkImport.onStartImport = {
            com.endpix.nativeapp.ui.LdtkImport.selected?.image?.let { confirmLdtkImport(it) }
        }
        hub.onImportRw = {
            // 优先读应用外部文件目录里的 rw_game.apk(主人/调试放入, 不进 APK 包);
            // 没有再用文件夹选择器选 APK。
            val preset = java.io.File(getExternalFilesDir(null), "rw_game.apk")
            if (preset.exists() && preset.length() > 1_000_000L) {
                com.endpix.nativeapp.ui.RwImport.apk = preset
                Thread {
                    try {
                        val list = com.endpix.nativeapp.ui.RwImport.listMaps(preset)
                        runOnUiThread {
                            com.endpix.nativeapp.ui.RwImport.choices = list
                            com.endpix.nativeapp.ui.MapHub.showRwMaps = true
                            android.widget.Toast.makeText(this, i18n("找到 ${list.size} 张地图", "Found ${list.size} maps", "Ditemukan ${list.size} peta", "Найдено ${list.size} карт"),
                                android.widget.Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Throwable) {
                        runOnUiThread {
                            android.widget.Toast.makeText(this, i18n("读取 APK 失败: ${e.message}", "Failed to read APK: ${e.message}", "Gagal membaca APK: ${e.message}", "Не удалось прочитать APK: ${e.message}"),
                                android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            } else {
                rwTreeLauncher?.launch(null)
            }
        }
        com.endpix.nativeapp.ui.RwImport.onPickApk = { c -> copyAndListRwApk(c.uri) }
        // 设置 → 游戏安装包: 自动搜索 / 手动添加原版安装包
        com.endpix.nativeapp.ui.GameApkSampleHub.onPickManual = {
            try {
                gameApkPickLauncher?.launch(arrayOf(
                    "application/vnd.android.package-archive", "application/zip", "*/*"
                ))
            } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.GameApkSampleHub.onAutoSearch = { handleAutoSearchGameApk() }
        com.endpix.nativeapp.ui.RwImport.onPickMap = { e -> loadRwMap(e) }
        hub.onLoadFilePick = { pickLoadFile() }
        hub.onLoadMap = { pickLoadFile() }
        hub.onLoadFilePickFolder = { loadFileFolderLauncher?.launch(null) }
        com.endpix.nativeapp.ui.LdtkImport.onPickTileset = {
            ldtkTilesetLauncher?.launch(arrayOf("image/*"))
        }
        hub.onToolChanged = { t -> if (started) nativeMapSetTool(t) }
        hub.onTileChanged = { tid -> if (started) nativeMapSetTile(tid) }
        hub.onStampChanged = { w, h, ids ->
            if (started) try { nativeMapSetStamp(w, h, ids ?: IntArray(0)) } catch (_: Throwable) { }
        }
        hub.onStampLayersChanged = { w, h, layerIdx, flat ->
            if (started) try { nativeMapSetStampLayers(w, h, layerIdx, flat) } catch (_: Throwable) { }
        }
        hub.onBrushSizeChanged = { v ->
            prefs?.edit()?.putInt("mapBrushSize", v)?.apply()
            if (started) nativeMapSetBrushSize(v)
        }
        hub.onEraseSizeChanged = { v ->
            prefs?.edit()?.putInt("mapEraseSize", v)?.apply()
            if (started) nativeMapSetEraseSize(v)
        }
        hub.onRefresh = { refreshMapInfo() }
        // 地块吸色器: 屏幕坐标 → 该处可见最上层地块 id
        com.endpix.nativeapp.ui.MapInput.pickTile = { x, y ->
            if (started) try { nativeMapPickTile(x, y) } catch (_: Throwable) { 0 } else 0
        }
        com.endpix.nativeapp.ui.MapInput.down = { x, y ->
            if (started) nativeTouch(0, x, y, android.os.SystemClock.uptimeMillis())
        }
        com.endpix.nativeapp.ui.MapInput.move = { x, y -> if (started) nativeTouch(1, x, y, android.os.SystemClock.uptimeMillis()) }
        com.endpix.nativeapp.ui.MapInput.up = { x, y ->
            // 平铺化: 用外八/内四工具点击地图地块时, 直接设置并显示当前平铺对象对应的外八/内四
            val hub = com.endpix.nativeapp.ui.MapHub
            if (started && hub.draftKind == 1 && hub.enabledTilingId > 0 &&
                (hub.tool == 7 || hub.tool == 8)) {
                try {
                    val v = nativeMapView()
                    val tab = hub.activeTab()
                    if (v != null && v.size >= 7 && v[0] > 0.001f) {
                        val tw = (tab?.tileW ?: hub.tsTileW).coerceAtLeast(1)
                        val th = (tab?.tileH ?: hub.tsTileH).coerceAtLeast(1)
                        val tx = kotlin.math.floor(((x - v[5]) / v[0] + v[1]) / tw).toInt()
                        val ty = kotlin.math.floor(((y - v[6]) / v[0] + v[2]) / th).toInt()
                        if (tx >= 0 && ty >= 0 && tx < hub.scratchW && ty < hub.scratchH) {
                            val mode = if (hub.tool == 8) 1 else 0
                            val grid = try { nativeMapScratchGrid() } catch (_: Throwable) { null }
                            val tpl = if (grid != null) hub.tilingTemplateAtTile(tx, ty, grid) else -1
                            if (tpl >= 0) {
                                // 跟随当前点击的地块: 把当前平铺对象绑定到该地块的源块模板并设置外八/内四
                                hub.bindTilingObjectTemplate(hub.enabledTilingId, tpl, mode)
                            } else {
                                hub.markTilingRoleSet(mode)
                            }
                        }
                    }
                } catch (_: Throwable) { }
            }
            if (started) nativeTouch(2, x, y, android.os.SystemClock.uptimeMillis())
        }
        com.endpix.nativeapp.ui.MapInput.cancel = { x, y -> if (started) nativeTouch(3, x, y, android.os.SystemClock.uptimeMillis()) }
        com.endpix.nativeapp.ui.MapInput.pan = { dx, dy -> if (started) nativePan(dx, dy) }
        com.endpix.nativeapp.ui.MapInput.zoomBegin = { x, y -> if (started) nativeBeginZoom(x, y) }
        com.endpix.nativeapp.ui.MapInput.zoomTo = { f, x, y -> if (started) nativeZoomGesture(f, x, y) }
        com.endpix.nativeapp.ui.MapInput.zoomEnd = { if (started) nativeEndZoom() }
        com.endpix.nativeapp.ui.MapInput.zoomBy = { f ->
            if (started) {
                val dm = resources.displayMetrics
                nativeZoom(f, dm.widthPixels * 0.5f, dm.heightPixels * 0.5f)
            }
        }
        com.endpix.nativeapp.ui.MapInput.thumb = { maxSide -> nativeMapThumbnail(maxSide) }
        com.endpix.nativeapp.ui.MapInput.minimapBase = { maxSide, base, items ->
            if (started) try { nativeMapMinimapBase(maxSide, base, items) } catch (_: Throwable) { null } else null
        }
        com.endpix.nativeapp.ui.MapInput.findTiles = { layer, ids ->
            if (started) try { nativeMapFindTilesInLayer(layer, ids) } catch (_: Throwable) { null } else null
        }
        com.endpix.nativeapp.ui.MapInput.view = { nativeMapView() }
        com.endpix.nativeapp.ui.MapInput.unitSpritePut = { id, w, h, argb ->
            if (started) try { nativeMapUnitSpritePut(id, w, h, argb) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.unitOverlaySet = { ints, floats ->
            if (started) try { nativeMapUnitOverlaySet(ints, floats) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.unitOverlayReset = {
            if (started) try { nativeMapUnitReset() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.unitOverlayEpoch = {
            try { nativeMapUnitEpoch() } catch (_: Throwable) { 0 }
        }
        com.endpix.nativeapp.ui.MapInput.tileAt = { layer, x, y ->
            if (started) try { nativeMapTileAt(layer, x, y) } catch (_: Throwable) { 0 } else 0
        }
        com.endpix.nativeapp.ui.MapInput.moveTile = { layer, fx, fy, tx, ty ->
            if (started) try { nativeMapMoveTile(layer, fx, fy, tx, ty) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.objSync = {
            if (started) try { refreshMapObjsOnly() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.trigLock = { layer, id ->
            if (started) nativeMapSetTriggerLock(layer, id)
        }
        com.endpix.nativeapp.ui.CanvasInput.getView = { try { nativeCanvasView() } catch (_: Throwable) { null } }
        com.endpix.nativeapp.ui.MapInput.centerOn = { x, y, animate ->
            if (started) nativeMapCenterOn(x, y, if (animate) 1 else 0)
        }
        com.endpix.nativeapp.ui.MapInput.thumbRev = {
            try { if (started) nativeMapThumbRev() else 0 } catch (_: Throwable) { 0 }
        }
        com.endpix.nativeapp.ui.MapInput.undoRev = {
            try { if (started) nativeMapUndoCount() * 1009 + nativeMapRedoCount() else 0 } catch (_: Throwable) { 0 }
        }
        com.endpix.nativeapp.ui.MapInput.layerAdd = { t -> if (started) nativeMapLayerAdd(t) }
        com.endpix.nativeapp.ui.MapInput.layerRemove = { l -> if (started) nativeMapLayerRemove(l) }
        com.endpix.nativeapp.ui.MapInput.layerMove = { a, b -> if (started) nativeMapLayerMove(a, b) }
        com.endpix.nativeapp.ui.MapInput.layerRename = { l, n -> if (started) nativeMapLayerName(l, n) }
        com.endpix.nativeapp.ui.MapInput.layerOpacity = { l, o -> if (started) nativeMapLayerOpacity(l, o) }
        com.endpix.nativeapp.ui.MapInput.layerOpacityCommit = { l, old, new ->
            if (started) nativeMapLayerOpacityCommit(l, old, new)
        }
        // 油漆桶子菜单「清空整层」: 矩形填充 0 = 清空, 引擎里是一条撤销
        com.endpix.nativeapp.ui.MapInput.fillRect = { l, x0, y0, x1, y1, id ->
            if (started) try { nativeMapFillRect(l, x0, y0, x1, y1, id) } catch (_: Throwable) { }
        }
        // 图形工具: 拖动预览状态轮询 + 参数下发
        com.endpix.nativeapp.ui.MapInput.shapeState = { out ->
            try { nativeMapShapeState(out) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.marqueeState = { out ->
            try { nativeMapMarqueeState(out) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.shapePoints = { out ->
            try { nativeMapShapePoints(out) } catch (_: Throwable) { 0 }
        }
        // 框选: 模式(基础/套索)/套索顶点/裁剪复制(同步)/上次裁剪粘贴放置
        com.endpix.nativeapp.ui.MapInput.selModeSet = { m ->
            if (started) try { nativeMapSetSelMode(m) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.selAllLayersSet = { on ->
            if (started) try { nativeMapSetSelAllLayers(if (on) 1 else 0) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.selPoints = { out ->
            try { nativeMapSelPoints(out) } catch (_: Throwable) { 0 }
        }
        com.endpix.nativeapp.ui.MapInput.selCapture = { cut ->
            if (started) try { nativeMapSelCapture(cut) } catch (_: Throwable) { null } else null
        }
        com.endpix.nativeapp.ui.MapInput.selDelete = {
            if (started) try { nativeMapSelDelete() } catch (_: Throwable) { false } else false
        }
        com.endpix.nativeapp.ui.MapInput.selCancel = {
            if (started) try { nativeMapCancelSelection() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.pasteBegin = { w, h, ox, oy, allLayers, data ->
            if (started) try { nativeMapPasteBegin(w, h, ox, oy, allLayers, data) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.pasteConfirm = {
            if (started) try { nativeMapPasteConfirm() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.pasteCancel = {
            if (started) try { nativeMapPasteCancel() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.pasteState = { out ->
            try { nativeMapPasteState(out) } catch (_: Throwable) { }
        }
        // 自动平铺: 开关 + Wang 元数据下发
        com.endpix.nativeapp.ui.MapHub.onAutoTileChanged = { v ->
            if (started) try { nativeMapSetAutoTile(if (v) 1 else 0) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.pushAutoMeta = { json ->
            if (started) try { nativeMapSetAutoMeta(flattenAutoMeta(json)) } catch (_: Throwable) { }
        }
        // 草稿工作区切换(平铺化/组装块各自独立草稿地图与 EPS 文件; 组装块各组装地块集层独立数据)
        com.endpix.nativeapp.ui.MapHub.onDraftSwitch = { prev, next ->
            if (started) try {
                val hub = com.endpix.nativeapp.ui.MapHub
                val id = hub.activeId
                // 离开旧草稿: 有改动先存到旧草稿自己的文件(组装块按当前激活组装地块集文件)
                if (prev != 0 && id > 0 && nativeMapScratchDirty()) {
                    nativeMapScratchSave(draftFile(prev, id).absolutePath)
                }
                if (prev == 2) {
                    nativeAssembleTsId = -2
                    nativeAssembleLayerId = -1
                }
                if (next == 0) {
                    nativeMapSetScratchMode(0)
                } else {
                    if (prev == 0) nativeMapSetScratchMode(1)
                    if (next == 2) {
                        loadAssembleScratch(id, hub.enabledExtraTilesetId)
                    } else {
                        val f = if (id > 0) mapScratchFile(id) else null
                        val loaded = if (f != null && f.exists() && f.length() >= 12) {
                            try { nativeMapScratchLoad(f.absolutePath) } catch (_: Throwable) { false }
                        } else false
                        if (!loaded) {
                            nativeMapScratchReset()
                            // 空草稿若之前保存过独立尺寸, 重置后按该草稿尺寸重建(队列 FIFO)
                            if (hub.scratchW != 32 || hub.scratchH != 32)
                                nativeMapScratchResize(hub.scratchW, hub.scratchH, 1, 1)
                        } else {
                            try { nativeMapScratchResize(hub.scratchW, hub.scratchH, 1, 1) } catch (_: Throwable) { }
                        }
                    }
                }
                syncTilingMarks()
                refreshAssembleOverlays()
            } catch (_: Throwable) { }
        }
        // 组装块切换创建集或集内当前图层: 先保存旧层文件, 再读取新当前层文件/尺寸
        com.endpix.nativeapp.ui.MapHub.onExtraTilesetSwitch = { newIdRaw ->
            if (started) try {
                val hub = com.endpix.nativeapp.ui.MapHub
                val id = hub.activeId
                if (hub.draftKind == 2 && id > 0) {
                    hub.ensureAssembleLayerValid(false)
                    val newId = if (newIdRaw > 0 && hub.extraTilesets.any { it.id == newIdRaw }) newIdRaw else 0
                    val newSet = hub.extraTilesets.firstOrNull { it.id == newId }
                    val newLayerId = if (newSet != null) hub.assembleActiveLayer.coerceAtLeast(0) else -1
                    val oldSet = nativeAssembleTsId
                    val oldLayer = nativeAssembleLayerId
                    if (oldSet != newId || oldLayer != newLayerId) {
                        if (oldSet >= 0 && nativeMapScratchDirty()) {
                            if (oldSet == 0) {
                                nativeMapScratchSave(mapAssembleFile(id).absolutePath)
                            } else {
                                val oldSetObj = hub.extraTilesets.firstOrNull { it.id == oldSet }
                                if (oldSetObj != null && oldLayer >= 0) {
                                    nativeMapScratchSave(
                                        assembleLayerFile(id, oldSet, oldLayer).absolutePath
                                    )
                                }
                            }
                        }
                        loadAssembleScratch(id, newId)
                    }
                }
                refreshAssembleOverlays()
            } catch (_: Throwable) { }
        }
        // 编辑弹窗修改了当前创建集的尺寸: 同步 resize 原生草稿并写回当前层文件
        com.endpix.nativeapp.ui.MapHub.onExtraTilesetResize = { tsId, c, r ->
            if (started) try {
                val hub = com.endpix.nativeapp.ui.MapHub
                val id = hub.activeId
                if (hub.draftKind == 2 && id > 0 && hub.enabledExtraTilesetId == tsId) {
                    val maxDim = com.endpix.nativeapp.ui.MapHub.EXTRA_MAX_DIM
                    val nw = c.coerceIn(1, maxDim)
                    val nh = r.coerceIn(1, maxDim)
                    nativeMapScratchResize(nw, nh, 1, 1)
                    hub.scratchW = nw
                    hub.scratchH = nh
                    val layerId = hub.assembleActiveLayer.coerceAtLeast(0)
                    nativeAssembleTsId = tsId
                    nativeAssembleLayerId = layerId
                    nativeMapScratchSave(assembleLayerFile(id, tsId, layerId).absolutePath)
                    hub.onRefresh?.invoke()
                    saveMapPrefs()
                }
            } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.onExtraTilesetDelete = { tsId ->
            try {
                val id = com.endpix.nativeapp.ui.MapHub.activeId
                if (id > 0) {
                    val base = "assemble_${id}_${tsId}"
                    mapDir().listFiles()?.forEach { f ->
                        val n = f.name
                        if (n == "$base.eps" || n == "$base.eps.hist" ||
                            (n.startsWith("${base}_") &&
                                (n.endsWith(".eps") || n.endsWith(".eps.hist")))) {
                            try { f.delete() } catch (_: Throwable) { }
                        }
                    }
                }
                refreshAssembleOverlays()
            } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.onScratchApply = {
            if (started) try { nativeMapScratchApply() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.onScratchClear = {
            if (started) try { nativeMapScratchClear() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.onClearMapContent = {
            if (started) try { nativeMapClearContent() } catch (_: Throwable) { }
        }
        // 横屏模式/竖屏模式按钮: 显式切换屏幕方向(不随重力自动转, 不再受旧竖屏锁设置影响)
        com.endpix.nativeapp.ui.ScreenOrientationHub.onEnterLandscape = {
            try {
                manualLandscape = true
                prefs?.edit()?.putBoolean("manualLandscape", true)?.apply()
                com.endpix.nativeapp.ui.LandscapeRefHub.resetChrome()
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.ScreenOrientationHub.onEnterPortrait = {
            try {
                manualLandscape = false
                prefs?.edit()?.putBoolean("manualLandscape", false)?.apply()
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } catch (_: Throwable) { }
        }
        // 平铺化 13 块自动衔接(中心/8方向/4内角)
        com.endpix.nativeapp.ui.MapInput.tilingApply = {
            if (started) try { nativeMapTilingApply() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.tilingProbe = {
            if (started) try { nativeMapTilingProbe() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.tilingActive = {
            try { if (started) nativeMapTilingActive() else -1 } catch (_: Throwable) { -1 }
        }
        com.endpix.nativeapp.ui.MapHub.onTilingForced = { idx ->
            if (started) try {
                nativeMapSetTilingForced(idx)
                syncTilingMarks()
            } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.onTilingModeChanged = { mode ->
            if (started) try { nativeMapSetTilingMode(mode) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.onTilingMapConfig = { arr ->
            if (started) try { nativeMapSetTilingMapConfigs(arr) } catch (_: Throwable) { }
        }
        if (started) try {
            nativeMapSetTilingMode(com.endpix.nativeapp.ui.MapHub.tilingMode)
            com.endpix.nativeapp.ui.MapHub.pushTilingForced()
        } catch (_: Throwable) { }
        // 地图 AUTO 标记: 具备平铺对象的瓦片 id 集合 + 查询可见格
        com.endpix.nativeapp.ui.MapHub.onTilingAutoIds = { ids ->
            if (started) try { nativeMapSetAutoMarkIds(ids) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.autoCells = {
            try { if (started) nativeMapAutoCells() else null } catch (_: Throwable) { null }
        }
        // 平铺化草稿地图自动落盘: 有修改时每 ~300ms 存一次(断电/强杀不丢平铺区)
        com.endpix.nativeapp.ui.MapInput.scratchPoll = {
            try {
                val hub = com.endpix.nativeapp.ui.MapHub
                if (started && hub.draftKind != 0 && hub.activeId > 0 && nativeMapScratchDirty()) {
                    nativeMapScratchSave(draftFile(hub.draftKind, hub.activeId).absolutePath)
                }
            } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.scratchGrid = { mapAssembledGridSnapshot() }
        com.endpix.nativeapp.ui.MapInput.assembledGrids = { list, mapId, activeTsId, draftKind ->
            mapAssembledGridsSnapshot(list, mapId, activeTsId, draftKind)
        }
        com.endpix.nativeapp.ui.MapInput.assembledLayerGrids = { setId, mapId, draftKind ->
            mapAssembledLayerGridsSnapshot(setId, mapId, draftKind)
        }
        com.endpix.nativeapp.ui.MapHub.onTilingMeta = { flat ->
            if (started) try { nativeMapSetTilingMeta(flat) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.onFillRects = { flat ->
            if (started) try { nativeMapSetFillRects(flat) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.onTilingInnerChanged = { v ->
            if (started) try { nativeMapSetTilingInner(if (v) 1 else 0) } catch (_: Throwable) { }
        }
        if (started) try {
            nativeMapSetTilingInner(if (com.endpix.nativeapp.ui.MapHub.tilingInner) 1 else 0)
            com.endpix.nativeapp.ui.MapHub.pushTilingMeta()
        } catch (_: Throwable) { }

        // 模板库「地图」分类: 只读 Rusted Warfare 安装包里的 TMX 地图
        com.endpix.nativeapp.ui.RwTemplateBridge.onPickApk = {
            rwTplApkLauncher?.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
        }
        com.endpix.nativeapp.ui.RwTemplateBridge.onCreateBlankMap = { createBlankAllTilesetsMap() }
        com.endpix.nativeapp.ui.MapHub.onFocusGroundMissing = {
            if (started) try {
                // 持续闪烁开启时: 标签栏「未满」只移动视角, 不影响已开启的闪烁
                val hub = com.endpix.nativeapp.ui.MapHub
                if (hub.groundFlashEnabled) focusGroundMissing(onlyMove = true)
                else focusGroundMissing()
            } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.onToggleGroundFlash = {
            if (started) try { toggleGroundFlash() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapHub.onExportSave = export@ {
            val id = com.endpix.nativeapp.ui.MapHub.activeId
            val tab = com.endpix.nativeapp.ui.MapHub.activeTab()
            if (id > 0 && tab != null) {
                if (!checkGroundFilledForExport()) return@export
                mapSaveActive()
                com.endpix.nativeapp.ui.MapExportHub.open(tab.name.ifBlank { "map" })
            }
        }
        com.endpix.nativeapp.ui.MapExportHub.refreshPreview = { refreshMapExportPreview() }
        com.endpix.nativeapp.ui.MapExportHub.onExport = { startMapExportPackage() }
        com.endpix.nativeapp.ui.MapHub.onSaveAsTemplate = { saveMapAsTemplate() }
        com.endpix.nativeapp.ui.MapHub.onSaveCache = { saveActiveMapToCache() }
        // Units 层「加载单位面板」: 选单位 → 分配 Base64 空图像单位地块(unit/team 属性)并切到 Units 层
        com.endpix.nativeapp.ui.MapHub.onPickUnit = { unitName, teamId ->
            pickUnitToMap(unitName, teamId)
        }
        com.endpix.nativeapp.ui.RwUnitHub.onPick = { spec, teamId ->
            pickUnitToMap(spec.name, teamId)
        }
        com.endpix.nativeapp.ui.RwUnitHub.onPickMod = {
            try { rwModPickLauncher?.launch(arrayOf("*/*")) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.RwTemplateBridge.onOpenTemplate = { id -> openMapTmxTemplate(id) }
        com.endpix.nativeapp.ui.RwTemplateBridge.onExportTemplate = { id ->
            pendingTplTmxExport = id
            tplTmxExportLauncher?.launch(id.removeSuffix(".tmx").removePrefix("m_"))
        }
        com.endpix.nativeapp.ui.RwTemplateBridge.onDeleteTemplate = { id ->
            try { java.io.File(com.endpix.nativeapp.ui.MapTemplateFiles.dir(this), id).delete() } catch (_: Throwable) { }
            com.endpix.nativeapp.ui.RwImport.bump()
        }
        com.endpix.nativeapp.ui.RwTemplateBridge.ensureCachedApk = {
            if (com.endpix.nativeapp.ui.RwImport.apk == null) {
                val legacy = java.io.File(cacheDir, "rw_game.apk")
                val f = com.endpix.nativeapp.ui.GameApkCache.latest(this) ?: legacy
                if (f.isFile && f.length() > 0L) {
                    Thread {
                        try {
                            val list = com.endpix.nativeapp.ui.RwImport.listMaps(f)
                            runOnUiThread {
                                com.endpix.nativeapp.ui.RwImport.apk = f
                                com.endpix.nativeapp.ui.RwImport.choices = list
                                com.endpix.nativeapp.ui.RwImport.bump()
                            }
                        } catch (_: Throwable) { }
                    }.start()
                }
            }
        }
        com.endpix.nativeapp.ui.MapHub.onShapeParamsChanged = { t, fill ->
            if (started) try {
                nativeMapSetShape(t, if (fill) 1 else 0)
            } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.MapInput.objUpdate = { l, id, x, y, w, h, n, t, p ->
            if (started) nativeMapObjectUpdate(l, id, x, y, w, h, n, t, p)
        }
        com.endpix.nativeapp.ui.MapInput.objRemove = { l, id -> if (started) nativeMapObjectRemove(l, id) }
        com.endpix.nativeapp.ui.MapInput.tilePropSet = { id, flags, n, t ->
            if (started) nativeMapTilePropSet(id, flags, n, t)
        }
        com.endpix.nativeapp.ui.MapInput.tilePropGet = { id -> nativeMapTileProp(id) }
        com.endpix.nativeapp.ui.MapInput.tilePropsAll = { nativeMapTilePropsAll() }
        com.endpix.nativeapp.ui.MapInput.applyGrid = { l, ids, autoTile -> if (started) nativeMapApplyGrid(l, ids, autoTile) }
        com.endpix.nativeapp.ui.MapInput.clearTilesByIds = { ids -> if (started) try { nativeMapClearTiles(ids) } catch (_: Throwable) { } }
        com.endpix.nativeapp.ui.MapInput.tilingRepairLayer = { l -> if (started) try { nativeMapTilingRepairLayer(l) } catch (_: Throwable) { } }
        com.endpix.nativeapp.ui.MapInput.appendTiles = { mapAppendTilesLauncher?.launch(arrayOf("image/*")) }
    }

    private fun addTab(w: Int = 0, h: Int = 0): Boolean {
        if (w > 0 && h > 0) {
            val err = canvasLimitError(w, h)
            if (err != null) {
                android.widget.Toast.makeText(this, err, android.widget.Toast.LENGTH_LONG).show()
                return false
            }
        }
        stopRecordingOnTabSwitch()
        if (started) nativeConfirmSel()
        if (started) nativeCancelShapePreview()
        // 单项目模式: 不新建标签, 直接清空并重建当前标签的画布(旧内容/撤销栈被覆盖)
        if (com.endpix.nativeapp.ui.SingleProjectPrefs.on) {
            val id = activeTabState.intValue
            if (started) nativeCancelSel()
            if (started) nativeDropTabHistory(id)
            prefs?.edit()?.remove(tabViewKey(id))?.apply()
            tabsState.value = tabsState.value.map { if (it.id == id) it.copy(name = i18n("画布$id", "Canvas $id", "Kanvas $id", "Холст $id")) else it }
            saveTabPrefs()
            if (started) {
                nativeNewDocument(w, h)
                nativeSetTabHistory(id)           // 替换后的画布从空撤销栈开始
                nativeSaveSnapshotAsync(tabFile(id).absolutePath)   // 不阻塞 UI(空画布快照后台落盘)
                nativeResetView()
                refitTimelineViewSoon()
                val msg = if (w > 0 && h > 0) i18n("已替换当前画布（${w}×${h}）", "Replaced current canvas (${w}×${h})", "Kanvas saat ini diganti (${w}×${h})", "Заменен текущий холст (${w}×${h})") else i18n("已清空当前画布")
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
            }
            if (w > 0 && h > 0) noteTabSize(id, w, h) else noteActiveTabSizeLater(400)
            if (endmcePendingImport) {
                endmcePendingImport = false
                markEndmceBridgeTab(id)
            }
            return true
        }
        if (tabsState.value.size >= 8) {
            endmcePendingImport = false
            android.widget.Toast.makeText(this, i18n("标签栏已达上限(8)"), android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        rememberActiveView()
        saveActiveTab()
        if (started) nativeParkTabHistory()   // 新标签前先把当前标签的撤销栈停放
        val id = (tabsState.value.maxOfOrNull { it.id } ?: 0) + 1
        tabsState.value = tabsState.value + CanvasTab(id, i18n("画布$id", "Canvas $id", "Kanvas $id", "Холст $id"))
        activeTabState.intValue = id
        saveTabPrefs()
        prefs?.edit()?.remove(tabViewKey(id))?.apply()   // 复用过的标签编号不带旧视角
        noteTabCreated(id)
        beginTabUsage(id)
        if (started) {
            nativeNewDocument(w, h)
            nativeSetTabHistory(id)           // 新标签: 空撤销栈
            nativeSaveSnapshotAsync(tabFile(id).absolutePath)   // 不阻塞 UI
            refitTimelineViewSoon()
            if (w > 0 && h > 0) noteTabSize(id, w, h) else noteActiveTabSizeLater(400)
        }
        if (endmcePendingImport) {
            endmcePendingImport = false
            markEndmceBridgeTab(id)
        }
        return true
    }

    // 画布尺寸保护: 超限内容直接拒绝, 不做任何标签/画布破坏性操作
    private fun canvasLimitError(w: Int, h: Int): String? {
        if (w < 1 || h < 1) return i18n("画布尺寸无效")
        if (w > MAX_CANVAS || h > MAX_CANVAS)
            return i18n("画布最大 ${MAX_CANVAS}×${MAX_CANVAS}（当前 ${w}×${h}），已取消加载",
                "Max canvas ${MAX_CANVAS}×${MAX_CANVAS} (current ${w}×${h}); load cancelled", "Kanvas maksimal ${MAX_CANVAS}×${MAX_CANVAS} (saat ini ${w}×${h}); pemuatan dibatalkan", "Макс. холст ${MAX_CANVAS}×${MAX_CANVAS} (текущий ${w}×${h}); загрузка отменена")
        if (w.toLong() * h > MAX_CANVAS.toLong() * MAX_CANVAS)
            return i18n("画布像素过多（${w}×${h}），已取消加载",
                "Too many canvas pixels (${w}×${h}); load cancelled", "Piksel kanvas terlalu banyak (${w}×${h}); pemuatan dibatalkan", "Слишком много пикселей холста (${w}×${h}); загрузка отменена")
        return null
    }
    private fun renameTab(id: Int, name: String) {
        val nm = name.trim().take(12)
        if (nm.isEmpty()) return
        tabsState.value = tabsState.value.map { if (it.id == id) it.copy(name = nm) else it }
        saveTabPrefs()
    }

    // 模板库: 内置 assets/templates/tN.webp + 用户导入 files/templates/u_*.webp
    private fun loadTemplate(id: String) {
        if (!started) return
        try {
            val builtin = id.startsWith("a")
            var name: String
            val bmp: android.graphics.Bitmap?
            if (builtin) {
                val n = id.substring(1).toIntOrNull() ?: 1
                name = i18n("模板$n", "Template $n", "Templat $n", "Шаблон $n")
                bmp = assets.open("templates/t$n.webp").use {
                    android.graphics.BitmapFactory.decodeStream(it)
                }
            } else {
                val f = java.io.File(filesDir, "templates/" + id.removePrefix("u:"))
                name = com.endpix.nativeapp.ui.templateDisplayName(f.name)
                bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath)
            }
            if (bmp == null) {
                android.widget.Toast.makeText(this, i18n("模板载入失败"), android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val w = bmp.width
            val h = bmp.height
            if (w < 1 || h < 1 || w > 32767 || h > 32767) {
                bmp.recycle()
                android.widget.Toast.makeText(this, i18n("模板尺寸超限"), android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val argb = IntArray(w * h)
            bmp.getPixels(argb, 0, w, 0, 0, w, h)
            for (i in argb.indices) {   // ARGB → 原生 ABGR
                val c = argb[i]
                argb[i] = (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
            }
            bmp.recycle()
            // 标签没建成(上限8/尺寸超限)就不要再往当前标签里导入: 否则当前画布会被改名/改尺寸标签, 内容却是空的
            if (!addTab(w, h)) return
            val tid = activeTabState.intValue
            renameTab(tid, name)
            noteTabSize(tid, w, h)
            // 模板是整张画布内容: 直接写当前层, 不经过"浮层+确认"
            // (浮层路径在锁定透明像素/确认时序异常时会整张落空, 表现出来就是同尺寸的空画布)
            nativeImportRegion(0, 0, w, h, argb)
            handler.postDelayed({ saveActiveTab() }, 600)   // 导入落层后补存快照
            android.widget.Toast.makeText(this, i18n("$name 已创建 ${w}×${h}", "$name created ${w}×${h}", "$name dibuat ${w}×${h}", "$name создано ${w}×${h}"),
                android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            android.widget.Toast.makeText(this, i18n("模板载入失败"), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchTemplateImport() {
        templateImportLauncher?.launch(arrayOf("image/*"))
    }

    private fun launchTemplateExport(id: String) {
        pendingTemplateExportId = id
        templateExportLauncher?.launch("template.webp")
    }

    private fun importTemplate(uri: android.net.Uri) {
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException(i18n("读不到文件"))
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                var bmp: android.graphics.Bitmap? = null
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    val opt2 = android.graphics.BitmapFactory.Options().apply {
                        inSampleSize = maxOf(1, maxOf(opts.outWidth, opts.outHeight) / 4096)
                    }
                    bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt2)
                }
                if (bmp == null) {
                    bmp = com.endpix.nativeapp.ui.ExtraImageDecoders.decode(bytes, 4096)
                }
                if (bmp == null) {
                    runOnUiThread {
                        android.widget.Toast.makeText(this, i18n("不是可识别的图片"), android.widget.Toast.LENGTH_SHORT).show()
                    }
                    return@Thread
                }
                val w = bmp.width
                val h = bmp.height
                val dir = java.io.File(filesDir, "templates").apply { mkdirs() }
                val rawName = displayName(uri).substringBeforeLast('.').take(24)
                    .replace(Regex("[\\/:*?\"<>|]"), "_").ifBlank { i18n("模板") }
                val f = java.io.File(dir, "u_${System.currentTimeMillis()}_$rawName.webp")
                f.outputStream().use { out ->
                    val fmt = if (android.os.Build.VERSION.SDK_INT >= 30)
                        android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS
                    else android.graphics.Bitmap.CompressFormat.WEBP
                    bmp.compress(fmt, 100, out)
                }
                bmp.recycle()
                templateRevState.intValue++
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("已导入模板 ${w}×${h}", "Template imported ${w}×${h}", "Templat diimpor ${w}×${h}", "Шаблон импортирован ${w}×${h}"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("导入模板失败: ${e.message}", "Template import failed: ${e.message}", "Impor templat gagal: ${e.message}", "Не удалось импортировать шаблон: ${e.message}"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun exportTemplate(id: String, uri: android.net.Uri) {
        Thread {
            val ok = try {
                val bytes = if (id.startsWith("a"))
                    assets.open("templates/t${id.substring(1)}.webp").use { it.readBytes() }
                else
                    java.io.File(filesDir, "templates/" + id.removePrefix("u:")).readBytes()
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null
            } catch (_: Throwable) { false }
            runOnUiThread {
                android.widget.Toast.makeText(this,
                    if (ok) i18n("模板已导出") else i18n("模板导出失败"),
                    android.widget.Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    // ---- 模板/缓存: 导出模式(保存文件 / 分享到应用) ----
    private fun safeStem(s: String): String = s.map {
        if (it == '/' || it == '\\' || it == ':' || it == '*' || it == '?' ||
            it == '"' || it == '<' || it == '>' || it == '|' || it == '\n' || it == '\r') '_' else it
    }.joinToString("").trim().take(60).ifBlank { "endpix" }

    private fun shareFileToApps(f: java.io.File, mime: String, title: String) {
        if (!f.exists()) {
            android.widget.Toast.makeText(this, i18n("分享文件不存在"), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.fileprovider", f
            )
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = mime
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_SUBJECT, title)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = android.content.ClipData.newUri(contentResolver, title, uri)
            }
            startActivity(android.content.Intent.createChooser(send, i18n("分享到应用")))
        } catch (e: Throwable) {
            android.widget.Toast.makeText(this, i18n("分享失败: ${e.message}", "Share failed: ${e.message}", "Gagal berbagi: ${e.message}", "Не удалось поделиться: ${e.message}"),
                android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareTemplate(id: String) {
        Thread {
            try {
                val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
                val name: String
                val dst: java.io.File
                if (id.startsWith("a")) {
                    name = "模板${id.removePrefix("a")}.webp"
                    dst = java.io.File(dir, name)
                    assets.open("templates/t${id.substring(1)}.webp").use { i ->
                        dst.outputStream().use { o -> i.copyTo(o) }
                    }
                } else {
                    val src = java.io.File(filesDir, "templates/" + id.removePrefix("u:"))
                    name = safeStem(com.endpix.nativeapp.ui.templateDisplayName(src.name)) + ".webp"
                    dst = java.io.File(dir, name)
                    src.inputStream().use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
                }
                runOnUiThread { shareFileToApps(dst, "image/webp", name) }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("分享模板失败: ${e.message}", "Template share failed: ${e.message}", "Gagal berbagi templat: ${e.message}", "Не удалось поделиться шаблоном: ${e.message}"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun launchCacheExport(id: String) {
        val c = com.endpix.nativeapp.ui.loadCacheProjects(this).firstOrNull { it.id == id } ?: return
        pendingCacheExportId = id
        val suffix = when { c.isMap -> ".emap"; c.isReplay -> ".replay"; else -> ".snap" }
        cacheExportLauncher?.launch(safeStem(c.name) + suffix)
    }

    private fun exportCacheFile(id: String, uri: android.net.Uri) {
        Thread {
            val c = com.endpix.nativeapp.ui.loadCacheProjects(this).firstOrNull { it.id == id }
            val ok = try {
                if (c == null) false else c.snap.inputStream().use { i ->
                    contentResolver.openOutputStream(uri)?.use { o -> i.copyTo(o) } != null
                }
            } catch (_: Throwable) { false }
            runOnUiThread {
                android.widget.Toast.makeText(this,
                    if (ok) i18n("缓存文件已导出") else i18n("缓存文件导出失败"),
                    android.widget.Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun shareCache(id: String) {
        val c = com.endpix.nativeapp.ui.loadCacheProjects(this).firstOrNull { it.id == id } ?: return
        Thread {
            try {
                val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
                val suffix = when { c.isMap -> ".emap"; c.isReplay -> ".replay"; else -> ".snap" }
                val name = safeStem(c.name) + suffix
                val dst = java.io.File(dir, name)
                c.snap.inputStream().use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
                runOnUiThread { shareFileToApps(dst, "application/octet-stream", c.name) }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("分享缓存失败: ${e.message}", "Cache share failed: ${e.message}", "Gagal berbagi cache: ${e.message}", "Ошибка общего доступа к кэшу: ${e.message}"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun deleteTemplate(id: String, builtin: Boolean) {
        if (builtin) {
            val cur = prefs?.getStringSet("hiddenTemplates", emptySet()) ?: emptySet()
            prefs?.edit()?.putStringSet("hiddenTemplates", cur + id)?.apply()
        } else {
            java.io.File(filesDir, "templates/" + id.removePrefix("u:")).delete()
        }
        templateRevState.intValue++
    }

    /** 画布 ⚙→导出→导出为模板: 把当前画布合成图存成模板库 u_<millis>_<名称>.webp. */
    private fun saveActiveCanvasAsTemplate() {
        if (!started) return
        val tabId = activeTabState.intValue
        val rawName = tabsState.value.firstOrNull { it.id == tabId }?.name
            ?: i18n("画布$tabId", "Canvas $tabId", "Kanvas $tabId", "Холст $tabId")
        val safe = rawName.take(24).filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == ' ' }
            .trim().ifBlank { i18n("模板", "Template", "Templat", "Шаблон") }
        android.widget.Toast.makeText(this,
            i18n("正在导出为模板…", "Exporting as template…", "Mengekspor sebagai templat…", "Экспорт в качестве шаблона…"),
            android.widget.Toast.LENGTH_SHORT).show()
        Thread {
            var ok = false
            var ow = 0
            var oh = 0
            val tmp = java.io.File(cacheDir, "canvas_template_tmp.png")
            try {
                if (tmp.exists()) tmp.delete()
                nativeExportPng(tmp.absolutePath, 1)
                if (tmp.exists() && tmp.length() > 0) {
                    val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(tmp.absolutePath, opts)
                    if (opts.outWidth > 0 && opts.outHeight > 0) {
                        val maxDim = maxOf(opts.outWidth, opts.outHeight)
                        val o2 = android.graphics.BitmapFactory.Options().apply {
                            inSampleSize = maxOf(1, maxDim / 4096)
                        }
                        val bmp = android.graphics.BitmapFactory.decodeFile(tmp.absolutePath, o2)
                        if (bmp != null) {
                            ow = bmp.width; oh = bmp.height
                            val dir = java.io.File(filesDir, "templates").apply { mkdirs() }
                            val f = java.io.File(dir, "u_${System.currentTimeMillis()}_$safe.webp")
                            f.outputStream().use { out ->
                                val fmt = if (android.os.Build.VERSION.SDK_INT >= 30)
                                    android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS
                                else android.graphics.Bitmap.CompressFormat.WEBP
                                bmp.compress(fmt, 100, out)
                            }
                            bmp.recycle()
                            ok = f.exists() && f.length() > 0
                        }
                    }
                }
            } catch (_: Throwable) { ok = false }
            try { if (tmp.exists()) tmp.delete() } catch (_: Throwable) { }
            runOnUiThread {
                if (ok) {
                    templateRevState.intValue++
                    android.widget.Toast.makeText(this,
                        i18n("已导出为模板：$safe（$ow×$oh）", "Exported as template: $safe ($ow×$oh)", "Diekspor sebagai templat: $safe ($ow×$oh)", "Экспортировано как шаблон: $safe ($ow×$oh)"),
                        android.widget.Toast.LENGTH_LONG).show()
                } else {
                    android.widget.Toast.makeText(this,
                        i18n("导出为模板失败", "Failed to export template", "Gagal mengekspor templat", "Не удалось экспортировать шаблон."),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun tabThumb(id: Int): IntArray? {
        return try {
            val f = java.io.File(tabFile(id).absolutePath + ".thumb")
            if (!f.exists()) return null
            val b = f.readBytes()
            if (b.size < 48 * 48 * 4) return null
            val arr = IntArray(48 * 48)
            java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(arr)
            arr
        } catch (_: Throwable) { null }
    }
    private fun selectTab(id: Int) {
        if (id == activeTabState.intValue) return
        stopRecordingOnTabSwitch()
        rememberActiveView()
        if (started) nativeConfirmSel()
        if (started) nativeCancelShapePreview()   // 未完成形状的预览像素不能存进标签
        saveActiveTab()
        if (started) nativeParkTabHistory()       // 停放当前标签的撤销/重做栈
        activeTabState.intValue = id
        saveTabPrefs()
        beginTabUsage(id)
        if (!started) return
        val f = tabFile(id)
        if (f.exists()) nativeLoadSnapshot(f.absolutePath)
        else { nativeNewDocument(0, 0); nativeSaveSnapshot(f.absolutePath) }
        nativeSetTabHistory(id)                   // 挂回该标签自己的撤销/重做栈
        applyTabView(id)   // 排在 snapshot load 之后: 恢复该标签自己的缩放/平移
        refitTimelineViewSoon()
        noteActiveTabSizeLater(400)
        // 这个标签之前在录: 切回来自动续录, 不清已录帧
        if (recordTabs[id] == true) {
            recordOnState.value = true
            resumeNativeRecording(recordDir(id))
        }
    }
    private fun closeTab(id: Int) {
        if (tabsState.value.size <= 1) {
            android.widget.Toast.makeText(this, i18n("至少保留一个标签"), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (id == endmceBridgeTabId) clearEndmceBridgeTabMark()
        stopRecordingOnTabSwitch()
        val wasActive = id == activeTabState.intValue
        if (wasActive) pauseTabUsage()
        val idx = tabsState.value.indexOfFirst { it.id == id }.coerceAtLeast(0)
        val f = tabFile(id)
        if (f.exists()) f.delete()
        java.io.File(f.absolutePath + ".thumb").delete()
        recordTabs.remove(id)
        try { recordDir(id).deleteRecursively() } catch (_: Throwable) { }
        prefs?.edit()?.remove(tabViewKey(id))?.remove("tabCreated_$id")?.remove("tabUsage_$id")?.apply()
        tabSizesState.remove(id)
        com.endpix.nativeapp.ui.Base64EditHub.removeCanvas(id)
        val rest = tabsState.value.filterNot { it.id == id }
        tabsState.value = rest
        if (!wasActive) { saveTabPrefs(); return }
        val next = rest[idx.coerceIn(0, rest.size - 1)]
        activeTabState.intValue = next.id
        saveTabPrefs()
        beginTabUsage(next.id)
        if (started) {
            nativeCancelSel()
            nativeDropTabHistory(id)   // 关闭的标签: 丢弃它的撤销栈
            val nf = tabFile(next.id)
            if (nf.exists()) nativeLoadSnapshot(nf.absolutePath) else nativeNewDocument(0, 0)
            nativeSetTabHistory(next.id)
            applyTabView(next.id)
        }
    }
    private fun closeActiveTab() = closeTab(activeTabState.intValue)

    // ---- 缓存项目: 完整快照(画布/图层/帧/撤销步骤) 保留到 files/cache_projects ----
    private fun thumbPxToBitmap(px: IntArray, n: Int): android.graphics.Bitmap? = try {
        val argb = IntArray(n * n)
        for (i in 0 until minOf(px.size, argb.size)) {
            val c = px[i]
            val a = (c ushr 24) and 0xFF
            argb[i] = (a shl 24) or (c and 0xFF00FF00.toInt()) or
                ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
        }
        android.graphics.Bitmap.createBitmap(argb, n, n, android.graphics.Bitmap.Config.ARGB_8888)
    } catch (_: Throwable) { null }

    /** 把当前标签完整快照复制进缓存列表; onDone 在主线程回调是否成功. */
    private fun saveActiveTabToCache(onDone: (Boolean) -> Unit) {
        if (!started) { onDone(false); return }
        saveActiveTab()   // 同步等待引擎写完 tab_<id>.snap
        val tabId = activeTabState.intValue
        val tabName = tabsState.value.firstOrNull { it.id == tabId }?.name ?: i18n("画布$tabId", "Canvas $tabId", "Kanvas $tabId", "Холст $tabId")
        val snap = tabFile(tabId)
        if (!snap.exists() || snap.length() < 64) {
            android.widget.Toast.makeText(this, i18n("缓存失败：快照为空"), android.widget.Toast.LENGTH_SHORT).show()
            onDone(false); return
        }
        val dims = try { nativeSnapshotDims(snap.absolutePath) } catch (_: Throwable) { null }
        val w = dims?.getOrNull(0) ?: 0
        val h = dims?.getOrNull(1) ?: 0
        val thumb: android.graphics.Bitmap? = try {
            val mm = nativeMinimapThumb()
            if (mm != null && mm.size >= 192 * 192) thumbPxToBitmap(mm, 192)
            else tabThumb(tabId)?.let { thumbPxToBitmap(it, 48) }
        } catch (_: Throwable) { null }
        Thread {
            var ok = false
            try {
                val dir = java.io.File(filesDir, "cache_projects").apply { mkdirs() }
                val base = "c_" + System.currentTimeMillis()
                snap.inputStream().use { i -> java.io.File(dir, "$base.snap").outputStream().use { o -> i.copyTo(o) } }
                thumb?.let { b ->
                    java.io.File(dir, "$base.webp").outputStream().use { o ->
                        b.compress(android.graphics.Bitmap.CompressFormat.WEBP, 90, o)
                    }
                }
                java.io.File(dir, "$base.meta").writeText(
                    "$tabName\n$w\n$h\n${System.currentTimeMillis()}"
                )
                // 公共下载目录留一份: 卸载/重装后启动时自动恢复缓存列表
                com.endpix.nativeapp.ui.CacheBackup.backup(applicationContext, base)
                ok = true
            } catch (_: Throwable) { ok = false }
            runOnUiThread {
                if (ok) {
                    com.endpix.nativeapp.ui.ProjectCacheHub.bump()
                    android.widget.Toast.makeText(this, i18n("已保留到缓存列表"), android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(this, i18n("缓存失败（空间不足？）"), android.widget.Toast.LENGTH_SHORT).show()
                }
                onDone(ok)
            }
        }.start()
    }

    /** 过程面板「导出到缓存」: 当前录制 → cache_projects/r_<millis>.replay (+webp/meta), 缓存列表单独分区. */
    private fun doCacheReplay() {
        val dir = recordDir()
        val frames = countRecordedFrames(dir)
        if (frames <= 0) {
            android.widget.Toast.makeText(this, i18n("没有录制帧，先开启记录过程并绘制"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val tabName = tabsState.value.firstOrNull { it.id == activeTabState.intValue }?.name ?: i18n("画布")
        val (cw, ch) = currentCanvasDims()
        val thumb: android.graphics.Bitmap? = try {
            val mm = nativeMinimapThumb()
            if (mm != null && mm.size >= 192 * 192) thumbPxToBitmap(mm, 192)
            else tabThumb(activeTabState.intValue)?.let { thumbPxToBitmap(it, 48) }
        } catch (_: Throwable) { null }
        Thread {
            var ok = false
            try {
                val tmp = java.io.File(cacheDir, "endpix_cache_replay.replay")
                val (made, _) = com.endpix.nativeapp.ui.ReplayIO.buildFromRecording(
                    dir, versionName, tmp
                )
                if (made) {
                    val cdir = java.io.File(filesDir, "cache_projects").apply { mkdirs() }
                    val base = "r_" + System.currentTimeMillis()
                    tmp.inputStream().use { i ->
                        java.io.File(cdir, "$base.replay").outputStream().use { o -> i.copyTo(o) }
                    }
                    thumb?.let { b ->
                        java.io.File(cdir, "$base.webp").outputStream().use { o ->
                            b.compress(android.graphics.Bitmap.CompressFormat.WEBP, 90, o)
                        }
                    }
                    // meta: 名称/宽/高/时间/类型(1=回放)/附加信息
                    java.io.File(cdir, "$base.meta").writeText(
                        i18n("${tabName.take(12)} · 回放\n$cw\n$ch\n${System.currentTimeMillis()}\n1\n${frames}帧",
                            "${tabName.take(12)} · Replay\n$cw\n$ch\n${System.currentTimeMillis()}\n1\n${frames} frames", "${tabName.take(12)} · Putar ulang\n$cw\n$ch\n${System.currentTimeMillis()}\n1\n${frames} bingkai", "${tabName.take(12)} · Воспроизведение\n$cw\n$ch\n${System.currentTimeMillis()}\n1\n${frames} кадра")
                    )
                    com.endpix.nativeapp.ui.CacheBackup.backup(applicationContext, base)
                    ok = true
                }
            } catch (_: Throwable) { ok = false }
            runOnUiThread {
                if (ok) {
                    com.endpix.nativeapp.ui.ProjectCacheHub.bump()
                    android.widget.Toast.makeText(this, i18n("已缓存回放，可在缓存列表打开"),
                        android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(this, i18n("回放缓存失败（空间不足？）"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    /** 打开回放缓存: 直接进画布播放器(不新建画布标签). */
    private fun openCachedReplay(cacheId: String) {
        val dir = java.io.File(filesDir, "cache_projects")
        val file = java.io.File(dir, "$cacheId.replay")
        if (!file.exists() || file.length() < 16L) {
            android.widget.Toast.makeText(this, i18n("回放缓存文件不存在"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val name = try {
            java.io.File(dir, "$cacheId.meta").readLines().getOrNull(0)?.ifBlank { null }
        } catch (_: Throwable) { null } ?: i18n("缓存回放")
        Thread {
            val sess = com.endpix.nativeapp.ui.ReplaySession.open(file, name)
            runOnUiThread {
                if (sess != null) {
                    com.endpix.nativeapp.ui.ReplayHub.open(sess)
                    com.endpix.nativeapp.ui.StudioHub.mode = -1
                } else {
                    android.widget.Toast.makeText(this, i18n("回放读取失败"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    /** 缓存列表 → 地图: 已有标签直接切; 孤立 .emap 重建一个地图标签. */
    private fun openMapCache(cacheId: String) {
        val id = cacheId.removePrefix("map_").toIntOrNull() ?: return
        val hub = com.endpix.nativeapp.ui.MapHub
        com.endpix.nativeapp.ui.StudioHub.mode = -1
        if (hub.tab(id) != null) {
            if (hub.visible) mapSelectTab(id) else mapEnter(id)
            return
        }
        if (hub.tabs.size >= 8) {
            android.widget.Toast.makeText(this, i18n("地图标签已达上限(8)"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val c = com.endpix.nativeapp.ui.loadCacheProjects(this)
            .firstOrNull { it.id == cacheId && it.isMap } ?: run {
            android.widget.Toast.makeText(this, i18n("地图缓存文件不存在"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val t = com.endpix.nativeapp.ui.MapTabInfo(
            id, c.name, c.w, c.h,
            c.tileW.coerceIn(4, 256), c.tileH.coerceIn(4, 256),
            System.currentTimeMillis()
        )
        hub.tabs.add(t)
        hub.tileset = null
        hub.tsCols = 0; hub.tsRows = 0
        hub.tilesetBlocks = emptyList()
        mapEnter(id)
    }

    /** 打开缓存项目: 新建标签并载入完整快照(含撤销/重做步骤). */
    private fun openCachedProject(cacheId: String) {
        if (!started) return
        val dir = java.io.File(filesDir, "cache_projects")
        val snap = java.io.File(dir, "$cacheId.snap")
        if (!snap.exists()) {
            android.widget.Toast.makeText(this, i18n("缓存文件不存在"), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (!com.endpix.nativeapp.ui.SingleProjectPrefs.on && tabsState.value.size >= 8) {
            android.widget.Toast.makeText(this, i18n("标签栏已达上限(8)"), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val lines = try { java.io.File(dir, "$cacheId.meta").readLines() } catch (_: Throwable) { emptyList() }
        val name = (lines.getOrNull(0) ?: "").ifBlank { i18n("缓存") }.take(12)
        val dims = try { nativeSnapshotDims(snap.absolutePath) } catch (_: Throwable) { null }
        val cw = dims?.getOrNull(0) ?: lines.getOrNull(1)?.toIntOrNull() ?: 0
        val ch = dims?.getOrNull(1) ?: lines.getOrNull(2)?.toIntOrNull() ?: 0
        if (cw < 1 || ch < 1) {
            android.widget.Toast.makeText(this, i18n("缓存损坏"), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val limit = canvasLimitError(cw, ch)
        if (limit != null) {
            android.widget.Toast.makeText(this, limit, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        // 单项目模式: 直接替换当前标签的画布, 不新增标签
        if (com.endpix.nativeapp.ui.SingleProjectPrefs.on) {
            val tid = activeTabState.intValue
            val dst = tabFile(tid)
            try {
                snap.inputStream().use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
            } catch (_: Throwable) {
                android.widget.Toast.makeText(this, i18n("缓存复制失败"), android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            stopRecordingOnTabSwitch()
            nativeCancelSel()
            nativeCancelShapePreview()
            prefs?.edit()?.remove(tabViewKey(tid))?.apply()
            renameTab(tid, name)
            nativeLoadSnapshot(dst.absolutePath)
            nativeSetTabHistory(tid)
            nativeResetView()
            noteTabSize(tid, cw, ch)
            tabSizesState[tid] = cw to ch
            refitTimelineViewSoon()
            android.widget.Toast.makeText(this, i18n("已替换当前画布「$name」", "Replaced current canvas \"$name\"", "Kanvas saat ini diganti \"$name\"", "Заменен текущий холст \"$name\""), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        stopRecordingOnTabSwitch()
        nativeConfirmSel()
        nativeCancelShapePreview()
        rememberActiveView()
        saveActiveTab()
        nativeParkTabHistory()
        val nid = (tabsState.value.maxOfOrNull { it.id } ?: 0) + 1
        tabsState.value = tabsState.value + CanvasTab(nid, name)
        activeTabState.intValue = nid
        saveTabPrefs()
        prefs?.edit()?.remove(tabViewKey(nid))?.apply()
        noteTabCreated(nid)
        beginTabUsage(nid)
        val dst = tabFile(nid)
        try {
            snap.inputStream().use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
        } catch (_: Throwable) {
            android.widget.Toast.makeText(this, i18n("缓存复制失败"), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        nativeLoadSnapshot(dst.absolutePath)
        nativeSetTabHistory(nid)
        noteTabSize(nid, cw, ch)
        tabSizesState[nid] = cw to ch
        saveTabPrefs()
        refitTimelineViewSoon()
        android.widget.Toast.makeText(this, i18n("已打开缓存「$name」", "Opened cached \"$name\"", "Cache \"$name\" dibuka", "Открыт кэш \"$name\""), android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun deleteMapCache(cacheId: String) {
        val id = cacheId.removePrefix("map_").toIntOrNull() ?: return
        if (com.endpix.nativeapp.ui.MapHub.tabs.any { it.id == id }) {
            mapCloseTab(id)
        }
        try { mapFile(id).delete() } catch (_: Throwable) { }
        try { java.io.File(mapFile(id).absolutePath + ".hist").delete() } catch (_: Throwable) { }
        try { java.io.File(mapFile(id).absolutePath + ".bak").delete() } catch (_: Throwable) { }
        try { mapThumbFile(id).delete() } catch (_: Throwable) { }
        try { mapNameFile(id).delete() } catch (_: Throwable) { }
        try { mapScratchFile(id).delete() } catch (_: Throwable) { }
        try { java.io.File(mapScratchFile(id).absolutePath + ".hist").delete() } catch (_: Throwable) { }
        try { mapAssembleFile(id).delete() } catch (_: Throwable) { }
        try { java.io.File(mapAssembleFile(id).absolutePath + ".hist").delete() } catch (_: Throwable) { }
        deleteAssembleTsFiles(id)
        com.endpix.nativeapp.ui.ProjectCacheHub.bump()
    }

    private fun deleteCacheProject(cacheId: String) {
        if (cacheId.startsWith("map_")) { deleteMapCache(cacheId); return }
        val dir = java.io.File(filesDir, "cache_projects")
        val primary = if (cacheId.startsWith("r_")) ".replay" else ".snap"
        java.io.File(dir, "$cacheId$primary").delete()
        java.io.File(dir, "$cacheId.webp").delete()
        java.io.File(dir, "$cacheId.meta").delete()
        com.endpix.nativeapp.ui.CacheBackup.delete(applicationContext, cacheId)
        com.endpix.nativeapp.ui.ProjectCacheHub.bump()
    }

    private fun setAutoSaveMin(v: Int) {
        autoSaveMin = v
        lastAutoSaveMs = System.currentTimeMillis()
        prefs?.edit()?.putInt("autoSaveMin", v)?.apply()
    }
    // 选图期间 Surface 可能被销毁(引擎释放), 回调先暂存, 引擎起来后再导入
    private var pendingWebpScale = 1
    private val templateRevState = mutableIntStateOf(0)   // 模板库增删后通知界面刷新
    private var pendingTemplateExportId: String? = null
    private var pendingCacheExportId: String? = null
    private var templateImportLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var templateExportLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var cacheExportLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var pendingImportW = 0
    private var pendingImportH = 0
    private var pendingImportPx: IntArray? = null
    // 超过画布的图片先等比缩小到画布内(最近邻, 像素画不糊), 避免被画布边界裁掉
    private fun fitToCanvas(src: android.graphics.Bitmap): android.graphics.Bitmap {
        val (mw, mh) = currentCanvasDims()
        if (src.width <= mw && src.height <= mh) return src
        val sc = minOf(mw.toFloat() / src.width, mh.toFloat() / src.height)
        val nw = maxOf(1, (src.width * sc).toInt())
        val nh = maxOf(1, (src.height * sc).toInt())
        val out = android.graphics.Bitmap.createScaledBitmap(src, nw, nh, false)
        src.recycle()
        return out
    }

    private fun flushPendingImport() {
        val px = pendingImportPx ?: return
        if (!started) return
        val w = pendingImportW
        val h = pendingImportH
        pendingImportPx = null
        try {
            nativeImportImage(w, h, px)
            android.widget.Toast.makeText(this, i18n("已导入 ${w}×${h}", "Imported ${w}×${h}", "Diimpor ${w}×${h}", "Импортировано ${w}×${h}"), android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            pendingImportPx = px; pendingImportW = w; pendingImportH = h
        }
    }

    // ---- 设置菜单: 导出/加载 ----
    private fun copyToUri(src: java.io.File, uri: android.net.Uri): Boolean = try {
        contentResolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } } != null
    } catch (_: Throwable) { false }

    private fun projectFolderLabel(raw: String): String = try {
        val uri = android.net.Uri.parse(raw)
        android.provider.DocumentsContract.getTreeDocumentId(uri)
            .substringAfter(':').ifBlank { i18n("内部存储") }
    } catch (_: Throwable) { i18n("内部存储") }

    private fun projectFolderDocUri(): android.net.Uri? = try {
        val raw = projectFolderUriState.value ?: return null
        val tree = android.net.Uri.parse(raw)
        android.provider.DocumentsContract.buildDocumentUriUsingTree(
            tree, android.provider.DocumentsContract.getTreeDocumentId(tree)
        )
    } catch (_: Throwable) { null }

    private fun withProjectFolder(i: android.content.Intent): android.content.Intent {
        projectFolderDocUri()?.let {
            i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, it)
        }
        return i
    }

    private fun pickProjectExport() {
        val i = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .putExtra(android.content.Intent.EXTRA_TITLE, "endpix_project.snap")
        exportProjectLauncher?.launch(withProjectFolder(i))
    }

    private fun pickLoadProject() {
        val i = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        loadProjectLauncher?.launch(withProjectFolder(i))
    }

    private fun pickLoadFile() {
        val i = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        loadFileLauncher?.launch(withProjectFolder(i))
    }

    private fun pickProjectFolder() {
        projectFolderLauncher?.launch(projectFolderDocUri())
    }

    private fun clearProjectFolder() {
        projectFolderUriState.value = null
        projectFolderLabelState.value = ""
        prefs?.edit()?.remove("projectFolderUri")?.apply()
    }

    private fun doExportPng(uri: android.net.Uri) {
        // 裁剪导出: 直接从「上次裁剪」像素出图(默认范围=裁剪目标), 不走整张画布导出
        val cropScale = com.endpix.nativeapp.ui.CropExportHub.consumeExportScale()
        if (cropScale > 0) {
            val px = com.endpix.nativeapp.ui.CropExportHub.pixels
            val cw = com.endpix.nativeapp.ui.CropExportHub.w
            val ch = com.endpix.nativeapp.ui.CropExportHub.h
            if (px != null && cw > 0 && ch > 0) {
                persistExportWm()
                android.util.Log.i("EndpixCrop", "export cropScale=$cropScale px=${px.size} ${cw}x$ch")
                Thread {
                    var ok = false
                    try {
                        val srcBmp = cropPixelsToBitmap(px, cw, ch, cropScale)
                        android.util.Log.i("EndpixCrop", "bitmap=$srcBmp")
                        // createBitmap/createScaledBitmap 可能返回 immutable, 水印 Canvas 不能改;
                        // 导出水印开启时先复制成可写位图(与 applyExportWmToFile 同坑)。
                        val bmp = if (srcBmp != null && exportWmActive()) {
                            val mut = srcBmp.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                            if (mut != null && mut !== srcBmp) srcBmp.recycle()
                            mut
                        } else srcBmp
                        if (bmp != null) {
                            if (exportWmActive()) bakeExportWatermark(bmp, cropScale)
                            ok = contentResolver.openOutputStream(uri)?.use {
                                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                            } != null
                            android.util.Log.i("EndpixCrop", "compress=$ok size=${bmp.width}x${bmp.height}")
                            bmp.recycle()
                        }
                    } catch (e: Throwable) {
                        android.util.Log.i("EndpixCrop", "err $e")
                        ok = false
                    }
                    val outW = cw * cropScale; val outH = ch * cropScale
                    runOnUiThread {
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            if (ok) i18n("已导出裁剪图 ${outW}×${outH}", "Exported crop ${outW}×${outH}", "Pangkasan diekspor ${outW}×${outH}", "Экспортированная обрезка ${outW}×${outH}") else i18n("裁剪导出失败"),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }.start()
                return
            }
        }
        val mode = com.endpix.nativeapp.ui.ExportHub.mode
        val scale = com.endpix.nativeapp.ui.ExportHub.pendingScale
        persistExportWm()
        android.util.Log.i("EndpixExportWm", "doExportPng active=${exportWmActive()} on=${com.endpix.nativeapp.ui.ExportHub.wmOn} alpha=${com.endpix.nativeapp.ui.ExportHub.wmAlpha}")
        Thread {
            var ok = false
            var detail = ""
            if (mode == 1 || mode == 4) {
                // 精灵图 / 叠层图: 一次生成整张 PNG
                val f = java.io.File(cacheDir, if (mode == 1) "endpix_spritesheet.png" else "endpix_overlay.png")
                if (f.exists()) f.delete()
                // 叠层排列方向以对话框当前状态为准(导出在用户选完保存位置后执行, 期间状态可能被重置)
                if (mode == 4) {
                    try {
                        nativeSetExportOverlayFA(com.endpix.nativeapp.ui.ExportHub.overlayFramesAcross)
                        nativeSetExportOverlayRev(com.endpix.nativeapp.ui.ExportHub.overlayReverse)
                        android.util.Log.i("EndpixDir", "setter ok")
                    } catch (e: Throwable) {
                        android.util.Log.i("EndpixDir", "setter err $e")
                    }
                }
                try { nativeSetExportLoopOnly(com.endpix.nativeapp.ui.ExportHub.loopOnly) } catch (_: Throwable) { }
                android.util.Log.i("EndpixDir",
                    "doExportPng mode=$mode fa=${com.endpix.nativeapp.ui.ExportHub.overlayFramesAcross}")
                val r = try {
                    nativeExportMode(f.absolutePath, if (mode == 1) 2 else 5, scale,
                        com.endpix.nativeapp.ui.ExportHub.cols, com.endpix.nativeapp.ui.ExportHub.delayMs)
                } catch (e: Throwable) { "err ${e.message}" }
                if (r.startsWith("ok") && f.exists()) applyExportWmToFile(f, scale)
                ok = r.startsWith("ok") && f.exists() && copyToUri(f, uri)
                detail = r
            } else {
                val f = java.io.File(cacheDir, "endpix_export.png")
                val r = try { nativeExportPng(f.absolutePath, scale) } catch (e: Throwable) { "err ${e.message}" }
                if (f.exists()) applyExportWmToFile(f, scale)
                ok = f.exists() && copyToUri(f, uri)
                detail = r
            }
            runOnUiThread {
                android.widget.Toast.makeText(
                    this@MainActivity,
                    if (ok) (if (mode == 1) i18n("已导出精灵图") else if (mode == 4) i18n("已导出叠层图") else i18n("已导出 PNG"))
                    else i18n("导出失败: $detail", "Export failed: $detail", "Ekspor gagal: $detail", "Экспорт не удался: $detail"),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    // Base64 导出: 单帧 PNG 字节 → base64 文本(不含 data URI 前缀)
    private fun doExportBase64(uri: android.net.Uri) {
        val cropScale = com.endpix.nativeapp.ui.CropExportHub.consumeExportScale()
        val scale = com.endpix.nativeapp.ui.ExportHub.pendingScale
        persistExportWm()
        Thread {
            var bytes: ByteArray? = null
            var detail = ""
            try {
                if (cropScale > 0) {
                    val px = com.endpix.nativeapp.ui.CropExportHub.pixels
                    val cw = com.endpix.nativeapp.ui.CropExportHub.w
                    val ch = com.endpix.nativeapp.ui.CropExportHub.h
                    if (px != null && cw > 0 && ch > 0) {
                        val src = cropPixelsToBitmap(px, cw, ch, cropScale)
                        val bmp = if (src != null && exportWmActive()) {
                            val mut = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                            if (mut != null && mut !== src) src.recycle()
                            mut
                        } else src
                        if (bmp != null) {
                            if (exportWmActive()) bakeExportWatermark(bmp, cropScale)
                            val bo = java.io.ByteArrayOutputStream()
                            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bo)
                            bmp.recycle()
                            bytes = bo.toByteArray()
                        }
                    }
                } else {
                    val f = java.io.File(cacheDir, "endpix_export.png")
                    if (f.exists()) f.delete()
                    detail = try { nativeExportPng(f.absolutePath, scale) } catch (e: Throwable) { "err ${e.message}" }
                    if (f.exists()) applyExportWmToFile(f, scale)
                    if (f.exists()) bytes = f.readBytes()
                }
            } catch (e: Throwable) {
                detail = "err ${e.message}"
            }
            val b64 = try {
                bytes?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
            } catch (_: Throwable) { null }
            var ok = false
            if (b64 != null) {
                try {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(b64.toByteArray(Charsets.US_ASCII))
                        out.flush()
                    }
                    ok = true
                } catch (e: Throwable) {
                    detail = "err ${e.message}"
                }
            }
            val kb = (b64?.length ?: 0) / 1024.0
            runOnUiThread {
                android.widget.Toast.makeText(
                    this,
                    if (ok) i18n("已导出 Base64（%.1f KB）").format(kb) else i18n("Base64 导出失败: $detail", "Base64 export failed: $detail", "Ekspor Base64 gagal: $detail", "Ошибка экспорта Base64: $detail"),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    // GIF 动画: 原生逐帧编码(每帧 256 色 + LZW)
    private fun doExportGif(uri: android.net.Uri) {
        val scale = com.endpix.nativeapp.ui.ExportHub.pendingScale
        persistExportWm()   // GIF 编码器原生完成, 水印不参与(对话框已注明)
        Thread {
            val f = java.io.File(cacheDir, "endpix.gif")
            if (f.exists()) f.delete()
            val r = try {
                nativeSetExportLoopOnly(com.endpix.nativeapp.ui.ExportHub.loopOnly)
                nativeExportMode(f.absolutePath, 4, scale,
                    com.endpix.nativeapp.ui.ExportHub.cols, com.endpix.nativeapp.ui.ExportHub.delayMs)
            } catch (e: Throwable) { "err ${e.message}" }
            val ok = r.startsWith("ok") && f.exists() && copyToUri(f, uri)
            runOnUiThread {
                android.widget.Toast.makeText(
                    this@MainActivity,
                    if (ok) i18n("已导出 GIF") else i18n("GIF 导出失败: $r", "GIF export failed: $r", "Ekspor GIF gagal: $r", "Ошибка экспорта GIF: $r"),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    // ---- SAM 复古语音(本地合成, 22050Hz 8-bit 单声道) ----
    private fun isHan(c: Char) = c in '一'..'鿿'

    private data class SamSeg(val text: String, val phonetic: Boolean, val tone: Int = 0, val pauseMs: Int = 0)

    // 数字按中文读(1→一/yī), 不再读英文 one; 纯英文句子里保持原样
    private val cnDigit = charArrayOf('零', '一', '二', '三', '四', '五', '六', '七', '八', '九')
    private val cnUnit = arrayOf("", i18n("十"), i18n("百"), i18n("千"))
    private val cnBig = arrayOf("", i18n("万"), i18n("亿"), i18n("万亿"))

    private fun digitVal(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in '０'..'９' -> c - '０'
        else -> -1
    }

    private fun intToHanCn(n0: Long): String {
        if (n0 == 0L) return i18n("零")
        var n = n0
        val neg = n < 0
        if (neg) n = -n
        val groups = ArrayList<Int>()
        while (n > 0) { groups.add((n % 10000L).toInt()); n /= 10000L }
        val sb = StringBuilder()
        var needZero = false
        for (gi in groups.indices.reversed()) {
            val g = groups[gi]
            if (g == 0) { if (sb.isNotEmpty()) needZero = true; continue }
            if (sb.isNotEmpty() && (needZero || g < 1000)) sb.append('零')
            var zero = false
            var started = false
            var p = 1000
            for (ui in 3 downTo 0) {
                val d = (g / p) % 10
                p /= 10
                if (d == 0) { if (started) zero = true; continue }
                if (zero) { sb.append('零'); zero = false }
                sb.append(cnDigit[d])
                sb.append(cnUnit[ui])
                started = true
            }
            sb.append(cnBig[gi])
            needZero = false
        }
        // 10-19 读作 十X, 不是 一十X
        if (sb.length >= 2 && sb[0] == '一' && sb[1] == '十') sb.deleteCharAt(0)
        return (if (neg) i18n("负") else "") + sb.toString()
    }

    private fun chineseNumberRun(digits: String, afterYear: Boolean): String {
        if (digits.isEmpty()) return ""
        // 年份/手机号/前导 0 → 逐位读(二零二六), 其余按数值读(一百二十三)
        if (afterYear || digits.length > 9 || (digits.length > 1 && digits[0] == '0')) {
            val sb = StringBuilder()
            for (c in digits) sb.append(cnDigit[c - '0'])
            return sb.toString()
        }
        val v = digits.toLongOrNull()
        return if (v != null) intToHanCn(v) else digits
    }

    private fun hanifyDigits(raw: String): String {
        val sb = StringBuilder(raw.length + 8)
        var i = 0
        while (i < raw.length) {
            if (digitVal(raw[i]) < 0) { sb.append(raw[i]); i++; continue }
            val st = i
            while (i < raw.length && digitVal(raw[i]) >= 0) i++
            var dec = -1
            if (i + 1 < raw.length && (raw[i] == '.' || raw[i] == '．') && digitVal(raw[i + 1]) >= 0) {
                dec = i; i++
                while (i < raw.length && digitVal(raw[i]) >= 0) i++
            }
            val digitsEnd = i   // 数字结尾(不含 %)
            val percent = i < raw.length && (raw[i] == '%' || raw[i] == '％')
            if (percent) i++
            val intEnd = if (dec >= 0) dec else digitsEnd
            val intDigits = StringBuilder()
            for (k in st until intEnd) intDigits.append(digitVal(raw[k]))
            val afterYear = i < raw.length && raw[i] == '年'
            if (percent) sb.append(i18n("百分之"))
            sb.append(chineseNumberRun(intDigits.toString(), afterYear))
            if (dec >= 0) {
                sb.append('点')
                for (k in dec + 1 until digitsEnd) sb.append(cnDigit[digitVal(raw[k])])
            }
        }
        return sb.toString()
    }

    private fun useChineseDigits(raw: String): Boolean {
        if (raw.any { isHan(it) }) return true
        return raw.none { it in 'a'..'z' || it in 'A'..'Z' }
    }

    // 拼音单音节 → SAM 音素(直接喂 SAM 的 phonetic 模式, 比英文拼写近似准确)
    private fun pinyinToSam(sylRaw: String): String {
        var s = sylRaw.lowercase().replace("ü", "v")
        val whole = mapOf(
            "yi" to "IY", "ya" to "Y AA", "ye" to "Y EH", "yao" to "Y AW", "you" to "Y OW",
            "yan" to "Y EH N", "yin" to "IY N", "yang" to "Y AA NX", "ying" to "IY NX",
            "yong" to "Y UW NX", "yu" to "Y UW", "yue" to "Y UW EH",
            "yuan" to "Y UW EH N", "yun" to "Y UW N", "wu" to "UW", "wa" to "W AA",
            "wo" to "W OW", "wai" to "W AY", "wei" to "W EY", "wan" to "W AA N",
            "wen" to "W AH N", "wang" to "W AA NX", "weng" to "W AH NX",
            "er" to "ER", "e" to "AH", "o" to "OW", "a" to "AA", "ai" to "AY",
            "ei" to "EY", "ao" to "AW", "ou" to "OW", "an" to "AA N",
            "en" to "AH N", "ang" to "AA NX", "eng" to "AH NX"
        )
        whole[s]?.let { return it }
        val inits = listOf("zh", "ch", "sh", "b", "p", "m", "f", "d", "t", "n", "l",
            "g", "k", "h", "j", "q", "x", "r", "z", "c", "s")
        var ini = ""
        for (i in inits) if (s.startsWith(i)) { ini = i; s = s.substring(i.length); break }
        val iniMap = mapOf(
            "b" to "B", "p" to "P", "m" to "M", "f" to "F", "d" to "D", "t" to "T",
            "n" to "N", "l" to "L", "g" to "G", "k" to "K", "h" to "/H",
            "j" to "J", "q" to "CH", "x" to "SH", "zh" to "J", "ch" to "CH",
            "sh" to "SH", "r" to "R", "z" to "Z", "c" to "T S", "s" to "S"
        )
        val finals = mapOf(
            "iang" to "Y AA NX", "iong" to "Y UW NX", "uang" to "W AA NX",
            "ueng" to "W AH NX", "ang" to "AA NX", "eng" to "AH NX",
            "ing" to "IY NX", "ong" to "UW NX", "ian" to "Y EH N",
            "iao" to "Y AW", "uai" to "W AY", "uan" to "W AA N", "ai" to "AY",
            "ei" to "EY", "ao" to "AW", "ou" to "OW", "ia" to "Y AA",
            "ie" to "Y EH", "iu" to "Y OW", "ua" to "W AA", "uo" to "W OW",
            "ui" to "W EY", "ve" to "Y UW EH", "v" to "Y UW", "ue" to "Y UW EH",
            "un" to "W AH N", "vn" to "Y UW N", "an" to "AA N", "en" to "AH N",
            "in" to "IY N", "a" to "AA", "o" to "OW", "e" to "AH", "i" to "IY",
            "u" to "UW"
        )
        var fin = finals[s]
        if (fin == null && s.length > 1 && s.endsWith("r")) {
            // 儿化: nar → AA R
            val base = finals[s.dropLast(1)]
            if (base != null) fin = "$base R"
        }
        if (fin == null) fin = s
        if (s == "i" && ini in listOf("zh", "ch", "sh", "r", "z", "c", "s")) fin = "IH"
        val iniOut = iniMap[ini] ?: ""
        return listOf(iniOut, fin).filter { it.isNotBlank() }.joinToString(" ")
    }

    // NFD 拼音: 分离声调(1-4, 0=轻声)并还原无调拼音(ü→v)
    private fun splitTone(nfd: String): Pair<String, Int> {
        var tone = 0
        val sb = StringBuilder(nfd.length)
        for (c in nfd) {
            when (c) {
                '\u0304' -> tone = 1
                '\u0301' -> tone = 2
                '\u030C' -> tone = 3
                '\u0300' -> tone = 4
                '\u0308' -> if (sb.isNotEmpty() && (sb.last() == 'u' || sb.last() == 'U')) sb.setCharAt(sb.length - 1, 'v')
                else -> if (c.code !in 0x0300..0x036F) sb.append(c)
            }
        }
        return sb.toString() to tone
    }

    // SAM 单次调用输入缓冲 256 字节: 英文长句按词边界切片
    private fun samTextChunks(txt0: String, max: Int = 220): List<String> {
        val txt = txt0.replace('，', ',').replace('。', '.').replace('！', '!')
            .replace('？', '?').replace('、', ',').replace('；', ',')
            .replace('：', ',').replace('（', '(').replace('）', ')')
            .replace('“', '"').replace('”', '"')
        val out = ArrayList<String>()
        var rest = txt.trim()
        while (rest.isNotEmpty()) {
            if (rest.length <= max) { out.add(rest); break }
            var cut = rest.lastIndexOf(' ', max)
            if (cut < max / 3) cut = max
            out.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trimStart()
        }
        return out.filter { it.isNotBlank() }
    }

    // SAM 元音音素表(声调数字要贴在元音后面)
    private val samVowelCodes = setOf(
        "IY", "IH", "EH", "AE", "AA", "AH", "AO", "OH", "UH", "UX", "ER", "AX", "IX",
        "EY", "AY", "OY", "AW", "OW", "UW"
    )

    // 声调数字 1-4 贴到该音节每个元音音素后面(SAM 的 stress 位); 轻声不加数字.
    // 同一音节相邻的元音(üe = Y UW EH)都标同一个数字, 引擎会把它们合成一段曲线.
    private fun samWithTone(ph: String, tone: Int): String {
        if (tone !in 1..4) return ph
        val toks = ph.split(' ').toMutableList()
        var marked = false
        for (idx in toks.indices) {
            if (toks[idx] in samVowelCodes) {
                toks[idx] = toks[idx] + tone.toString()
                marked = true
            }
        }
        return if (marked) toks.joinToString(" ") else ph
    }

    // 把整段文本拆成发音片段: 汉字连续段 → 连续音素流(每个元音带声调数字, 段内不逐字停顿);
    // 英文文本切片 / 标点停顿; 长度不限
    private fun samSegments(raw0: String): List<SamSeg> {
        val raw = if (useChineseDigits(raw0)) hanifyDigits(raw0) else raw0
        val out = ArrayList<SamSeg>()
        val tr = try {
            android.icu.text.Transliterator.getInstance("Han-Latin")
        } catch (e: Throwable) {
            android.util.Log.i("EndpixSam", "pinyin failed: $e")
            null
        }
        val sbNon = StringBuilder()
        val allTones = StringBuilder()
        var sylCount = 0
        fun flushNon() {
            val txt = sbNon.toString()
            sbNon.setLength(0)
            if (txt.isBlank()) return
            if (txt.any { it.isLetterOrDigit() }) {
                for (chunk in samTextChunks(txt)) out.add(SamSeg(chunk, false))
                return
            }
            // 纯标点 → 停顿, 让断句更像中文
            val pause = when {
                txt.any { it in "。！？!?" } -> 320
                txt.any { it in "，、；：,;:" } -> 180
                else -> 0
            }
            if (pause > 0) out.add(SamSeg("", false, 0, pause))
        }
        var i = 0
        while (i < raw.length) {
            if (isHan(raw[i]) && tr != null) {
                flushNon()
                var j = i
                while (j < raw.length && isHan(raw[j])) j++
                val pyNfd = java.text.Normalizer.normalize(
                    tr.transliterate(raw.substring(i, j)), java.text.Normalizer.Form.NFD
                )
                val phrase = ArrayList<String>()
                var phCount = 0
                fun flushPhrase() {
                    if (phrase.isEmpty()) return
                    out.add(SamSeg(phrase.joinToString(" "), true))
                    phrase.clear()
                    phCount = 0
                }
                for (wRaw in pyNfd.split(Regex("\\s+"))) {
                    if (wRaw.isBlank()) continue
                    // 西安 → xī'ān 这类用撇号分音节
                    for (w in wRaw.split('\'', '’')) {
                        if (w.isBlank()) continue
                        val (syl, tone) = splitTone(w)
                        val ph = pinyinToSam(syl)
                        if (ph.isBlank() || !ph.any { it.isLetter() }) continue
                        val toks = ph.count { it == ' ' } + 1
                        // SAM 输出只有 60 个音素槽: 每块控制在 ~30 音素(约 10 个汉字)
                        if (phrase.isNotEmpty() &&
                            (phCount + toks > 30 || phrase.joinToString(" ").length + ph.length > 190)
                        ) {
                            flushPhrase()
                        }
                        phrase.add(samWithTone(ph, tone))
                        phCount += toks
                        allTones.append(tone)
                        sylCount++
                    }
                }
                flushPhrase()
                i = j
            } else {
                sbNon.append(raw[i])
                i++
            }
        }
        flushNon()
        android.util.Log.i("EndpixSam",
            "segs=" + out.size + " chunks=" + out.count { it.phonetic } + " syl=" + sylCount +
                " tones=" + allTones)
        return out
    }

    private fun u8(b: Byte) = b.toInt() and 0xFF
    private fun sil(ms: Int) = ByteArray(22050 * ms / 1000) { 128.toByte() }

    private fun trimSam(pcm: ByteArray, pad: Int = 60): ByteArray {
        var a = 0
        var b = pcm.size - 1
        while (a <= b && kotlin.math.abs(u8(pcm[a]) - 128) <= 2) a++
        while (b >= a && kotlin.math.abs(u8(pcm[b]) - 128) <= 2) b--
        if (b < a) return ByteArray(0)
        return pcm.copyOfRange(maxOf(0, a - pad), minOf(pcm.size, b + pad + 1))
    }

    private fun samSynthesize(raw: String, p0: Int, s: Int, m: Int, t: Int): ByteArray {
        val segs = samSegments(raw)
        val out = java.io.ByteArrayOutputStream()
        // pitch 是声门周期(数值越大音越低); 直接用滑块/预设值, 不做音轨变换.
        val pitchUse = p0
        val speed = s
        fun render(text: String, pitch: Int, phonetic: Boolean, tone: Boolean = false): ByteArray = try {
            nativeSamRender(text, pitch.coerceIn(34, 250), speed, m, t, phonetic, tone)
        } catch (e: Throwable) { ByteArray(0) }

        var lastPhonetic = false
        for (seg in segs) {
            if (seg.pauseMs > 0) { out.write(sil(seg.pauseMs)); lastPhonetic = false; continue }
            if (!seg.phonetic) {
                if (lastPhonetic) out.write(sil(60))
                for (chunk in samTextChunks(seg.text)) {
                    val pcm = trimSam(render(chunk, pitchUse, false))
                    if (pcm.isNotEmpty()) { out.write(pcm); out.write(sil(80)) }
                }
                lastPhonetic = false
                continue
            }
            // 段内是连续音素流, 声调由引擎按元音逐个处理; 两块之间只留很短气口
            if (lastPhonetic) out.write(sil(45))
            val pcm = trimSam(render(seg.text, pitchUse, true, true))
            if (pcm.isNotEmpty()) { out.write(pcm); lastPhonetic = true }
        }
        val pcm = out.toByteArray()
        android.util.Log.i("EndpixSam", "synth pitch=$pitchUse speed=$speed out=${pcm.size}")
        return pcm
    }

    private val samPreviewRunnable = Runnable { startSamPreview() }

    /** 滑动条/预设/音轨变化: 260ms 防抖后合成一小段试听, 不阻塞手动播放/保存. */
    private fun scheduleSamPreview() {
        if (!com.endpix.nativeapp.ui.SamHub.open) return
        handler.removeCallbacks(samPreviewRunnable)
        handler.postDelayed(samPreviewRunnable, 260)
    }

    private fun startSamPreview() {
        val hub = com.endpix.nativeapp.ui.SamHub
        if (!hub.open) return
        if (hub.busy) {
            handler.removeCallbacks(samPreviewRunnable)
            handler.postDelayed(samPreviewRunnable, 180)
            return
        }
        val raw = hub.text.trim()
        if (raw.isEmpty()) return
        val text = if (raw.length > 24) raw.take(24) else raw
        val p = hub.pitch
        val s = hub.speed
        val m = hub.mouth
        val t = hub.throat
        val req = samReq.incrementAndGet()
        samExecutor.execute {
            val pcm = try {
                samSynthesize(text, p, s, m, t)
            } catch (e: Throwable) {
                android.util.Log.i("EndpixSam", "preview failed: $e")
                ByteArray(0)
            }
            if (req != samReq.get()) return@execute
            runOnUiThread {
                if (req != samReq.get() || !hub.open) return@runOnUiThread
                if (pcm.isNotEmpty()) {
                    samLastPcm = pcm
                    playSamPcm(pcm)
                }
            }
        }
    }

    private fun startSamPlay() {
        val hub = com.endpix.nativeapp.ui.SamHub
        if (hub.busy) return
        handler.removeCallbacks(samPreviewRunnable)
        hub.busy = true
        hub.error = ""
        val text = hub.text
        val p = hub.pitch
        val s = hub.speed
        val m = hub.mouth
        val t = hub.throat
        val req = samReq.incrementAndGet()
        samExecutor.execute {
            val pcm = try {
                samSynthesize(text, p, s, m, t)
            } catch (e: Throwable) {
                android.util.Log.i("EndpixSam", "synth failed: $e")
                ByteArray(0)
            }
            if (req != samReq.get()) return@execute
            runOnUiThread {
                if (req != samReq.get()) return@runOnUiThread
                hub.busy = false
                if (pcm.isEmpty()) {
                    hub.error = i18n("合成失败：文本无法转成发音")
                } else {
                    samLastPcm = pcm
                    playSamPcm(pcm)
                }
            }
        }
    }

    /** 保存时总是按当前文本/参数重新合成, 不依赖上次试听/播放结果. */
    private fun startSamSave() {
        val hub = com.endpix.nativeapp.ui.SamHub
        if (hub.busy) return
        if (hub.text.isBlank()) { hub.error = i18n("文本为空"); return }
        handler.removeCallbacks(samPreviewRunnable)
        hub.busy = true
        hub.error = ""
        val text = hub.text
        val p = hub.pitch
        val s = hub.speed
        val m = hub.mouth
        val t = hub.throat
        val format = hub.outFormat
        val req = samReq.incrementAndGet()
        samExecutor.execute {
            val pcm = try {
                samSynthesize(text, p, s, m, t)
            } catch (e: Throwable) {
                android.util.Log.i("EndpixSam", "save synth failed: $e")
                ByteArray(0)
            }
            if (req != samReq.get()) return@execute
            runOnUiThread {
                if (req != samReq.get()) return@runOnUiThread
                hub.busy = false
                if (pcm.isEmpty()) {
                    hub.error = i18n("合成失败：文本无法转成发音")
                    return@runOnUiThread
                }
                samLastPcm = pcm
                try {
                    java.io.File(cacheDir, "sam_voice_pending.wav").writeBytes(samWavBytes(pcm))
                    if (format == "OGG") samOggLauncher?.launch("sam_voice.ogg")
                    else samWavLauncher?.launch("sam_voice.wav")
                } catch (e: Throwable) {
                    hub.error = i18n("保存失败: ${e.message}", "Save failed: ${e.message}", "Gagal menyimpan: ${e.message}", "Не удалось сохранить: ${e.message}")
                }
            }
        }
    }

    private fun stopSamPlay() {
        try { samTrack?.pause(); samTrack?.flush(); samTrack?.release() } catch (_: Throwable) { }
        samTrack = null
        com.endpix.nativeapp.ui.SamHub.playing = false
    }

    private fun playSamPcm(data: ByteArray) {
        stopSamPlay()
        try {
            val sr = 22050
            val track = android.media.AudioTrack.Builder()
                .setAudioAttributes(android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(android.media.AudioFormat.Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_8BIT)
                    .setSampleRate(sr)
                    .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(android.media.AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(data.size).build()
            track.write(data, 0, data.size)
            track.play()
            samTrack = track
            com.endpix.nativeapp.ui.SamHub.playing = true
            Thread {
                val ms = data.size * 1000L / sr + 150
                try { Thread.sleep(ms) } catch (_: Throwable) { }
                runOnUiThread { if (samTrack === track) stopSamPlay() }
            }.start()
        } catch (e: Throwable) {
            com.endpix.nativeapp.ui.SamHub.error = i18n("播放失败: ${e.message}", "Playback failed: ${e.message}", "Pemutaran gagal: ${e.message}", "Не удалось воспроизвести: ${e.message}")
            stopSamPlay()
        }
    }

    private fun samWavBytes(pcm: ByteArray): ByteArray {
        val n = pcm.size
        val out = ByteArray(44 + n)
        fun le32(v: Int, o: Int) {
            out[o] = v.toByte(); out[o + 1] = (v shr 8).toByte()
            out[o + 2] = (v shr 16).toByte(); out[o + 3] = (v shr 24).toByte()
        }
        fun le16(v: Int, o: Int) {
            out[o] = v.toByte(); out[o + 1] = (v shr 8).toByte()
        }
        fun str(s: String, o: Int) { for (i in s.indices) out[o + i] = s[i].code.toByte() }
        str("RIFF", 0); le32(36 + n, 4); str("WAVE", 8)
        str("fmt ", 12); le32(16, 16); le16(1, 20); le16(1, 22)
        le32(22050, 24); le32(22050, 28); le16(1, 32); le16(8, 34)
        str("data", 36); le32(n, 40)
        System.arraycopy(pcm, 0, out, 44, n)
        return out
    }

    // 逐帧导出: 原生写 PNG 到缓存目录, 这里打包成 zip 再交给系统保存
    private fun doExportFrames(uri: android.net.Uri) {
        val scale = com.endpix.nativeapp.ui.ExportHub.pendingScale
        persistExportWm()
        Thread {
            val dir = java.io.File(cacheDir, "endpix_frames")
            dir.deleteRecursively()
            dir.mkdirs()
            val r = try {
                nativeSetExportLoopOnly(com.endpix.nativeapp.ui.ExportHub.loopOnly)
                nativeExportMode(dir.absolutePath, 3, scale,
                    com.endpix.nativeapp.ui.ExportHub.cols, com.endpix.nativeapp.ui.ExportHub.delayMs)
            } catch (e: Throwable) { "err ${e.message}" }
            var ok = false
            if (r.startsWith("ok")) {
                if (exportWmActive()) {
                    dir.listFiles()?.filter { it.isFile && it.name.endsWith(".png") }?.forEach {
                        applyExportWmToFile(it, scale)
                    }
                }
                val zip = java.io.File(cacheDir, "endpix_frames.zip")
                if (zip.exists()) zip.delete()
                try {
                    java.util.zip.ZipOutputStream(zip.outputStream().buffered()).use { zos ->
                        val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: emptyList()
                        for (fi in files) {
                            zos.putNextEntry(java.util.zip.ZipEntry(fi.name))
                            fi.inputStream().use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                    ok = zip.exists() && copyToUri(zip, uri)
                } catch (_: Throwable) { ok = false }
            }
            runOnUiThread {
                android.widget.Toast.makeText(
                    this@MainActivity,
                    if (ok) i18n("已导出逐帧 zip") else i18n("逐帧导出失败: $r", "Frame zip export failed: $r", "Ekspor ZIP bingkai gagal: $r", "Не удалось экспортировать фрейм в формате zip: $r"),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    // 点「导出」时先检查尺寸, 不合格直接提示, 不再打开保存对话框
    private fun startWebpExport(scale: Int) {
        persistExportWm()
        val (curW, curH) = currentCanvasDims()
        val outW = curW.toLong() * scale
        val outH = curH.toLong() * scale
        android.util.Log.i("EndpixLoad", "webp precheck cur=${curW}x${curH} out=${outW}x${outH} scale=$scale")
        if (outW > 16383 || outH > 16383) {
            android.widget.Toast.makeText(this,
                i18n("WebP 上限 16383×16383（当前 ${outW}×${outH}），请改用 PNG 导出",
                    "WebP limit is 16383×16383 (current ${outW}×${outH}); export as PNG instead", "Batas WebP 16383×16383 (saat ini ${outW}×${outH}); ekspor sebagai PNG", "Предел WebP — 16383×16383 (текущий ${outW}×${outH}); вместо этого экспортируйте в PNG"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (outW * outH > 16_000_000L) {
            android.widget.Toast.makeText(this,
                i18n("WebP 需要整张位图，${outW}×${outH} 内存不足，请改用 PNG 导出",
                    "WebP needs a full bitmap; not enough memory for ${outW}×${outH}; export as PNG instead", "WebP memerlukan bitmap utuh; memori tidak cukup untuk ${outW}×${outH}; ekspor sebagai PNG", "WebP требует полного растрового изображения; недостаточно памяти для ${outW}×${outH}; вместо этого экспортируйте в PNG"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        pendingWebpScale = scale
        exportWebpLauncher?.launch("endpix.webp")
    }

    private fun doExportWebp(uri: android.net.Uri) {
        val png = java.io.File(cacheDir, "endpix_export_webp.png")
        val webp = java.io.File(cacheDir, "endpix_export.webp")
        val scale = pendingWebpScale
        // WebP 单文件上限 16383×16383; 更大或像素太多时整张位图放不进手机内存
        val (curW, curH) = currentCanvasDims()
        val outW = curW.toLong() * scale
        val outH = curH.toLong() * scale
        android.util.Log.i("EndpixLoad", "webp export dims cur=${curW}x${curH} out=${outW}x${outH} scale=$scale")
        if (outW > 16383 || outH > 16383) {
            android.widget.Toast.makeText(this,
                i18n("WebP 上限 16383×16383（当前 ${outW}×${outH}），请改用 PNG 导出",
                    "WebP limit is 16383×16383 (current ${outW}×${outH}); export as PNG instead", "Batas WebP 16383×16383 (saat ini ${outW}×${outH}); ekspor sebagai PNG", "Предел WebP — 16383×16383 (текущий ${outW}×${outH}); вместо этого экспортируйте в PNG"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (outW * outH > 16_000_000L) {
            android.widget.Toast.makeText(this,
                i18n("WebP 需要整张位图，${outW}×${outH} 内存不足，请改用 PNG 导出",
                    "WebP needs a full bitmap; not enough memory for ${outW}×${outH}; export as PNG instead", "WebP memerlukan bitmap utuh; memori tidak cukup untuk ${outW}×${outH}; ekspor sebagai PNG", "WebP требует полного растрового изображения; недостаточно памяти для ${outW}×${outH}; вместо этого экспортируйте в PNG"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            val r = try { nativeExportPng(png.absolutePath, scale) } catch (e: Throwable) { "err ${e.message}" }
            var ok = false
            var err = r
            try {
                val src = android.graphics.BitmapFactory.decodeFile(png.absolutePath)
                if (src != null) {
                    val bmp = if (exportWmActive()) {
                        // 解码结果是 immutable, Canvas 不能改
                        val m = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true) ?: src
                        if (m !== src) src.recycle()
                        bakeExportWatermark(m, scale)
                        m
                    } else src
                    webp.outputStream().use { out ->
                        // API30+ 用无损 WebP(像素画不糊且保留透明), 更老系统退化为最高质量有损
                        val fmt = if (android.os.Build.VERSION.SDK_INT >= 30)
                            android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS
                        else android.graphics.Bitmap.CompressFormat.WEBP
                        ok = bmp.compress(fmt, 100, out)
                    }
                    bmp.recycle()
                } else {
                    err = if (r.startsWith("ok")) i18n("导出图解码失败") else r
                }
                ok = ok && webp.exists() && copyToUri(webp, uri)
                android.util.Log.i("EndpixLoad", "webp export r=$r enc=$ok size=${webp.length()} uri=$uri")
            } catch (e: Throwable) {
                err = "err ${e.message}"; ok = false
                android.util.Log.i("EndpixLoad", "webp export threw $e")
            }
            runOnUiThread {
                android.widget.Toast.makeText(
                    this@MainActivity,
                    if (ok) i18n("已导出 WebP") else i18n("WebP 导出失败: $err", "WebP export failed: $err", "Ekspor WebP gagal: $err", "Ошибка экспорта WebP: $err"),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    private fun bakeWatermark(bmp: android.graphics.Bitmap, s: com.endpix.nativeapp.ui.WatermarkSettings, scale: Int, sigIcon: android.graphics.Bitmap? = null, densityPct: Int = 100) {
        val cv = android.graphics.Canvas(bmp)
        val W = bmp.width.toFloat()
        val H = bmp.height.toFloat()
        if (s.wmOn) {
            com.endpix.nativeapp.ui.drawExportWatermarkText(
                cv, W, H,
                s.wmText, s.wmAlpha, (s.wmSize.coerceIn(8, 96) * scale).toFloat(),
                s.wmColor, scale.toFloat(), densityPct = densityPct
            )
        }
        if (s.sigOn) {
            com.endpix.nativeapp.ui.drawSignatureNative(
                cv, s, sigIcon, 0f, 0f, W, H, scale.toFloat(),
                timestamp = com.endpix.nativeapp.ui.currentStamp(),
                stripeBandPx = 6f * resources.displayMetrics.density
            )
        }
    }

    // ---- 导出水印(ExportPngDialog 里开关/文字/透明度; 只改导出文件, 不写回画布/项目) ----
    private fun exportWmActive(): Boolean =
        com.endpix.nativeapp.ui.ExportHub.wmOn &&
        com.endpix.nativeapp.ui.ExportHub.wmAlpha > 0

    private fun persistExportWm() {
        prefs?.edit()
            ?.putBoolean("exportWmOn", com.endpix.nativeapp.ui.ExportHub.wmOn)
            ?.putString("exportWmText", com.endpix.nativeapp.ui.ExportHub.wmText.take(24))
            ?.putInt("exportWmAlpha", com.endpix.nativeapp.ui.ExportHub.wmAlpha.coerceIn(0, 100))
            ?.putInt("exportWmSize", com.endpix.nativeapp.ui.ExportHub.wmSize.coerceIn(8, 96))
            ?.putInt("exportWmDensity", com.endpix.nativeapp.ui.ExportHub.wmDensity.coerceIn(20, 300))
            ?.apply()
    }

    private fun bakeExportWatermark(bmp: android.graphics.Bitmap, scale: Int) {
        val base = watermarkState.value
        val text = com.endpix.nativeapp.ui.ExportHub.wmText.ifBlank {
            base.wmText.ifBlank { "Endpix" }
        }
        bakeWatermark(
            bmp,
            base.copy(
                wmOn = true, sigOn = false, wmText = text,
                wmAlpha = com.endpix.nativeapp.ui.ExportHub.wmAlpha.coerceIn(0, 100),
                wmSize = com.endpix.nativeapp.ui.ExportHub.wmSize.coerceIn(8, 96)
            ),
            scale.coerceAtLeast(1),
            null,
            densityPct = com.endpix.nativeapp.ui.ExportHub.wmDensity
        )
    }

    /** 给导出的 PNG 文件加水印(就地重写); 太大/失败返回 false, 不影响原导出. */
    private fun applyExportWmToFile(f: java.io.File, scale: Int): Boolean {
        if (!exportWmActive()) return true
        return try {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.absolutePath, o)
            android.util.Log.i("EndpixExportWm", "file=$f bounds=${o.outWidth}x${o.outHeight} scale=$scale alpha=${com.endpix.nativeapp.ui.ExportHub.wmAlpha} text=${com.endpix.nativeapp.ui.ExportHub.wmText}")
            if (o.outWidth <= 0 || o.outHeight <= 0 ||
                o.outWidth.toLong() * o.outHeight > 24_000_000L) return false
            val src = android.graphics.BitmapFactory.decodeFile(f.absolutePath) ?: return false
            // decodeFile 出来的是 immutable, Canvas 不能改; 复制成可写位图
            val bmp = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true) ?: src
            if (bmp !== src) src.recycle()
            bakeExportWatermark(bmp, scale)
            f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            android.util.Log.i("EndpixExportWm", "baked bytes=${f.length()}")
            true
        } catch (e: Throwable) {
            android.util.Log.i("EndpixExportWm", "err $e")
            false
        }
    }

    // ---- 裁剪目标: 上次裁剪像素 -> 导出 / 新标签 ----
    private fun lastCutData(): Triple<Int, Int, IntArray>? {
        val a = try { nativeLastCutPixels() } catch (_: Throwable) { null } ?: return null
        if (a.size < 3) return null
        val w = a[0]; val h = a[1]
        if (w <= 0 || h <= 0 || a.size.toLong() < 2L + w.toLong() * h) return null
        val px = IntArray(w * h)
        System.arraycopy(a, 2, px, 0, w * h)
        return Triple(w, h, px)
    }

    private fun cropThumb(px: IntArray, w: Int, h: Int): IntArray {
        val n = 64
        val out = IntArray(n * n)
        for (y in 0 until n) {
            val sy = (y.toLong() * h / n).toInt().coerceIn(0, h - 1)
            for (x in 0 until n) {
                val sx = (x.toLong() * w / n).toInt().coerceIn(0, w - 1)
                out[y * n + x] = px[sy * w + sx]
            }
        }
        return out
    }

    private fun requestCropExport() {
        val d = lastCutData()
        if (d == null) {
            android.widget.Toast.makeText(this, i18n("裁剪目标为空（先框选并点「裁剪」）"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        com.endpix.nativeapp.ui.CropExportHub.w = d.first
        com.endpix.nativeapp.ui.CropExportHub.h = d.second
        com.endpix.nativeapp.ui.CropExportHub.pixels = d.third
        com.endpix.nativeapp.ui.CropExportHub.thumb = cropThumb(d.third, d.first, d.second)
        com.endpix.nativeapp.ui.CropExportHub.exportOpen = true
    }

    private fun openCropAsNewTab() {
        val d = lastCutData()
        if (d == null) {
            android.widget.Toast.makeText(this, i18n("裁剪目标为空（先框选并点「裁剪」）"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val (w, h, px) = d
        if (w > MAX_CANVAS || h > MAX_CANVAS || w.toLong() * h > 16_000_000L) {
            android.widget.Toast.makeText(this, i18n("裁剪内容过大（${w}×${h}），已取消", "Crop too large (${w}×${h}); cancelled", "Pangkasan terlalu besar (${w}×${h}); dibatalkan", "Слишком большая обрезка (${w}×${h}); отменен"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (!addTab(w, h)) return
        val id = activeTabState.intValue
        nativeImportRegion(0, 0, w, h, px)
        renameTab(id, i18n("裁剪${w}×${h}", "Crop ${w}×${h}", "Pangkas ${w}×${h}", "Обрезать ${w}×${h}").take(12))
        noteTabSize(id, w, h)
        handler.postDelayed({ saveActiveTab() }, 400)
        android.widget.Toast.makeText(this, i18n("已在新标签打开裁剪内容 ${w}×${h}", "Opened crop ${w}×${h} in a new tab", "Pangkasan ${w}×${h} dibuka di tab baru", "Открыл кадрирование ${w}×${h} в новой вкладке."),
            android.widget.Toast.LENGTH_SHORT).show()
    }

    /** 裁剪像素(预乘 ABGR) -> 可写 Bitmap(ARGB straight), 按倍率最近邻放大. */
    private fun cropPixelsToBitmap(px: IntArray, w: Int, h: Int, scale: Int): android.graphics.Bitmap? {
        if (w <= 0 || h <= 0 || px.size < w * h) return null
        val argb = IntArray(w * h)
        for (i in 0 until w * h) {
            val c = px[i]
            val a = (c ushr 24) and 255
            if (a == 0) { argb[i] = 0; continue }
            val r = (((c and 255) * 255 + a / 2) / a).coerceAtMost(255)
            val g = ((((c ushr 8) and 255) * 255 + a / 2) / a).coerceAtMost(255)
            val b = ((((c ushr 16) and 255) * 255 + a / 2) / a).coerceAtMost(255)
            argb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        var bmp = try {
            android.graphics.Bitmap.createBitmap(argb, w, h, android.graphics.Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) { return null }
        if (scale > 1) {
            val sc = try {
                android.graphics.Bitmap.createScaledBitmap(bmp, w * scale, h * scale, false)
            } catch (_: Throwable) { null }
            if (sc != null) { bmp.recycle(); bmp = sc }
        }
        return bmp
    }

    private fun doExportPsd(uri: android.net.Uri) {
        val f = java.io.File(cacheDir, "endpix_export.psd")
        Thread {
            val r = try { nativeExportPsd(f.absolutePath) } catch (e: Throwable) { "err ${e.message}" }
            val ok = r.startsWith("ok") && f.exists() && copyToUri(f, uri)
            runOnUiThread {
                android.widget.Toast.makeText(
                    this@MainActivity,
                    if (ok) i18n("已导出 PSD") else i18n("PSD 导出失败: $r", "PSD export failed: $r", "Ekspor PSD gagal: $r", "Ошибка экспорта PSD: $r"),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    // 预览当前录制: 后台把 files/timelapse 打成临时 .replay, 直接进画布回放(不必先导出)
    private fun doPreviewRecording() {
        Thread {
            val dir = recordDir()
            val tmp = java.io.File(cacheDir, "endpix_preview.replay")
            val (made, msg) = com.endpix.nativeapp.ui.ReplayIO.buildFromRecording(dir, versionName, tmp)
            if (!made) {
                runOnUiThread {
                    android.widget.Toast.makeText(this@MainActivity, msg,
                        android.widget.Toast.LENGTH_LONG).show()
                }
                return@Thread
            }
            val sess = com.endpix.nativeapp.ui.ReplaySession.open(tmp, i18n("预览 · 当前录制"))
            runOnUiThread {
                if (sess != null) com.endpix.nativeapp.ui.ReplayHub.open(sess)
                else android.widget.Toast.makeText(this@MainActivity, i18n("回放预览读取失败"),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun doExportReplay() {
        Thread {
            val dir = recordDir()
            val tmp = java.io.File(cacheDir, "endpix_export.replay")
            val (made, msg) = com.endpix.nativeapp.ui.ReplayIO.buildFromRecording(
                dir, versionName, tmp
            )
            if (!made) {
                runOnUiThread {
                    android.widget.Toast.makeText(this@MainActivity, msg, android.widget.Toast.LENGTH_LONG).show()
                }
                return@Thread
            }
            val name = "endpix_process_" +
                java.text.SimpleDateFormat("MMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".replay"
            var where = i18n("下载/$name", "Downloads/$name", "Unduhan/$name", "Загрузки/$name")
            var ok = false
            try {
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                        // text/plain 让系统文件选择器可见; 内容仍是 EPREPLAY
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                            android.os.Environment.DIRECTORY_DOWNLOADS)
                        put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                    )
                    if (uri != null) {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            tmp.inputStream().use { it.copyTo(out) }
                        }
                        values.clear()
                        values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                        contentResolver.update(uri, values, null, null)
                        ok = true
                    }
                }
            } catch (_: Throwable) { }
            if (!ok) {
                try {
                    val pub = java.io.File(
                        android.os.Environment.getExternalStoragePublicDirectory(
                            android.os.Environment.DIRECTORY_DOWNLOADS), name
                    )
                    tmp.copyTo(pub, overwrite = true)
                    where = pub.absolutePath
                    ok = true
                } catch (_: Throwable) { }
            }
            runOnUiThread {
                android.widget.Toast.makeText(
                    this@MainActivity,
                    if (ok) i18n("回放已保存到 $where", "Replay saved to $where", "Putar ulang disimpan ke $where", "Запись сохранена в $where.") else i18n("回放保存失败"),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }

    private fun doExportProject(uri: android.net.Uri) {
        saveActiveTab()
        val f = activeTabFile()
        Thread {
            val ok = f.exists() && copyToUri(f, uri)
            runOnUiThread {
                android.widget.Toast.makeText(
                    this@MainActivity,
                    if (ok) i18n("项目已导出") else i18n("项目导出失败"),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    private fun noteRecent(uri: android.net.Uri, folder: Boolean, nameOverride: String = "") {
        try {
            try {
                contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Throwable) { }
            val name = nameOverride.ifBlank {
                if (folder) {
                    try {
                        android.provider.DocumentsContract.getTreeDocumentId(uri)
                            .substringAfterLast(':').ifBlank { displayName(uri) }
                    } catch (_: Throwable) { displayName(uri) }
                } else displayName(uri)
            }
            com.endpix.nativeapp.ui.MapHub.addRecentLoad(name, uri.toString(), folder)
        } catch (_: Throwable) { }
    }

    private fun displayName(uri: android.net.Uri): String {
        var name = uri.lastPathSegment ?: "file"
        try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (_: Throwable) { }
        return name
    }

    // 地图编辑器: 从 .txt 读 base64 图片文本(便于从电脑/网页导入)
    private fun loadMapBase64File(uri: android.net.Uri) {
        val name = displayName(uri)
        Thread {
            val txt = try {
                contentResolver.openInputStream(uri)?.use { ins ->
                    // 上限 64MB 字符, 防止误选超大文件
                    val buf = java.io.ByteArrayOutputStream()
                    val tmp = ByteArray(1 shl 16)
                    var total = 0L
                    while (true) {
                        val r = ins.read(tmp)
                        if (r <= 0) break
                        total += r
                        if (total > 64L * 1024 * 1024) throw IllegalStateException(i18n("文件过大"))
                        buf.write(tmp, 0, r)
                    }
                    buf.toString("UTF-8")
                } ?: ""
            } catch (e: Throwable) {
                ""
            }
            runOnUiThread {
                if (txt.isBlank()) {
                    android.widget.Toast.makeText(this, i18n("读取失败: $name", "Read failed: $name", "Gagal membaca: $name", "Не удалось прочитать: $name"),
                        android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    com.endpix.nativeapp.ui.MapHub.base64Text = txt.trim()
                    android.widget.Toast.makeText(this, i18n("已读取 ${txt.length} 字符", "Read ${txt.length} characters", "Terbaca ${txt.length} karakter", "Прочитать символы ${txt.length}"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    // 地图地块集来源: 画布当前画面 / 画布框选上次裁剪
    private fun importMapTilesetFromCanvas() {
        if (!canvasLoadedInEngine) {
            android.widget.Toast.makeText(this,
                i18n("画布尚未载入，请先切换到画布标签再试",
                    "Canvas is not loaded; switch to a canvas tab and try again",
                    "Kanvas belum dimuat; pindah ke tab kanvas lalu coba lagi", "Холст не загружен; переключитесь на вкладку холста и повторите попытку"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val hub = com.endpix.nativeapp.ui.MapHub
        android.widget.Toast.makeText(this,
            i18n("正在读取画布…", "Reading canvas…", "Membaca kanvas…", "Читаем холст…"),
            android.widget.Toast.LENGTH_SHORT).show()
        Thread {
            val tmp = java.io.File(cacheDir, "map_tileset_from_canvas.png")
            var bmp: android.graphics.Bitmap? = null
            var err = ""
            try {
                if (tmp.exists()) tmp.delete()
                val r = try { nativeExportPng(tmp.absolutePath, 1) } catch (e: Throwable) { "err ${e.message}" }
                if (tmp.exists() && tmp.length() > 0) {
                    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(tmp.absolutePath, o)
                    if (o.outWidth <= 0 || o.outHeight <= 0) {
                        err = i18n("尺寸无效")
                    } else if (o.outWidth.toLong() * o.outHeight > 64_000_000L) {
                        err = i18n("图像过大（${o.outWidth}×${o.outHeight}）", "Image too large (${o.outWidth}×${o.outHeight})", "Gambar terlalu besar (${o.outWidth}×${o.outHeight})", "Изображение слишком большое (${o.outWidth}×${o.outHeight})")
                    } else {
                        bmp = android.graphics.BitmapFactory.decodeFile(tmp.absolutePath)
                        if (bmp == null) err = i18n("解码失败")
                    }
                } else {
                    err = r
                }
            } catch (e: Throwable) {
                err = e.message ?: "err"
            }
            try { if (tmp.exists()) tmp.delete() } catch (_: Throwable) { }
            val out = bmp
            runOnUiThread {
                if (out != null && out.width > 0 && out.height > 0) {
                    hub.tilesetImportReplace = false
                    hub.pendingTilesetName = i18n("画布", "Canvas", "Kanvas", "Холст")
                    hub.pendingTileset = out
                    hub.showBase64 = false
                    hub.showTileset = true
                } else {
                    android.widget.Toast.makeText(this,
                        i18n("读取画布失败：$err", "Failed to read canvas: $err", "Gagal membaca kanvas: $err", "Не удалось прочитать холст: $err"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    // 上次裁剪 -> 生成 PNG base64 文本填进 Base64 输入框（用户再点「解码并载入」）
    private fun importMapTilesetFromLastCut() {
        val d = lastCutData()
        if (d == null) {
            android.widget.Toast.makeText(this,
                i18n("没有上次裁剪（先在画布框选并裁剪）",
                    "No last crop (select and crop on a canvas first)",
                    "Belum ada pangkasan terakhir (pilih dan pangkas di kanvas dulu)", "Без последней обрезки (сначала выберите и обрежьте холст)"),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val (w, h, px) = d
        val hub = com.endpix.nativeapp.ui.MapHub
        Thread {
            var b64: String? = null
            var dims = ""
            try {
                val bmp = cropPixelsToBitmap(px, w, h, 1)
                if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                    dims = "${bmp.width}×${bmp.height}"
                    val bos = java.io.ByteArrayOutputStream()
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                    b64 = android.util.Base64.encodeToString(
                        bos.toByteArray(), android.util.Base64.NO_WRAP
                    )
                    bmp.recycle()
                }
            } catch (_: Throwable) { }
            val out = b64
            runOnUiThread {
                if (out != null) {
                    hub.base64Text = out
                    hub.tilesetImportReplace = false
                    hub.showBase64 = true
                    android.widget.Toast.makeText(this,
                        i18n("已生成上次裁剪 Base64（$dims，${out.length} 字符）",
                            "Generated last-crop Base64 ($dims, ${out.length} chars)",
                            "Base64 pangkasan terakhir dibuat ($dims, ${out.length} karakter)", "Сгенерировано последнее кадрирование Base64 (символы $dims, ${out.length})"),
                        android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(this,
                        i18n("读取上次裁剪失败", "Failed to read last crop", "Gagal membaca pangkasan terakhir", "Не удалось прочитать последнюю обрезку."),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun browserChooserMimes(accept: List<String>): Array<String> {
        val out = ArrayList<String>()
        for (raw in accept) {
            for (part in raw.split(',')) {
                val a = part.trim().lowercase(java.util.Locale.ROOT)
                if (a.isEmpty()) continue
                if (a.contains('/')) { out.add(a); continue }
                if (a.startsWith(".")) {
                    val ext = a.substring(1)
                    val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                    if (!mime.isNullOrBlank()) out.add(mime)
                }
            }
        }
        if (out.isEmpty()) return arrayOf("*/*")
        return out.distinct().toTypedArray()
    }

    private fun isSnapFile(f: java.io.File): Boolean = try {
        f.inputStream().use { ins ->
            val h = ByteArray(4)
            ins.read(h) == 4 &&
                ((h[0] == 'X'.code.toByte() && h[1] == 'P'.code.toByte() &&
                    h[2] == 'N'.code.toByte() && h[3] == 'S'.code.toByte()) ||
                 (h[0] == 'P'.code.toByte() && h[1] == 'N'.code.toByte() &&
                    h[2] == 'S'.code.toByte() && h[3] == '2'.code.toByte()))
        }
    } catch (_: Throwable) { false }

    private fun decodeImageDownsampled(uri: android.net.Uri, maxDim: Int = 4096): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try { contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) } }
        catch (_: Throwable) { return null }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDim) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        return try {
            contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: Throwable) { null }
    }

    private fun setReferenceImageFromUri(uri: android.net.Uri) {
        Thread {
            val bmp = decodeImageDownsampled(uri, 1024)
            if (bmp != null) {
                runOnUiThread { applyReferenceBitmap(bmp) }
            } else {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("参考图读取失败"), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    /** 浏览器长按图片「替换当前参考图」也走这里. */
    private fun applyReferenceBitmap(bmp: android.graphics.Bitmap) {
        try {
            java.io.File(filesDir, "ref_image.png").outputStream().use {
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        } catch (_: Throwable) { }
        refBitmapState.value = bmp
        refOnState.value = true
        prefs?.edit()?.putBoolean("uiRefOn", true)?.apply()
        android.widget.Toast.makeText(this, i18n("已设为参考图"), android.widget.Toast.LENGTH_SHORT).show()
    }

    /** 背景板: 解图 → 上传原生纹理 → 默认适应画布并居中. */
    private fun setBackgroundPlateFromUri(map: Boolean, uri: android.net.Uri) {
        Thread {
            val bmp = decodeImageDownsampled(uri, 2048)
            if (bmp == null) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("背景图读取失败"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
                return@Thread
            }
            val w = bmp.width
            val h = bmp.height
            val argb = IntArray(w * h)
            bmp.getPixels(argb, 0, w, 0, 0, w, h)
            runOnUiThread {
                val s = com.endpix.nativeapp.ui.BackgroundPlateHub.state(map)
                s.bitmap = bmp
                s.on = true
                val cw = com.endpix.nativeapp.ui.BackgroundPlateHub.contentW.toFloat().coerceAtLeast(1f)
                val ch = com.endpix.nativeapp.ui.BackgroundPlateHub.contentH.toFloat().coerceAtLeast(1f)
                s.scale = minOf(cw / w, ch / h).coerceIn(0.05f, 8f)
                s.offX = 0f
                s.offY = 0f
                Thread {
                    try { nativeBgSetImage(map, w, h, argb) } catch (_: Throwable) { }
                    runOnUiThread { applyBackgroundPlate(map) }
                }.start()
            }
        }.start()
    }

    /** 把背景板状态算成画布坐标矩形并通知原生. */
    private fun applyBackgroundPlate(map: Boolean) {
        val s = com.endpix.nativeapp.ui.BackgroundPlateHub.state(map)
        val bmp = s.bitmap
        if (bmp == null) {
            try { nativeBgSetParams(map, false, 0f, 0f, 0f, 0f, 0f) } catch (_: Throwable) { }
            return
        }
        val cw = com.endpix.nativeapp.ui.BackgroundPlateHub.contentW.toFloat().coerceAtLeast(1f)
        val ch = com.endpix.nativeapp.ui.BackgroundPlateHub.contentH.toFloat().coerceAtLeast(1f)
        val w = bmp.width * s.scale
        val h = bmp.height * s.scale
        val x = (cw - w) * 0.5f + s.offX
        val y = (ch - h) * 0.5f + s.offY
        try { nativeBgSetParams(map, s.on, x, y, w, h, s.opacity) } catch (_: Throwable) { }
    }

    private fun applyBackgroundPlates() {
        applyBackgroundPlate(false)
        applyBackgroundPlate(true)
    }

    private fun setSigIconFromUri(uri: android.net.Uri) {        Thread {
            val bmp = decodeImageDownsampled(uri, 512)
            if (bmp != null) {
                val f = java.io.File(filesDir, "sig_icon.png")
                try {
                    f.outputStream().use {
                        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                } catch (_: Throwable) { }
                runOnUiThread {
                    sigIconBitmapState.value = bmp
                    saveWatermark(watermarkState.value.copy(sigIconPath = f.absolutePath))
                    android.widget.Toast.makeText(this, i18n("已设置签名图标"), android.widget.Toast.LENGTH_SHORT).show()
                }
            } else {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("图标读取失败"), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun clearSigIcon() {
        java.io.File(filesDir, "sig_icon.png").delete()
        sigIconBitmapState.value = null
        saveWatermark(watermarkState.value.copy(sigIconPath = ""))
        android.widget.Toast.makeText(this, i18n("已恢复内置品牌图标"), android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun loadSavedSigIcon() {
        val f = java.io.File(filesDir, "sig_icon.png")
        if (!f.exists()) return
        Thread {
            val bmp = try { android.graphics.BitmapFactory.decodeFile(f.absolutePath) } catch (_: Throwable) { null }
            if (bmp != null) runOnUiThread { sigIconBitmapState.value = bmp }
        }.start()
    }

    private fun loadSavedReferenceImage() {
        val f = java.io.File(filesDir, "ref_image.png")
        if (!f.exists()) return
        Thread {
            val bmp = try { android.graphics.BitmapFactory.decodeFile(f.absolutePath) } catch (_: Throwable) { null }
            if (bmp != null) runOnUiThread { refBitmapState.value = bmp }
        }.start()
    }

    // ---- 横屏额外图片(可缩放/旋转/拖动): 独立文件, 不覆盖竖屏参考图 ----
    private fun setLandscapeImageFromUri(uri: android.net.Uri) {
        Thread {
            val bmp = decodeImageDownsampled(uri, 2048)
            if (bmp != null) {
                try {
                    java.io.File(filesDir, "landscape_image.png").outputStream().use { o ->
                        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o)
                    }
                } catch (_: Throwable) { }
                val img = bmp.asImageBitmap()
                runOnUiThread {
                    com.endpix.nativeapp.ui.LandscapeRefHub.setBitmap(img, true)
                    android.widget.Toast.makeText(this,
                        i18n("已放置横屏图片：单指拖动，双指缩放/旋转"), android.widget.Toast.LENGTH_SHORT).show()
                }
            } else {
                runOnUiThread {
                    android.widget.Toast.makeText(this, i18n("图片读取失败"), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun loadSavedLandscapeImage() {
        val f = java.io.File(filesDir, "landscape_image.png")
        if (!f.exists()) {
            com.endpix.nativeapp.ui.LandscapeRefHub.visible = false
            return
        }
        Thread {
            val bmp = try { android.graphics.BitmapFactory.decodeFile(f.absolutePath) } catch (_: Throwable) { null }
            if (bmp != null) runOnUiThread {
                com.endpix.nativeapp.ui.LandscapeRefHub.bitmap = bmp.asImageBitmap()
            } else runOnUiThread { com.endpix.nativeapp.ui.LandscapeRefHub.visible = false }
        }.start()
    }

    // 时间轴专注模式: 画布缩放到时间轴上方剩余区域(旧 AnimateViewStateFree)
    private fun fitCanvasAboveTimeline(): Boolean {
        try {
            // 直接用引擎当前画布尺寸(比等 stats 轮询更可靠, 刚打开/刚启动时也不会漏 fit)
            var cw = 0f
            var ch = 0f
            try {
                val cs = nativeCanvasSize()
                if (cs != null && cs.size >= 2) {
                    cw = cs[0].toFloat(); ch = cs[1].toFloat()
                }
            } catch (_: Throwable) { }
            if (cw < 1f || ch < 1f) {
                val m = Regex("""(\d+)x(\d+)""").find(statsState.value) ?: return false
                cw = m.groupValues[1].toFloat()
                ch = m.groupValues[2].toFloat()
            }
            if (cw < 1f || ch < 1f) return false
            val dm = resources.displayMetrics
            val density = dm.density * (uiScalePctState.intValue / 100f)
            val panelPx = com.endpix.nativeapp.ui.TimelineHub.panelHDp * density
            // 顶到性能栏下沿(挖孔圆心 + 信息板半高 + 留白), 底到时间轴上沿
            val cut = window?.decorView?.rootWindowInsets?.displayCutout
            val cutRect = cut?.boundingRects?.maxByOrNull { it.width() * it.height() }
            val camCenterY = if (cutRect != null && cutRect.height() > 0)
                cutRect.top + cutRect.height() * 0.66f
            else 59f * dm.density
            val infoH = 23f * density
            val topInset = (camCenterY + infoH * 0.5f + 8f * density)
                .coerceAtLeast(36f * density)
            val panelTop = (dm.heightPixels - panelPx).coerceAtLeast(topInset + 120f)
            val availH = (panelTop - topInset - 6f * density).coerceAtLeast(120f)
            val availW = (dm.widthPixels - 12f * density).coerceAtLeast(120f)
            val z = minOf(availW / cw, availH / ch).coerceIn(0.02f, 64f)
            val areaCenterY = (topInset + panelTop) * 0.5f
            val px = cw * 0.5f - dm.widthPixels * 0.5f / z
            val py = ch * 0.5f - areaCenterY / z
            nativeAnimateViewState(z, px, py)
            return true
        } catch (_: Throwable) { return false }
    }

    // 时间轴开着时, 换标签/启动恢复/新建画布后都要重新把画布摆到"性能栏下-时间轴上"的中心
    // (这些路径恢复的是标签自己的全屏视角, 不重摆会伸到时间轴背景下面)
    private fun refitTimelineViewSoon() {
        if (!timelineOpenState.value || !started) return
        surfaceView.postDelayed({ refitTimelineView(3) }, 120)
    }

    private fun refitTimelineView(retries: Int) {
        if (!timelineOpenState.value || !started) return
        if (!fitCanvasAboveTimeline() && retries > 0) {
            surfaceView.postDelayed({ refitTimelineView(retries - 1) }, 350)
        }
    }

    private fun minimapNavigateToCanvas(cx: Float, cy: Float, animate: Boolean = false) {
        // 点击=引擎内平滑动画(旧 PanToCanvasPixelAnimated), 拖动=即时跟手
        try { nativeAnimateViewCenter(cx, cy, if (animate) 1 else 0) } catch (_: Throwable) { }
    }

    // ---- 叠层切片 zip 导入: 每张图一层(按 zip 文件顺序), 图内纵向按用户输入的帧高切帧 ----
    private fun looksLikeZip(f: java.io.File, name: String): Boolean {
        if (name.endsWith(".zip", true)) return true
        return try {
            java.io.FileInputStream(f).use { ins ->
                val b = ByteArray(4)
                ins.read(b) >= 4 && b[0].toInt() == 0x50 && b[1].toInt() == 0x4B &&
                    (b[2].toInt() == 3 || b[2].toInt() == 5 || b[2].toInt() == 7)
            }
        } catch (_: Throwable) { false }
    }

    private class SliceLayer(val name: String, val w: Int, val h: Int, val px: IntArray)

    private fun gcdInt(a: Int, b: Int): Int {
        var x = kotlin.math.abs(a)
        var y = kotlin.math.abs(b)
        while (y != 0) { val t = x % y; x = y; y = t }
        return if (x <= 0) 1 else x
    }

    // 运行在加载线程: 解 zip -> 解码每张图 -> 拼成按层展开的像素数组; 然后弹帧高输入框
    private fun prepareSliceImport(f: java.io.File) {
        val layers = ArrayList<SliceLayer>()
        var total = 0L
        try {
            java.util.zip.ZipFile(f).use { zf ->
                val en = zf.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    if (e.isDirectory) continue
                    val nm = e.name.lowercase(java.util.Locale.ROOT)
                    if (!(nm.endsWith(".png") || nm.endsWith(".jpg") || nm.endsWith(".jpeg") ||
                          nm.endsWith(".webp") || nm.endsWith(".bmp"))) continue
                    if (e.size > 32L * 1024 * 1024) continue
                    val bytes = try { zf.getInputStream(e).use { it.readBytes() } } catch (_: Throwable) { null } ?: continue
                    val bmp = try { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } catch (_: Throwable) { null } ?: continue
                    val w = bmp.width
                    val h = bmp.height
                    if (w <= 0 || h <= 0 || w > 16834 || h > 16834) { bmp.recycle(); continue }
                    if (total + w.toLong() * h > 16_000_000L) { bmp.recycle(); break }
                    val argb = IntArray(w * h)
                    bmp.getPixels(argb, 0, w, 0, 0, w, h)
                    bmp.recycle()
                    for (i in argb.indices) {
                        val c = argb[i]
                        argb[i] = (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
                    }
                    var base = e.name.substringAfterLast('/').trimStart('.')
                    val dot = base.lastIndexOf('.')
                    if (dot > 0) base = base.substring(0, dot)
                    if (base.isBlank()) base = i18n("层${layers.size}", "Layer ${layers.size}", "Lapisan ${layers.size}", "Слой ${layers.size}")
                    layers.add(SliceLayer(base, w, h, argb))
                    total += w.toLong() * h
                    if (layers.size >= 32) break
                }
            }
        } catch (_: Throwable) { }
        if (layers.isEmpty()) {
            runOnUiThread {
                android.widget.Toast.makeText(this, i18n("zip 里没有可用图片切片"),
                    android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        val maxW = layers.maxOf { it.w }
        val minH = layers.minOf { it.h }
        var g = layers[0].h
        for (l in layers) g = gcdInt(g, l.h)
        val defH = if (g in 1..minH) g else minH
        val flat = IntArray(total.toInt())
        var off = 0
        for (l in layers) { l.px.copyInto(flat, off); off += l.px.size }
        val names = layers.map { it.name }
        val ws = IntArray(layers.size) { layers[it].w }
        val hs = IntArray(layers.size) { layers[it].h }
        runOnUiThread {
            if (!canAddTab()) return@runOnUiThread
            com.endpix.nativeapp.ui.SliceImportHub.show(names, ws, hs, flat, defH) { fh ->
                importSliceProject(maxW, fh, names, ws, hs, flat)
            }
        }
    }

    private fun importSliceProject(w: Int, frameH: Int, names: List<String>,
                                   widths: IntArray, heights: IntArray, px: IntArray,
                                   depth: Int = 0) {
        val layers = names.size
        if (layers <= 0 || w <= 0 || frameH <= 0) return
        var frames = 1
        for (i in 0 until layers) frames = maxOf(frames, (heights[i] / frameH).coerceAtLeast(1))
        if (!addTab(w, frameH)) return
        val id = activeTabState.intValue
        renameTab(id, i18n("切片${w}×$frameH", "Slice ${w}×$frameH", "Potongan ${w}×$frameH", "Срез ${w}×$frameH").take(12))
        noteTabSize(id, w, frameH)
        try {
            nativeImportSlices(w, frameH, layers, frames, names.toTypedArray(), widths, heights, px,
                depth.coerceIn(0, 20))
        } catch (_: Throwable) { }
        handler.postDelayed({ saveActiveTab() }, 800)
        android.widget.Toast.makeText(this, i18n("已导入 ${layers} 层 / ${frames} 帧 ($w×$frameH)",
            "Imported $layers layers / $frames frames ($w×$frameH)", "Diimpor $layers lapisan / $frames bingkai ($w×$frameH)", "Импортировано $layers слоев / $frames кадров ($w×$frameH)"),
            android.widget.Toast.LENGTH_LONG).show()
    }

    // ---- ZIP 内容识别: 地图(TMX+_map.png 预览) / 图像 / 叠层图像 ----
    private fun zipEntryBytes(zf: java.util.zip.ZipFile, name: String): ByteArray? {
        val e = zf.getEntry(name) ?: zf.entries().asSequence()
            .firstOrNull { !it.isDirectory && it.name.equals(name, true) } ?: return null
        if (e.isDirectory || e.size > 40L * 1024 * 1024) return null
        return try { zf.getInputStream(e).use { it.readBytes() } } catch (_: Throwable) { null }
    }

    private fun zipDecodeThumb(zf: java.util.zip.ZipFile, name: String, maxSide: Int): android.graphics.Bitmap? {
        val bytes = zipEntryBytes(zf, name) ?: return null
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (o.outWidth / sample > maxSide || o.outHeight / sample > maxSide) sample *= 2
        val o2 = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        return try {
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2)
        } catch (_: Throwable) { null }
    }

    private fun tmxAttr(head: String, key: String): String? =
        Regex("\\b" + key + "\\s*=\\s*\"([^\"]*)\"").find(head)?.groupValues?.get(1)

    /** ZIP 内 TMX 轻量预览的素材解析(TSX/图集 PNG, 支持 RW assets/maps -> assets/tilesets 路径映射). */
    private fun zipTmxPreviewResolver(
        zf: java.util.zip.ZipFile,
        lowerNames: Map<String, String>,
    ): (String, String) -> Pair<ByteArray, String>? {
        val byBase = HashMap<String, String>()
        for ((k, real) in lowerNames) {
            val bn = k.substringAfterLast('/')
            if (!byBase.containsKey(bn)) byBase[bn] = real
        }
        return resolve@{ base, rel ->
            val joined = com.endpix.nativeapp.ui.TmxPreview.joinPath(base, rel)
            val cands = ArrayList<String>()
            cands.add(joined)
            if (joined.lowercase().startsWith("assets/maps/")) {
                cands.add("assets/tilesets/" + joined.substring("assets/maps/".length))
            }
            val relNorm = rel.replace('\\', '/').trimStart('/')
            cands.add("assets/tilesets/$relNorm")
            cands.add(relNorm)
            for (c in cands) {
                val real = lowerNames[c.lowercase(java.util.Locale.ROOT)] ?: continue
                val bytes = zipEntryBytes(zf, real) ?: continue
                return@resolve bytes to real
            }
            val bn = relNorm.substringAfterLast('/').lowercase(java.util.Locale.ROOT)
            val real = byBase[bn] ?: return@resolve null
            val bytes = zipEntryBytes(zf, real) ?: return@resolve null
            bytes to real
        }
    }

    /** 文件夹内 TMX 轻量预览的素材解析(TSX/图集 PNG, 支持相对目录与同名兜底). */
    private fun folderTmxPreviewResolver(
        tree: android.net.Uri,
        all: List<FolderFile>,
    ): (String, String) -> Pair<ByteArray, String>? {
        val byLower = HashMap<String, FolderFile>()
        val byBase = HashMap<String, FolderFile>()
        for (f in all) {
            val k = f.rel.replace('\\', '/').lowercase(java.util.Locale.ROOT)
            byLower[k] = f
            val bn = k.substringAfterLast('/')
            if (!byBase.containsKey(bn)) byBase[bn] = f
        }
        val cache = HashMap<String, ByteArray?>()
        fun read(f: FolderFile): ByteArray? = cache.getOrPut(f.docId) {
            folderReadBytes(tree, f.docId, 64 * 1024 * 1024)
        }
        return resolve@{ base, rel ->
            val joined = com.endpix.nativeapp.ui.TmxPreview.joinPath(base, rel)
            val cands = ArrayList<String>()
            cands.add(joined)
            if (joined.lowercase().startsWith("assets/maps/")) {
                cands.add("assets/tilesets/" + joined.substring("assets/maps/".length))
            }
            val relNorm = rel.replace('\\', '/').trimStart('/')
            cands.add("assets/tilesets/$relNorm")
            cands.add(relNorm)
            for (c in cands) {
                val f = byLower[c.lowercase(java.util.Locale.ROOT)] ?: continue
                val bytes = read(f) ?: continue
                return@resolve bytes to f.rel
            }
            val bn = relNorm.substringAfterLast('/').lowercase(java.util.Locale.ROOT)
            val f = byBase[bn] ?: return@resolve null
            val bytes = read(f) ?: return@resolve null
            bytes to f.rel
        }
    }

    /** 文件头是否像 TMX 地图 XML(供“打开方式”无扩展名/临时 URI 时识别). */
    private fun tmxHeadLooksLikeMap(f: java.io.File): Boolean = try {
        f.inputStream().use { ins ->
            val n = minOf(f.length(), 8192L).toInt().coerceAtLeast(0)
            val buf = ByteArray(n)
            val r = ins.read(buf)
            if (r <= 0) false else {
                val s = String(buf, 0, r, Charsets.UTF_8)
                s.contains("<map") && (s.contains("tilewidth") || s.contains("tileheight"))
            }
        }
    } catch (_: Throwable) { false }

    /** 文件头是否为 EndPix 地图项目 EPM1 (little-endian 0x314D5045 -> 字节 E P M 1). */
    private fun isEmapFile(f: java.io.File): Boolean = try {
        f.inputStream().use { ins ->
            val h = ByteArray(4)
            ins.read(h) == 4 &&
                h[0] == 0x45.toByte() && h[1] == 0x50.toByte() &&
                h[2] == 0x4D.toByte() && h[3] == 0x31.toByte()
        }
    } catch (_: Throwable) { false }

    /** 外部 .emap 文件: 复制成新地图标签并切到地图场景(后台线程调用, 完成后 runOnUiThread 切标签). */
    private fun openEmapAsNewMap(tmp: java.io.File, name: String) {
        val hub = com.endpix.nativeapp.ui.MapHub
        if (!started) {
            runOnUiThread {
                android.widget.Toast.makeText(this, i18n("引擎尚未就绪，稍后重试"),
                    android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (hub.tabs.size >= 8) {
            runOnUiThread {
                android.widget.Toast.makeText(this, i18n("地图标签已达上限(8)"),
                    android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        val info = try { nativeMapFileTilesetInfo(tmp.absolutePath) } catch (_: Throwable) { null }
        if (info == null || info.size < 10 || info[8] <= 0 || info[9] <= 0) {
            runOnUiThread {
                android.widget.Toast.makeText(this, i18n("不是有效的 EndPix 地图文件(.emap)"),
                    android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        val w = info[8]; val h = info[9]
        val tw = info[6].coerceIn(4, 256); val th = info[7].coerceIn(4, 256)
        val fileMax = mapDir().listFiles()?.mapNotNull {
            if (it.name.startsWith("map_") && it.name.endsWith(".emap"))
                it.name.removePrefix("map_").removeSuffix(".emap").toIntOrNull() else null
        }?.maxOrNull() ?: 0
        val id = maxOf(hub.tabs.maxOfOrNull { it.id } ?: 0, fileMax) + 1
        val dst = mapFile(id)
        try {
            dst.parentFile?.mkdirs()
            tmp.inputStream().use { ins -> dst.outputStream().use { out -> ins.copyTo(out) } }
        } catch (_: Throwable) {
            try { dst.delete() } catch (_: Throwable) { }
            runOnUiThread {
                android.widget.Toast.makeText(this, i18n("地图加载失败"),
                    android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        val tabName = name.substringBeforeLast('.').ifBlank { i18n("地图") }.take(12)
        val tab = com.endpix.nativeapp.ui.MapTabInfo(
            id, tabName, w, h, tw, th, System.currentTimeMillis()
        )
        runOnUiThread {
            if (!started || hub.tabs.size >= 8) {
                try { dst.delete() } catch (_: Throwable) { }
                return@runOnUiThread
            }
            hub.tabs.add(tab)
            hub.tileset = null
            hub.tsCols = 0; hub.tsRows = 0
            hub.tilesetBlocks = emptyList()
            saveMapPrefs()
            mapEnter(id)
            android.widget.Toast.makeText(this,
                i18n("已加载地图：$tabName", "Loaded map: $tabName", "Peta dimuat: $tabName", "Карта загружена: $tabName"),
                android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** 单文件 .tmx: 包成临时 zip 走 RwImport 解析(自包含/内嵌图集 TMX 可直接加载). */
    private fun loadSingleTmx(tmp: java.io.File, name: String): com.endpix.nativeapp.ui.RwLevelData {
        val bytes = tmp.readBytes()
        val head = String(bytes.copyOfRange(0, minOf(bytes.size, 8192)), Charsets.UTF_8)
        val w = tmxAttr(head, "width")?.toIntOrNull() ?: 0
        val h = tmxAttr(head, "height")?.toIntOrNull() ?: 0
        val tw = tmxAttr(head, "tilewidth")?.toIntOrNull() ?: 20
        val th = tmxAttr(head, "tileheight")?.toIntOrNull() ?: tw
        if (w <= 0 || h <= 0) throw IllegalStateException(i18n("不是 TMX 地图"))
        val zip = java.io.File(cacheDir, "single_tmx.zip")
        val outTmp = java.io.File(cacheDir, "single_tmx.zip.tmp")
        java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(outTmp))).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("map.tmx"))
            zos.write(bytes)
            zos.closeEntry()
        }
        if (zip.exists()) zip.delete()
        if (!outTmp.renameTo(zip)) { outTmp.copyTo(zip, true); outTmp.delete() }
        val e = com.endpix.nativeapp.ui.RwMapEntry(
            "map.tmx", name.substringBeforeLast('.').ifBlank { i18n("地图") }, "", w, h, tw, null
        )
        // 单文件 TMX 常引用原版地块集(TSX/PNG 在游戏安装包里): 缺失时用原版安装包样品兜底
        return com.endpix.nativeapp.ui.RwImport.loadLevel(zip, e) {
            com.endpix.nativeapp.ui.GameApkCache.resolveForMap(this)
        }
    }

    /** 缺少原版安装包时的提示: 不再弹窗, 引导到 设置 → 游戏安装包. */
    private fun toastMissingGameApk() {
        android.widget.Toast.makeText(this,
            i18n("缺少原版 Rusted Warfare 安装包，请到 设置 → 游戏安装包 中自动搜索或手动添加",
                "Original Rusted Warfare APK missing. Go to Settings → Game APK to search automatically or add it manually.",
                "APK Rusted Warfare asli tidak ada. Buka Setelan → APK game untuk mencari otomatis atau menambahkan secara manual.",
                "Оригинальный APK Rusted Warfare отсутствует. Откройте Настройки → APK игры, чтобы найти автоматически или добавить вручную."),
            android.widget.Toast.LENGTH_LONG).show()
    }

    /** 设置 → 游戏安装包: 手动选择安装包, 校验并保存后更新状态 (不弹窗). */
    private fun handleManualGameApkPick(uri: android.net.Uri) {
        val name = displayName(uri)
        val hub = com.endpix.nativeapp.ui.GameApkSampleHub
        hub.setBusy(i18n("正在校验安装包…", "Checking APK…", "Memeriksa APK…", "Проверка APK…"))
        Thread {
            val saved = com.endpix.nativeapp.ui.GameApkCache.saveManual(this, uri, name)
            runOnUiThread {
                if (saved != null) {
                    val sizeTxt = String.format(java.util.Locale.US, "%.1f MB", saved.length() / 1048576.0)
                    hub.setResult(i18n("已添加原版安装包：${saved.name}（$sizeTxt）",
                        "Game APK added: ${saved.name} ($sizeTxt)",
                        "APK game ditambahkan: ${saved.name} ($sizeTxt)",
                        "APK игры добавлен: ${saved.name} ($sizeTxt)"))
                    hub.bump()
                } else {
                    hub.setResult(i18n("所选文件不是有效的原版安装包（缺少地块集），请重新选择",
                        "The selected file is not a valid game APK (no tilesets). Please pick another.",
                        "File yang dipilih bukan APK game yang valid (tanpa tileset). Silakan pilih lagi.",
                        "Выбранный файл не является подходящим APK игры (нет наборов плиток). Выберите другой."), error = true)
                }
            }
        }.start()
    }

    /** 设置 → 游戏安装包: 重新自动搜索并添加. */
    private fun handleAutoSearchGameApk() {
        val hub = com.endpix.nativeapp.ui.GameApkSampleHub
        if (hub.busy) return
        hub.setBusy(i18n("正在自动搜索原版安装包…", "Searching for the game APK…", "Mencari APK game…", "Поиск APK игры…"))
        Thread {
            val f = com.endpix.nativeapp.ui.GameApkCache.resolveForMap(this)
            runOnUiThread {
                if (f != null && f.length() > 0L) {
                    hub.setResult(i18n("已找到并添加：${f.name}", "Game APK found and added: ${f.name}",
                        "APK game ditemukan dan ditambahkan: ${f.name}", "APK игры найден и добавлен: ${f.name}"))
                    hub.bump()
                } else {
                    hub.setResult(i18n("没有找到原版安装包，请手动添加安装包",
                        "No game APK found; please add it manually",
                        "APK game tidak ditemukan; tambahkan secara manual",
                        "APK игры не найден; добавьте его вручную"), error = true)
                }
            }
        }.start()
    }

    /** 单文件 TMX 加载; 缺少原版安装包时 toast 引导到 设置 → 游戏安装包 (不再弹窗). */
    private fun openSingleTmxFlow(tmp: java.io.File, name: String) {
        Thread {
            try {
                val lv = loadSingleTmx(tmp, name)
                runOnUiThread {
                    if (lv.warnings.isNotEmpty()) {
                        android.widget.Toast.makeText(this, lv.warnings.first(),
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                    val hub = com.endpix.nativeapp.ui.MapHub
                    hub.importInfo = com.endpix.nativeapp.ui.MapImportInfo(
                        lv.name, lv.wTiles, lv.hTiles, lv.tileW, lv.tileH,
                        lv.layers.size, lv.atlas.width, lv.atlas.height,
                        i18n("TMX 地图", "TMX map", "Peta TMX", "Карта ТМХ"), ""
                    )
                    hub.onConfirmImport = { importRwLevel(lv) }
                    hub.showImportInfo = true
                }
            } catch (g: com.endpix.nativeapp.ui.GameApkRequiredException) {
                runOnUiThread { toastMissingGameApk() }
            } catch (t: Throwable) {
                android.util.Log.i("EndpixLoad", "tmx parse failed: $t", t)
                runOnUiThread {
                    android.widget.Toast.makeText(this,
                        i18n("地图解析失败: ${t.message}", "Failed to parse map: ${t.message}",
                            "Gagal mengurai peta: ${t.message}", "Не удалось проанализировать карту: ${t.message}"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private val archiveCacheBusy = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun archiveCacheBase(displayName: String, f: java.io.File): String {
        var base = displayName.substringBeforeLast('.').trim()
        base = base.replace(Regex("[^A-Za-z0-9._-]+"), "_").take(40).ifBlank { "archive" }
        val tag = Integer.toHexString((f.length() * 31L + f.lastModified()).toInt())
        // 版本后缀由调用方拼 _v3; TMX/TSX 用 octet-stream 保存, 避免 MediaStore 自动补 .xml
        return base + "_" + tag
    }

    private fun cacheMime(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
        return when (ext) {
            // 全部用非图片 MIME 写入 MediaStore: 文件仍可读, 但不会被相册当图片索引
            "png", "jpg", "jpeg", "webp", "bmp", "tmx", "tsx" -> "application/octet-stream"
            "json" -> "application/json"
            else -> null
        }
    }

    @Volatile private var oldVisibleCachesCleaned = false

    /** 旧版 pn271/273 把缓存图片写进 MediaStore, 相册会显示; 清掉这些旧缓存目录. */
    private fun cleanupOldVisibleCaches() {
        if (oldVisibleCachesCleaned || android.os.Build.VERSION.SDK_INT < 29) return
        oldVisibleCachesCleaned = true
        try {
            val resolver = contentResolver
            val collection = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val rels = HashSet<String>()
            resolver.query(
                collection,
                arrayOf(android.provider.MediaStore.MediaColumns.RELATIVE_PATH),
                android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                arrayOf("endpix_cache.json"), null
            )?.use { c ->
                while (c.moveToNext()) {
                    val rel = c.getString(0) ?: continue
                    // cache_hidden 是 pn275 起直写 + 真 .nomedia 的目录, 不是 MediaStore 缓存
                    if (rel.startsWith("Download/Endpix/") && !rel.contains("/cache_hidden/")) rels.add(rel)
                }
            }
            for (rel in rels) {
                resolver.query(
                    collection, arrayOf(android.provider.MediaStore.MediaColumns._ID),
                    android.provider.MediaStore.MediaColumns.RELATIVE_PATH + "=?", arrayOf(rel), null
                )?.use { c ->
                    val ids = ArrayList<Long>()
                    while (c.moveToNext()) ids.add(c.getLong(0))
                    for (id in ids) {
                        try {
                            resolver.delete(
                                android.content.ContentUris.withAppendedId(collection, id), null, null
                            )
                        } catch (_: Throwable) { }
                    }
                }
            }
        } catch (_: Throwable) { }
    }

    /** API30+ 所有文件访问; API26-28 的旧写权限. */
    private fun hasPublicCacheAccess(): Boolean {
        return if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.os.Environment.isExternalStorageManager()
        } else if (android.os.Build.VERSION.SDK_INT <= 28) {
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } else false
    }

    /**
     * 解出 APK/ZIP 里的地图/图集素材, 保留相对目录.
     * 有所有文件访问: Download/Endpix/cache_hidden/<base>_v4 + 真 .nomedia, 相册不索引.
     * 无权限: Android/data/.../files/asset_cache/<base>_v3, 相册永远扫不到.
     */
    private fun cacheArchiveAssets(f: java.io.File, displayName: String): String? {
        val base = archiveCacheBase(displayName, f)
        if (!archiveCacheBusy.add(base)) return null
        try {
            cleanupOldVisibleCaches()
            val public = hasPublicCacheAccess()
            val root = if (public) {
                java.io.File(
                    android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS
                    ), "Endpix/cache_hidden/${base}_v4"
                )
            } else {
                val ext = getExternalFilesDir("asset_cache")
                java.io.File(ext ?: java.io.File(filesDir, "asset_cache"), "${base}_v3")
            }
            if (!root.exists() && !root.mkdirs()) return null
            val marker = if (public) "endpix_cache_direct.json" else "endpix_cache_private.json"
            root.parentFile?.let { parent ->
                try { java.io.File(parent, ".nomedia").writeBytes(ByteArray(0)) } catch (_: Throwable) { }
            }
            try { java.io.File(root, ".nomedia").writeBytes(ByteArray(0)) } catch (_: Throwable) { }
            if (java.io.File(root, marker).isFile) {
                return if (public) "Download/Endpix/cache_hidden/${base}_v4" else root.absolutePath
            }
            var files = 0
            var total = 0L
            java.util.zip.ZipFile(f).use { zf ->
                val en = zf.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    if (e.isDirectory) continue
                    val entry = e.name.replace('\\', '/').trimStart('/')
                    if (cacheMime(entry) == null) continue
                    if (e.size > 24L * 1024 * 1024) continue
                    if (files >= 320 || total > 200L * 1024 * 1024) break
                    if (entry.split('/').any { it == ".." }) continue
                    val dst = java.io.File(root, entry)
                    val rp = root.canonicalPath
                    if (!dst.canonicalPath.startsWith(rp + java.io.File.separator)) continue
                    dst.parentFile?.mkdirs()
                    try {
                        zf.getInputStream(e).use { ins ->
                            dst.outputStream().use { out -> ins.copyTo(out, 1 shl 16) }
                        }
                        files++
                        total += e.size.coerceAtLeast(0)
                    } catch (_: Throwable) { }
                }
            }
            if (files <= 0) return null
            try {
                java.io.File(root, marker).writeText(
                    "{\"source\":\"" + displayName.replace("\\", "\\\\").replace("\"", "\\\"") +
                        "\",\"files\":" + files + "}"
                )
            } catch (_: Throwable) { }
            return if (public) "Download/Endpix/cache_hidden/${base}_v4" else root.absolutePath
        } catch (_: Throwable) {
            return null
        } finally {
            archiveCacheBusy.remove(base)
        }
    }

    private fun prepareZipImport(f: java.io.File, displayName: String) {
        Thread {
            val maps = ArrayList<com.endpix.nativeapp.ui.ZipMapItem>()
            val images = ArrayList<com.endpix.nativeapp.ui.ZipImageItem>()
            try {
                java.util.zip.ZipFile(f).use { zf ->
                    val names = zf.entries().asSequence()
                        .filter { !it.isDirectory && it.size <= 32L * 1024 * 1024 }
                        .map { it.name }.toList()
                    val lowerNames = names.associateBy { it.lowercase(java.util.Locale.ROOT) }
                    val previewResolver = zipTmxPreviewResolver(zf, lowerNames)
                    for (nm in names) {
                        val low = nm.lowercase(java.util.Locale.ROOT)
                        if (low.endsWith(".tmx")) {
                            val headBytes = try {
                                val e = zf.getEntry(nm) ?: continue
                                zf.getInputStream(e).use { ins ->
                                    val buf = ByteArray(4096)
                                    val n = ins.read(buf)
                                    if (n <= 0) ByteArray(0) else buf.copyOf(n)
                                }
                            } catch (_: Throwable) { ByteArray(0) }
                            val head = String(headBytes, Charsets.UTF_8)
                            val w = tmxAttr(head, "width")?.toIntOrNull() ?: 0
                            val h = tmxAttr(head, "height")?.toIntOrNull() ?: 0
                            val tw = tmxAttr(head, "tilewidth")?.toIntOrNull() ?: 20
                            val th = tmxAttr(head, "tileheight")?.toIntOrNull() ?: tw
                            if (w <= 0 || h <= 0) continue
                            val rel = nm.removePrefix("assets/maps/").removeSuffix(".tmx")
                            val category = if (rel.contains('/')) rel.substringBeforeLast('/') else ""
                            val base = rel.substringAfterLast('/')
                            val previewName = nm.substring(0, nm.length - 4) + "_map.png"
                            val preview = zipDecodeThumb(zf, lowerNames[previewName.lowercase(java.util.Locale.ROOT)] ?: previewName, 112)
                                ?: zipEntryBytes(zf, nm)?.let { mb ->
                                    com.endpix.nativeapp.ui.TmxPreview.render(nm, mb, previewResolver, 112)
                                }
                            maps.add(com.endpix.nativeapp.ui.ZipMapItem(
                                base, category, nm, w, h, tw, th, preview
                            ))
                        }
                        if (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") ||
                            low.endsWith(".webp") || low.endsWith(".bmp")) {
                            if (images.size >= 512) continue
                            val bytes = zipEntryBytes(zf, nm) ?: continue
                            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                            if (o.outWidth <= 0 || o.outHeight <= 0) continue
                            if (o.outWidth > 16834 || o.outHeight > 16834) continue
                            val thumb = zipDecodeThumb(zf, nm, 96)
                            val base = nm.substringAfterLast('/')
                            images.add(com.endpix.nativeapp.ui.ZipImageItem(
                                base, nm, o.outWidth, o.outHeight, thumb
                            ))
                        }
                    }
                }
            } catch (_: Throwable) { }
            maps.sortWith(compareBy({ it.category }, { it.name }))
            images.sortWith(compareBy({ it.name }, { it.path }))
            runOnUiThread {
                if (maps.isEmpty() && images.isEmpty()) {
                    android.widget.Toast.makeText(this, i18n("压缩包里没有可识别的地图或图像"),
                        android.widget.Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                com.endpix.nativeapp.ui.ZipImportHub.show(
                    f.absolutePath, displayName, maps, images,
                    onMap = { item -> importZipMap(f, item) },
                    onImage = { item -> importZipImage(f, item) },
                    onLayers = { list -> prepareZipLayers(f, list) },
                    onAdd = { zipLayerAddLauncher?.launch(arrayOf("image/*")) },
                    onPreview = { path ->
                        try {
                            if (path.startsWith("ext:")) {
                                zipExtLayers[path]?.let { u ->
                                    contentResolver.openInputStream(u)?.use { ins ->
                                        decodePreviewBytes(ins.readBytes(), 1024)
                                    }
                                }
                            } else {
                                java.util.zip.ZipFile(f).use { zf ->
                                    zipEntryBytes(zf, path)?.let { bytes ->
                                        decodePreviewBytes(bytes, 1024)
                                    }
                                }
                            }
                        } catch (_: Throwable) { null }
                    }
                )
                Thread {
                    val path = cacheArchiveAssets(f, displayName)
                    if (path != null) runOnUiThread {
                        android.widget.Toast.makeText(
                            this,
                            i18n("素材已缓存到 $path\n已从相册隐藏；需要放 Download 请授权「所有文件访问」",
                                "Assets cached to $path\nHidden from gallery; grant All files access to save to Download", "Aset di-cache ke $path\nDisembunyikan dari galeri; beri akses Semua file untuk menyimpan ke Download", "Ресурсы кэшированы в $path\nСкрыто из галереи; предоставить доступ ко всем файлам, чтобы сохранить их для загрузки"),
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }.start()
            }
        }.start()
    }

    private fun importZipMap(zip: java.io.File, item: com.endpix.nativeapp.ui.ZipMapItem) {
        com.endpix.nativeapp.ui.ZipImportHub.close()
        try {
            com.endpix.nativeapp.ui.RwImport.apk = zip
            val e = com.endpix.nativeapp.ui.RwMapEntry(
                item.path, item.name, item.category, item.wTiles, item.hTiles, item.tileW
            )
            loadRwMap(e)
        } catch (t: Throwable) {
            android.widget.Toast.makeText(this, i18n("地图读取失败: ${t.message}", "Failed to read map: ${t.message}", "Gagal membaca peta: ${t.message}", "Не удалось прочитать карту: ${t.message}"),
                android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun importZipImage(zip: java.io.File, item: com.endpix.nativeapp.ui.ZipImageItem) {
        Thread {
            val bmp = try {
                java.util.zip.ZipFile(zip).use { zf ->
                    val bytes = zipEntryBytes(zf, item.path)
                    if (bytes == null) null
                    else android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            } catch (_: Throwable) { null }
            runOnUiThread {
                if (bmp == null) {
                    android.widget.Toast.makeText(this, i18n("图像读取失败"),
                        android.widget.Toast.LENGTH_LONG).show()
                } else {
                    com.endpix.nativeapp.ui.ZipImportHub.close()
                    showImageImport(bmp, item.name)
                }
            }
        }.start()
    }

    private fun addExternalZipLayer(uri: android.net.Uri) {
        Thread {
            try {
                val name = displayName(uri)
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, o)
                }
                if (o.outWidth <= 0 || o.outHeight <= 0) return@Thread
                var sample = 1
                while (o.outWidth / sample > 96 || o.outHeight / sample > 96) sample *= 2
                val o2 = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                val thumb = contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, o2)
                }
                val path = "ext:" + System.currentTimeMillis()
                zipExtLayers[path] = uri
                runOnUiThread {
                    if (com.endpix.nativeapp.ui.ZipImportHub.layerOrder.size >= 32) {
                        android.widget.Toast.makeText(this, i18n("最多 32 层"), android.widget.Toast.LENGTH_SHORT).show()
                        return@runOnUiThread
                    }
                    val item = com.endpix.nativeapp.ui.ZipImageItem(
                        name, path, o.outWidth, o.outHeight, thumb
                    )
                    com.endpix.nativeapp.ui.ZipImportHub.images =
                        com.endpix.nativeapp.ui.ZipImportHub.images + item
                    com.endpix.nativeapp.ui.ZipImportHub.layerOrder.add(path)
                    com.endpix.nativeapp.ui.ZipImportHub.mode = 2
                }
            } catch (_: Throwable) { }
        }.start()
    }

    private fun prepareZipLayers(zip: java.io.File, items: List<com.endpix.nativeapp.ui.ZipImageItem>) {
        if (items.isEmpty()) return
        // 叠层高度在 ZIP/文件夹叠层预览面板里设定; close() 前先取出来随导入传给原生
        val layerDepth = com.endpix.nativeapp.ui.ZipImportHub.layerDepth.coerceIn(1, 20)
        com.endpix.nativeapp.ui.ZipImportHub.busy = true
        Thread {
            val layers = ArrayList<SliceLayer>()
            var total = 0L
            try {
                items.forEach { item ->
                    val bmp = if (item.path.startsWith("ext:")) {
                        zipExtLayers[item.path]?.let { u ->
                            contentResolver.openInputStream(u)?.use {
                                android.graphics.BitmapFactory.decodeStream(it)
                            }
                        }
                    } else {
                        java.util.zip.ZipFile(zip).use { zf ->
                            val bytes = zipEntryBytes(zf, item.path)
                            if (bytes == null) null
                            else android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }
                    }
                    if (bmp == null) return@forEach
                    val w = bmp.width; val h = bmp.height
                    if (w <= 0 || h <= 0 || w > 16834 || h > 16834) { bmp.recycle(); return@forEach }
                    if (total + w.toLong() * h > 16_000_000L) { bmp.recycle(); return@forEach }
                    val argb = IntArray(w * h)
                    bmp.getPixels(argb, 0, w, 0, 0, w, h)
                    bmp.recycle()
                    for (i in argb.indices) {
                        val c = argb[i]
                        argb[i] = (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
                    }
                    var base = item.name.trimStart('.')
                    val dot = base.lastIndexOf('.')
                    if (dot > 0) base = base.substring(0, dot)
                    if (base.isBlank()) base = i18n("层${layers.size}", "Layer ${layers.size}", "Lapisan ${layers.size}", "Слой ${layers.size}")
                    layers.add(SliceLayer(base, w, h, argb))
                    total += w.toLong() * h
                    if (layers.size >= 32) return@forEach
                }
            } catch (_: Throwable) { }
            if (layers.isEmpty()) {
                runOnUiThread {
                    com.endpix.nativeapp.ui.ZipImportHub.busy = false
                    android.widget.Toast.makeText(this, i18n("叠层图像解码失败"),
                        android.widget.Toast.LENGTH_LONG).show()
                }
                return@Thread
            }
            val maxW = layers.maxOf { it.w }
            val minH = layers.minOf { it.h }
            var g = layers[0].h
            for (l in layers) g = gcdInt(g, l.h)
            val defH = if (g in 1..minH) g else minH
            val flat = IntArray(total.toInt())
            var off = 0
            for (l in layers) { l.px.copyInto(flat, off); off += l.px.size }
            val names = layers.map { it.name }
            val ws = IntArray(layers.size) { layers[it].w }
            val hs = IntArray(layers.size) { layers[it].h }
            runOnUiThread {
                com.endpix.nativeapp.ui.ZipImportHub.busy = false
                com.endpix.nativeapp.ui.ZipImportHub.close()
                if (!canAddTab()) return@runOnUiThread
                com.endpix.nativeapp.ui.SliceImportHub.show(names, ws, hs, flat, defH) { fh ->
                    importSliceProject(maxW, fh, names, ws, hs, flat, layerDepth)
                }
            }
        }.start()
    }

    private fun doLoadFile(uri: android.net.Uri, fromEndmce: Boolean = false) {
        val name = displayName(uri)
        val lower = name.lowercase()
        if (lower.endsWith(".apk") || lower.endsWith(".zip") || lower.endsWith(".tmx")) noteRecent(uri, false, name)
        if (lower.endsWith(".ldtk")) {
            android.widget.Toast.makeText(this, i18n("请用「加载文件夹」读取 LDtk 项目"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            try {
                val tmp = java.io.File(cacheDir, "endpix_load_new.snap")
                val copied = contentResolver.openInputStream(uri)?.use { ins ->
                    tmp.outputStream().use { out -> ins.copyTo(out) }
                } != null
                android.util.Log.i("EndpixLoad", "doLoadFile name=$name copied=$copied size=${tmp.length()}")
                if ((lower.endsWith(".tmx") || tmxHeadLooksLikeMap(tmp)) && copied) {
                    // 地图方面优先加载 TMX(即使没有 _map.png/图像也按地图解析)
                    openSingleTmxFlow(tmp, name)
                } else if (copied && isEmapFile(tmp)) {
                    // EndPix 地图项目 .emap: 复制为地图标签并加载
                    openEmapAsNewMap(tmp, name)
                } else if (copied && com.endpix.nativeapp.ui.ReplayIO.isReplay(tmp)) {
                    // 回放唯一入口: 加载文件(旧 .replay 与新导出的 EPREPLAY 都走这里)
                    val stable = java.io.File(cacheDir, "endpix_replay_view.replay")
                    tmp.copyTo(stable, overwrite = true)
                    val sess = com.endpix.nativeapp.ui.ReplaySession.open(stable, name)
                    runOnUiThread {
                        if (sess != null) {
                            com.endpix.nativeapp.ui.ReplayHub.open(sess)
                        } else {
                            android.widget.Toast.makeText(this@MainActivity, i18n("回放文件无法读取或版本不支持"),
                                android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                } else if (copied && isSnapFile(tmp)) {
                    runOnUiThread { openProjectAsNewTab(tmp, name) }
                } else if (copied && looksLikeZip(tmp, name)) {
                    val lowerName = name.lowercase()
                    val srcZip = if (lowerName.endsWith(".apk")) {
                        try {
                            com.endpix.nativeapp.ui.GameApkCache.saveFile(
                                this@MainActivity, tmp, name, markLatest = true
                            )
                        } catch (_: Throwable) { tmp }
                    } else tmp
                    prepareZipImport(srcZip, name)
                } else {
                    val b = imageBounds(uri)
                    if (b != null) {
                        val (iw, ih, _) = b
                        if (iw > MAX_CANVAS || ih > MAX_CANVAS) {
                            runOnUiThread {
                                android.widget.Toast.makeText(this@MainActivity,
                                    i18n("图像尺寸超限 $iw×$ih（最大 ${MAX_CANVAS}×${MAX_CANVAS}），已取消加载",
                                        "Image size $iw×$ih exceeds the ${MAX_CANVAS}×${MAX_CANVAS} limit; load cancelled", "Ukuran gambar $iw×$ih melebihi batas ${MAX_CANVAS}×${MAX_CANVAS}; pemuatan dibatalkan", "Размер изображения $iw×$ih превышает предел ${MAX_CANVAS}×${MAX_CANVAS}; загрузка отменена"),
                                    android.widget.Toast.LENGTH_LONG).show()
                            }
                        } else if (iw <= 4096 && ih <= 4096 && iw.toLong() * ih <= 6_000_000L) {
                            // 普通大小: 原尺寸解码(不再降到 4096), 直接落层
                            var bmp = decodeImageFull(uri)
                            if (bmp == null) {
                                val bytes = try { tmp.readBytes() } catch (_: Throwable) { null }
                                if (bytes != null)
                                    bmp = com.endpix.nativeapp.ui.ExtraImageDecoders.decode(bytes)
                            }
                            if (bmp != null) {
                                runOnUiThread { showImageImport(bmp, name, fromEndmce = fromEndmce) }
                            } else {
                                runOnUiThread {
                                    android.widget.Toast.makeText(this@MainActivity, i18n("不是可识别的图像"),
                                        android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        } else {
                            // 超大图: 先给缩略预览(单图像导入), 确认后仍分块按原尺寸导入
                            val preview = decodeImagePreview(uri, iw, ih)
                            if (preview == null) {
                                runOnUiThread {
                                    android.widget.Toast.makeText(this@MainActivity, i18n("无法生成预览"),
                                        android.widget.Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                runOnUiThread { showImageImport(preview, name, uri, iw, ih, fromEndmce = fromEndmce) }
                            }
                        }
                    } else {
                        // PSD / ASE 等系统解码不了的格式
                        val bytes = try { tmp.readBytes() } catch (_: Throwable) { null }
                        val bmp = if (bytes != null)
                            com.endpix.nativeapp.ui.ExtraImageDecoders.decode(bytes) else null
                        if (bmp == null) {
                            runOnUiThread {
                                android.widget.Toast.makeText(this@MainActivity, i18n("不是可识别的项目或图像"),
                                    android.widget.Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            runOnUiThread { showImageImport(bmp, name, fromEndmce = fromEndmce) }
                        }
                    }
                }
            } catch (e: Throwable) {
                android.util.Log.i("EndpixLoad", "doLoadFile failed: $e", e)
                runOnUiThread {
                    android.widget.Toast.makeText(this@MainActivity, i18n("加载失败: ${e.message}", "Load failed: ${e.message}", "Gagal memuat: ${e.message}", "Не удалось загрузить: ${e.message}"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun canAddTab(): Boolean {
        if (!com.endpix.nativeapp.ui.SingleProjectPrefs.on && tabsState.value.size >= 8) {
            android.widget.Toast.makeText(this, i18n("标签栏已达上限(8)"), android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    private fun openProjectAsNewTab(f: java.io.File, name: String) {
        if (!canAddTab()) return
        // 先读项目快照的画布尺寸/内容量, 按项目原尺寸建标签; 超限项目在切标签前就拒绝, 不碰当前画布
        val dims = try { nativeSnapshotDims(f.absolutePath) } catch (_: Throwable) { null }
        val srcW = dims?.getOrNull(0) ?: 0
        val srcH = dims?.getOrNull(1) ?: 0
        val tiles = dims?.getOrNull(3) ?: 0
        if (srcW > 0 && srcH > 0) {
            val err = canvasLimitError(srcW, srcH)
            if (err != null) {
                android.widget.Toast.makeText(this, i18n("项目画布 ${srcW}×${srcH} 超出上限，已取消加载",
                    "Project canvas ${srcW}×${srcH} exceeds the limit; load cancelled", "Kanvas proyek ${srcW}×${srcH} melebihi batas; pemuatan dibatalkan", "Холст проекта ${srcW}×${srcH} превышает предел; загрузка отменена"),
                    android.widget.Toast.LENGTH_LONG).show()
                return
            }
        }
        if (tiles > 8192) {
            android.widget.Toast.makeText(this,
                i18n("项目内容过大（${tiles} 个图块，快照上限 8192），已取消加载",
                    "Project content too large (${tiles} tiles, snapshot limit 8192); load cancelled", "Isi proyek terlalu besar (${tiles} ubin, batas snapshot 8192); pemuatan dibatalkan", "Содержимое проекта слишком велико (${tiles} плиток, ограничение количества снимков 8192); загрузка отменена"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val dw = if (srcW in 1..MAX_CANVAS) srcW else 4
        val dh = if (srcH in 1..MAX_CANVAS) srcH else 4
        if (!addTab(dw, dh)) return
        val id = activeTabState.intValue
        renameTab(id, name.substringBeforeLast('.').take(12).ifBlank { i18n("项目") })
        noteTabSize(id, dw, dh)
        // 等新文档动作先落地, 再载入内容; 落盘再等载入完成, 避免 4×4 空画布覆盖项目
        handler.postDelayed({
            nativeLoadSnapshot(f.absolutePath)
            handler.postDelayed({ nativeForceSaveSnapshot(tabFile(id).absolutePath) }, 700)
        }, 250)
        android.widget.Toast.makeText(this, i18n("项目已加载到新画布 ${dw}×${dh}", "Project loaded into a new canvas ${dw}×${dh}", "Proyek dimuat ke kanvas baru ${dw}×${dh}", "Проект загружен на новый холст ${dw}×${dh}"),
            android.widget.Toast.LENGTH_SHORT).show()
    }

    // 超大图预览: 按 2 的幂降采样到 ~1200px 内, 只用于导入对话框
    private fun decodeImagePreview(uri: android.net.Uri, w: Int, h: Int, maxDim: Int = 1200): android.graphics.Bitmap? {
        var sample = 1
        while (w / sample > maxDim || h / sample > maxDim) sample *= 2
        val o = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        return try {
            contentResolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, o)
            }
        } catch (_: Throwable) { null }
    }

    // 所有图像导入的统一入口: 先弹预览/导入方式, 用户确认后才建标签
    private fun showImageImport(bmp: android.graphics.Bitmap, name: String,
                                uri: android.net.Uri? = null,
                                fullW: Int = bmp.width, fullH: Int = bmp.height,
                                fromEndmce: Boolean = false) {
        endmcePendingImport = fromEndmce
        // 标签满了也先给预览; 真正导入时 addTab 会拒绝并提示
        val preview = try { bmp.asImageBitmap() } catch (_: Throwable) { null }
        if (preview == null) { openImageAsNewTab(bmp, name); return }
        com.endpix.nativeapp.ui.ImageImportHub.show(
            name, fullW, fullH, preview, uri == null,
            onImport = { plan ->
                if (plan.mode == 0) {
                    if (uri != null) {
                        // 超大图: 预览是缩略图, 真正导入仍走分块原尺寸
                        openImageRegions(uri, fullW, fullH, name)
                        bmp.recycle()
                    } else {
                        // 单图像: 手动裁剪 + 倍率/目标尺寸(结果尺寸已在对话框里显示)
                        val out = transformImportBitmap(bmp, plan)
                        if (out !== bmp) {
                            openImageAsNewTab(out, name)
                            bmp.recycle()
                        } else {
                            openImageAsNewTab(bmp, name)
                        }
                    }
                } else {
                    importImageSheet(bmp, plan, name)
                }
            },
            onCancel = {
                if (fromEndmce) endmcePendingImport = false
                bmp.recycle()
            }
        )
    }

    // 单图像导入前处理: 按计划裁剪 + 最近邻缩放(像素画不引入新颜色/不量化)
    private fun transformImportBitmap(
        bmp: android.graphics.Bitmap,
        plan: com.endpix.nativeapp.ui.ImageImportPlan
    ): android.graphics.Bitmap {
        val iw = bmp.width
        val ih = bmp.height
        if (iw < 1 || ih < 1) return bmp
        // 非原尺寸预览(超大图缩略)不在这里处理: 尺寸坐标不在同一空间
        if (plan.cropW > iw || plan.cropH > ih) return bmp
        val cx = plan.cropX.coerceIn(0, maxOf(0, iw - 1))
        val cy = plan.cropY.coerceIn(0, maxOf(0, ih - 1))
        val cw = (if (plan.cropW > 0) plan.cropW else iw).coerceIn(1, iw - cx)
        val ch = (if (plan.cropH > 0) plan.cropH else ih).coerceIn(1, ih - cy)
        val ow = (if (plan.outW > 0) plan.outW else cw).coerceIn(1, 16834)
        val oh = (if (plan.outH > 0) plan.outH else ch).coerceIn(1, 16834)
        if (cx == 0 && cy == 0 && cw == iw && ch == ih && ow == iw && oh == ih) return bmp
        if (ow.toLong() * oh > 16_000_000L) return bmp   // 上限由对话框拦截
        val src = IntArray(cw * ch)
        bmp.getPixels(src, 0, cw, cx, cy, cw, ch)
        if (ow == cw && oh == ch) {
            return android.graphics.Bitmap.createBitmap(
                src, cw, ch, android.graphics.Bitmap.Config.ARGB_8888)
        }
        val dst = IntArray(ow * oh)
        val xs = IntArray(ow) { (it.toLong() * cw / ow).toInt().coerceIn(0, cw - 1) }
        for (y in 0 until oh) {
            val sy = (y.toLong() * ch / oh).toInt().coerceIn(0, ch - 1)
            val srow = sy * cw
            val drow = y * ow
            for (x in 0 until ow) dst[drow + x] = src[srow + xs[x]]
        }
        return android.graphics.Bitmap.createBitmap(dst, ow, oh, android.graphics.Bitmap.Config.ARGB_8888)
    }

    // 当前画布"导入图片"(浮动层)也必须先预览确认; 这个入口只支持单图像
    private fun showImageInsertPreview(bmp: android.graphics.Bitmap, name: String) {
        val preview = try { bmp.asImageBitmap() } catch (_: Throwable) { null }
        if (preview == null) { insertImageIntoCanvas(bmp); return }
        com.endpix.nativeapp.ui.ImageImportHub.show(
            name, bmp.width, bmp.height, preview, false,
            onImport = { plan ->
                if (plan.mode == 0) {
                    val out = transformImportBitmap(bmp, plan)
                    if (out !== bmp) {
                        insertImageIntoCanvas(out)
                        bmp.recycle()
                    } else {
                        insertImageIntoCanvas(bmp)
                    }
                } else bmp.recycle()
            },
            onCancel = { bmp.recycle() }
        )
    }

    private fun insertImageIntoCanvas(bmp: android.graphics.Bitmap) {
        val w = bmp.width
        val h = bmp.height
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)
        for (i in argb.indices) {
            val c = argb[i]
            argb[i] = (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
        }
        pendingImportW = w
        pendingImportH = h
        pendingImportPx = argb
        flushPendingImport()
        bmp.recycle()
    }

    // 裁剪帧 / 并列帧 / 叠层 导入单张 sheet
    private fun importImageSheet(bmp: android.graphics.Bitmap,
                                 plan: com.endpix.nativeapp.ui.ImageImportPlan, name: String) {
        val w = bmp.width
        val h = bmp.height
        if (w.toLong() * h > 16_000_000L) {
            bmp.recycle()
            android.widget.Toast.makeText(this, i18n("图像过大，无法按格切分导入"), android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)
        bmp.recycle()
        for (i in argb.indices) {
            val c = argb[i]
            argb[i] = (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
        }
        val cw = plan.cellW.coerceIn(1, w)
        val ch = plan.cellH.coerceIn(1, h)
        // 网格起点允许偏移(裁掉原图边距/角标); 可用区域按偏移后的长宽计算
        val offX = plan.offX.coerceIn(0, maxOf(0, w - 1))
        val offY = plan.offY.coerceIn(0, maxOf(0, h - 1))
        val cols = maxOf(1, (w - offX) / cw)
        val rows = maxOf(1, (h - offY) / ch)
        val crop = plan.mode == 1
        val layered = plan.layered && !crop
        val frames = if (crop) cols * rows
                     else if (plan.framesAcross) cols else rows
        val layers = if (!layered) 1 else if (plan.framesAcross) rows else cols
        if (frames !in 1..512 || layers !in 1..32) {
            android.widget.Toast.makeText(this, i18n("格子太多（帧≤512、层≤32）"), android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (!addTab(cw, ch)) return
        val id = activeTabState.intValue
        renameTab(id, i18n("图像${cw}×$ch", "Image ${cw}×$ch", "Gambar ${cw}×$ch", "Изображение ${cw}×$ch").take(12))
        noteTabSize(id, cw, ch)
        try {
            nativeImportSheet(w, h, cw, ch, cols, rows, offX, offY, crop,
                plan.framesAcross, layered, plan.depth, argb)
        } catch (_: Throwable) { }
        // 导入后立刻加快 stats 轮询: 帧数/层数/缩略图不必等 500ms 一轮才出现
        com.endpix.nativeapp.ui.StatsHub.fastUntilMs =
            android.os.SystemClock.elapsedRealtime() + 4000L
        handler.postDelayed({ saveActiveTab() }, 800)
        android.widget.Toast.makeText(this,
            i18n("已导入 ${layers} 层 / ${frames} 帧 ($cw×$ch)",
                "Imported $layers layers / $frames frames ($cw×$ch)", "Diimpor $layers lapisan / $frames bingkai ($cw×$ch)", "Импортировано $layers слоев / $frames кадров ($cw×$ch)"),
            android.widget.Toast.LENGTH_LONG).show()
    }

    private fun openImageAsNewTab(bmp: android.graphics.Bitmap, name: String) {
        if (!canAddTab()) { endmcePendingImport = false; bmp.recycle(); return }
        val w = bmp.width
        val h = bmp.height
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)
        for (i in argb.indices) {
            val c = argb[i]
            argb[i] = (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
        }
        if (!addTab(w, h)) { bmp.recycle(); return }
        val id = activeTabState.intValue
        renameTab(id, name.substringBeforeLast('.').take(12).ifBlank { i18n("图像") })
        noteTabSize(id, w, h)
        nativeImportImage(w, h, argb)
        nativeConfirmSel()   // 加载文件=直接落层(同模板), 不进入裁剪/浮层待确认
        bmp.recycle()
        handler.postDelayed({ saveActiveTab() }, 500)
        android.widget.Toast.makeText(this, i18n("图像已加载到新画布 ${w}×${h}", "Image loaded into a new canvas ${w}×${h}", "Gambar dimuat ke kanvas baru ${w}×${h}", "Изображение загружено на новый холст ${w}×${h}."),
            android.widget.Toast.LENGTH_SHORT).show()
    }

    // 只读图片尺寸(不分配像素)
    private fun imageBounds(uri: android.net.Uri): Triple<Int, Int, Int>? {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            contentResolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, o)
            }
        } catch (_: Throwable) { return null }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        return Triple(o.outWidth, o.outHeight, o.outMimeType?.hashCode() ?: 0)
    }

    // 原尺寸解码(不做 4096 降采样), 供加载文件用
    private fun decodeImageFull(uri: android.net.Uri): android.graphics.Bitmap? = try {
        contentResolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null,
                android.graphics.BitmapFactory.Options().apply {
                    inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                })
        }
    } catch (_: Throwable) { null }

    // 超大图片: 分块解码 + 直接写画布(原尺寸, 不缩水, 不经过裁剪浮层)
    private fun openImageRegions(uri: android.net.Uri, w: Int, h: Int, name: String) {
        if (!canAddTab()) return
        if (!addTab(w, h)) return
        val id = activeTabState.intValue
        renameTab(id, name.substringBeforeLast('.').take(12).ifBlank { i18n("图像") })
        noteTabSize(id, w, h)
        Thread {
            var ok = false
            try {
                contentResolver.openInputStream(uri)?.use { ins ->
                    val dec = android.graphics.BitmapRegionDecoder.newInstance(ins, false)
                    if (dec != null) {
                        val opts = android.graphics.BitmapFactory.Options().apply {
                            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                        }
                        val tile = 1024
                        var ty = 0
                        while (ty < h) {
                            val th = minOf(tile, h - ty)
                            var tx = 0
                            while (tx < w) {
                                val tw = minOf(tile, w - tx)
                                val bmp = dec.decodeRegion(android.graphics.Rect(tx, ty, tx + tw, ty + th), opts)
                                if (bmp != null) {
                                    val argb = IntArray(tw * th)
                                    bmp.getPixels(argb, 0, tw, 0, 0, tw, th)
                                    bmp.recycle()
                                    for (i in argb.indices) {
                                        val c = argb[i]
                                        argb[i] = (c and 0xFF00FF00.toInt()) or
                                            ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
                                    }
                                    nativeImportRegion(tx, ty, tw, th, argb)
                                }
                                tx += tw
                            }
                            ty += th
                        }
                        dec.recycle()
                        ok = true
                    }
                }
            } catch (_: Throwable) { ok = false }
            runOnUiThread {
                if (ok) {
                    handler.postDelayed({ saveActiveTab() }, 600)
                    android.widget.Toast.makeText(this, i18n("图像已加载到新画布 ${w}×${h}", "Image loaded into a new canvas ${w}×${h}", "Gambar dimuat ke kanvas baru ${w}×${h}", "Изображение загружено на новый холст ${w}×${h}."),
                        android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(this,
                        i18n("图片尺寸 ${w}×${h} 过大或格式不支持分块解码",
                            "Image ${w}×${h} is too large or its format does not support tiled decoding", "Gambar ${w}×${h} terlalu besar atau formatnya tidak mendukung dekode per ubin", "Изображение ${w}×${h} слишком велико или его формат не поддерживает мозаичное декодирование."), android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun doLoadProject(uri: android.net.Uri) {
        Thread {
            val tmp = java.io.File(cacheDir, "endpix_load.snap")
            val okCopy = try {
                contentResolver.openInputStream(uri)?.use { ins ->
                    tmp.outputStream().use { out -> ins.copyTo(out) }
                } != null
            } catch (_: Throwable) { false }
            runOnUiThread {
                var ok = false
                if (okCopy) {
                    try {
                        nativeLoadSnapshot(tmp.absolutePath)
                        nativeForceSaveSnapshot(activeTabFile().absolutePath)
                        ok = true
                    } catch (_: Throwable) { }
                }
                android.widget.Toast.makeText(
                    this@MainActivity,
                    if (ok) i18n("项目已加载") else i18n("项目加载失败"),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    private fun saveWatermark(s: com.endpix.nativeapp.ui.WatermarkSettings) {
        watermarkState.value = s
        com.endpix.nativeapp.ui.ExportHub.wmColor = s.wmColor
        com.endpix.nativeapp.ui.ExportHub.wmBaseText = s.wmText
        prefs?.edit()?.apply {
            putBoolean("wmOn", s.wmOn)
            putString("wmText", s.wmText)
            putInt("wmAlpha", s.wmAlpha)
            putInt("wmColor", s.wmColor)
            putInt("wmSize", s.wmSize)
            putBoolean("sigOn", s.sigOn)
            putString("sigText", s.sigText)
            putInt("sigSize", s.sigSize)
            putInt("sigCorner", s.sigCorner)
            putInt("sigBg", s.sigBg)
            putString("sigIconPath", s.sigIconPath)
            putBoolean("sigPortrait", s.sigPortrait)
            putBoolean("sigDate", s.sigDate)
            putInt("sigDistPct", s.sigDistPct)
        }?.apply()
    }

    private fun saveCanvasStyle(s: com.endpix.nativeapp.ui.CanvasStyleSettings) {
        canvasStyleState.value = s
        com.endpix.nativeapp.ui.CanvasStyleHub.style = s   // 导入预览的网格线/棋盘跟随画布
        // 导出预览的棋盘色跟随画布外观
        com.endpix.nativeapp.ui.ExportHub.chkA = s.chkA
        com.endpix.nativeapp.ui.ExportHub.chkB = s.chkB
        prefs?.edit()?.apply {
            putInt("csGridW", s.gridW)
            putInt("csGridH", s.gridH)
            putInt("csGridColor", s.gridColor)
            putInt("csGridAlpha", s.gridAlphaPct)
            putFloat("csGridLineW", s.gridLineW)
            putInt("csChkTile", s.chkTile)
            putInt("csChkA", s.chkA)
            putInt("csChkB", s.chkB)
            putInt("csOutsideBg", s.outsideBg)
            putBoolean("csMagnifier", s.magnifier)
        }?.apply()
        applyCanvasStyle()
    }

    // 后台/进程被杀恢复: 所有工具与界面设置落盘
    private fun saveUiSessionPrefs() {
        prefs?.edit()?.apply {
            putInt("uiTool", toolState.intValue)
            putInt("uiBrushColor", brushColorState.intValue)
            putInt("uiBrushAlpha", brushAlphaState.intValue)
            putFloat("uiBrushPx", brushPxState.floatValue)
            putInt("uiBrushMax", brushMaxState.intValue)
            putFloat("uiEraserPx", eraserPxState.floatValue)
            putInt("uiEraserMax", eraserMaxState.intValue)
            putBoolean("uiEraseMode", eraseModeState.value)
            putBoolean("uiPerfectLine", perfectLineState.value)
            putBoolean("uiBuildup", buildupState.value)
            putBoolean("uiAlphaLock", alphaLockState.value)
            putInt("uiShapeType", shapeTypeState.intValue)
            putBoolean("uiShapeFill", shapeFillState.value)
            putBoolean("uiShapeRatio", shapeRatioState.value)
            putFloat("uiShapePx", shapePxState.floatValue)
            putFloat("uiLeafW", leafWState.floatValue)
            putBoolean("uiSelAllLayers", selAllLayersState.value)
            putBoolean("uiSelAllFrames", selAllFramesState.value)
            putBoolean("uiStretch", stretchModeState.value)
            putBoolean("uiPerspective", SelectionPerspectiveHub.on)
            putBoolean("uiPlayBrush", playBrushState.value)
            putInt("uiSelMode", selModeState.intValue)
            putBoolean("uiChk", chkOnState.value)
            putBoolean("uiGrid", gridOnState.value)
            putBoolean("uiTimelineOpen", timelineOpenState.value)
            putBoolean("uiMinimapOn", minimapOnState.value)
            putInt("uiMinimapBg", minimapBgState.intValue)
            putBoolean("uiRefOn", refOnState.value)
            putFloat("uiMinimapScale", minimapScaleState.floatValue)
            putFloat("uiRefScale", refScaleState.floatValue)
            putFloat("uiMinimapX", minimapXState.floatValue)
            putFloat("uiMinimapY", minimapYState.floatValue)
            putFloat("uiRefX", refXState.floatValue)
            putFloat("uiRefY", refYState.floatValue)
            putBoolean("uiRecordOn", recordOnState.value)
            for (i in 0 until minOf(60, sidePaletteState.value.size))
                putInt("sidePal$i", sidePaletteState.value[i])
            putInt("sidePalCount", SidePalettePrefs.count.intValue.coerceIn(6, 60))
        }?.apply()
    }

    // 原生引擎重建后: 把全部已保存设置重新下发(否则后台回来设置界面还亮着但引擎已默认)
    private fun applyEngineUiSettings() {
        nativeSetMinimapActive(if (minimapOnState.value) 1 else 0)
        nativeSetTool(toolState.intValue)
        nativeSetSelShape(selModeState.intValue)
        nativeSetBrushBuildup(if (buildupState.value) 1 else 0)
        nativeSetPerfectLine(if (perfectLineState.value) 1 else 0)
        nativeSetEraseMode(if (toolState.intValue == 3 && eraseModeState.value) 1 else 0)
        nativeSetShape(shapeTypeState.intValue, if (shapeFillState.value) 1 else 0)
        nativeSetShapeRatio(if (shapeRatioState.value) 1 else 0)
        nativeSetShapeSize(shapePxState.floatValue)
        nativeSetLeafWidth(leafWState.floatValue)
        nativeSetAlphaLock(if (alphaLockState.value) 1 else 0)
        nativeSetSelectionAlphaOverlay(
            if (com.endpix.nativeapp.ui.SelectionBlendHub.alphaOverlay) 1 else 0
        )
        nativeSetSelHoldMs(com.endpix.nativeapp.ui.SelectionPrefs.holdMs)
        nativeSetSelMagnifier(if (com.endpix.nativeapp.ui.SelectionPrefs.magnifier) 1 else 0)
        nativeSetSelAutoGrab(if (com.endpix.nativeapp.ui.SelectionPrefs.autoGrab) 1 else 0)
        nativeSetSelAllLayers(if (selAllLayersState.value) 1 else 0)
        nativeSetStretch(if (stretchModeState.value) 1 else 0)
        nativeSetPerspective(if (SelectionPerspectiveHub.on) 1 else 0)
        nativeSetPlayBrush(if (playBrushState.value) 1 else 0)
        nativeSetOverlay(if (chkOnState.value) 1 else 0, if (gridOnState.value) 1 else 0)
        nativeSetOnion(if (prefs?.getBoolean("onion", false) == true) 1 else 0)
        applyCanvasStyle()
        applyBrush()
    }

    private fun applyCanvasStyle() {
        val s = canvasStyleState.value
        nativeSetCanvasStyle(s.gridW, s.gridH, s.gridColor, s.gridAlphaPct,
            (s.gridLineW * 100f).toInt(), s.chkTile, s.chkA, s.chkB, s.outsideBg)
        nativeSetMagnifier(if (s.magnifier) 1 else 0)
        nativeSetPngCompress(pngCompressState.intValue)
    }

    // ---- UI 状态(Compose) ----
    private val statsState = mutableStateOf("")
    private val layerMetaState = mutableStateOf<List<Pair<String, Int>>>(emptyList())
    private val toolState = mutableIntStateOf(0)
    private val layersState = mutableIntStateOf(8)
    private val activeState = mutableIntStateOf(0)
    private val brushColorState = mutableIntStateOf(0xFF111111.toInt())
    private val brushPxState = mutableFloatStateOf(6f)
    private val brushMaxState = mutableIntStateOf(60)   // 画笔滑杆上限(10/60 两档)
    private val eraserPxState = mutableFloatStateOf(6f)
    private val eraserMaxState = mutableIntStateOf(60)  // 橡皮独立大小/上限
    private val brushAlphaState = mutableIntStateOf(255)
    private val eraseModeState = mutableStateOf(false)
    private val pinchUndoMsState = mutableIntStateOf(3000)   // 双指落下时回滚首指笔画的时限(0=关闭)
    private val shapeTypeState = mutableIntStateOf(0)
    private val measureFixedState = mutableStateOf(false)
    private val polyVertsState = mutableIntStateOf(0)
    private val measurePendingState = mutableStateOf(false)
    // 测距点标签/读数 60Hz 轻量轮询(不是 500ms stats): 起点/中心/终点窗口跟手
    private val measUiState = mutableStateOf(IntArray(12))
    private val shapeFillState = mutableStateOf(false)
    private val perfectLineState = mutableStateOf(false)
    private val leafWState = mutableFloatStateOf(0.33f)
    private val shapeRatioState = mutableStateOf(false)
    private val shapePxState = mutableFloatStateOf(6f)
    private val selAllLayersState = mutableStateOf(false)
    private val selAllFramesState = mutableStateOf(false)
    private val selModeState = mutableIntStateOf(0)
    private val alphaLockState = mutableStateOf(false)
    private val buildupState = mutableStateOf(false)
    private var manualLandscape = false   // 手动横屏模式(只由按钮切; 不再有竖屏锁/自动旋转)
    private val selRectState = mutableStateOf(intArrayOf(0, 0, 0, 0, 0))
    private val selFlagState = mutableIntStateOf(0)
    private val stretchModeState = mutableStateOf(false)
    private val recordOnState = mutableStateOf(false)
    private val recordTabs = HashMap<Int, Boolean>()
    private val recordedFramesState = mutableIntStateOf(0)
    private val timelineOpenState = mutableStateOf(false)

    private val playBrushState = mutableStateOf(false)
    private var timelinePrevView: FloatArray? = null
    private var timelineFitPending = false
    private var timelineFitSeq = 0
    private val minimapOnState = mutableStateOf(false)
    private val minimapBgState = mutableIntStateOf(3)
    private val thumbRevState = mutableIntStateOf(0)
    private val refOnState = mutableStateOf(false)
    private val projectFolderUriState = mutableStateOf<String?>(null)
    private val projectFolderLabelState = mutableStateOf("")
    private val minimapScaleState = mutableFloatStateOf(1f)
    private val refScaleState = mutableFloatStateOf(1f)
    private val minimapXState = mutableFloatStateOf(8f)
    private val minimapYState = mutableFloatStateOf(68f)
    private val refXState = mutableFloatStateOf(-1f)   // <0 = 默认右上角
    private val refYState = mutableFloatStateOf(68f)
    private val refBitmapState = mutableStateOf<android.graphics.Bitmap?>(null)
    private val sigIconBitmapState = mutableStateOf<android.graphics.Bitmap?>(null)
    private val batteryPctState = mutableIntStateOf(-1)
    private val chargingState = mutableStateOf(false)
    private val memPctState = mutableIntStateOf(-1)
    private val batteryRc = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i == null) return
            val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            batteryPctState.intValue = if (lvl >= 0 && scale > 0) lvl * 100 / scale else -1
            chargingState.value = st == BatteryManager.BATTERY_STATUS_CHARGING ||
                st == BatteryManager.BATTERY_STATUS_FULL
        }
    }
    private var prefs: android.content.SharedPreferences? = null

    // 锁屏/息屏 = 可能随时掉电/被杀: 立即同步存当前标签(快照内部 fsync+原子 rename)
    private val screenOffRc = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action != Intent.ACTION_SCREEN_OFF) return
            try {
                if (started) {
                    if (com.endpix.nativeapp.ui.MapHub.visible) mapSaveActive() else saveActiveTab()
                }
                saveTabPrefs()
                saveMapPrefs()
                lastDurableSaveMs = android.os.SystemClock.elapsedRealtime()
            } catch (_: Throwable) { }
        }
    }

    // 首次安装(或清数据后)用打包的默认设置初始化; 老用户已有设置不动.
    // 默认值取自 2026-11-22 USB 主机的当前设置, 已剔除签名图片/签名(sig*)与标签页/浏览器会话.
    private fun seedDefaultSettingsIfEmpty(sp: android.content.SharedPreferences) {
        if (sp.all.isNotEmpty()) return
        try {
            val raw = assets.open("default_settings.json").bufferedReader().use { it.readText() }
            val root = org.json.JSONObject(raw)
            val e = sp.edit()
            for (type in arrayOf("int", "float", "boolean", "string", "long")) {
                val obj = root.optJSONObject(type) ?: continue
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    when (type) {
                        "int" -> e.putInt(k, obj.getInt(k))
                        "float" -> e.putFloat(k, obj.getDouble(k).toFloat())
                        "boolean" -> e.putBoolean(k, obj.getBoolean(k))
                        "string" -> e.putString(k, obj.getString(k))
                        "long" -> e.putLong(k, obj.getLong(k))
                    }
                }
            }
            e.apply()
        } catch (_: Throwable) {
            // 默认设置读失败不影响正常启动
        }
    }
    private val panModeState = mutableStateOf(false)
    private val chkOnState = mutableStateOf(true)
    private val sidePaletteState = mutableStateOf(EP_SIDE_EXT60.copyOf())
    private val palettePresetsState = mutableStateOf<List<PalettePreset>>(emptyList())
    private var presetExportLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var presetImportLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var proxyImportLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var browserFileLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var browserFilesLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var refImageLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var mapExportLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var mapExportId = -1
    private var mapExportPkgLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var mapExportPreviewSeq = 0
    // Ground 未满导出提示只触发一次(同一地图+同样缺失状态); 再次导出直接正常导出
    private var groundExportWarnKey = ""
    // Ground 未填充满闪烁实时同步: 上次刷新 key(地图/图层/统计/地图版本)
    private var groundFlashRefreshKey = ""
    // Ground 未填充区域连续点击切换(按面积从大到小)
    private var groundFocusCycleKey = ""
    private var groundFocusCycleOrder = IntArray(0)
    private var groundFocusCyclePos = -1
    private var groundFocusCycleAt = 0L
    private var bgImageLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var bgPickMap = false
    private var landscapeImageLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var sigIconLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private val pickingState = mutableStateOf(false)
    private var lastPickSeq = 0
    // stats 去掉高频字段后的稳定串/图层元数据原文: 不变就跳过 Regex/字符串解析(空闲 UI 线程省一批)
    private var lastStableStats = ""
    private var lastLayerMetaRaw = ""
    private val gridOnState = mutableStateOf(true)
    private val watermarkState = mutableStateOf(com.endpix.nativeapp.ui.WatermarkSettings())
    private val canvasStyleState = mutableStateOf(com.endpix.nativeapp.ui.CanvasStyleSettings())
    private val uiScalePctState = mutableIntStateOf(100)
    private val pngCompressState = mutableIntStateOf(1)
    private val toolYOffsetState = mutableIntStateOf(0)
    private val sfxOnState = mutableStateOf(true)
    private val noiseMixState = mutableStateOf(com.endpix.nativeapp.ui.NoiseMix())   // 白噪音混音
    private val landscapeModeState = mutableStateOf(false)
    private var screenCaptureCallback: Any? = null
    private val landWmOnState = mutableStateOf(false)
    private val landSigOnState = mutableStateOf(false)
    private var savedViewZoom = 0f
    private var savedViewPanX = 0f
    private var savedViewPanY = 0f
    private var savedViewCenterX = 0f
    private var savedViewCenterY = 0f
    private var preserveViewOnRotate = false
    private var savedViewTabId = -1
    private var hasSavedView = false
    private var fitViewOnNextSurface = false
    private var uiSoundPool: android.media.SoundPool? = null
    private var uiTapSound = 0
    private fun initUiSound() {
        if (uiSoundPool != null) return
        try {
            val attrs = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val sp = android.media.SoundPool.Builder()
                .setMaxStreams(4).setAudioAttributes(attrs).build()
            uiTapSound = sp.load(this, R.raw.ui_tap, 1)
            uiSoundPool = sp
        } catch (_: Throwable) { }
    }

    // Compose/ARGB → 原生画布字节序(A<<24|B<<16|G<<8|R)
    private fun toNativeColor(c: Int): Int =
        (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)

    // 把 RGB(画板色) + alpha(子菜单) + 大小 一次性下发给引擎
    private fun applyBrush() {
        val rgb = toNativeColor(brushColorState.intValue) and 0xFFFFFF
        val native = rgb or (brushAlphaState.intValue shl 24)
        val px = if (toolState.intValue == 2) eraserPxState.floatValue else brushPxState.floatValue
        nativeSetBrush(px, native)
        syncTextFloatColor(rgb)
        applyBrushStyle()
    }

    // 添加文字浮层实时跟随当前调色板/HSV 颜色(原生只在文字浮层存在时生效, 不打断拖动/确认)
    private fun syncTextFloatColor(nativeRgb: Int) {
        try { nativeSetTextColor(nativeRgb and 0xFFFFFF) } catch (_: Throwable) { }
    }

    private fun applyBrushStyle() {
        val p = com.endpix.nativeapp.ui.BrushHub.current()
        try {
            nativeSetBrushStyle(p.shape, p.hardness, p.spacing, p.scatter, p.aspect, p.angle, p.flow)
            nativeSetBrushChain(
                if (com.endpix.nativeapp.ui.BrushHub.chainOn) 1 else 0,
                com.endpix.nativeapp.ui.BrushHub.chainInterval,
                com.endpix.nativeapp.ui.BrushHub.chainDepth
            )
        } catch (_: Throwable) { }
    }

    private fun spanOf(ev: MotionEvent): Float {
        if (ev.pointerCount < 2) return 0f
        val dx = ev.getX(0) - ev.getX(1)
        val dy = ev.getY(0) - ev.getY(1)
        return kotlin.math.hypot(dx, dy)
    }

    private fun focusOf(ev: MotionEvent): Pair<Float, Float> {
        if (ev.pointerCount < 2) return Pair(ev.x, ev.y)
        return Pair((ev.getX(0) + ev.getX(1)) * 0.5f, (ev.getY(0) + ev.getY(1)) * 0.5f)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences("endpix", MODE_PRIVATE)
        com.endpix.nativeapp.ui.AppIconManager.ensureApplied(applicationContext)
        com.endpix.nativeapp.ui.I18n.init(this)
        // 升级后先清掉 pn271/272 留在相册里的可见素材缓存(仅删带 endpix_cache.json 的旧缓存目录)
        Thread { cleanupOldVisibleCaches() }.start()
        // 最近加载的安装包/文件夹快捷路径(去重, 持久化)
        com.endpix.nativeapp.ui.MapHub.recentLoads =
            com.endpix.nativeapp.ui.MapHub.recentFromJson(prefs?.getString("recentLoads", ""))
        com.endpix.nativeapp.ui.MapHub.persistRecentLoads = { list ->
            prefs?.edit()?.putString(
                "recentLoads", com.endpix.nativeapp.ui.MapHub.recentToJson(list)
            )?.apply()
        }
        com.endpix.nativeapp.ui.MapHub.onRecentLoad = { item ->
            try {
                val u = android.net.Uri.parse(item.uri)
                try {
                    contentResolver.takePersistableUriPermission(
                        u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Throwable) { }
                if (item.folder) loadFolderAuto(u) else doLoadFile(u)
            } catch (_: Throwable) {
                android.widget.Toast.makeText(this, i18n("快捷路径已失效"),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
        // 小地图点击: 2.5D 旋转时由原生按同一 bbox 做逆旋转
        com.endpix.nativeapp.ui.MinimapNavHub.convert = { nx, ny ->
            val o = FloatArray(2)
            try { nativeMinimapPoint(nx, ny, o) } catch (_: Throwable) { }
            o
        }
        com.endpix.nativeapp.ui.MinimapNavHub.rotate = { d ->
            try { nativeRotate25D(d) } catch (_: Throwable) { }
        }
        // 小地图: 手动旋转开关(即 2.5D 开关) + 竖向叠层高度滑条
        com.endpix.nativeapp.ui.MinimapNavHub.set25D = { on, depth, dir ->
            try { nativeSet25D(on, depth, dir) } catch (_: Throwable) { }
        }
        // 系统截屏: 立即收起横屏菜单/☰(Android 14+ 有系统回调; 三指截图另有触摸预判)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            try {
                val cb = object : android.app.Activity.ScreenCaptureCallback {
                    override fun onScreenCaptured() {
                        com.endpix.nativeapp.ui.LandscapeRefHub.hideChromeTemporarily(1800L)
                    }
                }
                screenCaptureCallback = cb
                registerScreenCaptureCallback(mainExecutor, cb)
            } catch (_: Throwable) { }
        }
        // 长按撤销/重做按钮连续执行(画布/地图共用)
        com.endpix.nativeapp.ui.UndoRepeatPrefs.on = prefs?.getBoolean("undoRepeatOn", true) ?: true
        com.endpix.nativeapp.ui.UndoRepeatPrefs.persist = { v ->
            prefs?.edit()?.putBoolean("undoRepeatOn", v)?.apply()
        }
        // 灰度观看: 只切屏幕显示, 持久化开关
        com.endpix.nativeapp.ui.GrayViewPrefs.on =
            prefs?.getBoolean("grayViewOn", false) ?: false
        com.endpix.nativeapp.ui.GrayViewPrefs.apply = { v ->
            prefs?.edit()?.putBoolean("grayViewOn", v)?.apply()
            try { if (started) nativeSetGrayView(if (v) 1 else 0) } catch (_: Throwable) { }
        }
        // 地图场景背景/边界: 独立于画布设置, 读档并下发原生渲染
        val mbg = prefs?.getInt("mapBgColor", 0xFF14181E.toInt()) ?: 0xFF14181E.toInt()
        val mbo = prefs?.getBoolean("mapBorderOn", true) ?: true
        val mbc = prefs?.getInt("mapBorderColor", 0xFFFF8A3D.toInt()) ?: 0xFFFF8A3D.toInt()
        val mvp = com.endpix.nativeapp.ui.MapViewPrefs
        mvp.bgColor = mbg
        mvp.borderOn = mbo
        mvp.borderColor = mbc
        mvp.chkOn = prefs?.getBoolean("mapChkOn", true) ?: true
        val savedMapChkCell = prefs?.getInt("mapChkCell", 20) ?: 20
        mvp.chkCell = if (savedMapChkCell == 8) 20 else savedMapChkCell
        mvp.chkA = prefs?.getInt("mapChkA", 0xFF34383Fu.toInt()) ?: 0xFF34383Fu.toInt()
        mvp.chkB = prefs?.getInt("mapChkB", 0xFF272B31u.toInt()) ?: 0xFF272B31u.toInt()
        mvp.gridOn = prefs?.getBoolean("mapGridOn", true) ?: true
        mvp.gridCustomOn = prefs?.getBoolean("mapGridCustomOn", false) ?: false
        mvp.gridCell = (prefs?.getInt("mapGridCell", 20) ?: 20).coerceIn(2, 128)
        // 旧默认网格色为红色; 新版本默认单块网格线灰色(用户自定义过的颜色保留)
        val gridV2 = prefs?.getBoolean("mapGridV2", false) ?: false
        val rawGridColor = prefs?.getInt("mapGridColor", 0xFF808080.toInt()) ?: 0xFF808080.toInt()
        mvp.gridColor = if (!gridV2 && rawGridColor == 0xFFFF3B30.toInt()) 0xFF808080.toInt() else rawGridColor
        if (!gridV2) prefs?.edit()?.putBoolean("mapGridV2", true)?.apply()
        mvp.gridAlpha = prefs?.getFloat("mapGridAlpha", 0.55f) ?: 0.55f
        mvp.gridLineW = prefs?.getFloat("mapGridLineW", 1f) ?: 1f
        mvp.trigLabelsOn = prefs?.getBoolean("mapTrigLabelsOn", true) ?: true
        mvp.trigShowName = prefs?.getBoolean("mapTrigShowName", true) ?: true
        mvp.trigShowType = prefs?.getBoolean("mapTrigShowType", false) ?: false
        mvp.trigShowProps = prefs?.getBoolean("mapTrigShowProps", true) ?: true
        mvp.trigShowXY = prefs?.getBoolean("mapTrigShowXY", false) ?: false
        mvp.trigShowPos = prefs?.getBoolean("mapTrigShowPos", false) ?: false
        // 画布/地图坐标标尺: 两边各自独立(开关/间隔/内向或外向); 旧键 rulerOn/rulerStep 迁移到两边
        fun rulerStepOr(v: Int): Int = if (v in 1..100000) v else 100
        val oldRulerOn = prefs?.getBoolean("rulerOn", true) ?: true
        val oldRulerStep = rulerStepOr(prefs?.getInt("rulerStep", 100) ?: 100)
        com.endpix.nativeapp.ui.RulerPrefs.canvasOn =
            prefs?.getBoolean("rulerCanvasOn", oldRulerOn) ?: oldRulerOn
        com.endpix.nativeapp.ui.RulerPrefs.canvasStep =
            rulerStepOr(prefs?.getInt("rulerCanvasStep", oldRulerStep) ?: oldRulerStep)
        com.endpix.nativeapp.ui.RulerPrefs.canvasOut =
            prefs?.getBoolean("rulerCanvasOut", false) ?: false
        com.endpix.nativeapp.ui.RulerPrefs.mapOn =
            prefs?.getBoolean("rulerMapOn", oldRulerOn) ?: oldRulerOn
        com.endpix.nativeapp.ui.RulerPrefs.mapStep =
            rulerStepOr(prefs?.getInt("rulerMapStep", oldRulerStep) ?: oldRulerStep)
        com.endpix.nativeapp.ui.RulerPrefs.mapOut =
            prefs?.getBoolean("rulerMapOut", false) ?: false
        com.endpix.nativeapp.ui.RulerPrefs.persist = {
            val rp = com.endpix.nativeapp.ui.RulerPrefs
            prefs?.edit()?.putBoolean("rulerCanvasOn", rp.canvasOn)
                ?.putInt("rulerCanvasStep", rp.canvasStep)
                ?.putBoolean("rulerCanvasOut", rp.canvasOut)
                ?.putBoolean("rulerMapOn", rp.mapOn)
                ?.putInt("rulerMapStep", rp.mapStep)
                ?.putBoolean("rulerMapOut", rp.mapOut)
                ?.apply()
        }
        com.endpix.nativeapp.ui.MapHub.showUnitVolume =
            prefs?.getBoolean("mapShowUnitVolume", true) ?: true
        com.endpix.nativeapp.ui.MapHub.onUnitVolumeChanged = { v ->
            prefs?.edit()?.putBoolean("mapShowUnitVolume", v)?.apply()
        }
        com.endpix.nativeapp.ui.MapHub.showUnitRange =
            prefs?.getBoolean("mapShowUnitRange", true) ?: true
        com.endpix.nativeapp.ui.MapHub.onUnitRangeChanged = { v ->
            prefs?.edit()?.putBoolean("mapShowUnitRange", v)?.apply()
        }
        com.endpix.nativeapp.ui.MapHub.brushSize = (prefs?.getInt("mapBrushSize", 1) ?: 1).coerceIn(1, 8)
        com.endpix.nativeapp.ui.MapHub.eraseSize = (prefs?.getInt("mapEraseSize", 1) ?: 1).coerceIn(1, 8)
        com.endpix.nativeapp.ui.MapHub.assembleViewMode =
            (prefs?.getInt("mapAssembleViewMode", 0) ?: 0).coerceIn(0, 2)
        com.endpix.nativeapp.ui.MapHub.onAssembleViewModeChanged = { v ->
            prefs?.edit()?.putInt("mapAssembleViewMode", v)?.apply()
        }
        com.endpix.nativeapp.ui.MapHub.mapLayerViewMode =
            (prefs?.getInt("mapLayerViewMode", 0) ?: 0).coerceIn(0, 2)
        com.endpix.nativeapp.ui.MapHub.onMapLayerViewModeChanged = { v ->
            prefs?.edit()?.putInt("mapLayerViewMode", v)?.apply()
            applyMapLayerViewMode()
        }
        mvp.applyToEngine = { _, _, _, _, _, _, _, _, _, _, _, _, _ ->
            try { if (started) applyMapStyleNative() } catch (_: Throwable) { }
        }
        mvp.persist = { bg, on, bc, chkOn, cell, ca, cb, gOn, gCOn, gCell, gc, ga, gw ->
            prefs?.edit()?.putInt("mapBgColor", bg)?.putBoolean("mapBorderOn", on)
                ?.putInt("mapBorderColor", bc)
                ?.putBoolean("mapChkOn", chkOn)?.putInt("mapChkCell", cell)
                ?.putInt("mapChkA", ca)?.putInt("mapChkB", cb)
                ?.putBoolean("mapGridOn", gOn)?.putBoolean("mapGridCustomOn", gCOn)
                ?.putInt("mapGridCell", gCell)?.putBoolean("mapGridV2", true)
                ?.putInt("mapGridColor", gc)
                ?.putFloat("mapGridAlpha", ga)?.putFloat("mapGridLineW", gw)
                ?.apply()
        }
        mvp.persistLabels = { on, nm, tp, pr, xy, ps ->
            prefs?.edit()?.putBoolean("mapTrigLabelsOn", on)
                ?.putBoolean("mapTrigShowName", nm)?.putBoolean("mapTrigShowType", tp)
                ?.putBoolean("mapTrigShowProps", pr)?.putBoolean("mapTrigShowXY", xy)
                ?.putBoolean("mapTrigShowPos", ps)?.apply()
        }
        // 地图对称绘制: 持久化 + 下发原生引擎
        val symHub = com.endpix.nativeapp.ui.MapSymmetryHub
        symHub.on = prefs?.getBoolean("mapSymOn", false) ?: false
        symHub.mode = if ((prefs?.getInt("mapSymMode", 2) ?: 2) == 4) 4 else 2
        symHub.angle = (prefs?.getFloat("mapSymAngle", 0f) ?: 0f).coerceIn(0f, 180f)
        symHub.applyToEngine = { on, mode, angle ->
            try {
                if (started) nativeMapSetSymmetry(if (on) 1 else 0, mode, angle)
            } catch (_: Throwable) { }
        }
        symHub.persist = { on, mode, angle ->
            prefs?.edit()?.putBoolean("mapSymOn", on)
                ?.putInt("mapSymMode", mode)?.putFloat("mapSymAngle", angle)?.apply()
        }
        // 标签栏显示开关(默认打开): 更多工具「标签栏」直接改全局状态, 这里负责读档+落盘
        com.endpix.nativeapp.ui.TabBarPrefs.visible = prefs?.getBoolean("tabBarVisible", true) ?: true
        com.endpix.nativeapp.ui.TabBarPrefs.persist = { v ->
            prefs?.edit()?.putBoolean("tabBarVisible", v)?.apply()
        }
        initUiSound()   // 预加载 UI 点击音, 第一次点击不延迟
        seedDefaultSettingsIfEmpty(prefs!!)
        recordedFramesState.intValue = countRecordedFrames()
        loadTabPrefs()
        endmceBridgeTabId = prefs?.getInt("endmceBridgeTabId", -1) ?: -1
        if (endmceBridgeTabId >= 0 && tabsState.value.none { it.id == endmceBridgeTabId }) {
            endmceBridgeTabId = -1
            prefs?.edit()?.remove("endmceBridgeTabId")?.apply()
        }
        loadMapPrefs()
        // Base64 地块「画布编辑」关联: 恢复并清理已不存在的画布/地图标签
        com.endpix.nativeapp.ui.Base64EditHub.restore(prefs?.getString("base64CanvasLinks", null))
        com.endpix.nativeapp.ui.Base64EditHub.prune(
            tabsState.value.map { it.id }.toSet(),
            com.endpix.nativeapp.ui.MapHub.tabs.map { it.id }.toSet()
        )
        com.endpix.nativeapp.ui.Base64EditHub.onChange = { saveBase64Links() }
        com.endpix.nativeapp.ui.Base64EditHub.onOpenCanvasEdit = { idx -> openBase64BlockInCanvas(idx) }
        com.endpix.nativeapp.ui.Base64EditHub.onReimportToMap = { link -> reimportBase64CanvasToMap(link) }
        refreshTabSizesAsync()
        com.endpix.nativeapp.ui.TabInfoHub.provider = { id -> buildTabInfo(id) }
        installMapHooks()
        // 缓存列表跨卸载保留: 内部目录为空时从公共 Download/Endpix/cache_projects 恢回复制;
        // 老版本已有缓存没有公共备份的, 启动时补一份
        Thread {
            val n = try { com.endpix.nativeapp.ui.CacheBackup.restore(applicationContext) }
                    catch (_: Throwable) { 0 }
            try { com.endpix.nativeapp.ui.CacheBackup.backupAll(applicationContext) }
            catch (_: Throwable) { }
            if (n > 0) runOnUiThread { com.endpix.nativeapp.ui.ProjectCacheHub.bump() }
        }.start()
        prefs?.let { p ->
            watermarkState.value = com.endpix.nativeapp.ui.WatermarkSettings(
                wmOn = p.getBoolean("wmOn", false),
                wmText = p.getString("wmText", "Endpix") ?: "Endpix",
                wmAlpha = p.getInt("wmAlpha", 20),
                wmColor = p.getInt("wmColor", 0xFFFFFFFF.toInt()),
                wmSize = p.getInt("wmSize", 28),
                sigOn = p.getBoolean("sigOn", false),
                sigText = (p.getString("sigText", "") ?: "").let { st ->
                    val oldBrand = st == "Immersion technology\n浸没制造" ||
                        st == "Immersion technology\nImmersion Manufacturing" ||
                        st == "Immersion technology" || st == "浸没制造"
                    if (st.isEmpty() || st == "Endpix" || oldBrand) i18n("Century Craftsmanship\n世纪工艺") else st
                },
                sigSize = p.getInt("sigSize", 14),
                sigCorner = p.getInt("sigCorner", 3),
                sigBg = p.getInt("sigBg", 0xB21A1A1A.toInt()),
                sigIconPath = p.getString("sigIconPath", "") ?: "",
                sigPortrait = p.getBoolean("sigPortrait", true),
                sigDate = p.getBoolean("sigDate", true),
                sigDistPct = p.getInt("sigDistPct", 0).coerceIn(0, 100)
            )
            com.endpix.nativeapp.ui.ExportHub.wmSize = watermarkState.value.wmSize.coerceIn(8, 96)
            com.endpix.nativeapp.ui.ExportHub.wmColor = watermarkState.value.wmColor
            com.endpix.nativeapp.ui.ExportHub.wmBaseText = watermarkState.value.wmText
            uiScalePctState.intValue = p.getInt("uiScalePct", 100).coerceIn(80, 125)
            com.endpix.nativeapp.ui.TopBarPrefs.centerY = p.getInt("TopBarCenterY", 0).coerceIn(0, 320)
            com.endpix.nativeapp.ui.TopBarPrefs.onCenterY = { v ->
                prefs?.edit()?.putInt("TopBarCenterY", v)?.apply()
            }
            com.endpix.nativeapp.ui.TopBarPrefs.hidePerf = p.getBoolean("hidePerfBar", false)
            com.endpix.nativeapp.ui.TopBarPrefs.hideBattery = p.getBoolean("hideBatteryRing", false)
            com.endpix.nativeapp.ui.TopBarPrefs.onHidePerf = { v ->
                prefs?.edit()?.putBoolean("hidePerfBar", v)?.apply()
            }
            com.endpix.nativeapp.ui.TopBarPrefs.onHideBattery = { v ->
                prefs?.edit()?.putBoolean("hideBatteryRing", v)?.apply()
            }
            com.endpix.nativeapp.ui.SelectionPrefs.holdMs =
                p.getInt("selHoldMs", 1000).coerceIn(200, 3000)
            com.endpix.nativeapp.ui.SelectionPrefs.onHoldMs = { ms ->
                prefs?.edit()?.putInt("selHoldMs", ms)?.apply()
                if (started) {
                    try { nativeSetSelHoldMs(ms) } catch (_: Throwable) { }
                }
            }
            com.endpix.nativeapp.ui.SelectionPrefs.magnifier =
                p.getBoolean("selMagnifier", true)
            com.endpix.nativeapp.ui.SelectionPrefs.onMagnifier = { on ->
                prefs?.edit()?.putBoolean("selMagnifier", on)?.apply()
                if (started) {
                    try { nativeSetSelMagnifier(if (on) 1 else 0) } catch (_: Throwable) { }
                }
            }
            com.endpix.nativeapp.ui.SelectionPrefs.autoGrab =
                p.getBoolean("selAutoGrab", false)
            com.endpix.nativeapp.ui.SelectionPrefs.onAutoGrab = { on ->
                prefs?.edit()?.putBoolean("selAutoGrab", on)?.apply()
                if (started) {
                    try { nativeSetSelAutoGrab(if (on) 1 else 0) } catch (_: Throwable) { }
                }
            }
            pngCompressState.intValue = p.getInt("pngCompress", 1).coerceIn(0, 2)
            // 旧 toolYOffset(px 档位 0/30/60/90) → 新百分比 -50..50 (0=居中)
            val oldToolY = p.getInt("toolYOffset", 0)
            val migToolY = if (oldToolY != 0) (oldToolY / 6).coerceIn(-50, 50) else 0
            toolYOffsetState.intValue = p.getInt("toolYOffsetPct", migToolY).coerceIn(-50, 50)
            sfxOnState.value = p.getBoolean("sfxOn", true)
            com.endpix.nativeapp.ui.UiFeedback.init(this)
            com.endpix.nativeapp.ui.UiFeedback.enabled = sfxOnState.value
            noiseMixState.value = com.endpix.nativeapp.ui.NoiseMix(
                // 白噪音暂时停用: 即使旧偏好是开也不启动
                on = com.endpix.nativeapp.ui.FeatureGate.WHITE_NOISE && p.getBoolean("noiseOn", false),
                master = p.getFloat("noiseMaster", 0.65f).coerceIn(0f, 1f),
                rain = p.getFloat("noiseRain", 0.5f).coerceIn(0f, 1f),
                wind = p.getFloat("noiseWind", 0f).coerceIn(0f, 1f),
                waves = p.getFloat("noiseWaves", 0f).coerceIn(0f, 1f),
                fire = p.getFloat("noiseFire", 0f).coerceIn(0f, 1f),
                colorLevel = p.getFloat("noiseColorLevel", 0f).coerceIn(0f, 1f),
                bands = run {
                    val raw = p.getString("noiseBands", "") ?: ""
                    val v = raw.split(',').mapNotNull { it.toFloatOrNull() }
                    if (v.size >= 8) v.map { it.coerceIn(0f, 1.5f) }
                    else List(8) { 1f }
                },
                ieq = p.getInt("noiseIeq", 0).coerceIn(0, 2),
                width = p.getInt("noiseWidth", 2).coerceIn(0, 3),
                speed = p.getInt("noiseSpeed", 1).coerceIn(0, 2),
                scene = p.getInt("noiseScene", -1),
                speechBlock = p.getBoolean("noiseSpeechBlock", false),
                animOn = p.getBoolean("noiseAnimOn", false),
                animMode = p.getInt("noiseAnimMode", 0).coerceIn(0, 1),
                animCount = p.getInt("noiseAnimCount", 2).coerceIn(1, 4),
                animSpeed = p.getInt("noiseAnimSpeed", 3).coerceIn(0, 6),
                animLow = p.getFloat("noiseAnimLow", 0.5f).coerceIn(0f, 2f),
                animHigh = p.getFloat("noiseAnimHigh", 1.25f).coerceIn(0f, 2f),
                binaural = p.getInt("noiseBinaural", 0).coerceIn(0, 2),
                beatHz = p.getInt("noiseBeatHz", 10).coerceIn(1, 40),
                binauralLevel = p.getFloat("noiseBinLevel", 0f).coerceIn(0f, 1f),
                sleepMin = p.getInt("noiseSleepMin", 0).coerceIn(0, 180),
                fx = p.getInt("noiseFx", 0).coerceIn(0, 8),
                fxLevel = p.getFloat("noiseFxLevel", 0f).coerceIn(0f, 1f),
                tone = p.getInt("noiseTone", 0).coerceIn(0, 6),
                toneLevel = p.getFloat("noiseToneLevel", 0f).coerceIn(0f, 1f),
                solfeggioHz = p.getInt("noiseSolfeggio", 528),
            )
            canvasStyleState.value = com.endpix.nativeapp.ui.CanvasStyleSettings(
                gridW = p.getInt("csGridW", 10),
                gridH = p.getInt("csGridH", 10),
                gridColor = p.getInt("csGridColor", 0xFFFF0000.toInt()),
                gridAlphaPct = p.getInt("csGridAlpha", 60),
                gridLineW = p.getFloat("csGridLineW", 0.75f),
                chkTile = p.getInt("csChkTile", 10),
                chkA = p.getInt("csChkA", 0xFFCCCCCC.toInt()),
                chkB = p.getInt("csChkB", 0xFFFFFFFF.toInt()),
                outsideBg = p.getInt("csOutsideBg", 0xFF0D1117.toInt()),
                magnifier = p.getBoolean("csMagnifier", true)
            )
            com.endpix.nativeapp.ui.CanvasStyleHub.style = canvasStyleState.value
            // 后台/进程恢复: 工具、笔刷、叠色、图形、选择与时间轴等全部 UI 状态
            toolState.intValue = p.getInt("uiTool", 0).coerceIn(0, 5)
            brushColorState.intValue = p.getInt("uiBrushColor", 0xFF111111.toInt())
            brushAlphaState.intValue = p.getInt("uiBrushAlpha", 255).coerceIn(0, 255)
            brushPxState.floatValue = p.getFloat("uiBrushPx", 6f).coerceIn(0.5f, 100f)
            brushMaxState.intValue = p.getInt("uiBrushMax", 60).coerceIn(10, 200)
            eraserPxState.floatValue = p.getFloat("uiEraserPx", 6f).coerceIn(0.5f, 100f)
            eraserMaxState.intValue = p.getInt("uiEraserMax", 60).coerceIn(10, 200)
            eraseModeState.value = p.getBoolean("uiEraseMode", false)
            perfectLineState.value = p.getBoolean("uiPerfectLine", false)
            buildupState.value = p.getBoolean("uiBuildup", false)
            alphaLockState.value = p.getBoolean("uiAlphaLock", false)
            // 裁剪工具栏「透明叠加」默认关; 记住上次选择并下发引擎
            com.endpix.nativeapp.ui.SelectionBlendHub.alphaOverlay =
                p.getBoolean("selAlphaOverlay", false)
            com.endpix.nativeapp.ui.SelectionBlendHub.onSet = { on ->
                prefs?.edit()?.putBoolean("selAlphaOverlay", on)?.apply()
                try { nativeSetSelectionAlphaOverlay(if (on) 1 else 0) } catch (_: Throwable) { }
            }
            // 框选「透视变形」: 与拉伸旋转互斥; 记住上次模式并下发引擎
            SelectionPerspectiveHub.on = p.getBoolean("uiPerspective", false)
            if (SelectionPerspectiveHub.on) stretchModeState.value = false
            SelectionPerspectiveHub.onSet = { on ->
                if (on) {
                    stretchModeState.value = false
                    nativeSetStretch(0)
                    prefs?.edit()?.putBoolean("uiStretch", false)?.apply()
                }
                nativeSetPerspective(if (on) 1 else 0)
                prefs?.edit()?.putBoolean("uiPerspective", on)?.apply()
            }
                            shapeTypeState.intValue = p.getInt("uiShapeType", 0).coerceIn(0, 10)
            shapeFillState.value = p.getBoolean("uiShapeFill", false)
            shapeRatioState.value = p.getBoolean("uiShapeRatio", false)
            shapePxState.floatValue = p.getFloat("uiShapePx", 6f).coerceIn(0.5f, 100f)
            leafWState.floatValue = p.getFloat("uiLeafW", 0.33f).coerceIn(0.05f, 1f)
            selAllLayersState.value = p.getBoolean("uiSelAllLayers", false)
            selAllFramesState.value = p.getBoolean("uiSelAllFrames", false)
            stretchModeState.value = p.getBoolean("uiStretch", false)
            if (SelectionPerspectiveHub.on) stretchModeState.value = false
            playBrushState.value = p.getBoolean("uiPlayBrush", false)
            selModeState.intValue = p.getInt("uiSelMode", 0).coerceIn(0, 2)
            chkOnState.value = p.getBoolean("uiChk", true)
            gridOnState.value = p.getBoolean("uiGrid", true)
            // 左下快捷键: 旧项目 key ScShort/ScLong; 默认短按=网格线, 长按=重回中心
            com.endpix.nativeapp.ui.ShortcutPrefs.shortId = com.endpix.nativeapp.ui.ShortcutPrefs.normalize(
                p.getString("ScShort", null), "grid")
            com.endpix.nativeapp.ui.ShortcutPrefs.longId = com.endpix.nativeapp.ui.ShortcutPrefs.normalize(
                p.getString("ScLong", null), "recenter")
            com.endpix.nativeapp.ui.ShortcutPrefs.persist = { s, l ->
                prefs?.edit()?.putString("ScShort", s)?.putString("ScLong", l)?.apply()
            }
            timelineOpenState.value = p.getBoolean("uiTimelineOpen", false)
            com.endpix.nativeapp.ui.TimelineHub.fitOnOpen = p.getBoolean("tlFitView", true)
            com.endpix.nativeapp.ui.TimelineHub.persistFit = { v ->
                prefs?.edit()?.putBoolean("tlFitView", v)?.apply()
            }
            // 时间轴快速刷新: 面板打开时 40ms 读一次引擎 tick, 播放/切帧高亮不再等 500ms stats
            com.endpix.nativeapp.ui.TimelineHub.tickProvider = { nativeTimelineTick() }
            // 时间轴面板首帧量出真实高度后: 若刚打开且尚未按真实高度摆好画布, 再精确 fit 一次
            com.endpix.nativeapp.ui.TimelineHub.onPanelMeasured = { _ ->
                if (timelineOpenState.value && com.endpix.nativeapp.ui.TimelineHub.fitOnOpen &&
                    timelineFitPending && started) {
                    timelineFitPending = false
                    timelineFitSeq++
                    fitCanvasAboveTimeline()
                }
            }
            minimapOnState.value = p.getBoolean("uiMinimapOn", false)
            minimapBgState.intValue = p.getInt("uiMinimapBg", 3).let { if (it in 1..3) it else 3 }
            refOnState.value = p.getBoolean("uiRefOn", false)
            minimapScaleState.floatValue = p.getFloat("uiMinimapScale", 1f).coerceIn(0.8f, 1.8f)
            refScaleState.floatValue = p.getFloat("uiRefScale", 1f).coerceIn(0.8f, 1.8f)
            minimapXState.floatValue = p.getFloat("uiMinimapX", 8f)
            minimapYState.floatValue = p.getFloat("uiMinimapY", 68f)
            refXState.floatValue = p.getFloat("uiRefX", -1f)
            refYState.floatValue = p.getFloat("uiRefY", 68f)
            recordOnState.value = p.getBoolean("uiRecordOn", false)
            p.getString("projectFolderUri", null)?.let {
                projectFolderUriState.value = it
                projectFolderLabelState.value = projectFolderLabel(it)
            }
        }
        migrateLegacyRecordDir()
        loadSavedReferenceImage()
        loadSavedSigIcon()
        // 横屏额外图片: 选择/显示开关持久化(横屏 ☰ 的「放置图片」「显示图片」直接读全局 hub)
        com.endpix.nativeapp.ui.LandscapeRefHub.pick = {
            landscapeImageLauncher?.launch(arrayOf("image/*"))
        }
        com.endpix.nativeapp.ui.LandscapeRefHub.persistVisible = { v ->
            prefs?.edit()?.putBoolean("landscapeRefOn", v)?.apply()
        }
        com.endpix.nativeapp.ui.LandscapeRefHub.visible =
            prefs?.getBoolean("landscapeRefOn", false) ?: false
        com.endpix.nativeapp.ui.LandscapeRefHub.persistPinned = { v ->
            prefs?.edit()?.putBoolean("landscapeRefPinned", v)?.apply()
        }
        com.endpix.nativeapp.ui.LandscapeRefHub.pinned =
            prefs?.getBoolean("landscapeRefPinned", false) ?: false
        // 横屏图片变换(大小/旋转/位置)持久化: 进横屏/重启不再重置回默认值
        com.endpix.nativeapp.ui.LandscapeRefHub.persistTransform = { sc, rot, ox, oy ->
            prefs?.edit()
                ?.putFloat("landscapeRefScale", sc)
                ?.putFloat("landscapeRefRot", rot)
                ?.putFloat("landscapeRefX", ox)
                ?.putFloat("landscapeRefY", oy)
                ?.apply()
        }
        com.endpix.nativeapp.ui.LandscapeRefHub.restoreTransform(
            prefs?.getFloat("landscapeRefScale", 1f) ?: 1f,
            prefs?.getFloat("landscapeRefRot", 0f) ?: 0f,
            prefs?.getFloat("landscapeRefX", 0f) ?: 0f,
            prefs?.getFloat("landscapeRefY", 0f) ?: 0f
        )
        // 横屏单指拖屏幕视口(图片范围外): 画布/地图场景都由引擎 action 5 平移
        com.endpix.nativeapp.ui.LandscapeRefHub.panBy = { dx, dy ->
            if (started) try { nativePan(dx, dy) } catch (_: Throwable) { }
        }
        loadSavedLandscapeImage()
        // 单项目模式: 打开/新建/模板/缓存都替换当前标签的画布
        com.endpix.nativeapp.ui.SingleProjectPrefs.on =
            prefs?.getBoolean("singleProjectMode", false) ?: false
        com.endpix.nativeapp.ui.SingleProjectPrefs.persist = { v ->
            prefs?.edit()?.putBoolean("singleProjectMode", v)?.apply()
        }
        // 自动检查更新(默认开): 每次进入应用检查 GitHub Releases, 有更新弹提示
        com.endpix.nativeapp.ui.UpdatePrefs.autoCheck =
            prefs?.getBoolean("autoUpdateCheck", true) ?: true
        com.endpix.nativeapp.ui.UpdatePrefs.onAutoCheck = { v ->
            prefs?.edit()?.putBoolean("autoUpdateCheck", v)?.apply()
        }
        // 导出水印(只作用于导出, 不写回画布): 记住上次开关/文字/透明度
        com.endpix.nativeapp.ui.ExportHub.wmOn =
            prefs?.getBoolean("exportWmOn", false) ?: false
        com.endpix.nativeapp.ui.ExportHub.wmText =
            prefs?.getString("exportWmText", "") ?: ""
        com.endpix.nativeapp.ui.ExportHub.wmAlpha =
            (prefs?.getInt("exportWmAlpha", 35) ?: 35).coerceIn(0, 100)
        com.endpix.nativeapp.ui.ExportHub.wmSize =
            (prefs?.getInt("exportWmSize", com.endpix.nativeapp.ui.ExportHub.wmSize)
                ?: com.endpix.nativeapp.ui.ExportHub.wmSize).coerceIn(8, 96)
        com.endpix.nativeapp.ui.ExportHub.wmDensity =
            (prefs?.getInt("exportWmDensity", 100) ?: 100).coerceIn(20, 300)
        // 导出预览底(仿小地图背景模式): 0=棋盘格 1=A色 2=B色 3=深色
        com.endpix.nativeapp.ui.ExportHub.previewBg =
            (prefs?.getInt("exportPreviewBg", 0) ?: 0).coerceIn(0, 3)
        com.endpix.nativeapp.ui.ExportHub.chkA = canvasStyleState.value.chkA
        com.endpix.nativeapp.ui.ExportHub.chkB = canvasStyleState.value.chkB
        com.endpix.nativeapp.ui.ExportHub.onPreviewBg = { v ->
            prefs?.edit()?.putInt("exportPreviewBg", v.coerceIn(0, 3))?.apply()
        }
        // 裁剪目标: 裁剪导出 / 新标签打开
        com.endpix.nativeapp.ui.CropExportHub.onRequest = { requestCropExport() }
        com.endpix.nativeapp.ui.CropExportHub.onNewTab = { openCropAsNewTab() }
        com.endpix.nativeapp.ui.CropExportHub.onStartExport = { scale ->
            com.endpix.nativeapp.ui.ExportHub.pendingScale = scale
            exportPngLauncher?.launch("endpix_crop.png")
        }
        // 画笔预设/顶级笔刷系统: 启用状态、参数持久化并下发引擎
        com.endpix.nativeapp.ui.BrushHub.loadPreset(
            (prefs?.getInt("brushPreset", 0) ?: 0).coerceIn(
                0, com.endpix.nativeapp.ui.BrushHub.presets.size - 1)
        )
        com.endpix.nativeapp.ui.BrushHub.loadStyle(
            prefs?.getString("brushStyle", null),
            prefs?.getBoolean("brushAdvanced", false) ?: false
        )
        com.endpix.nativeapp.ui.BrushHub.onApply = {
            prefs?.edit()
                ?.putInt("brushPreset", com.endpix.nativeapp.ui.BrushHub.index)
                ?.putBoolean("brushAdvanced", com.endpix.nativeapp.ui.BrushHub.enabled)
                ?.putString("brushStyle", com.endpix.nativeapp.ui.BrushHub.styleCsv())
                ?.apply()
            applyBrushStyle()
        }
        registerReceiver(batteryRc, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        androidx.core.content.ContextCompat.registerReceiver(
            this, screenOffRc, IntentFilter(Intent.ACTION_SCREEN_OFF),
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED
        )
        // 调试脚本广播(adb): am broadcast -a com.endpix.DEBUG_SCRIPT -p com.endpix.nativeapp
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            object : android.content.BroadcastReceiver() {
                override fun onReceive(ctx: android.content.Context, intent: android.content.Intent) {
                    try {
                        val f = java.io.File(getExternalFilesDir(null), "debug.txt")
                        if (!f.exists()) return
                        val txt = f.readText()
                        if (txt.isBlank()) return
                        val logFile = java.io.File(getExternalFilesDir(null), "debug.log")
                        if (txt.trim() == "proxybatch") {
                            logFile.appendText("proxybatch start\n")
                            com.endpix.nativeapp.ui.ProxyHub.debugBatchInfo(ctx, logFile)
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "proxyclear") {
                            com.endpix.nativeapp.ui.ProxyHub.clearImported(ctx)
                            logFile.appendText("proxyclear\n")
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "statdump") {
                            logFile.appendText("statdump " + statsState.value + "\n")
                            f.writeText("")
                            return
                        }
                        if (txt.trim().startsWith("minetest")) {
                            try {
                                val hub = com.endpix.nativeapp.ui.MapHub
                                val mode = txt.trim().split(" ").getOrNull(1) ?: "on"
                                if (mode == "off") {
                                    hub.refreshTileProps()
                                } else {
                                    val props = hub.tsTileProps
                                    val old = props[677].orEmpty()
                                    if (old.none { it.name.equals("res_pool", true) }) {
                                        hub.tsTileProps = props + (677 to (old +
                                            com.endpix.nativeapp.ui.TsTileProp("res_pool", "")))
                                    }
                                }
                                val n = com.endpix.nativeapp.ui.MapMinimapExport.findMineMarkers().size
                                logFile.appendText("minetest $mode markers=$n\n")
                            } catch (t: Throwable) {
                                logFile.appendText("minetest err $t\n")
                            }
                            f.writeText("")
                            return
                        }
                        if (txt.trim().startsWith("mapfillground")) {
                            try {
                                val hub = com.endpix.nativeapp.ui.MapHub
                                val gl = hub.groundLayer
                                val tid = txt.trim().split(" ").getOrNull(1)?.toIntOrNull() ?: 3
                                val sz = nativeMapSize()
                                if (gl >= 0 && sz != null && sz.size >= 2) {
                                    nativeMapFillRect(gl, 0, 0, sz[0] - 1, sz[1] - 1, tid)
                                    logFile.appendText("mapfillground $gl ${sz[0]}x${sz[1]} tile=$tid\n")
                                } else {
                                    logFile.appendText("mapfillground no-ground gl=$gl\n")
                                }
                            } catch (_: Throwable) { }
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "histtest") {
                            try {
                                val base = java.io.File(getExternalFilesDir(null), "hist_selftest").absolutePath
                                val res = nativeMapHistSelfTest(base)
                                logFile.appendText("histtest " + res + "\n")
                            } catch (e: Throwable) {
                                logFile.appendText("histtest err " + e + "\n")
                            }
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "mapdump") {
                            try {
                                val src = mapActiveFile()
                                if (src != null && src.exists()) {
                                    val dst = java.io.File(getExternalFilesDir(null), "map_dump.emap")
                                    src.copyTo(dst, overwrite = true)
                                    logFile.appendText("mapdump " + src.length() + " -> " + dst.length() + "\n")
                                } else {
                                    logFile.appendText("mapdump: no active map\n")
                                }
                            } catch (e: Throwable) {
                                logFile.appendText("mapdump err " + e + "\n")
                            }
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "mapbig") {
                            logFile.appendText("mapbig start\n")
                            try {
                                val bmp = com.endpix.nativeapp.ui.MapHub.tileset
                                if (bmp == null) {
                                    logFile.appendText("mapbig abort: no tileset loaded\n")
                                } else {
                                    mapNewTab(512, 512, 16, 16, 2)
                                    importMapTileset(bmp, 16, 16, 0, 0, 8)
                                    handler.postDelayed({
                                        try {
                                            nativeMapFillRect(0, 0, 0, 511, 511, 1)
                                            nativeMapFillRect(1, 200, 200, 311, 311, 17)
                                            mapSaveActive()
                                            logFile.appendText("mapbig paint ok\n")
                                        } catch (e: Throwable) {
                                            logFile.appendText("mapbig paint err " + e + "\n")
                                        }
                                    }, 2500L)
                                    logFile.appendText("mapbig created\n")
                                }
                            } catch (e: Throwable) {
                                logFile.appendText("mapbig err " + e + "\n")
                            }
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "maptest") {
                            logFile.appendText("maptest start\n")
                            try {
                                if (com.endpix.nativeapp.ui.MapHub.tabs.isNotEmpty()) {
                                    logFile.appendText("maptest abort: maps exist\n")
                                } else {
                                    mapNewTab(64, 64, 16, 16, 2)
                                    val bmp = android.graphics.Bitmap.createBitmap(
                                        128, 128, android.graphics.Bitmap.Config.ARGB_8888
                                    )
                                    val cvs = android.graphics.Canvas(bmp)
                                    val p = android.graphics.Paint()
                                    for (row in 0 until 8) for (col in 0 until 8) {
                                        p.style = android.graphics.Paint.Style.FILL
                                        p.color = 0xFF000000.toInt() or ((40 + row * 24) shl 16) or
                                            ((60 + col * 24) shl 8) or 0x90
                                        cvs.drawRect(col * 16f, row * 16f, (col + 1) * 16f, (row + 1) * 16f, p)
                                        p.style = android.graphics.Paint.Style.STROKE
                                        p.strokeWidth = 1f
                                        p.color = 0xFFFFFFFF.toInt()
                                        cvs.drawRect(col * 16f + 0.5f, row * 16f + 0.5f,
                                            (col + 1) * 16f - 0.5f, (row + 1) * 16f - 0.5f, p)
                                    }
                                    importMapTileset(bmp, 16, 16, 0, 0, 8)
                                    handler.postDelayed({
                                        try {
                                            nativeMapFillRect(0, 0, 0, 63, 31, 1)
                                            nativeMapFillRect(0, 0, 32, 63, 63, 9)
                                            nativeMapFillRect(1, 20, 20, 43, 43, 17)
                                            refreshMapInfo()
                                            mapSaveActive()
                                            logFile.appendText("maptest paint ok\n")
                                        } catch (e: Throwable) {
                                            logFile.appendText("maptest paint err " + e + "\n")
                                        }
                                    }, 2000L)
                                    logFile.appendText("maptest created\n")
                                }
                            } catch (e: Throwable) {
                                logFile.appendText("maptest err " + e + "\n")
                            }
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "samdump" || txt.trim().startsWith("samdump ")) {
                            // 调试: 合成样例到 sam_test.wav, 供电脑端分析音高轮廓; 可带任意文本
                            val sample = txt.trim().removePrefix("samdump").trim()
                                .ifBlank { i18n("妈麻马骂，123个。Hello, I am Sam.") }
                            logFile.appendText("samdump start len=" + sample.length + "\n")
                            val dump = java.io.File(getExternalFilesDir(null), "sam_test.wav")
                            Thread {
                                try {
                                    val pcm = samSynthesize(sample, 64, 72, 128, 128)
                                    dump.writeBytes(samWavBytes(pcm))
                                    logFile.appendText("samdump ok bytes=" + pcm.size + "\n")
                                } catch (e: Throwable) {
                                    logFile.appendText("samdump err " + e + "\n")
                                }
                            }.start()
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "ldtk" || txt.trim() == "ldtk dlg") {
                            try {
                                val lf = java.io.File(getExternalFilesDir(null), "test.ldtk")
                                val pf = java.io.File(getExternalFilesDir(null), "test_tileset.png")
                                val p = com.endpix.nativeapp.ui.LdtkImport.parseText(lf.readText(), lf.name)
                                val lv = p.levels.firstOrNull { it.unsupported == null }
                                if (lv == null) {
                                    logFile.appendText("ldtk no supported level" + (10.toChar()).toString())
                                } else {
                                    val bmp = android.graphics.BitmapFactory.decodeFile(pf.absolutePath)
                                    if (bmp == null) {
                                        logFile.appendText("ldtk tileset decode fail" + (10.toChar()).toString())
                                    } else {
                                        com.endpix.nativeapp.ui.LdtkImport.pending = p
                                        if (txt.trim() == "ldtk dlg") {
                                            com.endpix.nativeapp.ui.LdtkImport.selected = null
                                            com.endpix.nativeapp.ui.MapHub.showLdtkLevels = true
                                            logFile.appendText("ldtk dialog levels=" + p.levels.size +
                                                (10.toChar()).toString())
                                        } else {
                                            com.endpix.nativeapp.ui.LdtkImport.selected = lv
                                            logFile.appendText("ldtk import " + lv.identifier + " " +
                                                lv.wTiles + "x" + lv.hTiles + " layers=" + lv.layers.size +
                                                (10.toChar()).toString())
                                            runOnUiThread { importLdtkLevel(bmp) }
                                        }
                                    }
                                }
                            } catch (e: Throwable) {
                                logFile.appendText("ldtk err " + e + (10.toChar()).toString())
                            }
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "mapclear") {
                            val ids = com.endpix.nativeapp.ui.MapHub.tabs.map { it.id }
                            logFile.appendText("mapclear n=" + ids.size + (10.toChar()).toString())
                            runOnUiThread { for (id in ids) mapCloseTab(id) }
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "maptabs") {
                            val sb = StringBuilder()
                            for (t in com.endpix.nativeapp.ui.MapHub.tabs)
                                sb.append("maptab id=").append(t.id).append(" name=").append(t.name)
                                    .append(" ").append(t.wTiles).append("x").append(t.hTiles)
                                    .append(" vis=").append(com.endpix.nativeapp.ui.MapHub.visible)
                                    .append(" active=").append(com.endpix.nativeapp.ui.MapHub.activeId)
                                    .append("\n")
                            logFile.appendText(sb.toString())
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "mapb64") {
                            try {
                                val bf = java.io.File(getExternalFilesDir(null), "b64.txt")
                                val b64 = if (bf.exists()) bf.readText() else ""
                                runOnUiThread {
                                    com.endpix.nativeapp.ui.MapHub.base64Text = b64.trim()
                                    com.endpix.nativeapp.ui.MapHub.showBase64 = true
                                }
                                logFile.appendText("mapb64 len=" + b64.length + (10.toChar()).toString())
                            } catch (e: Throwable) {
                                logFile.appendText("mapb64 err " + e + (10.toChar()).toString())
                            }
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "tabdims") {                            val sb = StringBuilder()
                            for (t in tabsState.value) {
                                val v = try { nativeSnapshotDims(tabFile(t.id).absolutePath) } catch (_: Throwable) { null }
                                val f2 = tabFile(t.id)
                                sb.append("tabdims id=").append(t.id)
                                    .append(" exists=").append(if (f2.exists()) 1 else 0)
                                    .append(" len=").append(if (f2.exists()) f2.length() else 0)
                                    .append(" dims=").append(v?.joinToString(",") ?: "null")
                                    .append(" cached=").append(tabSizesState[t.id]?.let { "${it.first}x${it.second}" } ?: "-")
                                    .append("\n")
                            }
                            logFile.appendText(sb.toString())
                            f.writeText("")
                            return
                        }
                        val jscmd = txt.trim()
                        if (jscmd.startsWith("openreplay ")) {
                            val id = jscmd.removePrefix("openreplay ").trim()
                            logFile.appendText("openreplay $id\n")
                            f.writeText("")
                            openCachedReplay(id)
                            return
                        }
                        if (jscmd.startsWith("js ")) {
                            val code = jscmd.removePrefix("js ")
                            com.endpix.nativeapp.ui.BrowserHub.webView?.evaluateJavascript(code) { r ->
                                try { logFile.appendText("js=" + r + (13.toChar()).toString() + (10.toChar()).toString()) } catch (_: Throwable) { }
                            }
                            f.writeText("")
                            return
                        }
                        if (txt.trim() == "browserurl") {
                            logFile.appendText(
                                "browserurl=" + com.endpix.nativeapp.ui.BrowserHub.url +
                                    " err=" + com.endpix.nativeapp.ui.BrowserHub.error + "\n"
                            )
                            f.writeText("")
                            return
                        }
                        val bcmd = txt.trim()
                        if (bcmd.startsWith("browser ")) {
                            val u = bcmd.removePrefix("browser ").trim()
                            com.endpix.nativeapp.ui.BrowserHub.open(this@MainActivity)
                            com.endpix.nativeapp.ui.BrowserHub.navigate(u)
                            logFile.appendText("browser -> $u\n")
                            f.writeText("")
                            return
                        }
                        if (bcmd.startsWith("loadfile ")) {
                            val p = bcmd.removePrefix("loadfile ").trim()
                            logFile.appendText("loadfile -> $p\n")
                            f.writeText("")
                            doLoadFile(android.net.Uri.fromFile(java.io.File(p)))
                            return
                        }
                        if (nativeDebugScript(txt, logFile.absolutePath)) f.writeText("")
                    } catch (_: Throwable) { }
                }
            },
            IntentFilter("com.endpix.DEBUG_SCRIPT"),
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED
        )
        // 形状渐变面板(方形/圆形)回调: 换预设/应用/取消
        com.endpix.nativeapp.ui.GradHub.onPreset = { p -> try { nativeGradPreset(p) } catch (_: Throwable) { } }
        com.endpix.nativeapp.ui.GradHub.onRange = { p -> try { nativeGradRange(p) } catch (_: Throwable) { } }
        com.endpix.nativeapp.ui.GradHub.onAngle = { d -> try { nativeGradAngle(d) } catch (_: Throwable) { } }
        com.endpix.nativeapp.ui.GradHub.onPos = { p -> try { nativeGradPos(p) } catch (_: Throwable) { } }
        com.endpix.nativeapp.ui.GradHub.onApply = { try { nativeGradApply() } catch (_: Throwable) { } }
        com.endpix.nativeapp.ui.GradHub.onCancel = { try { nativeGradCancel() } catch (_: Throwable) { } }
        // 回放: 直接复用项目画布的 native 视口(平移/缩放/旋转跟随)
        com.endpix.nativeapp.ui.ReplayViewOps.rect = {
            try { if (started) nativeCanvasRect() else intArrayOf() } catch (_: Throwable) { intArrayOf() }
        }
        com.endpix.nativeapp.ui.ReplayViewOps.zoom = { f, x, y ->
            try { if (started) nativeZoom(f, x, y) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.ReplayViewOps.pan = { dx, dy ->
            try { if (started) nativePan(dx, dy) } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.ReplayViewOps.fit = {
            try { if (started) nativeZoomFit() } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.ReplayViewOps.setFrame = { bmp ->
            try {
                if (started) {
                    if (!com.endpix.nativeapp.ui.ReplayHub.visible) {
                        // 退出回放后残留的协程帧推送不能盖住项目画布, 直接清理
                        nativeReplayClear()
                    } else if (bmp == null || bmp.width <= 0 || bmp.height <= 0) {
                        nativeReplaySetFrame(1, 1, intArrayOf(0))
                    } else {
                        val w = bmp.width; val h = bmp.height
                        val px = IntArray(w * h)
                        bmp.getPixels(px, 0, w, 0, 0, w, h)
                        // Bitmap 是 ARGB(0xAARRGGBB), 显示缓冲/原生画布按 ABGR 字节序(R 在低字节)
                        for (i in px.indices) {
                            val c = px[i]
                            px[i] = (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or
                                    ((c ushr 16) and 0xFF)
                        }
                        nativeReplaySetFrame(w, h, px)
                    }
                }
            } catch (_: Throwable) { }
        }
        com.endpix.nativeapp.ui.ReplayViewOps.clearFrame = {
            try { if (started) nativeReplayClear() } catch (_: Throwable) { }
        }
        // 缓存项目: 关闭标签/设置导出时保留完整快照, 缓存列表里打开
        com.endpix.nativeapp.ui.ProjectCacheHub.saveActive = { cb -> saveActiveTabToCache(cb) }
        com.endpix.nativeapp.ui.ProjectCacheHub.open = { id -> openCachedProject(id) }
        com.endpix.nativeapp.ui.ProjectCacheHub.openReplay = { id -> openCachedReplay(id) }
        com.endpix.nativeapp.ui.ProjectCacheHub.openMap = { id -> openMapCache(id) }
        com.endpix.nativeapp.ui.ProjectCacheHub.delete = { id -> deleteCacheProject(id) }
        // 模板库/缓存列表: 导出模式(保存文件 / 分享到微信QQ等应用)
        com.endpix.nativeapp.ui.StudioShareHub.shareTemplate = { id -> shareTemplate(id) }
        com.endpix.nativeapp.ui.StudioShareHub.exportCache = { id -> launchCacheExport(id) }
        com.endpix.nativeapp.ui.StudioShareHub.shareCache = { id -> shareCache(id) }
        com.endpix.nativeapp.ui.StudioShareHub.saveCanvasTemplate = { saveActiveCanvasAsTemplate() }
        // 过程 / 回放 → 导出到缓存: 当前录制打包为 r_*.replay 进缓存列表
        com.endpix.nativeapp.ui.ReplayCacheHub.cacheNow = { doCacheReplay() }
        com.endpix.nativeapp.ui.CloseTabHub.close = { id -> closeTab(id) }
        com.endpix.nativeapp.ui.CloseTabHub.closeMap = { id -> mapCloseTab(id) }
        com.endpix.nativeapp.ui.CloseTabHub.export = { pickProjectExport() }
        com.endpix.nativeapp.ui.CloseTabHub.keep = { id -> saveActiveTabToCache { ok -> if (ok) closeTab(id) } }
        // 地图标签: 关闭=删文件 / 保留缓存=只关标签 / 导出=.emap
        com.endpix.nativeapp.ui.CloseTabHub.mapDelete = { id -> mapCloseTab(id, deleteFiles = true) }
        com.endpix.nativeapp.ui.CloseTabHub.mapKeep = { id -> mapCloseTab(id) }
        com.endpix.nativeapp.ui.CloseTabHub.mapExport = { id -> exportMapFile(id) }
        // 回放: 步骤延迟持久化; 播放中解锁旋转(支持横屏播放), 退出恢复竖屏/横屏模式
        com.endpix.nativeapp.ui.ReplayHub.loadStepDelay(prefs?.getInt("replayStepMs", 120) ?: 120)
        com.endpix.nativeapp.ui.ReplayHub.persistStepDelay = { ms ->
            prefs?.edit()?.putInt("replayStepMs", ms)?.apply()
        }
        com.endpix.nativeapp.ui.ReplayHub.onVisibilityChanged = { vis ->
            if (vis) {
                replaySavedView = try { nativeGetView() } catch (_: Throwable) { null }
                landscapeModeState.value = false
                requestedOrientation = if (manualLandscape)
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                try { nativeZoomFit() } catch (_: Throwable) { }
            } else {
                replaySavedView?.let { v ->
                    if (v.size >= 3) try { nativeSetView(v[0], v[1], v[2]) } catch (_: Throwable) { }
                }
                replaySavedView = null
                requestedOrientation = if (manualLandscape)
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                landscapeModeState.value = manualLandscape &&
                    resources.configuration.orientation ==
                    android.content.res.Configuration.ORIENTATION_LANDSCAPE
            }
        }
        pinchUndoMsState.intValue = prefs?.getInt("pinchUndoMs", 3000) ?: 3000
        // 绘制防误触(默认开): 笔画开始后出现的第二根手指不再触发捏合缩放
        com.endpix.nativeapp.ui.TouchPrefs.ignoreExtra =
            prefs?.getBoolean("ignoreExtraTouch", true) ?: true
        com.endpix.nativeapp.ui.TouchPrefs.onIgnoreExtra = { v ->
            prefs?.edit()?.putBoolean("ignoreExtraTouch", v)?.apply()
        }
        // 极限性能模式(默认关): 打开才启用快速合成/单层 mip 快路
        com.endpix.nativeapp.ui.PerfPrefs.extreme =
            prefs?.getBoolean("fastComposeOn", true) ?: true
        com.endpix.nativeapp.ui.PerfPrefs.onExtreme = { v ->
            prefs?.edit()?.putBoolean("fastComposeOn", v)?.apply()
            try { nativeSetExtremePerf(if (v) 1 else 0) } catch (_: Throwable) { }
        }
        // 手动方向模式持久化(忽略旧 fixedPortrait 竖屏锁设置); 启动只按上次按钮选择恢复
        manualLandscape = prefs?.getBoolean("manualLandscape", false) ?: false
        landscapeModeState.value = manualLandscape &&
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (manualLandscape)
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        presetExportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri != null) exportPresetsTo(uri)
        }
        // SAM 语音: 保存 WAV
        samWavLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
            // SAF 选择器可能让 Activity 重建: 待保存的 WAV 先落到 cache 文件, 回调只做拷贝
            val src = java.io.File(cacheDir, "sam_voice_pending.wav")
            android.util.Log.i("EndpixSam", "save result uri=$uri src=${src.exists()} len=${src.length()}")
            if (uri != null && src.exists()) {
                try {
                    val os = contentResolver.openOutputStream(uri)
                    android.util.Log.i("EndpixSam", "save stream=$os")
                    if (os == null) throw java.io.IOException("openOutputStream null")
                    os.use { out -> src.inputStream().use { it.copyTo(out) }; out.flush() }
                    android.util.Log.i("EndpixSam", "save ok bytes=${src.length()}")
                    src.delete()
                    android.widget.Toast.makeText(this, i18n("已保存 WAV"), android.widget.Toast.LENGTH_SHORT).show()
                } catch (e: Throwable) {
                    android.util.Log.i("EndpixSam", "save err $e")
                    android.widget.Toast.makeText(this, i18n("保存失败: ${e.message}", "Save failed: ${e.message}", "Gagal menyimpan: ${e.message}", "Не удалось сохранить: ${e.message}"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        // SAM 语音: 保存 OGG(Opus) — 先把 PCM 写 cache WAV, 回调里再转码
        samOggLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/ogg")) { uri ->
            val src = java.io.File(cacheDir, "sam_voice_pending.wav")
            if (uri != null && src.exists()) {
                val hub = com.endpix.nativeapp.ui.SamHub
                hub.busy = true
                hub.error = ""
                Thread {
                    try {
                        com.endpix.nativeapp.audio.AudioConvert.toOgg(
                            this, android.net.Uri.fromFile(src), uri, 128
                        ) { }
                        runOnUiThread {
                            hub.busy = false
                            src.delete()
                            android.widget.Toast.makeText(this, i18n("已保存 OGG"), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Throwable) {
                        runOnUiThread {
                            hub.busy = false
                            hub.error = i18n("OGG 保存失败: ${e.message}", "OGG save failed: ${e.message}", "Gagal menyimpan OGG: ${e.message}", "Не удалось сохранить OGG: ${e.message}")
                            android.widget.Toast.makeText(this, i18n("OGG 保存失败: ${e.message}", "OGG save failed: ${e.message}", "Gagal menyimpan OGG: ${e.message}", "Не удалось сохранить OGG: ${e.message}"),
                                android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
        }
        presetImportLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importPresetsFrom(uri)
        }
        // 代理文件导入: SAF 选择器可能让 Activity 重建, 所以注册在 Activity 层, 回调里恢复浏览器代理弹窗
        proxyImportLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            try {
                com.endpix.nativeapp.ui.BrowserHub.open(this)
                com.endpix.nativeapp.ui.ProxyHub.dialogOpen = true
            } catch (_: Throwable) { }
            if (uri != null) com.endpix.nativeapp.ui.ProxyHub.importFromUri(this, uri)
        }
        com.endpix.nativeapp.ui.ProxyHub.onPickFile = {
            proxyImportLauncher?.launch(arrayOf("*/*"))
        }
        // 浏览器网页 <input type=file>: 系统文件选择器; Activity 重建后把结果交回仍存活的 WebView
        browserFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Throwable) { }
            }
            com.endpix.nativeapp.ui.BrowserHub.onFileChooserResult(if (uri != null) listOf(uri) else null)
        }
        browserFilesLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                for (u in uris) {
                    try {
                        contentResolver.takePersistableUriPermission(
                            u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Throwable) { }
                }
            }
            com.endpix.nativeapp.ui.BrowserHub.onFileChooserResult(uris.ifEmpty { null })
        }
        com.endpix.nativeapp.ui.BrowserHub.fileChooserLauncher = { accept, multiple ->
            val mimes = browserChooserMimes(accept)
            val launcher = if (multiple) browserFilesLauncher else browserFileLauncher
            if (launcher == null) {
                com.endpix.nativeapp.ui.BrowserHub.onFileChooserResult(null)
            } else {
                try { launcher.launch(mimes) } catch (_: Throwable) {
                    com.endpix.nativeapp.ui.BrowserHub.onFileChooserResult(null)
                }
            }
        }
        refImageLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) setReferenceImageFromUri(uri)
        }
        mapExportLauncher = registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            val id = mapExportId
            mapExportId = -1
            if (uri != null && id >= 0) {
                Thread {
                    try {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            mapFile(id).inputStream().use { it.copyTo(out) }
                        }
                        runOnUiThread {
                            android.widget.Toast.makeText(this, i18n("地图已导出"),
                                android.widget.Toast.LENGTH_SHORT).show()
                        }
                    } catch (_: Throwable) {
                        runOnUiThread {
                            android.widget.Toast.makeText(this, i18n("导出失败"),
                                android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }.start()
            }
        }
        mapExportPkgLauncher = registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            val eh = com.endpix.nativeapp.ui.MapExportHub
            val path = eh.pendingExportPath
            eh.pendingExportPath = ""
            if (uri != null && path.isNotEmpty()) {
                Thread {
                    var ok = false
                    try {
                        val src = java.io.File(path)
                        if (src.isFile && src.length() > 0) {
                            contentResolver.openOutputStream(uri)?.use { out ->
                                src.inputStream().use { ins -> ins.copyTo(out) }
                            }
                            ok = true
                        }
                    } catch (t: Throwable) {
                        android.util.Log.i("EndpixLoad", "map export save failed: $t")
                    }
                    runOnUiThread {
                        if (ok) {
                            if (eh.pendingExportQueue.isNotEmpty()) {
                                val next = eh.pendingExportQueue.removeFirst()
                                eh.pendingExportPath = next
                                try {
                                    mapExportPkgLauncher?.launch(java.io.File(next).name)
                                } catch (_: Throwable) {
                                    eh.pendingExportPath = ""
                                    eh.pendingExportQueue.clear()
                                    eh.pendingExportCount = 0
                                    eh.busy = false
                                    android.widget.Toast.makeText(this, i18n("导出失败"),
                                        android.widget.Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                eh.busy = false
                                val nm = eh.mapName.ifBlank { "map" }
                                val totalSaved = eh.pendingExportCount.coerceAtLeast(1)
                                eh.pendingExportCount = 0
                                eh.close()
                                val msg = if (totalSaved > 1)
                                    i18n("已导出 $totalSaved 个文件：$nm",
                                        "Exported $totalSaved files: $nm",
                                        "Mengekspor $totalSaved file: $nm", "Экспортировано $totalSaved файлов: $nm")
                                else i18n("已导出：$nm", "Exported: $nm", "Diekspor: $nm", "Экспортировано: $nm")
                                android.widget.Toast.makeText(this, msg,
                                    android.widget.Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            eh.pendingExportQueue.clear()
                            eh.pendingExportCount = 0
                            eh.busy = false
                            android.widget.Toast.makeText(this, i18n("导出失败"),
                                android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }.start()
            } else {
                eh.pendingExportQueue.clear()
                eh.pendingExportCount = 0
                eh.busy = false
            }
        }
        bgImageLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            // 选图期间 Activity 可能被系统重建, bgPickMap 会丢; 场景从 Hub(进程级)读
            if (uri != null) setBackgroundPlateFromUri(
                com.endpix.nativeapp.ui.BackgroundPlateHub.editingMap, uri)
        }
        landscapeImageLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) setLandscapeImageFromUri(uri)
        }
        sigIconLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) setSigIconFromUri(uri)
        }
        exportPngLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
            if (uri != null) doExportPng(uri)
        }
        exportGifLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("image/gif")) { uri ->
            if (uri != null) doExportGif(uri)
        }
        exportZipLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) doExportFrames(uri)
        }
        exportWebpLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("image/webp")) { uri ->
            if (uri != null) doExportWebp(uri)
        }
        exportBase64Launcher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri != null) doExportBase64(uri)
        }
        mapBase64Launcher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) loadMapBase64File(uri)
        }
        mapSourceFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) loadMapFileTilesetSource(uri)
        }
        mapAppendTilesLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) appendMapTiles(uri)
        }
        ldtkLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) loadLdtkProject(uri)
        }
        ldtkTreeLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) loadLdtkFolder(uri)
        }
        rwApkLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) loadRwApk(uri)
        }
        gameApkPickLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val hub = com.endpix.nativeapp.ui.GameApkSampleHub
            if (uri == null) {
                if (!hub.busy) hub.setResult(i18n("未选择安装包", "No APK selected", "Tidak ada APK dipilih", "APK не выбран"))
            } else {
                handleManualGameApkPick(uri)
            }
        }
        rwModPickLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) handleRwModPick(uri)
        }
        rwTreeLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) loadRwFolder(uri)
        }
        loadFileFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) loadFolderAuto(uri)
        }
        ldtkTilesetLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                Thread {
                    val bmp = com.endpix.nativeapp.ui.LdtkImport.loadBitmap(this, uri)
                    runOnUiThread {
                        if (bmp != null) confirmLdtkImport(bmp)
                        else android.widget.Toast.makeText(this, i18n("无法读取地块集图片"),
                            android.widget.Toast.LENGTH_SHORT).show()
                    }
                }.start()
            }
        }
        templateImportLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importTemplate(uri)
        }
        templateExportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("image/webp")) { uri ->
            if (uri != null) pendingTemplateExportId?.let { exportTemplate(it, uri) }
        }
        cacheExportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            if (uri != null) pendingCacheExportId?.let { exportCacheFile(it, uri) }
        }
        exportProjectLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
        ) { res ->
            if (res.resultCode == android.app.Activity.RESULT_OK) {
                res.data?.data?.let { doExportProject(it) }
            }
        }
        exportPsdLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("image/vnd.adobe.photoshop")) { uri ->
            if (uri != null) doExportPsd(uri)
        }
        loadProjectLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
        ) { res ->
            if (res.resultCode == android.app.Activity.RESULT_OK) {
                res.data?.data?.let { doLoadProject(it) }
            }
        }
        loadFileLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
        ) { res ->
            if (res.resultCode == android.app.Activity.RESULT_OK) {
                res.data?.data?.let { doLoadFile(it) }
            }
        }
        zipLayerAddLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
        ) { uri -> if (uri != null) addExternalZipLayer(uri) }
        projectFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (_: Throwable) { }
                projectFolderUriState.value = uri.toString()
                projectFolderLabelState.value = projectFolderLabel(uri.toString())
                prefs?.edit()?.putString("projectFolderUri", uri.toString())?.apply()
            }
        }
        importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.openInputStream(uri).use { ins ->
                        val bmp = BitmapFactory.decodeStream(ins)
                        if (bmp == null) {
                            android.widget.Toast.makeText(
                                this@MainActivity, i18n("图片解码失败"), android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                        if (bmp != null) showImageInsertPreview(bmp, displayName(uri))
                    }
                } catch (_: Exception) { }
            }
        }
        rwTplApkLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) loadRwApkForTemplate(uri)
        }
        tplTmxExportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            if (uri != null) exportTplTmxTo(uri)
        }
        mapTilesetLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.openInputStream(uri).use { ins ->
                        val bmp = BitmapFactory.decodeStream(ins)
                        if (bmp != null) {
                            val hub = com.endpix.nativeapp.ui.MapHub
                            hub.pendingTilesetName =
                                if (hub.tilesetImportReplace) ""
                                else displayName(uri).substringBeforeLast('.').take(24)
                            hub.pendingTileset = bmp
                            hub.showTileset = true
                        } else {
                            android.widget.Toast.makeText(
                                this@MainActivity, i18n("地块集解码失败"), android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                } catch (_: Throwable) { }
            }
        }
        // 旧项目右侧色板是持久化的; 60 格后备, 可见 6–60 色(19 色起右侧滚动)
        run {
            val sp = getSharedPreferences("endpix", MODE_PRIVATE)
            val p = IntArray(60) { i -> sp.getInt("sidePal$i", EP_SIDE_EXT60[i]) }
            sidePaletteState.value = dedupePalette18(p)
            SidePalettePrefs.count.intValue =
                sp.getInt("sidePalCount", 6).coerceIn(6, 60)
            loadPalettePresets()
            // 调色板弹窗 → Activity: 槽位覆盖 / 预设改名 / 色数落盘
            PaletteHub.onSetSlot = { i, c ->
                val cur = sidePaletteState.value
                if (i in cur.indices) {
                    val full = cur.copyOf()
                    full[i] = c
                    sidePaletteState.value = full
                    persistSidePalette()
                }
            }
            PaletteHub.onRenamePreset = { i, n -> renamePalettePreset(i, n) }
            PaletteHub.onCountPersist = { persistSidePalette() }
            // 抽屉「渐变」生成器: 生成的渐变颜色写入当前色板(替换/追加), 立即生效并落盘
            PaletteHub.onApplyGradient = { cols, replace ->
                if (cols.isNotEmpty()) {
                    val full = sidePaletteState.value.copyOf()
                    if (replace) {
                        val n = cols.size.coerceIn(6, 60)
                        for (i in 0 until n) {
                            full[i] = if (i < cols.size) cols[i] else cols[cols.size - 1]
                        }
                        SidePalettePrefs.count.intValue = n
                    } else {
                        val cur = SidePalettePrefs.count.intValue.coerceIn(6, 60)
                        val add = minOf(cols.size, 60 - cur)
                        for (i in 0 until add) full[cur + i] = cols[i]
                        SidePalettePrefs.count.intValue = (cur + add).coerceIn(6, 60)
                    }
                    sidePaletteState.value = full
                    persistSidePalette()
                }
            }
            // 色板子菜单「两色混合」: 连续吸两色, 第二色落下后合成并应用
            MixPickHub.onStart = {
                MixPickHub.stage.intValue = 0
                MixPickHub.colorA.intValue = 0
                MixPickHub.startSeq.intValue = lastPickSeq
                pickingState.value = true
                nativeSetPickMode(2)
            }
            brushColorState.intValue = p[0]
            com.endpix.nativeapp.ui.BottomBarPrefs.showMove.value = sp.getBoolean("uiShowMove", true)
            com.endpix.nativeapp.ui.BottomBarPrefs.showZoom.value = sp.getBoolean("uiShowZoom", true)
        }
        // 回放中枢: 录制中把工具/面板操作写入 ui.csv; 过程面板可直接预览当前录制
        com.endpix.nativeapp.ui.ReplayHub.logSink = { label ->
            if (recordOnState.value && !com.endpix.nativeapp.ui.ReplayHub.visible) {
                try { nativeRecordUiEvent(0, label) } catch (_: Throwable) { }
            }
        }
        com.endpix.nativeapp.ui.ReplayHub.previewSink = { doPreviewRecording() }
        com.endpix.nativeapp.ui.BrowserHub.init(this)
        com.endpix.nativeapp.ui.RefImageBridge.apply = { bmp ->
            runOnUiThread { applyReferenceBitmap(bmp) }
        }
        com.endpix.nativeapp.ui.NetPing.start()
        com.endpix.nativeapp.ui.SelOps.adjust = { h, s, b, a, blur, sepOn, sepY, sepOrbit, sepAngle, commit ->
            nativeSelAdjust(h, s, b, a, blur, sepOn, sepY, sepOrbit, sepAngle, commit)
        }
        com.endpix.nativeapp.ui.SelOps.stroke = { mode, size, dir, outer, depth, color, commit ->
            // Compose ARGB → 引擎 ABGR; 之前直接传会把红/蓝互换(选青色画出黄色)
            nativeSelStroke(mode, size, dir, outer, depth, toNativeColor(color), commit)
        }
        com.endpix.nativeapp.ui.SelOps.gradient = { type, angle, steps, dither, colors, positions, commit ->
            val nativeColors = IntArray(colors.size) { toNativeColor(colors[it]) }
            nativeSelGradient(type, angle, steps, dither, nativeColors, positions, commit)
        }
        com.endpix.nativeapp.ui.SelOps.restore = { nativeSelRestore() }
        com.endpix.nativeapp.ui.SelOps.cancelPreview = { nativeSelCancelPreview() }
        com.endpix.nativeapp.ui.TextOps.create = { text, fontIdx, mult, color ->
            val bmp = com.endpix.nativeapp.ui.TextTool.render(this, text, fontIdx, mult, color)
            if (bmp == null) {
                android.widget.Toast.makeText(this, i18n("文字为空，未添加"), android.widget.Toast.LENGTH_SHORT).show()
            } else {
                val fit = fitToCanvas(bmp)
                val w = fit.width
                val h = fit.height
                val argb = IntArray(w * h)
                fit.getPixels(argb, 0, w, 0, 0, w, h)
                for (i in argb.indices) {
                    val c = argb[i]
                    argb[i] = (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
                }
                fit.recycle()
                if (!started) {
                    android.widget.Toast.makeText(this, i18n("引擎未就绪，请稍后再试"),
                        android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    // 文字走"裁剪中复制浮层": 不是普通汇入, 落点后可拖动/确认
                    nativeImportTextImage(w, h, argb)
                    // 文字浮层需要框选工具的手势来拖动/确认
                    toolState.intValue = 1
                    nativeSetTool(1)
                    android.widget.Toast.makeText(this, i18n("文字已放到画布，拖动调整位置"),
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        com.endpix.nativeapp.ui.LayerOps.setProps = { layer, mode, tw, th, ox, oy, sg, col, indep, lk, blend ->
            nativeSetLayerProps(layer, mode, tw, th, ox, oy, sg, col, indep, lk, blend)
        }
        com.endpix.nativeapp.ui.LayerOps.getProps = { nativeLayerProps() }
        com.endpix.nativeapp.ui.LayerOps.set25D = { on, depth, dir -> nativeSet25D(on, depth, dir) }
        com.endpix.nativeapp.ui.LayerOps.reset25DView = { nativeReset25DView() }
        com.endpix.nativeapp.ui.LayerOps.get25D = { nativeGet25D() }
        com.endpix.nativeapp.ui.ExportOps.run = { path, kind, scale, cols, delayMs ->
            nativeExportMode(path, kind, scale, cols, delayMs)
        }
        com.endpix.nativeapp.ui.ExportOps.info = { nativeExportInfo() }
        com.endpix.nativeapp.ui.ExportOps.preview = { kind, cols, maxSide ->
            nativeExportPreview(kind, cols, maxSide)
        }
        com.endpix.nativeapp.ui.ExportOps.setSkipHidden = { on ->
            nativeSetExportSkipHidden(on)
        }
        com.endpix.nativeapp.ui.ExportOps.setOverlayDir = { fa ->
            nativeSetExportOverlayFA(fa)
        }
        com.endpix.nativeapp.ui.ExportOps.setOverlayRev = { rev ->
            nativeSetExportOverlayRev(rev)
        }
        com.endpix.nativeapp.ui.ExportOps.setLoopOnly = { on ->
            nativeSetExportLoopOnly(on)
        }
        // SAM 复古语音: 合成/播放/保存 WAV
        com.endpix.nativeapp.ui.SamHub.onPlay = { startSamPlay() }
        com.endpix.nativeapp.ui.SamHub.onStop = {
            // 用户主动停止/关闭: 取消排队中的动态试听和全量合成
            samReq.incrementAndGet()
            handler.removeCallbacks(samPreviewRunnable)
            com.endpix.nativeapp.ui.SamHub.busy = false
            stopSamPlay()
        }
        com.endpix.nativeapp.ui.SamHub.onSave = { startSamSave() }
        com.endpix.nativeapp.ui.SamHub.onTune = { scheduleSamPreview() }
        // 背景板: 选图 / 参数推原生
        com.endpix.nativeapp.ui.BackgroundPlateHub.onPick = { map ->
            bgPickMap = map
            bgImageLauncher?.launch(arrayOf("image/*"))
        }
        com.endpix.nativeapp.ui.BackgroundPlateHub.apply = { map -> applyBackgroundPlate(map) }
        com.endpix.nativeapp.ui.ProxyHub.init(this)
        installShortcutHandlers()   // 左下快捷键短按/长按动作表

        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)

        // 配置(adb 触发): files/canvas 尺寸, files/layers 层数, files/bench 跑基准
        try {
            val cf = java.io.File(getExternalFilesDir(null), "canvas")
            if (cf.exists()) {
                cf.readText().trim().toIntOrNull()?.let { if (it > 0) canvasW = it }
            }
        } catch (_: Throwable) { }
        canvasH = intent.getIntExtra("canvasH", canvasW)
        canvasW = canvasW.coerceIn(16, MAX_CANVAS)
        canvasH = canvasH.coerceIn(16, MAX_CANVAS)
        try {
            val lf = java.io.File(getExternalFilesDir(null), "layers")
            if (lf.exists()) lf.readText().trim().toIntOrNull()?.let { if (it in 1..32) canvasLayers = it }
        } catch (_: Throwable) { }
        layersState.value = canvasLayers
        activeState.value = 0
        benchMode = java.io.File(getExternalFilesDir(null), "bench").exists() ||
                intent.getBooleanExtra("bench", false)

        val root = android.widget.FrameLayout(this)
        root.addView(surfaceView, android.widget.FrameLayout.LayoutParams(-1, -1))
        val composeView = ComposeView(this)
        composeViewRef = composeView
        composeView.setContent {
            EndpixTheme {
                // 引擎轻量 tick: ~40ms 同步当前帧/层/播放(时间轴高亮、顶栏帧号共用)。
                // 放在最外层: 时间轴关闭时顶栏帧号也不会停在旧值; 异步切帧忙时不覆盖帧号。
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    while (true) {
                        try {
                            val p = com.endpix.nativeapp.ui.TimelineHub.tickProvider
                            if (p != null) {
                                val v = p()
                                if (v >= 0) {
                                    val busy = ((v ushr 33) and 1L) != 0L
                                    val pl = ((v ushr 32) and 1L) != 0L
                                    val f = (v and 0xFFFF).toInt()
                                    val n = ((v ushr 16) and 0xFFFF).toInt()
                                    val al = ((v ushr 40) and 0xFF).toInt()
                                    val ln = ((v ushr 48) and 0xFF).toInt()
                                    if (!com.endpix.nativeapp.ui.TimelineHub.tickSeen)
                                        com.endpix.nativeapp.ui.TimelineHub.tickSeen = true
                                    if (com.endpix.nativeapp.ui.TimelineHub.curMapPlaying != pl)
                                        com.endpix.nativeapp.ui.TimelineHub.curMapPlaying = pl
                                    if (com.endpix.nativeapp.ui.TimelineHub.curFrameCount != n)
                                        com.endpix.nativeapp.ui.TimelineHub.curFrameCount = n
                                    if (!busy) {
                                        if (com.endpix.nativeapp.ui.TimelineHub.curFrame != f)
                                            com.endpix.nativeapp.ui.TimelineHub.curFrame = f
                                        if (com.endpix.nativeapp.ui.TimelineHub.curLayer != al)
                                            com.endpix.nativeapp.ui.TimelineHub.curLayer = al
                                    }
                                    if (com.endpix.nativeapp.ui.TimelineHub.curLayerCount != ln)
                                        com.endpix.nativeapp.ui.TimelineHub.curLayerCount = ln
                                }
                            }
                        } catch (_: Throwable) { }
                        kotlinx.coroutines.delay(40)
                    }
                }
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                if (landscapeModeState.value) {
                    com.endpix.nativeapp.ui.LandscapeScreen(
                        watermark = watermarkState.value,
                        wmOn = landWmOnState.value,
                        sigOn = landSigOnState.value,
                        sigDate = watermarkState.value.sigDate,
                        sigIcon = sigIconBitmapState.value,
                        onToggleWm = { landWmOnState.value = !landWmOnState.value },
                        onToggleSig = { landSigOnState.value = !landSigOnState.value },
                        onToggleSigDate = {
                            saveWatermark(watermarkState.value.copy(sigDate = !watermarkState.value.sigDate))
                        },
                        onScreenshot = { captureLandscapeScreenshot() },
                        onWatermark = { w -> saveWatermark(w) },
                        onPickSigIcon = { sigIconLauncher?.launch(arrayOf("image/*")) },
                        onClearSigIcon = { clearSigIcon() }
                    )
                } else if (benchMode) {
                    val report = remember { mutableStateOf("bench running…") }
                    LaunchedEffect(Unit) {
                        report.value = withContext(Dispatchers.IO) { nativeCanvasBench() }
                    }
                    Text(
                        report.value,
                        Modifier.fillMaxSize().padding(16.dp),
                        color = Ep.Text, fontSize = 11.sp, fontFamily = FontFamily.Monospace
                    )
                } else {
                    LaunchedEffect(Unit) {
                        while (true) {
                            val s = try { nativeStats() } catch (_: Throwable) { "" }
                            // fps/合成只驱动顶栏 InfoPanel, 不进入 MainScreen 的 stats 参数;
                            // 其余高频字段(fps/ft/comp/pend/drn/jk)替换成常量, 空闲时 stats 不变→不重组整屏。
                            StatsHub.fpsText =
                                (RE_STATS_FPS.find(s)?.groupValues?.get(1) ?: "--") + "fps"
                            StatsHub.compText = RE_STATS_COMP.find(s)?.groupValues?.get(1) ?: "--"
                            var stable = RE_STATS_VOLATILE.replace(
                                s, "fps=0 ft=0.0/0.0 comp=0.0 pend=0 drn=0ms jk=0")
                            stable = RE_STATS_RSS.replace(stable, "rss=0MB")
                            stable = RE_STATS_CV.replace(stable, "cv=0,0,0,0")
                            statsState.value = stable
                            // 只有功能性字段变了才解析(空闲时每秒省掉一遍 Regex/字符串扫描)
                            if (stable != lastStableStats) {
                                lastStableStats = stable
                                parseStats(s)
                            }
                            try {
                                val raw = nativeLayerMeta()
                                if (raw != lastLayerMetaRaw) {
                                    lastLayerMetaRaw = raw
                                    val lm = parseLayerMeta(raw)
                                    if (lm != layerMetaState.value) layerMetaState.value = lm
                                }
                            } catch (_: Throwable) { }
                            // 性能栏模式标签: 2.5D / 正常 / 正常(蒙版)(当前图层是蒙版层)
                            try {
                                // 当前画布尺寸(时间轴/小地图据此隐藏或禁用 2.5D)
                                Regex("""(\d+)x(\d+)""").find(s)?.let { mm ->
                                    val w = mm.groupValues[1].toIntOrNull() ?: 0
                                    val h = mm.groupValues[2].toIntOrNull() ?: 0
                                    if (w > 0 && h > 0) {
                                        if (com.endpix.nativeapp.ui.TimelineHub.canvasW != w)
                                            com.endpix.nativeapp.ui.TimelineHub.canvasW = w
                                        if (com.endpix.nativeapp.ui.TimelineHub.canvasH != h)
                                            com.endpix.nativeapp.ui.TimelineHub.canvasH = h
                                    }
                                }
                                val m25 = nativeGet25D()
                                val on25 = m25 != null && m25.isNotEmpty() && m25[0] != 0
                                val act = activeState.intValue.coerceAtLeast(0)
                                val props = nativeLayerProps()
                                val stride = com.endpix.nativeapp.ui.LayerOps.STRIDE
                                // 时间轴图层状态行: 每层模式/混合模式的轻量同步(变了才写状态)
                                if (props != null && props.size >= stride) {
                                    val n = props.size / stride
                                    var changed = n != com.endpix.nativeapp.ui.TimelineHub.layerModes.size
                                    if (!changed) {
                                        for (i in 0 until n) {
                                            if (props[i * stride] != com.endpix.nativeapp.ui.TimelineHub.layerModes[i] ||
                                                props[i * stride + 9] != com.endpix.nativeapp.ui.TimelineHub.layerBlends[i]) {
                                                changed = true; break
                                            }
                                        }
                                    }
                                    if (changed) {
                                        com.endpix.nativeapp.ui.TimelineHub.layerModes =
                                            IntArray(n) { props[it * stride] }
                                        com.endpix.nativeapp.ui.TimelineHub.layerBlends =
                                            IntArray(n) { props[it * stride + 9] }
                                    }
                                }
                                val lmode = if (props != null && props.size >= (act + 1) * stride)
                                    props[act * stride] else 0
                                val txt = if (lmode == 2) i18n("正常(蒙版)") else if (on25) "2.5D" else i18n("正常")
                                if (com.endpix.nativeapp.ui.StatsHub.modeText != txt)
                                    com.endpix.nativeapp.ui.StatsHub.modeText = txt
                            } catch (_: Throwable) { }
                            // 缩略图版本: 小地图只在内容/帧变化时重建位图(避免每 300ms 无谓 JNI+Bitmap)
                            try {
                                val r = nativeThumbRevision()
                                if (r != thumbRevState.intValue) thumbRevState.intValue = r
                                // 时间轴结构版本: 引擎处理完帧/层重排/交换/增删后 +1
                                val sr = nativeStructRevision()
                                if (sr != com.endpix.nativeapp.ui.TimelineHub.structRev)
                                    com.endpix.nativeapp.ui.TimelineHub.structRev = sr
                            } catch (_: Throwable) { }
                            delay(if (android.os.SystemClock.elapsedRealtime() <
                                    com.endpix.nativeapp.ui.StatsHub.fastUntilMs) 80L else 500L)
                        }
                    }
                    // 小地图 2.5D 旋转: 面板打开时 30Hz 查缩略图版本。
                    // 只写 MinimapNavHub(面板自己重组), 不走 MainScreen 的 thumbRev 参数, 避免整屏重组。
                    LaunchedEffect(Unit) {
                        var tick = 0
                        while (true) {
                            if (minimapOnState.value) {
                                try {
                                    val r = nativeThumbRevision()
                                    if (r != com.endpix.nativeapp.ui.MinimapNavHub.rev.intValue)
                                        com.endpix.nativeapp.ui.MinimapNavHub.rev.intValue = r
                                    // 2.5D 状态(旋转按钮显示): 每 ~330ms 查一次, 不必 30Hz
                                    if (tick++ % 10 == 0) {
                                        val m = nativeGet25D()
                                        val on = m != null && m.isNotEmpty() && m[0] != 0
                                        if (on != com.endpix.nativeapp.ui.MinimapNavHub.mode25On) {
                                            com.endpix.nativeapp.ui.MinimapNavHub.mode25On = on
                                            if (!on) com.endpix.nativeapp.ui.MinimapNavHub.autoSpin = false
                                        }
                                        if (m != null && m.size >= 3) {
                                            if (m[1] != com.endpix.nativeapp.ui.MinimapNavHub.depth25)
                                                com.endpix.nativeapp.ui.MinimapNavHub.depth25 = m[1]
                                            if (m[2] != com.endpix.nativeapp.ui.MinimapNavHub.dir25)
                                                com.endpix.nativeapp.ui.MinimapNavHub.dir25 = m[2]
                                        }
                                        // 缩略图内容宽高比(含层错位 pad): 面板按它铺满不拉伸
                                        try {
                                            val a = nativeMinimapAspect()
                                            if (a > 0f && kotlin.math.abs(a -
                                                    com.endpix.nativeapp.ui.MinimapNavHub.aspect) > 1e-4f)
                                                com.endpix.nativeapp.ui.MinimapNavHub.aspect = a
                                        } catch (_: Throwable) { }
                                    }
                                } catch (_: Throwable) { }
                                delay(33)
                            } else {
                                delay(300)
                            }
                        }
                    }
                    // 小地图"自转": 开着 2.5D 时持续给原生发小角度增量(约 30°/s)。
                    // 用户正在手动旋转时让位(优先手动), 松手后下一拍自动恢复.
                    LaunchedEffect(Unit) {
                        while (true) {
                            if (com.endpix.nativeapp.ui.MinimapNavHub.autoSpin &&
                                com.endpix.nativeapp.ui.MinimapNavHub.mode25On) {
                                val dragging = try { nativeIsYawDragging() } catch (_: Throwable) { false }
                                if (!dragging) {
                                    try { nativeRotate25D(1.5f) } catch (_: Throwable) { }
                                }
                                delay(50)
                            } else {
                                delay(150)
                            }
                        }
                    }
                    // 选区面板跟手: 60Hz 轻量轮询(不是 stats)
                    LaunchedEffect(Unit) {
                        while (true) {
                            try {
                                val r = nativeSelRect()
                                // 只在选区真正变化时写 State, 否则每 16ms 一次数组+重组会拖累整个界面
                                if (!r.contentEquals(selRectState.value)) selRectState.value = r
                                if (r[4] != selFlagState.intValue) selFlagState.intValue = r[4]
                                // 裁剪目标可用性: bit16=浮起且确实是裁剪出的目标(复制浮层不算)
                                val cropTr = (r[4] and 16) != 0
                                if (cropTr != com.endpix.nativeapp.ui.CropExportHub.targetReady)
                                    com.endpix.nativeapp.ui.CropExportHub.targetReady = cropTr
                                // 形状渐变裁剪状态(方形/圆形): 拖完形状后显示预设面板
                                try {
                                    val g = nativeGradUi()
                                    val ga = g.size >= 4 && g[0] != 0
                                    if (ga != com.endpix.nativeapp.ui.GradHub.active)
                                        com.endpix.nativeapp.ui.GradHub.active = ga
                                    if (g.size >= 4 && g[1] != com.endpix.nativeapp.ui.GradHub.shape)
                                        com.endpix.nativeapp.ui.GradHub.shape = g[1]
                                    if (g.size >= 4 && g[2] != com.endpix.nativeapp.ui.GradHub.preset)
                                        com.endpix.nativeapp.ui.GradHub.preset = g[2]
                                    if (g.size >= 4 && g[3] != com.endpix.nativeapp.ui.GradHub.range)
                                        com.endpix.nativeapp.ui.GradHub.range = g[3]
                                    if (g.size >= 7 && g[5] != com.endpix.nativeapp.ui.GradHub.angle)
                                        com.endpix.nativeapp.ui.GradHub.angle = g[5]
                                    if (g.size >= 7 && g[6] != com.endpix.nativeapp.ui.GradHub.pos)
                                        com.endpix.nativeapp.ui.GradHub.pos = g[6]
                                } catch (_: Throwable) { }
                                // 测距起/中/终标签同样 60Hz(旧值不变不写 State)
                                val m = nativeMeasUi()
                                if (!m.contentEquals(measUiState.value)) measUiState.value = m
                            } catch (_: Throwable) { }
                            val fastPoll = (selFlagState.intValue and 1) != 0 ||
                                (toolState.intValue == 4 && shapeTypeState.intValue == 6) ||
                                com.endpix.nativeapp.ui.GradHub.active
                            delay(if (fastPoll) 16 else 100)
                        }
                    }
                    LaunchedEffect(Unit) {
                        while (true) {
                            kotlinx.coroutines.delay(1000)
                            val m = autoSaveMin
                            StatsHub.autoSaveMin = m
                            if (m <= 0) {
                                autoSaveRemainState.intValue = -1
                                autoSaveSavingState.value = false
                                StatsHub.autoSaveRemain = -1
                                StatsHub.autoSaveSaving = false
                                continue
                            }
                            val now = System.currentTimeMillis()
                            val total = m * 60_000L
                            val left = (lastAutoSaveMs + total - now + 999) / 1000
                            autoSaveRemainState.intValue = left.coerceAtLeast(0L).toInt()
                            StatsHub.autoSaveRemain = autoSaveRemainState.intValue
                            if (started && !autoSaveSavingState.value && now - lastAutoSaveMs >= total) {
                                autoSaveSavingState.value = true
                                StatsHub.autoSaveSaving = true
                                lastAutoSaveMs = now
                                try {
                                    withContext(Dispatchers.IO) { saveActiveTab() }
                                } catch (_: Throwable) { }
                                autoSaveSavingState.value = false
                                StatsHub.autoSaveSaving = false
                                autoSaveRemainState.intValue = m * 60
                                StatsHub.autoSaveRemain = m * 60
                            }
                        }
                    }
                    LaunchedEffect(Unit) {
                        val am = getSystemService(ActivityManager::class.java)
                        while (true) {
                            try {
                                val mi = ActivityManager.MemoryInfo()
                                am.getMemoryInfo(mi)
                                val pct = ((mi.totalMem - mi.availMem) * 100 / mi.totalMem).toInt()
                                memPctState.intValue = pct
                                StatsHub.memPct = pct
                            } catch (_: Throwable) { }
                            delay(3000)
                        }
                    }
                    // 无界面导出触发(调试): files/export 里写倍率, 导出到 files/export.png 并写 export.log
                    LaunchedEffect(Unit) {
                        while (true) {
                            try {
                                val f = java.io.File(getExternalFilesDir(null), "export")
                                if (f.exists()) {
                                    val sc = f.readText().trim().toIntOrNull() ?: 1
                                    f.delete()
                                    withContext(Dispatchers.IO) {
                                        val out = java.io.File(getExternalFilesDir(null), "export.png").absolutePath
                                        val r = nativeExportPng(out, sc)
                                        java.io.File(getExternalFilesDir(null), "export.log").writeText(r)
                                    }
                                }
                            } catch (_: Throwable) { }
                            delay(400)
                        }
                    }
                    val baseDensity = androidx.compose.ui.platform.LocalDensity.current
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                            baseDensity.density * (uiScalePctState.intValue / 100f),
                            baseDensity.fontScale
                        )
                    ) {
                    MainScreen(
                        stats = statsState.value,
                        tool = toolState.intValue,
                        layers = layersState.intValue,
                        activeLayer = activeState.intValue,
                        brushColor = brushColorState.intValue,
                        onTool = { t ->
                            toolState.intValue = t
                            com.endpix.nativeapp.ui.ToolHub.current = t
                            nativeSetTool(t)
                            // 移除像素只属于油漆桶: 画笔/橡皮/图形不继承桶的擦除模式
                            nativeSetEraseMode(if (t == 3 && eraseModeState.value) 1 else 0)
                            applyBrush()
                            if (t != 1) {
                                // 切离框选: 结束选区并取消取色, 子模式不跨操作存在
                                nativeDeselect()
                                pickingState.value = false
                                nativeSetPickMode(0)
                                MixPickHub.reset()
                            }
                        },
                        onDeselect = { nativeDeselect() },
                        onSelectAll = { nativeSelectAll() },
                        onZoomFit = { nativeZoomFit() },
                        onFlip = { h -> nativeFlip(if (h) 1 else 0) },
                        onGrayscale = { nativeGrayscale() },
                        brushPx = brushPxState.floatValue,
                        brushMax = brushMaxState.intValue,
                        eraserPx = eraserPxState.floatValue,
                        eraserMax = eraserMaxState.intValue,
                        brushAlpha = brushAlphaState.intValue,
                        eraseMode = eraseModeState.value,
                        pinchUndoMs = pinchUndoMsState.intValue,
                        onPinchUndoMs = { v ->
                            pinchUndoMsState.intValue = v
                            prefs?.edit()?.putInt("pinchUndoMs", v)?.apply()
                        },
                        onBrushPx = { v -> brushPxState.floatValue = v; applyBrush() },
                        onBrushMax = { m -> brushMaxState.intValue = m },
                        onEraserPx = { v -> eraserPxState.floatValue = v; applyBrush() },
                        onEraserMax = { m -> eraserMaxState.intValue = m },
                        onBrushAlpha = { a ->
                            brushAlphaState.intValue = a
                            brushColorState.intValue = (brushColorState.intValue and 0x00FFFFFF) or (a shl 24)
                            brushColorState.intValue =
                                (brushColorState.intValue and 0xFFFFFF) or (a shl 24)
                            applyBrush()
                        },
                        onEraseMode = { on ->
                            eraseModeState.value = on
                            nativeSetEraseMode(if (on) 1 else 0)
                        },
                        shapeType = shapeTypeState.intValue,
                        shapeFill = shapeFillState.value,
                        perfectLine = perfectLineState.value,
                        onPerfectLine = { on ->
                            perfectLineState.value = on
                            nativeSetPerfectLine(if (on) 1 else 0)
                        },
                        leafW = leafWState.floatValue,
                        onLeafW = { w -> leafWState.floatValue = w; nativeSetLeafWidth(w) },
                        shapePx = shapePxState.floatValue,
                        onShapePx = { px -> shapePxState.floatValue = px; nativeSetShapeSize(px) },
                        measureFixed = measureFixedState.value,
                        measurePending = measurePendingState.value,
                        onMeasureSetStart = {
                            measurePendingState.value = true
                            nativeMeasureSetStartPending()
                        },
                        onMeasureCenterStart = {
                            measureFixedState.value = true
                            measurePendingState.value = false
                            nativeMeasureCenterStart()
                        },
                        onMeasureFingerStart = {
                            measureFixedState.value = false
                            measurePendingState.value = false
                            nativeSetMeasureFixed(0)
                        },
                        polyVerts = polyVertsState.intValue,
                        onPolyUndo = { nativePolyOp(0) },
                        onPolyReset = { nativePolyOp(1) },
                        onPolyFinish = { nativePolyOp(2) },
                        onPolyCancel = { nativePolyOp(3) },
                        onSelShape = { sh -> nativeSetSelShape(sh) },
                        selAllLayers = selAllLayersState.value,
                        onSelAllLayers = { on ->
                            selAllLayersState.value = on
                            nativeSetSelAllLayers(if (on) 1 else 0)
                        },
                        onStretch = { w, h -> nativeScaleSel(w, h) },
                        shapeRatio = shapeRatioState.value,
                        onShapeRatio = { on ->
                            shapeRatioState.value = on
                            nativeSetShapeRatio(if (on) 1 else 0)
                        },
                        alphaLock = alphaLockState.value,
                        buildup = buildupState.value,
                        onBuildup = { on ->
                            buildupState.value = on
                            nativeSetBrushBuildup(if (on) 1 else 0)
                        },
                        onAlphaLock = { on ->
                            alphaLockState.value = on
                            nativeSetAlphaLock(if (on) 1 else 0)
                        },
                        batteryPct = batteryPctState.intValue,
                        charging = chargingState.value,
                        onPasteLastCut = { nativePasteLastCut() },
                        selRect = selRectState,
                        selFlag = selFlagState,
                        measUi = measUiState,
                        stretchMode = stretchModeState.value,
                        onSetStretch = { on ->
                            if (on) SelectionPerspectiveHub.set(false)   // 与透视变形互斥
                            stretchModeState.value = on
                            nativeSetStretch(if (on) 1 else 0)
                            prefs?.edit()?.putBoolean("uiStretch", on)?.apply()
                        },
                        onSelReset = { nativeSelReset() },
                        onFrameOp = { op, arg ->
                            // 加帧/复制帧: 先按本机内存与画布尺寸检查上限
                            if ((op == 0 || op == 1) && !checkAddFrame()) { }
                            else {
                                // 帧结构变化(加/复制/删)后 80ms 快轮询一小段: 帧数/缩略图立刻出现在时间轴
                                if (op == 0 || op == 1 || op == 2)
                                    com.endpix.nativeapp.ui.StatsHub.fastUntilMs =
                                        android.os.SystemClock.elapsedRealtime() + 1200L
                                nativeFrameOp(op, arg)
                            }
                        },
                        onOnion = { on ->
                            nativeSetOnion(if (on) 1 else 0)
                            prefs?.edit()?.putBoolean("onion", on)?.apply()
                        },
                        tabs = tabsState.value.map { it.id to it.name }, activeTab = activeTabState.intValue,
                        tabSize = { id -> tabSizesState[id] },
                        onTabSelect = { id -> selectTab(id) },
                        onTabAdd = { w, h -> addTab(w, h) },
                        onTabRename = { id, name -> renameTab(id, name) },
                        tabThumb = { id -> tabThumb(id) },
                        palettePresets = palettePresetsState.value,
                        onPresetSave = { name -> savePalettePreset(name) },
                        onPresetApply = { i -> applyPalettePreset(i) },
                        onPresetDelete = { i -> deletePalettePreset(i) },
                        onPresetImport = { presetImportLauncher?.launch(arrayOf("text/plain", "application/octet-stream")) },
                        onPresetExport = { presetExportLauncher?.launch("endpix-palettes.txt") },
                        onTabClose = { id -> closeTab(id) },
                        layerMeta = layerMetaState.value,
                        onRenameLayer = { idx, n -> nativeSetLayerName(idx, n) },
                        onLayerOpacity = { idx, p -> nativeSetLayerOpacity(idx, p) },
                        projectFolder = projectFolderLabelState.value,
                        onPickProjectFolder = { pickProjectFolder() },
                        onClearProjectFolder = { clearProjectFolder() },
                        autoSaveMin = autoSaveMin,
                        onAutoSaveMin = { m -> setAutoSaveMin(m) },
                        onClearCanvas = { nativeNewDocument(0, 0) },
                        onResizeCanvas = { w, h, ax, ay ->
                            // 当前帧×图层在新尺寸下会超本机预算时: 立即取消调整并弹窗
                            if (resizeAllowed(w, h)) {
                                nativeResizeCanvas(w, h, ax, ay)
                                noteTabSize(activeTabState.intValue, w, h)
                            }
                        },
                        onSaveNow = {
                            saveActiveTab()
                            android.widget.Toast.makeText(this@MainActivity, i18n("已保存当前标签"), android.widget.Toast.LENGTH_SHORT).show()
                        },
                        versionName = versionName,
                        recordOn = recordOnState.value,
                        recordedFrames = recordedFramesState.intValue,
                        timelineOpen = timelineOpenState.value,
                        onTimelineOpen = { open ->
                            timelineOpenState.value = open
                            prefs?.edit()?.putBoolean("uiTimelineOpen", open)?.apply()
                            // 开/关时间轴都放弃非2.5D临时查看旋转(2.5D 下保持当前 yaw)
                            try { nativeResetViewRot() } catch (_: Throwable) { }
                            if (open) {
                                if (com.endpix.nativeapp.ui.TimelineHub.fitOnOpen) {
                                    timelinePrevView = try { nativeGetView() } catch (_: Throwable) { null }
                                    timelinePrevView?.let { pv ->
                                        if (pv.size >= 3 && pv[0] > 0f) {
                                            prefs?.edit()?.putFloat("tlPrevZ", pv[0])
                                                ?.putFloat("tlPrevPX", pv[1])
                                                ?.putFloat("tlPrevPY", pv[2])?.apply()
                                        }
                                    }
                                    // 面板首帧量出真实高度后 TimelineHub.onPanelMeasured 会再校正一次;
                                    // 先用已有高度立刻起动画, 并留一个短兜底(面板高度已缓存/回调未触发时)
                                    timelineFitPending = true
                                    fitCanvasAboveTimeline()
                                    val seq = ++timelineFitSeq
                                    surfaceView.postDelayed({
                                        if (timelineOpenState.value && seq == timelineFitSeq &&
                                            timelineFitPending && com.endpix.nativeapp.ui.TimelineHub.fitOnOpen) {
                                            timelineFitPending = false
                                            fitCanvasAboveTimeline()
                                        }
                                    }, 180L)
                                } else {
                                    // 设置关闭: 不动视角(也不记录"打开前视角", 关闭时无需恢复)
                                    timelinePrevView = null
                                    timelineFitPending = false
                                }
                            } else if (com.endpix.nativeapp.ui.TimelineHub.fitOnOpen) {
                                timelineFitPending = false
                                timelineFitSeq++
                                var pv = timelinePrevView
                                timelinePrevView = null
                                // 进程被杀后"时间轴开着"的状态会被恢复, 但打开前视角字段没了:
                                // 从落盘的上次打开前视角恢复, 没有就退回整画布适应
                                if (pv == null || pv.size < 3 || pv[0] <= 0f) {
                                    val z = prefs?.getFloat("tlPrevZ", 0f) ?: 0f
                                    if (z > 0f) pv = floatArrayOf(
                                        z,
                                        prefs?.getFloat("tlPrevPX", 0f) ?: 0f,
                                        prefs?.getFloat("tlPrevPY", 0f) ?: 0f
                                    )
                                }
                                if (pv != null && pv.size >= 3 && pv[0] > 0f) {
                                    nativeAnimateViewState(pv[0], pv[1], pv[2])
                                } else {
                                    nativeZoomFit()
                                }
                            }
                        },
                        playBrush = playBrushState.value,
                        onPlayBrush = { on ->
                            playBrushState.value = on
                            nativeSetPlayBrush(if (on) 1 else 0)
                            prefs?.edit()?.putBoolean("uiPlayBrush", on)?.apply()
                        },
                        selAllFrames = selAllFramesState.value,
                        onSelAllFrames = { on ->
                            selAllFramesState.value = on
                            prefs?.edit()?.putBoolean("uiSelAllFrames", on)?.apply()
                        },
                        onLoopRange = { a, b -> nativeSetLoopRange(a, b) },
                        onReorderFrame = { layer, from, to -> nativeReorderLayerFrame(layer, from, to) },
                        onSwapFrames = { layer, a, b -> nativeSwapLayerFrames(layer, a, b) },
                        onReorderLayer = { a, b -> nativeReorderLayer(a, b) },
                        selModeInit = selModeState.intValue,
                        onSelMode = { m ->
                            selModeState.intValue = m.coerceIn(0, 2)
                            prefs?.edit()?.putInt("uiSelMode", selModeState.intValue)?.apply()
                        },
                        minimapOn = minimapOnState.value,
                        thumbRev = thumbRevState.intValue,
                        onMinimapOn = { on ->
                            minimapOnState.value = on
                            nativeSetMinimapActive(if (on) 1 else 0)
                            prefs?.edit()?.putBoolean("uiMinimapOn", on)?.apply()
                        },
                        minimapScale = minimapScaleState.floatValue,
                        onMinimapScale = { v ->
                            minimapScaleState.floatValue = v.coerceIn(0.8f, 1.8f)
                            prefs?.edit()?.putFloat("uiMinimapScale", minimapScaleState.floatValue)?.apply()
                        },
                        minimapX = minimapXState.floatValue,
                        minimapY = minimapYState.floatValue,
                        onMinimapPos = { x, y ->
                            minimapXState.floatValue = x
                            minimapYState.floatValue = y
                            prefs?.edit()?.putFloat("uiMinimapX", x)?.putFloat("uiMinimapY", y)?.apply()
                        },
                        onMinimapNavigate = { cx, cy, anim -> minimapNavigateToCanvas(cx, cy, anim) },
                        onMinimapBounds = { r ->
                            minimapBoundsPx = android.graphics.RectF(r.left, r.top, r.right, r.bottom)
                        },
                        minimapViewport = { out -> nativeMinimapViewportQuad(out) },
                        minimapBg = minimapBgState.intValue,
                        onMinimapBg = { m ->
                            minimapBgState.intValue = if (m in 1..3) m else 3
                            prefs?.edit()?.putInt("uiMinimapBg", minimapBgState.intValue)?.apply()
                        },
                        refOn = refOnState.value,
                        onRefOn = { on ->
                            refOnState.value = on
                            prefs?.edit()?.putBoolean("uiRefOn", on)?.apply()
                        },
                        refScale = refScaleState.floatValue,
                        onRefScale = { v ->
                            refScaleState.floatValue = v.coerceIn(0.8f, 1.8f)
                            prefs?.edit()?.putFloat("uiRefScale", refScaleState.floatValue)?.apply()
                        },
                        refX = refXState.floatValue,
                        refY = refYState.floatValue,
                        onRefPos = { x, y ->
                            refXState.floatValue = x
                            refYState.floatValue = y
                            prefs?.edit()?.putFloat("uiRefX", x)?.putFloat("uiRefY", y)?.apply()
                        },
                        refBitmap = refBitmapState.value,
                        onPickRefImage = { refImageLauncher?.launch(arrayOf("image/*")) },
                        onRefBounds = { r ->
                            refBoundsPx = android.graphics.RectF(r.left, r.top, r.right, r.bottom)
                        },
                        onRecord = { on ->
                            recordOnState.value = on
                            val d = recordDir()
                            d.mkdirs()
                            if (on) {
                                // 新录制会话: 只清当前标签自己的帧和元数据
                                d.listFiles()?.forEach { it.delete() }
                                recordedFramesState.intValue = 0
                                recordTabs[activeTabState.intValue] = true
                            } else {
                                recordedFramesState.intValue = countRecordedFrames(d)
                                recordTabs[activeTabState.intValue] = false
                            }
                            nativeSetRecord(if (on) 1 else 0, d.absolutePath)
                        },
                        frameThumb = { f, l -> nativeFrameThumb(f, l) },
                        minimapThumb = { nativeMinimapThumb() ?: IntArray(0) },
                        compositeThumb = { nativeCompositeThumb() ?: IntArray(0) },
                        resizeThumb = { nativeResizeThumb() ?: IntArray(0) },
                        exportThumb = { nativeExportThumb() ?: IntArray(0) },
                        noiseMix = noiseMixState.value,
                        onNoiseMix = { m ->
                            noiseMixState.value = m
                            prefs?.edit()?.apply {
                                putBoolean("noiseOn", m.on)
                                putFloat("noiseMaster", m.master)
                                putFloat("noiseRain", m.rain)
                                putFloat("noiseWind", m.wind)
                                putFloat("noiseWaves", m.waves)
                                putFloat("noiseFire", m.fire)
                                putFloat("noiseColorLevel", m.colorLevel)
                                putString("noiseBands", m.bands.joinToString(",") { it.toString() })
                                putInt("noiseIeq", m.ieq)
                                putInt("noiseWidth", m.width)
                                putInt("noiseSpeed", m.speed)
                                putInt("noiseScene", m.scene)
                                putBoolean("noiseSpeechBlock", m.speechBlock)
                                putBoolean("noiseAnimOn", m.animOn)
                                putInt("noiseAnimMode", m.animMode)
                                putInt("noiseAnimCount", m.animCount)
                                putInt("noiseAnimSpeed", m.animSpeed)
                                putFloat("noiseAnimLow", m.animLow)
                                putFloat("noiseAnimHigh", m.animHigh)
                                putInt("noiseBinaural", m.binaural)
                                putInt("noiseBeatHz", m.beatHz)
                                putFloat("noiseBinLevel", m.binauralLevel)
                                putInt("noiseSleepMin", m.sleepMin)
                                putInt("noiseFx", m.fx)
                                putFloat("noiseFxLevel", m.fxLevel)
                                putInt("noiseTone", m.tone)
                                putFloat("noiseToneLevel", m.toneLevel)
                                putInt("noiseSolfeggio", m.solfeggioHz)
                            }?.apply()
                            com.endpix.nativeapp.ui.NatureNoise.apply(m)
                        },
                        onPickTemplate = ::loadTemplate,
                        templateRev = templateRevState.intValue,
                        onImportTemplate = ::launchTemplateImport,
                        onExportTemplate = ::launchTemplateExport,
                        onDeleteTemplate = ::deleteTemplate,
                        onCopySel = { nativeDuplicateSel() },
                        onDeleteSel = { nativeDeleteSel() },
                        onConfirmSel = { nativeConfirmSel() },
                        onCancelSel = { nativeCancelSel() },
                        onRotateSel = { q -> nativeRotateSel(q) },
                        onFlipSel = { h -> nativeFlipSel(if (h) 1 else 0) },
                        onImportImage = { importLauncher?.launch(arrayOf("image/*")) },
                        onExportPng = { scale ->
                            com.endpix.nativeapp.ui.ExportHub.pendingScale = scale
                            if (com.endpix.nativeapp.ui.ExportHub.format == "Base64") {
                                exportBase64Launcher?.launch("endpix_base64.txt")
                            } else when (com.endpix.nativeapp.ui.ExportHub.mode) {
                                2 -> exportZipLauncher?.launch("endpix_frames.zip")
                                3 -> exportGifLauncher?.launch("endpix.gif")
                                1 -> exportPngLauncher?.launch("endpix_spritesheet.png")
                                4 -> exportPngLauncher?.launch("endpix_overlay.png")
                                else -> exportPngLauncher?.launch("endpix.png")
                            }
                        },
                        onExportWebp = { scale -> startWebpExport(scale) },
                        onExportProject = { pickProjectExport() },
                        onExportPsd = { exportPsdLauncher?.launch("endpix_export.psd") },
                        onExportReplay = { doExportReplay() },
                        onLoadProject = { pickLoadProject() },
                        onLoadFile = { com.endpix.nativeapp.ui.MapHub.showLoadFile = true },
                        onLevelsHistogram = { ch -> nativeLevelsHistogram(ch) },
                        onPreviewLevels = { luts -> nativeSetLevelsPreview(luts != null, luts) },
                        onApplyLevelsAll = { luts -> nativeApplyLevelsAll(luts) },
                        watermark = watermarkState.value,
                        onWatermark = { s -> saveWatermark(s) },
                        sigIcon = sigIconBitmapState.value,
                        onPickSigIcon = { sigIconLauncher?.launch(arrayOf("image/*")) },
                        onClearSigIcon = { clearSigIcon() },
                        canvasStyle = canvasStyleState.value,
                        onCanvasStyle = { s -> saveCanvasStyle(s) },
                        onPreset = { which ->
                            val pal = if (which == 0) intArrayOf(
                                0xFF000000.toInt(), 0xFF1D2B53.toInt(), 0xFF7E2553.toInt(),
                                0xFF008751.toInt(), 0xFFAB5236.toInt(), 0xFF5F574F.toInt()
                            ) else intArrayOf(
                                0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF0000.toInt(),
                                0xFF00FF00.toInt(), 0xFF0000FF.toInt(), 0xFFFFFF00.toInt()
                            )
                            val full = sidePaletteState.value.copyOf()
                            for (i in 0 until 6) full[i] = pal[i]
                            sidePaletteState.value = full
                            SidePalettePrefs.count.intValue = 6
                            persistSidePalette()
                        },
                        onShapeType = { t ->
                            shapeTypeState.intValue = t
                            nativeSetShape(t, if (shapeFillState.value) 1 else 0)
                        },
                        onShapeFill = { f ->
                            shapeFillState.value = f
                            nativeSetShape(shapeTypeState.intValue, if (f) 1 else 0)
                        },
                        onCancelPick = {
                            pickingState.value = false
                            nativeSetPickMode(0)
                            MixPickHub.reset()
                        },
                        onColor = { c ->
                            val a = (c ushr 24) and 0xFF
                            if (a in 0..254) {
                                // 调色板里的半透明色: 连同透明度一起应用(当前色也变成半透明)
                                brushAlphaState.intValue = a
                                brushColorState.intValue = (c and 0x00FFFFFF) or (a shl 24)
                            } else {
                                // 不透明调色板色: 只换 RGB, 保留当前画笔透明度
                                brushColorState.intValue = (c and 0x00FFFFFF) or
                                    (brushAlphaState.intValue shl 24)
                            }
                            applyBrush()
                        },
                        onHsvColor = { c ->
                            // HSV: 颜色和 A 滑块一起生效
                            brushColorState.intValue = c
                            brushAlphaState.intValue = c ushr 24
                            applyBrush()
                        },
                        onLayerOp = { op, arg ->
                            if (op == 0 && !checkAddLayer()) { }
                            else nativeLayerOp(op, arg)
                        },
                        // 旧项目 PixelCanvasManager.ZoomIn: currentZoom *= 2(相对适配大小), 保持屏幕中心点不动
                        onZoomIn = {
                            nativeZoom(2.0f, resources.displayMetrics.widthPixels * 0.5f,
                                resources.displayMetrics.heightPixels * 0.5f)
                        },
                        onCrop = { nativeCrop() },
                        onUndo = { nativeUndo() },
                        onRedo = { nativeRedo() },
                        panMode = panModeState.value,
                        onMove = {
                            panMode = !panMode
                            panModeState.value = panMode
                        },
                        sidePalette = sidePaletteState.value,
                        picking = pickingState.value,
                        onPickRequested = {
                            MixPickHub.reset()
                            pickingState.value = true
                            nativeSetPickMode(1)
                        },
                        overlayChk = chkOnState.value,
                        overlayGrid = gridOnState.value,
                        onOverlayChk = {
                            chkOnState.value = it
                            nativeSetOverlay(if (it) 1 else 0, if (gridOnState.value) 1 else 0)
                        },
                        onOverlayGrid = {
                            gridOnState.value = it
                            nativeSetOverlay(if (chkOnState.value) 1 else 0, if (it) 1 else 0)
                        },
                        // 旧项目 PixelCanvasManager.ZoomOut: currentZoom *= 0.5
                        onZoomOut = {
                            nativeZoom(0.5f, resources.displayMetrics.widthPixels * 0.5f,
                                resources.displayMetrics.heightPixels * 0.5f)
                        },
                        uiScalePct = uiScalePctState.intValue,
                        pngCompress = pngCompressState.intValue,
                        toolYOffset = toolYOffsetState.intValue,
                        sfxOn = sfxOnState.value,
                        onSfxOn = { on ->
                            sfxOnState.value = on
                            com.endpix.nativeapp.ui.UiFeedback.enabled = on
                            prefs?.edit()?.putBoolean("sfxOn", on)?.apply()
                        },
                        onToolYOffset = { v ->
                            toolYOffsetState.intValue = v.coerceIn(-50, 50)
                            prefs?.edit()?.putInt("toolYOffsetPct", toolYOffsetState.intValue)
                                ?.remove("toolYOffset")?.apply()
                        },
                        onPngCompress = { v ->
                            pngCompressState.intValue = v.coerceIn(0, 2)
                            prefs?.edit()?.putInt("pngCompress", pngCompressState.intValue)?.apply()
                            nativeSetPngCompress(pngCompressState.intValue)
                        },
                        onUiScalePct = { v ->
                            uiScalePctState.intValue = v.coerceIn(80, 125)
                            prefs?.edit()?.putInt("uiScalePct", uiScalePctState.intValue)?.apply()
                        },
                    )
                    }
                }
                // 背景板(画布/地图共用对话框)
                com.endpix.nativeapp.ui.BackgroundPlateDialog()
                // ZIP 内容选择(地图/图像/叠层图像 + 层排序)
                com.endpix.nativeapp.ui.ZipImportDialog()
                // 叠层切片导入对话框(加载文件选中 zip 后弹出)
                com.endpix.nativeapp.ui.SliceImportDialog()
                // 通用图像导入预览(单图像/裁剪帧/并列帧/叠层)
                com.endpix.nativeapp.ui.ImageImportDialog()
                // SAM 复古语音
                com.endpix.nativeapp.ui.SamDialog()
                // LDtk 项目关卡选择
                com.endpix.nativeapp.ui.LdtkLevelsDialog()
                // Rusted Warfare APK/地图选择
                com.endpix.nativeapp.ui.RwApksDialog()
                com.endpix.nativeapp.ui.RwMapsDialog()
                // 统一“加载文件”入口(文件/项目文件夹) + 加载前属性确认
                com.endpix.nativeapp.ui.LoadFileDialog()
                com.endpix.nativeapp.ui.MapImportInfoDialog()
                }
            }
        }
        root.addView(composeView, android.widget.FrameLayout.LayoutParams(-1, -1))
        setContentView(root)


        surfaceView.setOnTouchListener { _, ev ->
            if (com.endpix.nativeapp.ui.MapHub.visible) return@setOnTouchListener true  // 地图层自行转发
            if (com.endpix.nativeapp.ui.BrowserHub.visible) return@setOnTouchListener true  // 浏览器标签独占触摸
            if (com.endpix.nativeapp.ui.ReplayHub.visible) return@setOnTouchListener true  // 回放层自行处理缩放/平移
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) surfaceGestureActive = true
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL)
                surfaceGestureActive = false
            // 横屏三指下压通常是系统截屏手势: 先收起菜单/☰, 让截图干净
            if (landscapeModeState.value && ev.pointerCount >= 3 &&
                (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
                    ev.actionMasked == MotionEvent.ACTION_DOWN)) {
                com.endpix.nativeapp.ui.LandscapeRefHub.hideChromeTemporarily(1800L)
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    transforming = false
                    suppressSingleUntilUp = false
                    suppressPanUntilUp = false
                    primaryPointerId = ev.getPointerId(0)
                    ignoreExtraPointers = false
                    gestureHadPinch = false
                    strokeMovedPx = 0f
                    strokeLastX = ev.x; strokeLastY = ev.y
                    if (panMode) { prevPanX = ev.x; prevPanY = ev.y }
                    else if (!landscapeModeState.value) nativeTouch(0, ev.x, ev.y, ev.eventTime)
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (ev.pointerCount >= 2) {
                        // 绘制防误触: 笔已经画起来(移动过或按下超过 150ms)后出现的第二根手指
                        // 多半是手掌/误触, 不能进捏合——否则手指还在画, 画布却被第二指来回缩放抖动。
                        // 真正想缩放时两指几乎同时落下, 或者先抬手再捏合, 不受影响。
                        val now = android.os.SystemClock.uptimeMillis()
                        val drawTool = toolState.intValue == 0 || toolState.intValue == 2 ||
                            toolState.intValue == 4
                        val strokeStarted = strokeMovedPx >= 8f || (now - gestureDownMs) >= 150L
                        if (com.endpix.nativeapp.ui.TouchPrefs.ignoreExtra &&
                            drawTool && !panMode && !transforming && !landscapeModeState.value &&
                            !gestureHadPinch && strokeStarted) {
                            ignoreExtraPointers = true
                            android.util.Log.i("endpix", "ignore extra pointer count=" +
                                ev.pointerCount + " moved=" + strokeMovedPx +
                                " dt=" + (now - gestureDownMs))
                        } else {
                            beginPinch(ev)
                            // 单指移动模式下也进入双指手势: 抬起一指后不许再用旧prevPan驱动平移
                            suppressPanUntilUp = true
                        }
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (transforming && ev.pointerCount >= 2) {
                        updatePinch(ev)
                    } else if (panMode) {
                        if (!suppressPanUntilUp) nativePan(ev.x - prevPanX, ev.y - prevPanY)
                        prevPanX = ev.x; prevPanY = ev.y
                    } else if (!transforming && !suppressSingleUntilUp && !landscapeModeState.value) {
                        if (!ignoreExtraPointers) {
                            strokeMovedPx += kotlin.math.hypot(ev.x - strokeLastX, ev.y - strokeLastY)
                        }
                        strokeLastX = ev.x; strokeLastY = ev.y
                        for (h in 0 until ev.historySize) {
                            nativeTouch(1, ev.getHistoricalX(h), ev.getHistoricalY(h), ev.getHistoricalEventTime(h))
                        }
                        nativeTouch(1, ev.x, ev.y, ev.eventTime)
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (transforming) {
                        nativeEndZoom()
                        transforming = false
                        suppressSingleUntilUp = true
                    }
                    // 防误触模式下第一根手指抬起: 结束笔画, 剩下的手掌触点不许继续画
                    if (ignoreExtraPointers && ev.getPointerId(ev.actionIndex) == primaryPointerId) {
                        nativeTouch(2, ev.getX(ev.actionIndex), ev.getY(ev.actionIndex), ev.eventTime)
                        suppressSingleUntilUp = true
                        ignoreExtraPointers = false
                    }
                    // 双指结束后: 剩余手指位置作为新的平移基准, 且本段手势不再平移
                    suppressPanUntilUp = true
                    if (ev.pointerCount - 1 == 1) {
                        val keep = if (ev.actionIndex == 0) 1 else 0
                        prevFx = ev.getX(keep); prevFy = ev.getY(keep); prevSpan = 0f
                        prevPanX = ev.getX(keep); prevPanY = ev.getY(keep)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (transforming) nativeEndZoom()
                    if (!transforming && !panMode && !suppressSingleUntilUp) nativeTouch(2, ev.x, ev.y, ev.eventTime)
                    suppressSingleUntilUp = false
                    suppressPanUntilUp = false
                    transforming = false
                    ignoreExtraPointers = false
                    gestureHadPinch = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (transforming) nativeEndZoom()
                    if (!transforming && !panMode && !suppressSingleUntilUp) nativeTouch(3, ev.x, ev.y, ev.eventTime)
                    suppressSingleUntilUp = false
                    suppressPanUntilUp = false
                    transforming = false
                    ignoreExtraPointers = false
                    gestureHadPinch = false
                }
            }
            true
        }
        hideSystemBars()
        requestHighRefresh()
    }

    private fun beginPinch(ev: MotionEvent) {
        // 必须先回滚再发 up: nativeTouch(3) 会先 endStrokeRecord 把笔画提交进撤销栈,
        // 之后再回滚时 canvas 已不在 recording 状态, 就撤销不掉了。
        // 只在时限内回滚: 画了一段时间后再落第二指不应删掉首指已画内容。
        val limit = pinchUndoMsState.intValue
        val within = limit > 0 && android.os.SystemClock.uptimeMillis() - gestureDownMs <= limit
        if (within) nativeCancelFirstStroke()
        nativeCancelSelectionGesture()
        nativeTouch(3, ev.x, ev.y, ev.eventTime)
        transforming = true
        gestureHadPinch = true
        prevSpan = spanOf(ev)
        gestureStartSpan = prevSpan
        smoothSpan = prevSpan
        val f = focusOf(ev); prevFx = f.first; prevFy = f.second
        smoothFx = f.first; smoothFy = f.second
        nativeBeginZoom(f.first, f.second)
        twistPrevDeg = angleOf(ev)
        // 诊断: 记录捏合起手(触点/间距/触点大小), 真机再出现"画布自己缩放"时可直接对照日志
        android.util.Log.i("endpix", "beginPinch p=" + ev.pointerCount +
            " span=" + prevSpan + " dev=" + ev.deviceId +
            " major0=" + ev.getTouchMajor(0) +
            (if (ev.pointerCount > 1) " major1=" + ev.getTouchMajor(1) else ""))
        pinch25D = try {
            val m = nativeGet25D(); m != null && m.isNotEmpty() && m[0] != 0
        } catch (_: Throwable) { false }
    }

    private fun angleOf(ev: MotionEvent): Float {
        if (ev.pointerCount < 2) return 0f
        val dx = ev.getX(1) - ev.getX(0)
        val dy = ev.getY(1) - ev.getY(0)
        return Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
    }

    // 时间轴打开时: 双指扭转 = 旋转查看视角(2.5D 转 yaw, 普通转显示角度); 平时不启用, 避免捏合误转。
    private fun maybeTwistView(ev: MotionEvent) {
        if (!timelineOpenState.value || ev.pointerCount < 2) return
        val a = angleOf(ev)
        var d = a - twistPrevDeg
        while (d > 180f) d -= 360f
        while (d < -180f) d += 360f
        twistPrevDeg = a
        if (kotlin.math.abs(d) < 0.35f) return
        try {
            if (pinch25D) nativeRotate25D(d) else nativeViewRotate(d)
        } catch (_: Throwable) { }
    }

    private fun updatePinch(ev: MotionEvent) {
        maybeTwistView(ev)
        val f = focusOf(ev)
        val s = spanOf(ev)
        // 旧 ProcessTwoFingerFrame303: 指距/中点直接用原始值, 只过滤单帧尖峰(>60%跳变)。
        // 原低通0.35+2%死区会让慢速捏合"卡住不动→越过阈值跳一下", 手感差, 已移除。
        if (prevSpan > 1f && kotlin.math.abs(s - prevSpan) > prevSpan * 0.6f) {
            prevSpan = s; prevFx = f.first; prevFy = f.second
            return
        }
        val ratio = if (gestureStartSpan > 1f) s / gestureStartSpan else 1f
        nativeZoomGesture(ratio, f.first, f.second)
        prevFx = f.first; prevFy = f.second; prevSpan = s
    }

    // 小地图/参考图面板在窗口内的实际矩形(Compose 布局上报, px)
    private var refBoundsPx: android.graphics.RectF? = null

    // 双指手势如果从工具栏/按钮上开始, Compose 会抢走触摸目标; 这里直接截获并按画布缩放处理,
    // 同时取消 UI 手势, 避免双指缩放时误触底部工具栏。
    // 旋转手柄命中区: 只要手指落在蓝点附近, 就直接交给引擎, 不让任何 Compose 按钮抢走
    private fun nearRotateHandle(x: Float, y: Float): Boolean {
        if (landscapeModeState.value || timelineOpenState.value) return false
        if (!stretchModeState.value) return false
        val f = selFlagState.intValue
        if ((f and 2) == 0) return false          // 必须处于浮起态
        val v = selRectState.value
        if (v.size < 15) return false
        val hx = v[13].toFloat(); val hy = v[14].toFloat()
        if (hx == 0f && hy == 0f) return false
        val dx = x - hx; val dy = y - hy
        return dx * dx + dy * dy <= 42f * 42f     // 引擎旋转柄命中半径 48px, 这里取内圈
    }

    // 透视四角可能正好压在工具栏/色板/底栏上: 手柄附近优先给引擎, 否则按钮会抢走拖拽
    private fun nearPerspectiveHandle(x: Float, y: Float): Boolean {
        if (landscapeModeState.value || timelineOpenState.value) return false
        if (!SelectionPerspectiveHub.on) return false
        val f = selFlagState.intValue
        if ((f and 3) != 3) return false          // 必须有选区且已浮起
        val v = selRectState.value
        if (v.size < 15) return false
        for (i in 0..3) {
            val dx = x - v[5 + i * 2]
            val dy = y - v[6 + i * 2]
            if (dx * dx + dy * dy <= 42f * 42f) return true
        }
        return false
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // 地图编辑器: 竖屏时触摸交给 Compose 地图层(由它转发给原生地图场景);
        // 横屏模式(画布同款 LandscapeScreen)不落笔: 单指给 Compose(☰/额外图片),
        // 双指继续往下走 forcedMultiGesture, 与画布横屏一样缩放/平移地图视口。
        if (com.endpix.nativeapp.ui.MapHub.visible && !landscapeModeState.value) {
            composeViewRef?.dispatchTouchEvent(ev)
            return true
        }
        // 浏览器标签: 触摸全部交给 Compose/WebView, 不送画布引擎
        if (com.endpix.nativeapp.ui.BrowserHub.visible) {
            composeViewRef?.dispatchTouchEvent(ev)
            return true
        }
        // 旋转手柄优先于所有按钮/小地图/参考图: 从按到抬整段手势直接给画布
        if (forceRotateHandle) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> nativeTouch(0, ev.x, ev.y, ev.eventTime)
                MotionEvent.ACTION_MOVE -> {
                    if (ev.pointerCount <= 1) {
                        for (h in 0 until ev.historySize)
                            nativeTouch(1, ev.getHistoricalX(h), ev.getHistoricalY(h), ev.getHistoricalEventTime(h))
                        nativeTouch(1, ev.x, ev.y, ev.eventTime)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    nativeTouch(2, ev.x, ev.y, ev.eventTime)
                    forceRotateHandle = false
                    surfaceGestureActive = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    nativeTouch(3, ev.x, ev.y, ev.eventTime)
                    forceRotateHandle = false
                    surfaceGestureActive = false
                }
            }
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN &&
            !com.endpix.nativeapp.ui.ReplayHub.visible &&
            !com.endpix.nativeapp.ui.BrowserHub.visible &&
            (nearRotateHandle(ev.x, ev.y) || nearPerspectiveHandle(ev.x, ev.y))
        ) {
            forceRotateHandle = true
            forcedMultiGesture = false
            uiTouchRouting = false
            surfaceGestureActive = true
            nativeTouch(0, ev.x, ev.y, ev.eventTime)
            return true
        }
        // 从小地图/参考图面板内开始的触摸: 整段手势只转发给 Compose, 画布完全不参与
        // (否则画布会同时收到双指, 抢掉参考图内部的缩放)
        if (uiTouchRouting) {
            composeViewRef?.dispatchTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP ||
                ev.actionMasked == MotionEvent.ACTION_CANCEL
            ) uiTouchRouting = false
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            forcedMultiGesture = false
            gestureDownMs = android.os.SystemClock.uptimeMillis()
            val x = ev.x
            val y = ev.y
            val inPanel = !landscapeModeState.value && (
                (refOnState.value && refBoundsPx?.contains(x, y) == true) ||
                (minimapOnState.value && minimapBoundsPx?.contains(x, y) == true))
            if (inPanel) {
                uiTouchRouting = true
                composeViewRef?.dispatchTouchEvent(ev)
                return true
            }
        }
        if (!forcedMultiGesture && ev.pointerCount >= 2 && !surfaceGestureActive) {
            forcedMultiGesture = true
            val cancel = MotionEvent.obtain(ev)
            cancel.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            beginPinch(ev)
            return true
        }
        if (forcedMultiGesture) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> if (ev.pointerCount >= 2) beginPinch(ev)
                MotionEvent.ACTION_MOVE -> if (ev.pointerCount >= 2 && transforming) updatePinch(ev)
                MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (transforming) nativeEndZoom()
                    transforming = false
                    if (ev.actionMasked != MotionEvent.ACTION_POINTER_UP) forcedMultiGesture = false
                }
            }
            return true
        }
        // 按钮音效已改为震动: 由 Compose 的 epClickable/UiFeedback 只在真实按钮/子菜单点击时触发,
        // 面板空白点击不再震动; 滑动条由 UiFeedback.slider 渐进震动.
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            // 笔画/手势结束: 350ms 后立刻落盘一次, 缩小"抬手即被杀"的丢失窗口
            handler.removeCallbacks(durableAfterInput)
            handler.postDelayed(durableAfterInput, 350L)
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun parseLayerMeta(raw: String): List<Pair<String, Int>> {
        if (raw.isBlank()) return emptyList()
        return raw.split('').mapNotNull { ent ->
            val p = ent.lastIndexOf('')
            if (p < 0) return@mapNotNull null
            ent.substring(0, p) to ((ent.substring(p + 1).toIntOrNull() ?: 1000).coerceIn(0, 1000))
        }
    }

    private fun parseStats(s: String) {
        fun grab(r: Regex): Int? = r.find(s)?.groupValues?.get(1)?.toIntOrNull()
        grab(RE_TOOL)?.let { toolState.intValue = it }
        grab(RE_POLYV)?.let { polyVertsState.intValue = it }
        grab(RE_MEASF)?.let { measureFixedState.value = it != 0 }
        grab(RE_MEASSP)?.let { measurePendingState.value = it != 0 }
        grab(RE_LAYERS)?.let { layersState.intValue = it }
        RE_ACTIVE.find(s)?.groupValues?.get(1)?.toIntOrNull()?.let { activeState.intValue = it }
        val pseq = grab(RE_PSEQ) ?: 0
        if (pseq != lastPickSeq) {
            lastPickSeq = pseq
            val mixN = pseq - MixPickHub.startSeq.intValue
            val pick = RE_PICK.find(s)?.groupValues?.get(1)
                ?.toLongOrNull(16)?.toInt()
            val pickPrev = RE_PICKPREV.find(s)?.groupValues?.get(1)
                ?.toLongOrNull(16)?.toInt()
            if (pick != null) {
                val c = toNativeColor(pick)   // 原生字节序 ↔ ARGB 对称交换
                when (MixPickHub.stage.intValue) {
                    0 -> {
                        // 两色混合第一色: 只记录, 不改画笔; 继续等待第二色。
                        // 若两次吸色都发生在 2Hz stats 轮询间隔内, 用 pickprev 补上第一色。
                        if (mixN >= 2 && pickPrev != null) {
                            applyMixColor(toNativeColor(pickPrev), c)
                        } else {
                            MixPickHub.colorA.intValue = c
                            MixPickHub.stage.intValue = 1
                            pickingState.value = true
                        }
                    }
                    1 -> applyMixColor(MixPickHub.colorA.intValue, c)
                    else -> {
                        brushColorState.intValue = c
                        val nrgb = toNativeColor(c)
                        nativeSetBrush(brushPxState.floatValue, nrgb)
                        syncTextFloatColor(nrgb)
                        pickingState.value = false
                    }
                }
            } else if (MixPickHub.stage.intValue < 0) {
                pickingState.value = false
            }
        }
    }

    // 两色混合第二色落下: HSV 中间值合成并应用
    private fun applyMixColor(a: Int, b: Int) {
        val mid = mixMidpointColor(a, b)
        brushColorState.intValue = mid
        brushAlphaState.intValue = (mid ushr 24) and 0xFF
        val nrgb = toNativeColor(mid)
        nativeSetBrush(brushPxState.floatValue, nrgb)
        syncTextFloatColor(nrgb)
        MixPickHub.stage.intValue = -1
        pickingState.value = false
        android.widget.Toast.makeText(
            this, String.format(i18n("混合色 #%06X 已应用"), mid and 0xFFFFFF),
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    private fun requestHighRefresh() {
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            @Suppress("DEPRECATION")
            val d = wm.defaultDisplay
            val best = d.supportedModes.maxByOrNull { it.refreshRate } ?: return
            val lp = window.attributes
            lp.preferredDisplayModeId = best.modeId
            window.attributes = lp
        } catch (_: Throwable) { }
    }

    private fun hideSystemBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        }
    }

    // 音量键还给系统调音量(旧原型曾把 音量+/− 接成切工具/裁剪, 已移除)
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        // 横屏截屏常见组合=音量下+电源: 先收起菜单/☰, 尽量让截图干净
        if (landscapeModeState.value &&
            (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ||
                keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP)) {
            com.endpix.nativeapp.ui.LandscapeRefHub.hideChromeTemporarily(2200L)
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        try { com.endpix.nativeapp.ui.LandscapeRefHub.flushPersist() } catch (_: Throwable) { }
        try { if (started) { if (com.endpix.nativeapp.ui.MapHub.visible) mapSaveActive() else saveActiveTab() } } catch (_: Throwable) { }   // 退场前最后落盘
        try { saveMapPrefs() } catch (_: Throwable) { }
        try { unregisterReceiver(batteryRc) } catch (_: Throwable) { }
        try { unregisterReceiver(screenOffRc) } catch (_: Throwable) { }
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            try {
                (screenCaptureCallback as? android.app.Activity.ScreenCaptureCallback)?.let {
                    unregisterScreenCaptureCallback(it)
                }
            } catch (_: Throwable) { }
        }
        val keepBrowserForPicker = !isFinishing &&
            com.endpix.nativeapp.ui.BrowserHub.hasPendingFileChooser()
        if (keepBrowserForPicker) {
            // 系统文件选择器导致 Activity 重建: 保留浏览器 WebView/标签页/选文件回调
            com.endpix.nativeapp.ui.BrowserHub.onHostDestroyed()
        } else {
            com.endpix.nativeapp.ui.BrowserHub.destroy()
            com.endpix.nativeapp.ui.ProxyHub.stop(this)
        }
        handler.removeCallbacksAndMessages(null)
        try { samExecutor.shutdownNow() } catch (_: Throwable) { }
        stopSamPlay()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        com.endpix.nativeapp.ui.BrowserHub.onTrimMemory(level)
        // 后台内存吃紧随时可能被杀: 先落盘
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            try {
                if (started) {
                    if (com.endpix.nativeapp.ui.MapHub.visible) mapSaveActive() else saveActiveTab()
                }
                saveTabPrefs()
                saveMapPrefs()
            } catch (_: Throwable) { }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 快速切到别的应用时, onPause 可能晚到; 失焦先存一次。
        // 但应用内对话框(设置等)也会抢走窗口焦点而 Activity 仍是 RESUMED:
        // 此时同步存地图/历史/快照会卡住焦点回调 >5s 直接 ANR, 必须跳过;
        // 真正退后台由 onPause/onStop 负责保存。
        if (!hasFocus && started) {
            val stillResumed = lifecycle.currentState.isAtLeast(
                androidx.lifecycle.Lifecycle.State.RESUMED
            )
            if (!stillResumed) {
                try {
                    if (com.endpix.nativeapp.ui.MapHub.visible) mapSaveActive() else saveActiveTab()
                } catch (_: Throwable) { }
            }
            try { saveTabPrefs(); saveMapPrefs() } catch (_: Throwable) { }
            lastDurableSaveMs = android.os.SystemClock.elapsedRealtime()
        }
    }

    // ---- SurfaceHolder.Callback ----
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // 横竖屏: 保留当前缩放和视口中心(不再强制 fit)
        fitViewOnNextSurface = false
        try {
            val v = nativeGetView()
            val sw = surfaceView.width
            val sh = surfaceView.height
            if (v != null && v.size >= 3 && v[0] > 0f && sw > 0 && sh > 0) {
                savedViewZoom = v[0]
                savedViewCenterX = v[1] + sw * 0.5f / v[0]
                savedViewCenterY = v[2] + sh * 0.5f / v[0]
                savedViewPanX = v[1]
                savedViewPanY = v[2]
                savedViewTabId = activeTabState.intValue
                hasSavedView = true
                preserveViewOnRotate = true
            }
        } catch (_: Throwable) { }
        // 方向只由按钮显式切换(PORTRAIT/LANDSCAPE), 设备重力旋转不会触发这里的方向翻转
        val land = newConfig.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        // HSV 打开时旋转到横屏: 保持 MainScreen, 用紧凑横屏布局显示调色盘
        if (com.endpix.nativeapp.ui.HsvHub.open) {
            landscapeModeState.value = false
            return
        }
        // 回放中允许横屏播放, 但不启用横屏模式(不隐藏 UI/不停笔/不截横屏图)
        if (com.endpix.nativeapp.ui.ReplayHub.visible) {
            landscapeModeState.value = false
            return
        }
        if (land != landscapeModeState.value) {
            if (land && started) {
                // 旧项目横屏: 隐藏 UI、停止绘制。进横屏前把当前画布(含浮起选区/变换)存进快照:
                // 不落定选区——否则转回竖屏框选状态会被吃掉; surface 若被重建也能从快照原样恢复。
                // 地图编辑器同样进入画布同款横屏模式(全屏地图 + 左下☰), 进横屏前存好地图/草稿。
                if (com.endpix.nativeapp.ui.MapHub.visible) mapSaveActive() else saveActiveTab()
            }
            landscapeModeState.value = land
            com.endpix.nativeapp.ui.LandscapeRefHub.resetChrome()
        }
    }

    private fun captureLandscapeScreenshot() {
        try {
            val dm = resources.displayMetrics
            val w = dm.widthPixels
            val h = dm.heightPixels
            if (w <= 0 || h <= 0) return
            val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            val sv = surfaceView ?: return
            android.view.PixelCopy.request(sv, bmp, { result ->
                if (result == android.view.PixelCopy.SUCCESS) {
                    // 截图必须同时带水印+签名: 不看横屏显示开关, 一律烘焙
                    val wm = watermarkState.value.copy(wmOn = true, sigOn = true)
                    bakeWatermark(bmp, wm, 1, sigIconBitmapState.value)
                    Thread {
                        try {
                            val name = "endpix_landscape_" + System.currentTimeMillis() + ".png"
                            var where = ""
                            if (android.os.Build.VERSION.SDK_INT >= 29) {
                                val values = android.content.ContentValues().apply {
                                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                                        android.os.Environment.DIRECTORY_PICTURES + "/endpix")
                                    put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                                }
                                val uri = contentResolver.insert(
                                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                                if (uri != null) {
                                    contentResolver.openOutputStream(uri)?.use {
                                        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                                    }
                                    values.clear()
                                    values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                                    contentResolver.update(uri, values, null, null)
                                    where = i18n("相册/Pictures/endpix/$name", "Gallery/Pictures/endpix/$name", "Galeri/Pictures/endpix/$name", "Галерея/Pictures/endpix/$name")
                                }
                            }
                            if (where.isEmpty()) {
                                val dir = java.io.File(getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "endpix")
                                dir.mkdirs()
                                val f = java.io.File(dir, name)
                                java.io.FileOutputStream(f).use {
                                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                                }
                                where = f.absolutePath
                            }
                            runOnUiThread {
                                android.widget.Toast.makeText(this, i18n("截图已保存: $where", "Screenshot saved: $where", "Tangkapan layar disimpan: $where", "Скриншот сохранен: $where"),
                                    android.widget.Toast.LENGTH_LONG).show()
                            }
                        } catch (e: Throwable) {
                            runOnUiThread {
                                android.widget.Toast.makeText(this, i18n("截图保存失败"), android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }.start()
                } else {
                    android.widget.Toast.makeText(this, i18n("截图失败($result)", "Screenshot failed ($result)", "Tangkapan layar gagal ($result)", "Не удалось сделать снимок экрана ($result)"), android.widget.Toast.LENGTH_SHORT).show()
                }
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        } catch (_: Throwable) {
            android.widget.Toast.makeText(this, i18n("截图失败"), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val r = holder.surfaceFrame
        started = nativeStart(holder.surface, r.width(), r.height(), canvasW, canvasH, canvasLayers)
        if (started) {
            applyCanvasStyle()
            applyBrush()   // 新引擎: 恢复笔刷大小/颜色/预设
            pushChainPalette()
            try { nativeSetGrayView(if (com.endpix.nativeapp.ui.GrayViewPrefs.on) 1 else 0) } catch (_: Throwable) { }
            try { nativeSetExtremePerf(if (com.endpix.nativeapp.ui.PerfPrefs.extreme) 1 else 0) } catch (_: Throwable) { }
            try { nativeSetSelHoldMs(com.endpix.nativeapp.ui.SelectionPrefs.holdMs) } catch (_: Throwable) { }
            try { nativeSetSelMagnifier(if (com.endpix.nativeapp.ui.SelectionPrefs.magnifier) 1 else 0) } catch (_: Throwable) { }
            try { nativeSetSelAutoGrab(if (com.endpix.nativeapp.ui.SelectionPrefs.autoGrab) 1 else 0) } catch (_: Throwable) { }
            try {
                applyMapStyleNative()
            } catch (_: Throwable) { }
            try {
                val sh = com.endpix.nativeapp.ui.MapSymmetryHub
                sh.applyToEngine?.invoke(sh.on, sh.mode, sh.angle)
            } catch (_: Throwable) { }
            uploadTilingMarkerAtlas()
            if (mapModeActive && com.endpix.nativeapp.ui.MapHub.activeId > 0) {
                val hub = com.endpix.nativeapp.ui.MapHub
                val t = hub.activeTab()
                val mf = mapActiveFile()
                val already = mapEngineId == hub.activeId &&
                    ((try { nativeMapSize()?.getOrNull(0) ?: 0 } catch (_: Throwable) { 0 }) > 0)
                var mok = already
                if (!already) {
                    if (mf != null && mf.exists()) mok = try { nativeMapLoad(mf.absolutePath) } catch (_: Throwable) { false }
                    if (!mok && t != null) try { nativeMapNew(t.wTiles, t.hTiles, t.tileW, t.tileH, 2) } catch (_: Throwable) { }
                    mapEngineId = hub.activeId
                }
                try { nativeMapSetScene(1) } catch (_: Throwable) { }
                refreshMapInfo()
                reloadMapAtlas()
                hub.chooseTool(hub.tool)
                hub.chooseTile(hub.selectedTile)
                try { com.endpix.nativeapp.ui.MapHub.pushTilingMeta() } catch (_: Throwable) { }
                hub.loadTilingObjects(t)
                if (t != null) ensureTileProps(t.id)
                restoreDraftAfterMapLoad()
                // 视口恢复放最后: 草稿/组装块装载会重置为适配缩放, 这里用切后台前保存的视口覆盖
                restoreMapView(hub.activeId)
                if (!already && !mok && mf != null) try { nativeMapSave(mf.absolutePath) } catch (_: Throwable) { }
                canvasLoadedInEngine = false
            } else {
            nativeLoadSnapshot(activeTabFile().absolutePath)   // 新引擎: 恢复当前标签的画布
            nativeSetTabHistory(activeTabState.intValue)       // 撤销栈按标签归位
            noteActiveTabSizeLater(600)                        // 冷启动活动标签的尺寸(快照解析失败也能显示)
            var restoredTabView = false
            var restoredTimelineView = false
            if (preserveViewOnRotate && hasSavedView && savedViewZoom > 0f &&
                savedViewTabId == activeTabState.intValue
            ) {
                // 横竖屏重建 Surface: 保持缩放, 视口中心落在同一画布点
                val z = savedViewZoom
                val nw = r.width().toFloat()
                val nh = r.height().toFloat()
                nativeSetView(z, savedViewCenterX - nw * 0.5f / z,
                    savedViewCenterY - nh * 0.5f / z)
                preserveViewOnRotate = false
            } else if (fitViewOnNextSurface) {
                nativeResetView()
                fitViewOnNextSurface = false
            } else {
                // 先恢复该标签自己的视角; 没有记录时沿用后台返回的全局视角, 再不行就 fit
                val tv = readTabView(activeTabState.intValue)
                if (tv != null) {
                    nativeSetView(tv[0], tv[1], tv[2])
                    restoredTabView = true
                    restoredTimelineView = prefs?.getBoolean(
                        tabViewTimelineKey(activeTabState.intValue), false
                    ) == true
                }
                else if (hasSavedView && savedViewZoom > 0f && savedViewTabId == activeTabState.intValue)
                    nativeSetView(savedViewZoom, savedViewPanX, savedViewPanY)
                else nativeResetView()
            }
            flushPendingImport()               // 选图期间引擎被释放时, 这里补导入
            // 启动/回前台时如果时间轴是开着的: 刚才恢复的是标签全屏视角, 重新摆到性能栏-时间轴中间;
            // 但若保存的视角本身就是时间轴开启时用户调过的视角, 保持不动(后台回来不重置)
            if (!(timelineOpenState.value && restoredTabView && restoredTimelineView)) {
                refitTimelineViewSoon()
            }
            // 调试: files/import_test.png 存在则直接导入(验证引擎导入链路, 用完自动删)
            try {
                val f = java.io.File(filesDir, "import_test.png")
                if (f.exists()) {
                    val bmp = BitmapFactory.decodeFile(f.absolutePath)
                    if (bmp != null) {
                        val w = bmp.width; val h = bmp.height
                        val argb = IntArray(w * h)
                        bmp.getPixels(argb, 0, w, 0, 0, w, h)
                        for (i in argb.indices) {
                            val c = argb[i]
                            argb[i] = (c and 0xFF00FF00.toInt()) or
                                ((c and 0xFF) shl 16) or ((c ushr 16) and 0xFF)
                        }
                        nativeImportImage(w, h, argb)
                        bmp.recycle()
                    }
                    f.delete()
                }
            } catch (_: Throwable) { }
            canvasLoadedInEngine = true
            }
        }
        try {
            if (started && java.io.File(getExternalFilesDir(null), "stress").exists()) nativeSetStress(true)
            if (started) {
                nativeSetInsets(0, 0, 0, 0)   // 旧项目布局: 画布全屏, 按钮浮在上面
                applyEngineUiSettings()
                if (recordOnState.value) resumeNativeRecording()
            }
        } catch (_: Throwable) { }
        // 异步初始化失败(running_ 已变 false)时, 2.5 秒后自愈重建一次
        surfaceView.postDelayed({
            if (started && !nativeIsAlive()) ensureEngineStarted()
        }, 2500)
    }

    // 长时间后台/GL context 丢失后引擎线程可能已经退出: 只要 Surface 有效就重建一次
    private fun ensureEngineStarted() {
        if (started && nativeIsAlive()) return
        val h = surfaceView.holder
        if (h == null || !h.surface.isValid) return
        val r = h.surfaceFrame
        nativeStop()
        mapEngineId = -1   // 新引擎: 地图文档已清空, 之后按 id 重新加载并从 .hist 恢复历史
        started = nativeStart(h.surface, r.width(), r.height(), canvasW, canvasH, canvasLayers)
        if (started) {
            applyCanvasStyle()
            applyBrush()   // 新引擎: 恢复笔刷大小/颜色/预设
            try { nativeSetGrayView(if (com.endpix.nativeapp.ui.GrayViewPrefs.on) 1 else 0) } catch (_: Throwable) { }
            try { nativeSetExtremePerf(if (com.endpix.nativeapp.ui.PerfPrefs.extreme) 1 else 0) } catch (_: Throwable) { }
            try { nativeSetSelHoldMs(com.endpix.nativeapp.ui.SelectionPrefs.holdMs) } catch (_: Throwable) { }
            try { nativeSetSelMagnifier(if (com.endpix.nativeapp.ui.SelectionPrefs.magnifier) 1 else 0) } catch (_: Throwable) { }
            try { nativeSetSelAutoGrab(if (com.endpix.nativeapp.ui.SelectionPrefs.autoGrab) 1 else 0) } catch (_: Throwable) { }
            try {
                applyMapStyleNative()
            } catch (_: Throwable) { }
            uploadTilingMarkerAtlas()
            if (mapModeActive && com.endpix.nativeapp.ui.MapHub.activeId > 0) {
                val hub = com.endpix.nativeapp.ui.MapHub
                val t = hub.activeTab()
                val mf = mapActiveFile()
                var mok = false
                if (mf != null && mf.exists()) mok = try { nativeMapLoad(mf.absolutePath) } catch (_: Throwable) { false }
                if (!mok && t != null) try { nativeMapNew(t.wTiles, t.hTiles, t.tileW, t.tileH, 2) } catch (_: Throwable) { }
                mapEngineId = hub.activeId
                try { nativeMapSetScene(1) } catch (_: Throwable) { }
                refreshMapInfo(); reloadMapAtlas()
                hub.chooseTool(hub.tool); hub.chooseTile(hub.selectedTile)
                try { com.endpix.nativeapp.ui.MapHub.pushTilingMeta() } catch (_: Throwable) { }
                hub.loadTilingObjects(t)
                if (t != null) ensureTileProps(t.id)
                restoreDraftAfterMapLoad()
                // 视口恢复放最后: 草稿/组装块装载会重置为适配缩放, 这里用切后台前保存的视口覆盖
                restoreMapView(hub.activeId)
                if (!mok && mf != null) try { nativeMapSave(mf.absolutePath) } catch (_: Throwable) { }
                canvasLoadedInEngine = false
            } else {
                nativeLoadSnapshot(activeTabFile().absolutePath)
                nativeSetTabHistory(activeTabState.intValue)
                nativeRequestRedraw()
                flushPendingImport()
                refitTimelineViewSoon()
                canvasLoadedInEngine = true
            }
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        nativeResize(width, height)
        nativeRequestRedraw()   // 旋转/Surface 改尺寸后立即整屏重绘, 不等下一次输入
        fitViewOnNextSurface = false   // 横竖屏若没重建 Surface, 这里消费掉标记
        preserveViewOnRotate = false   // 引擎 onSize 已按中心保留视角
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (started && com.endpix.nativeapp.ui.MapHub.visible) {
            // 地图模式: 引擎重建后要恢复同一视口, 不能落回适配缩放
            captureMapView()
            try { saveMapPrefs() } catch (_: Throwable) { }
        } else if (started && !fitViewOnNextSurface) rememberActiveView()
        nativeStop()
        started = false
    }

    // 模板库「地图」分类: 选 RW 安装包
    private var rwTplApkLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    // 设置 → 游戏安装包: 手动添加安装包选择器
    private var gameApkPickLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var rwModPickLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    private var tplTmxExportLauncher: androidx.activity.result.ActivityResultLauncher<String>? = null
    private var pendingTplTmxExport: String? = null
    private var dbgLoadDone = false
    // --es loadPath <绝对路径>: 启动后直接走「加载文件」(正式包也可用, 供自动化/调试)
    private var loadPathDone = false
    // endmce 联动: 启动时解析一次 endmceReturn/endmceTarget/endmceOriginal/endmceName
    private var endmceBridgeParsed = false
    // endmce 联动: 从 endmce 打开的图片使用临时标签, 完成编辑返回后自动关闭/清空
    private var endmcePendingImport = false
    private var endmceBridgeTabId = -1
    // 自动更新只在本次进程首次启动时检查/弹窗; 从后台回来不再重复提示
    private var updatePromptForeground = false

    private fun markEndmceBridgeTab(id: Int) {
        endmceBridgeTabId = id
        prefs?.edit()?.putInt("endmceBridgeTabId", id)?.apply()
    }

    private fun clearEndmceBridgeTabMark() {
        endmceBridgeTabId = -1
        endmcePendingImport = false
        prefs?.edit()?.remove("endmceBridgeTabId")?.apply()
    }

    /** Close/reset the temporary tab created for an image opened from endmce. */
    private fun discardEndmceBridgeTab() {
        val id = endmceBridgeTabId
        clearEndmceBridgeTabMark()
        if (id < 0 || tabsState.value.none { it.id == id }) return
        if (tabsState.value.size > 1) {
            closeTab(id)
        } else {
            resetSingleTabToBlank(id)
        }
    }

    private fun resetSingleTabToBlank(id: Int) {
        stopRecordingOnTabSwitch()
        if (started) {
            nativeConfirmSel()
            nativeCancelShapePreview()
            nativeCancelSel()
            nativeDropTabHistory(id)
        }
        prefs?.edit()?.remove(tabViewKey(id))?.remove("tabCreated_$id")?.remove("tabUsage_$id")?.apply()
        try { java.io.File(tabFile(id).absolutePath + ".thumb").delete() } catch (_: Throwable) { }
        tabSizesState.remove(id)
        recordTabs.remove(id)
        tabsState.value = tabsState.value.map {
            if (it.id == id) it.copy(name = i18n("画布$id", "Canvas $id", "Kanvas $id", "Холст $id")) else it
        }
        saveTabPrefs()
        if (started) {
            nativeNewDocument(0, 0)
            nativeSetTabHistory(id)
            nativeSaveSnapshotAsync(tabFile(id).absolutePath)
            nativeResetView()
            refitTimelineViewSoon()
            noteActiveTabSizeLater(300)
        }
    }

    /**
     * Older endmce bridge launches created canvas tabs named with the first 12
     * digits of the endmce staging timestamp (e.g. 179812452788). Those tabs
     * were left behind forever and could fill the 8-tab limit; clean them up
     * once on resume (never touching the current bridge tab).
     */
    private fun cleanupLegacyEndmceTabs() {
        val nameRe = Regex("^[0-9]{12}$")
        val ids = tabsState.value.filter {
            it.id != endmceBridgeTabId &&
                nameRe.matches(it.name) &&
                (it.name.toLongOrNull() ?: 0L) in 160000000000L..199999999999L
        }.map { it.id }
        for (id in ids) {
            if (tabsState.value.none { it.id == id }) continue
            if (tabsState.value.size > 1) closeTab(id) else resetSingleTabToBlank(id)
        }
    }

    private fun parseEndmceBridgeIntent() {
        if (endmceBridgeParsed) return
        endmceBridgeParsed = true
        val i = intent
        val ret = i?.getBooleanExtra("endmceReturn", false) == true
        val target = i?.getStringExtra("endmceTarget")
        val targetUri = i?.getStringExtra("endmceTargetUri")
        if (ret && (!target.isNullOrBlank() || !targetUri.isNullOrBlank())) {
            com.endpix.nativeapp.ui.EndmceBridge.configure(
                target,
                i?.getStringExtra("endmceOriginal"),
                i?.getStringExtra("endmceName"),
                targetUri,
            )
            com.endpix.nativeapp.ui.EndmceBridge.onSaveAndReturn = { saveAndReturnToEndmce() }
        } else {
            com.endpix.nativeapp.ui.EndmceBridge.configure(null, null, null, null)
            com.endpix.nativeapp.ui.EndmceBridge.onSaveAndReturn = null
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val newBridge = intent.getBooleanExtra("endmceReturn", false) == true &&
            (!intent.getStringExtra("endmceTarget").isNullOrBlank() ||
                !intent.getStringExtra("endmceTargetUri").isNullOrBlank())
        if (newBridge) discardEndmceBridgeTab()   // 新一次编辑开始时清掉上一次的临时标签
        setIntent(intent)
        endmceBridgeParsed = false
        loadPathDone = false
        parseEndmceBridgeIntent()
        consumeViewIntent(intent)
    }

    private fun saveAndReturnToEndmce() {
        val bridge = com.endpix.nativeapp.ui.EndmceBridge
        val target = bridge.targetPath
        val targetUri = bridge.targetUri
        if ((target.isNullOrBlank() && targetUri.isNullOrBlank()) || bridge.busy) return
        val returnArg = if (!targetUri.isNullOrBlank()) targetUri!! else target!!
        bridge.busy = true
        bridge.status = i18n("正在保存…")
        Thread {
            var ok = false
            var err = ""
            try {
                val tmp = java.io.File(cacheDir, "endmce_return.png")
                if (tmp.exists()) tmp.delete()
                val r = try {
                    nativeExportPng(tmp.absolutePath, 1)
                } catch (e: Throwable) {
                    "err ${e.message}"
                }
                if (!r.startsWith("ok") || !tmp.exists() || tmp.length() <= 0L) {
                    err = if (r.startsWith("ok")) "导出失败" else r
                } else {
                    val out = if (!targetUri.isNullOrBlank()) {
                        java.io.File(cacheDir, "endmce_return_out.bin")
                    } else {
                        java.io.File(target!!)
                    }
                    out.parentFile?.mkdirs()
                    val extName = if (!targetUri.isNullOrBlank()) {
                        bridge.displayName.ifBlank { "image.png" }
                    } else {
                        out.name
                    }
                    val ext = extName.substringAfterLast('.', "").lowercase()
                    val part = java.io.File(out.parentFile, out.name + ".part")
                    if (part.exists()) part.delete()
                    if (ext.isEmpty() || ext == "png") {
                        try {
                            tmp.copyTo(part, overwrite = true)
                            ok = part.length() > 0
                        } catch (e: Throwable) {
                            err = e.message ?: "写入失败"
                            ok = false
                        }
                    } else {
                        val bmp = android.graphics.BitmapFactory.decodeFile(tmp.absolutePath)
                        if (bmp == null) {
                            err = "解码失败"
                        } else {
                            val fmt = when (ext) {
                                "jpg", "jpeg" -> android.graphics.Bitmap.CompressFormat.JPEG
                                "webp" -> if (android.os.Build.VERSION.SDK_INT >= 30)
                                    android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS
                                else android.graphics.Bitmap.CompressFormat.WEBP
                                else -> android.graphics.Bitmap.CompressFormat.PNG
                            }
                            try {
                                part.outputStream().use { os -> ok = bmp.compress(fmt, 100, os) }
                            } catch (e: Throwable) {
                                err = e.message ?: "写入失败"
                                ok = false
                            }
                            bmp.recycle()
                        }
                    }
                    if (ok) {
                        if (out.exists()) out.delete()
                        if (!part.renameTo(out)) {
                            try {
                                part.copyTo(out, overwrite = true)
                                part.delete()
                                ok = true
                            } catch (e: Throwable) {
                                err = e.message ?: "写入失败"
                                ok = false
                            }
                        }
                    }
                    if (!ok && part.exists()) part.delete()
                    if (ok && !targetUri.isNullOrBlank()) {
                        try {
                            val outUri = android.net.Uri.parse(targetUri)
                            val os = try {
                                contentResolver.openOutputStream(outUri, "wt")
                            } catch (_: Throwable) {
                                contentResolver.openOutputStream(outUri, "w")
                            }
                            if (os == null) {
                                ok = false
                                err = "无法写入返回图像"
                            } else {
                                os.use { o ->
                                    out.inputStream().use { ins -> ins.copyTo(o) }
                                    o.flush()
                                }
                            }
                        } catch (e: Throwable) {
                            ok = false
                            err = e.message ?: "写入失败"
                        }
                        try { out.delete() } catch (_: Throwable) { }
                    }
                }
            } catch (e: Throwable) {
                err = e.message ?: "保存失败"
                ok = false
            }
            runOnUiThread {
                bridge.busy = false
                if (ok) {
                    // 临时标签不再滞留 endpix: 返回 endmce 前关闭它(只有一个标签时重置为空画布)
                    discardEndmceBridgeTab()
                    bridge.reset()
                    intent?.let { i ->
                        i.removeExtra("endmceReturn")
                        i.removeExtra("endmceTarget")
                        i.removeExtra("endmceTargetUri")
                        i.removeExtra("endmceOriginal")
                        i.removeExtra("endmceName")
                    }
                    android.widget.Toast.makeText(this,
                        i18n("已保存，正在返回 endmce"), android.widget.Toast.LENGTH_SHORT).show()
                    try {
                        val li = android.content.Intent().apply {
                            setClassName("com.endmce.app", "com.endmce.app.MainActivity")
                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            putExtra("endmceBridgeFile", returnArg)
                            bridge.originalPath?.let { putExtra("endmceBridgeOriginal", it) }
                        }
                        startActivity(li)
                    } catch (e: Throwable) {
                        android.widget.Toast.makeText(this,
                            i18n("无法打开 endmce：${e.message}"), android.widget.Toast.LENGTH_LONG).show()
                    }
                } else {
                    bridge.status = i18n("保存失败：$err")
                    android.widget.Toast.makeText(this,
                        i18n("保存失败：$err"), android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** 其他应用「打开方式 / 用 EndPix 打开」传入的文件 URI: 转到现有加载文件流程(只消费一次). */
    private fun consumeViewIntent(i: android.content.Intent?) {
        if (i == null || i.action != android.content.Intent.ACTION_VIEW) return
        val data = i.data ?: return
        // 只改 action 防止 onResume 重复消费; 保留 data 直到加载发起, 避免清 data 导致临时 URI 读权限/引用丢失
        try { i.action = android.content.Intent.ACTION_MAIN } catch (_: Throwable) { }
        handler.postDelayed({
            try { doLoadFile(data) } catch (t: Throwable) {
                android.util.Log.i("EndpixLoad", "open-with failed: $t", t)
                android.widget.Toast.makeText(this, i18n("打开文件失败: ${t.message}"),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }, 1200)
    }

    override fun onResume() {
        super.onResume()
        parseEndmceBridgeIntent()
        consumeViewIntent(intent)
        handler.removeCallbacks(durableSaveRunnable)
        handler.postDelayed(durableSaveRunnable, 600)   // 前台持续自动落盘
        com.endpix.nativeapp.ui.BrowserHub.onHostResume()
        beginTabUsage(activeTabState.intValue)   // 前台使用时长从回到应用开始累计
        flushPendingImport()
        // 自动检查更新只在本次进程第一次启动时做一次; 不再弹更新弹窗,
        // 有更新时只在 设置→调整设置→软件更新 右上角显示绿点
        updatePromptForeground = true
        // 更新下载状态恢复: 已下完 -> 立即安装; 中断 -> 继续下载; 下载中 -> 显示进度
        com.endpix.nativeapp.ui.UpdateHub.restore(this)
        if (!updateAutoCheckedProcess && com.endpix.nativeapp.ui.UpdatePrefs.autoCheck) {
            updateAutoCheckedProcess = true
            handler.postDelayed({
                com.endpix.nativeapp.ui.UpdateHub.check(this)
            }, 1500)
        }
        if (!started || !nativeIsAlive()) ensureEngineStarted() else nativeRequestRedraw()
        if (!com.endpix.nativeapp.ui.EndmceBridge.active && endmceBridgeTabId >= 0) {
            discardEndmceBridgeTab()   // 普通启动时清理上次未保存返回而残留的临时标签
        }
        cleanupLegacyEndmceTabs()   // 清理旧版本遗留的 endmce 时间戳临时标签
        if (com.endpix.nativeapp.ui.FeatureGate.WHITE_NOISE) {
            com.endpix.nativeapp.ui.NatureNoise.resumeEngine(noiseMixState.value)
        } else {
            com.endpix.nativeapp.ui.NatureNoise.suspendEngine()   // 白噪音暂时停用
        }
        // DEBUG 自动化: adb 拉起时用 --es dbgLoadPath <路径> 直接走"加载文件"流程(测试 PSD/ASE 用)
        val debuggable = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        // 正式包通道: --es loadPath <路径> 启动即加载(供真机自动化导入地图/图片)
        if (!loadPathDone) {
            val lp = intent?.getStringExtra("loadUri")?.takeIf { it.isNotBlank() }
                ?: intent?.getStringExtra("loadPath")
            android.util.Log.i("EndpixLoad", "loadPath check lp=${lp?.take(80)} done=$loadPathDone")
            if (!lp.isNullOrBlank()) {
                loadPathDone = true
                val bridge = com.endpix.nativeapp.ui.EndmceBridge
                val fromEndmce = bridge.active &&
                    (lp == bridge.targetPath || lp == bridge.targetUri)
                handler.postDelayed({
                    try {
                        val u = if (lp.startsWith("content://")) {
                            android.net.Uri.parse(lp)
                        } else {
                            android.net.Uri.fromFile(java.io.File(lp))
                        }
                        doLoadFile(u, fromEndmce = fromEndmce)
                    } catch (_: Throwable) {
                        if (fromEndmce) endmcePendingImport = false
                    }
                }, 1200)
                intent?.removeExtra("loadUri")
                intent?.removeExtra("loadPath")
            }
        }
        android.util.Log.i("EndpixLoad", "onResume debuggable=$debuggable done=$dbgLoadDone dbg=${intent?.getStringExtra("dbgLoadPath")}")
        if (debuggable && !dbgLoadDone) {
            dbgLoadDone = true
            intent?.getStringExtra("dbgLoadPath")?.let { path ->
                handler.postDelayed({
                    try { doLoadFile(android.net.Uri.fromFile(java.io.File(path))) } catch (_: Throwable) { }
                }, 1200)
            }
            intent?.getStringExtra("dbgImportTemplate")?.let { path ->
                handler.postDelayed({
                    try { importTemplate(android.net.Uri.fromFile(java.io.File(path))) } catch (_: Throwable) { }
                }, 1500)
            }
            intent?.getStringExtra("dbgExportPng")?.let { out ->
                handler.postDelayed({
                    Thread {
                        val r = try { nativeExportPng(out, 1) } catch (e: Throwable) { "err ${e.message}" }
                        android.util.Log.i("EndpixLoad", "dbg export png r=$r bytes=${java.io.File(out).length()}")
                    }.start()
                }, 2000)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        try { com.endpix.nativeapp.ui.LandscapeRefHub.flushPersist() } catch (_: Throwable) { }
        pauseTabUsage()   // 离开应用先结算当前标签使用时长
        com.endpix.nativeapp.ui.BrowserHub.onHostPause()
        // 更新弹窗只属于本次启动: 退到后台时收起, 回来不再弹
        updatePromptForeground = false
        com.endpix.nativeapp.ui.UpdatePromptHub.hide()
        handler.removeCallbacks(durableSaveRunnable)
        com.endpix.nativeapp.ui.NatureNoise.suspendEngine()   // 白噪音只在前台响(淡出)
        val v = if (com.endpix.nativeapp.ui.MapHub.visible) null else currentView()
        if (v != null) {
            savedViewZoom = v[0]; savedViewPanX = v[1]; savedViewPanY = v[2]
            savedViewTabId = activeTabState.intValue
            hasSavedView = true
            writeTabView(activeTabState.intValue, v)
        }
        // 不再落定选区: 快照 v3 会把裁剪浮层/变换/选区一起存盘, 回前台继续操作
        // 未完成的形状/渐变预览不能存进快照(渐变会改图层像素), 存盘前先还原
        if (started) nativeCancelShapePreview()
        if (started) {
            if (com.endpix.nativeapp.ui.MapHub.visible) mapSaveActive() else saveActiveTab()
        }   // 离开应用立即缓存(同步等待写盘)
        try { saveMapPrefs() } catch (_: Throwable) { }
        lastDurableSaveMs = android.os.SystemClock.elapsedRealtime()
        recordedFramesState.intValue = countRecordedFrames()
        saveUiSessionPrefs()
    }

    override fun onStop() {
        super.onStop()
        try { com.endpix.nativeapp.ui.LandscapeRefHub.flushPersist() } catch (_: Throwable) { }
        if (started) {
            if (com.endpix.nativeapp.ui.MapHub.visible) {
                mapSaveActive()
            } else {
                rememberActiveView()
                saveActiveTab()
            }
        }
        saveUiSessionPrefs()
        try { saveMapPrefs() } catch (_: Throwable) { }
    }

    private external fun nativeStart(surface: Surface, vw: Int, vh: Int, cw: Int, ch: Int, layers: Int): Boolean
    private external fun nativeSaveSnapshot(path: String)
    private external fun nativeSaveSnapshotAsync(path: String)
    private external fun nativeSnapshotDirty(): Boolean
    private external fun nativeIsStrokeDown(): Boolean
    private external fun nativePreviewActive(): Boolean
    private external fun nativeInputIdle(ms: Int): Boolean
    private external fun nativeForceSaveSnapshot(path: String)
    private external fun nativeLevelsHistogram(channel: Int): IntArray
    private external fun nativeApplyLevels(channel: Int, black: Int, white: Int, gamma: Float, outBlack: Int, outWhite: Int)
    private external fun nativeSetLevelsPreview(on: Boolean, luts: IntArray?)
    private external fun nativeApplyLevelsAll(luts: IntArray)
    private external fun nativeLoadSnapshot(path: String)
    private external fun nativeStop()
    private external fun nativeResize(vw: Int, vh: Int)
    private external fun nativeRequestRedraw()
    private external fun nativeImportRegion(x: Int, y: Int, w: Int, h: Int, px: IntArray)
    private external fun nativeImportSlices(w: Int, frameH: Int, layers: Int, frames: Int,
                                            names: Array<String>, layerW: IntArray,
                                            layerH: IntArray, px: IntArray, depth: Int)
    private external fun nativeImportSheet(sheetW: Int, sheetH: Int, cellW: Int, cellH: Int,
                                           cols: Int, rows: Int, offX: Int, offY: Int,
                                           cropFrames: Boolean,
                                           framesAcross: Boolean, layered: Boolean,
                                           depth: Int, px: IntArray)
    private external fun nativeCanvasSize(): IntArray?
    private external fun nativeSnapshotDims(path: String): IntArray?
    private external fun nativeFrameCount(): Int
    private external fun nativeLayerCount(): Int
    private external fun nativeReadRegion(x: Int, y: Int, w: Int, h: Int): IntArray?
    private external fun nativeLastCutPixels(): IntArray?

    // 当前引擎里的真实画布尺寸(切换标签/新建后 canvasW/H 字段会过期, 不能直接用)
    private fun currentCanvasDims(): Pair<Int, Int> {
        try {
            val v = nativeCanvasSize()
            if (v != null && v.size >= 2 && v[0] > 0 && v[1] > 0) return v[0] to v[1]
        } catch (_: Throwable) { }
        return canvasW to canvasH
    }

    // ---------- 帧/图层动态上限(按本机内存与当前画布大小估算) ----------
    private fun memBudgetBytes(): Long {
        return try {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            (mi.totalMem / 5).coerceIn(256L shl 20, 1536L shl 20)   // 约 20% 物理内存, 256MB~1.5GB
        } catch (_: Throwable) {
            512L shl 20
        }
    }

    // 一个"帧×图层"单元按画布全尺寸 25% 的内容量估算(帧只存非空 tile, 全尺寸太保守)
    private fun cellBytes(w: Int, h: Int): Long =
        maxOf(1L, w.toLong() * h.toLong() * 4L / 4L)

    private fun frameLimitHard() = 200
    private fun layerLimitHard() = 64

    private fun showCanvasLimitDialog(title: String, msg: String) {
        try {
            android.app.AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton(i18n("知道了"), null)
                .show()
        } catch (_: Throwable) {
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun checkAddFrame(): Boolean {
        val (w, h) = currentCanvasDims()
        val fr = try { nativeFrameCount() } catch (_: Throwable) { 1 }
        val ly = try { nativeLayerCount() } catch (_: Throwable) { 1 }
        if (fr + 1 > frameLimitHard()) {
            showCanvasLimitDialog(i18n("帧数已达上限"), i18n("当前最多 ${frameLimitHard()} 帧，请先删除不用的帧。",
                "At most ${frameLimitHard()} frames; delete unused frames first.", "Maksimal ${frameLimitHard()} bingkai; hapus bingkai yang tak terpakai dulu.", "Не более ${frameLimitHard()} кадров; сначала удалите неиспользуемые кадры."))
            return false
        }
        val need = (fr + 1).toLong() * ly.coerceAtLeast(1) * cellBytes(w, h)
        val budget = memBudgetBytes()
        if (need > budget) {
            showCanvasLimitDialog(
                i18n("帧数已达本机上限"),
                i18n(
                    "画布 ${w}×${h}，当前 $fr 帧 × $ly 层。\n" +
                        "再加 1 帧预计需要 ${need shr 20} MB，本机可用预算 ${budget shr 20} MB。\n" +
                        "请先删除帧或图层，或缩小画布后再试。",
                    "Canvas ${w}×${h}, currently $fr frames × $ly layers.\n" +
                        "One more frame needs about ${need shr 20} MB; available budget ${budget shr 20} MB.\n" +
                        "Delete frames or layers, or use a smaller canvas.",
                    "Kanvas ${w}×${h}, saat ini $fr bingkai × $ly lapisan.\n" +
                        "Satu bingkai lagi butuh sekitar ${need shr 20} MB; anggaran tersedia ${budget shr 20} MB.\n" +
                        "Hapus bingkai atau lapisan, atau pakai kanvas yang lebih kecil.",
                    "Холст ${w}×${h}, сейчас $fr кадров × $ly слоёв.\n" +
                        "Ещё один кадр потребует около ${need shr 20} МБ; доступно ${budget shr 20} МБ.\n" +
                        "Сначала удалите кадры или слои либо уменьшите холст."
                )
            )
            return false
        }
        return true
    }

    private fun checkAddLayer(): Boolean {
        val (w, h) = currentCanvasDims()
        val fr = try { nativeFrameCount() } catch (_: Throwable) { 1 }
        val ly = try { nativeLayerCount() } catch (_: Throwable) { 1 }
        if (ly + 1 > layerLimitHard()) {
            showCanvasLimitDialog(i18n("图层数已达上限"), i18n("当前最多 ${layerLimitHard()} 层，请先删除不用的图层。",
                "At most ${layerLimitHard()} layers; delete unused layers first.", "Maksimal ${layerLimitHard()} lapisan; hapus lapisan yang tak terpakai dulu.", "Не более ${layerLimitHard()} слоев; сначала удалите неиспользуемые слои."))
            return false
        }
        val need = fr.coerceAtLeast(1).toLong() * (ly + 1) * cellBytes(w, h)
        val budget = memBudgetBytes()
        if (need > budget) {
            showCanvasLimitDialog(
                i18n("图层数已达本机上限"),
                i18n(
                    "画布 ${w}×${h}，当前 $fr 帧 × $ly 层。\n" +
                        "再加 1 层预计需要 ${need shr 20} MB，本机可用预算 ${budget shr 20} MB。\n" +
                        "请先删除帧或图层，或缩小画布后再试。",
                    "Canvas ${w}×${h}, currently $fr frames × $ly layers.\n" +
                        "One more layer needs about ${need shr 20} MB; available budget ${budget shr 20} MB.\n" +
                        "Delete frames or layers, or use a smaller canvas.",
                    "Kanvas ${w}×${h}, saat ini $fr bingkai × $ly lapisan.\n" +
                        "Satu lapisan lagi butuh sekitar ${need shr 20} MB; anggaran tersedia ${budget shr 20} MB.\n" +
                        "Hapus bingkai atau lapisan, atau pakai kanvas yang lebih kecil.",
                    "Холст ${w}×${h}, сейчас $fr кадров × $ly слоёв.\n" +
                        "Ещё один слой потребует около ${need shr 20} МБ; доступно ${budget shr 20} МБ.\n" +
                        "Сначала удалите кадры или слои либо уменьшите холст."
                )
            )
            return false
        }
        return true
    }

    // 左下快捷键按钮的动作表(旧项目 BtnShortcuts 短按/长按)
    private fun installShortcutHandlers() {
        com.endpix.nativeapp.ui.ShortcutHub.handlers = mapOf(
            "grid" to {
                gridOnState.value = !gridOnState.value
                nativeSetOverlay(if (chkOnState.value) 1 else 0, if (gridOnState.value) 1 else 0)
                prefs?.edit()?.putBoolean("uiGrid", gridOnState.value)?.apply()
            },
            "recenter" to { nativeResetView() },
            "fit" to { nativeZoomFit() },
            "brush" to { shortcutSetTool(0) },
            "eraser" to { shortcutSetTool(2) },
            "select" to { shortcutSetTool(1) },
            "bucket" to { shortcutSetTool(3) },
            "shape" to { shortcutSetTool(4) },
            "undo" to { nativeUndo() },
            "redo" to { nativeRedo() },
            "frame_add" to { if (checkAddFrame()) nativeFrameOp(0, 0) },
            "frame_copy" to { if (checkAddFrame()) nativeFrameOp(1, 0) },
            "layer_add" to { if (checkAddLayer()) nativeLayerOp(0, 0) },
            "save" to {
                saveActiveTab()
                android.widget.Toast.makeText(this, i18n("已保存当前标签"), android.widget.Toast.LENGTH_SHORT).show()
            },
            "minimap" to {
                val on = !minimapOnState.value
                minimapOnState.value = on
                nativeSetMinimapActive(if (on) 1 else 0)
                prefs?.edit()?.putBoolean("uiMinimapOn", on)?.apply()
            },
            "ref" to {
                val on = !refOnState.value
                refOnState.value = on
                prefs?.edit()?.putBoolean("uiRefOn", on)?.apply()
            },
            "play" to { nativeFrameOp(4, 0) },
            "zoom_in" to {
                nativeZoom(2.0f, resources.displayMetrics.widthPixels * 0.5f,
                    resources.displayMetrics.heightPixels * 0.5f)
            },
            "zoom_out" to {
                nativeZoom(0.5f, resources.displayMetrics.widthPixels * 0.5f,
                    resources.displayMetrics.heightPixels * 0.5f)
            },
        )
    }

    private fun shortcutSetTool(t: Int) {
        toolState.intValue = t
        com.endpix.nativeapp.ui.ToolHub.current = t
        nativeSetTool(t)
        nativeSetEraseMode(if (t == 3 && eraseModeState.value) 1 else 0)
        applyBrush()
        if (t != 1) {
            nativeDeselect()
            pickingState.value = false
            nativeSetPickMode(0)
            MixPickHub.reset()
        }
        panModeState.value = false
    }

    private fun resizeAllowed(newW: Int, newH: Int): Boolean {
        val fr = try { nativeFrameCount() } catch (_: Throwable) { 1 }.coerceAtLeast(1)
        val ly = try { nativeLayerCount() } catch (_: Throwable) { 1 }.coerceAtLeast(1)
        val (cw, ch) = currentCanvasDims()
        if (newW <= cw && newH <= ch) return true
        val need = fr.toLong() * ly * cellBytes(newW, newH)
        val budget = memBudgetBytes()
        if (need <= budget) return true
        showCanvasLimitDialog(
            i18n("无法调整画布大小"),
            i18n(
                "当前 $fr 帧 × $ly 层，调整到 ${newW}×${newH} 预计需要 ${need shr 20} MB，\n" +
                    "超过本机可用预算 ${budget shr 20} MB。\n" +
                    "请先减少帧或图层，或改用更小的目标尺寸。",
                "Currently $fr frames × $ly layers; resizing to ${newW}×${newH} needs about ${need shr 20} MB,\n" +
                    "which exceeds the available budget of ${budget shr 20} MB.\n" +
                    "Remove frames or layers first, or choose a smaller size.",
                "Saat ini $fr bingkai × $ly lapisan; mengubah ukuran ke ${newW}×${newH} butuh sekitar ${need shr 20} MB,\n" +
                    "melebihi anggaran tersedia ${budget shr 20} MB.\n" +
                    "Kurangi bingkai atau lapisan dulu, atau pilih ukuran yang lebih kecil.",
                "Сейчас $fr кадров × $ly слоёв; для размера ${newW}×${newH} потребуется около ${need shr 20} МБ,\n" +
                    "что превышает доступный бюджет ${budget shr 20} МБ.\n" +
                    "Сначала удалите кадры или слои либо выберите размер поменьше."
            )
        )
        return false
    }
    private external fun nativeGetView(): FloatArray
    private external fun nativeCanvasView(): FloatArray?
    private external fun nativeSetView(zoom: Float, panX: Float, panY: Float)
    private external fun nativeResetView()
    private external fun nativeTouch(action: Int, x: Float, y: Float, timeMs: Long)
    private external fun nativeZoom(factor: Float, fx: Float, fy: Float)
    private external fun nativeCancelFirstStroke()
    private external fun nativeCancelSelectionGesture()
    private external fun nativeBeginZoom(fx: Float, fy: Float)
    private external fun nativeZoomGesture(factor: Float, fx: Float, fy: Float)
    private external fun nativeEndZoom()
    private external fun nativePan(dx: Float, dy: Float)
    private external fun nativeMapSetScene(on: Int)
    private external fun nativeMapScene(): Int
    private external fun nativeMapNew(w: Int, h: Int, tw: Int, th: Int, layers: Int)
    private external fun nativeMapSetTileset(w: Int, h: Int, cols: Int, rows: Int, margin: Int, spacing: Int,
                                            argb: IntArray, png: ByteArray, markDirty: Boolean)
    private external fun nativeMapTilesetInfo(): IntArray?
    private external fun nativeMapFileAtlasPng(path: String): ByteArray
    private external fun nativeMapFileTilesetInfo(path: String): IntArray?
    private external fun nativeMapFileReplaceAtlas(path: String, w: Int, h: Int, cols: Int, rows: Int,
                                                   margin: Int, spacing: Int, argb: IntArray, png: ByteArray,
                                                   oldIds: IntArray, newIds: IntArray): Boolean
    private external fun nativeMapAtlasPng(): ByteArray?
    private external fun nativeMapSetTool(tool: Int)
    private external fun nativeMapSetSymmetry(on: Int, mode: Int, angleDeg: Float)
    private external fun nativeMapSetTile(id: Int)
    private external fun nativeMapSetStamp(w: Int, h: Int, ids: IntArray)
    private external fun nativeMapSetStampLayers(w: Int, h: Int, layerIdx: IntArray, flat: IntArray)
    private external fun nativeMapSetBrushSize(size: Int)
    private external fun nativeMapSetEraseSize(size: Int)
    private external fun nativeMapSetShape(type: Int, fill: Int)
    private external fun nativeMapShapeState(out: IntArray)
    private external fun nativeMapMarqueeState(out: IntArray)
    private external fun nativeMapShapePoints(out: IntArray): Int
    private external fun nativeMapSetSelMode(mode: Int)
    private external fun nativeMapSetSelAllLayers(on: Int)
    private external fun nativeMapSelPoints(out: IntArray): Int
    private external fun nativeMapSelCapture(cut: Boolean): IntArray?
    private external fun nativeMapSelDelete(): Boolean
    private external fun nativeMapCancelSelection()
    private external fun nativeMapPasteBegin(w: Int, h: Int, ox: Int, oy: Int, allLayers: Boolean, data: IntArray)
    private external fun nativeMapPasteConfirm()
    private external fun nativeMapPasteCancel()
    private external fun nativeMapPasteState(out: IntArray)
    private external fun nativeMapExportTmx(path: String): Boolean
    private external fun nativeMapSetAutoTile(on: Int)
    private external fun nativeMapSetAutoMeta(flat: IntArray)
    private external fun nativeMapSetScratchMode(on: Int)
    private external fun nativeMapScratchApply()
    private external fun nativeMapScratchClear()
    private external fun nativeMapClearContent()
    private external fun nativeMapScratchReset()
    private external fun nativeMapSetTilingMeta(flat: IntArray)
    private external fun nativeMapSetTilingInner(on: Int)
    private external fun nativeMapTilingApply()
    private external fun nativeMapTilingProbe()
    private external fun nativeMapTilingActive(): Int
    private external fun nativeMapSetTilingForced(idx: Int)
    private external fun nativeMapSetTilingMapConfigs(flat: IntArray)
    private external fun nativeMapSetTilingMarks(on: Int)
    private external fun nativeMapSetTilingRoleMask(mask: Int)
    private external fun nativeMapSetTilingMarkerAtlas(w: Int, h: Int, argb: IntArray)
    private external fun nativeMapSetTilingMode(mode: Int)
    private external fun nativeMapSetAutoMarkIds(ids: IntArray)
    private external fun nativeMapAutoCells(): IntArray?
    private external fun nativeMapScratchDirty(): Boolean
    private external fun nativeMapScratchSave(path: String): Boolean
    private external fun nativeMapScratchLoad(path: String): Boolean
    private external fun nativeMapSetAssembleOverlays(below: Array<String>, above: Array<String>): Boolean
    private external fun nativeMapSetLayerViewMode(mode: Int)
    private external fun nativeMapResize(w: Int, h: Int, ax: Int, ay: Int)
    private external fun nativeMapScratchResize(w: Int, h: Int, ax: Int, ay: Int)
    private external fun nativeMapScratchGrid(): IntArray?
    private external fun nativeMapLayerOp(op: Int, layer: Int, value: Int)
    private external fun nativeMapSetGrid(layer: Int, ids: IntArray)
    private external fun nativeMapLayerAdd(type: Int)
    private external fun nativeMapClearHistory()
    private external fun nativeMapObjectAdd(layer: Int, x: Int, y: Int, w: Int, h: Int,
                                           name: String, type: String, props: String)
    private external fun nativeMapLayerRemove(layer: Int)
    private external fun nativeMapLayerMove(from: Int, to: Int)
    private external fun nativeMapLayerName(layer: Int, name: String)
    private external fun nativeMapLayerOpacity(layer: Int, opacity: Float)
    private external fun nativeMapLayerOpacityCommit(layer: Int, oldOpacity: Float, newOpacity: Float)
    private external fun nativeMapObjectUpdate(layer: Int, id: Int, x: Int, y: Int, w: Int, h: Int,
                                             name: String, type: String, props: String)
    private external fun nativeMapObjectRemove(layer: Int, id: Int)
    private external fun nativeMapSetTriggerLock(layer: Int, id: Int)
    private external fun nativeMapTilePropSet(id: Int, flags: Int, name: String, tags: String)
    private external fun nativeMapTileProp(id: Int): String?
    private external fun nativeMapTilePropsAll(): String?
    private external fun nativeMapApplyGrid(layer: Int, ids: IntArray, autoTile: Boolean)
    private external fun nativeMapTilingRepairLayer(layer: Int)
    private external fun nativeMapLayerProps(): String?
    private external fun nativeMapSelectedObject(): String?
    private external fun nativeMapObjects(): String?
    private external fun nativeMapObjRev(): Int
    private external fun nativeMapSelectedObjId(): Int
    private external fun nativeMapThumbnail(maxSide: Int): IntArray?
    private external fun nativeMapMinimapBase(maxSide: Int, baseLayer: Int, itemsLayer: Int): IntArray?
    private external fun nativeMapFindTilesInLayer(layer: Int, ids: IntArray): IntArray?
    private external fun nativeMapUnitSpritePut(id: Int, w: Int, h: Int, argb: IntArray)
    private external fun nativeMapUnitOverlaySet(ints: IntArray, floats: FloatArray)
    private external fun nativeMapUnitReset()
    private external fun nativeMapUnitEpoch(): Int
    private external fun nativeMapTileAt(layer: Int, x: Int, y: Int): Int
    private external fun nativeMapMoveTile(layer: Int, fx: Int, fy: Int, tx: Int, ty: Int)
    private external fun nativeMapGroundFill(): IntArray?
    private external fun nativeMapGroundFillSync(): IntArray?
    private external fun nativeMapGroundRegions(): IntArray?
    private external fun nativeMapGroundRuns(): IntArray?
    private external fun nativeMapView(): FloatArray?
    private external fun nativeMapCenterOn(x: Float, y: Float, animate: Int)
    private external fun nativeMapSetView(z: Float, panX: Float, panY: Float)
    private external fun nativeMapAnimateView(z: Float, panX: Float, panY: Float)
    private external fun nativeMapStyle(bg: Int, borderOn: Boolean, borderColor: Int,
                                        chkOn: Boolean, chkCell: Int, chkA: Int, chkB: Int,
                                        gridOn: Boolean, gridCustomOn: Boolean, gridCell: Int,
                                        gridColor: Int, gridAlpha: Float, gridLineW: Float)
    private external fun nativeMapThumbRev(): Int
    private external fun nativeMapFillRect(layer: Int, x0: Int, y0: Int, x1: Int, y1: Int, id: Int)
    private external fun nativeMapClearTiles(ids: IntArray)
    private external fun nativeMapRemapColumns(oldCols: Int, oldRows: Int, newCols: Int)
    private external fun nativeMapSetFillRects(rects: IntArray)
    private external fun nativeMapFloodFill(layer: Int, x: Int, y: Int, id: Int)
    private external fun nativeMapUndo()
    private external fun nativeMapRedo()
    private external fun nativeMapSave(path: String): Boolean
    private external fun nativeMapSaveWithHistory(path: String): Boolean
    private external fun nativeMapHistSelfTest(base: String): String
    private external fun nativeMapLoad(path: String): Boolean
    private external fun nativeMapSaveHistory(path: String): Boolean
    private external fun nativeMapSaveHistoryAsync(path: String)
    private external fun nativeMapDirty(): Boolean
    private external fun nativeMapPicked(): Int
    private external fun nativeMapPickTile(sx: Float, sy: Float): Int
    private external fun nativeMapUndoCount(): Int
    private external fun nativeMapRedoCount(): Int
    private external fun nativeMapLayerInfo(): IntArray?
    private external fun nativeMapSize(): IntArray?
    private external fun nativeStats(): String
    private external fun nativeCanvasBench(): String
    private external fun nativeSetStress(on: Boolean)
    private external fun nativeSetInsets(l: Int, t: Int, r: Int, b: Int)
    private external fun nativeSetTool(t: Int)
    private external fun nativeSetBrushBuildup(on: Int)
    private external fun nativeSetBrushChain(on: Int, intervalPx: Int, depthPct: Int)
    private external fun nativeSetChainPalette(colors: IntArray)
    private external fun nativeSetBrushStyle(shape: Int, hardness: Int, spacing: Int,
                                             scatter: Int, aspect: Int, angle: Int, flow: Int)
    private external fun nativeSetBrush(px: Float, argb: Int)
    private external fun nativeLayerOp(op: Int, arg: Int)
    private external fun nativeLayerMeta(): String
    private external fun nativeSetLayerName(idx: Int, name: String)
    private external fun nativeSetLayerOpacity(idx: Int, permille: Int)
    private external fun nativeCrop()
    private external fun nativeGradPreset(p: Int)
    private external fun nativeGradRange(pct: Int)
    private external fun nativeGradAngle(deg: Int)
    private external fun nativeGradPos(pct: Int)
    private external fun nativeGradApply()
    private external fun nativeGradCancel()
    private external fun nativeGradUi(): IntArray
    private external fun nativeUndo()
    private external fun nativeRedo()
    private external fun nativeSetOverlay(chk: Int, grid: Int)
    private external fun nativeSetCanvasStyle(gw: Int, gh: Int, gcol: Int, gal: Int, lw100: Int, chk: Int, ca: Int, cb: Int, bg: Int)
    private external fun nativeSetMagnifier(on: Int)
    private external fun nativeSetPngCompress(mode: Int)
    private external fun nativeExportPng(path: String, scale: Int): String
    private external fun nativeExportMode(path: String, kind: Int, scale: Int, cols: Int, delayMs: Int): String
    private external fun nativeExportInfo(): IntArray
    // SAM 复古语音: 文本/音素串 → 22050Hz 8-bit 无符号单声道 PCM; toneMode=元音后的 1-4 当声调
    private external fun nativeSamRender(text: String, pitch: Int, speed: Int, mouth: Int, throat: Int, phonetic: Boolean, toneMode: Boolean): ByteArray
    // 背景板: 画布(map=false)/地图(map=true); 图像 ARGB + 画布坐标矩形/不透明度
    private external fun nativeBgSetImage(map: Boolean, w: Int, h: Int, argb: IntArray)
    private external fun nativeBgSetParams(map: Boolean, on: Boolean, x: Float, y: Float, w: Float, h: Float, opacity: Float)
    private external fun nativeSetExportSkipHidden(on: Boolean)
    private external fun nativeSetExportOverlayFA(framesAcross: Boolean)
    private external fun nativeSetExportOverlayRev(rev: Boolean)
    private external fun nativeSetExportLoopOnly(on: Boolean)
    private external fun nativeExportPsd(path: String): String
    private external fun nativeSetPickMode(on: Int)
    private external fun nativeDeselect()
    private external fun nativeSetEraseMode(on: Int)
    private external fun nativeSetShape(type: Int, filled: Int)
    private external fun nativeSetPerfectLine(on: Int)
    private external fun nativeSetLeafWidth(w: Float)
    private external fun nativeSetShapeRatio(on: Int)
    private external fun nativeSetShapeSize(px: Float)
    private external fun nativeSetSelAllLayers(on: Int)
    private external fun nativeSetSelShape(shape: Int)
    private external fun nativeSetOnion(on: Int)
    private external fun nativeNewDocument(w: Int, h: Int)
    private external fun nativeResizeCanvas(w: Int, h: Int, ax: Int, ay: Int)
    private external fun nativeDebugScript(script: String, logPath: String): Boolean
    private external fun nativeScaleSel(pw: Int, ph: Int)
    private external fun nativeSetAlphaLock(on: Int)
    private external fun nativeSetSelectionAlphaOverlay(on: Int)
    private external fun nativeSetSelHoldMs(ms: Int)
    private external fun nativeSetSelMagnifier(on: Int)
    private external fun nativeSetSelAutoGrab(on: Int)
    private external fun nativePasteLastCut()
    private external fun nativeSelRect(): IntArray
    private external fun nativeMeasUi(): IntArray
    private external fun nativeSetStretch(on: Int)
    private external fun nativeSetPerspective(on: Int)
    private external fun nativeFrameOp(op: Int, arg: Int)
    private external fun nativeTimelineTick(): Long
    private external fun nativeSetRecord(on: Int, path: String)
    private external fun nativeResumeRecord(path: String, count: Int, elapsedMs: Int)
    private external fun nativeIsAlive(): Boolean
    private external fun nativeRecordUiEvent(kind: Int, label: String)
    private external fun nativeFrameThumb(frame: Int, layer: Int): IntArray
    private external fun nativeThumbRevision(): Int
    private external fun nativeStructRevision(): Int
    private external fun nativeMinimapThumb(): IntArray?
    private external fun nativeCompositeThumb(): IntArray?
    private external fun nativeResizeThumb(): IntArray?
    private external fun nativeExportThumb(): IntArray?
    private external fun nativeExportPreview(kind: Int, cols: Int, maxSide: Int): IntArray?
    private external fun nativeSetMinimapActive(on: Int)
    private external fun nativeMinimapViewport(out: FloatArray)
    private external fun nativeMinimapViewportQuad(out: FloatArray)
    private external fun nativeRotate25D(deltaDeg: Float)
    private external fun nativeViewRotate(deltaDeg: Float)
    private external fun nativeResetViewRot()
    private external fun nativeMinimapAspect(): Float
    private external fun nativeIsYawDragging(): Boolean
    private external fun nativeMinimapPoint(nx: Float, ny: Float, out: FloatArray)
    private external fun nativeAnimateViewCenter(cx: Float, cy: Float, animate: Int)
    private external fun nativeSetLoopRange(start: Int, end: Int)
    private external fun nativeReorderFrame(from: Int, to: Int)
    private external fun nativeSwapFrames(a: Int, b: Int)
    private external fun nativeReorderLayerFrame(layer: Int, from: Int, to: Int)
    private external fun nativeSwapLayerFrames(layer: Int, a: Int, b: Int)
    private external fun nativeReorderLayer(from: Int, to: Int)
    private external fun nativeSetPlayBrush(on: Int)
    private external fun nativeAnimateViewState(z: Float, px: Float, py: Float)
    private external fun nativeSelReset()
    private external fun nativeQuickGrab()
    private external fun nativeCopySel()
    private external fun nativeDuplicateSel()
    private external fun nativeDeleteSel()
    private external fun nativeConfirmSel()
    private external fun nativeCancelSel()
    private external fun nativeSelAdjust(h: Float, s: Float, b: Float, a: Float, blur: Float, sepOn: Boolean, sepY: Float, sepOrbit: Float, sepAngle: Float, commit: Boolean)
    private external fun nativeSelStroke(mode: Int, size: Int, dir: Int, outer: Boolean, depth: Float, color: Int, commit: Boolean)
    private external fun nativeSelGradient(type: Int, angle: Float, steps: Int, dither: Int, colors: IntArray, positions: FloatArray, commit: Boolean)
    private external fun nativeSelRestore()
    private external fun nativeSelCancelPreview()
    private external fun nativeFloatToViewCenter()
    private external fun nativeSetLayerProps(layer: Int, mode: Int, tw: Int, th: Int, ox: Int, oy: Int,
                                             showGrid: Boolean, gridColor: Int, indep: Boolean, lockFrame: Int,
                                             blend: Int)
    private external fun nativeLayerProps(): IntArray
    private external fun nativeSet25D(on: Boolean, depth: Int, dir: Int)
    private external fun nativeReset25DView()
    private external fun nativeGet25D(): IntArray
    private external fun nativeRotateSel(quarter: Int)
    private external fun nativeSetMeasureFixed(on: Int)
    private external fun nativeMeasureCenterStart()
    private external fun nativeMeasureSetStartPending()
    private external fun nativePolyOp(op: Int)
    private external fun nativeCancelShapePreview()
    private external fun nativeParkTabHistory()
    private external fun nativeSetTabHistory(id: Int)
    private external fun nativeDropTabHistory(id: Int)
    private external fun nativeFlipSel(horizontal: Int)
    private external fun nativeImportImage(w: Int, h: Int, px: IntArray)
    private external fun nativeReplaySetFrame(w: Int, h: Int, px: IntArray)
    private external fun nativeReplayClear()
    private external fun nativeImportTextImage(w: Int, h: Int, px: IntArray)
    private external fun nativeSetTextColor(rgb: Int)
    private external fun nativeSelectAll()
    private external fun nativeZoomFit()
    private external fun nativeFlip(horizontal: Int)
    private external fun nativeGrayscale()
    private external fun nativeSetGrayView(on: Int)
    private external fun nativeSetExtremePerf(on: Int)
    private external fun nativeCanvasRect(): IntArray

    companion object {
        private const val MAX_CANVAS = 16834   // 硬上限 16834: 66×66 tile=4356 < 快照 8192 tile
        // (内存仍按实际分配 tile 计, 空白大画布不会预分配像素)
        private var updateAutoCheckedProcess = false   // 自动更新每进程只查一次
        init { System.loadLibrary("endpixcore") }
    }
}
