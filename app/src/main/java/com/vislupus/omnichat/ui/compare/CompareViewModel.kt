package com.vislupus.omnichat.ui.compare

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vislupus.omnichat.AppContainer
import com.vislupus.omnichat.R
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.files.NewAttachment
import com.vislupus.omnichat.data.model.Message
import com.vislupus.omnichat.data.model.MessageStatus
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.llm.ProviderKind
import com.vislupus.omnichat.llm.Role
import com.vislupus.omnichat.ui.chat.MessageUi
import com.vislupus.omnichat.ui.common.PickerGroup
import com.vislupus.omnichat.ui.common.UiText
import com.vislupus.omnichat.ui.common.buildPickerGroups
import com.vislupus.omnichat.ui.common.toUiText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CompareTurn(val user: MessageUi, val replies: List<MessageUi>)

data class CompareUiState(
    val conversationId: Long? = null,
    val models: List<ModelRef> = emptyList(),
    val labels: Map<ModelRef, String> = emptyMap(),
    val turns: List<CompareTurn> = emptyList(),
    val generating: Boolean = false,
    val attachments: List<NewAttachment> = emptyList(),
    val importing: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class CompareViewModel(private val c: AppContainer, handle: SavedStateHandle) : ViewModel() {
    private val conversationId = MutableStateFlow(handle.get<Long>("conversationId")?.takeIf { it > 0 })
    private val draftModels = MutableStateFlow<List<ModelRef>>(emptyList())
    private val attachments = MutableStateFlow<List<NewAttachment>>(emptyList())
    private val importing = MutableStateFlow(false)
    private val _refreshing = MutableStateFlow<Set<String>>(emptySet())
    val refreshing: StateFlow<Set<String>> = _refreshing
    var input by mutableStateOf("")

    private val _events = Channel<UiText>(Channel.BUFFERED)
    val events: Flow<UiText> = _events.receiveAsFlow()

    val pickerGroups: StateFlow<List<PickerGroup>> = combine(c.directory.observeProviders(), c.catalog.observeModels()) { p, m -> buildPickerGroups(p, m) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val conversation = conversationId.flatMapLatest { id -> if (id == null) flowOf(null) else c.chats.observeConversation(id) }
    private val messages = conversationId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else c.chats.observeMessages(id) }

    val uiState: StateFlow<CompareUiState> = combine(
        combine(conversation, messages, c.generation.drafts) { a, b, d -> Triple(a, b, d) },
        draftModels,
        pickerGroups,
        combine(attachments, importing) { a, i -> a to i },
    ) { (conv, msgs, drafts), draft, groups, (atts, imp) ->
        val models = conv?.compareModels?.takeIf { it.isNotEmpty() } ?: draft
        val labels = models.associateWith { ref ->
            groups.firstOrNull { it.provider.id == ref.providerId }?.models?.firstOrNull { it.ref == ref }?.label ?: ref.modelId
        }
        CompareUiState(
            conversationId = conv?.id,
            models = models,
            labels = labels,
            turns = group(msgs, drafts),
            generating = msgs.any { it.status == MessageStatus.PENDING || it.status == MessageStatus.STREAMING } ||
                (conv != null && drafts.values.any { it.conversationId == conv.id }),
            attachments = atts,
            importing = imp,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CompareUiState())

    init {
        viewModelScope.launch {
            if (conversationId.value == null) {
                // Pre-select up to two models from different providers.
                val groups = pickerGroups.first { list -> list.isNotEmpty() }
                val default = c.settings.current.defaultModel
                val picks = ArrayList<ModelRef>()
                default?.let { picks += it }
                for (g in groups) {
                    if (picks.size >= 2) break
                    if (!(g.provider.hasKey || g.provider.isCustom)) continue
                    if (picks.any { it.providerId == g.provider.id }) continue
                    g.models.firstOrNull()?.let { picks += it.ref }
                }
                if (draftModels.value.isEmpty()) draftModels.value = picks
            }
        }
    }

    private fun group(msgs: List<Message>, drafts: Map<Long, com.vislupus.omnichat.domain.Draft>): List<CompareTurn> {
        val turns = ArrayList<CompareTurn>()
        var user: MessageUi? = null
        val replies = ArrayList<MessageUi>()
        fun flush() {
            user?.let { turns += CompareTurn(it, replies.toList()) }
            replies.clear()
        }
        for (m in msgs) {
            val d = drafts[m.id]
            val ui = MessageUi(m, d?.text, d?.citations.orEmpty(), d != null && !d.receiving)
            if (m.role == Role.USER) {
                flush()
                user = ui
            } else {
                replies += ui
            }
        }
        flush()
        return turns
    }

    fun addModel(ref: ModelRef) {
        val current = uiState.value.models
        if (ref in current || current.size >= MAX_MODELS) return
        setModels(current + ref)
    }

    fun removeModel(ref: ModelRef) = setModels(uiState.value.models - ref)

    private fun setModels(list: List<ModelRef>) {
        val id = conversationId.value
        if (id == null) draftModels.value = list else viewModelScope.launch { c.chats.setCompareModels(id, list) }
    }

    fun send(fallbackTitle: String) {
        val text = input.trim()
        val atts = attachments.value
        val models = uiState.value.models
        if (text.isEmpty() && atts.isEmpty()) return
        if (models.size < 2) {
            _events.trySend(UiText.Res(R.string.compare_need_two))
            return
        }
        val missing = models.firstOrNull { BuiltInProviders.kindOf(it.providerId) != ProviderKind.OPENAI_COMPAT && !c.directory.hasKey(it.providerId) }
        if (missing != null) {
            _events.trySend(UiText.Res(R.string.error_no_key))
            return
        }
        input = ""
        attachments.value = emptyList()
        viewModelScope.launch {
            try {
                val id = c.chatService.sendCompare(conversationId.value, text, atts, models, fallbackTitle)
                conversationId.value = id
            } catch (e: Exception) {
                input = text
                attachments.value = atts
                _events.trySend(e.toUiText())
            }
        }
    }

    fun stop() {
        conversationId.value?.let { c.chatService.stop(it) }
    }

    fun regenerate(messageId: Long) {
        viewModelScope.launch { runCatching { c.chatService.regenerate(messageId) }.onFailure { _events.trySend(it.toUiText()) } }
    }

    fun deleteMessage(id: Long) {
        viewModelScope.launch { c.chats.deleteMessage(id) }
    }

    fun remember(text: String) {
        viewModelScope.launch {
            c.chatService.rememberManually(text, null)
            _events.trySend(UiText.Res(R.string.memory_saved))
        }
    }

    fun toggleFavorite(ref: ModelRef, fav: Boolean) {
        viewModelScope.launch { c.catalog.setFavorite(ref.providerId, ref.modelId, fav) }
    }

    fun refreshModels(providerId: String) {
        if (providerId in _refreshing.value) return
        _refreshing.value = _refreshing.value + providerId
        viewModelScope.launch {
            runCatching { c.directory.refreshModels(providerId) }.onFailure { _events.trySend(it.toUiText()) }
            _refreshing.value = _refreshing.value - providerId
        }
    }

    fun attachImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        importing.value = true
        viewModelScope.launch {
            for (u in uris) {
                if (attachments.value.size >= AppConfig.MAX_ATTACHMENTS_PER_MESSAGE) break
                runCatching { c.files.importImage(u) }
                    .onSuccess { attachments.value = attachments.value + it }
                    .onFailure { _events.trySend(it.toUiText()) }
            }
            importing.value = false
        }
    }

    fun removeAttachment(index: Int) {
        val list = attachments.value
        if (index !in list.indices) return
        attachments.value = list.filterIndexed { i, _ -> i != index }
        viewModelScope.launch { c.files.delete(listOf(list[index].relPath)) }
    }

    companion object {
        const val MAX_MODELS = 3
    }
}
