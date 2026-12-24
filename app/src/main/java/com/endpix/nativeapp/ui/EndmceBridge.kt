package com.endpix.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Bridge state when endpix was launched from endmce's image viewer:
 * endmce passes `loadPath` (staging image) + `endmceReturn=true` + `endmceTarget`.
 * endpix shows a "保存返回到 endmce" row in Settings → 导出与保存; saving exports
 * the active canvas back to `targetPath` and brings endmce to the foreground.
 */
object EndmceBridge {
    var active by mutableStateOf(false)
    var targetPath by mutableStateOf<String?>(null)
    /** content:// target from endmce's FileProvider (permission-free return channel). */
    var targetUri by mutableStateOf<String?>(null)
    var originalPath by mutableStateOf<String?>(null)
    var displayName by mutableStateOf("")
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    var onSaveAndReturn: (() -> Unit)? = null

    fun configure(target: String?, original: String?, name: String?, targetUri: String? = null) {
        active = !target.isNullOrBlank() || !targetUri.isNullOrBlank()
        targetPath = target
        this.targetUri = targetUri?.takeIf { it.isNotBlank() }
        originalPath = original
        displayName = when {
            !name.isNullOrBlank() -> name!!
            !target.isNullOrBlank() -> target!!.substringAfterLast('/')
            else -> ""
        }
        busy = false
        status = ""
    }

    /** Clear bridge state once the save-and-return flow is finished (or abandoned). */
    fun reset() {
        active = false
        targetPath = null
        targetUri = null
        originalPath = null
        displayName = ""
        busy = false
        status = ""
        onSaveAndReturn = null
    }
}
