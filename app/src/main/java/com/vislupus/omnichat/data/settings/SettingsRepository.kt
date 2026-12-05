package com.vislupus.omnichat.data.settings

import android.content.Context
import android.content.SharedPreferences
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.llm.ThinkingLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class Accent { LAGOON, EMBER, IRIS, MOSS, GRAPHITE }
enum class AppLanguage(val tag: String?) { SYSTEM(null), ENGLISH("en"), BULGARIAN("bg") }
enum class SttEngine { DEVICE, OPENAI, GEMINI }
enum class TtsEngine { DEVICE, OPENAI, GEMINI }
enum class SpeechLanguage(val tag: String?) { AUTO(null), BULGARIAN("bg-BG"), ENGLISH("en-US") }

/** All user preferences. Defaults come from [AppConfig]; see CONFIG.md. */
data class AppSettings(
    // Appearance
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accent: Accent = Accent.LAGOON,
    val dynamicColor: Boolean = false,
    val textScale: Float = 1f,
    val reducedMotion: Boolean = false,
    val language: AppLanguage = AppLanguage.SYSTEM,
    // Chat
    val defaultModel: ModelRef? = null,
    val anthropicMaxTokens: Int = AppConfig.DEFAULT_ANTHROPIC_MAX_TOKENS,
    val showTokenUsage: Boolean = true,
    /** Thinking level for new chats (the last level the user picked). */
    val defaultThinking: ThinkingLevel = ThinkingLevel.AUTO,
    // Memory
    val memoryEnabled: Boolean = false,
    val memoryAutoLearn: Boolean = true,
    val memoryModel: ModelRef? = null,
    // Voice
    val sttEngine: SttEngine = SttEngine.DEVICE,
    val ttsEngine: TtsEngine = TtsEngine.DEVICE,
    val speechLanguage: SpeechLanguage = SpeechLanguage.AUTO,
    val openAiSttModel: String = AppConfig.DEFAULT_OPENAI_STT_MODEL,
    val geminiSttModel: String = AppConfig.DEFAULT_GEMINI_STT_MODEL,
    val openAiTtsModel: String = AppConfig.DEFAULT_OPENAI_TTS_MODEL,
    val openAiVoice: String = AppConfig.DEFAULT_OPENAI_VOICE,
    val geminiTtsModel: String = AppConfig.DEFAULT_GEMINI_TTS_MODEL,
    val geminiVoice: String = AppConfig.DEFAULT_GEMINI_VOICE,
    val deviceSpeechRate: Float = 1f,
    val silenceTimeoutMs: Int = AppConfig.DEFAULT_SILENCE_TIMEOUT_MS,
    val handsFree: Boolean = true,
    // Images
    val openAiImageModel: String = AppConfig.DEFAULT_OPENAI_IMAGE_MODEL,
    val geminiImageModel: String = AppConfig.DEFAULT_GEMINI_IMAGE_MODEL,
    // First run
    val seededPersonas: Boolean = false,
)

/**
 * Typed, validated preferences (framework SharedPreferences, app-private, excluded from backup).
 * Precedence: valid stored value -> AppConfig default. Unknown/old keys are ignored safely.
 */
class SettingsRepository(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = state.asStateFlow()
    val current: AppSettings get() = state.value

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        val next = sanitize(transform(state.value))
        save(next)
        state.value = next
    }

    fun resetAppearanceAndBehavior() = update {
        AppSettings(
            defaultModel = it.defaultModel,
            memoryEnabled = it.memoryEnabled,
            memoryModel = it.memoryModel,
            seededPersonas = it.seededPersonas,
        )
    }

    private fun sanitize(s: AppSettings) = s.copy(
        textScale = s.textScale.coerceIn(AppConfig.MIN_TEXT_SCALE, AppConfig.MAX_TEXT_SCALE),
        anthropicMaxTokens = s.anthropicMaxTokens.coerceIn(AppConfig.MIN_MAX_TOKENS, AppConfig.MAX_MAX_TOKENS),
        deviceSpeechRate = s.deviceSpeechRate.coerceIn(AppConfig.MIN_SPEECH_RATE, AppConfig.MAX_SPEECH_RATE),
        silenceTimeoutMs = s.silenceTimeoutMs.coerceIn(AppConfig.MIN_SILENCE_TIMEOUT_MS, AppConfig.MAX_SILENCE_TIMEOUT_MS),
        openAiSttModel = s.openAiSttModel.trim().ifEmpty { AppConfig.DEFAULT_OPENAI_STT_MODEL },
        geminiSttModel = s.geminiSttModel.trim().ifEmpty { AppConfig.DEFAULT_GEMINI_STT_MODEL },
        openAiTtsModel = s.openAiTtsModel.trim().ifEmpty { AppConfig.DEFAULT_OPENAI_TTS_MODEL },
        geminiTtsModel = s.geminiTtsModel.trim().ifEmpty { AppConfig.DEFAULT_GEMINI_TTS_MODEL },
        openAiVoice = s.openAiVoice.trim().ifEmpty { AppConfig.DEFAULT_OPENAI_VOICE },
        geminiVoice = s.geminiVoice.trim().ifEmpty { AppConfig.DEFAULT_GEMINI_VOICE },
        openAiImageModel = s.openAiImageModel.trim().ifEmpty { AppConfig.DEFAULT_OPENAI_IMAGE_MODEL },
        geminiImageModel = s.geminiImageModel.trim().ifEmpty { AppConfig.DEFAULT_GEMINI_IMAGE_MODEL },
    )

    private fun load(): AppSettings {
        val d = AppSettings()
        return sanitize(
            AppSettings(
                themeMode = enumOr(prefs.getString("themeMode", null), d.themeMode),
                accent = enumOr(prefs.getString("accent", null), d.accent),
                dynamicColor = prefs.getBoolean("dynamicColor", d.dynamicColor),
                textScale = prefs.getFloat("textScale", d.textScale),
                reducedMotion = prefs.getBoolean("reducedMotion", d.reducedMotion),
                language = enumOr(prefs.getString("language", null), d.language),
                defaultModel = ModelRef.parse(prefs.getString("defaultModel", null)),
                anthropicMaxTokens = prefs.getInt("anthropicMaxTokens", d.anthropicMaxTokens),
                showTokenUsage = prefs.getBoolean("showTokenUsage", d.showTokenUsage),
                defaultThinking = enumOr(prefs.getString("defaultThinking", null), d.defaultThinking),
                memoryEnabled = prefs.getBoolean("memoryEnabled", d.memoryEnabled),
                memoryAutoLearn = prefs.getBoolean("memoryAutoLearn", d.memoryAutoLearn),
                memoryModel = ModelRef.parse(prefs.getString("memoryModel", null)),
                sttEngine = enumOr(prefs.getString("sttEngine", null), d.sttEngine),
                ttsEngine = enumOr(prefs.getString("ttsEngine", null), d.ttsEngine),
                speechLanguage = enumOr(prefs.getString("speechLanguage", null), d.speechLanguage),
                openAiSttModel = prefs.getString("openAiSttModel", null) ?: d.openAiSttModel,
                geminiSttModel = prefs.getString("geminiSttModel", null) ?: d.geminiSttModel,
                openAiTtsModel = prefs.getString("openAiTtsModel", null) ?: d.openAiTtsModel,
                openAiVoice = prefs.getString("openAiVoice", null) ?: d.openAiVoice,
                geminiTtsModel = prefs.getString("geminiTtsModel", null) ?: d.geminiTtsModel,
                geminiVoice = prefs.getString("geminiVoice", null) ?: d.geminiVoice,
                deviceSpeechRate = prefs.getFloat("deviceSpeechRate", d.deviceSpeechRate),
                silenceTimeoutMs = prefs.getInt("silenceTimeoutMs", d.silenceTimeoutMs),
                handsFree = prefs.getBoolean("handsFree", d.handsFree),
                openAiImageModel = prefs.getString("openAiImageModel", null) ?: d.openAiImageModel,
                geminiImageModel = prefs.getString("geminiImageModel", null) ?: d.geminiImageModel,
                seededPersonas = prefs.getBoolean("seededPersonas", d.seededPersonas),
            ),
        )
    }

    private fun save(s: AppSettings) {
        prefs.edit()
            .putString("themeMode", s.themeMode.name)
            .putString("accent", s.accent.name)
            .putBoolean("dynamicColor", s.dynamicColor)
            .putFloat("textScale", s.textScale)
            .putBoolean("reducedMotion", s.reducedMotion)
            .putString("language", s.language.name)
            .putString("defaultModel", s.defaultModel?.key())
            .putInt("anthropicMaxTokens", s.anthropicMaxTokens)
            .putBoolean("showTokenUsage", s.showTokenUsage)
            .putString("defaultThinking", s.defaultThinking.name)
            .putBoolean("memoryEnabled", s.memoryEnabled)
            .putBoolean("memoryAutoLearn", s.memoryAutoLearn)
            .putString("memoryModel", s.memoryModel?.key())
            .putString("sttEngine", s.sttEngine.name)
            .putString("ttsEngine", s.ttsEngine.name)
            .putString("speechLanguage", s.speechLanguage.name)
            .putString("openAiSttModel", s.openAiSttModel)
            .putString("geminiSttModel", s.geminiSttModel)
            .putString("openAiTtsModel", s.openAiTtsModel)
            .putString("openAiVoice", s.openAiVoice)
            .putString("geminiTtsModel", s.geminiTtsModel)
            .putString("geminiVoice", s.geminiVoice)
            .putFloat("deviceSpeechRate", s.deviceSpeechRate)
            .putInt("silenceTimeoutMs", s.silenceTimeoutMs)
            .putBoolean("handsFree", s.handsFree)
            .putString("openAiImageModel", s.openAiImageModel)
            .putString("geminiImageModel", s.geminiImageModel)
            .putBoolean("seededPersonas", s.seededPersonas)
            .apply()
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: fallback

    companion object {
        /** Read before any Activity exists (attachBaseContext) to apply the app language on API < 33. */
        fun storedLanguage(context: Context): AppLanguage {
            val v = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("language", null)
            return AppLanguage.entries.firstOrNull { it.name == v } ?: AppLanguage.SYSTEM
        }
    }
}
