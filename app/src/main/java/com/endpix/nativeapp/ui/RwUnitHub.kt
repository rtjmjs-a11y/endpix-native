package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 单位目录状态变化版本号(目录异步加载完成/APK 更换后递增, UI 用来触发重组). */
object RwUnitHub {
    var rev by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
    var error by mutableStateOf("")
    /**
     * 当前选中的队伍 id(直接对应 RW TSX `team` 属性原始值).
     * 取值范围 = [RwUnitCatalog.TEAM_IDS] 全部 12 个合法值: -2(激进/中立敌对), -1(中立), 0..9(玩家 1..10);
     * 颜色统一走 [RwUnitCatalog.teamColor](-1/-2 返回中性色).
     */
    var teamId by mutableIntStateOf(0)
    /** 最近一次选择的单位名(用于高亮). */
    var pickedName by mutableStateOf("")
    /** 最近选择过的单位名(最新在前, 最多 12 个; 面板顶部快捷选择用). */
    var recentNames by mutableStateOf<List<String>>(emptyList())
    /** 分配 Base64 单位地块/选择到地图期间忙碌. */
    var busy by mutableStateOf(false)
    /** 由 MainActivity 设置: 选择单位后分配 Base64 空图像地块并切换到 Units 层. */
    var onPick: ((RwUnitSpec, Int) -> Unit)? = null
    /** 由 MainActivity 设置: 打开系统文件选择器加载 RW 模组(.rwmod/.zip). */
    var onPickMod: (() -> Unit)? = null
    /** 模组加载/移除处理中. */
    var modBusy by mutableStateOf(false)
    /** 最近一次模组操作结果提示(成功/失败文案). */
    var modMessage by mutableStateOf("")

    fun pick(spec: RwUnitSpec, team: Int) {
        val cb = onPick ?: return
        pickedName = spec.name
        recentNames = (listOf(spec.name) + recentNames.filterNot { it.equals(spec.name, true) }).take(12)
        cb(spec, team)
    }

    fun requestPickMod() {
        if (!modBusy) onPickMod?.invoke()
    }
}
