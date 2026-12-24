package io.github.equusmap

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Language chosen in the app. Android 13 and later remember and apply it, and
 * show it in their own settings; before, the app does it for its own screens.
 */
object AppLanguage {
    /** Empty for the language of the phone. */
    val CHOICES = listOf("" to "", "en" to "English", "fr" to "Français", "kab" to "Taqbaylit")

    private const val FILE = "language"
    private val system = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun chosen(context: Context): String =
        if (system) context.getSystemService(LocaleManager::class.java).applicationLocales.let { if (it.isEmpty) "" else it[0].language }
        else context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(FILE, "").orEmpty()

    /** Returns true when the screen has to be drawn again by the caller. */
    fun choose(context: Context, tag: String): Boolean {
        if (system) {
            context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
            return false
        }
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(FILE, tag).apply()
        return true
    }

    /** The same context, with the texts of the chosen language. */
    fun wrap(context: Context): Context {
        val tag = if (system) "" else chosen(context)
        if (tag.isEmpty()) return context
        return context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })
    }

    /** For the names on the map and the sentences of the routing engine, which do not speak Kabyle: French then. */
    fun forServer(context: Context): String {
        val language = wrap(context).resources.configuration.locales[0].language
        return if (language == "kab") "fr" else language.takeIf { it.length == 2 } ?: "en"
    }
}
