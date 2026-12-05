package com.vislupus.omnichat.llm

import com.vislupus.omnichat.net.arr
import com.vislupus.omnichat.net.forEachObject
import com.vislupus.omnichat.net.intOrNull
import com.vislupus.omnichat.net.longOrNull
import com.vislupus.omnichat.net.obj
import com.vislupus.omnichat.net.str
import org.json.JSONArray
import org.json.JSONObject

/** OpenAI-compatible Chat Completions (OpenRouter, DeepSeek, xAI, Mistral, Groq, Ollama, LM Studio...). */
object CompatCodec {

    /** @throws LlmException(UNSUPPORTED) for PDFs, which these servers do not accept uniformly. */
    fun buildRequest(r: ChatRequest): JSONObject {
        val messages = JSONArray()
        r.systemPrompt?.takeIf { it.isNotBlank() }?.let {
            messages.put(JSONObject().put("role", "system").put("content", it))
        }
        for (turn in r.turns.mergeConsecutiveRoles()) {
            val parts = turn.parts.normalizedParts()
            if (parts.any { it is ContentPart.Pdf } && turn.role == Role.USER) {
                throw LlmException(ErrorKind.UNSUPPORTED, "PDF")
            }
            val hasImage = turn.role == Role.USER && parts.any { it is ContentPart.Image }
            val role = if (turn.role == Role.USER) "user" else "assistant"
            if (!hasImage) {
                val text = parts.filterIsInstance<ContentPart.Text>().joinToString("\n\n") { it.text }.trim()
                if (text.isEmpty()) continue
                messages.put(JSONObject().put("role", role).put("content", text))
            } else {
                val content = JSONArray()
                for (p in parts) {
                    when (p) {
                        is ContentPart.Text -> content.put(JSONObject().put("type", "text").put("text", p.text))
                        is ContentPart.Image -> content.put(
                            JSONObject().put("type", "image_url")
                                .put("image_url", JSONObject().put("url", "data:${p.mimeType};base64,${fileBase64(p.file)}")),
                        )
                        else -> Unit
                    }
                }
                messages.put(JSONObject().put("role", role).put("content", content))
            }
        }
        val o = JSONObject().put("model", r.model).put("stream", true).put("messages", messages)
        r.temperature?.let { o.put("temperature", it) }
        r.maxOutputTokens?.let { o.put("max_tokens", it) }
        Thinking.compatEffort(r.thinking, r.thinkingStep)?.let { o.put("reasoning_effort", it) }
        return o
    }

    fun parseChunk(data: String): List<StreamEvent> {
        val trimmed = data.trim()
        if (trimmed.isEmpty() || trimmed == "[DONE]") return emptyList()
        val o = JSONObject(trimmed)
        o.obj("error")?.let { return listOf(StreamEvent.Failed(it.str("message") ?: "Unknown error")) }
        val out = ArrayList<StreamEvent>()
        val choice = o.arr("choices")?.optJSONObject(0)
        if (choice != null) {
            choice.obj("delta")?.str("content")?.let { out += StreamEvent.TextDelta(it) }
            when (choice.str("finish_reason")) {
                null, "stop" -> Unit
                "length" -> out += StreamEvent.Finished("max_tokens")
                else -> out += StreamEvent.Finished(choice.str("finish_reason"))
            }
        }
        o.obj("usage")?.let { u -> out += StreamEvent.Usage(u.intOrNull("prompt_tokens"), u.intOrNull("completion_tokens")) }
        return out
    }

    fun parseModels(json: JSONObject): List<RemoteModel> {
        val out = ArrayList<RemoteModel>()
        json.arr("data")?.forEachObject { m ->
            val id = m.str("id") ?: return@forEachObject
            out += RemoteModel(id, m.str("name") ?: id, m.longOrNull("created"), ModelClassifier.classify(ProviderKind.OPENAI_COMPAT, id))
        }
        return out.sortedWith(ModelClassifier.newestFirst)
    }
}
