package com.vislupus.omnichat.util

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import com.vislupus.omnichat.data.settings.AppLanguage
import com.vislupus.omnichat.data.settings.SettingsRepository
import java.util.Locale

/**
 * Per-app language without AppCompat:
 * - API 33+: the framework LocaleManager (also visible in system "App languages").
 * - API 26–32: the stored choice is applied in attachBaseContext and the activity is recreated.
 * The global system locale is never changed.
 */
object LocaleHelper {

    fun current(context: Context): AppLanguage {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = context.getSystemService(LocaleManager::class.java)
            val tag = lm?.applicationLocales?.takeIf { !it.isEmpty }?.get(0)?.language
            return AppLanguage.entries.firstOrNull { it.tag != null && it.tag == tag } ?: AppLanguage.SYSTEM
        }
        return SettingsRepository.storedLanguage(context)
    }

    /** Applies the language. On API < 33 the caller must recreate the activity. */
    fun apply(activity: Activity, language: AppLanguage, settings: SettingsRepository) {
        settings.update { it.copy(language = language) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = activity.getSystemService(LocaleManager::class.java)
            lm?.applicationLocales = if (language.tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language.tag)
        } else {
            activity.recreate()
        }
    }

    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = SettingsRepository.storedLanguage(base).tag ?: return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }
}
