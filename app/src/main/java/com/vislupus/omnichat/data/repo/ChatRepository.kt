package com.vislupus.omnichat.data.repo

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.vislupus.omnichat.data.db.OmniDatabase
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_ATTACHMENTS
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_CONVERSATIONS
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_MESSAGES
import com.vislupus.omnichat.data.db.bool
import com.vislupus.omnichat.data.db.doubleOrNull
import com.vislupus.omnichat.data.db.intOrNull
import com.vislupus.omnichat.data.db.long
import com.vislupus.omnichat.data.db.longOrNull
import com.vislupus.omnichat.data.db.mapAll
import com.vislupus.omnichat.data.db.putBool
import com.vislupus.omnichat.data.db.putOrNull
import com.vislupus.omnichat.data.db.str
import com.vislupus.omnichat.data.db.strReq
import com.vislupus.omnichat.data.files.FileStore
import com.vislupus.omnichat.data.files.NewAttachment
import com.vislupus.omnichat.data.model.Attachment
import com.vislupus.omnichat.data.model.AttachmentKind
import com.vislupus.omnichat.data.model.Conversation
import com.vislupus.omnichat.data.model.ConversationMode
import com.vislupus.omnichat.data.model.ConversationSummary
import com.vislupus.omnichat.data.model.Message
import com.vislupus.omnichat.data.model.MessageStatus
import com.vislupus.omnichat.llm.Citation
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.llm.Role
import com.vislupus.omnichat.llm.ThinkingLevel
import com.vislupus.omnichat.net.forEachObject
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class NewConversation(
    val title: String,
    val mode: ConversationMode = ConversationMode.CHAT,
    val model: ModelRef? = null,
    val compareModels: List<ModelRef> = emptyList(),
    val systemPrompt: String? = null,
    val personaId: Long? = null,
    val temperature: Double? = null,
    val webSearch: Boolean = false,
    val useMemory: Boolean = true,
    val thinking: ThinkingLevel = ThinkingLevel.AUTO,
)

class ChatRepository(private val db: OmniDatabase, private val files: FileStore) {

    // ------------------------------- Conversations -------------------------------

    fun observeConversations(search: String): Flow<List<ConversationSummary>> =
        db.observe(T_CONVERSATIONS, T_MESSAGES) { d -> queryConversations(d, search) }

    private fun queryConversations(d: SQLiteDatabase, search: String): List<ConversationSummary> {
        val q = search.trim()
        val preview = "(SELECT substr(m.content, 1, 160) FROM messages m WHERE m.conversation_id = c.id ORDER BY m.id DESC LIMIT 1) AS preview"
        val select = "SELECT c.*, p.name AS persona_name, p.emoji AS persona_emoji, $preview " +
            "FROM conversations c LEFT JOIN personas p ON p.id = c.persona_id"
        val cursor = if (q.isEmpty()) {
            d.rawQuery("$select ORDER BY c.pinned DESC, c.updated_at DESC", null)
        } else {
            val like = "%" + escapeLike(q) + "%"
            d.rawQuery(
                "$select WHERE c.title LIKE ? ESCAPE '\\' OR EXISTS " +
                    "(SELECT 1 FROM messages m2 WHERE m2.conversation_id = c.id AND m2.content LIKE ? ESCAPE '\\') " +
                    "ORDER BY c.pinned DESC, c.updated_at DESC",
                arrayOf(like, like),
            )
        }
        return cursor.mapAll { c ->
            ConversationSummary(
                id = c.long("id"),
                title = c.strReq("title"),
                mode = ConversationMode.of(c.str("mode")),
                model = modelRef(c),
                pinned = c.bool("pinned"),
                updatedAt = c.long("updated_at"),
                preview = c.str("preview"),
                personaName = c.str("persona_name"),
                personaEmoji = c.str("persona_emoji"),
            )
        }
    }

    fun observeConversation(id: Long): Flow<Conversation?> =
        db.observe(T_CONVERSATIONS) { d -> conversationById(d, id) }

    suspend fun getConversation(id: Long): Conversation? = db.read { conversationById(it, id) }

    private fun conversationById(d: SQLiteDatabase, id: Long): Conversation? =
        d.rawQuery("SELECT * FROM conversations WHERE id = ?", arrayOf(id.toString())).mapAll(::toConversation).firstOrNull()

    suspend fun createConversation(c: NewConversation): Long = db.write(T_CONVERSATIONS) { d ->
        val now = System.currentTimeMillis()
        val v = ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("title", c.title)
            put("mode", c.mode.dbValue)
            putOrNull("provider_id", c.model?.providerId)
            putOrNull("model_id", c.model?.modelId)
            putOrNull("compare_models", encodeRefs(c.compareModels))
            putOrNull("system_prompt", c.systemPrompt)
            putOrNull("persona_id", c.personaId)
            putOrNull("temperature", c.temperature)
            putBool("web_search", c.webSearch)
            putBool("use_memory", c.useMemory)
            putOrNull("thinking", c.thinking.takeIf { it != ThinkingLevel.AUTO }?.name)
            put("created_at", now)
            put("updated_at", now)
        }
        d.insertOrThrow(T_CONVERSATIONS, null, v)
    }

    suspend fun renameConversation(id: Long, title: String) = updateConversation(id) { put("title", title.trim().ifEmpty { "…" }) }
    suspend fun setPinned(id: Long, pinned: Boolean) = updateConversation(id, touch = false) { putBool("pinned", pinned) }
    suspend fun setModel(id: Long, model: ModelRef) = updateConversation(id, touch = false) {
        put("provider_id", model.providerId); put("model_id", model.modelId)
    }
    suspend fun setCompareModels(id: Long, models: List<ModelRef>) = updateConversation(id, touch = false) {
        putOrNull("compare_models", encodeRefs(models))
    }
    suspend fun setSystemPrompt(id: Long, prompt: String?) = updateConversation(id, touch = false) {
        putOrNull("system_prompt", prompt?.trim()?.ifEmpty { null })
    }
    suspend fun setTemperature(id: Long, t: Double?) = updateConversation(id, touch = false) { putOrNull("temperature", t) }
    suspend fun setWebSearch(id: Long, on: Boolean) = updateConversation(id, touch = false) { putBool("web_search", on) }
    suspend fun setUseMemory(id: Long, on: Boolean) = updateConversation(id, touch = false) { putBool("use_memory", on) }
    suspend fun setThinking(id: Long, level: ThinkingLevel) = updateConversation(id, touch = false) {
        putOrNull("thinking", level.takeIf { it != ThinkingLevel.AUTO }?.name)
    }

    private suspend fun updateConversation(id: Long, touch: Boolean = true, fill: ContentValues.() -> Unit) {
        db.write(T_CONVERSATIONS) { d ->
            val v = ContentValues().apply(fill)
            if (touch) v.put("updated_at", System.currentTimeMillis())
            d.update(T_CONVERSATIONS, v, "id = ?", arrayOf(id.toString()))
        }
    }

    suspend fun touch(id: Long) = updateConversation(id) { }

    suspend fun deleteConversation(id: Long) {
        val paths = db.write(T_CONVERSATIONS, T_MESSAGES, T_ATTACHMENTS) { d ->
            val p = attachmentPaths(d, "SELECT a.rel_path FROM attachments a JOIN messages m ON a.message_id = m.id WHERE m.conversation_id = ?", id)
            d.delete(T_CONVERSATIONS, "id = ?", arrayOf(id.toString()))
            p
        }
        files.delete(paths)
    }

    suspend fun deleteAllConversations() {
        val paths = db.write(T_CONVERSATIONS, T_MESSAGES, T_ATTACHMENTS) { d ->
            val p = d.rawQuery("SELECT rel_path FROM attachments", null).mapAll { it.strReq("rel_path") }
            d.delete(T_CONVERSATIONS, null, null)
            p
        }
        files.delete(paths)
    }

    // --------------------------------- Messages ----------------------------------

    fun observeMessages(conversationId: Long): Flow<List<Message>> =
        db.observe(T_MESSAGES, T_ATTACHMENTS) { d -> messagesOf(d, conversationId) }

    suspend fun getMessages(conversationId: Long): List<Message> = db.read { messagesOf(it, conversationId) }

    suspend fun getMessage(id: Long): Message? = db.read { d ->
        val m = d.rawQuery("SELECT * FROM messages WHERE id = ?", arrayOf(id.toString())).mapAll { toMessage(it, emptyMap()) }.firstOrNull()
            ?: return@read null
        m.copy(attachments = d.rawQuery("SELECT * FROM attachments WHERE message_id = ? ORDER BY id", arrayOf(id.toString())).mapAll(::toAttachment))
    }

    private fun messagesOf(d: SQLiteDatabase, conversationId: Long): List<Message> {
        val atts = d.rawQuery(
            "SELECT a.* FROM attachments a JOIN messages m ON a.message_id = m.id WHERE m.conversation_id = ? ORDER BY a.id",
            arrayOf(conversationId.toString()),
        ).mapAll(::toAttachment).groupBy { it.messageId }
        return d.rawQuery("SELECT * FROM messages WHERE conversation_id = ? ORDER BY id", arrayOf(conversationId.toString()))
            .mapAll { toMessage(it, atts) }
    }

    suspend fun insertUserMessage(conversationId: Long, content: String, attachments: List<NewAttachment>): Long =
        db.write(T_MESSAGES, T_ATTACHMENTS, T_CONVERSATIONS) { d ->
            val now = System.currentTimeMillis()
            val id = d.insertOrThrow(T_MESSAGES, null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString())
                put("conversation_id", conversationId)
                put("role", "user")
                put("content", content)
                put("status", MessageStatus.DONE.dbValue)
                put("created_at", now)
            })
            for (a in attachments) insertAttachment(d, id, a, now)
            d.execSQL("UPDATE conversations SET updated_at = ? WHERE id = ?", arrayOf<Any>(now, conversationId))
            id
        }

    suspend fun insertAssistantPlaceholder(conversationId: Long, model: ModelRef): Long =
        db.write(T_MESSAGES, T_CONVERSATIONS) { d ->
            val now = System.currentTimeMillis()
            val id = d.insertOrThrow(T_MESSAGES, null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString())
                put("conversation_id", conversationId)
                put("role", "assistant")
                put("content", "")
                put("provider_id", model.providerId)
                put("model_id", model.modelId)
                put("status", MessageStatus.PENDING.dbValue)
                put("created_at", now)
            })
            d.execSQL("UPDATE conversations SET updated_at = ? WHERE id = ?", arrayOf<Any>(now, conversationId))
            id
        }

    /** Periodic flush while streaming; observers are not notified (the UI reads the live draft). */
    suspend fun saveStreamingProgress(messageId: Long, content: String) = db.writeQuiet { d ->
        d.update(T_MESSAGES, ContentValues().apply {
            put("content", content)
            put("status", MessageStatus.STREAMING.dbValue)
        }, "id = ?", arrayOf(messageId.toString()))
    }

    suspend fun finishAssistantMessage(
        messageId: Long,
        content: String,
        status: MessageStatus,
        error: String?,
        citations: List<Citation>,
        inputTokens: Int?,
        outputTokens: Int?,
        durationMs: Long? = null,
    ) = db.write(T_MESSAGES, T_CONVERSATIONS) { d ->
        d.update(T_MESSAGES, ContentValues().apply {
            put("content", content)
            put("status", status.dbValue)
            putOrNull("error", error)
            putOrNull("citations", encodeCitations(citations))
            putOrNull("input_tokens", inputTokens)
            putOrNull("output_tokens", outputTokens)
            putOrNull("duration_ms", durationMs)
        }, "id = ?", arrayOf(messageId.toString()))
    }

    suspend fun resetAssistantMessage(messageId: Long, model: ModelRef) = db.write(T_MESSAGES, T_ATTACHMENTS) { d ->
        val paths = attachmentPaths(d, "SELECT rel_path FROM attachments WHERE message_id = ?", messageId)
        d.delete(T_ATTACHMENTS, "message_id = ?", arrayOf(messageId.toString()))
        d.update(T_MESSAGES, ContentValues().apply {
            put("content", "")
            put("status", MessageStatus.PENDING.dbValue)
            putNull("error"); putNull("citations"); putNull("input_tokens"); putNull("output_tokens"); putNull("duration_ms")
            put("provider_id", model.providerId); put("model_id", model.modelId)
        }, "id = ?", arrayOf(messageId.toString()))
        paths
    }.also { files.delete(it) }

    suspend fun addAttachment(messageId: Long, a: NewAttachment) = db.write(T_ATTACHMENTS) { d ->
        insertAttachment(d, messageId, a, System.currentTimeMillis())
    }

    suspend fun updateMessageContent(messageId: Long, content: String) = db.write(T_MESSAGES) { d ->
        d.update(T_MESSAGES, ContentValues().apply { put("content", content) }, "id = ?", arrayOf(messageId.toString()))
    }

    /** Deletes every message of the conversation with id > [afterMessageId]. */
    suspend fun deleteMessagesAfter(conversationId: Long, afterMessageId: Long) {
        val paths = db.write(T_MESSAGES, T_ATTACHMENTS, T_CONVERSATIONS) { d ->
            val p = attachmentPaths(
                d,
                "SELECT a.rel_path FROM attachments a JOIN messages m ON a.message_id = m.id WHERE m.conversation_id = ? AND m.id > $afterMessageId",
                conversationId,
            )
            d.delete(T_MESSAGES, "conversation_id = ? AND id > ?", arrayOf(conversationId.toString(), afterMessageId.toString()))
            p
        }
        files.delete(paths)
    }

    suspend fun deleteMessage(messageId: Long) {
        val paths = db.write(T_MESSAGES, T_ATTACHMENTS, T_CONVERSATIONS) { d ->
            val p = attachmentPaths(d, "SELECT rel_path FROM attachments WHERE message_id = ?", messageId)
            d.delete(T_MESSAGES, "id = ?", arrayOf(messageId.toString()))
            p
        }
        files.delete(paths)
    }

    /** After process death: any reply that was still streaming becomes "stopped" (text kept). */
    suspend fun recoverInterruptedMessages() = db.write(T_MESSAGES) { d ->
        d.execSQL(
            "UPDATE messages SET status = CASE WHEN length(content) > 0 THEN 'stopped' ELSE 'error' END, " +
                "error = CASE WHEN length(content) > 0 THEN error ELSE 'interrupted' END " +
                "WHERE status IN ('pending', 'streaming')",
        )
    }

    // --------------------------------- Mapping ----------------------------------

    private fun insertAttachment(d: SQLiteDatabase, messageId: Long, a: NewAttachment, now: Long): Long =
        d.insertOrThrow(T_ATTACHMENTS, null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("message_id", messageId)
            put("kind", a.kind.dbValue)
            put("mime_type", a.mimeType)
            put("file_name", a.fileName)
            put("rel_path", a.relPath)
            put("size_bytes", a.sizeBytes)
            putOrNull("width", a.width)
            putOrNull("height", a.height)
            put("created_at", now)
        })

    private fun attachmentPaths(d: SQLiteDatabase, sql: String, id: Long): List<String> =
        d.rawQuery(sql, arrayOf(id.toString())).mapAll { it.strReq("rel_path") }

    private fun modelRef(c: Cursor): ModelRef? {
        val p = c.str("provider_id") ?: return null
        val m = c.str("model_id") ?: return null
        return ModelRef(p, m)
    }

    private fun toConversation(c: Cursor) = Conversation(
        id = c.long("id"),
        uuid = c.strReq("uuid"),
        title = c.strReq("title"),
        mode = ConversationMode.of(c.str("mode")),
        model = modelRef(c),
        compareModels = decodeRefs(c.str("compare_models")),
        systemPrompt = c.str("system_prompt"),
        personaId = c.longOrNull("persona_id"),
        temperature = c.doubleOrNull("temperature"),
        webSearch = c.bool("web_search"),
        useMemory = c.bool("use_memory"),
        pinned = c.bool("pinned"),
        createdAt = c.long("created_at"),
        updatedAt = c.long("updated_at"),
        thinking = ThinkingLevel.of(c.str("thinking")),
    )

    private fun toMessage(c: Cursor, atts: Map<Long, List<Attachment>>): Message {
        val id = c.long("id")
        return Message(
            id = id,
            uuid = c.strReq("uuid"),
            conversationId = c.long("conversation_id"),
            role = if (c.strReq("role") == "assistant") Role.ASSISTANT else Role.USER,
            content = c.str("content").orEmpty(),
            model = modelRef(c),
            status = MessageStatus.of(c.str("status")),
            error = c.str("error"),
            citations = decodeCitations(c.str("citations")),
            inputTokens = c.intOrNull("input_tokens"),
            outputTokens = c.intOrNull("output_tokens"),
            createdAt = c.long("created_at"),
            attachments = atts[id].orEmpty(),
            durationMs = c.longOrNull("duration_ms"),
        )
    }

    private fun toAttachment(c: Cursor) = Attachment(
        id = c.long("id"),
        uuid = c.strReq("uuid"),
        messageId = c.long("message_id"),
        kind = AttachmentKind.of(c.str("kind")),
        mimeType = c.strReq("mime_type"),
        fileName = c.strReq("file_name"),
        relPath = c.strReq("rel_path"),
        sizeBytes = c.long("size_bytes"),
        width = c.intOrNull("width"),
        height = c.intOrNull("height"),
    )

    companion object {
        fun escapeLike(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

        fun encodeRefs(refs: List<ModelRef>): String? =
            if (refs.isEmpty()) null else JSONArray().also { a -> refs.forEach { a.put(it.key()) } }.toString()

        fun decodeRefs(json: String?): List<ModelRef> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                val a = JSONArray(json)
                (0 until a.length()).mapNotNull { ModelRef.parse(a.optString(it)) }
            }.getOrDefault(emptyList())
        }

        fun encodeCitations(list: List<Citation>): String? =
            if (list.isEmpty()) null else JSONArray().also { a ->
                list.forEach { c -> a.put(JSONObject().put("url", c.url).also { o -> c.title?.let { o.put("title", it) } }) }
            }.toString()

        fun decodeCitations(json: String?): List<Citation> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                val out = ArrayList<Citation>()
                JSONArray(json).forEachObject { o ->
                    val url = o.optString("url")
                    if (url.isNotEmpty()) out += Citation(url, if (o.has("title") && !o.isNull("title")) o.optString("title") else null)
                }
                out
            }.getOrDefault(emptyList())
        }
    }
}
