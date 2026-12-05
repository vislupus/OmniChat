package com.vislupus.omnichat.ui.chat

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vislupus.omnichat.AppContainer
import com.vislupus.omnichat.R
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.files.NewAttachment
import com.vislupus.omnichat.data.model.Conversation
import com.vislupus.omnichat.data.model.ConversationSummary
import com.vislupus.omnichat.data.model.Message
import com.vislupus.omnichat.data.model.MessageStatus
import com.vislupus.omnichat.data.model.Persona
import com.vislupus.omnichat.data.model.ProviderInfo
import com.vislupus.omnichat.data.settings.AppSettings
import com.vislupus.omnichat.domain.Draft
import com.vislupus.omnichat.domain.NewChatOptions
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.llm.Citation
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.llm.ProviderCapabilities
import com.vislupus.omnichat.llm.ProviderKind
import com.vislupus.omnichat.llm.ThinkingLevel
import com.vislupus.omnichat.ui.common.PersonaBadge
import com.vislupus.omnichat.ui.common.PickerGroup
import com.vislupus.omnichat.ui.common.badge
import com.vislupus.omnichat.ui.common.UiText
import com.vislupus.omnichat.ui.common.buildPickerGroups
import com.vislupus.omnichat.ui.common.fallbackModel
import com.vislupus.omnichat.ui.common.toUiText
import com.vislupus.omnichat.voice.SentenceChunker
import com.vislupus.omnichat.voice.SpeechOutcome
import com.vislupus.omnichat.voice.SpeechResult
import com.vislupus.omnichat.voice.SpeechError
import com.vislupus.omnichat.voice.speakText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MessageUi(
    val message: Message,
    /** Live text while streaming (null when the stored content is final). */
    val liveText: String?,
    val liveCitations: List<Citation>,
    val waiting: Boolean,
) {
    val text: String get() = liveText ?: message.content
    val citations: List<Citation> get() = if (liveText != null) liveCitations else message.citations
    val streaming: Boolean get() = liveText != null || message.status == MessageStatus.PENDING || message.status == MessageStatus.STREAMING
}

data class ChatUiState(
    val conversationId: Long? = null,
    val conversation: Conversation? = null,
    val messages: List<MessageUi> = emptyList(),
    val model: ModelRef? = null,
    val modelLabel: String? = null,
    val providerKind: ProviderKind? = null,
    val webSearch: Boolean = false,
    val webSearchSupported: Boolean = true,
    val pendingPersona: Persona? = null,
    val attachments: List<NewAttachment> = emptyList(),
    val importing: Boolean = false,
    val generating: Boolean = false,
    val anyProviderUsable: Boolean = true,
    val showTokens: Boolean = true,
    val memoryActive: Boolean = false,
    val providers: List<ProviderInfo> = emptyList(),
    /** Persona of this chat (or of the chat about to start). */
    val persona: PersonaBadge? = null,
    val thinking: ThinkingLevel = ThinkingLevel.AUTO,
)

data class DictationState(val active: Boolean = false, val level: Float = 0f, val partial: String = "", val transcribing: Boolean = false)

sealed interface ChatEvent {
    data class Show(val text: UiText) : ChatEvent
    data class OpenProvider(val providerId: String) : ChatEvent
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ChatViewModel(private val c: AppContainer) : ViewModel() {

    private val conversationId = MutableStateFlow<Long?>(null)
    private val pendingPersona = MutableStateFlow<Persona?>(null)
    private val newChatModel = MutableStateFlow<ModelRef?>(null)
    private val newChatWeb = MutableStateFlow(false)
    private val attachments = MutableStateFlow<List<NewAttachment>>(emptyList())
    private val importing = MutableStateFlow(false)
    private val _refreshing = MutableStateFlow<Set<String>>(emptySet())
    val refreshing: StateFlow<Set<String>> = _refreshing

    var input by mutableStateOf("")

    private val _events = Channel<ChatEvent>(Channel.BUFFERED)
    val events: Flow<ChatEvent> = _events.receiveAsFlow()

    val search = MutableStateFlow("")
    val conversations: StateFlow<List<ConversationSummary>> = search
        .debounce(150)
        .flatMapLatest { c.chats.observeConversations(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = c.settings.settings

    private val providers = c.directory.observeProviders().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val pickerGroups: StateFlow<List<PickerGroup>> = combine(providers, c.catalog.observeModels()) { p, m -> buildPickerGroups(p, m) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val conversation: Flow<Conversation?> = conversationId.flatMapLatest { id ->
        if (id == null) flowOf(null) else c.chats.observeConversation(id)
    }
    private val messages: Flow<List<Message>> = conversationId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else c.chats.observeMessages(id)
    }

    private data class NewChatBits(val model: ModelRef?, val web: Boolean, val persona: Persona?, val attachments: List<NewAttachment>, val importing: Boolean)

    private val newChatBits = combine(newChatModel, newChatWeb, pendingPersona, attachments, importing) { m, w, p, a, i -> NewChatBits(m, w, p, a, i) }

    private val personasById: Flow<Map<Long, Persona>> = c.personas.observeAll().map { list -> list.associateBy { it.id } }

    private data class ConvBits(val conv: Conversation?, val msgs: List<Message>, val drafts: Map<Long, Draft>, val personas: Map<Long, Persona>)

    val uiState: StateFlow<ChatUiState> = combine(
        combine(conversation, messages, c.generation.drafts, personasById) { conv, msgs, drafts, personas -> ConvBits(conv, msgs, drafts, personas) },
        newChatBits,
        settings,
        pickerGroups,
        conversationId,
    ) { (conv, msgs, drafts, personas), bits, s, groups, convId ->
        val model = conv?.model ?: bits.model ?: s.defaultModel ?: fallbackModel(groups)
        val kind = model?.let { BuiltInProviders.kindOf(it.providerId) }
        val label = model?.let { ref ->
            groups.firstOrNull { it.provider.id == ref.providerId }?.models?.firstOrNull { it.ref == ref }?.label ?: ref.modelId
        }
        ChatUiState(
            conversationId = convId,
            conversation = conv,
            messages = msgs.map { m -> uiOf(m, drafts[m.id]) },
            model = model,
            modelLabel = label,
            providerKind = kind,
            webSearch = conv?.webSearch ?: bits.web,
            webSearchSupported = kind == null || ProviderCapabilities.webSearch(kind),
            pendingPersona = if (conv == null) bits.persona else null,
            attachments = bits.attachments,
            importing = bits.importing,
            generating = (convId != null && drafts.values.any { it.conversationId == convId }) ||
                msgs.any { it.status == MessageStatus.PENDING || it.status == MessageStatus.STREAMING },
            anyProviderUsable = groups.any { it.provider.hasKey || it.provider.isCustom },
            showTokens = s.showTokenUsage,
            memoryActive = s.memoryEnabled && (conv?.useMemory ?: true),
            providers = groups.map { it.provider },
            persona = (if (conv != null) conv.personaId?.let { personas[it] } else bits.persona)?.badge(),
            thinking = conv?.thinking ?: s.defaultThinking,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState())

    private fun uiOf(m: Message, d: Draft?) = MessageUi(
        message = m,
        liveText = d?.text,
        liveCitations = d?.citations.orEmpty(),
        waiting = d != null && !d.receiving,
    )

    val memoryLearned = c.chatService.memoryLearned

    init {
        // Keep model lists fresh for providers that have a key but nothing cached yet.
        viewModelScope.launch {
            providers.collect { list ->
                for (p in list) {
                    if ((p.hasKey || p.isCustom) && c.catalog.models(p.id).isEmpty() && p.id !in _refreshing.value) refreshModels(p.id, quiet = true)
                }
            }
        }
    }

    // ------------------------------------ Navigation ------------------------------------

    fun open(id: Long) {
        if (conversationId.value == id) return
        stopSpeaking()
        conversationId.value = id
        attachments.value = emptyList()
        input = ""
    }

    fun newChat(persona: Persona? = null) {
        stopSpeaking()
        conversationId.value = null
        pendingPersona.value = persona
        newChatModel.value = persona?.model
        newChatWeb.value = persona?.webSearch ?: false
        attachments.value = emptyList()
        input = ""
    }

    fun startWithPersona(personaId: Long) {
        viewModelScope.launch { c.personas.get(personaId)?.let { newChat(it) } }
    }

    // -------------------------------------- Sending --------------------------------------

    fun send(fallbackTitle: String) {
        val text = input.trim()
        val atts = attachments.value
        if (text.isEmpty() && atts.isEmpty()) return
        val state = uiState.value
        val model = state.model
        if (model == null) {
            emit(ChatEvent.Show(UiText.Res(R.string.chat_pick_model_first)))
            return
        }
        if (BuiltInProviders.kindOf(model.providerId) != ProviderKind.OPENAI_COMPAT && !c.directory.hasKey(model.providerId)) {
            emit(ChatEvent.OpenProvider(model.providerId))
            return
        }
        input = ""
        attachments.value = emptyList()
        viewModelScope.launch {
            try {
                val persona = pendingPersona.value
                val (convId, _) = c.chatService.send(
                    conversationId = conversationId.value,
                    text = text,
                    attachments = atts,
                    model = model,
                    newChat = NewChatOptions(
                        systemPrompt = persona?.systemPrompt,
                        personaId = persona?.id,
                        temperature = persona?.temperature,
                        webSearch = newChatWeb.value,
                    ),
                    fallbackTitle = fallbackTitle,
                )
                if (conversationId.value == null) {
                    conversationId.value = convId
                    pendingPersona.value = null
                }
            } catch (e: Exception) {
                input = text
                attachments.value = atts
                emit(ChatEvent.Show(e.toUiText()))
            }
        }
    }

    fun stop() {
        conversationId.value?.let { c.chatService.stop(it) }
    }

    fun regenerate(messageId: Long, model: ModelRef? = null) = launchSafe { c.chatService.regenerate(messageId, model) }

    fun editAndResend(messageId: Long, text: String) {
        if (text.isBlank()) return
        launchSafe { c.chatService.editAndResend(messageId, text.trim()) }
    }

    fun deleteMessage(messageId: Long) = launchSafe { c.chats.deleteMessage(messageId) }

    fun remember(text: String) = launchSafe {
        c.chatService.rememberManually(text, uiState.value.conversation?.uuid)
        emit(ChatEvent.Show(UiText.Res(R.string.memory_saved)))
    }

    // ------------------------------------ Conversation -----------------------------------

    fun selectModel(ref: ModelRef) {
        val id = conversationId.value
        launchSafe {
            if (id != null) c.chats.setModel(id, ref) else newChatModel.value = ref
            if (c.settings.current.defaultModel == null) c.settings.update { it.copy(defaultModel = ref) }
        }
    }

    fun toggleFavorite(ref: ModelRef, favorite: Boolean) = launchSafe { c.catalog.setFavorite(ref.providerId, ref.modelId, favorite) }

    fun refreshModels(providerId: String, quiet: Boolean = false) {
        if (providerId in _refreshing.value) return
        _refreshing.value = _refreshing.value + providerId
        viewModelScope.launch {
            try {
                c.directory.refreshModels(providerId)
            } catch (e: Exception) {
                if (!quiet) emit(ChatEvent.Show(e.toUiText()))
            } finally {
                _refreshing.value = _refreshing.value - providerId
            }
        }
    }

    /** Applies to this chat and becomes the default for new chats. */
    fun setThinking(level: ThinkingLevel) {
        val id = conversationId.value
        c.settings.update { it.copy(defaultThinking = level) }
        if (id != null) launchSafe { c.chats.setThinking(id, level) }
    }

    fun toggleWebSearch() {
        val id = conversationId.value
        val now = uiState.value.webSearch
        if (id == null) newChatWeb.value = !now else launchSafe { c.chats.setWebSearch(id, !now) }
    }

    fun rename(title: String) {
        val id = conversationId.value ?: return
        launchSafe { c.chats.renameConversation(id, title) }
    }

    fun togglePin() {
        val conv = uiState.value.conversation ?: return
        launchSafe { c.chats.setPinned(conv.id, !conv.pinned) }
    }

    fun setSystemPrompt(text: String) {
        val id = conversationId.value ?: return
        launchSafe { c.chats.setSystemPrompt(id, text) }
    }

    fun setTemperature(t: Double?) {
        val id = conversationId.value ?: return
        launchSafe { c.chats.setTemperature(id, t) }
    }

    fun toggleMemory() {
        val conv = uiState.value.conversation ?: return
        launchSafe { c.chats.setUseMemory(conv.id, !conv.useMemory) }
    }

    fun deleteConversation(id: Long) = launchSafe {
        if (conversationId.value == id) {
            c.chatService.stop(id)
            newChat()
        }
        c.chats.deleteConversation(id)
    }

    fun togglePinOf(summary: ConversationSummary) = launchSafe { c.chats.setPinned(summary.id, !summary.pinned) }

    // ------------------------------------ Attachments ------------------------------------

    fun attachImages(uris: List<Uri>) = importAll(uris) { c.files.importImage(it) }
    fun attachFiles(uris: List<Uri>) = importAll(uris) { c.files.importDocument(it) }

    fun attachCameraFile(file: java.io.File) {
        importing.value = true
        viewModelScope.launch {
            try {
                val a = c.files.importCameraFile(file)
                attachments.value = (attachments.value + a).take(AppConfig.MAX_ATTACHMENTS_PER_MESSAGE)
            } catch (e: Exception) {
                emit(ChatEvent.Show(e.toUiText()))
            } finally {
                importing.value = false
            }
        }
    }

    fun newCameraTarget() = c.files.newCameraTarget()

    private fun importAll(uris: List<Uri>, import: suspend (Uri) -> NewAttachment) {
        if (uris.isEmpty()) return
        importing.value = true
        viewModelScope.launch {
            try {
                for (u in uris) {
                    if (attachments.value.size >= AppConfig.MAX_ATTACHMENTS_PER_MESSAGE) {
                        emit(ChatEvent.Show(UiText.Res(R.string.attach_limit, listOf(AppConfig.MAX_ATTACHMENTS_PER_MESSAGE))))
                        break
                    }
                    try {
                        attachments.value = attachments.value + import(u)
                    } catch (e: Exception) {
                        emit(ChatEvent.Show(e.toUiText()))
                    }
                }
                val kind = uiState.value.providerKind
                if (kind != null && !ProviderCapabilities.pdf(kind) && attachments.value.any { it.kind == com.vislupus.omnichat.data.model.AttachmentKind.PDF }) {
                    emit(ChatEvent.Show(UiText.Res(R.string.attach_pdf_unsupported_here)))
                }
            } finally {
                importing.value = false
            }
        }
    }

    fun removeAttachment(index: Int) {
        val list = attachments.value
        if (index !in list.indices) return
        val removed = list[index]
        attachments.value = list.filterIndexed { i, _ -> i != index }
        viewModelScope.launch { c.files.delete(listOf(removed.relPath)) }
    }

    // --------------------------------- Dictation (voice → text) ---------------------------------

    private val _dictation = MutableStateFlow(DictationState())
    val dictation: StateFlow<DictationState> = _dictation
    private var dictationJob: Job? = null

    fun toggleDictation() {
        if (dictationJob?.isActive == true) {
            dictationJob?.cancel()
            return
        }
        val engine = c.voice.input()
        dictationJob = viewModelScope.launch {
            _dictation.value = DictationState(active = true)
            val watcher = launch {
                combine(engine.level, engine.partial, engine.transcribing) { l, p, t -> Triple(l, p, t) }.collect { (l, p, t) ->
                    _dictation.value = DictationState(active = true, level = l, partial = p, transcribing = t)
                }
            }
            try {
                when (val r = engine.listen(c.voice.languageTag())) {
                    is SpeechResult.Text -> input = if (input.isBlank()) r.text else input.trimEnd() + " " + r.text
                    SpeechResult.NoSpeech -> emit(ChatEvent.Show(UiText.Res(R.string.voice_no_speech)))
                    is SpeechResult.Error -> emit(ChatEvent.Show(speechErrorText(r.error, r.detail)))
                }
            } finally {
                watcher.cancel()
                _dictation.value = DictationState()
            }
        }
    }

    // ------------------------------------ Read aloud ------------------------------------

    private val _speakingId = MutableStateFlow<Long?>(null)
    val speakingId: StateFlow<Long?> = _speakingId
    private var speakJob: Job? = null

    fun toggleSpeak(message: MessageUi) {
        if (_speakingId.value == message.message.id) {
            stopSpeaking()
            return
        }
        stopSpeaking()
        val output = c.voice.output()
        _speakingId.value = message.message.id
        speakJob = viewModelScope.launch {
            try {
                val outcome = output.speakText(message.text, c.voice.languageTag(), SentenceChunker(AppConfig.CLOUD_TTS_FIRST_CHUNK_CHARS, AppConfig.CLOUD_TTS_CHUNK_CHARS))
                if (outcome is SpeechOutcome.Failed) {
                    emit(ChatEvent.Show(if (outcome.languageMissing) UiText.Res(R.string.voice_tts_language_missing) else UiText.Error(R.string.voice_tts_failed, outcome.reason.orEmpty())))
                }
            } finally {
                output.release()
                if (_speakingId.value == message.message.id) _speakingId.value = null
            }
        }
    }

    fun stopSpeaking() {
        speakJob?.cancel()
        speakJob = null
        _speakingId.value = null
    }

    override fun onCleared() {
        dictationJob?.cancel()
        speakJob?.cancel()
    }

    // ------------------------------------------------------------------------------------

    private fun emit(e: ChatEvent) {
        _events.trySend(e)
    }

    private fun launchSafe(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(ChatEvent.Show(e.toUiText()))
            }
        }
    }

    companion object {
        fun speechErrorText(error: SpeechError, detail: String?): UiText = when (error) {
            SpeechError.PERMISSION -> UiText.Res(R.string.voice_permission_needed)
            SpeechError.UNAVAILABLE -> UiText.Res(R.string.voice_unavailable)
            SpeechError.NETWORK -> UiText.Res(R.string.error_network)
            SpeechError.BUSY -> UiText.Res(R.string.voice_busy)
            SpeechError.NO_KEY -> UiText.Res(R.string.voice_cloud_no_key)
            SpeechError.PROVIDER -> UiText.Error(R.string.voice_transcription_failed, detail.orEmpty())
            SpeechError.AUDIO -> UiText.Res(R.string.voice_audio_error)
        }
    }
}
