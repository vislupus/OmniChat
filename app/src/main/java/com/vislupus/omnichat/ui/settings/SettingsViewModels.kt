package com.vislupus.omnichat.ui.settings

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vislupus.omnichat.AppContainer
import com.vislupus.omnichat.R
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.backup.BackupException
import com.vislupus.omnichat.data.model.CachedModel
import com.vislupus.omnichat.data.model.ProviderInfo
import com.vislupus.omnichat.data.settings.AppSettings
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.llm.ModelKind
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.net.EndpointPolicy
import com.vislupus.omnichat.ui.common.PickerGroup
import com.vislupus.omnichat.ui.common.UiText
import com.vislupus.omnichat.ui.common.buildPickerGroups
import com.vislupus.omnichat.ui.common.toUiText
import com.vislupus.omnichat.voice.SentenceChunker
import com.vislupus.omnichat.voice.SpeechOutcome
import com.vislupus.omnichat.voice.speakText
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val settings: StateFlow<AppSettings> = c.settings.settings
    val providers: StateFlow<List<ProviderInfo>> = c.directory.observeProviders().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val pickerGroups: StateFlow<List<PickerGroup>> = combine(c.directory.observeProviders(), c.catalog.observeModels()) { p, m -> buildPickerGroups(p, m) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val settingsRepo get() = c.settings

    private val _events = Channel<UiText>(Channel.BUFFERED)
    val events: Flow<UiText> = _events.receiveAsFlow()

    fun update(transform: (AppSettings) -> AppSettings) = c.settings.update(transform)

    fun export(uri: Uri) {
        viewModelScope.launch {
            runCatching { c.backup.export(uri) }
                .onSuccess { _events.trySend(UiText.Plural(R.plurals.export_done, it)) }
                .onFailure { _events.trySend(it.toUiText()) }
        }
    }

    fun import(uri: Uri) {
        viewModelScope.launch {
            try {
                val r = c.backup.import(uri)
                _events.trySend(UiText.Res(R.string.import_done, listOf(r.conversations, r.messages, r.personas, r.memories, r.skipped)))
            } catch (e: BackupException) {
                _events.trySend(
                    UiText.Res(
                        when (e.reason) {
                            BackupException.Reason.NOT_OMNICHAT -> R.string.import_not_omnichat
                            BackupException.Reason.NEWER_VERSION -> R.string.import_newer
                            BackupException.Reason.TOO_LARGE -> R.string.import_too_large
                            else -> R.string.import_corrupt
                        },
                    ),
                )
            } catch (e: Exception) {
                _events.trySend(e.toUiText())
            }
        }
    }

    fun deleteAllChats() {
        viewModelScope.launch {
            c.chats.deleteAllConversations()
            _events.trySend(UiText.Res(R.string.data_deleted))
        }
    }

    fun resetSettings() = c.settings.resetAppearanceAndBehavior()

    // ------------------------------ Voice test ------------------------------
    private var testJob: Job? = null

    fun testVoice(sample: String) {
        testJob?.cancel()
        val out = c.voice.output()
        testJob = viewModelScope.launch {
            try {
                val r = out.speakText(sample, c.voice.languageTag(), SentenceChunker(AppConfig.CLOUD_TTS_FIRST_CHUNK_CHARS, AppConfig.CLOUD_TTS_CHUNK_CHARS))
                if (r is SpeechOutcome.Failed) {
                    _events.trySend(if (r.languageMissing) UiText.Res(R.string.voice_tts_language_missing) else UiText.Error(R.string.voice_tts_failed, r.reason.orEmpty()))
                }
            } finally {
                out.release()
            }
        }
    }

    /** Fetched model ids of a kind (TTS / STT / IMAGE) for suggestions in voice & image settings. */
    fun modelIds(providerId: String, kind: ModelKind): StateFlow<List<String>> =
        c.catalog.observeModels().map { list -> list.filter { it.providerId == providerId && it.kind == kind }.map { it.modelId } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override fun onCleared() {
        testJob?.cancel()
    }
}

data class ProviderEditState(
    val isNew: Boolean,
    val isCustom: Boolean,
    val id: String?,
    val name: String = "",
    val baseUrl: String = "",
    val hasKey: Boolean = false,
    val busy: Boolean = false,
    val chatModels: List<CachedModel> = emptyList(),
)

class ProviderEditViewModel(private val c: AppContainer, handle: SavedStateHandle) : ViewModel() {
    private val argId: String? = handle.get<String>("providerId")?.takeIf { it != "new" }
    private val providerId = MutableStateFlow(argId)
    private val busy = MutableStateFlow(false)
    private val _events = Channel<UiText>(Channel.BUFFERED)
    val events: Flow<UiText> = _events.receiveAsFlow()
    val closed = MutableStateFlow(false)

    val state: StateFlow<ProviderEditState> = combine(c.directory.observeProviders(), c.catalog.observeModels(), providerId, busy) { providers, models, id, b ->
        val p = providers.firstOrNull { it.id == id }
        ProviderEditState(
            isNew = id == null,
            isCustom = id == null || p?.isCustom == true,
            id = id,
            name = p?.name.orEmpty(),
            baseUrl = p?.baseUrl.orEmpty(),
            hasKey = p?.hasKey == true,
            busy = b,
            chatModels = models.filter { it.providerId == id && (it.kind == ModelKind.CHAT || it.manual) }
                .sortedWith(compareByDescending<CachedModel> { it.favorite }.thenByDescending { it.created ?: 0L }),
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ProviderEditState(isNew = argId == null, isCustom = argId == null || argId !in BuiltInProviders.ids, id = argId))

    /** Saves name/url (custom) and key (if typed), then loads the model list. */
    fun saveAndTest(name: String, baseUrl: String, key: String?) {
        if (busy.value) return
        val st = state.value
        busy.value = true
        viewModelScope.launch {
            try {
                var id = st.id
                if (st.isCustom) {
                    val url = when (val v = EndpointPolicy.validate(baseUrl)) {
                        is EndpointPolicy.Result.Ok -> v.normalized
                        is EndpointPolicy.Result.Invalid -> {
                            _events.trySend(UiText.Res(if (v.reason == EndpointPolicy.Reason.CLEARTEXT_PUBLIC_HOST) R.string.provider_url_https else R.string.provider_url_invalid))
                            return@launch
                        }
                    }
                    if (name.isBlank()) {
                        _events.trySend(UiText.Res(R.string.provider_name_required))
                        return@launch
                    }
                    id = c.catalog.saveCustomProvider(id, name, url)
                    providerId.value = id
                }
                val pid = id ?: return@launch
                if (key != null) c.directory.setKey(pid, key)
                if (!c.directory.hasKey(pid) && !st.isCustom) {
                    _events.trySend(UiText.Res(R.string.error_no_key))
                    return@launch
                }
                val count = c.directory.refreshModels(pid)
                _events.trySend(UiText.Plural(R.plurals.provider_models_loaded, count))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.trySend(e.toUiText())
            } finally {
                busy.value = false
            }
        }
    }

    fun removeKey() {
        val id = state.value.id ?: return
        c.directory.setKey(id, null)
        viewModelScope.launch { c.catalog.clearProvider(id) }
    }

    fun deleteProvider() {
        val id = state.value.id ?: return
        viewModelScope.launch {
            c.directory.setKey(id, null)
            c.catalog.deleteCustomProvider(id)
            closed.value = true
        }
    }

    fun toggleFavorite(m: CachedModel) {
        viewModelScope.launch {
            if (!c.catalog.setFavorite(m.providerId, m.modelId, !m.favorite)) {
                _events.trySend(UiText.Res(R.string.picker_favorites_limit, listOf(AppConfig.MAX_FAVORITE_MODELS)))
            }
        }
    }

    fun addManualModel(modelId: String) {
        val id = state.value.id ?: return
        if (modelId.isBlank()) return
        viewModelScope.launch { c.catalog.addManualModel(id, modelId.trim()) }
    }

    fun makeDefault(m: CachedModel) {
        c.settings.update { it.copy(defaultModel = ModelRef(m.providerId, m.modelId)) }
        _events.trySend(UiText.Res(R.string.provider_default_set))
    }
}

/** Presets for OpenAI-compatible services (URLs are the services' documented /v1 bases). */
data class ProviderPreset(val name: String, val url: String)

val ProviderPresets = listOf(
    ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1"),
    ProviderPreset("DeepSeek", "https://api.deepseek.com/v1"),
    ProviderPreset("xAI", "https://api.x.ai/v1"),
    ProviderPreset("Mistral", "https://api.mistral.ai/v1"),
    ProviderPreset("Groq", "https://api.groq.com/openai/v1"),
    ProviderPreset("Ollama (LAN)", "http://192.168.1.10:11434/v1"),
    ProviderPreset("LM Studio (LAN)", "http://192.168.1.10:1234/v1"),
)

fun keyPageFor(providerId: String?): String? = when (providerId) {
    BuiltInProviders.OPENAI -> "https://platform.openai.com/api-keys"
    BuiltInProviders.ANTHROPIC -> "https://console.anthropic.com/settings/keys"
    BuiltInProviders.GEMINI -> "https://aistudio.google.com/apikey"
    else -> null
}
