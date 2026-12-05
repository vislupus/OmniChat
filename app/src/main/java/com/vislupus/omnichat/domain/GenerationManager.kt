package com.vislupus.omnichat.domain

import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.files.FileStore
import com.vislupus.omnichat.data.model.MessageStatus
import com.vislupus.omnichat.data.repo.ChatRepository
import com.vislupus.omnichat.data.repo.ProviderDirectory
import com.vislupus.omnichat.llm.ChatRequest
import com.vislupus.omnichat.llm.Citation
import com.vislupus.omnichat.llm.ErrorKind
import com.vislupus.omnichat.llm.LlmException
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.llm.RequestRelaxer
import com.vislupus.omnichat.llm.StreamEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** Live, not-yet-persisted state of a streaming reply. */
data class Draft(
    val messageId: Long,
    val conversationId: Long,
    val text: String,
    val citations: List<Citation>,
    /** False until the first token arrives ("thinking" indicator). */
    val receiving: Boolean,
)

data class Completion(
    val messageId: Long,
    val conversationId: Long,
    val model: ModelRef,
    val text: String,
    val status: MessageStatus,
)

/**
 * Runs model replies in an application-scoped coroutine so they survive navigation.
 * Streams update [drafts] for the UI, flush partial text to SQLite periodically and
 * write the final result (text, status, citations, usage, generated images) on completion.
 */
class GenerationManager(
    private val scope: CoroutineScope,
    private val chats: ChatRepository,
    private val directory: ProviderDirectory,
    private val files: FileStore,
) {
    private val _drafts = MutableStateFlow<Map<Long, Draft>>(emptyMap())
    val drafts: StateFlow<Map<Long, Draft>> = _drafts.asStateFlow()

    private val jobs = ConcurrentHashMap<Long, Pair<Long, Job>>() // messageId -> (conversationId, job)

    fun isRunning(conversationId: Long): Boolean = jobs.values.any { it.first == conversationId && it.second.isActive }

    fun start(
        conversationId: Long,
        messageId: Long,
        model: ModelRef,
        request: ChatRequest,
        onComplete: (suspend (Completion) -> Unit)? = null,
    ): Job {
        val job = scope.launch {
            val text = StringBuilder()
            val citations = LinkedHashMap<String, Citation>()
            var inputTokens: Int? = null
            var outputTokens: Int? = null
            var failure: String? = null
            var note: String? = null
            var status = MessageStatus.DONE
            var lastFlush = System.currentTimeMillis()
            val startedNanos = System.nanoTime()
            fun elapsedMs(): Long = (System.nanoTime() - startedNanos) / 1_000_000

            suspend fun handle(ev: StreamEvent) {
                when (ev) {
                    is StreamEvent.TextDelta -> {
                        if (ev.text.isNotEmpty()) {
                            text.append(ev.text)
                            publish(Draft(messageId, conversationId, text.toString(), citations.values.toList(), receiving = true))
                        }
                    }
                    is StreamEvent.CitationFound -> {
                        if (citations.putIfAbsent(ev.citation.url, ev.citation) == null) {
                            publish(Draft(messageId, conversationId, text.toString(), citations.values.toList(), receiving = text.isNotEmpty()))
                        }
                    }
                    is StreamEvent.Usage -> {
                        ev.inputTokens?.let { inputTokens = it }
                        ev.outputTokens?.let { outputTokens = it }
                    }
                    is StreamEvent.ImageOutput -> {
                        val bytes = Base64.getDecoder().decode(ev.base64)
                        val att = files.saveGeneratedAttachment(bytes, ev.mimeType)
                        chats.addAttachment(messageId, att)
                    }
                    is StreamEvent.Finished -> if (ev.reason != null) note = ev.reason
                    is StreamEvent.Failed -> failure = ErrorCodes.encode(ErrorKind.UNKNOWN, ev.message)
                }
                val now = System.currentTimeMillis()
                if (now - lastFlush >= AppConfig.STREAM_PERSIST_INTERVAL_MS) {
                    lastFlush = now
                    chats.saveStreamingProgress(messageId, text.toString())
                }
            }

            publish(Draft(messageId, conversationId, "", emptyList(), receiving = false))
            try {
                val provider = directory.provider(model.providerId)
                var current = request
                var retries = 0
                var received = false
                while (true) {
                    try {
                        provider.streamChat(current).collect { ev ->
                            received = true
                            handle(ev)
                        }
                        break
                    } catch (e: LlmException) {
                        // A 400 before any output may name an optional parameter this model rejects
                        // (temperature, thinking level): relax it step by step and try again.
                        val relaxed = if (!received && e.kind == ErrorKind.BAD_REQUEST && retries < AppConfig.MAX_PARAMETER_RETRIES) {
                            RequestRelaxer.relax(current, provider.config.kind, e.message)
                        } else {
                            null
                        }
                        if (relaxed == null) throw e
                        current = relaxed
                        retries++
                    }
                }
                if (failure != null) status = MessageStatus.ERROR
            } catch (e: CancellationException) {
                status = MessageStatus.STOPPED
                withContext(NonCancellable) {
                    chats.finishAssistantMessage(messageId, text.toString(), status, null, citations.values.toList(), inputTokens, outputTokens, elapsedMs())
                    clear(messageId)
                }
                throw e
            } catch (e: LlmException) {
                status = MessageStatus.ERROR
                failure = ErrorCodes.encode(e.kind, e.message)
            } catch (e: Exception) {
                status = MessageStatus.ERROR
                failure = ErrorCodes.encode(ErrorKind.UNKNOWN, e.message ?: e.javaClass.simpleName)
            }
            val errorField = failure ?: note?.let { ErrorCodes.truncationNote(it) }
            val duration = elapsedMs()
            withContext(NonCancellable) {
                chats.finishAssistantMessage(messageId, text.toString(), status, errorField, citations.values.toList(), inputTokens, outputTokens, duration)
                clear(messageId)
            }
            onComplete?.let { cb ->
                runCatching { cb(Completion(messageId, conversationId, model, text.toString(), status)) }
            }
        }
        jobs[messageId] = conversationId to job
        job.invokeOnCompletion { jobs.remove(messageId) }
        return job
    }

    fun stopMessage(messageId: Long) {
        jobs[messageId]?.second?.cancel()
    }

    fun stopConversation(conversationId: Long) {
        jobs.values.filter { it.first == conversationId }.forEach { it.second.cancel() }
    }

    private fun publish(d: Draft) = _drafts.update { it + (d.messageId to d) }
    private fun clear(messageId: Long) = _drafts.update { it - messageId }
}

/**
 * Message errors are stored as "KIND\nprovider message" so the UI can show a localized
 * headline with the provider's own detail underneath. Truncation notes use the NOTE kind
 * and keep status DONE.
 */
object ErrorCodes {
    const val NOTE = "NOTE"

    fun encode(kind: ErrorKind, message: String?): String = kind.name + "\n" + (message ?: "").take(1500)

    fun truncationNote(reason: String): String = "$NOTE\n$reason"

    data class Decoded(val kind: String, val detail: String)

    fun decode(raw: String?): Decoded? {
        if (raw.isNullOrBlank()) return null
        val i = raw.indexOf('\n')
        return if (i < 0) Decoded(raw.trim(), "") else Decoded(raw.substring(0, i).trim(), raw.substring(i + 1).trim())
    }
}
