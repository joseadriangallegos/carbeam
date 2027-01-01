package dev.carbeam.app

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

data class LanguageOption(
    val tag: String, // "" = Auto (system), or BCP-47 tag ("en", "es", "fr", "de", "it", "pt", "nl", "nb", "zh-CN")
    val nativeLabel: String
)

object LanguagePrefs {
    private const val PREFS_NAME = "carbeam_lang_prefs"
    private const val KEY_LANG_TAG = "lang_tag"

    val OPTIONS: List<LanguageOption> = listOf(
        LanguageOption("", "Auto"),
        LanguageOption("en", "English"),
        LanguageOption("es", "Español"),
        LanguageOption("fr", "Français"),
        LanguageOption("de", "Deutsch"),
        LanguageOption("it", "Italiano"),
        LanguageOption("pt", "Português"),
        LanguageOption("nl", "Nederlands"),
        LanguageOption("nb", "Norsk"),
        LanguageOption("zh-CN", "中文")
    )

    fun load(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_LANG_TAG, null)
        if (saved != null) return saved
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = context.getSystemService(LocaleManager::class.java)
            val locales = lm?.applicationLocales
            if (locales != null && !locales.isEmpty) {
                return locales[0].toLanguageTag()
            }
        }
        return ""
    }

    fun save(context: Context, tag: String) {
        val clean = if (OPTIONS.any { it.tag == tag }) tag else ""
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANG_TAG, clean)
            .apply()
    }

    fun apply(activity: Activity, tag: String) {
        val clean = if (OPTIONS.any { it.tag == tag }) tag else ""
        save(activity, clean)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = activity.getSystemService(LocaleManager::class.java)
            val target = if (clean.isEmpty()) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(clean)
            }
            lm?.applicationLocales = target
        } else {
            activity.recreate()
        }
    }

    fun wrapContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = load(base)
        if (tag.isEmpty()) return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    fun toWebCode(tag: String): String {
        val base = tag.lowercase(Locale.US)
        return when {
            base.isEmpty() -> ""
            base.startsWith("nb") || base.startsWith("nn") || base.startsWith("no") -> "no"
            base.startsWith("zh") -> "zh"
            else -> base.substringBefore("-")
        }
    }
}
