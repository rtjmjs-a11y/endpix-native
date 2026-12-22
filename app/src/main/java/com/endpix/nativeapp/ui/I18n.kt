package com.endpix.nativeapp.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * 应用语言:
 * - AUTO: 跟随设备语言(中文→中文, 印尼语→印尼语, 俄语→俄语, 其它→英文)
 * - ZH: 强制中文
 * - EN: 强制英文
 * - ID: 强制印尼语
 * - RU: 强制俄语
 */
enum class AppLanguage(val key: String) {
    AUTO("auto"),
    ZH("zh"),
    EN("en"),
    ID("id"),
    RU("ru");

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

    /** AUTO 时按系统语言解析出的实际语言。 */
    fun effective(): AppLanguage = when (language) {
        AppLanguage.AUTO -> {
            val l = Locale.getDefault().language.lowercase()
            when (l) {
                "zh" -> AppLanguage.ZH
                // Android/Java 对印尼语的旧代码是 in, 新代码是 id, 两个都认
                "id", "in" -> AppLanguage.ID
                "ru" -> AppLanguage.RU
                else -> AppLanguage.EN
            }
        }
        else -> language
    }

    fun isEnglish(): Boolean = effective() == AppLanguage.EN

    fun isIndonesian(): Boolean = effective() == AppLanguage.ID

    fun isRussian(): Boolean = effective() == AppLanguage.RU
    fun isChinese(): Boolean = effective() == AppLanguage.ZH

    /** 语言选项在当前界面里的显示名(各语言都用母语名). */
    fun label(lang: AppLanguage): String = when (lang) {
        AppLanguage.AUTO -> i18n("自动匹配设备", "Follow device", "Ikuti perangkat", "По языку устройства")
        AppLanguage.ZH -> "中文"
        AppLanguage.EN -> "English"
        AppLanguage.ID -> "Bahasa Indonesia"
        AppLanguage.RU -> "Русский"
    }

    fun desc(lang: AppLanguage): String = when (lang) {
        AppLanguage.AUTO -> i18n(
            "按系统语言自动选择中文、英文、印尼语或俄语",
            "Use Chinese, English, Indonesian or Russian based on the system language",
            "Gunakan bahasa Mandarin, Inggris, Indonesia, atau Rusia sesuai bahasa sistem",
            "Автоматически выбирать китайский, английский, индонезийский или русский язык в зависимости от языка системы"
        )
        AppLanguage.ZH -> i18n("始终使用中文", "Always use Chinese", "Selalu gunakan bahasa Mandarin", "Всегда использовать китайский")
        AppLanguage.EN -> i18n("始终使用英文", "Always use English", "Selalu gunakan bahasa Inggris", "Всегда использовать английский")
        AppLanguage.ID -> i18n("始终使用印尼语", "Always use Indonesian", "Selalu gunakan Bahasa Indonesia", "Всегда использовать индонезийский")
        AppLanguage.RU -> i18n("始终使用俄语", "Always use Russian", "Selalu gunakan bahasa Rusia", "Всегда использовать русский")
    }
}

/**
 * 四语调用: 按当前语言返回 [zh]/[en]/[id]/[ru]。
 * [id] 缺省回退英文, [ru] 缺省回退英文, 保证未翻译的新文案不会变成空白。
 * 读 [I18n.language] 状态, 所以在 Compose 组合中调用会随语言切换自动重组。
 */
fun i18n(zh: String, en: String, id: String = en, ru: String = en): String = when (I18n.effective()) {
    AppLanguage.ID -> id
    AppLanguage.EN -> en
    AppLanguage.RU -> ru
    else -> zh
}

/**
 * 词典调用: 按当前语言查 [I18nEnMap] / [I18nIdMap] / [I18nRuMap], 查不到逐级回退。
 * 静态文案走这里; 动态拼接/一词多义用四语版 [i18n]。
 */
fun i18n(zh: String): String = when (I18n.effective()) {
    AppLanguage.ID -> I18nIdMap[zh] ?: I18nEnMap[zh] ?: zh
    AppLanguage.RU -> I18nRuMap[zh] ?: I18nEnMap[zh] ?: zh
    AppLanguage.EN -> I18nEnMap[zh] ?: zh
    else -> zh
}
