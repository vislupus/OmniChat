package com.vislupus.omnichat.llm

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class CodecTest {

    private fun tmpImage(): File = File.createTempFile("img", ".jpg").apply {
        writeBytes(byteArrayOf(1, 2, 3))
        deleteOnExit()
    }

    private fun request(webSearch: Boolean = false, withImage: Boolean = false) = ChatRequest(
        model = "m-1",
        systemPrompt = "Be brief.",
        turns = listOf(
            ChatTurn(Role.ASSISTANT, listOf(ContentPart.Text("leading assistant turn is dropped"))),
            ChatTurn(Role.USER, listOfNotNull(ContentPart.Text("Hello"), if (withImage) ContentPart.Image("image/jpeg", tmpImage(), "a.jpg") else null)),
            ChatTurn(Role.ASSISTANT, listOf(ContentPart.Text("Hi!"))),
            ChatTurn(Role.USER, listOf(ContentPart.Text("First"))),
            ChatTurn(Role.USER, listOf(ContentPart.TextFile("notes.txt", "abc"))),
        ),
        temperature = 0.5,
        webSearch = webSearch,
    )

    // ------------------------------- OpenAI Responses -------------------------------

    @Test
    fun openAiRequestShape() {
        val o = OpenAiCodec.buildResponsesRequest(request(webSearch = true, withImage = true))
        assertEquals("m-1", o.getString("model"))
        assertTrue(o.getBoolean("stream"))
        assertFalse(o.getBoolean("store"))
        assertEquals("Be brief.", o.getString("instructions"))
        assertEquals("web_search", o.getJSONArray("tools").getJSONObject(0).getString("type"))
        val input = o.getJSONArray("input")
        // OpenAI keeps the leading assistant turn (no alternation rule); consecutive users are merged.
        assertEquals(4, input.length())
        val firstUser = input.getJSONObject(1)
        assertEquals("user", firstUser.getString("role"))
        val parts = firstUser.getJSONArray("content")
        assertEquals("input_text", parts.getJSONObject(0).getString("type"))
        assertEquals("input_image", parts.getJSONObject(1).getString("type"))
        assertTrue(parts.getJSONObject(1).getString("image_url").startsWith("data:image/jpeg;base64,"))
        val merged = input.getJSONObject(3).getJSONArray("content")
        assertEquals(1, merged.length())
        val text = merged.getJSONObject(0).getString("text")
        assertTrue(text.startsWith("First"))
        assertTrue(text.contains("Attached file: notes.txt"))
    }

    @Test
    fun openAiEvents() {
        val d = OpenAiCodec.parseResponsesEvent("""{"type":"response.output_text.delta","delta":"Hel"}""")
        assertEquals(listOf(StreamEvent.TextDelta("Hel")), d)
        val c = OpenAiCodec.parseResponsesEvent(
            """{"type":"response.output_text.annotation.added","annotation":{"type":"url_citation","url":"https://x.y","title":"X"}}""",
        )
        assertEquals(StreamEvent.CitationFound(Citation("https://x.y", "X")), c.single())
        val done = OpenAiCodec.parseResponsesEvent("""{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":4}}}""")
        assertEquals(StreamEvent.Usage(10, 4), done[0])
        assertEquals(StreamEvent.Finished(null), done[1])
        val inc = OpenAiCodec.parseResponsesEvent("""{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}""")
        assertEquals(StreamEvent.Finished("max_output_tokens"), inc.last())
        val err = OpenAiCodec.parseResponsesEvent("""{"type":"error","message":"bad key"}""")
        assertEquals(StreamEvent.Failed("bad key"), err.single())
        assertTrue(OpenAiCodec.parseResponsesEvent("""{"type":"response.in_progress"}""").isEmpty())
        assertTrue(OpenAiCodec.parseResponsesEvent("[DONE]").isEmpty())
    }

    @Test
    fun openAiModelsSortedNewestFirstAndClassified() {
        val json = JSONObject("""{"data":[{"id":"gpt-a","created":1},{"id":"gpt-b","created":5},{"id":"gpt-image-2","created":9},{"id":"tts-1","created":3}]}""")
        val models = OpenAiCodec.parseModels(json)
        assertEquals("gpt-image-2", models[0].id)
        assertEquals(ModelKind.IMAGE, models[0].kind)
        assertEquals(listOf("gpt-b", "gpt-a"), models.filter { it.kind == ModelKind.CHAT }.map { it.id })
        assertEquals(ModelKind.TTS, models.first { it.id == "tts-1" }.kind)
    }

    // ---------------------------------- Anthropic ----------------------------------

    @Test
    fun anthropicRequestShape() {
        val o = AnthropicCodec.buildRequest(request(webSearch = true, withImage = true), defaultMaxTokens = 1234)
        assertEquals(1234, o.getInt("max_tokens"))
        assertEquals("Be brief.", o.getString("system"))
        val msgs = o.getJSONArray("messages")
        assertEquals("user", msgs.getJSONObject(0).getString("role")) // leading assistant dropped
        assertEquals(3, msgs.length())
        val img = msgs.getJSONObject(0).getJSONArray("content").getJSONObject(1)
        assertEquals("image", img.getString("type"))
        assertEquals("base64", img.getJSONObject("source").getString("type"))
        val tool = o.getJSONArray("tools").getJSONObject(0)
        assertEquals("web_search_20250305", tool.getString("type"))
        assertEquals("web_search", tool.getString("name"))
        // No whitespace-only text blocks.
        for (i in 0 until msgs.length()) {
            val content = msgs.getJSONObject(i).opt("content")
            if (content is org.json.JSONArray) {
                for (j in 0 until content.length()) {
                    val b = content.getJSONObject(j)
                    if (b.getString("type") == "text") assertTrue(b.getString("text").isNotBlank())
                }
            }
        }
    }

    @Test
    fun anthropicEvents() {
        assertEquals(
            StreamEvent.TextDelta("ello"),
            AnthropicCodec.parseEvent("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"ello"}}""").single(),
        )
        val cit = AnthropicCodec.parseEvent(
            """{"type":"content_block_delta","index":3,"delta":{"type":"citations_delta","citation":{"type":"web_search_result_location","url":"https://a.b","title":"AB","cited_text":"t"}}}""",
        )
        assertEquals(StreamEvent.CitationFound(Citation("https://a.b", "AB")), cit.single())
        val start = AnthropicCodec.parseEvent("""{"type":"message_start","message":{"usage":{"input_tokens":25,"output_tokens":1}}}""")
        assertEquals(StreamEvent.Usage(25, 1), start.single())
        val delta = AnthropicCodec.parseEvent("""{"type":"message_delta","delta":{"stop_reason":"max_tokens"},"usage":{"output_tokens":15}}""")
        assertEquals(StreamEvent.Usage(null, 15), delta[0])
        assertEquals(StreamEvent.Finished("max_tokens"), delta[1])
        val normal = AnthropicCodec.parseEvent("""{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":3}}""")
        assertEquals(StreamEvent.Finished(null), normal[1])
        assertEquals(StreamEvent.Failed("Overloaded"), AnthropicCodec.parseEvent("""{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""").single())
        assertTrue(AnthropicCodec.parseEvent("""{"type":"ping"}""").isEmpty())
        assertTrue(AnthropicCodec.parseEvent("""{"type":"content_block_start","index":1,"content_block":{"type":"server_tool_use","id":"x","name":"web_search"}}""").isEmpty())
    }

    @Test
    fun anthropicModels() {
        val json = JSONObject("""{"data":[{"id":"claude-a","display_name":"Claude A","created_at":"2026-01-01T00:00:00Z"},{"id":"claude-b","display_name":"Claude B","created_at":"2026-06-01T00:00:00Z"}]}""")
        val m = AnthropicCodec.parseModels(json)
        assertEquals("claude-b", m[0].id)
        assertEquals("Claude B", m[0].displayName)
    }

    // ----------------------------------- Gemini -----------------------------------

    @Test
    fun geminiRequestShape() {
        val o = GeminiCodec.buildRequest(request(webSearch = true, withImage = true))
        val contents = o.getJSONArray("contents")
        assertEquals("user", contents.getJSONObject(0).getString("role"))
        assertEquals("model", contents.getJSONObject(1).getString("role"))
        val inline = contents.getJSONObject(0).getJSONArray("parts").getJSONObject(1).getJSONObject("inlineData")
        assertEquals("image/jpeg", inline.getString("mimeType"))
        assertEquals("Be brief.", o.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        assertTrue(o.getJSONArray("tools").getJSONObject(0).has("googleSearch"))
        assertEquals(0.5, o.getJSONObject("generationConfig").getDouble("temperature"), 0.0)
        assertEquals("models/gemini-x", GeminiCodec.modelPath("gemini-x"))
        assertEquals("models/gemini-x", GeminiCodec.modelPath("models/gemini-x"))
    }

    @Test
    fun geminiChunks() {
        val ev = GeminiCodec.parseStreamChunk(
            """{"candidates":[{"content":{"role":"model","parts":[{"text":"thinking","thought":true},{"text":"Hi"}]},"finishReason":"STOP",
               "groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://g.co/x","title":"x.com"}}]}}],
               "usageMetadata":{"promptTokenCount":7,"candidatesTokenCount":2}}""",
        )
        assertEquals(StreamEvent.TextDelta("Hi"), ev[0])
        assertEquals(StreamEvent.CitationFound(Citation("https://g.co/x", "x.com")), ev[1])
        assertEquals(StreamEvent.Finished(null), ev[2])
        assertEquals(StreamEvent.Usage(7, 2), ev[3])
        val max = GeminiCodec.parseStreamChunk("""{"candidates":[{"finishReason":"MAX_TOKENS"}]}""")
        assertEquals(StreamEvent.Finished("MAX_TOKENS"), max.single())
        val blocked = GeminiCodec.parseStreamChunk("""{"promptFeedback":{"blockReason":"SAFETY"}}""")
        assertTrue((blocked.single() as StreamEvent.Failed).message.contains("SAFETY"))
        val img = GeminiCodec.parseStreamChunk("""{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"QUJD"}}]}}]}""")
        assertEquals(StreamEvent.ImageOutput("image/png", "QUJD"), img.single())
    }

    @Test
    fun geminiModelsFilterGenerateContent() {
        val page = JSONObject(
            """{"models":[
              {"name":"models/gemini-3.8-flash","displayName":"Gemini 3.8 Flash","supportedGenerationMethods":["generateContent","countTokens"]},
              {"name":"models/text-embedding-9","supportedGenerationMethods":["embedContent"]},
              {"name":"models/gemini-3.8-flash-tts","supportedGenerationMethods":["generateContent"]}]}""",
        )
        val m = GeminiCodec.parseModels(listOf(page))
        assertEquals(ModelKind.CHAT, m.first { it.id == "gemini-3.8-flash" }.kind)
        assertEquals(ModelKind.OTHER, m.first { it.id == "text-embedding-9" }.kind)
        assertEquals(ModelKind.TTS, m.first { it.id == "gemini-3.8-flash-tts" }.kind)
    }

    @Test
    fun geminiFindMediaInBothShapes() {
        val interactions = JSONObject("""{"steps":[{"type":"model_output","content":[{"type":"text","text":"Here"},{"type":"image","mime_type":"image/png","data":"AAA"}]}]}""")
        val media = GeminiCodec.findMedia(interactions, "image")
        assertEquals(listOf(GeminiCodec.Media("image/png", "AAA")), media)
        assertEquals("Here", GeminiCodec.findText(interactions))
        val legacy = JSONObject("""{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;codec=pcm;rate=24000","data":"BBB"}}]}}]}""")
        assertEquals(listOf(GeminiCodec.Media("audio/L16;codec=pcm;rate=24000", "BBB")), GeminiCodec.findMedia(legacy, "audio"))
        assertTrue(GeminiCodec.findMedia(legacy, "image").isEmpty())
        assertEquals(24000, WavCodec.rateFromMime("audio/L16;codec=pcm;rate=24000"))
    }

    // -------------------------------- OpenAI-compatible --------------------------------

    @Test
    fun compatRequestUsesStringContentWithoutImages() {
        val o = CompatCodec.buildRequest(request())
        val msgs = o.getJSONArray("messages")
        assertEquals("system", msgs.getJSONObject(0).getString("role"))
        assertTrue(msgs.getJSONObject(2).get("content") is String)
        assertFalse(o.has("tools"))
    }

    @Test
    fun compatRejectsPdf() {
        val pdf = File.createTempFile("doc", ".pdf").apply { deleteOnExit() }
        try {
            CompatCodec.buildRequest(ChatRequest("m", null, listOf(ChatTurn(Role.USER, listOf(ContentPart.Pdf("d.pdf", pdf))))))
            fail("expected UNSUPPORTED")
        } catch (e: LlmException) {
            assertEquals(ErrorKind.UNSUPPORTED, e.kind)
        }
    }

    @Test
    fun compatChunks() {
        assertEquals(StreamEvent.TextDelta("x"), CompatCodec.parseChunk("""{"choices":[{"delta":{"content":"x"},"finish_reason":null}]}""").single())
        assertEquals(StreamEvent.Finished("max_tokens"), CompatCodec.parseChunk("""{"choices":[{"delta":{},"finish_reason":"length"}]}""").single())
        assertEquals(StreamEvent.Usage(3, 4), CompatCodec.parseChunk("""{"choices":[],"usage":{"prompt_tokens":3,"completion_tokens":4}}""").single())
        assertTrue(CompatCodec.parseChunk("[DONE]").isEmpty())
        // JSON null content must not become the text "null".
        assertTrue(CompatCodec.parseChunk("""{"choices":[{"delta":{"content":null}}]}""").isEmpty())
    }

    // ------------------------------------ Shared ------------------------------------

    @Test
    fun normalizedPartsJoinsTextAndDropsBlank() {
        val parts = listOf(ContentPart.Text("a"), ContentPart.Text("\n\n"), ContentPart.Text("b"), ContentPart.OmittedFile("x.png"))
            .normalizedParts()
        assertEquals(1, parts.size)
        assertEquals("a\n\nb\n[Earlier attachment: x.png]", (parts[0] as ContentPart.Text).text)
        assertTrue(listOf(ContentPart.Text("  ")).normalizedParts().isEmpty())
    }

    @Test
    fun modelRefRoundTrip() {
        val r = ModelRef("custom-1a2b", "meta/llama::weird")
        assertEquals(r, ModelRef.parse(r.key()))
        assertNull(ModelRef.parse("nope"))
        assertNull(ModelRef.parse(null))
    }

    @Test
    fun versionAwareSort() {
        assertTrue(ModelClassifier.compareVersionAware("gemini-10", "gemini-9") > 0)
        assertTrue(ModelClassifier.compareVersionAware("gemini-3.8-flash", "gemini-3.10-flash") < 0)
        assertEquals(ModelKind.OTHER, ModelClassifier.classify(ProviderKind.OPENAI, "gpt-realtime-2"))
        assertEquals(ModelKind.STT, ModelClassifier.classify(ProviderKind.OPENAI, "gpt-transcribe"))
        assertEquals(ModelKind.CHAT, ModelClassifier.classify(ProviderKind.ANTHROPIC, "claude-sonnet-5-5"))
    }
}
