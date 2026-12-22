package com.endpix.nativeapp.ui

/**
 * 中文→印尼语词典。由 I18nIdPart1..6 合并; 缺失时回退英文词典/中文。
 */
internal val I18nIdMap: Map<String, String> =
    I18nIdPart1 + I18nIdPart2 + I18nIdPart3 + I18nIdPart4 + I18nIdPart5 + I18nIdPart6 + I18nIdPart7 + I18nIdPart8 + I18nIdPart9
