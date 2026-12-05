package com.vislupus.omnichat.config

/**
 * Typed build-time defaults and limits. User-changeable values have their runtime
 * source of truth in [com.vislupus.omnichat.data.settings.SettingsRepository];
 * the defaults below are used when the user has not chosen anything yet.
 * See CONFIG.md for the full map of editable values.
 */
object AppConfig {

    // ---- Provider endpoints (non-secret) ----
    const val OPENAI_BASE_URL = "https://api.openai.com/v1"
    const val ANTHROPIC_BASE_URL = "https://api.anthropic.com/v1"
    const val ANTHROPIC_VERSION = "2023-06-01"
    const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"

    /** Anthropic web search tool version. The 2025-03-05 version works with every current model. */
    const val ANTHROPIC_WEB_SEARCH_TOOL = "web_search_20250305"
    const val WEB_SEARCH_MAX_USES = 5

    // ---- Network (milliseconds) ----
    const val CONNECT_TIMEOUT_MS = 20_000
    /** Max silence between two streamed chunks; reasoning models can think for minutes. */
    const val STREAM_READ_TIMEOUT_MS = 300_000
    const val REQUEST_READ_TIMEOUT_MS = 180_000
    const val MAX_ERROR_BODY_BYTES = 64 * 1024
    const val MAX_JSON_RESPONSE_BYTES = 40 * 1024 * 1024

    // ---- Conversation shaping ----
    /** Most recent messages sent as context (older ones stay saved but are not sent). */
    const val MAX_HISTORY_MESSAGES = 60
    /** Binary attachments are re-sent only for the most recent N user messages that have them. */
    const val MAX_HISTORY_MESSAGES_WITH_FILES = 4
    const val DEFAULT_ANTHROPIC_MAX_TOKENS = 8192
    const val MIN_MAX_TOKENS = 256
    const val MAX_MAX_TOKENS = 128_000
    const val TITLE_MAX_CHARS = 48
    /** Database flush interval while a reply is streaming (keeps partial text on process death). */
    const val STREAM_PERSIST_INTERVAL_MS = 1_500L

    // ---- Attachments ----
    const val IMAGE_MAX_EDGE_PX = 1568
    const val IMAGE_JPEG_QUALITY = 85
    const val MAX_PDF_BYTES = 10L * 1024 * 1024
    const val MAX_TEXT_FILE_BYTES = 512L * 1024
    const val MAX_ATTACHMENTS_PER_MESSAGE = 6
    /** The model picker shows at most this many favorites (the "Favorites" tab). */
    const val MAX_FAVORITE_MODELS = 10
    /** Retries after a provider rejects an optional parameter (temperature, thinking level). */
    const val MAX_PARAMETER_RETRIES = 4

    // ---- Memory ----
    const val MEMORY_MAX_NEW_FACTS_PER_RUN = 5
    const val MEMORY_FACT_MAX_CHARS = 300
    const val MEMORY_MAX_FACTS_IN_PROMPT = 80

    // ---- Voice defaults ----
    const val DEFAULT_OPENAI_STT_MODEL = "gpt-transcribe"
    const val DEFAULT_GEMINI_STT_MODEL = "gemini-flash-latest"
    /** OpenAI announced the /audio/speech models shut down on 2027-01-06; editable in Settings. */
    const val DEFAULT_OPENAI_TTS_MODEL = "gpt-4o-mini-tts"
    const val DEFAULT_OPENAI_VOICE = "marin"
    const val DEFAULT_GEMINI_TTS_MODEL = "gemini-3.8-flash-tts"
    const val DEFAULT_GEMINI_VOICE = "Kore"
    val OPENAI_VOICES = listOf("marin", "cedar", "alloy", "ash", "ballad", "coral", "echo", "fable", "nova", "onyx", "sage", "shimmer", "verse")
    val GEMINI_VOICES = listOf(
        "Kore", "Puck", "Charon", "Zephyr", "Fenrir", "Leda", "Orus", "Aoede", "Callirrhoe", "Autonoe",
        "Enceladus", "Iapetus", "Umbriel", "Algieba", "Despina", "Erinome", "Algenib", "Rasalgethi",
        "Laomedeia", "Achernar", "Alnilam", "Schedar", "Gacrux", "Pulcherrima", "Achird",
        "Zubenelgenubi", "Sadachbia", "Sadaltager", "Sulafat", "Vindemiatrix",
    )
    const val DEFAULT_SILENCE_TIMEOUT_MS = 1_500
    const val MIN_SILENCE_TIMEOUT_MS = 700
    const val MAX_SILENCE_TIMEOUT_MS = 4_000
    const val RECORD_SAMPLE_RATE = 16_000
    const val RECORD_MAX_SECONDS = 90
    /** Waiting time for the user to start talking before the recorder gives up. */
    const val RECORD_START_TIMEOUT_MS = 8_000
    const val CLOUD_TTS_FIRST_CHUNK_CHARS = 140
    const val CLOUD_TTS_CHUNK_CHARS = 420

    // ---- Image generation defaults ----
    const val DEFAULT_OPENAI_IMAGE_MODEL = "gpt-image-2"
    const val DEFAULT_GEMINI_IMAGE_MODEL = "gemini-nano-banana-2.1"

    // ---- UI ----
    const val MIN_TEXT_SCALE = 0.85f
    const val MAX_TEXT_SCALE = 1.30f
    const val MIN_SPEECH_RATE = 0.5f
    const val MAX_SPEECH_RATE = 2.0f

    // ---- Backup ----
    const val BACKUP_SCHEMA_VERSION = 1
    const val MAX_IMPORT_BYTES = 50L * 1024 * 1024
}
