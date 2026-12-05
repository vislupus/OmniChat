package com.vislupus.omnichat.domain

import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.files.FileStore
import com.vislupus.omnichat.data.files.NewAttachment
import com.vislupus.omnichat.data.model.AttachmentKind
import com.vislupus.omnichat.data.model.Conversation
import com.vislupus.omnichat.data.model.ConversationMode
import com.vislupus.omnichat.data.model.MemorySource
import com.vislupus.omnichat.data.model.Message
import com.vislupus.omnichat.data.model.MessageStatus
import com.vislupus.omnichat.data.repo.ChatRepository
import com.vislupus.omnichat.data.repo.MemoryRepository
import com.vislupus.omnichat.data.repo.NewConversation
import com.vislupus.omnichat.data.repo.ProviderDirectory
import com.vislupus.omnichat.data.settings.SettingsRepository
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.llm.ChatRequest
import com.vislupus.omnichat.llm.ChatTurn
import com.vislupus.omnichat.llm.ContentPart
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.llm.PromptBuilder
import com.vislupus.omnichat.llm.ProviderCapabilities
import com.vislupus.omnichat.llm.Role
import com.vislupus.omnichat.llm.StreamEvent
import com.vislupus.omnichat.llm.ThinkingLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Settings for a conversation that does not exist yet (created on first send). */
data class NewChatOptions(
    val systemPrompt: String? = null,
    val personaId: Long? = null,
    val temperature: Double? = null,
    val webSearch: Boolean = false,
    val useMemory: Boolean = true,
    /** Null = the user's default level from settings. */
    val thinking: ThinkingLevel? = null,
)

/** Orchestrates sending, regenerating and editing messages; builds provider requests. */
class ChatService(
    private val scope: CoroutineScope,
    private val chats: ChatRepository,
    private val memory: MemoryRepository,
    private val settings: SettingsRepository,
    private val directory: ProviderDirectory,
    private val generation: GenerationManager,
    private val files: FileStore,
) {
    private val _memoryLearned = MutableSharedFlow<Int>(extraBufferCapacity = 8)

    /** Emits the number of facts the assistant just learned (for a snackbar). */
    val memoryLearned: SharedFlow<Int> = _memoryLearned

    /**
     * Saves the user message and starts the reply. Creates the conversation when [conversationId] is null.
     * @return the conversation id and the assistant message id
     */
    suspend fun send(
        conversationId: Long?,
        text: String,
        attachments: List<NewAttachment>,
        model: ModelRef,
        newChat: NewChatOptions = NewChatOptions(),
        fallbackTitle: String,
        voice: Boolean = false,
    ): Pair<Long, Long> {
        val convId = conversationId ?: chats.createConversation(
            NewConversation(
                title = PromptBuilder.titleFrom(text, attachments.firstOrNull()?.fileName ?: fallbackTitle),
                model = model,
                systemPrompt = newChat.systemPrompt,
                personaId = newChat.personaId,
                temperature = newChat.temperature,
                webSearch = newChat.webSearch,
                useMemory = newChat.useMemory,
                thinking = newChat.thinking ?: settings.current.defaultThinking,
            ),
        )
        if (conversationId != null) chats.setModel(convId, model)
        chats.insertUserMessage(convId, text, attachments)
        val assistantId = chats.insertAssistantPlaceholder(convId, model)
        runReply(convId, assistantId, model, voice)
        return convId to assistantId
    }

    /** Compare mode: one user message, one reply per model, each model keeps its own thread. */
    suspend fun sendCompare(
        conversationId: Long?,
        text: String,
        attachments: List<NewAttachment>,
        models: List<ModelRef>,
        fallbackTitle: String,
    ): Long {
        require(models.isNotEmpty())
        val convId = conversationId ?: chats.createConversation(
            NewConversation(
                title = PromptBuilder.titleFrom(text, fallbackTitle),
                mode = ConversationMode.COMPARE,
                model = models.first(),
                compareModels = models,
                useMemory = true,
                thinking = settings.current.defaultThinking,
            ),
        )
        if (conversationId != null) chats.setCompareModels(convId, models)
        chats.insertUserMessage(convId, text, attachments)
        for (m in models) {
            val id = chats.insertAssistantPlaceholder(convId, m)
            runReply(convId, id, m)
        }
        return convId
    }

    /** Re-runs an assistant message in place (optionally with another model). */
    suspend fun regenerate(messageId: Long, model: ModelRef? = null) {
        val msg = chats.getMessage(messageId) ?: return
        if (msg.role != Role.ASSISTANT) return
        val conv = chats.getConversation(msg.conversationId) ?: return
        val ref = model ?: msg.model ?: conv.model ?: return
        generation.stopMessage(messageId)
        if (conv.mode == ConversationMode.CHAT) chats.deleteMessagesAfter(conv.id, messageId)
        chats.resetAssistantMessage(messageId, ref)
        if (conv.mode == ConversationMode.CHAT && model != null) chats.setModel(conv.id, model)
        runReply(conv.id, messageId, ref)
    }

    /** Replaces the text of a user message, drops everything after it and asks again. */
    suspend fun editAndResend(messageId: Long, newText: String) {
        val msg = chats.getMessage(messageId) ?: return
        if (msg.role != Role.USER) return
        val conv = chats.getConversation(msg.conversationId) ?: return
        generation.stopConversation(conv.id)
        chats.updateMessageContent(messageId, newText)
        chats.deleteMessagesAfter(conv.id, messageId)
        if (conv.mode == ConversationMode.COMPARE) {
            for (m in conv.compareModels) runReply(conv.id, chats.insertAssistantPlaceholder(conv.id, m), m)
        } else {
            val ref = conv.model ?: return
            runReply(conv.id, chats.insertAssistantPlaceholder(conv.id, ref), ref)
        }
    }

    fun stop(conversationId: Long) = generation.stopConversation(conversationId)

    suspend fun rememberManually(text: String, conversationUuid: String?) {
        memory.add(text.take(AppConfig.MEMORY_FACT_MAX_CHARS * 3), MemorySource.MANUAL, conversationUuid)
    }

    // ---------------------------------------------------------------------------------

    private suspend fun runReply(conversationId: Long, assistantId: Long, model: ModelRef, voice: Boolean = false) {
        val conv = chats.getConversation(conversationId) ?: return
        val history = chats.getMessages(conversationId).filter { it.id < assistantId }
        val request = try {
            buildRequest(conv, model, history, voice)
        } catch (e: Exception) {
            chats.finishAssistantMessage(assistantId, "", MessageStatus.ERROR, ErrorCodes.encode(com.vislupus.omnichat.llm.ErrorKind.UNKNOWN, e.message), emptyList(), null, null)
            return
        }
        generation.start(conversationId, assistantId, model, request) { completion ->
            if (conv.mode == ConversationMode.CHAT && completion.status == MessageStatus.DONE) maybeLearn(conv, history, completion)
        }
    }

    suspend fun buildRequest(conv: Conversation, ref: ModelRef, history: List<Message>, voice: Boolean = false): ChatRequest {
        val relevant = if (conv.mode == ConversationMode.COMPARE) {
            history.filter { it.role == Role.USER || it.model == ref }
        } else {
            history
        }
        val usable = relevant.filter { m ->
            m.role == Role.USER || ((m.status == MessageStatus.DONE || m.status == MessageStatus.STOPPED) && m.content.isNotBlank())
        }
        val window = usable.takeLast(AppConfig.MAX_HISTORY_MESSAGES).dropWhile { it.role != Role.USER }
        val keepFiles = window.filter { it.role == Role.USER && it.attachments.isNotEmpty() }
            .takeLast(AppConfig.MAX_HISTORY_MESSAGES_WITH_FILES).map { it.id }.toSet()
        val turns = window.map { m -> ChatTurn(m.role, partsOf(m, m.id in keepFiles)) }
        val s = settings.current
        val facts = if (s.memoryEnabled && conv.useMemory) memory.all().map { it.content } else emptyList()
        val kind = BuiltInProviders.kindOf(ref.providerId)
        return ChatRequest(
            model = ref.modelId,
            systemPrompt = PromptBuilder.systemPrompt(conv.systemPrompt, facts, LocalDate.now()) +
                (if (voice) "\n\n" + PromptBuilder.VOICE_HINT else ""),
            turns = turns,
            temperature = conv.temperature,
            maxOutputTokens = null,
            webSearch = conv.webSearch && ProviderCapabilities.webSearch(kind),
            thinking = conv.thinking,
        )
    }

    private fun partsOf(m: Message, keepFiles: Boolean): List<ContentPart> {
        val parts = ArrayList<ContentPart>()
        if (m.content.isNotBlank()) parts += ContentPart.Text(m.content)
        if (m.role == Role.USER) {
            for (a in m.attachments) {
                if (!keepFiles) {
                    parts += ContentPart.OmittedFile(a.fileName)
                    continue
                }
                val file = runCatching { files.resolve(a.relPath) }.getOrNull()
                if (file == null || !file.isFile) {
                    parts += ContentPart.OmittedFile(a.fileName)
                    continue
                }
                parts += when (a.kind) {
                    AttachmentKind.IMAGE -> ContentPart.Image(a.mimeType, file, a.fileName)
                    AttachmentKind.PDF -> ContentPart.Pdf(a.fileName, file)
                    AttachmentKind.TEXT -> ContentPart.TextFile(a.fileName, runCatching { file.readText() }.getOrDefault(""))
                }
            }
        }
        if (parts.isEmpty()) parts += ContentPart.Text("…")
        return parts
    }

    private fun maybeLearn(conv: Conversation, history: List<Message>, completion: com.vislupus.omnichat.domain.Completion) {
        val s = settings.current
        if (!s.memoryEnabled || !s.memoryAutoLearn || !conv.useMemory) return
        val userText = history.lastOrNull { it.role == Role.USER }?.content?.trim().orEmpty()
        if (userText.length < 12) return
        val ref = s.memoryModel ?: completion.model
        scope.launch {
            runCatching {
                val existing = memory.all().map { it.content }
                val request = ChatRequest(
                    model = ref.modelId,
                    systemPrompt = PromptBuilder.MEMORY_SYSTEM,
                    turns = listOf(ChatTurn(Role.USER, listOf(ContentPart.Text(PromptBuilder.memoryUserPrompt(existing, userText, completion.text))))),
                )
                val sb = StringBuilder()
                directory.provider(ref.providerId).streamChat(request).collect { ev ->
                    if (ev is StreamEvent.TextDelta) sb.append(ev.text)
                }
                val facts = PromptBuilder.parseMemoryFacts(sb.toString(), existing)
                var added = 0
                for (f in facts) if (memory.add(f, MemorySource.AUTO, conv.uuid) != null) added++
                if (added > 0) _memoryLearned.tryEmit(added)
            }
        }
    }
}
