package com.vislupus.omnichat.llm

import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.net.arr
import com.vislupus.omnichat.net.forEachObject
import com.vislupus.omnichat.net.intOrNull
import com.vislupus.omnichat.net.obj
import com.vislupus.omnichat.net.str
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Anthropic Messages API (POST /v1/messages, stream=true). Pure request/response mapping. */
object AnthropicCodec {

    fun buildRequest(r: ChatRequest, defaultMaxTokens: Int): JSONObject {
        val o = JSONObject()
        val thinking = Thinking.anthropic(r.model, r.thinking, r.thinkingStep)
        o.put("model", r.model)
        o.put("max_tokens", maxOf(r.maxOutputTokens ?: defaultMaxTokens, thinking?.minMaxTokens ?: 0))
        o.put("stream", true)
        r.systemPrompt?.takeIf { it.isNotBlank() }?.let { o.put("system", it) }
        val messages = JSONArray()
        val turns = r.turns.mergeConsecutiveRoles().dropWhile { it.role != Role.USER }
        for (turn in turns) {
            val parts = turn.parts.normalizedParts()
            if (turn.role == Role.ASSISTANT) {
                val text = parts.filterIsInstance<ContentPart.Text>().joinToString("\n\n") { it.text }.trim()
                if (text.isEmpty()) continue
                messages.put(JSONObject().put("role", "assistant").put("content", text))
            } else {
                val content = JSONArray()
                for (p in parts) {
                    when (p) {
                        is ContentPart.Text -> content.put(JSONObject().put("type", "text").put("text", p.text))
                        is ContentPart.Image -> content.put(
                            JSONObject().put("type", "image").put(
                                "source",
                                JSONObject().put("type", "base64").put("media_type", p.mimeType).put("data", fileBase64(p.file)),
                            ),
                        )
                        is ContentPart.Pdf -> content.put(
                            JSONObject().put("type", "document").put("title", p.fileName).put(
                                "source",
                                JSONObject().put("type", "base64").put("media_type", "application/pdf").put("data", fileBase64(p.file)),
                            ),
                        )
                        else -> Unit
                    }
                }
                if (content.length() == 0) continue
                messages.put(JSONObject().put("role", "user").put("content", content))
            }
        }
        o.put("messages", messages)
        if (r.webSearch) {
            o.put(
                "tools",
                JSONArray().put(
                    JSONObject()
                        .put("type", AppConfig.ANTHROPIC_WEB_SEARCH_TOOL)
                        .put("name", "web_search")
                        .put("max_uses", AppConfig.WEB_SEARCH_MAX_USES),
                ),
            )
        }
        when {
            thinking == null -> Unit
            thinking.budgetTokens != null ->
                o.put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", thinking.budgetTokens))
            thinking.adaptive -> o.put("thinking", JSONObject().put("type", "adaptive"))
        }
        thinking?.effort?.let { o.put("output_config", JSONObject().put("effort", it)) }
        // Manual (legacy) thinking cannot be combined with a custom temperature.
        if (thinking?.budgetTokens == null) r.temperature?.let { o.put("temperature", it.coerceIn(0.0, 1.0)) }
        return o
    }

    fun parseEvent(data: String): List<StreamEvent> {
        val trimmed = data.trim()
        if (trimmed.isEmpty()) return emptyList()
        val o = JSONObject(trimmed)
        return when (o.str("type")) {
            "content_block_delta" -> {
                val d = o.obj("delta") ?: return emptyList()
                when (d.str("type")) {
                    "text_delta" -> d.str("text")?.let { listOf(StreamEvent.TextDelta(it)) } ?: emptyList()
                    "citations_delta" -> {
                        val c = d.obj("citation")
                        val url = c?.str("url")
                        if (url != null) listOf(StreamEvent.CitationFound(Citation(url, c.str("title")))) else emptyList()
                    }
                    else -> emptyList()
                }
            }
            "content_block_start" -> {
                val b = o.obj("content_block")
                if (b?.str("type") == "text") b.str("text")?.let { listOf(StreamEvent.TextDelta(it)) } ?: emptyList() else emptyList()
            }
            "message_start" -> {
                val u = o.obj("message")?.obj("usage")
                if (u != null) listOf(StreamEvent.Usage(u.intOrNull("input_tokens"), u.intOrNull("output_tokens"))) else emptyList()
            }
            "message_delta" -> {
                val out = ArrayList<StreamEvent>(2)
                o.obj("usage")?.let { u -> out += StreamEvent.Usage(u.intOrNull("input_tokens"), u.intOrNull("output_tokens")) }
                val stop = o.obj("delta")?.str("stop_reason")
                if (stop != null) out += StreamEvent.Finished(stop.takeUnless { it == "end_turn" || it == "stop_sequence" })
                out
            }
            "error" -> listOf(StreamEvent.Failed(o.obj("error")?.str("message") ?: "Unknown error"))
            else -> emptyList()
        }
    }

    fun parseModels(json: JSONObject): List<RemoteModel> {
        val out = ArrayList<RemoteModel>()
        json.arr("data")?.forEachObject { m ->
            val id = m.str("id") ?: return@forEachObject
            val created = m.str("created_at")?.let { runCatching { Instant.parse(it).epochSecond }.getOrNull() }
            out += RemoteModel(id, m.str("display_name") ?: id, created, ModelClassifier.classify(ProviderKind.ANTHROPIC, id))
        }
        return out.sortedWith(ModelClassifier.newestFirst)
    }
}
