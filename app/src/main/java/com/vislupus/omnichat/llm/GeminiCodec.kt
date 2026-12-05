package com.vislupus.omnichat.llm

import com.vislupus.omnichat.net.arr
import com.vislupus.omnichat.net.boolOr
import com.vislupus.omnichat.net.forEachObject
import com.vislupus.omnichat.net.intOrNull
import com.vislupus.omnichat.net.obj
import com.vislupus.omnichat.net.str
import com.vislupus.omnichat.net.walkObjects
import org.json.JSONArray
import org.json.JSONObject

/**
 * Gemini API mapping. Chat uses models.streamGenerateContent (legacy but fully supported,
 * stateless, ideal for a local-first app). Speech and image generation try the newer
 * Interactions API first and fall back to generateContent; parsing walks the response
 * tree so both shapes are understood.
 */
object GeminiCodec {

    fun modelPath(model: String): String = "models/" + model.removePrefix("models/")

    fun buildRequest(r: ChatRequest): JSONObject {
        val o = JSONObject()
        val contents = JSONArray()
        val turns = r.turns.mergeConsecutiveRoles().dropWhile { it.role != Role.USER }
        for (turn in turns) {
            val parts = JSONArray()
            for (p in turn.parts.normalizedParts()) {
                when (p) {
                    is ContentPart.Text -> parts.put(JSONObject().put("text", p.text))
                    is ContentPart.Image -> if (turn.role == Role.USER) {
                        parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", p.mimeType).put("data", fileBase64(p.file))))
                    }
                    is ContentPart.Pdf -> if (turn.role == Role.USER) {
                        parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "application/pdf").put("data", fileBase64(p.file))))
                    }
                    else -> Unit
                }
            }
            if (parts.length() == 0) continue
            contents.put(JSONObject().put("role", if (turn.role == Role.USER) "user" else "model").put("parts", parts))
        }
        o.put("contents", contents)
        r.systemPrompt?.takeIf { it.isNotBlank() }?.let {
            o.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", it))))
        }
        val gen = JSONObject()
        r.temperature?.let { gen.put("temperature", it) }
        r.maxOutputTokens?.let { gen.put("maxOutputTokens", it) }
        Thinking.geminiConfig(r.model, r.thinking, r.thinkingStep)?.let { gen.put("thinkingConfig", it) }
        if (gen.length() > 0) o.put("generationConfig", gen)
        if (r.webSearch) o.put("tools", JSONArray().put(JSONObject().put("googleSearch", JSONObject())))
        return o
    }

    fun parseStreamChunk(data: String): List<StreamEvent> {
        val trimmed = data.trim()
        if (trimmed.isEmpty()) return emptyList()
        val o = JSONObject(trimmed)
        o.obj("error")?.let { return listOf(StreamEvent.Failed(it.str("message") ?: "Unknown error")) }
        val out = ArrayList<StreamEvent>()
        o.obj("promptFeedback")?.str("blockReason")?.let { out += StreamEvent.Failed("Blocked by the provider: $it") }
        val cand = o.arr("candidates")?.optJSONObject(0)
        if (cand != null) {
            cand.obj("content")?.arr("parts")?.forEachObject { part ->
                if (part.boolOr("thought", false)) return@forEachObject
                part.str("text")?.let { out += StreamEvent.TextDelta(it) }
                val inline = part.obj("inlineData") ?: part.obj("inline_data")
                if (inline != null) {
                    val mime = inline.str("mimeType") ?: inline.str("mime_type") ?: "image/png"
                    val b64 = inline.str("data")
                    if (b64 != null && mime.startsWith("image/")) out += StreamEvent.ImageOutput(mime, b64)
                }
            }
            cand.obj("groundingMetadata")?.arr("groundingChunks")?.forEachObject { ch ->
                val web = ch.obj("web") ?: return@forEachObject
                val uri = web.str("uri") ?: return@forEachObject
                out += StreamEvent.CitationFound(Citation(uri, web.str("title")))
            }
            cand.str("finishReason")?.let { reason ->
                out += StreamEvent.Finished(reason.takeUnless { it == "STOP" || it == "FINISH_REASON_UNSPECIFIED" })
            }
        }
        o.obj("usageMetadata")?.let { u ->
            out += StreamEvent.Usage(u.intOrNull("promptTokenCount"), u.intOrNull("candidatesTokenCount"))
        }
        return out
    }

    fun parseModels(pages: List<JSONObject>): List<RemoteModel> {
        val out = ArrayList<RemoteModel>()
        for (json in pages) {
            json.arr("models")?.forEachObject { m ->
                val name = m.str("name") ?: return@forEachObject
                val id = name.removePrefix("models/")
                val methods = m.arr("supportedGenerationMethods")
                var generate = methods == null
                if (methods != null) for (i in 0 until methods.length()) {
                    val meth = methods.optString(i)
                    if (meth == "generateContent" || meth == "streamGenerateContent") generate = true
                }
                out += RemoteModel(id, m.str("displayName") ?: id, null, ModelClassifier.classify(ProviderKind.GEMINI, id, generate))
            }
        }
        return out.distinctBy { it.id }.sortedWith(ModelClassifier.newestFirst)
    }

    // ---------------- Transcription (generateContent with inline audio) ----------------

    const val TRANSCRIBE_PROMPT =
        "Transcribe this audio verbatim in the language it is spoken. Return only the transcript text, " +
            "without quotes, labels or commentary. If there is no intelligible speech, return nothing."

    fun buildTranscribeRequest(audioBase64: String, mimeType: String): JSONObject {
        val parts = JSONArray()
            .put(JSONObject().put("text", TRANSCRIBE_PROMPT))
            .put(JSONObject().put("inlineData", JSONObject().put("mimeType", mimeType).put("data", audioBase64)))
        return JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0))
    }

    fun parseText(json: JSONObject): String {
        val sb = StringBuilder()
        json.arr("candidates")?.optJSONObject(0)?.obj("content")?.arr("parts")?.forEachObject { p ->
            if (!p.boolOr("thought", false)) p.str("text")?.let { sb.append(it) }
        }
        return sb.toString().trim()
    }

    // ---------------- Speech (TTS) ----------------

    fun buildTtsInteraction(model: String, text: String, voice: String): JSONObject = JSONObject()
        .put("model", model)
        .put(
            "input",
            JSONArray().put(
                JSONObject().put("type", "user_input").put(
                    "content",
                    JSONArray().put(JSONObject().put("type", "text").put("text", text)),
                ),
            ),
        )
        .put("response_format", JSONObject().put("type", "audio"))
        .put("generation_config", JSONObject().put("speech_config", JSONArray().put(JSONObject().put("voice", voice))))
        .put("store", false)

    fun buildTtsGenerateContent(text: String, voice: String): JSONObject = JSONObject()
        .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
        .put(
            "generationConfig",
            JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put(
                    "speechConfig",
                    JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))),
                ),
        )

    // ---------------- Image generation ----------------

    fun buildImageInteraction(model: String, prompt: String, referenceBase64: String?, referenceMime: String?, aspectRatio: String?): JSONObject {
        val input = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
        if (referenceBase64 != null && referenceMime != null) {
            input.put(JSONObject().put("type", "image").put("mime_type", referenceMime).put("data", referenceBase64))
        }
        val o = JSONObject().put("model", model).put("input", input).put("store", false)
        if (!aspectRatio.isNullOrBlank() && aspectRatio != "auto") {
            o.put("response_format", JSONObject().put("type", "image").put("aspect_ratio", aspectRatio))
        }
        return o
    }

    fun buildImageGenerateContent(prompt: String, referenceBase64: String?, referenceMime: String?, aspectRatio: String?): JSONObject {
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (referenceBase64 != null && referenceMime != null) {
            parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", referenceMime).put("data", referenceBase64)))
        }
        val gen = JSONObject().put("responseModalities", JSONArray().put("TEXT").put("IMAGE"))
        if (!aspectRatio.isNullOrBlank() && aspectRatio != "auto") gen.put("imageConfig", JSONObject().put("aspectRatio", aspectRatio))
        return JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", gen)
    }

    /** Media found anywhere in an Interactions or generateContent response. */
    data class Media(val mimeType: String?, val base64: String)

    /**
     * Finds binary media of the given family ("audio" / "image") in either response shape:
     * Interactions: {"type":"audio"|"image","data":...,"mime_type":...}
     * generateContent: {"inlineData":{"mimeType":...,"data":...}}
     */
    fun findMedia(json: JSONObject, family: String): List<Media> {
        val out = ArrayList<Media>()
        walkObjects(json) { o ->
            val type = o.str("type")
            val data = o.str("data")
            val mime = o.str("mime_type") ?: o.str("mimeType")
            if (type == family && data != null) {
                out += Media(mime, data)
            } else if ((o.has("inlineData") || o.has("inline_data"))) {
                val inline = o.obj("inlineData") ?: o.obj("inline_data")
                val d = inline?.str("data")
                val m = inline?.str("mimeType") ?: inline?.str("mime_type")
                if (d != null && (m == null || m.startsWith("$family/"))) out += Media(m, d)
            }
        }
        return out
    }

    /** Any text the model returned (used to explain a missing image). */
    fun findText(json: JSONObject): String {
        val sb = StringBuilder()
        walkObjects(json) { o ->
            val t = o.str("text")
            if (t != null && !o.boolOr("thought", false) && (o.str("type") == null || o.str("type") == "text")) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(t)
            }
        }
        return sb.toString().trim()
    }
}
