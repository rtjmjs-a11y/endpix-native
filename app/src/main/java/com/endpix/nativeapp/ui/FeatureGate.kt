package com.endpix.nativeapp.ui

/**
 * 音频工具功能开关。
 * 2026-11-30 曾按主人要求临时停用; 2026-12-04 主人要求「额外工具」装载
 * SAM / 白噪音 / 音效转换, 恢复 SAM 与白噪音(菜单、面板、后台播放都受这里控制)。
 */
object FeatureGate {
    const val SAM_VOICE = true
    const val WHITE_NOISE = true
}
