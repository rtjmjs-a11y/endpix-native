package com.endpix.nativeapp.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 地图编辑器抽屉: 第一个功能「地形生成」.
 *  - 按地图尺寸自动从当前图集中心地块类型里选择 RTS 地形组合(主地形/水域/山地/次要地形/熔岩);
 *  - 生成前二次确认; 生成后调用引擎整层自动 13 块平铺拼接过渡, 单步撤销.
 */
@Composable
fun MapDrawerPanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tab = MapHub.activeTab()
    val layerIdx = MapHub.activeLayer
    val meta = MapHub.layerMeta.getOrNull(layerIdx)
    val layerName = meta?.name?.ifBlank { i18n("图层${layerIdx + 1}", "Layer${layerIdx + 1}", "Lapisan${layerIdx + 1}", "Слой${layerIdx + 1}") } ?: i18n("图层${layerIdx + 1}", "Layer${layerIdx + 1}", "Lapisan${layerIdx + 1}", "Слой${layerIdx + 1}")
    val mapW = tab?.wTiles ?: 0
    val mapH = tab?.hTiles ?: 0
    val seed = MapHub.terrainSeed
    // 地形生成不依赖手动平铺配置：若当前还没有可用的 RTS 地形类型，自动按图集地块集建立
    LaunchedEffect(Unit) {
        val known = setOf(
            "longgrass", "grass", "shortgrass", "dirt", "sand", "snow", "ice",
            "stone", "mountain", "lava", "shallowwater", "water", "deepwater"
        )
        val hasRts = MapHub.centerTypes.any { ct ->
            ct.tileIds.isNotEmpty() && ct.name.trim().replace(" ", "").lowercase() in known
        }
        if (!hasRts) {
            try { MapHub.autoGenerateTiling() } catch (_: Throwable) { }
        }
    }
    val centerKeys = MapHub.centerTypes.toList()
    val plan = remember(centerKeys, mapW, mapH, seed) {
        try {
            MapTerrainGen.buildRtsPlan(centerKeys, mapW, mapH, seed)
        } catch (_: Throwable) {
            null
        }
    }
    val items = remember(plan) {
        plan?.slots?.map { TerrainGenPreviewItem(it.roleLabel, it.name, it.tileId) } ?: emptyList()
    }
    val canGenerate = tab != null && mapW > 0 && mapH > 0 &&
        meta?.type == 0 && plan != null && plan.slots.isNotEmpty() && !MapHub.terrainBusy

    Column(
        modifier.width(300.dp)
            .epMenuBackground(RoundedCornerShape(9.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(9.dp))
            .clickable(interactionSource = null, indication = null) { }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        MapTerrainGenContent(
            terrainItems = items,
            waterRatio = MapHub.terrainRatio,
            seed = seed,
            busy = MapHub.terrainBusy,
            canGenerate = canGenerate,
            layerName = layerName,
            mapW = mapW,
            mapH = mapH,
            onWaterRatio = { MapHub.terrainRatio = it },
            onNewSeed = {
                MapHub.terrainSeed = kotlin.random.Random.nextLong(1L, 999_999_999L)
            },
            onGenerate = {
                if (canGenerate) MapHub.terrainConfirm = true
            },
            onClose = onClose
        )
    }

    if (MapHub.terrainConfirm) {
        MapTerrainConfirmDialog(
            terrainItems = items,
            waterRatio = MapHub.terrainRatio,
            seed = seed,
            mapW = mapW,
            mapH = mapH,
            layerName = layerName,
            busy = MapHub.terrainBusy,
            onConfirm = {
                if (MapHub.terrainBusy) return@MapTerrainConfirmDialog
                val t = MapHub.activeTab()
                val p = plan
                if (t == null || t.wTiles <= 0 || t.hTiles <= 0 || p == null) {
                    Toast.makeText(ctx, i18n("当前无法生成地形"), Toast.LENGTH_SHORT).show()
                    MapHub.terrainConfirm = false
                    return@MapTerrainConfirmDialog
                }
                val w = t.wTiles
                val h = t.hTiles
                if (w.toLong() * h.toLong() > 4_000_000L) {
                    Toast.makeText(ctx, i18n("地图过大，暂不支持地形生成"), Toast.LENGTH_SHORT).show()
                    MapHub.terrainConfirm = false
                    return@MapTerrainConfirmDialog
                }
                val r = MapHub.terrainRatio
                val s = MapHub.terrainSeed
                val layer = MapHub.activeLayer
                MapHub.terrainBusy = true
                scope.launch {
                    val ids = withContext(Dispatchers.Default) {
                        try {
                            MapTerrainGen.generateRts(w, h, p, r, s)
                        } catch (_: Throwable) {
                            IntArray(0)
                        }
                    }
                    if (ids.isNotEmpty()) {
                        // 先把最新平铺对象/中心类型配置下发给原生, 再整层写入并自动 13 块拼接
                        MapHub.pushTilingForced()
                        MapInput.applyGrid?.invoke(layer, ids, true)
                        Toast.makeText(ctx, i18n("RTS 地形已生成（可撤销）"), Toast.LENGTH_SHORT).show()
                        MapHub.terrainConfirm = false
                        MapHub.showDrawer = false
                    } else {
                        Toast.makeText(ctx, i18n("生成失败：请检查地形类型与图层"), Toast.LENGTH_SHORT).show()
                    }
                    MapHub.terrainBusy = false
                }
            },
            onCancel = { if (!MapHub.terrainBusy) MapHub.terrainConfirm = false }
        )
    }
}
