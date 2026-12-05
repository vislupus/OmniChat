package com.vislupus.omnichat.ui.voice

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vislupus.omnichat.AppContainer
import com.vislupus.omnichat.R
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.model.MessageStatus
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.llm.ProviderKind
import com.vislupus.omnichat.llm.Role
import com.vislupus.omnichat.ui.chat.ChatViewModel
import com.vislupus.omnichat.ui.common.PersonaBadge
import com.vislupus.omnichat.ui.common.PickerGroup
import com.vislupus.omnichat.ui.common.badge
import com.vislupus.omnichat.ui.common.UiText
import com.vislupus.omnichat.ui.common.buildPickerGroups
import com.vislupus.omnichat.ui.common.decodeMessageError
import com.vislupus.omnichat.ui.common.fallbackModel
import com.vislupus.omnichat.ui.common.toUiText
import com.vislupus.omnichat.voice.SentenceChunker
import com.vislupus.omnichat.voice.SpeechOutcome
import com.vislupus.omnichat.voice.SpeechResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class VoicePhase { IDLE, LISTENING, TRANSCRIBING, THINKING, SPEAKING, ERROR }

/** One line of the on-screen voice transcript. */
data class VoiceTurn(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val model: ModelRef?,
    val inputTokens: Int?,
    val outputTokens: Int?,
    val durationMs: Long?,
    /** Still streaming. */
    val live: Boolean,
    /** Stored error code of a failed reply (see ErrorCodes). */
    val error: String?,
)

data class VoiceUiState(
    val phase: VoicePhase = VoicePhase.IDLE,
    val level: Float = 0f,
    val heard: String = "",
    val reply: String = "",
    val error: UiText? = null,
    val conversationId: Long? = null,
)

/**
 * Hands-free conversation loop: listen → send → stream reply → speak sentence by sentence → listen.
 * Messages are stored in the normal conversation. Replies keep generating (and are saved) even
 * if speech is interrupted; tapping the orb while speaking barges in and listens again.
 */
class VoiceViewModel(private val c: AppContainer, handle: SavedStateHandle) : ViewModel() {

    private val _state = MutableStateFlow(
        VoiceUiState(conversationId = handle.get<Long>("conversationId")?.takeIf { it > 0 }),
    )
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    private val chosenModel = MutableStateFlow<ModelRef?>(null)
    private val _refreshing = MutableStateFlow<Set<String>>(emptySet())
    val refreshing: StateFlow<Set<String>> = _refreshing

    val pickerGroups: StateFlow<List<PickerGroup>> = combine(c.directory.observeProviders(), c.catalog.observeModels()) { p, m -> buildPickerGroups(p, m) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val conversationIdFlow = MutableStateFlow(_state.value.conversationId)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val conversationModel = conversationIdFlow.flatMapLatest { id ->
        if (id == null) flowOf(null) else c.chats.observeConversation(id).map { it?.model }
    }

    /** The last turns of this conversation, with the reply that is streaming right now. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val transcript: StateFlow<List<VoiceTurn>> = conversationIdFlow.flatMapLatest { id ->
        if (id == null) {
            flowOf(emptyList())
        } else {
            combine(c.chats.observeMessages(id), c.generation.drafts) { msgs, drafts ->
                msgs.takeLast(TRANSCRIPT_TURNS).map { m ->
                    val draft = drafts[m.id]
                    VoiceTurn(
                        id = m.id,
                        fromUser = m.role == Role.USER,
                        text = draft?.text ?: m.content,
                        model = m.model,
                        inputTokens = m.inputTokens,
                        outputTokens = m.outputTokens,
                        durationMs = m.durationMs,
                        live = draft != null || m.status == MessageStatus.PENDING || m.status == MessageStatus.STREAMING,
                        error = if (m.status == MessageStatus.ERROR) m.error else null,
                    )
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Persona of the conversation, if it was started with one. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val persona: StateFlow<PersonaBadge?> = combine(
        conversationIdFlow.flatMapLatest { id -> if (id == null) flowOf(null) else c.chats.observeConversation(id).map { it?.personaId } },
        c.personas.observeAll(),
    ) { personaId, all -> personaId?.let { pid -> all.firstOrNull { it.id == pid } }?.badge() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Effective model: explicit choice → conversation → default → first available. */
    val model: StateFlow<Pair<ModelRef?, String?>> = combine(chosenModel, pickerGroups, c.settings.settings, conversationModel) { chosen, groups, s, convModel ->
        val ref = chosen ?: convModel ?: s.defaultModel ?: fallbackModel(groups)
        val label = ref?.let { r -> groups.firstOrNull { it.provider.id == r.providerId }?.models?.firstOrNull { it.ref == r }?.label ?: r.modelId }
        ref to label
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null to null)

    val handsFree: StateFlow<Boolean> = c.settings.settings.map { it.handsFree }
        .stateIn(viewModelScope, SharingStarted.Eagerly, c.settings.current.handsFree)

    fun toggleHandsFree() = c.settings.update { it.copy(handsFree = !it.handsFree) }

    private var loop: Job? = null
    private var noSpeechStreak = 0

    fun selectModel(ref: ModelRef) {
        chosenModel.value = ref
        val id = _state.value.conversationId ?: return
        viewModelScope.launch { c.chats.setModel(id, ref) }
    }

    fun toggleFavorite(ref: ModelRef, fav: Boolean) {
        viewModelScope.launch { c.catalog.setFavorite(ref.providerId, ref.modelId, fav) }
    }

    fun refreshModels(providerId: String) {
        if (providerId in _refreshing.value) return
        _refreshing.update { it + providerId }
        viewModelScope.launch {
            runCatching { c.directory.refreshModels(providerId) }
            _refreshing.update { it - providerId }
        }
    }

    /** Orb tap: start listening, stop listening, or barge in while the assistant talks. */
    fun onOrbTap() {
        when (_state.value.phase) {
            VoicePhase.IDLE, VoicePhase.ERROR, VoicePhase.SPEAKING -> start()
            VoicePhase.LISTENING -> pause()
            VoicePhase.TRANSCRIBING, VoicePhase.THINKING -> Unit
        }
    }

    fun start() {
        loop?.cancel()
        noSpeechStreak = 0
        _state.update { it.copy(error = null) }
        loop = viewModelScope.launch {
            try {
                while (isActive) {
                    val continueLoop = turn()
                    if (!continueLoop || !c.settings.current.handsFree) break
                }
            } finally {
                _state.update { if (it.phase == VoicePhase.ERROR) it.copy(level = 0f) else it.copy(phase = VoicePhase.IDLE, level = 0f) }
            }
        }
    }

    fun pause() {
        loop?.cancel()
        loop = null
    }

    /** Ends the session; the reply that is generating keeps being saved to the conversation. */
    fun end() = pause()

    override fun onCleared() {
        loop?.cancel()
    }

    // ---------------------------------------------------------------------------------

    private suspend fun turn(): Boolean = coroutineScope {
        val lang = c.voice.languageTag()
        // 1) Listen
        val input = c.voice.input()
        _state.update { it.copy(phase = VoicePhase.LISTENING, level = 0f, heard = "") }
        val meter = launch {
            combine(input.level, input.partial, input.transcribing) { l, p, t -> Triple(l, p, t) }.collect { (l, p, t) ->
                _state.update {
                    it.copy(
                        level = l,
                        heard = if (p.isNotEmpty()) p else it.heard,
                        phase = if (t) VoicePhase.TRANSCRIBING else it.phase,
                    )
                }
            }
        }
        val heard = try {
            input.listen(lang)
        } finally {
            meter.cancel()
        }
        val text = when (heard) {
            is SpeechResult.Text -> heard.text
            SpeechResult.NoSpeech -> {
                noSpeechStreak++
                _state.update { it.copy(level = 0f) }
                return@coroutineScope noSpeechStreak < 2
            }
            is SpeechResult.Error -> {
                fail(ChatViewModel.speechErrorText(heard.error, heard.detail))
                return@coroutineScope false
            }
        }
        noSpeechStreak = 0
        _state.update { it.copy(heard = text, reply = "", level = 0f) }

        // 2) Send
        val ref = model.value.first
        if (ref == null) {
            fail(UiText.Res(R.string.chat_pick_model_first))
            return@coroutineScope false
        }
        if (BuiltInProviders.kindOf(ref.providerId) != ProviderKind.OPENAI_COMPAT && !c.directory.hasKey(ref.providerId)) {
            fail(UiText.Res(R.string.error_no_key))
            return@coroutineScope false
        }
        setPhase(VoicePhase.THINKING)
        val (convId, assistantId) = try {
            c.chatService.send(
                conversationId = _state.value.conversationId,
                text = text,
                attachments = emptyList(),
                model = ref,
                fallbackTitle = text,
                voice = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e.toUiText())
            return@coroutineScope false
        }
        _state.update { it.copy(conversationId = convId) }
        conversationIdFlow.value = convId

        // 3) Speak while the reply streams in
        val chunker = SentenceChunker(AppConfig.CLOUD_TTS_FIRST_CHUNK_CHARS, AppConfig.CLOUD_TTS_CHUNK_CHARS)
        val chunks = Channel<String>(Channel.UNLIMITED)
        val output = c.voice.output()
        val speaker = async { output.speak(chunks.consumeAsFlow(), lang) }
        val levelWatcher = launch {
            output.level.collect { l -> if (l > 0f) _state.update { it.copy(level = l, phase = VoicePhase.SPEAKING) } }
        }
        try {
            var seen = false
            c.generation.drafts.first { map ->
                val d = map[assistantId]
                if (d != null) {
                    seen = true
                    _state.update { it.copy(reply = d.text) }
                    for (chunk in chunker.update(d.text)) chunks.trySend(chunk)
                    false
                } else {
                    seen || c.chats.getMessage(assistantId)?.status.let { it != MessageStatus.PENDING && it != MessageStatus.STREAMING }
                }
            }
            val final = c.chats.getMessage(assistantId)
            if (final == null || final.status == MessageStatus.ERROR) {
                chunks.close()
                speaker.cancel()
                val err = decodeMessageError(final?.error)
                fail(if (err != null) UiText.Error(err.first, err.second) else UiText.Res(R.string.error_unknown))
                return@coroutineScope false
            }
            _state.update { it.copy(reply = final.content) }
            for (chunk in chunker.update(final.content) + chunker.finish()) chunks.trySend(chunk)
            chunks.close()
            val outcome = speaker.await()
            if (outcome is SpeechOutcome.Failed) {
                fail(if (outcome.languageMissing) UiText.Res(R.string.voice_tts_language_missing) else UiText.Error(R.string.voice_tts_failed, outcome.reason.orEmpty()))
                return@coroutineScope false
            }
            true
        } finally {
            levelWatcher.cancel()
            chunks.close()
            output.release()
        }
    }

    private fun setPhase(p: VoicePhase) = _state.update { it.copy(phase = p, level = 0f) }

    private fun fail(text: UiText) = _state.update { it.copy(phase = VoicePhase.ERROR, error = text, level = 0f) }

    private companion object {
        const val TRANSCRIPT_TURNS = 20
    }
}
