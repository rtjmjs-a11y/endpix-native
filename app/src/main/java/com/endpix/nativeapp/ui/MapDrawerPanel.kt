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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 地图编辑器抽屉: 第一个功能是「地形生成」.
 *  - 使用主地块 A / 次地块 B 生成 RTS 2D 地形(算法见 MapTerrainGen);
 *  - 生成前弹出二次确认对话框;
 *  - 生成结果一次写入当前图层为单步撤销.
 */
@Composable
fun MapDrawerPanel(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tab = MapHub.activeTab()
    val layerIdx = MapHub.activeLayer
    val meta = MapHub.layerMeta.getOrNull(layerIdx)
    val layerName = meta?.name?.ifBlank { i18n("图层${layerIdx + 1}") } ?: i18n("图层${layerIdx + 1}")
    val mapW = tab?.wTiles ?: 0
    val mapH = tab?.hTiles ?: 0
    val tileA = MapHub.terrainTileA
    val tileB = MapHub.terrainTileB
    val ratio = MapHub.terrainRatio
    val seed = MapHub.terrainSeed

    // 打开抽屉时若未选主地块, 默认用当前选中地块
    LaunchedEffect(Unit) {
        if (MapHub.terrainTileA <= 0 && MapHub.selectedTile > 0) {
            MapHub.terrainTileA = MapHub.selectedTile
        }
        if (MapHub.terrainSeed == 0L) MapHub.terrainSeed = 20261218L
    }

    val canGenerate = tab != null && mapW > 0 && mapH > 0 &&
        meta?.type == 0 && tileA > 0 && tileB > 0 && tileA != tileB && !MapHub.terrainBusy

    Column(
        modifier.width(300.dp)
            .epMenuBackground(RoundedCornerShape(9.dp))
            .border(1.dp, Ep.Line, RoundedCornerShape(9.dp))
            .clickable(interactionSource = null, indication = null) { }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        MapTerrainGenContent(
            tileA = tileA,
            tileB = tileB,
            ratio = ratio,
            seed = seed,
            busy = MapHub.terrainBusy,
            canGenerate = canGenerate,
            layerName = layerName,
            mapW = mapW,
            mapH = mapH,
            onPickA = {
                MapHub.terrainPickSlot = 0
                TilesetOverviewHub.mergeMode = true
                MapHub.showTilesetOverview = true
            },
            onPickB = {
                MapHub.terrainPickSlot = 1
                TilesetOverviewHub.mergeMode = true
                MapHub.showTilesetOverview = true
            },
            onRatio = { MapHub.terrainRatio = it },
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
            tileA = tileA,
            tileB = tileB,
            ratio = ratio,
            seed = seed,
            mapW = mapW,
            mapH = mapH,
            layerName = layerName,
            busy = MapHub.terrainBusy,
            onConfirm = {
                if (MapHub.terrainBusy) return@MapTerrainConfirmDialog
                val t = MapHub.activeTab()
                if (t == null || t.wTiles <= 0 || t.hTiles <= 0) {
                    Toast.makeText(ctx, i18n("地图尺寸无效"), Toast.LENGTH_SHORT).show()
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
                val a = MapHub.terrainTileA
                val b = MapHub.terrainTileB
                val r = MapHub.terrainRatio
                val s = MapHub.terrainSeed
                val layer = MapHub.activeLayer
                MapHub.terrainBusy = true
                scope.launch {
                    val ids = withContext(Dispatchers.Default) {
                        try {
                            MapTerrainGen.generate(w, h, a, b, r, s)
                        } catch (_: Throwable) {
                            IntArray(0)
                        }
                    }
                    if (ids.isNotEmpty()) {
                        MapInput.applyGrid?.invoke(layer, ids)
                        Toast.makeText(ctx, i18n("地形已生成（可用撤销恢复）"), Toast.LENGTH_SHORT).show()
                        MapHub.terrainConfirm = false
                        MapHub.showDrawer = false
                    } else {
                        Toast.makeText(ctx, i18n("生成失败：请检查地块与图层"), Toast.LENGTH_SHORT).show()
                    }
                    MapHub.terrainBusy = false
                }
            },
            onCancel = { if (!MapHub.terrainBusy) MapHub.terrainConfirm = false }
        )
    }
}
