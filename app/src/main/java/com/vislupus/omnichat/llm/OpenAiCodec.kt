package com.vislupus.omnichat.llm

import com.vislupus.omnichat.net.arr
import com.vislupus.omnichat.net.forEachObject
import com.vislupus.omnichat.net.intOrNull
import com.vislupus.omnichat.net.longOrNull
import com.vislupus.omnichat.net.obj
import com.vislupus.omnichat.net.str
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64

internal fun fileBase64(file: File): String = Base64.getEncoder().encodeToString(file.readBytes())

/** OpenAI Responses API (POST /v1/responses, stream=true). Pure request/response mapping. */
object OpenAiCodec {

    fun buildResponsesRequest(r: ChatRequest): JSONObject {
        val o = JSONObject()
        o.put("model", r.model)
        o.put("stream", true)
        o.put("store", false)
        r.systemPrompt?.takeIf { it.isNotBlank() }?.let { o.put("instructions", it) }
        val input = JSONArray()
        for (turn in r.turns.mergeConsecutiveRoles()) {
            val parts = turn.parts.normalizedParts()
            if (turn.role == Role.ASSISTANT) {
                val text = parts.filterIsInstance<ContentPart.Text>().joinToString("\n\n") { it.text }.trim()
                if (text.isEmpty()) continue
                input.put(JSONObject().put("role", "assistant").put("content", text))
            } else {
                val content = JSONArray()
                for (p in parts) {
                    when (p) {
                        is ContentPart.Text -> content.put(JSONObject().put("type", "input_text").put("text", p.text))
                        is ContentPart.Image -> content.put(
                            JSONObject().put("type", "input_image")
                                .put("image_url", "data:${p.mimeType};base64,${fileBase64(p.file)}"),
                        )
                        is ContentPart.Pdf -> content.put(
                            JSONObject().put("type", "input_file")
                                .put("filename", p.fileName)
                                .put("file_data", "data:application/pdf;base64,${fileBase64(p.file)}"),
                        )
                        else -> Unit
                    }
                }
                if (content.length() == 0) continue
                input.put(JSONObject().put("role", "user").put("content", content))
            }
        }
        o.put("input", input)
        if (r.webSearch) o.put("tools", JSONArray().put(JSONObject().put("type", "web_search")))
        r.temperature?.let { o.put("temperature", it) }
        r.maxOutputTokens?.let { o.put("max_output_tokens", it) }
        Thinking.openAiEffort(r.thinking, r.thinkingStep)?.let { o.put("reasoning", JSONObject().put("effort", it)) }
        return o
    }

    fun parseResponsesEvent(data: String): List<StreamEvent> {
        val trimmed = data.trim()
        if (trimmed.isEmpty() || trimmed == "[DONE]") return emptyList()
        val o = JSONObject(trimmed)
        return when (o.str("type")) {
            "response.output_text.delta", "response.refusal.delta" ->
                o.str("delta")?.let { listOf(StreamEvent.TextDelta(it)) } ?: emptyList()
            "response.output_text.annotation.added" -> {
                val a = o.obj("annotation")
                val url = a?.str("url")
                if (a != null && a.str("type") == "url_citation" && url != null) {
                    listOf(StreamEvent.CitationFound(Citation(url, a.str("title"))))
                } else {
                    emptyList()
                }
            }
            "response.completed" -> usageOf(o.obj("response")) + StreamEvent.Finished(null)
            "response.incomplete" -> {
                val resp = o.obj("response")
                val reason = resp?.obj("incomplete_details")?.str("reason") ?: "incomplete"
                usageOf(resp) + StreamEvent.Finished(reason)
            }
            "response.failed" -> {
                val msg = o.obj("response")?.obj("error")?.str("message") ?: "The response failed"
                listOf(StreamEvent.Failed(msg))
            }
            "error" -> {
                val msg = o.str("message") ?: o.obj("error")?.str("message") ?: "Unknown error"
                listOf(StreamEvent.Failed(msg))
            }
            else -> emptyList()
        }
    }

    private fun usageOf(resp: JSONObject?): List<StreamEvent> {
        val u = resp?.obj("usage") ?: return emptyList()
        return listOf(StreamEvent.Usage(u.intOrNull("input_tokens"), u.intOrNull("output_tokens")))
    }

    fun parseModels(json: JSONObject): List<RemoteModel> {
        val out = ArrayList<RemoteModel>()
        json.arr("data")?.forEachObject { m ->
            val id = m.str("id") ?: return@forEachObject
            out += RemoteModel(id, id, m.longOrNull("created"), ModelClassifier.classify(ProviderKind.OPENAI, id))
        }
        return out.sortedWith(ModelClassifier.newestFirst)
    }

    fun buildSpeechRequest(model: String, voice: String, text: String, instructions: String?): JSONObject =
        JSONObject().put("model", model).put("voice", voice).put("input", text).put("response_format", "pcm").also { o ->
            instructions?.takeIf { it.isNotBlank() }?.let { o.put("instructions", it) }
        }

    fun buildImageRequest(model: String, prompt: String, size: String?): JSONObject =
        JSONObject().put("model", model).put("prompt", prompt).put("n", 1).also { o ->
            size?.takeIf { it.isNotBlank() && it != "auto" }?.let { o.put("size", it) }
        }

    /** Returns base64 image data from an Images API response. */
    fun parseImageResponse(json: JSONObject): List<String> {
        val out = ArrayList<String>()
        json.arr("data")?.forEachObject { d -> d.str("b64_json")?.let { out += it } }
        return out
    }
}
