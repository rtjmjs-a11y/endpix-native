package com.endpix.nativeapp.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * 应用语言:
 * - AUTO: 跟随设备语言(设备是中文→中文, 其它→英文)
 * - ZH: 强制中文
 * - EN: 强制英文
 */
enum class AppLanguage(val key: String) {
    AUTO("auto"),
    ZH("zh"),
    EN("en");

    companion object {
        fun fromKey(k: String?): AppLanguage =
            entries.firstOrNull { it.key == k } ?: AUTO
    }
}

/**
 * 全局语言状态。Compose 里调用 [i18n] 会读这里的 snapshot state,
 * 切语言立即重组; 非 Compose 代码(Toast/回调)调用读到当前值。
 */
object I18n {
    private const val PREFS = "endpix"
    private const val KEY = "appLang"

    var language by mutableStateOf(AppLanguage.AUTO)
        private set

    private var appCtx: Context? = null

    /** 必须在 setContent 之前调用一次。 */
    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        val p = (appCtx ?: ctx).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        language = AppLanguage.fromKey(p.getString(KEY, null))
    }

    fun set(ctx: Context, lang: AppLanguage) {
        language = lang
        val c = appCtx ?: ctx.applicationContext.also { appCtx = it }
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, lang.key).apply()
    }

    /** 当前是否应显示英文。 */
    fun isEnglish(): Boolean = when (language) {
        AppLanguage.EN -> true
        AppLanguage.ZH -> false
        AppLanguage.AUTO -> {
            val loc = Locale.getDefault()
            !loc.language.equals("zh", ignoreCase = true)
        }
    }

    /** 语言选项在当前界面里的显示名(中文界面也用中文名). */
    fun label(lang: AppLanguage): String = when (lang) {
        AppLanguage.AUTO -> i18n("自动匹配设备", "Follow device")
        AppLanguage.ZH -> "中文"
        AppLanguage.EN -> "English"
    }

    fun desc(lang: AppLanguage): String = when (lang) {
        AppLanguage.AUTO -> i18n("按系统语言自动选择中文或英文", "Use Chinese or English based on the system language")
        AppLanguage.ZH -> i18n("始终使用中文", "Always use Chinese")
        AppLanguage.EN -> i18n("始终使用英文", "Always use English")
    }
}

/**
 * 双语调用: 英文模式返回 [en], 其它返回 [zh]。
 * 读 [I18n.language] 状态, 所以在 Compose 组合中调用会随语言切换自动重组。
 */
fun i18n(zh: String, en: String): String = if (I18n.isEnglish()) en else zh

/**
 * 词典调用: 英文模式按中文查 [I18nEnMap], 查不到保留中文。
 * 静态文案走这里; 动态拼接/一词多义用双语版 [i18n]。
 */
fun i18n(zh: String): String =
    if (I18n.isEnglish()) I18nEnMap[zh] ?: zh else zh
