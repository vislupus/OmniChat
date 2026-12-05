package com.vislupus.omnichat.data.model

import com.vislupus.omnichat.llm.Citation
import com.vislupus.omnichat.llm.ModelKind
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.llm.ProviderKind
import com.vislupus.omnichat.llm.Role
import com.vislupus.omnichat.llm.ThinkingLevel

enum class ConversationMode(val dbValue: String) {
    CHAT("chat"), COMPARE("compare");

    companion object {
        fun of(v: String?) = entries.firstOrNull { it.dbValue == v } ?: CHAT
    }
}

data class Conversation(
    val id: Long,
    val uuid: String,
    val title: String,
    val mode: ConversationMode,
    val model: ModelRef?,
    val compareModels: List<ModelRef>,
    val systemPrompt: String?,
    val personaId: Long?,
    val temperature: Double?,
    val webSearch: Boolean,
    val useMemory: Boolean,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val thinking: ThinkingLevel = ThinkingLevel.AUTO,
)

/** Row for the conversation list (with a short preview of the last message). */
data class ConversationSummary(
    val id: Long,
    val title: String,
    val mode: ConversationMode,
    val model: ModelRef?,
    val pinned: Boolean,
    val updatedAt: Long,
    val preview: String?,
    /** Persona the chat was started with (null for plain chats or a deleted persona). */
    val personaName: String? = null,
    val personaEmoji: String? = null,
)

enum class MessageStatus(val dbValue: String) {
    PENDING("pending"), STREAMING("streaming"), DONE("done"), STOPPED("stopped"), ERROR("error");

    companion object {
        fun of(v: String?) = entries.firstOrNull { it.dbValue == v } ?: DONE
    }
}

enum class AttachmentKind(val dbValue: String) {
    IMAGE("image"), PDF("pdf"), TEXT("text");

    companion object {
        fun of(v: String?) = entries.firstOrNull { it.dbValue == v } ?: TEXT
    }
}

data class Attachment(
    val id: Long,
    val uuid: String,
    val messageId: Long,
    val kind: AttachmentKind,
    val mimeType: String,
    val fileName: String,
    /** Path relative to the app-private files directory. */
    val relPath: String,
    val sizeBytes: Long,
    val width: Int?,
    val height: Int?,
)

data class Message(
    val id: Long,
    val uuid: String,
    val conversationId: Long,
    val role: Role,
    val content: String,
    val model: ModelRef?,
    val status: MessageStatus,
    val error: String?,
    val citations: List<Citation>,
    val inputTokens: Int?,
    val outputTokens: Int?,
    val createdAt: Long,
    val attachments: List<Attachment>,
    /** Wall-clock time from sending the request to the last token (assistant replies only). */
    val durationMs: Long? = null,
)

data class Persona(
    val id: Long,
    val uuid: String,
    val name: String,
    val emoji: String,
    val systemPrompt: String,
    val model: ModelRef?,
    val temperature: Double?,
    val webSearch: Boolean,
    val sortOrder: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

enum class MemorySource(val dbValue: String) {
    MANUAL("manual"), AUTO("auto");

    companion object {
        fun of(v: String?) = entries.firstOrNull { it.dbValue == v } ?: MANUAL
    }
}

data class MemoryItem(
    val id: Long,
    val uuid: String,
    val content: String,
    val source: MemorySource,
    val conversationUuid: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

data class CustomProvider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val createdAt: Long,
)

/** A provider as shown in the UI (built-in or custom) with key state. */
data class ProviderInfo(
    val id: String,
    val kind: ProviderKind,
    val name: String,
    val baseUrl: String,
    val hasKey: Boolean,
    val isCustom: Boolean,
)

data class CachedModel(
    val providerId: String,
    val modelId: String,
    val displayName: String,
    val created: Long?,
    val kind: ModelKind,
    val favorite: Boolean,
    val manual: Boolean,
) {
    val ref get() = ModelRef(providerId, modelId)
}

data class GeneratedImage(
    val id: Long,
    val uuid: String,
    val model: ModelRef,
    val prompt: String,
    val relPath: String,
    val mimeType: String,
    val width: Int?,
    val height: Int?,
    val createdAt: Long,
)
