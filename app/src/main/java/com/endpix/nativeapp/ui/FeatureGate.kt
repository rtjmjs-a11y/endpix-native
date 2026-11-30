package com.endpix.nativeapp.ui

/**
 * 临时停用的功能开关。
 * 2026-11-30 主人要求: SAM 语音 / 白噪音暂时无法使用。
 * 改回 true 即可恢复(菜单位、面板、白噪音后台播放都受这里控制)。
 */
object FeatureGate {
    const val SAM_VOICE = false
    const val WHITE_NOISE = false
}
