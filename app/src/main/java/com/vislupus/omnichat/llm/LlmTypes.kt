package com.vislupus.omnichat.llm

import java.io.File

/** API family. Built-in providers have fixed ids; OpenAI-compatible ones are user-defined. */
enum class ProviderKind { OPENAI, ANTHROPIC, GEMINI, OPENAI_COMPAT }

object BuiltInProviders {
    const val OPENAI = "openai"
    const val ANTHROPIC = "anthropic"
    const val GEMINI = "gemini"
    val ids = listOf(OPENAI, ANTHROPIC, GEMINI)
    const val CUSTOM_PREFIX = "custom-"

    fun kindOf(providerId: String): ProviderKind = when (providerId) {
        OPENAI -> ProviderKind.OPENAI
        ANTHROPIC -> ProviderKind.ANTHROPIC
        GEMINI -> ProviderKind.GEMINI
        else -> ProviderKind.OPENAI_COMPAT
    }
}

data class ProviderConfig(
    val id: String,
    val kind: ProviderKind,
    val displayName: String,
    val baseUrl: String,
    val apiKey: String?,
)

/** A concrete model at a concrete provider, e.g. ("anthropic", "claude-sonnet-5-5"). */
data class ModelRef(val providerId: String, val modelId: String) {
    fun key(): String = "$providerId$SEP$modelId"

    companion object {
        private const val SEP = "::"
        fun parse(key: String?): ModelRef? {
            if (key.isNullOrBlank()) return null
            val i = key.indexOf(SEP)
            if (i <= 0 || i + SEP.length >= key.length) return null
            return ModelRef(key.substring(0, i), key.substring(i + SEP.length))
        }
    }
}

enum class Role { USER, ASSISTANT }

sealed interface ContentPart {
    data class Text(val text: String) : ContentPart
    data class Image(val mimeType: String, val file: File, val fileName: String) : ContentPart
    data class Pdf(val fileName: String, val file: File) : ContentPart
    data class TextFile(val fileName: String, val content: String) : ContentPart
    /** Placeholder for a binary attachment that is no longer re-sent (older history). */
    data class OmittedFile(val fileName: String) : ContentPart
}

data class ChatTurn(val role: Role, val parts: List<ContentPart>)

data class ChatRequest(
    val model: String,
    val systemPrompt: String?,
    val turns: List<ChatTurn>,
    val temperature: Double? = null,
    val maxOutputTokens: Int? = null,
    val webSearch: Boolean = false,
    val thinking: ThinkingLevel = ThinkingLevel.AUTO,
    /** Fallback position inside the thinking mapping (see [Thinking]); 0 = preferred value. */
    val thinkingStep: Int = 0,
)

data class Citation(val url: String, val title: String?)

sealed interface StreamEvent {
    data class TextDelta(val text: String) : StreamEvent
    data class CitationFound(val citation: Citation) : StreamEvent
    data class Usage(val inputTokens: Int?, val outputTokens: Int?) : StreamEvent
    data class ImageOutput(val mimeType: String, val base64: String) : StreamEvent
    /** Informational end reason such as "max_tokens"; the stream itself ends when the connection closes. */
    data class Finished(val reason: String?) : StreamEvent
    data class Failed(val message: String) : StreamEvent
}

enum class ModelKind { CHAT, IMAGE, TTS, STT, OTHER }

data class RemoteModel(
    val id: String,
    val displayName: String,
    val created: Long?,
    val kind: ModelKind,
)

enum class ErrorKind { AUTH, RATE_LIMIT, NOT_FOUND, BAD_REQUEST, SERVER, NETWORK, UNSUPPORTED, NO_KEY, BLOCKED_ENDPOINT, UNKNOWN }

class LlmException(
    val kind: ErrorKind,
    message: String,
    val status: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Merges consecutive turns with the same role (providers expect alternation). */
fun List<ChatTurn>.mergeConsecutiveRoles(): List<ChatTurn> {
    val out = ArrayList<ChatTurn>(size)
    for (turn in this) {
        if (turn.parts.isEmpty()) continue
        val last = out.lastOrNull()
        if (last != null && last.role == turn.role) {
            out[out.size - 1] = ChatTurn(last.role, last.parts + ContentPart.Text("\n\n") + turn.parts)
        } else {
            out += turn
        }
    }
    return out
}

/** Text representation of an inlined text file, shared by all providers. */
fun ContentPart.TextFile.asPromptText(): String = buildString {
    append("Attached file: ").append(fileName).append("\n```\n").append(content)
    if (!content.endsWith("\n")) append('\n')
    append("```")
}

fun ContentPart.OmittedFile.asPromptText(): String = "[Earlier attachment: $fileName]"

/**
 * Converts inlined files to text, joins adjacent text into one block and drops blank
 * text (Anthropic rejects whitespace-only text blocks). Builders only see Text, Image and Pdf.
 */
fun List<ContentPart>.normalizedParts(): List<ContentPart> {
    val out = ArrayList<ContentPart>(size)
    val buffer = StringBuilder()
    fun flush() {
        val text = buffer.toString()
        if (text.isNotBlank()) out += ContentPart.Text(text.trim('\n'))
        buffer.setLength(0)
    }
    for (part in this) {
        when (part) {
            is ContentPart.Text -> buffer.append(part.text)
            is ContentPart.TextFile -> {
                if (buffer.isNotEmpty() && !buffer.endsWith("\n")) buffer.append("\n\n")
                buffer.append(part.asPromptText())
            }
            is ContentPart.OmittedFile -> {
                if (buffer.isNotEmpty() && !buffer.endsWith("\n")) buffer.append("\n")
                buffer.append(part.asPromptText())
            }
            is ContentPart.Image, is ContentPart.Pdf -> {
                flush()
                out += part
            }
        }
    }
    flush()
    return out
}

/** Plain text of a turn (used for text-only providers and voice). */
fun ChatTurn.plainText(): String =
    parts.normalizedParts().filterIsInstance<ContentPart.Text>().joinToString("\n\n") { it.text }
