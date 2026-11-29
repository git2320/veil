package app.veil.core

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import app.veil.R
import java.util.Locale

data class AppLanguageOption(val tag: String, @param:StringRes private val name: Int) {
    val label get() = tr(name)
}

/** App UI locales are independent of web translation, search engines and browser identities. */
object AppLanguage {
    val options = listOf(
        AppLanguageOption("",R.string.ui_follow_system),
        AppLanguageOption("zh-Hans",R.string.language_simplified_native),
        AppLanguageOption("zh-Hant",R.string.language_traditional_native),
        AppLanguageOption("en",R.string.language_english_native),
        AppLanguageOption("ja",R.string.language_japanese_native),
        AppLanguageOption("ru",R.string.language_russian_native),
        AppLanguageOption("ko",R.string.language_korean_native),
    )
    private var localizedContext by mutableStateOf<Context?>(null)
    var tag by mutableStateOf("")
        private set
    val locale: Locale get() = requireNotNull(localizedContext).resources.configuration.locales[0]
    val fontScale get() = requireNotNull(localizedContext).resources.configuration.fontScale
    val current get() = options.first { it.tag == tag }

    fun initialize(context: Context) = refresh(context,context.resources.configuration)

    fun refresh(context: Context, configuration: Configuration) {
        tag = if (Build.VERSION.SDK_INT >= 33) {
            normalize(context.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags())
        } else normalize(context.getSharedPreferences("veil",Context.MODE_PRIVATE).getString("app_language","").orEmpty())
        localizedContext = localized(context.applicationContext,configuration,tag)
    }

    fun select(context: Context, requested: String) {
        val next = normalize(requested)
        context.getSharedPreferences("veil",Context.MODE_PRIVATE).edit { putString("app_language",next) }
        tag = next
        localizedContext = localized(context.applicationContext,context.resources.configuration,next)
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(next)
        } else {
            var host: Context? = context
            while (host is ContextWrapper && host !is Activity) host = host.baseContext
            (host as? Activity)?.recreate()
        }
    }

    fun wrap(context: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return context
        val saved = normalize(context.getSharedPreferences("veil",Context.MODE_PRIVATE).getString("app_language","").orEmpty())
        return localized(context,context.resources.configuration,saved)
    }

    private fun localized(context: Context, configuration: Configuration, language: String): Context {
        val resolved = language.ifEmpty {
            val system = if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java).systemLocales
                else Resources.getSystem().configuration.locales
            normalize(system.toLanguageTags()).ifEmpty { "en" }
        }
        val locales = LocaleList.forLanguageTags(resolved)
        return context.createConfigurationContext(Configuration(configuration).apply {
            setLocales(locales); setLayoutDirection(locales[0])
        })
    }

    internal fun normalize(value: String): String {
        for (candidate in value.split(',')) {
            val language = Locale.forLanguageTag(candidate.trim())
            when (language.language) {
                "zh" -> return when {
                    language.script.equals("Hans",true) -> "zh-Hans"
                    language.script.equals("Hant",true) -> "zh-Hant"
                    language.country in listOf("TW","HK","MO") -> "zh-Hant"
                    else -> "zh-Hans"
                }
                "en","ja","ru","ko" -> return language.language
            }
        }
        return ""
    }

    internal fun text(@StringRes id: Int, args: Array<out Any>): String {
        val context = checkNotNull(localizedContext) { "AppLanguage must be initialized by VeilApp" }
        return if (args.isEmpty()) context.getString(id) else context.getString(id,*args)
    }
    internal fun quantity(@androidx.annotation.PluralsRes id: Int,count: Int,args: Array<out Any>): String =
        requireNotNull(localizedContext).resources.getQuantityString(id,count,*args)
}

/** Snapshot-aware resource access also supports labels and errors outside Compose. */
fun tr(@StringRes id: Int, vararg args: Any): String = AppLanguage.text(id,args)
fun trQuantity(@androidx.annotation.PluralsRes id: Int,count: Int,vararg args: Any): String = AppLanguage.quantity(id,count,args)
